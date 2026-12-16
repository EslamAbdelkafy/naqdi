package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.platform.BackupStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmsDismissAndAutoBackupRetentionTest {

    private lateinit var app: Application

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        SmsLocalStore.clearAllSmsData(app)
        File(app.filesDir, "autobackups").deleteRecursively()
    }

    @Test
    fun `pattern signature matches same template with different amounts dates and refs but differentiates other templates`() {
        val msg1 = "تم خصم مصاريف إدارية 25.50 ج.م من بطاقة ****1234 بتاريخ 2026-11-20 الساعة 10:15 مرجع REF9981A"
        val msg2 = "تم خصم مصاريف اداريه 40 ج.م من بطاقة ****5678 بتاريخ 2026-11-24 الساعة 18:45 مرجع REF1122B"
        val diffTemplateSameSender = "تم سحب نقدي بمبلغ 1000 ج.م من ماكينة ATM بتاريخ 2026-11-24 والرصيد المتاح 5000 ج.م"

        val sig1 = SmsParserEngine.computePatternSignature("CIB", msg1)
        val sig2 = SmsParserEngine.computePatternSignature("CIB", msg2)
        val sigDiffTemplate = SmsParserEngine.computePatternSignature("CIB", diffTemplateSameSender)
        val sigDiffSender = SmsParserEngine.computePatternSignature("NBE", msg1)

        assertTrue(sig1.startsWith("pat:"))
        assertEquals("Same sender + same template should produce identical pattern signature", sig1, sig2)
        assertNotEquals("Different template from same sender must NOT be suppressed", sig1, sigDiffTemplate)
        assertNotEquals("Different sender with same text must have distinct pattern signature", sig1, sigDiffSender)
    }

    @Test
    fun `dismissing SMS suppresses same message and same pattern while allowing other templates from same sender`() {
        val ignoredBody1 = "تنبيه: تم خصم رسوم خدمة شهرية 15 ج.م بتاريخ 2026-11-01 مرجع TX1001"
        val ignoredBody2 = "تنبيه: تم خصم رسوم خدمة شهرية 20 ج.م بتاريخ 2026-11-24 مرجع TX2002"
        val legitOtherBody = "تم سحب نقدي بمبلغ 500 ج.م من ماكينة ATM بتاريخ 2026-11-24 رصيدك المتاح 4500 ج.م"

        val parsed1 = SmsParserEngine.parseSms(
            rawOrigin = "CIB",
            rawBody = ignoredBody1,
            smsTimestampMillis = 1_730_000_000_000L
        )
        assertNotEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, parsed1.confidence)
        assertTrue(parsed1.patternSignature.startsWith("pat:"))

        // First time it is allowed into queue
        val firstId = SmsLocalStore.enqueueParsedSmsEvent(app, parsed1, ignoredBody1)
        assertNotNull(firstId)

        // User taps "تجاهل" (Dismiss) -> record exact fingerprint + pattern signature and purge event
        SmsLocalStore.recordDismissedSms(
            ctx = app,
            fingerprint = parsed1.fingerprint,
            patternSignature = parsed1.patternSignature,
            senderOrigin = parsed1.rawOriginatingAddress
        )
        SmsLocalStore.ackAndPurgeEvent(app, firstId)
        assertEquals(1, SmsLocalStore.getDismissedPatternCount(app))

        // Verify privacy: raw SMS text must NEVER be persisted in dismissed patterns store
        val dismissedFile = File(app.noBackupFilesDir ?: app.filesDir, "sms_dismissed_patterns.json")
        assertTrue(dismissedFile.exists())
        val rawStored = dismissedFile.readText(Charsets.UTF_8)
        assertFalse("Dismissed file must never contain raw SMS text", rawStored.contains("رسوم خدمة"))
        assertFalse("Dismissed file must never contain reference numbers", rawStored.contains("TX1001"))

        // Second SMS with same template (new date, amount, ref) from same sender must be suppressed!
        val parsed2 = SmsParserEngine.parseSms(
            rawOrigin = "CIB",
            rawBody = ignoredBody2,
            smsTimestampMillis = 1_732_000_000_000L
        )
        assertEquals(parsed1.patternSignature, parsed2.patternSignature)
        assertTrue(SmsLocalStore.isDismissedSms(app, parsed2.fingerprint, parsed2.patternSignature))
        assertNull("Recurring SMS of dismissed pattern must not be enqueued", SmsLocalStore.enqueueParsedSmsEvent(app, parsed2, ignoredBody2))

        // Different legitimate SMS template from the SAME sender ("CIB") must still pass through!
        val parsedOther = SmsParserEngine.parseSms(
            rawOrigin = "CIB",
            rawBody = legitOtherBody,
            smsTimestampMillis = 1_732_100_000_000L
        )
        assertNotEquals(parsed1.patternSignature, parsedOther.patternSignature)
        assertFalse(SmsLocalStore.isDismissedSms(app, parsedOther.fingerprint, parsedOther.patternSignature))
        assertNotNull("Other message template from same sender must still be enqueued", SmsLocalStore.enqueueParsedSmsEvent(app, parsedOther, legitOtherBody))

        // Resetting dismissed patterns restores acceptance
        SmsLocalStore.clearDismissedSmsPatterns(app)
        assertEquals(0, SmsLocalStore.getDismissedPatternCount(app))
        assertFalse(SmsLocalStore.isDismissedSms(app, parsed2.fingerprint, parsed2.patternSignature))
        assertNotNull(SmsLocalStore.enqueueParsedSmsEvent(app, parsed2, ignoredBody2))
    }

    @Test
    fun `auto backups strictly cap at 3 daily snapshots overwrite same day and protect manual backups`() {
        val manager = BackupStorageManager(app)
        val dir = File(app.filesDir, "autobackups")
        dir.mkdirs()

        // Create a manual backup and a pre-migration backup that must NEVER be pruned
        val manualSave = manager.saveBackup("naqdi-backup-2026-11-01.json", """{"v":1}""", pruneAutoBackups = false)
        assertTrue(manualSave.ok)
        val preMigSave = manager.saveBackup("pre_v3_migration_1000.json", """{"v":1}""", pruneAutoBackups = false)
        assertTrue(preMigSave.ok)

        // Simulate 5 different days of auto-backups
        val days = listOf("2026-11-20", "2026-11-21", "2026-11-22", "2026-11-23", "2026-11-24")
        days.forEachIndexed { idx, day ->
            val name = "naqdi-autobackup-$day.json"
            manager.saveBackup(name, """{"day":"$day"}""", pruneAutoBackups = true)
            // Ensure deterministic ascending mtimes across days
            File(dir, name).setLastModified(1_732_000_000_000L + idx * 86_400_000L)
        }
        // Re-save latest day (same-day overwrite) -> must keep strictly 3 auto-backups
        manager.saveBackup("naqdi-autobackup-2026-11-24.json", """{"day":"2026-11-24","updated":true}""", pruneAutoBackups = true)

        val autoFiles = dir.listFiles()?.filter { BackupStorageManager.isAutoBackupFileName(it.name) } ?: emptyList()
        assertEquals(
            "Must keep strictly MAX_AUTO_BACKUPS (3) daily auto-backups",
            BackupStorageManager.MAX_AUTO_BACKUPS,
            autoFiles.size
        )
        val keptNames = autoFiles.map { it.name }.toSet()
        assertTrue(keptNames.contains("naqdi-autobackup-2026-11-24.json"))
        assertTrue(keptNames.contains("naqdi-autobackup-2026-11-23.json"))
        assertTrue(keptNames.contains("naqdi-autobackup-2026-11-22.json"))
        assertFalse(keptNames.contains("naqdi-autobackup-2026-11-20.json"))
        assertFalse(keptNames.contains("naqdi-autobackup-2026-11-21.json"))

        // Verify same-day overwrite updated content in place
        val todayText = File(dir, "naqdi-autobackup-2026-11-24.json").readText(Charsets.UTF_8)
        assertTrue(todayText.contains("\"updated\":true"))

        // Verify manual & migration backups were untouched
        assertTrue("Manual backup must never be auto-pruned", File(dir, "naqdi-backup-2026-11-01.json").exists())
        assertTrue("Migration safety backup must never be auto-pruned", File(dir, "pre_v3_migration_1000.json").exists())
    }

    @Test
    fun `pruneAllAutoBackups cleans up legacy and accumulated auto backups down to 3`() {
        val manager = BackupStorageManager(app)
        val dir = File(app.filesDir, "autobackups")
        dir.mkdirs()

        // Seed 7 accumulated legacy + current auto-backups + 1 manual backup
        val seeded = listOf(
            "hesabaty-autobackup-2026-10-01.json" to 1_727_700_000_000L,
            "hesabaty-autobackup-2026-10-05.json" to 1_728_100_000_000L,
            "naqdi-autobackup-2026-11-10.json" to 1_731_200_000_000L,
            "naqdi-autobackup-2026-11-15.json" to 1_731_600_000_000L,
            "naqdi-autobackup-2026-11-22.json" to 1_732_200_000_000L,
            "naqdi-autobackup-2026-11-23.json" to 1_732_300_000_000L,
            "naqdi-autobackup-2026-11-24.json" to 1_732_400_000_000L
        )
        seeded.forEach { (name, ts) ->
            val f = File(dir, name)
            f.writeText("""{"name":"$name"}""")
            f.setLastModified(ts)
        }
        File(dir, "naqdi-backup-2026-10-01.json").writeText("""{"manual":true}""")

        val result = manager.pruneAllAutoBackups()
        assertEquals(4, result.deletedCount)
        assertEquals(3, result.remainingAutoCount)
        assertTrue(File(dir, "naqdi-backup-2026-10-01.json").exists())
        assertFalse(File(dir, "hesabaty-autobackup-2026-10-01.json").exists())
        assertTrue(File(dir, "naqdi-autobackup-2026-11-24.json").exists())
    }
}
