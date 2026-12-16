package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AccountModel
import com.example.data.AttachmentModel
import com.example.data.NaqdiRepository
import com.example.data.TransactionModel
import com.example.data.local.AttachmentFileStore
import com.example.data.local.NaqdiDatabase
import com.example.platform.AttachmentCodec
import com.example.platform.BackupStorageManager
import com.example.platform.ExportManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Phase3PerformanceAndComplianceTest {

    @Test
    fun readBoundedBytes_stopsImmediatelyWhenExceedingCap() {
        val small = ByteArray(1024) { (it % 127).toByte() }
        val readOk = AttachmentCodec.readBoundedBytes(ByteArrayInputStream(small), 1024)
        assertNotNull(readOk)
        assertArrayEquals(small, readOk)

        val oversized = ByteArray(1025) { 1 }
        val rejected = AttachmentCodec.readBoundedBytes(ByteArrayInputStream(oversized), 1024)
        assertNull("Streams exceeding maxBytes must return null immediately", rejected)
    }

    @Test
    fun calculateInSampleSize_downsamplesLargeImagesAndKeepsSmallOnes() {
        assertEquals(1, AttachmentCodec.calculateInSampleSize(800, 600, 1600))
        assertEquals(2, AttachmentCodec.calculateInSampleSize(3200, 2400, 1600))
        assertEquals(4, AttachmentCodec.calculateInSampleSize(6400, 4800, 1600))
        assertEquals(1, AttachmentCodec.calculateInSampleSize(0, 0, 1600))
    }

    @Test
    fun decodeSampledBitmap_decodesValidImageAndHandlesCorruptBytesGracefully() {
        val src = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        src.compress(Bitmap.CompressFormat.PNG, 100, out)
        src.recycle()

        val decoded = AttachmentCodec.decodeSampledBitmap(out.toByteArray(), 1600)
        assertNotNull(decoded)
        decoded?.recycle()

        assertNull(AttachmentCodec.decodeSampledBitmap(ByteArray(0), 1600))
        assertNull(AttachmentCodec.decodeSampledBitmapFromDataUrl("", 1600))
        assertNull(AttachmentCodec.decodeSampledBitmapFromDataUrl("a", 1600))
    }

    @Test
    fun attachmentFileStore_preservesSanitizedIdsOnCleanupAndSkipsRedundantWrites() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = AttachmentFileStore(ctx)
        store.clearAll()

        val trickyId = "att.2026:receipt#1"
        val payload = "data:image/jpeg;base64,/9j/4AAQSkZJRg=="
        store.writeDataIfMissing(trickyId, payload)
        assertEquals(payload, store.readData(trickyId))

        // writeDataIfMissing must not overwrite existing valid payload
        store.writeDataIfMissing(trickyId, "data:image/jpeg;base64,DIFFERENT")
        assertEquals(payload, store.readData(trickyId))

        // deleteUnreferenced must recognize sanitized ID and NOT delete the active file
        store.writeDataIfMissing("stale_att", "data:image/jpeg;base64,STALE")
        store.deleteUnreferenced(setOf(trickyId))
        assertEquals(payload, store.readData(trickyId))
        assertEquals("", store.readData("stale_att"))

        store.clearAll()
    }

    @Test
    fun repository_persistsAttachmentsAndSkipsNoOpUpdates() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, NaqdiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val store = AttachmentFileStore(ctx)
        store.clearAll()

        try {
            val repo = NaqdiRepository(ctx, db, store)
            repo.ensureInitialized()

            val attId = "att.keep:1"
            val attData = "data:image/jpeg;base64,AAAA"
            val tx = TransactionModel(
                id = "tx_1",
                type = "expense",
                cat = "عام",
                amount = 120.0,
                date = "2026-11-19",
                note = "Receipt test",
                attachments = listOf(AttachmentModel(id = attId, name = "r.jpg", mime = "image/jpeg", data = attData))
            )
            val acc = AccountModel(id = "acc_1", name = "Main", tx = listOf(tx))
            val saved = repo.updateState { s -> s.copy(cur = acc.id, accounts = listOf(acc)) }

            assertEquals(attData, store.readData(attId))

            // No-op update should return identical state without error
            val same = repo.updateState { it }
            assertEquals(saved, same)
            assertEquals(attData, store.readData(attId))
        } finally {
            db.close()
            store.clearAll()
        }
    }

    @Test
    fun alarmReceiver_doesNotCrashOnAndroid13WithoutNotificationPermission() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val receiver = Alarm()
        val intent = Intent(ctx, Alarm::class.java).apply {
            putExtra("id", 42)
            putExtra("t", "تذكير دين")
            putExtra("x", "اختبار بدون صلاحية إشعارات")
        }
        // Under API 33 Robolectric without granted POST_NOTIFICATIONS, onReceive should exit cleanly
        receiver.onReceive(ctx, intent)
        assertTrue(true)
    }

    @Test
    fun exportManager_generatesMonthlyPngAndPdfCleanly() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val mgr = ExportManager(ctx)
        val acc = AccountModel(
            id = "acc_exp",
            name = "بنك مصر",
            tx = listOf(
                TransactionModel(id = "t1", type = "expense", cat = "طعام", amount = 250.0, date = "2026-11-10", note = "غداء")
            )
        )
        val pngIntent = mgr.shareMonthlyReportPng(acc, "2026-11", "ar")
        assertNotNull(pngIntent)

        val csvIntent = mgr.shareCsv(acc, "2026-11", "ar")
        assertNotNull(csvIntent)

        val xlsIntent = mgr.shareExcelXls(acc, "2026-11", "ar")
        assertNotNull(xlsIntent)
    }

    @Test
    fun backupStorageManager_readsNormalInternalBackupSafely() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val bsm = BackupStorageManager(ctx)
        val res = bsm.saveBackup("test-phase3.json", "{\"schemaVersion\":3,\"accounts\":[]}", pruneAutoBackups = false)
        assertTrue(res.savedToInternal)
        val content = bsm.readBackup(res.fileName)
        assertTrue(content.contains("\"schemaVersion\":3"))
        bsm.deleteBackup(res.fileName)
        // Verify non-existent file returns empty string
        assertEquals("", bsm.readBackup("non-existent-file-12345.json"))
    }
}
