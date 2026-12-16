package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive unit tests for SmsOriginValidator and SmsParserEngine.
 *
 * Covers:
 * - Real Banque Misr, Crédit Agricole Egypt, and Vodafone Cash SMS formats.
 * - Distinction between primary transaction amount, post-transaction available balance,
 *   service fee, reference number, masked card/account digits, and transaction date.
 * - Vodafone Cash 500 EGP transfer + 1 EGP service fee deterministic extraction rule.
 * - Rejection of OTPs, verification codes, declined/failed transactions, and personal phone numbers.
 * - Routing of unverified sender variations and reversals/refunds to NEEDS_USER_REVIEW.
 * - Eastern Arabic numeral (٠-٩) normalization and SHA-256 fingerprint deduplication.
 */
class SmsParserEngineTest {

    private val sampleTimestamp = 1762430400000L // 2025-11-06T12:00:00Z

    @Test
    fun `Banque Misr Arabic card purchase extracts amount, masked card, date, and post-balance`() {
        val sms = "بنك مصر: تم خصم مبلغ 1,250.50 ج.م من بطاقتكم رقم **4821 لدى سوبر ماركت سعودي بتاريخ 05/11/2026. الرصيد المتاح 14,320.75 ج.م"
        val res = SmsParserEngine.parseSms(
            rawOrigin = "Banque Misr",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp
        )

        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals("BANQUE_MISR", res.institutionId)
        assertEquals("Banque Misr", res.canonicalSender)
        assertTrue(res.senderTrusted)
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, res.txType)
        assertEquals(1250.50, res.amount ?: 0.0, 0.001)
        assertEquals(14320.75, res.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals("4821", res.maskedIdentifier)
        assertEquals("2026-11-05", res.txDateIso)
    }

    @Test
    fun `Banque Misr salary credit extracts income and available balance`() {
        val sms = "بنك مصر: تم إيداع مبلغ 18,500.00 ج.م في حسابكم رقم **9012 بتاريخ 01/11/2026. الرصيد المتاح الحالي 22,410.00 ج.م"
        val res = SmsParserEngine.parseSms(
            rawOrigin = "Banque Misr",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp
        )

        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals("BANQUE_MISR", res.institutionId)
        assertEquals(SmsParserEngine.TransactionType.INCOME, res.txType)
        assertEquals(18500.00, res.amount ?: 0.0, 0.001)
        assertEquals(22410.00, res.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals("9012", res.maskedIdentifier)
        assertEquals("2026-11-01", res.txDateIso)
    }

    @Test
    fun `Credit Agricole Egypt English debit SMS extracts amount, masked card, date, and available balance`() {
        val sms = "Credit Agricole: Your card ending with 5836 was debited with EGP 640.00 at AMAZON EG on 04/11/2026. Available Balance is EGP 9,810.25."
        val res = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp
        )

        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals("CA_EGYPT", res.institutionId)
        assertEquals("CA-Egypt", res.canonicalSender)
        assertTrue(res.senderTrusted)
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, res.txType)
        assertEquals(640.00, res.amount ?: 0.0, 0.001)
        assertEquals(9810.25, res.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals("5836", res.maskedIdentifier)
        assertEquals("2026-11-04", res.txDateIso)
    }

    @Test
    fun `Credit Agricole Egypt Arabic outgoing transfer extracts transfer out and post-balance`() {
        val sms = "كريدي أجريكول: تم تحويل مبلغ 3,000.00 ج.م من حسابكم **5836 بتاريخ 06/11/2026 رقم المرجع CA998877. الرصيد المتاح 6,810.25 ج.م"
        val res = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp
        )

        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals("CA_EGYPT", res.institutionId)
        assertEquals(SmsParserEngine.TransactionType.TRANSFER, res.txType)
        assertEquals(SmsParserEngine.TransferDirection.OUT, res.transferDir)
        assertEquals(3000.00, res.amount ?: 0.0, 0.001)
        assertEquals(6810.25, res.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals("5836", res.maskedIdentifier)
        assertEquals("CA998877", res.referenceNumber)
    }

    @Test
    fun `Vodafone Cash outgoing transfer 500 EGP with 1 EGP service fee extracts both amount and feeAmount deterministically`() {
        val sms = "تم تحويل مبلغ 500.00 جنيه إلى رقم 01012345678 مصاريف الخدمة 1.00 جنيه رصيدك الحالي 2,499.00 جنيه رقم العملية VF2026110699 بتاريخ 06/11/2026"
        val res = SmsParserEngine.parseSms(
            rawOrigin = "VF-Cash",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp
        )

        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals("VF_CASH", res.institutionId)
        assertEquals("VF-Cash", res.canonicalSender)
        assertEquals(SmsParserEngine.TransactionType.TRANSFER, res.txType)
        assertEquals(SmsParserEngine.TransferDirection.OUT, res.transferDir)
        assertEquals(500.00, res.amount ?: 0.0, 0.001)
        assertEquals(1.00, res.feeAmount ?: 0.0, 0.001)
        assertEquals(2499.00, res.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals("VF2026110699", res.referenceNumber)
        assertEquals("2026-11-06", res.txDateIso)
    }

    @Test
    fun `Vodafone Cash incoming transfer with Eastern Arabic numerals normalizes digits and extracts transfer in`() {
        val sms = "تم استلام مبلغ ٧٥٠.٠٠ جنيه من رقم ٠١٠٠٩٨٧٦٥٤٣ رصيدك الحالي ٣٢٤٩.٠٠ جنيه رقم العملية VF887766 بتاريخ ٠٦/١١/٢٠٢٦"
        val res = SmsParserEngine.parseSms(
            rawOrigin = "VF-Cash",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp
        )

        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals("VF_CASH", res.institutionId)
        assertEquals(SmsParserEngine.TransactionType.TRANSFER, res.txType)
        assertEquals(SmsParserEngine.TransferDirection.IN, res.transferDir)
        assertEquals(750.00, res.amount ?: 0.0, 0.001)
        assertNull(res.feeAmount)
        assertEquals(3249.00, res.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals("VF887766", res.referenceNumber)
        assertEquals("2026-11-06", res.txDateIso)
    }

    @Test
    fun `OTP, failed transactions, and subscriber phone numbers are strictly rejected as IGNORED_NON_FINANCIAL`() {
        // 1. OTP message from legitimate bank sender
        val otpRes = SmsParserEngine.parseSms(
            rawOrigin = "Banque Misr",
            rawBody = "بنك مصر: رمز التحقق OTP الخاص بكم هو 482910 لإتمام عملية بمبلغ 500 ج.م. لا تشارك الكود مع أحد.",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, otpRes.confidence)

        // 2. Failed / declined transaction
        val failedRes = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = "تم رفض عملية شراء بمبلغ 900.00 ج.م على بطاقة **5836 لعدم كفاية الرصيد. الرصيد المتاح 120.00 ج.م",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, failedRes.confidence)

        // 3. Spoofed SMS from a personal subscriber mobile number (+2010...)
        val spoofRes = SmsParserEngine.parseSms(
            rawOrigin = "+201099887766",
            rawBody = "تم تحويل مبلغ 500.00 جنيه إلى رقم 01012345678 رصيدك الحالي 2499.00 جنيه",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, spoofRes.confidence)
        assertFalse(spoofRes.senderTrusted)
    }

    @Test
    fun `Unverified sender variation routes to NEEDS_USER_REVIEW until explicitly approved by user`() {
        val sms = "بنك مصر: تم خصم مبلغ 300.00 ج.م من بطاقة **4821 بتاريخ 06/11/2026. الرصيد المتاح 5,000.00 ج.م"

        // Before user approval of short-code "19888"
        val unverifiedRes = SmsParserEngine.parseSms(
            rawOrigin = "19888",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp,
            userApprovedBindings = emptyMap()
        )
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, unverifiedRes.confidence)
        assertEquals("BANQUE_MISR", unverifiedRes.institutionId)
        assertEquals("19888", unverifiedRes.rawOriginatingAddress)
        assertFalse(unverifiedRes.senderTrusted)

        // After user explicitly approves "19888" -> "BANQUE_MISR"
        val approvedRes = SmsParserEngine.parseSms(
            rawOrigin = "19888",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp,
            userApprovedBindings = mapOf("19888" to "BANQUE_MISR")
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, approvedRes.confidence)
        assertTrue(approvedRes.senderTrusted)
        assertEquals(300.00, approvedRes.amount ?: 0.0, 0.001)
    }

    @Test
    fun `Real account debit template with trailing asterisk and جم currency extracts all fields accurately`() {
        val sms = "خصم من حسابكم 3226* بمبلغ 1500.00 جم في 06/11/2026 الرصيد المتاح 42318.80 جم"
        val res = SmsParserEngine.parseSms(
            rawOrigin = "Banque Misr",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp
        )

        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals("BANQUE_MISR", res.institutionId)
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, res.txType)
        assertEquals(1500.00, res.amount ?: 0.0, 0.001)
        assertEquals(42318.80, res.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals("3226", res.maskedIdentifier)
        assertEquals("2026-11-06", res.txDateIso)
    }

    @Test
    fun `Canceled, reversed, marketing, OTP, failed, and subscriber phone messages are strictly rejected as IGNORED_NON_FINANCIAL`() {
        // 1. Canceled transaction
        val canceledRes = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = "كريدي أجريكول: تم إلغاء عملية شراء بمبلغ 1500.00 جم على بطاقة **5836 بتاريخ 06/11/2026. الرصيد المتاح 42318.80 جم",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, canceledRes.confidence)

        // 2. Reversed transaction
        val revRes = SmsParserEngine.parseSms(
            rawOrigin = "Banque Misr",
            rawBody = "بنك مصر: تم عكس عملية خصم بمبلغ 450.00 ج.م على بطاقة **4821 بتاريخ 06/11/2026. الرصيد المتاح 5,450.00 ج.م",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, revRes.confidence)

        // 3. Promotional / Marketing SMS
        val promoRes = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = "كريدي أجريكول: استمتع بعروض تقسيط بدون فوائد حتى 12 شهر وكاش باك يصل إلى 1000 ج.م عند الشراء ببطاقتك.",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, promoRes.confidence)
    }

    @Test
    fun `Refund and incomplete or ambiguous messages route to NEEDS_USER_REVIEW`() {
        // 1. Merchant refund
        val refundRes = SmsParserEngine.parseSms(
            rawOrigin = "Banque Misr",
            rawBody = "بنك مصر: تم استرداد مبلغ 450.00 ج.م إلى بطاقة **4821 بتاريخ 06/11/2026. الرصيد المتاح 5,450.00 ج.م",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, refundRes.confidence)
        assertEquals(450.00, refundRes.amount ?: 0.0, 0.001)
        assertNotNull(refundRes.fingerprint)

        // 2. Incomplete SMS with amount and balance but no direction verb
        val incompleteRes = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = "حسابكم 3226* بمبلغ 1500.00 جم بتاريخ 06/11/2026 الرصيد المتاح 42318.80 جم",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, incompleteRes.confidence)
        assertEquals(1500.00, incompleteRes.amount ?: 0.0, 0.001)
        assertEquals(42318.80, incompleteRes.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals("3226", incompleteRes.maskedIdentifier)
    }

    @Test
    fun `Last-4 context matching succeeds on valid account or card contexts and rejects false positives`() {
        // Positive cases: standalone 4 digits in account/card context
        assertTrue(SmsOriginValidator.matchLast4InContext("تم خصم مبلغ 200 ج.م من حسابك رقم 7741 الرصيد المتاح 5000 ج.م", "7741"))
        assertTrue(SmsOriginValidator.matchLast4InContext("Your card ending with 7741 was debited with EGP 200.00", "7741"))
        assertTrue(SmsOriginValidator.matchLast4InContext("تم سحب 500 جم من بطاقة ****7741 بتاريخ 06/11/2026", "7741"))
        assertTrue(SmsOriginValidator.matchLast4InContext("تم إضافة مبلغ ١٠٠٠ ج.م لحسابكم **٧٧٤١", "7741"))

        // False-positive cases: 4 digits as amount, date year, part of longer number, or decimal fraction
        assertFalse(SmsOriginValidator.matchLast4InContext("تم خصم مبلغ 2026 ج.م بتاريخ 06/11/2026", "2026"))
        assertFalse(SmsOriginValidator.matchLast4InContext("تم خصم مبلغ 7741 ج.م من حسابك رقم 1122", "7741"))
        assertFalse(SmsOriginValidator.matchLast4InContext("Your account 1122 was debited with 7741 EGP", "7741"))
        assertFalse(SmsOriginValidator.matchLast4InContext("رقم المرجع 98774122 لحسابك 1122", "7741"))
        assertFalse(SmsOriginValidator.matchLast4InContext("الرصيد المتاح 150.7741 ج.م لحسابك 1122", "7741"))
    }

    @Test
    fun `Unbound sender matching account last-4 routes to review with Arabic confirmation prompt and respects rejected bindings`() {
        val customBank = SmsOriginValidator.BankRecord(
            id = "BANK_CUSTOM_1",
            name = "البنك التجاري التجريبي",
            builtIn = false,
            boundSenders = emptyList(),
            trusted = false,
            confirmedCount = 0
        )
        val linkedAcc = SmsOriginValidator.LinkedAccountRecord(
            accountId = "acc_custom_1",
            bankId = "BANK_CUSTOM_1",
            last4 = "8832",
            lastKnownBalance = 5000.0
        )
        val registry = SmsOriginValidator.mergeWithBuiltInBanks(listOf(customBank))
        val sms = "تم خصم مبلغ 250.00 ج.م من حسابك **8832 بتاريخ 06/11/2026. الرصيد المتاح 4750.00 ج.م"

        val candidateRes = SmsParserEngine.parseSms(
            rawOrigin = "TESTBANK",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp,
            bankRegistry = registry,
            linkedAccounts = listOf(linkedAcc),
            rejectedSenderBindings = emptySet()
        )
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, candidateRes.confidence)
        assertFalse(candidateRes.senderTrusted)
        assertEquals("BANK_CUSTOM_1", candidateRes.candidateBankId)
        assertEquals("البنك التجاري التجريبي", candidateRes.candidateBankName)
        assertEquals("acc_custom_1", candidateRes.candidateAccountId)
        assertEquals("هل الرسالة دي من بنك البنك التجاري التجريبي؟", candidateRes.reviewPromptAr)

        // When user rejects binding TESTBANK -> acc_custom_1, never prompt again for that pair
        val afterRejectRes = SmsParserEngine.parseSms(
            rawOrigin = "TESTBANK",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp,
            bankRegistry = registry,
            linkedAccounts = listOf(linkedAcc),
            rejectedSenderBindings = setOf("testbank|acc_custom_1")
        )
        assertNull(afterRejectRes.candidateBankId)
        assertNull(afterRejectRes.reviewPromptAr)
    }

    @Test
    fun `Generic Arabic and English classification detects credit, debit, transfer, payment kinds, and extraKeywords with Arabic normalization`() {
        val customBank = SmsOriginValidator.BankRecord(
            id = "BANK_TRUSTED_2",
            name = "بنك الاختبار",
            builtIn = false,
            boundSenders = listOf("ALPHABNK"),
            extraKeywords = SmsOriginValidator.ExtraKeywords(
                credit = listOf("حافز شهري"),
                debit = emptyList(),
                transfer = emptyList(),
                payment = listOf("اشتراك رقمي")
            ),
            trusted = true,
            confirmedCount = 5
        )
        val registry = SmsOriginValidator.mergeWithBuiltInBanks(listOf(customBank))

        // 1. Arabic normalization (tashkeel, tatweel, alef/ta-marbuta, Arabic-Indic digits) + bill_payment kind
        val billSms = "تَمَّ سَدَادُ فَاتُورَة فوري بمبلغ ٣٥٠.٠٠ ج.م من حسابكم **4411 الرصيد المتاح ٤٦٥٠.٠٠ ج.م"
        val billRes = SmsParserEngine.parseSms(
            rawOrigin = "ALPHABNK",
            rawBody = billSms,
            smsTimestampMillis = sampleTimestamp,
            bankRegistry = registry
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, billRes.confidence)
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, billRes.txType)
        assertEquals("bill_payment", billRes.kind)
        assertEquals(350.00, billRes.amount ?: 0.0, 0.001)

        // 2. ATM withdrawal kind
        val atmRes = SmsParserEngine.parseSms(
            rawOrigin = "ALPHABNK",
            rawBody = "تم سحب نقدي ATM بمبلغ 1000.00 ج.م من بطاقة **4411 الرصيد المتاح 3650.00 ج.م",
            smsTimestampMillis = sampleTimestamp,
            bankRegistry = registry
        )
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, atmRes.txType)
        assertEquals("atm_withdrawal", atmRes.kind)

        // 3. Custom learned credit keyword ("حافز شهري") with diacritics/tatweel in SMS
        val kwCreditRes = SmsParserEngine.parseSms(
            rawOrigin = "ALPHABNK",
            rawBody = "حَــافِز شَهْرِي لحسابكم **4411 بمبلغ 2000.00 ج.م الرصيد المتاح 5650.00 ج.م",
            smsTimestampMillis = sampleTimestamp,
            bankRegistry = registry
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, kwCreditRes.confidence)
        assertEquals(SmsParserEngine.TransactionType.INCOME, kwCreditRes.txType)
        assertEquals(2000.00, kwCreditRes.amount ?: 0.0, 0.001)
    }

    @Test
    fun `Arithmetic balance verification marks MATCH when math holds and routes MISMATCH to review`() {
        val customBank = SmsOriginValidator.BankRecord(
            id = "BANK_ARITH",
            name = "بنك الحساب",
            builtIn = false,
            boundSenders = listOf("ARITHBNK"),
            trusted = true,
            confirmedCount = 5
        )
        val linkedAcc = SmsOriginValidator.LinkedAccountRecord(
            accountId = "acc_arith",
            bankId = "BANK_ARITH",
            last4 = "9900",
            lastKnownBalance = 1000.00
        )
        val registry = SmsOriginValidator.mergeWithBuiltInBanks(listOf(customBank))

        // 1. Exact arithmetic match: 1000.00 - 250.00 = 750.00 -> MATCH & CONFIDENT_AUTO
        val matchRes = SmsParserEngine.parseSms(
            rawOrigin = "ARITHBNK",
            rawBody = "تم خصم مبلغ 250.00 ج.م من حسابك **9900 الرصيد المتاح 750.00 ج.م",
            smsTimestampMillis = sampleTimestamp,
            bankRegistry = registry,
            linkedAccounts = listOf(linkedAcc)
        )
        assertEquals(SmsParserEngine.ArithmeticStatus.MATCH, matchRes.arithmeticStatus)
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, matchRes.confidence)

        // 2. Arithmetic mismatch: 1000.00 - 250.00 != 600.00 -> MISMATCH & NEEDS_USER_REVIEW
        val mismatchRes = SmsParserEngine.parseSms(
            rawOrigin = "ARITHBNK",
            rawBody = "تم خصم مبلغ 250.00 ج.م من حسابك **9900 الرصيد المتاح 600.00 ج.م",
            smsTimestampMillis = sampleTimestamp,
            bankRegistry = registry,
            linkedAccounts = listOf(linkedAcc)
        )
        assertEquals(SmsParserEngine.ArithmeticStatus.MISMATCH, mismatchRes.arithmeticStatus)
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, mismatchRes.confidence)
        assertEquals("arithmetic_balance_mismatch_requires_review", mismatchRes.reason)
    }

    @Test
    fun `Learning mode keeps user-added bank in NEEDS_USER_REVIEW until 5 consecutive confirmations`() {
        val learningBank = SmsOriginValidator.BankRecord(
            id = "BANK_LEARN",
            name = "بنك تحت التعلم",
            builtIn = false,
            boundSenders = listOf("LEARNBNK"),
            trusted = false,
            confirmedCount = 3
        )
        val registry = SmsOriginValidator.mergeWithBuiltInBanks(listOf(learningBank))
        val sms = "تم إيداع مبلغ 500.00 ج.م في حسابك **1234 الرصيد المتاح 2500.00 ج.م"

        val learningRes = SmsParserEngine.parseSms(
            rawOrigin = "LEARNBNK",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp,
            bankRegistry = registry
        )
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, learningRes.confidence)
        assertEquals("learning_mode_review_required", learningRes.reason)
        assertTrue(learningRes.senderTrusted)

        // Once confirmedCount reaches 5 and trusted = true, auto-posting is enabled
        val graduatedBank = learningBank.copy(trusted = true, confirmedCount = 5)
        val gradRegistry = SmsOriginValidator.mergeWithBuiltInBanks(listOf(graduatedBank))
        val autoRes = SmsParserEngine.parseSms(
            rawOrigin = "LEARNBNK",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp,
            bankRegistry = gradRegistry
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, autoRes.confidence)
    }

    @Test
    fun `Vodafone Cash bill payment SMS extracts expense 113, fee 5, post-balance 516_93, date 2026-11-07, total reduction 118, and biller note`() {
        val sms = "تم سداد الفاتورة  الخاصه بشركة  كهرباء مصر الوسطى و خصم مبلغ 113 جنيه من محفظتك. رسوم الخدمة 5 جنيه. تاريخ العملية 20:23 26-11-07 ؛ رقم العملية 88469  . رصيد محفظتك الحالي 516.93 جنيه."
        val nov7Timestamp = 1794083000000L // 2026-11-07T20:23:20Z
        val res = SmsParserEngine.parseSms(
            rawOrigin = "VF-Cash",
            rawBody = sms,
            smsTimestampMillis = nov7Timestamp,
            previousAccountBalance = 634.93 // 516.93 + 118.00 = 634.93
        )

        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals("VF_CASH", res.institutionId)
        assertEquals("VF-Cash", res.canonicalSender)
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, res.txType)
        assertEquals("bill_payment", res.kind)
        assertEquals(113.0, res.amount ?: 0.0, 0.001)
        assertEquals(5.0, res.feeAmount ?: 0.0, 0.001)
        assertEquals(516.93, res.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals(118.0, (res.amount ?: 0.0) + (res.feeAmount ?: 0.0), 0.001)
        assertEquals(SmsParserEngine.ArithmeticStatus.MATCH, res.arithmeticStatus)
        assertEquals("2026-11-07", res.txDateIso)
        assertEquals("88469", res.referenceNumber)
        assertEquals("كهرباء مصر الوسطى", res.counterparty)
        assertEquals("سداد فاتورة — كهرباء مصر الوسطى", res.summaryNoteAr)
    }

    @Test
    fun `extractPostBalanceSnapshot parses all Arabic wallet, account, card, and post-operation balance variants including thousands separators`() {
        val nouns = listOf("", "حسابك", "حسابكم", "محفظتك", "محفظتكم", "المحفظة", "بطاقتك", "بطاقتكم")
        val adjectives = listOf("الحالي", "المتاح")
        for (noun in nouns) {
            for (adj in adjectives) {
                val phrase = if (noun.isEmpty()) "رصيد $adj" else "رصيد $noun $adj"
                val plain = SmsParserEngine.extractPostBalanceSnapshot("$phrase 516.93 جنيه")
                assertEquals("Failed for phrase: $phrase (plain)", 516.93, plain ?: -1.0, 0.001)

                val withThousands = SmsParserEngine.extractPostBalanceSnapshot("$phrase: 1,234.50 ج.م")
                assertEquals("Failed for phrase: $phrase (thousands)", 1234.50, withThousands ?: -1.0, 0.001)
            }
        }

        assertEquals(1234.50, SmsParserEngine.extractPostBalanceSnapshot("رصيدك الآن 1,234.50 جنيه") ?: -1.0, 0.001)
        assertEquals(516.93, SmsParserEngine.extractPostBalanceSnapshot("رصيدك الان: 516.93 ج.م") ?: -1.0, 0.001)
        assertEquals(1234.50, SmsParserEngine.extractPostBalanceSnapshot("الرصيد بعد العملية 1,234.50 جنيه") ?: -1.0, 0.001)
        assertEquals(516.93, SmsParserEngine.extractPostBalanceSnapshot("الرصيد بعد العمليه 516.93 جنيه") ?: -1.0, 0.001)
    }

    @Test
    fun `extractDateAndTimestamp handles Vodafone yy-MM-dd, dd-MM-yy, dd_MM_yyyy, yyyy-MM-dd, and disambiguates 2-digit dates using SMS timestamp`() {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        fun tsOf(iso: String): Long = sdf.parse("$iso 14:00:00")!!.time

        // 1. 26-11-07 (time before date as in Vodafone Cash)
        assertEquals(
            "2026-11-07",
            SmsParserEngine.extractDateAndTimestamp("تاريخ العملية 20:23 26-11-07", tsOf("2026-11-07")).first
        )

        // 2. 26-11-19
        assertEquals(
            "2026-11-19",
            SmsParserEngine.extractDateAndTimestamp("تاريخ العملية 11:05 26-11-19", tsOf("2026-11-19")).first
        )

        // 3. 26-11-20 (ambiguous: 2020-11-26 vs 2026-11-20 -> picks 2026-11-20 within 3 days of SMS timestamp)
        assertEquals(
            "2026-11-20",
            SmsParserEngine.extractDateAndTimestamp("تاريخ العملية 20:23 26-11-20", tsOf("2026-11-20")).first
        )

        // 4. 26-11-27 (ambiguous: 2027-11-26 vs 2026-11-27 -> picks 2026-11-27 within 3 days of SMS timestamp)
        assertEquals(
            "2026-11-27",
            SmsParserEngine.extractDateAndTimestamp("تاريخ العملية 20:23 26-11-27", tsOf("2026-11-27")).first
        )

        // 5. 26-12-31 (ambiguous: 2031-12-26 vs 2026-12-31 -> picks 2026-12-31 within 3 days of SMS timestamp)
        assertEquals(
            "2026-12-31",
            SmsParserEngine.extractDateAndTimestamp("تاريخ العملية 23:10 26-12-31", tsOf("2026-12-31")).first
        )

        // 6. 07/11/2026 (dd/MM/yyyy)
        assertEquals(
            "2026-11-07",
            SmsParserEngine.extractDateAndTimestamp("بتاريخ 07/11/2026 الساعة 15:30", tsOf("2026-11-07")).first
        )

        // 7. Keep working: yyyy-MM-dd and dd-MM-yy
        assertEquals(
            "2026-11-07",
            SmsParserEngine.extractDateAndTimestamp("بتاريخ 2026-11-07", tsOf("2026-11-07")).first
        )
        assertEquals(
            "2026-11-07",
            SmsParserEngine.extractDateAndTimestamp("بتاريخ 07-11-26", tsOf("2026-11-07")).first
        )
        assertEquals(
            "2026-11-25",
            SmsParserEngine.extractDateAndTimestamp("بتاريخ 25-11-26", tsOf("2026-11-25")).first
        )

        // 8. Ambiguous 2-digit date outside 3-day window falls back to SMS date
        assertEquals(
            "2026-05-10",
            SmsParserEngine.extractDateAndTimestamp("تاريخ العملية 26-11-27", tsOf("2026-05-10")).first
        )
    }

    @Test
    fun `computeFingerprint includes minute bucket when referenceNumber is absent so identical purchases at different minutes are distinct`() {
        val smsNoRef = "بنك مصر: تم خصم مبلغ 150.00 ج.م من بطاقتكم رقم **4821 لدى كافيه بتاريخ 07/11/2026. الرصيد المتاح 5,000.00 ج.م"
        val tsMinute1 = 1794052800000L // exact minute
        val tsSameMinute = tsMinute1 + 15_000L // +15 seconds (same minute bucket)
        val tsDifferentMinute = tsMinute1 + 120_000L // +2 minutes (different minute bucket)

        val res1 = SmsParserEngine.parseSms("Banque Misr", smsNoRef, tsMinute1)
        val resSameMin = SmsParserEngine.parseSms("Banque Misr", smsNoRef, tsSameMinute)
        val resDiffMin = SmsParserEngine.parseSms("Banque Misr", smsNoRef, tsDifferentMinute)

        assertEquals("Same SMS delivered within the same minute must have identical fingerprint", res1.fingerprint, resSameMin.fingerprint)
        org.junit.Assert.assertNotEquals("Identical purchases without refNo at different minutes must have distinct fingerprints", res1.fingerprint, resDiffMin.fingerprint)
    }

    @Test
    fun `Credit Agricole Egypt ATM withdrawal SMS with currency before post-balance extracts amount, postBalanceSnapshot, kind, and maskedIdentifier`() {
        val sms = "تم خصم 600.00 جم من حساب ***2363 يوم 09/11 - سحب ATM الرصيد المتاح جم 13.69 يمكنك متابعة معاملات بطاقتك من خلال banki Mobile"
        val res = SmsParserEngine.parseSms("CA-Egypt", sms, sampleTimestamp)

        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals("CA_EGYPT", res.institutionId)
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, res.txType)
        assertEquals(600.00, res.amount ?: 0.0, 0.001)
        assertNull(res.feeAmount)
        assertEquals(13.69, res.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals("atm_withdrawal", res.kind)
        assertEquals("2363", res.maskedIdentifier)
    }

    @Test
    fun `extractPostBalanceSnapshot handles currency tokens before and after number and thousands separators`() {
        assertEquals(13.69, SmsParserEngine.extractPostBalanceSnapshot("الرصيد المتاح جم 13.69") ?: 0.0, 0.001)
        assertEquals(13.69, SmsParserEngine.extractPostBalanceSnapshot("الرصيد المتاح 13.69 جم") ?: 0.0, 0.001)
        assertEquals(13.69, SmsParserEngine.extractPostBalanceSnapshot("الرصيد المتاح EGP 13.69") ?: 0.0, 0.001)
        assertEquals(13.69, SmsParserEngine.extractPostBalanceSnapshot("الرصيد المتاح: 13.69") ?: 0.0, 0.001)
        assertEquals(516.93, SmsParserEngine.extractPostBalanceSnapshot("رصيد محفظتك الحالي 516.93 جنيه") ?: 0.0, 0.001)
        assertEquals(1234.50, SmsParserEngine.extractPostBalanceSnapshot("الرصيد المتاح جم 1,234.50") ?: 0.0, 0.001)
        assertEquals(1234.50, SmsParserEngine.extractPostBalanceSnapshot("الرصيد المتاح L.E 1,234.50") ?: 0.0, 0.001)
        assertEquals(1234.50, SmsParserEngine.extractPostBalanceSnapshot("الرصيد المتاح ج.م 1,234.50") ?: 0.0, 0.001)
    }

    @Test
    fun `Vodafone Cash bill payment with fee and promotional messages parse accurately`() {
        val vfBill = "تم سداد الفاتورة بشركة وي بمبلغ 113 جنيه وخصم مبلغ 113 جنيه رسوم الخدمة 5 جنيه رصيد محفظتك الحالي 516.93 جنيه"
        val res = SmsParserEngine.parseSms("VF-Cash", vfBill, sampleTimestamp)
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, res.txType)
        assertEquals(113.00, res.amount ?: 0.0, 0.001)
        assertEquals(5.00, res.feeAmount ?: 0.0, 0.001)
        assertEquals(516.93, res.postBalanceSnapshot ?: 0.0, 0.001)

        val promo = SmsParserEngine.parseSms("CA-Egypt", "كريدي أجريكول: احصل على كاش باك فوري وتقسيط 0% عند استخدام بطاقتك اليوم!", sampleTimestamp)
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, promo.confidence)
    }

    @Test
    fun `Banque Misr and Credit Agricole instant and InstaPay Arabic or English transfers parse accurately`() {
        val bmInstant = SmsParserEngine.parseSms(
            rawOrigin = "Banque Misr",
            rawBody = "بنك مصر: تحويل لحظي بقيمة 1,500.00 ج.م من حسابكم **4821 الرصيد المتاح 8,500.00 ج.م",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, bmInstant.confidence)
        assertEquals("BANQUE_MISR", bmInstant.institutionId)
        assertEquals(SmsParserEngine.TransactionType.TRANSFER, bmInstant.txType)
        assertEquals(SmsParserEngine.TransferDirection.OUT, bmInstant.transferDir)
        assertEquals(1500.00, bmInstant.amount ?: 0.0, 0.001)
        assertEquals(8500.00, bmInstant.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals("4821", bmInstant.maskedIdentifier)

        val caInstantAr = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = "كريدي أجريكول: تم خصم 1,000.00 جم من حساب ***2363 لتحويل لحظي إنستاباي. الرصيد المتاح جم 4,000.00",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, caInstantAr.confidence)
        assertEquals("CA_EGYPT", caInstantAr.institutionId)
        assertEquals(SmsParserEngine.TransactionType.TRANSFER, caInstantAr.txType)
        assertEquals(SmsParserEngine.TransferDirection.OUT, caInstantAr.transferDir)
        assertEquals(1000.00, caInstantAr.amount ?: 0.0, 0.001)
        assertEquals(4000.00, caInstantAr.postBalanceSnapshot ?: 0.0, 0.001)

        val caInstantEn = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = "CA-Egypt: Instant transfer of EGP 1,200.00 from account ***2363. Available Balance EGP 3,800.00",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, caInstantEn.confidence)
        assertEquals(SmsParserEngine.TransactionType.TRANSFER, caInstantEn.txType)
        assertEquals(SmsParserEngine.TransferDirection.OUT, caInstantEn.transferDir)
        assertEquals(1200.00, caInstantEn.amount ?: 0.0, 0.001)
        assertEquals(3800.00, caInstantEn.postBalanceSnapshot ?: 0.0, 0.001)

        // Accented unverified sender routes to review with CA_EGYPT candidate
        val caAccented = SmsParserEngine.parseSms(
            rawOrigin = "Crédit Agricole",
            rawBody = "تم التحويل بمبلغ 750.00 جم من حساب ***2363. الرصيد المتاح جم 3,050.00",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, caAccented.confidence)
        assertEquals("CA_EGYPT", caAccented.institutionId)
        assertEquals(750.00, caAccented.amount ?: 0.0, 0.001)

        // InstaPay incoming transfer without bank sender routes to review, never ignored
        val ipnIn = SmsParserEngine.parseSms(
            rawOrigin = "InstaPay",
            rawBody = "تم استلام تحويل لحظي بقيمة 2,000.00 ج.م من أحمد علي",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, ipnIn.confidence)
        assertEquals(SmsParserEngine.TransactionType.TRANSFER, ipnIn.txType)
        assertEquals(SmsParserEngine.TransferDirection.IN, ipnIn.transferDir)
        assertEquals(2000.00, ipnIn.amount ?: 0.0, 0.001)
    }

    @Test
    fun `Vodafone Cash screenshot messages 1 and 2 auto-record cleanly while USSD confirmation message 3 is ignored`() {
        val nov17Timestamp = 1794935820000L // 2026-11-17T17:17:00Z

        // Message 1: Service fee payment + promotional app link
        val msg1 = "تم دفع مبلغ 1.0 جنيه رسوم خدمة لفودافون كاش. رصيد محفظتك الحالي 543.93 جنيه. رقم العملية 025886791863 تاريخ العملية 17:17 26-11-17. استخدم خدمات فودافون كاش وتابع كل مصروفاتك من تاريخ المعاملات على أبلكيشن أنا فودافون http://vf.eg/vfcash"
        val res1 = SmsParserEngine.parseSms(
            rawOrigin = "VF-Cash",
            rawBody = msg1,
            smsTimestampMillis = nov17Timestamp,
            previousAccountBalance = 544.93
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res1.confidence)
        assertEquals("VF_CASH", res1.institutionId)
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, res1.txType)
        assertEquals("fee", res1.kind)
        assertEquals(1.0, res1.amount ?: 0.0, 0.001)
        assertNull("Standalone fee payment must not double-count feeAmount", res1.feeAmount)
        assertEquals(543.93, res1.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals(SmsParserEngine.ArithmeticStatus.MATCH, res1.arithmeticStatus)
        assertEquals("025886791863", res1.referenceNumber)
        assertEquals("2026-11-17", res1.txDateIso)
        assertTrue(!res1.coreFinancialText.contains("http://vf.eg/vfcash"))
        assertTrue(res1.diagnosticSteps.isNotEmpty())

        // Message 2: MYFAWRY_AVL payment + "دلوقتي ولأول مرة" promo footer
        val msg2 = "تم دفع مبلغ 20.11جنية لـMYFAWRY_AVL. رصيد محفظتك الحالي 523.82 جنيه. رقم العملية 025886792315 تاريخ العملية 17:17 26-11-17. دلوقتي ولأول مرة تقدر تشحن أي كارت كهرباء بفودافون كاش من مكانك ,دوس على http://vf.eg/vfcash واختار خدمة شحن كارت الكهرباء."
        val res2 = SmsParserEngine.parseSms(
            rawOrigin = "VF-Cash",
            rawBody = msg2,
            smsTimestampMillis = nov17Timestamp,
            previousAccountBalance = 543.93 // continuous from Msg 1
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res2.confidence)
        assertEquals("VF_CASH", res2.institutionId)
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, res2.txType)
        assertEquals("bill_payment", res2.kind)
        assertEquals(20.11, res2.amount ?: 0.0, 0.001)
        assertNull(res2.feeAmount)
        assertEquals("MYFAWRY_AVL", res2.counterparty)
        assertEquals(523.82, res2.postBalanceSnapshot ?: 0.0, 0.001)
        assertEquals(SmsParserEngine.ArithmeticStatus.MATCH, res2.arithmeticStatus)
        assertEquals("025886792315", res2.referenceNumber)
        assertEquals("2026-11-17", res2.txDateIso)
        assertTrue(!res2.coreFinancialText.contains("دلوقتي"))

        // Message 3: USSD pre-confirmation prompt ("لتأكيد دفع ... اطلب #55*9*") -> MUST IGNORE
        val msg3 = "لتأكيد دفع مبلغ 20.11 جنيه لـ MYFAWRY_AVL و 1.0 جنيه رسوم خدمة من محفظة فودافون كاش؛ اطلب #55*9*"
        val res3 = SmsParserEngine.parseSms(
            rawOrigin = "VF-Cash",
            rawBody = msg3,
            smsTimestampMillis = nov17Timestamp,
            previousAccountBalance = 523.82
        )
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, res3.confidence)
        assertEquals("ussd_or_pre_confirmation_ignored", res3.reason)
        assertNull(res3.amount)
    }

    @Test
    fun `Universal Egyptian bank presets detect NBE CIB and Etisalat Cash safely for user review or learned auto-post`() {
        assertTrue(SmsOriginValidator.EGYPTIAN_FINANCIAL_PRESETS.size >= 20)

        val nbeSms = "البنك الاهلي المصري: تم خصم مبلغ 450.00 جم من بطاقتك رقم **9912. الرصيد المتاح 12,550.00 جم"
        val candidateNbe = SmsParserEngine.parseSms("NBE", nbeSms, sampleTimestamp)
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, candidateNbe.confidence)
        assertEquals("NBE", candidateNbe.institutionId)
        assertEquals(SmsParserEngine.TransactionType.EXPENSE, candidateNbe.txType)
        assertEquals(450.0, candidateNbe.amount ?: 0.0, 0.001)
        assertEquals(12550.0, candidateNbe.postBalanceSnapshot ?: 0.0, 0.001)

        // With NBE preset learned & trusted after 5 confirmations -> auto-posts
        val nbePreset = SmsOriginValidator.EGYPTIAN_FINANCIAL_PRESETS.first { it.id == "NBE" }
        val trustedNbe = SmsOriginValidator.BankRecord(
            id = nbePreset.id,
            name = nbePreset.nameAr,
            builtIn = false,
            boundSenders = nbePreset.suggestedSenders,
            trusted = true,
            confirmedCount = 5
        )
        val autoNbe = SmsParserEngine.parseSms(
            rawOrigin = "NBE",
            rawBody = nbeSms,
            smsTimestampMillis = sampleTimestamp,
            bankRegistry = SmsOriginValidator.mergeWithBuiltInBanks(listOf(trustedNbe)),
            previousAccountBalance = 13000.0
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, autoNbe.confidence)
        assertEquals(SmsParserEngine.ArithmeticStatus.MATCH, autoNbe.arithmeticStatus)
    }

    @Test
    fun `Credit card statement, payment reminder, card activation, and pre-auth hold are ignored as non-financial`() {
        val stmt = SmsParserEngine.parseSms(
            rawOrigin = "Banque Misr",
            rawBody = "بنك مصر: تم إصدار كشف حساب بطاقتك **4821 بمبلغ 4,500.00 ج.م الحد الأدنى للسداد 225.00 ج.م",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, stmt.confidence)
        assertEquals("informational_statement_or_reminder_ignored", stmt.reason)

        val reminder = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = "Credit Agricole: Payment reminder for card **5836 minimum amount due EGP 350.00 before due date 15/11/2026.",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, reminder.confidence)

        val activated = SmsParserEngine.parseSms(
            rawOrigin = "Banque Misr",
            rawBody = "بنك مصر: تم تفعيل البطاقة المنتهية بـ 4821 بنجاح.",
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL, activated.confidence)
    }

    @Test
    fun `Foreign currency SMS on EGP bank always routes to NEEDS_USER_REVIEW and never auto-posts as EGP`() {
        val usdSms = "Credit Agricole: Your card ending with 5836 was debited with USD 49.99 at NETFLIX on 06-NOV-2026. Available Balance is EGP 12,500.00."
        val res = SmsParserEngine.parseSms(
            rawOrigin = "CA-Egypt",
            rawBody = usdSms,
            smsTimestampMillis = sampleTimestamp
        )
        assertEquals(SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW, res.confidence)
        assertEquals("foreign_currency_requires_review", res.reason)
        assertEquals("USD", res.currency)
        assertEquals(49.99, res.amount ?: 0.0, 0.001)
        assertEquals("2026-11-06", res.txDateIso)
        assertNotNull(res.reviewPromptAr)
    }

    @Test
    fun `Fee already included in principal amount matches balance arithmetic without double-charging`() {
        val sms = "تم تحويل مبلغ 501.00 جنيه إلى ahmed.ali@instapay رسوم التحويل 1.00 جنيه رصيدك الحالي 499.00 جنيه بتاريخ 06/11/2026"
        val res = SmsParserEngine.parseSms(
            rawOrigin = "VF-Cash",
            rawBody = sms,
            smsTimestampMillis = sampleTimestamp,
            previousAccountBalance = 1000.00
        )
        assertEquals(SmsParserEngine.ParseConfidence.CONFIDENT_AUTO, res.confidence)
        assertEquals(SmsParserEngine.ArithmeticStatus.MATCH, res.arithmeticStatus)
        assertTrue("Expected feeAlreadyIncluded=true when 1000 - 501 == 499", res.feeAlreadyIncluded)
        assertEquals(501.00, res.amount ?: 0.0, 0.001)
        assertEquals("ahmed.ali@instapay", res.counterparty)
    }

    @Test
    fun `Arabic custom bank names produce distinct deterministic non-colliding bank IDs`() {
        val id1 = SmsOriginValidator.sanitizeBankId("BANK_بنك التعمير")
        val id2 = SmsOriginValidator.sanitizeBankId("BANK_بنك البركة")
        val id1Repeat = SmsOriginValidator.sanitizeBankId("BANK_بنك التعمير")

        assertTrue(id1.startsWith("BANK_") && id1.length > 6)
        assertTrue(id2.startsWith("BANK_") && id2.length > 6)
        assertEquals(id1, id1Repeat)
        org.junit.Assert.assertNotEquals(id1, id2)
    }
}



