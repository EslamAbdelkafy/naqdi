package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AccountModel
import com.example.data.MoneyTrackerState
import com.example.data.MtAccount
import com.example.data.NaqdiAppState
import com.example.data.NaqdiRepository
import com.example.data.ReconciliationBaseline
import com.example.data.local.NaqdiDatabase
import com.example.ui.NaqdiViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmsEndToEndSyncTest {

    private lateinit var app: Application
    private lateinit var ctx: Context

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        ctx = app.applicationContext
        SmsLocalStore.clearAllSmsData(ctx)
        runBlocking(Dispatchers.IO) {
            NaqdiDatabase.getInstance(ctx).clearAllTables()
        }
    }

    @After
    fun tearDown() {
        SmsLocalStore.clearAllSmsData(ctx)
        runBlocking(Dispatchers.IO) {
            NaqdiDatabase.getInstance(ctx).clearAllTables()
        }
    }

    @Test
    fun `syncPendingSmsEventsNow persists auto-applied Banque Misr transfer and preserves review items in single pass`() = runBlocking(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val repo = NaqdiRepository(ctx)
        repo.replaceStateFromBackup(
            NaqdiAppState(
                seenM = true,
                cur = "acc_bm",
                accounts = listOf(
                    AccountModel(
                        id = "acc_bm",
                        name = "حساب بنك مصر",
                        accountType = "bank_wallet",
                        bankId = "BANQUE_MISR",
                        institutionId = "BANQUE_MISR",
                        senderId = "Banque Misr",
                        last4 = "4821",
                        maskedIdentifier = "4821",
                        smsSyncEnabled = true,
                        createdAt = now
                    )
                )
            )
        )

        // 1. Confident Banque Misr outgoing transfer SMS with 2-minute carrier clock skew before account creation
        val parsedBm = SmsParserEngine.parseSms(
            rawOrigin = "Banque Misr",
            rawBody = "بنك مصر: تحويل لحظي بقيمة 1,250.00 ج.م من حسابكم **4821 الرصيد المتاح 8,750.00 ج.م",
            smsTimestampMillis = now - 120_000L,
            bankRegistry = SmsLocalStore.getBankRegistry(ctx),
            linkedAccounts = SmsLocalStore.getLinkedAccounts(ctx)
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, parsedBm.confidence)
        SmsLocalStore.enqueueParsedSmsEvent(ctx, parsedBm, null)

        // 2. Unverified InstaPay transfer SMS -> must land in review queue with raw body preserved
        val ipnBody = "تم استلام تحويل لحظي بقيمة 2,400.00 ج.م من محمد حسن"
        val parsedIpn = SmsParserEngine.parseSms(
            rawOrigin = "InstaPay",
            rawBody = ipnBody,
            smsTimestampMillis = now,
            bankRegistry = SmsLocalStore.getBankRegistry(ctx),
            linkedAccounts = SmsLocalStore.getLinkedAccounts(ctx)
        )
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, parsedIpn.confidence)
        val ipnEventId = SmsLocalStore.enqueueParsedSmsEvent(ctx, parsedIpn, ipnBody)!!

        val vm = NaqdiViewModel(app)
        val summary = vm.syncPendingSmsEventsNow()

        assertEquals(1, summary.autoAppliedCount)
        assertEquals(1, summary.queuedReviewCount)

        // Verify persisted in ViewModel StateFlow AND Room (via fresh repository instance)
        val bmAccState = vm.appState.value.accounts.first { it.id == "acc_bm" }
        assertEquals(1, bmAccState.tx.size)
        assertEquals("transfer", bmAccState.tx.first().type)
        assertEquals("out", bmAccState.tx.first().dir)
        assertEquals(1250.00, bmAccState.tx.first().amount, 0.01)

        assertEquals(1, vm.appState.value.smsReviewQueue.size)
        assertEquals(ipnEventId, vm.appState.value.smsReviewQueue.first().id)
        assertEquals(ipnBody, SmsLocalStore.getPendingRawBody(ctx, ipnEventId))

        // Pending native queue must now be empty so subsequent syncs don't duplicate
        assertEquals("[]", SmsLocalStore.pullPendingEventsJson(ctx))
        val secondSummary = vm.syncPendingSmsEventsNow()
        assertEquals(0, secondSummary.autoAppliedCount)
        assertEquals(0, secondSummary.queuedReviewCount)

        // Verify Room cold reload preserves both the transaction and the review item
        val reloaded = NaqdiRepository(ctx).ensureInitialized()
        assertEquals(1, reloaded.accounts.first { it.id == "acc_bm" }.tx.size)
        assertEquals(1, reloaded.smsReviewQueue.size)
    }

    @Test
    fun `Credit Agricole transfer SMS syncs into MoneyTracker account and persists in Room`() = runBlocking(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val repo = NaqdiRepository(ctx)
        repo.replaceStateFromBackup(
            NaqdiAppState(
                seenM = true,
                cur = "acc_cash",
                accounts = listOf(
                    AccountModel(id = "acc_cash", name = "كاش", accountType = "manual", createdAt = now)
                ),
                mt = MoneyTrackerState(
                    installedAt = now,
                    accounts = listOf(
                        MtAccount(
                            id = "mt_ca",
                            bankId = "CA_EGYPT",
                            name = "كريدي أجريكول",
                            senderId = "CA-Egypt",
                            last4 = "2363",
                            createdAt = now
                        )
                    )
                )
            )
        )

        val parsedCa = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = "كريدي أجريكول: تم خصم 900.00 جم من حساب ***2363 لتحويل لحظي إنستاباي. الرصيد المتاح جم 3,100.00",
            smsTimestampMillis = now,
            bankRegistry = SmsLocalStore.getBankRegistry(ctx),
            linkedAccounts = SmsLocalStore.getLinkedAccounts(ctx)
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, parsedCa.confidence)
        SmsLocalStore.enqueueParsedSmsEvent(ctx, parsedCa, null)

        val vm = NaqdiViewModel(app)
        val summary = vm.syncPendingSmsEventsNow()

        assertEquals(1, summary.autoAppliedCount)
        assertTrue(vm.appState.value.mt.tx.any { it.amount == 900.0 && it.mtAccId == "mt_ca" && it.dir == "out" })
    }

    @Test
    fun `Credit Agricole transfer SMS without any linked bank account persists in smsReviewQueue instead of vanishing`() = runBlocking(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val repo = NaqdiRepository(ctx)
        repo.replaceStateFromBackup(
            NaqdiAppState(
                seenM = true,
                cur = "acc_cash",
                accounts = listOf(
                    AccountModel(id = "acc_cash", name = "كاش", accountType = "manual", createdAt = now)
                )
            )
        )

        val body = "CA-Egypt: Instant transfer of EGP 1,200.00 from account ***2363. Available Balance EGP 3,800.00"
        val parsedCa = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = body,
            smsTimestampMillis = now,
            bankRegistry = SmsLocalStore.getBankRegistry(ctx),
            linkedAccounts = SmsLocalStore.getLinkedAccounts(ctx)
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, parsedCa.confidence)
        val evId = SmsLocalStore.enqueueParsedSmsEvent(ctx, parsedCa, body)!!

        val vm = NaqdiViewModel(app)
        val summary = vm.syncPendingSmsEventsNow()

        assertEquals(0, summary.autoAppliedCount)
        assertEquals(1, summary.queuedReviewCount)
        assertEquals(1, vm.appState.value.smsReviewQueue.size)
        assertEquals(evId, vm.appState.value.smsReviewQueue.first().id)
        assertEquals(1200.00, vm.appState.value.smsReviewQueue.first().amount ?: 0.0, 0.01)
    }

    @Test
    fun `Vodafone Cash 3 screenshot alerts auto-record 2 transactions with continuous balance and ignore USSD prompt`() = runBlocking(Dispatchers.IO) {
        val nov17 = 1794935820000L
        val repo = NaqdiRepository(ctx)
        repo.replaceStateFromBackup(
            NaqdiAppState(
                seenM = true,
                cur = "acc_vf",
                accounts = listOf(
                    AccountModel(
                        id = "acc_vf",
                        name = "فودافون كاش",
                        accountType = "bank_wallet",
                        bankId = "VF_CASH",
                        institutionId = "VF_CASH",
                        senderId = "VF-Cash",
                        smsBalanceSnapshot = 544.93,
                        reconciliationBaseline = ReconciliationBaseline(
                            isActive = true,
                            baselineAmount = 544.93,
                            effectiveBaselineTimestamp = nov17 - 86_400_000L,
                            source = "opening"
                        ),
                        smsSyncEnabled = true,
                        createdAt = nov17 - 86_400_000L
                    )
                )
            )
        )

        val msg1 = "تم دفع مبلغ 1.0 جنيه رسوم خدمة لفودافون كاش. رصيد محفظتك الحالي 543.93 جنيه. رقم العملية 025886791863 تاريخ العملية 17:17 26-11-17. استخدم خدمات فودافون كاش وتابع كل مصروفاتك من تاريخ المعاملات على أبلكيشن أنا فودافون http://vf.eg/vfcash"
        val msg2 = "تم دفع مبلغ 20.11جنية لـMYFAWRY_AVL. رصيد محفظتك الحالي 523.82 جنيه. رقم العملية 025886792315 تاريخ العملية 17:17 26-11-17. دلوقتي ولأول مرة تقدر تشحن أي كارت كهرباء بفودافون كاش من مكانك ,دوس على http://vf.eg/vfcash واختار خدمة شحن كارت الكهرباء."
        val msg3 = "لتأكيد دفع مبلغ 20.11 جنيه لـ MYFAWRY_AVL و 1.0 جنيه رسوم خدمة من محفظة فودافون كاش؛ اطلب #55*9*"

        val registry = SmsLocalStore.getBankRegistry(ctx)

        // Mirrors real SmsBroadcastReceiver sequential arrival: msg1 arrives -> parse -> enqueue (advances cached balance) -> msg2 arrives
        val p1 = SmsParserEngine.parseSms("VF-Cash", msg1, nov17, bankRegistry = registry, linkedAccounts = SmsLocalStore.getLinkedAccounts(ctx))
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, p1.confidence)
        assertEquals(SmsParserEngine.ArithmeticStatus.MATCH, p1.arithmeticStatus)
        SmsLocalStore.enqueueParsedSmsEvent(ctx, p1, msg1)

        val p2 = SmsParserEngine.parseSms("VF-Cash", msg2, nov17 + 1_000L, bankRegistry = registry, linkedAccounts = SmsLocalStore.getLinkedAccounts(ctx))
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, p2.confidence)
        assertEquals(SmsParserEngine.ArithmeticStatus.MATCH, p2.arithmeticStatus)
        SmsLocalStore.enqueueParsedSmsEvent(ctx, p2, msg2)

        val p3 = SmsParserEngine.parseSms("VF-Cash", msg3, nov17 + 2_000L, bankRegistry = registry, linkedAccounts = SmsLocalStore.getLinkedAccounts(ctx))
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, p3.confidence)
        // Mirrors SmsBroadcastReceiver ignoring IGNORED_NON_FINANCIAL messages before enqueueing

        val vm = NaqdiViewModel(app)
        val summary = vm.syncPendingSmsEventsNow()

        assertEquals(2, summary.autoAppliedCount)
        assertEquals(0, summary.queuedReviewCount)
        assertEquals(0, vm.appState.value.smsReviewQueue.size)

        val vfAcc = vm.appState.value.accounts.first { it.id == "acc_vf" }
        assertEquals(2, vfAcc.tx.size)
        assertEquals(523.82, vfAcc.smsBalanceSnapshot ?: 0.0, 0.001)
        val finalLedger = com.example.data.FinanceCalculator.calcAccountStats(vfAcc, "all").ledgerBal
        assertEquals(523.82, finalLedger, 0.001)
    }

    @Test
    fun `Two background SMS with autoReconcile enabled both record accurately without dropping the second message`() = runBlocking(Dispatchers.IO) {
        val baseTs = 1794935820000L
        val repo = NaqdiRepository(ctx)
        repo.replaceStateFromBackup(
            NaqdiAppState(
                seenM = true,
                cur = "acc_bm",
                accounts = listOf(
                    AccountModel(
                        id = "acc_bm",
                        name = "بنك مصر",
                        accountType = "bank_wallet",
                        bankId = "BANQUE_MISR",
                        institutionId = "BANQUE_MISR",
                        senderId = "Banque Misr",
                        last4 = "4821",
                        smsSyncEnabled = true,
                        autoReconcile = true,
                        createdAt = baseTs - 86_400_000L
                    )
                )
            )
        )

        val reg = SmsLocalStore.getBankRegistry(ctx)
        // Deliberately enqueue SMS #2 before SMS #1 to verify chronological sorting + baseline timestamp fix
        val sms2 = "بنك مصر: تم خصم مبلغ 200.00 ج.م من بطاقتكم رقم **4821 لدى كازيون بتاريخ 17/11/2026. الرصيد المتاح 700.00 ج.م"
        val sms1 = "بنك مصر: تم خصم مبلغ 100.00 ج.م من بطاقتكم رقم **4821 لدى صيدلية العزبي بتاريخ 17/11/2026. الرصيد المتاح 900.00 ج.م"
        val p2 = SmsParserEngine.parseSms("Banque Misr", sms2, baseTs + 60_000L, bankRegistry = reg)
        val p1 = SmsParserEngine.parseSms("Banque Misr", sms1, baseTs, bankRegistry = reg)
        SmsLocalStore.enqueueParsedSmsEvent(ctx, p2, null)
        SmsLocalStore.enqueueParsedSmsEvent(ctx, p1, null)

        val vm = NaqdiViewModel(app)
        val summary = vm.syncPendingSmsEventsNow()
        assertEquals(2, summary.autoAppliedCount)

        val acc = vm.appState.value.accounts.first { it.id == "acc_bm" }
        assertEquals(2, acc.tx.size)
        assertEquals(700.00, com.example.data.FinanceCalculator.calcAccountStats(acc, "all").ledgerBal, 0.01)
    }

    @Test
    fun `Multi-account bank routing uses arithmetic disambiguation and history-based category learning`() = runBlocking(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val repo = NaqdiRepository(ctx)
        repo.replaceStateFromBackup(
            NaqdiAppState(
                seenM = true,
                cur = "acc_bm_1",
                accounts = listOf(
                    AccountModel(
                        id = "acc_bm_1",
                        name = "بنك مصر جاري",
                        accountType = "bank_wallet",
                        bankId = "BANQUE_MISR",
                        smsSyncEnabled = true,
                        smsBalanceSnapshot = 5000.0,
                        tx = listOf(
                            com.example.data.TransactionModel(
                                id = "hist_1",
                                type = "expense",
                                cat = "بقالة وسوبرماركت",
                                amount = 180.0,
                                date = "2026-11-10",
                                note = "KAZYON MARKET",
                                createdAtMs = now - 10_000L
                            )
                        ),
                        createdAt = now - 86_400_000L
                    ),
                    AccountModel(
                        id = "acc_bm_2",
                        name = "بنك مصر توفير",
                        accountType = "bank_wallet",
                        bankId = "BANQUE_MISR",
                        smsSyncEnabled = true,
                        smsBalanceSnapshot = 12000.0,
                        createdAt = now - 86_400_000L
                    )
                )
            )
        )

        // SMS has no last4, but postBalance 4750 matches acc_bm_1 (5000 - 250 = 4750) uniquely!
        val sms = "بنك مصر: تم خصم مبلغ 250.00 ج.م لدى KAZYON MARKET بتاريخ 17/11/2026. الرصيد المتاح 4,750.00 ج.م"
        val parsed = SmsParserEngine.parseSms("Banque Misr", sms, now, bankRegistry = SmsLocalStore.getBankRegistry(ctx))
        SmsLocalStore.enqueueParsedSmsEvent(ctx, parsed, null)

        val vm = NaqdiViewModel(app)
        val summary = vm.syncPendingSmsEventsNow()
        assertEquals(1, summary.autoAppliedCount)

        val acc1 = vm.appState.value.accounts.first { it.id == "acc_bm_1" }
        val acc2 = vm.appState.value.accounts.first { it.id == "acc_bm_2" }
        assertEquals(2, acc1.tx.size)
        assertEquals(0, acc2.tx.size)
        // Learned merchant category from previous KAZYON MARKET transaction
        assertEquals("بقالة وسوبرماركت", acc1.tx.last().cat)
    }
}
