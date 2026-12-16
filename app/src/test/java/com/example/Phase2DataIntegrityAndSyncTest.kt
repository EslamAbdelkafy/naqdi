package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AccountModel
import com.example.data.MoneyTrackerState
import com.example.data.MtAccount
import com.example.data.NaqdiAppState
import com.example.data.SmsReviewItem
import com.example.data.SmsSyncEngine
import com.example.platform.ExportManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Phase2DataIntegrityAndSyncTest {

    @Test
    fun csvImport_rejectsInfinityNaNAndInvalidDates() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val mgr = ExportManager(ctx)
        val csv = """
            Type,Direction,Scope,Category,Amount,Date,Note,Counterparty
            expense,,,طعام,Infinity,2026-11-10,Should reject infinity,
            expense,,,طعام,NaN,2026-11-10,Should reject NaN,
            expense,,,طعام,-50,2026-11-10,Should reject negative,
            expense,,,طعام,150.5,not-a-date,Valid amount bad date,
            income,,,راتب,3000,2026-11-12,Valid row,
        """.trimIndent()

        val rows = mgr.parseCsvImport(csv)
        assertEquals(2, rows.size)
        assertEquals(150.5, rows[0].amount, 0.001)
        assertTrue("Invalid date must fall back to valid ISO yyyy-MM-dd", Regex("""^\d{4}-\d{2}-\d{2}$""").matches(rows[0].date))
        assertEquals("2026-11-12", rows[1].date)
        assertEquals("income", rows[1].type)
    }

    @Test
    fun moneyTrackerIngestion_blocksMismatchAndNeedsReviewEvents() {
        val mainAcc = AccountModel(
            id = "acc_bm",
            name = "بنك مصر",
            accountType = "bank_wallet",
            bankId = "BANQUE_MISR",
            smsSyncEnabled = true
        )
        val mtAcc = MtAccount(
            id = "mt_bm",
            bankId = "BANQUE_MISR",
            linkedAccId = "acc_bm",
            name = "بنك مصر",
            senderId = "Banque Misr",
            last4 = "1234",
            openingBalance = 1000.0,
            createdAt = 1_700_000_000_000L
        )
        val baseState = NaqdiAppState(
            cur = "acc_bm",
            accounts = listOf(mainAcc),
            mt = MoneyTrackerState(installedAt = 1_700_000_000_000L, accounts = listOf(mtAcc))
        )

        val mismatchEv = SmsReviewItem(
            id = "ev_mismatch",
            confidence = "CONFIDENT_AUTO",
            institutionId = "BANQUE_MISR",
            canonicalSender = "Banque Misr",
            rawOriginatingAddress = "BM",
            senderTrusted = true,
            txType = "expense",
            amount = 100.0,
            postBalanceSnapshot = 500.0,
            arithmeticStatus = "MISMATCH",
            txDateIso = "2026-11-18",
            effectiveSmsTimestamp = 1_700_000_500_000L,
            fingerprint = "fp_mismatch"
        )
        val outMismatch = SmsSyncEngine.ingestSingleEvent(baseState, mismatchEv)
        assertEquals(SmsSyncEngine.IngestStatus.QUEUED_FOR_REVIEW, outMismatch.status)
        assertTrue("MISMATCH event must not auto-post to MoneyTracker", outMismatch.state.mt.tx.isEmpty())

        val learningEv = mismatchEv.copy(
            id = "ev_review",
            confidence = "NEEDS_USER_REVIEW",
            arithmeticStatus = "MATCHED",
            fingerprint = "fp_review"
        )
        val outReview = SmsSyncEngine.ingestSingleEvent(baseState, learningEv)
        assertEquals(SmsSyncEngine.IngestStatus.QUEUED_FOR_REVIEW, outReview.status)
        assertTrue("NEEDS_USER_REVIEW event must not auto-post to MoneyTracker", outReview.state.mt.tx.isEmpty())
    }

    @Test
    fun moneyTrackerIngestion_preservesTransferTypeWhenSyncingToMainAccount() {
        val mainAcc = AccountModel(
            id = "acc_ip",
            name = "إنستاباي",
            accountType = "bank_wallet",
            bankId = "INSTAPAY",
            smsSyncEnabled = true
        )
        val mtAcc = MtAccount(
            id = "mt_ip",
            bankId = "INSTAPAY",
            linkedAccId = "acc_ip",
            name = "إنستاباي",
            senderId = "InstaPay",
            last4 = "",
            openingBalance = 2000.0,
            createdAt = 1_700_000_000_000L
        )
        val baseState = NaqdiAppState(
            cur = "acc_ip",
            accounts = listOf(mainAcc),
            mt = MoneyTrackerState(installedAt = 1_700_000_000_000L, accounts = listOf(mtAcc))
        )
        val transferEv = SmsReviewItem(
            id = "ev_tr",
            confidence = "CONFIDENT_AUTO",
            institutionId = "INSTAPAY",
            canonicalSender = "InstaPay",
            rawOriginatingAddress = "InstaPay",
            senderTrusted = true,
            txType = "transfer",
            transferDir = "out",
            amount = 250.0,
            postBalanceSnapshot = 1750.0,
            arithmeticStatus = "MATCHED",
            counterparty = "أحمد علي",
            txDateIso = "2026-11-18",
            effectiveSmsTimestamp = 1_700_000_600_000L,
            fingerprint = "fp_tr_1",
            summaryNoteAr = "تحويل صادر عبر إنستاباي"
        )
        val out = SmsSyncEngine.ingestSingleEvent(baseState, transferEv)
        assertEquals(SmsSyncEngine.IngestStatus.AUTO_APPLIED, out.status)
        val syncedMainTx = out.state.accounts.first { it.id == "acc_ip" }.tx.single()
        assertEquals("transfer", syncedMainTx.type)
        assertEquals("out", syncedMainTx.dir)
        assertEquals("external", syncedMainTx.transferScope)
        assertEquals("تحويل", syncedMainTx.cat)
        assertEquals("أحمد علي", syncedMainTx.externalParty)
    }

    @Test
    fun bankRegistrySync_supportsWalletsWithoutLast4AndExcludesUntrustedSenders() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val payload = JSONObject().apply {
            put("banks", JSONArray().apply {
                put(JSONObject().apply {
                    put("id", "CUSTOM_LEARNING_BANK")
                    put("name", "بنك تجريبي")
                    put("builtIn", false)
                    put("boundSenders", JSONArray(listOf("LEARNING_SENDER")))
                    put("trusted", false)
                    put("confirmedCount", 1)
                })
            })
            put("linkedAccounts", JSONArray().apply {
                put(JSONObject().apply {
                    put("accountId", "acc_vf_cash")
                    put("bankId", "VODAFONE_CASH")
                    put("last4", "")
                    put("lastKnownBalance", 543.93)
                })
            })
            put("rejectedSenderBindings", JSONArray())
        }

        assertTrue(SmsLocalStore.syncBankRegistryJson(ctx, payload.toString()))

        val linked = SmsLocalStore.getLinkedAccounts(ctx)
        val vf = linked.firstOrNull { it.accountId == "acc_vf_cash" }
        assertTrue("Vodafone Cash wallet without last4 must be preserved in linkedAccounts", vf != null)
        assertEquals(543.93, vf!!.lastKnownBalance!!, 0.001)

        val approved = SmsLocalStore.getApprovedSenderBindings(ctx)
        assertFalse(
            "Untrusted learning-mode bank sender must NOT be auto-promoted to approvedSenders",
            approved.containsKey("LEARNING_SENDER") || approved.containsKey("LEARNINGSENDER")
        )
    }

    @Test
    fun csvImport_handlesMultilineQuotedNotesAndPreservesInternalTransferParty() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val mgr = ExportManager(ctx)
        val csv = "Type,Direction,Scope,Category,Amount,Date,Note,Counterparty\n" +
            "expense,,,طعام,١٢٥.٥,\"2026-11-10\",\"سطر أول\nسطر ثاني\",\"\"\n" +
            "transfer,out,internal,تحويل,500,2026-11-11,تحويل للبنك,بنك مصر\n"

        val rows = mgr.parseCsvImport(csv)
        assertEquals(2, rows.size)
        assertEquals(125.5, rows[0].amount, 0.001)
        assertTrue(rows[0].note.contains("سطر أول") && rows[0].note.contains("سطر ثاني"))
        assertEquals("transfer", rows[1].type)
        assertEquals("internal", rows[1].transferScope)
        assertEquals("بنك مصر", rows[1].toAccName)
    }

    @Test
    fun financeCalculator_hsNeverOverflowsNegativeAndDaysBetweenIsDstSafe() {
        val longIds = listOf("d_1794935820000_abcdef123456", "very_long_debt_identifier_with_unicode_عربي_٩٨٧٦٥٤")
        for (id in longIds) {
            val h = com.example.data.FinanceCalculator.hs(id)
            assertTrue("hs($id) must be >= 10, got $h", h >= 10)
        }
        assertEquals(2, com.example.data.FinanceCalculator.daysBetweenIso("2026-04-23", "2026-04-25"))
        assertEquals(365, com.example.data.FinanceCalculator.daysBetweenIso("2026-01-01", "2027-01-01"))
    }
}
