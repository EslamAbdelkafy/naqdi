package com.example.platform

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.security.SharedExportsCache
import com.example.data.FinanceCalculator
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File

data class BackupEntryInfo(
    val name: String,
    val time: Long,
    val size: Long,
    val persistent: Boolean,
    val source: String, // "saf" | "downloads" | "internal"
    val location: String
)

data class BackupStorageStatus(
    val hasSafFolder: Boolean,
    val safFolderLabel: String,
    val downloadsFolder: String,
    val usesMediaStoreDownloads: Boolean
)

data class PersistentSaveResult(
    val ok: Boolean,
    val savedToDevice: Boolean,
    val savedToSaf: Boolean,
    val savedToDownloads: Boolean,
    val savedToInternal: Boolean,
    val fileName: String,
    val locationLabel: String
)

data class PruneAutoBackupsResult(
    val deletedCount: Int,
    val remainingAutoCount: Int,
    val undeletableExternalCount: Int
)

/**
 * Manages persistent JSON backups across internal private storage, MediaStore Downloads/Naqdi
 * (and legacy Downloads/Hesabaty), and user-selected SAF directory trees.
 */
class BackupStorageManager(private val context: Context) {

    companion object {
        const val MAX_AUTO_BACKUPS = 3
        private const val BACKUP_PREFS_NAME = "hesabaty_prefs"
        private const val KEY_BACKUP_TREE_URI = "backup_tree_uri"
        private const val KEY_BACKUP_TREE_LABEL = "backup_tree_label"
        private const val DOWNLOADS_SUBFOLDER = "Naqdi"
        private const val LEGACY_DOWNLOADS_SUBFOLDER = "Hesabaty"
        private const val MAX_RESTORE_JSON_BYTES = 25 * 1024 * 1024

        fun isAutoBackupFileName(name: String): Boolean {
            val lower = File(name).name.lowercase()
            return lower.endsWith(".json") &&
                (lower.startsWith("naqdi-autobackup-") || lower.startsWith("hesabaty-autobackup-"))
        }
    }

    private fun getAutoBackupDir(): File {
        val dir = File(context.filesDir, "autobackups")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun sanitizeBackupFileName(name: String, fallback: String): String {
        var safe = File(name).name.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim().take(120)
        if (safe.isEmpty() || safe == "." || safe == "..") safe = fallback
        if (!safe.endsWith(".json", ignoreCase = true)) safe += ".json"
        return safe
    }

    fun isAutoBackupFileName(name: String): Boolean =
        Companion.isAutoBackupFileName(name)

    fun getStorageStatus(): BackupStorageStatus {
        val treeUri = getPersistedBackupTreeUri()
        val label = if (treeUri != null) {
            context.getSharedPreferences(BACKUP_PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_BACKUP_TREE_LABEL, null)
                ?.takeIf { it.isNotBlank() } ?: resolveTreeFolderLabel(treeUri)
        } else ""
        return BackupStorageStatus(
            hasSafFolder = treeUri != null,
            safFolderLabel = label,
            downloadsFolder = "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOADS_SUBFOLDER",
            usesMediaStoreDownloads = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        )
    }

    fun persistSafFolderSelection(treeUri: Uri, flags: Int): Boolean {
        return try {
            val rwFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val permFlags = (flags and rwFlags).let { if (it == 0) rwFlags else it }
            context.contentResolver.takePersistableUriPermission(treeUri, permFlags)
            val label = resolveTreeFolderLabel(treeUri)
            context.getSharedPreferences(BACKUP_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_BACKUP_TREE_URI, treeUri.toString())
                .putString(KEY_BACKUP_TREE_LABEL, label)
                .apply()
            syncInternalBackupsToSafTree(treeUri)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun saveBackup(fileName: String, jsonContent: String, pruneAutoBackups: Boolean): PersistentSaveResult {
        val safeName = sanitizeBackupFileName(fileName, "naqdi-backup-${FinanceCalculator.todayIso()}.json")
        val jsonBytes = jsonContent.toByteArray(Charsets.UTF_8)

        var savedToInternal = false
        try {
            val dir = getAutoBackupDir()
            File(dir, safeName).writeBytes(jsonBytes)
            savedToInternal = true
            if (pruneAutoBackups && isAutoBackupFileName(safeName)) {
                pruneInternalAutoBackups(MAX_AUTO_BACKUPS)
            }
        } catch (_: Exception) {
        }

        if (safeName.startsWith("pre_v3_migration_")) {
            return PersistentSaveResult(
                ok = savedToInternal,
                savedToDevice = false,
                savedToSaf = false,
                savedToDownloads = false,
                savedToInternal = savedToInternal,
                fileName = safeName,
                locationLabel = "internal"
            )
        }

        var savedToSaf = false
        var safLabel = ""
        val treeUri = getPersistedBackupTreeUri()
        if (treeUri != null) {
            savedToSaf = writeJsonToSafTree(treeUri, safeName, jsonBytes, pruneAutoBackups)
            if (savedToSaf) {
                safLabel = context.getSharedPreferences(BACKUP_PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_BACKUP_TREE_LABEL, null)
                    ?.takeIf { it.isNotBlank() } ?: resolveTreeFolderLabel(treeUri)
            }
        }

        val skipDuplicateDownloads = treeUri != null && savedToSaf && isTreePointingToDownloadsAppFolder(treeUri)
        val savedToDownloads = if (!skipDuplicateDownloads) {
            writeJsonToMediaStoreDownloads(safeName, jsonBytes, pruneAutoBackups)
        } else false

        val savedToDevice = savedToSaf || savedToDownloads
        val downloadsLabel = "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOADS_SUBFOLDER"
        val locationLabel = when {
            savedToSaf && savedToDownloads -> "$safLabel + $downloadsLabel"
            savedToSaf -> safLabel
            savedToDownloads -> downloadsLabel
            else -> "internal"
        }
        return PersistentSaveResult(
            ok = savedToDevice || savedToInternal,
            savedToDevice = savedToDevice,
            savedToSaf = savedToSaf,
            savedToDownloads = savedToDownloads,
            savedToInternal = savedToInternal,
            fileName = safeName,
            locationLabel = locationLabel
        )
    }

    fun listAllBackups(): List<BackupEntryInfo> {
        val byName = LinkedHashMap<String, BackupEntryInfo>()

        val treeUri = getPersistedBackupTreeUri()
        if (treeUri != null) {
            val safLabel = resolveTreeFolderLabel(treeUri)
            for (entry in listSafJsonChildren(treeUri)) {
                if (entry.name.startsWith("pre_v3_migration_")) continue
                byName[entry.name] = BackupEntryInfo(
                    name = entry.name,
                    time = entry.lastModified,
                    size = entry.size,
                    persistent = true,
                    source = "saf",
                    location = safLabel
                )
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
                for (folder in listOf(DOWNLOADS_SUBFOLDER, LEGACY_DOWNLOADS_SUBFOLDER)) {
                    val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$folder"
                    val args = arrayOf("%.json", "$relPath%")
                    context.contentResolver.query(
                        collection,
                        arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.SIZE),
                        selection,
                        args,
                        "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                    )?.use { cursor ->
                        val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                        val modIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                        val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                        while (cursor.moveToNext()) {
                            val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                            if (name.isNullOrBlank() || name.startsWith("pre_v3_migration_")) continue
                            val modMs = (if (modIdx >= 0) cursor.getLong(modIdx) else 0L) * 1000L
                            val sz = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                            if (!byName.containsKey(name)) {
                                byName[name] = BackupEntryInfo(
                                    name = name,
                                    time = modMs,
                                    size = sz,
                                    persistent = true,
                                    source = "downloads",
                                    location = relPath
                                )
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        val dir = getAutoBackupDir()
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".json", ignoreCase = true) } ?: emptyList()
        for (f in files) {
            if (!byName.containsKey(f.name) && !f.name.startsWith("pre_v3_migration_")) {
                byName[f.name] = BackupEntryInfo(
                    name = f.name,
                    time = f.lastModified(),
                    size = f.length(),
                    persistent = false,
                    source = "internal",
                    location = "internal"
                )
            }
        }

        return byName.values.sortedWith(
            compareByDescending<BackupEntryInfo> { it.time }.thenByDescending { it.name }
        )
    }

    fun readBackup(fileName: String): String {
        val safeName = File(fileName).name
        if (safeName.isBlank()) return ""

        val treeUri = getPersistedBackupTreeUri()
        if (treeUri != null) {
            val safEntry = listSafJsonChildren(treeUri).firstOrNull { it.name == safeName }
            if (safEntry != null) {
                val txt = readTextFromContentUri(safEntry.docUri)
                if (!txt.isNullOrBlank()) return txt
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
                for (folder in listOf(DOWNLOADS_SUBFOLDER, LEGACY_DOWNLOADS_SUBFOLDER)) {
                    val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$folder"
                    val args = arrayOf(safeName, "$relPath%")
                    context.contentResolver.query(
                        collection,
                        arrayOf(MediaStore.MediaColumns._ID),
                        selection,
                        args,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                            val txt = readTextFromContentUri(uri)
                            if (!txt.isNullOrBlank()) return txt
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        return try {
            val f = File(getAutoBackupDir(), safeName)
            if (f.exists() && f.length() <= MAX_RESTORE_JSON_BYTES.toLong()) {
                f.readText(Charsets.UTF_8)
            } else ""
        } catch (_: Exception) {
            ""
        }
    }

    fun deleteBackup(fileName: String): Boolean {
        val safeName = File(fileName).name
        if (safeName.isBlank()) return false
        var anyDeleted = false

        val treeUri = getPersistedBackupTreeUri()
        if (treeUri != null) {
            val safEntry = listSafJsonChildren(treeUri).firstOrNull { it.name == safeName }
            if (safEntry != null) {
                try {
                    if (DocumentsContract.deleteDocument(context.contentResolver, safEntry.docUri)) {
                        anyDeleted = true
                    }
                } catch (_: Exception) {
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
                for (folder in listOf(DOWNLOADS_SUBFOLDER, LEGACY_DOWNLOADS_SUBFOLDER)) {
                    val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$folder"
                    val args = arrayOf(safeName, "$relPath%")
                    if (context.contentResolver.delete(collection, selection, args) > 0) {
                        anyDeleted = true
                    }
                }
            } catch (_: Exception) {
            }
        }

        try {
            val f = File(getAutoBackupDir(), safeName)
            if (f.exists() && f.delete()) anyDeleted = true
        } catch (_: Exception) {
        }

        return anyDeleted
    }

    fun writeJsonToUri(uri: Uri, jsonContent: String): Pair<Boolean, String> {
        val ok = try {
            context.contentResolver.openOutputStream(uri, "wt")?.use { os ->
                os.write(jsonContent.toByteArray(Charsets.UTF_8))
                os.flush()
            } != null
        } catch (_: Exception) {
            false
        }
        val name = queryDisplayName(uri) ?: "naqdi-backup.json"
        return ok to name
    }

    fun readTextFromContentUri(uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { ins ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = ins.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_RESTORE_JSON_BYTES) return null
                    out.write(buf, 0, read)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun createShareJsonIntent(fileName: String, jsonContent: String): Intent? {
        return try {
            val safe = sanitizeBackupFileName(fileName, "naqdi-backup.json")
            val f = File(SharedExportsCache.getDir(context), safe)
            f.writeText(jsonContent, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fp", f)
            Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun getPersistedBackupTreeUri(): Uri? {
        val prefs = context.getSharedPreferences(BACKUP_PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_BACKUP_TREE_URI, null) ?: return null
        val uri = try { Uri.parse(raw) } catch (_: Exception) { null } ?: return null
        val hasPerm = try {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
        } catch (_: Exception) { false }
        if (!hasPerm) {
            prefs.edit().remove(KEY_BACKUP_TREE_URI).remove(KEY_BACKUP_TREE_LABEL).apply()
            return null
        }
        return uri
    }

    private fun resolveTreeFolderLabel(treeUri: Uri): String {
        try {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            context.contentResolver.query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { return it } }
            val cleaned = treeDocId.substringAfter(':', treeDocId).trim('/')
            if (cleaned.isNotBlank()) return cleaned
        } catch (_: Exception) {
        }
        return treeUri.lastPathSegment ?: "BackupFolder"
    }

    private fun isTreePointingToDownloadsAppFolder(treeUri: Uri): Boolean {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri).trim('/')
            listOf(DOWNLOADS_SUBFOLDER, LEGACY_DOWNLOADS_SUBFOLDER).any { folder ->
                docId.endsWith(":Download/$folder", ignoreCase = true) ||
                    docId.endsWith("/Download/$folder", ignoreCase = true) ||
                    docId.endsWith(":Downloads/$folder", ignoreCase = true) ||
                    docId.endsWith("/Downloads/$folder", ignoreCase = true)
            }
        } catch (_: Exception) {
            false
        }
    }

    private data class SafChildEntry(val docUri: Uri, val name: String, val lastModified: Long, val size: Long)

    private fun listSafJsonChildren(treeUri: Uri): List<SafChildEntry> {
        val result = mutableListOf<SafChildEntry>()
        try {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    val docId = if (idIdx >= 0) cursor.getString(idIdx) else null
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                    if (docId.isNullOrBlank() || name.isNullOrBlank()) continue
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    if (!name.endsWith(".json", ignoreCase = true)) continue
                    result.add(
                        SafChildEntry(
                            docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                            name = name,
                            lastModified = if (modIdx >= 0) cursor.getLong(modIdx) else 0L,
                            size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun pruneAllAutoBackups(maxKeep: Int = MAX_AUTO_BACKUPS): PruneAutoBackupsResult {
        val safeMax = maxKeep.coerceAtLeast(1)
        val deletedNames = linkedSetOf<String>()

        deletedNames.addAll(pruneInternalAutoBackups(safeMax))

        val treeUri = getPersistedBackupTreeUri()
        if (treeUri != null) {
            deletedNames.addAll(pruneSafAutoBackups(treeUri, safeMax))
        }

        val (mediaDeletedNames, undeletableCount) = pruneMediaStoreAutoBackups(safeMax)
        deletedNames.addAll(mediaDeletedNames)

        val remainingAuto = listAllBackups().count { isAutoBackupFileName(it.name) }
        return PruneAutoBackupsResult(
            deletedCount = deletedNames.size,
            remainingAutoCount = remainingAuto,
            undeletableExternalCount = undeletableCount
        )
    }

    private fun pruneInternalAutoBackups(maxKeep: Int = MAX_AUTO_BACKUPS): List<String> {
        val deleted = mutableListOf<String>()
        try {
            val dir = getAutoBackupDir()
            val files = dir.listFiles()
                ?.filter { it.isFile && isAutoBackupFileName(it.name) }
                ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
                ?: emptyList()
            if (files.size > maxKeep) {
                files.drop(maxKeep).forEach { f ->
                    if (try { f.delete() } catch (_: Exception) { false }) {
                        deleted.add(f.name)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return deleted
    }

    private fun pruneSafAutoBackups(treeUri: Uri, maxKeep: Int = MAX_AUTO_BACKUPS): List<String> {
        val deleted = mutableListOf<String>()
        try {
            val autoFiles = listSafJsonChildren(treeUri)
                .filter { isAutoBackupFileName(it.name) }
                .sortedWith(compareByDescending<SafChildEntry> { it.lastModified }.thenByDescending { it.name })
            if (autoFiles.size > maxKeep) {
                autoFiles.drop(maxKeep).forEach { entry ->
                    val ok = try {
                        DocumentsContract.deleteDocument(context.contentResolver, entry.docUri)
                    } catch (_: Exception) {
                        false
                    }
                    if (ok) deleted.add(entry.name)
                }
            }
        } catch (_: Exception) {
        }
        return deleted
    }

    private fun writeJsonToSafTree(treeUri: Uri, safeName: String, jsonBytes: ByteArray, pruneAutoBackups: Boolean): Boolean {
        return try {
            val existing = listSafJsonChildren(treeUri).firstOrNull { it.name == safeName }
            val targetUri = existing?.docUri ?: DocumentsContract.createDocument(
                context.contentResolver,
                DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri)),
                "application/json",
                safeName
            ) ?: return false
            context.contentResolver.openOutputStream(targetUri, "wt")?.use { os ->
                os.write(jsonBytes)
                os.flush()
            } ?: return false
            if (pruneAutoBackups && isAutoBackupFileName(safeName)) {
                pruneSafAutoBackups(treeUri, MAX_AUTO_BACKUPS)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun writeJsonToMediaStoreDownloads(safeName: String, jsonBytes: ByteArray, pruneAutoBackups: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOADS_SUBFOLDER"
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            val args = arrayOf(safeName, "$relPath%")
            var existingUri: Uri? = null
            context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), selection, args, null)?.use { c ->
                if (c.moveToFirst()) existingUri = ContentUris.withAppendedId(collection, c.getLong(0))
            }
            if (existingUri != null) {
                val overwritten = try {
                    context.contentResolver.openOutputStream(existingUri!!, "wt")?.use { os ->
                        os.write(jsonBytes)
                        os.flush()
                        true
                    } ?: false
                } catch (_: Exception) {
                    try { context.contentResolver.delete(existingUri!!, null, null) } catch (_: Exception) {}
                    false
                }
                if (overwritten) {
                    if (pruneAutoBackups && isAutoBackupFileName(safeName)) {
                        pruneMediaStoreAutoBackups(MAX_AUTO_BACKUPS)
                    }
                    return true
                }
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val itemUri = context.contentResolver.insert(collection, values) ?: return false
            val wroteOk = try {
                context.contentResolver.openOutputStream(itemUri, "w")?.use { os ->
                    os.write(jsonBytes)
                    os.flush()
                    true
                } ?: false
            } catch (_: Exception) { false }
            if (wroteOk) {
                context.contentResolver.update(itemUri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                if (pruneAutoBackups && isAutoBackupFileName(safeName)) {
                    pruneMediaStoreAutoBackups(MAX_AUTO_BACKUPS)
                }
                true
            } else {
                try { context.contentResolver.delete(itemUri, null, null) } catch (_: Exception) {}
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private data class MediaStoreAutoItem(val uri: Uri, val displayName: String, val dateModified: Long)

    private fun pruneMediaStoreAutoBackups(maxKeep: Int = MAX_AUTO_BACKUPS): Pair<List<String>, Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList<String>() to 0
        val deleted = mutableListOf<String>()
        var undeletable = 0
        try {
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val selection = "(${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?) AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            val items = mutableListOf<MediaStoreAutoItem>()
            for (folder in listOf(DOWNLOADS_SUBFOLDER, LEGACY_DOWNLOADS_SUBFOLDER)) {
                val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$folder"
                val args = arrayOf("naqdi-autobackup-%.json", "hesabaty-autobackup-%.json", "$relPath%")
                context.contentResolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_MODIFIED),
                    selection,
                    args,
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )?.use { c ->
                    val idIdx = c.getColumnIndex(MediaStore.MediaColumns._ID)
                    val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val modIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    while (c.moveToNext()) {
                        if (idIdx < 0) continue
                        val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else ""
                        if (!isAutoBackupFileName(name)) continue
                        items.add(
                            MediaStoreAutoItem(
                                uri = ContentUris.withAppendedId(collection, c.getLong(idIdx)),
                                displayName = name,
                                dateModified = if (modIdx >= 0) c.getLong(modIdx) else 0L
                            )
                        )
                    }
                }
            }
            val sorted = items.sortedWith(
                compareByDescending<MediaStoreAutoItem> { it.dateModified }.thenByDescending { it.displayName }
            )
            if (sorted.size > maxKeep) {
                sorted.drop(maxKeep).forEach { item ->
                    val rows = try {
                        context.contentResolver.delete(item.uri, null, null)
                    } catch (_: SecurityException) {
                        0
                    } catch (_: Exception) {
                        0
                    }
                    if (rows > 0) {
                        deleted.add(item.displayName)
                    } else {
                        undeletable++
                    }
                }
            }
        } catch (_: Exception) {
        }
        return deleted to undeletable
    }

    private fun syncInternalBackupsToSafTree(treeUri: Uri) {
        try {
            pruneInternalAutoBackups(MAX_AUTO_BACKUPS)
            val dir = getAutoBackupDir()
            val allFiles = dir.listFiles()?.filter {
                it.isFile && it.name.endsWith(".json", ignoreCase = true) && !it.name.startsWith("pre_v3_migration_")
            } ?: return
            val manualFiles = allFiles.filterNot { isAutoBackupFileName(it.name) }
            val newestAutoFiles = allFiles
                .filter { isAutoBackupFileName(it.name) }
                .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
                .take(MAX_AUTO_BACKUPS)
            val existingNames = listSafJsonChildren(treeUri).map { it.name }.toSet()
            for (f in (manualFiles + newestAutoFiles)) {
                if (f.name !in existingNames) {
                    writeJsonToSafTree(treeUri, f.name, f.readBytes(), pruneAutoBackups = false)
                }
            }
            pruneSafAutoBackups(treeUri, MAX_AUTO_BACKUPS)
        } catch (_: Exception) {
        }
    }
}
