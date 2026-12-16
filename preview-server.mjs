import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';

const PORT = Number(process.env.PORT) || 3000;
const HOST = process.env.HOST || '127.0.0.1';
const ROOT = path.resolve(process.cwd());
const PUBLIC_ROOT = path.resolve(ROOT, 'public');
const VENDOR_ROOT = path.resolve(ROOT, 'vendor');
const APK_ROOT = path.resolve(ROOT, '.build-outputs');

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
  '.apk': 'application/vnd.android.package-archive',
};

function isContainedWithin(baseDir, candidate) {
  const rel = path.relative(baseDir, candidate);
  return rel !== '' && !rel.startsWith('..') && !path.isAbsolute(rel);
}

function isAllowedStaticPath(relPath) {
  const normalized = relPath.replace(/\\/g, '/').replace(/^\/+/, '');
  const segments = normalized.split('/');
  if (segments.some((s) => s === '' || s === '.' || s === '..' || s.startsWith('.'))) {
    // Allow only explicit .build-outputs/*.apk
    if (segments.length === 2 && segments[0] === '.build-outputs' && segments[1].endsWith('.apk')) {
      return true;
    }
    return false;
  }
  if (normalized === 'index.html') return true;
  if (normalized.startsWith('public/') || normalized.startsWith('vendor/')) return true;
  return false;
}

function resolveCandidateFile(urlPath) {
  const relPath = urlPath === '/' ? 'index.html' : urlPath.replace(/^\/+/, '');
  if (relPath === 'index.html') {
    const idx = path.resolve(ROOT, 'index.html');
    if (isContainedWithin(ROOT, idx) && fs.existsSync(idx) && fs.statSync(idx).isFile()) {
      return idx;
    }
  }
  if (isAllowedStaticPath(relPath)) {
    const allowedRoots = [
      { prefix: 'public/', base: PUBLIC_ROOT },
      { prefix: 'vendor/', base: VENDOR_ROOT },
      { prefix: '.build-outputs/', base: APK_ROOT },
    ];
    for (const entry of allowedRoots) {
      if (relPath.startsWith(entry.prefix)) {
        const sub = relPath.slice(entry.prefix.length);
        const candidate = path.resolve(entry.base, sub);
        if (isContainedWithin(entry.base, candidate) && fs.existsSync(candidate) && fs.statSync(candidate).isFile()) {
          return candidate;
        }
      }
    }
  }
  // Fallback for direct public/ assets (e.g. /favicon.ico -> public/favicon.ico) without dotfiles or traversal
  const cleanPublicRel = relPath.replace(/\\/g, '/');
  if (!cleanPublicRel.split('/').some((s) => s === '' || s === '.' || s === '..' || s.startsWith('.'))) {
    const publicCandidate = path.resolve(PUBLIC_ROOT, cleanPublicRel);
    if (isContainedWithin(PUBLIC_ROOT, publicCandidate) && fs.existsSync(publicCandidate) && fs.statSync(publicCandidate).isFile()) {
      return publicCandidate;
    }
  }
  return null;
}

const server = http.createServer((req, res) => {
  let urlPath = '/';
  try {
    urlPath = decodeURIComponent((req.url || '/').split('?')[0]);
  } catch {
    res.writeHead(400, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Bad Request');
    return;
  }

  if (urlPath === '/health' || urlPath === '/healthz') {
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-cache' });
    res.end(JSON.stringify({ status: 'ok' }));
    return;
  }

  const resolved = resolveCandidateFile(urlPath);
  if (!resolved) {
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Not Found');
    return;
  }

  fs.stat(resolved, (err, stat) => {
    if (err || !stat.isFile()) {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Not Found');
      return;
    }

    const ext = path.extname(resolved).toLowerCase();
    const headers = {
      'Content-Type': MIME_TYPES[ext] || 'application/octet-stream',
      'Content-Length': stat.size,
      'Cache-Control': 'no-cache',
    };
    if (ext === '.apk') {
      headers['Content-Disposition'] = `attachment; filename="${path.basename(resolved)}"`;
    }

    res.writeHead(200, headers);
    if (req.method === 'HEAD') {
      res.end();
      return;
    }
    const stream = fs.createReadStream(resolved);
    stream.on('error', () => {
      if (!res.headersSent) res.writeHead(500);
      res.end();
    });
    stream.pipe(res);
  });
});

server.on('clientError', (_err, socket) => {
  if (socket.writable) {
    socket.end('HTTP/1.1 400 Bad Request\r\n\r\n');
  }
});

server.on('error', (err) => {
  console.error('Naqdi preview server error:', err);
  process.exitCode = 1;
});

function shutdown() {
  server.close(() => process.exit(0));
}
process.on('SIGTERM', shutdown);
process.on('SIGINT', shutdown);

server.listen(PORT, HOST, () => {
  console.log(`Naqdi preview server running on http://${HOST}:${PORT}`);
});

