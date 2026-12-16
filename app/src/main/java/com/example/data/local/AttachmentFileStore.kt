package com.example.data.local

import android.content.Context
import android.util.LruCache
import java.io.File

/**
 * Stores large attachment data URLs (receipt photos & PDFs) in app-private filesDir rather than
 * SQLite TEXT columns so Room queries never trigger SQLite CursorWindow RowTooBigException.
 *
 * Uses a bounded in-memory LruCache so attachment payloads can be loaded lazily on demand
 * without holding every receipt photo in heap RAM at startup.
 */
class AttachmentFileStore(private val context: Context) {

    companion object {
        private val UNSAFE_ID_REGEX = Regex("""[^A-Za-z0-9_-]""")
        private const val MAX_CACHE_BYTES = 8 * 1024 * 1024 // 8 MB bounded LRU cache
        private const val MAX_SINGLE_CACHE_ENTRY_BYTES = 3 * 1024 * 1024 // Skip caching single huge payloads
    }

    private val dir: File
        get() {
            val f = File(context.filesDir, "naqdi_attachments")
            if (!f.exists()) f.mkdirs()
            return f
        }

    private val memoryCache = object : LruCache<String, String>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: String): Int {
            return maxOf(1, value.length * 2)
        }
    }

    fun sanitizeId(attId: String): String =
        attId.replace(UNSAFE_ID_REGEX, "_").take(100).ifEmpty { "att" }

    private fun safeFile(attId: String): File {
        return File(dir, "${sanitizeId(attId)}.dat")
    }

    fun exists(attId: String): Boolean {
        val key = sanitizeId(attId)
        if (memoryCache.get(key) != null) return true
        return try {
            val f = File(dir, "$key.dat")
            f.exists() && f.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    fun writeData(attId: String, dataUrl: String) {
        if (dataUrl.isEmpty()) return
        try {
            val key = sanitizeId(attId)
            val target = File(dir, "$key.dat")
            val tmp = File(dir, "$key.tmp")
            tmp.writeText(dataUrl, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(dataUrl, Charsets.UTF_8)
                tmp.delete()
            }
            if (dataUrl.length * 2 <= MAX_SINGLE_CACHE_ENTRY_BYTES) {
                memoryCache.put(key, dataUrl)
            } else {
                memoryCache.remove(key)
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Writes attachment payload only when not already persisted on disk.
     * Attachment IDs are unique & immutable, avoiding full-disk rewrites on unrelated state saves.
     */
    fun writeDataIfMissing(attId: String, dataUrl: String) {
        if (dataUrl.isEmpty()) return
        try {
            val target = safeFile(attId)
            if (target.exists() && target.length() > 0L) return
            writeData(attId, dataUrl)
        } catch (_: Exception) {
        }
    }

    fun readData(attId: String): String {
        val key = sanitizeId(attId)
        memoryCache.get(key)?.let { return it }
        return try {
            val f = File(dir, "$key.dat")
            if (f.exists()) {
                val text = f.readText(Charsets.UTF_8)
                if (text.isNotEmpty() && text.length * 2 <= MAX_SINGLE_CACHE_ENTRY_BYTES) {
                    memoryCache.put(key, text)
                }
                text
            } else {
                ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    fun resolveData(attId: String, inlineData: String): String {
        return inlineData.ifEmpty { readData(attId) }
    }

    fun deleteUnreferenced(activeIds: Set<String>) {
        try {
            val sanitizedActive = activeIds.mapTo(HashSet(activeIds.size)) { sanitizeId(it) }
            val files = dir.listFiles() ?: return
            for (f in files) {
                if (f.name.endsWith(".tmp")) {
                    f.delete()
                    continue
                }
                val id = f.nameWithoutExtension
                if (id !in sanitizedActive) {
                    memoryCache.remove(id)
                    f.delete()
                }
            }
        } catch (_: Exception) {
        }
    }

    fun clearAll() {
        memoryCache.evictAll()
        try {
            dir.listFiles()?.forEach { it.delete() }
        } catch (_: Exception) {
        }
    }
}
