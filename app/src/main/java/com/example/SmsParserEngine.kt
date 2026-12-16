package com.example

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Deterministic, universal financial SMS parser for Naqdi.
 *
 * Strictly enforces:
 * - Zero LLM / network calls and zero user-supplied regular expressions (ReDoS-safe, 1000-char limit).
 * - Full Arabic text normalization (strips tashkeel/tatweel, normalizes alef/ya/ta-marbuta, converts
 *   Arabic-Indic and Persian digits to Western 0-9).
 * - Generic keyword classification for Credit/Deposit, Debit/Deduction, Transfer In, Transfer Out,
 *   and Payments (with optional expense `kind` sub-type: `purchase`, `bill_payment`, `atm_withdrawal`, `fee`),
 *   layered with per-bank `extraKeywords`.
 * - Arithmetic balance verification (`previousBalance +/- amount == newBalance` within 0.01 tolerance).
 * - 5-message Learning Mode for user-added banks before auto-posting is permitted.
 */
object SmsParserEngine {

    const val MAX_SMS_LENGTH = 1000

    enum class ParseConfidence {
        CONFIDENT_AUTO,
        NEEDS_USER_REVIEW,
        IGNORED_NON_FINANCIAL
    }

    enum class TransactionType(val jsValue: String) {
        EXPENSE("expense"),
        INCOME("income"),
        TRANSFER("transfer"),
        BALANCE_SNAPSHOT_ONLY("snapshot_only"),
        UNKNOWN("unknown")
    }

    enum class TransferDirection(val jsValue: String) {
        IN("in"),
        OUT("out"),
        NONE("")
    }

    enum class ArithmeticStatus {
        MATCH,
        MISMATCH,
        NO_BALANCE
    }

    data class ParsedSmsResult(
        val confidence: ParseConfidence,
        val institutionId: String?,
        val canonicalSender: String?,
        val rawOriginatingAddress: String,
        val senderTrusted: Boolean,
        val txType: TransactionType,
        val transferDir: TransferDirection,
        val amount: Double?,
        val feeAmount: Double?,
        val postBalanceSnapshot: Double?,
        val currency: String,
        val maskedIdentifier: String?,
        val referenceNumber: String?,
        val counterparty: String?,
        val txDateIso: String,
        val effectiveSmsTimestamp: Long,
        val fingerprint: String,
        val reason: String,
        val summaryNoteAr: String,
        val kind: String? = null,
        val arithmeticStatus: ArithmeticStatus = ArithmeticStatus.NO_BALANCE,
        val candidateBankId: String? = null,
        val candidateBankName: String? = null,
        val candidateAccountId: String? = null,
        val reviewPromptAr: String? = null,
        val coreFinancialText: String = "",
        val diagnosticSteps: List<String> = emptyList(),
        val patternSignature: String = "",
        val feeAlreadyIncluded: Boolean = false
    )

    /**
     * Normalizes Eastern Arabic numerals (٠-٩) and Persian numerals (۰-۹) to Western digits (0-9)
     * and collapses redundant whitespace.
     */
    fun normalizeDigitsAndText(input: String): String {
        val capped = if (input.length > MAX_SMS_LENGTH) input.substring(0, MAX_SMS_LENGTH) else input
        val sb = StringBuilder(capped.length)
        for (ch in capped) {
            when (ch) {
                in '\u0660'..'\u0669' -> sb.append((ch.code - 0x0660 + '0'.code).toChar())
                in '\u06F0'..'\u06F9' -> sb.append((ch.code - 0x06F0 + '0'.code).toChar())
                '\u066B' -> sb.append('.') // Arabic decimal separator
                '\u066C', '،' -> sb.append(',') // Arabic thousands separator / comma
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("""[ \t]+"""), " ").trim()
    }

    /**
     * Normalizes Arabic text for universal keyword matching:
     * - Strips tashkeel/harakat (\u064B..\u065F, \u0670) and tatweel (\u0640)
     * - Normalizes Alef variants (أ, إ, آ, ٱ -> ا)
     * - Normalizes Alef Maqsura (ى -> ي)
     * - Normalizes Ta-Marbuta (ة -> ه)
     * - Normalizes Hamza on Waw/Ya (ؤ -> و, ئ -> ي)
     * - Converts Arabic-Indic / Persian digits to Western 0-9
     */
    fun normalizeArabicForMatching(input: String): String {
        val digitNormalized = normalizeDigitsAndText(input)
        val sb = StringBuilder(digitNormalized.length)
        for (ch in digitNormalized) {
            when (ch) {
                in '\u064B'..'\u065F', '\u0670', '\u0640' -> {
                    // Strip tashkeel & tatweel
                }
                'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
                'ى' -> sb.append('ي')
                'ة' -> sb.append('ه')
                'ؤ' -> sb.append('و')
                'ئ' -> sb.append('ي')
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("""[ \t]+"""), " ").trim()
    }

    /**
     * ReDoS-safe plain keyword matcher (never compiles user input into a Regex).
     */
    fun containsExtraKeyword(normalizedBody: String, keywords: List<String>): String? {
        if (keywords.isEmpty() || normalizedBody.isBlank()) return null
        val lowerBody = normalizedBody.lowercase(Locale.ROOT)
        for (rawKw in keywords) {
            val cleanKw = SmsOriginValidator.sanitizeKeyword(rawKw)
            if (cleanKw.length < 2) continue
            val normKw = normalizeArabicForMatching(cleanKw).lowercase(Locale.ROOT)
            if (normKw.length < 2) continue
            var idx = lowerBody.indexOf(normKw)
            while (idx >= 0) {
                val endIdx = idx + normKw.length
                val beforeOk = idx == 0 || !lowerBody[idx - 1].isLetterOrDigit()
                val afterOk = endIdx >= lowerBody.length || !lowerBody[endIdx].isLetterOrDigit()
                if (beforeOk && afterOk) {
                    return cleanKw
                }
                idx = lowerBody.indexOf(normKw, idx + 1)
            }
        }
        return null
    }

    data class ArithmeticVerification(
        val status: ArithmeticStatus,
        val feeAlreadyIncluded: Boolean = false
    )

    /**
     * Verifies whether `previousBalance +/- amount (- feeAmount) == postBalanceSnapshot` within 0.01 tolerance,
     * and also detects when a reported service fee is already included inside the debited/transferred amount.
     */
    fun verifyBalanceArithmeticDetailed(
        previousBalance: Double?,
        txType: TransactionType,
        transferDir: TransferDirection,
        amount: Double?,
        feeAmount: Double?,
        postBalanceSnapshot: Double?
    ): ArithmeticVerification {
        if (previousBalance == null || postBalanceSnapshot == null || amount == null || amount <= 0.0) {
            return ArithmeticVerification(ArithmeticStatus.NO_BALANCE, false)
        }
        val fee = if (feeAmount != null && feeAmount > 0.0) feeAmount else 0.0
        val expectedBalance = when (txType) {
            TransactionType.INCOME -> previousBalance + amount - fee
            TransactionType.EXPENSE -> previousBalance - amount - fee
            TransactionType.TRANSFER -> when (transferDir) {
                TransferDirection.IN -> previousBalance + amount - fee
                TransferDirection.OUT -> previousBalance - amount - fee
                TransferDirection.NONE -> return ArithmeticVerification(ArithmeticStatus.NO_BALANCE, false)
            }
            else -> return ArithmeticVerification(ArithmeticStatus.NO_BALANCE, false)
        }
        if (abs(expectedBalance - postBalanceSnapshot) <= 0.011) {
            return ArithmeticVerification(ArithmeticStatus.MATCH, false)
        }
        // Check if the reported fee is already included inside the principal amount (common in Vodafone Cash / InstaPay summaries)
        if (fee > 0.0) {
            val expectedFeeIncluded = when (txType) {
                TransactionType.INCOME -> previousBalance + amount
                TransactionType.EXPENSE -> previousBalance - amount
                TransactionType.TRANSFER -> if (transferDir == TransferDirection.IN) previousBalance + amount else previousBalance - amount
                else -> Double.NaN
            }
            if (expectedFeeIncluded.isFinite() && abs(expectedFeeIncluded - postBalanceSnapshot) <= 0.011) {
                return ArithmeticVerification(ArithmeticStatus.MATCH, true)
            }
        }
        return ArithmeticVerification(ArithmeticStatus.MISMATCH, false)
    }

    /**
     * Verifies whether `previousBalance +/- amount (- feeAmount) == postBalanceSnapshot` within 0.01 tolerance.
     */
    fun verifyBalanceArithmetic(
        previousBalance: Double?,
        txType: TransactionType,
        transferDir: TransferDirection,
        amount: Double?,
        feeAmount: Double?,
        postBalanceSnapshot: Double?
    ): ArithmeticStatus = verifyBalanceArithmeticDetailed(
        previousBalance = previousBalance,
        txType = txType,
        transferDir = transferDir,
        amount = amount,
        feeAmount = feeAmount,
        postBalanceSnapshot = postBalanceSnapshot
    ).status

    private val OTP_OR_SECURITY_REGEX = Regex(
        """(?i)(?:\bOTP\b|\bverification\s+code\b|\bpasscode\b|\bpin\s+code\b|\bone[\s\-]*time\s+password\b|رمز\s*التحقق|كود\s*التحقق|كود\s*التاكيد|الرقم\s*السري\s*المتغير|كلمه\s*السر\s*لمره\s*واحده|لا\s*تشارك\s*الكود|لا\s*تشارك\s*هذا\s*الرمز)"""
    )

    private val FAILED_OR_DECLINED_REGEX = Regex(
        """(?i)(?:فشلت\s*العمليه|فشل\s*عمليه|عمليه\s*فاشله|لم\s*تتم\s*العمليه|عمليه\s*مرفوضه|تم\s*رفض|رفض\s*عمليه|غير\s*ناجحه|رصيد\s*غير\s*كاف|عدم\s*كفايه\s*الرصيد|insufficient\s+funds|declined|failed\s+transaction|transaction\s+failed|could\s+not\s+be\s+completed)"""
    )

    private val CANCELED_OR_REVERSED_REGEX = Regex(
        """(?i)(?:تم\s*الغاء|الغاء\s*عمليه|عمليه\s*ملغاه|عمليه\s*ملغيه|ملغاه|عكس\s*عمليه|عمليه\s*عكسيه|تم\s*عكس|\bcancelled\b|\bcanceled\b|\breversal\b|\breversed\b)"""
    )

    private val REFUND_REGEX = Regex(
        """(?i)(?:استرداد|مرتجع|\brefund\b|\bchargeback\b)"""
    )

    private val MARKETING_ONLY_REGEX = Regex(
        """(?i)(?:استمتع\s*بعروض|تقسيط\s*بدون\s*فوائد|تقسيط\s*0%|خصومات\s*تصل|خصم\s*\d+\s*%|اشترك\s*الان|حمل\s*تطبيق|عروض\s*الصيف|عرض\s*خاص|كاش\s*باك\s*(?:يصل\s*الي|فوري|مجاني)|احصل\s*علي\s*(?:كاش\s*باك|هديه|نقاط)|مبروك\s*(?:فزت|ربحت)|\bspecial\s+offer\b|\bpromo(?:tion)?\b)"""
    )

    private val INFORMATIONAL_OR_STATEMENT_REGEX = Regex(
        """(?i)(?:تم\s*اصدار\s*كشف\s*(?:ال)?حساب|كشف\s*الحساب\s*الشهري|الحد\s*الادني\s*للسداد|تذكير\s*بسداد|موعد\s*(?:استحقاق|القسط)|تم\s*(?:تفعيل|ايقاف|تجديد|اصدار)\s*(?:ال)?بطاق[هة]|تم\s*تغيير\s*الرقم\s*السري|تم\s*زياده\s*الحد\s*الائتماني|مبلغ\s*معلق|حجز\s*مؤقت|\bstatement\s+(?:is\s+ready|issued|generated)\b|\bminimum\s+(?:amount\s+)?due\b|\bpayment\s+reminder\b|\bdue\s+date\b|\bcard\s+(?:activated|blocked|suspended|renewed)\b|\bpin\s+(?:changed|reset)\b|\blimit\s+(?:increased|updated)\b|\bpre[\-\s]?auth(?:orization)?\b)"""
    )

    private val EXECUTED_CUE_REGEX = Regex(
        """(?i)(?:تم\s*(?:دفع|الدفع|خصم|الخصم|سحب|السحب|سداد|السداد|شراء|الشراء|ايداع|الايداع|اضافه|الاضافه|تحويل|التحويل|استلام)|رصيد(?:\s+\w+){0,3}\s+(?:الحالي|المتاح)|الرصيد\s*(?:الحالي|المتاح|بعد)|رقم\s*العمليه|\b(?:debited|credited|withdrawn|transferred|received|paid|available\s+balance|current\s+balance)\b)"""
    )

    private val USSD_OR_PRE_CONFIRMATION_REGEX = Regex(
        """(?i)(?:لتاكيد\s*(?:دفع|الدفع|عمليه|سداد|شراء|تحويل|سحب)|للتاكيد\s*(?:اطلب|اضغط|اتصل)|(?:اطلب|اتصل\s*بـ?|\bdial\b)\s*[*#]\d[\d\*#]{1,}|[*#]\d+\*\d+[*#]|\bto\s+confirm\s+(?:payment|transfer|purchase|transaction)\b|\bconfirm\s+by\s+dialing\b|\bconfirm\s+your\s+payment\b)"""
    )

    private val PROMO_FOOTER_SPLIT_REGEX = Regex(
        """(?i)(?:^|\s|[.,،؛!])\s*(?:[اإ]ستخدم\s*خدمات|وتابع\s*كل\s*مصروفاتك|تابع\s*كل\s*مصروفاتك|دلوقتي\s*ول[اأإآ]ول\s*مر[ةه]|يمكنك\s*متابع[ةه]|يمكنك\s*ال[اآ]ن\s*شحن|لمعرف[ةه]\s*المزيد|للمزيد\s*(?:من\s*التفاصيل|[اإ]ضغط|دوس)|دوس\s*عل[ىي]|[اإ]ضغط\s*هنا|حمل\s*تطبيق|تقدر\s*تشحن\s*[اأ]ي\s*كارت|follow\s+your\s+transactions|download\s+(?:our|the)\s+app|for\s+more\s+info)"""
    )

    private val URL_REGEX = Regex("""(?i)https?://\S+""")

    private fun isolateFinancialCore(cleanBody: String, normBody: String): Pair<String, String> {
        var normCore = URL_REGEX.replace(normBody, " ").replace(Regex("""\s+"""), " ").trim()
        var cleanCore = URL_REGEX.replace(cleanBody, " ").replace(Regex("""\s+"""), " ").trim()

        val splitMatch = PROMO_FOOTER_SPLIT_REGEX.find(normCore)
        if (splitMatch != null && splitMatch.range.first >= 12) {
            normCore = normCore.substring(0, splitMatch.range.first).trim()
            val cleanSplit = PROMO_FOOTER_SPLIT_REGEX.find(cleanCore)
            if (cleanSplit != null && cleanSplit.range.first >= 12) {
                cleanCore = cleanCore.substring(0, cleanSplit.range.first).trim()
            }
        }
        return cleanCore to normCore
    }

    fun parseSms(
        rawOrigin: String?,
        rawBody: String?,
        smsTimestampMillis: Long,
        userApprovedBindings: Map<String, String> = emptyMap(),
        isManualPaste: Boolean = false,
        bankRegistry: List<SmsOriginValidator.BankRecord> = SmsOriginValidator.DEFAULT_BUILT_IN_BANKS,
        linkedAccounts: List<SmsOriginValidator.LinkedAccountRecord> = emptyList(),
        rejectedSenderBindings: Set<String> = emptySet(),
        previousAccountBalance: Double? = null
    ): ParsedSmsResult {
        val cappedRaw = (rawBody ?: "").take(MAX_SMS_LENGTH)
        val cleanBody = normalizeDigitsAndText(cappedRaw)
        val normBody = normalizeArabicForMatching(cappedRaw)
        val (coreCleanBody, coreNormBody) = isolateFinancialCore(cleanBody, normBody)
        val steps = mutableListOf<String>()
        if (coreNormBody.length < normBody.length) {
            steps += "1. عزل النص المالي الأساسي وتجاهل الترويج/الروابط الملحقة"
        } else {
            steps += "1. تطبيع النص والأرقام العربية والإنجليزية"
        }

        val originVal = if (isManualPaste && rawOrigin.isNullOrBlank()) {
            SmsOriginValidator.validateOrigin(
                rawOrigin = "MANUAL_PASTE",
                userApprovedBindings = userApprovedBindings,
                bodyHint = coreCleanBody,
                bankRegistry = bankRegistry,
                linkedAccounts = linkedAccounts,
                rejectedSenderBindings = rejectedSenderBindings
            )
        } else {
            SmsOriginValidator.validateOrigin(
                rawOrigin = rawOrigin,
                userApprovedBindings = userApprovedBindings,
                bodyHint = coreCleanBody,
                bankRegistry = bankRegistry,
                linkedAccounts = linkedAccounts,
                rejectedSenderBindings = rejectedSenderBindings
            )
        }

        val fallbackDateIso = formatIsoDate(smsTimestampMillis)

        // 1. Reject personal/subscriber phone numbers immediately (unless explicit manual paste)
        if (!isManualPaste && originVal.trustLevel == SmsOriginValidator.SenderTrustLevel.REJECTED_SUBSCRIBER_NUMBER) {
            steps += "2. رفض المرسل: رقم هاتف شخصي غير بنكي"
            return buildIgnored(originVal, cleanBody, smsTimestampMillis, fallbackDateIso, "rejected_subscriber_phone", coreCleanBody, steps)
        }

        if (cleanBody.isBlank()) {
            steps += "2. تجاهل: نص الرسالة فارغ"
            return buildIgnored(originVal, cleanBody, smsTimestampMillis, fallbackDateIso, "empty_body", coreCleanBody, steps)
        }

        // 2. Reject OTP / verification codes immediately
        if (OTP_OR_SECURITY_REGEX.containsMatchIn(coreNormBody)) {
            steps += "2. تجاهل: رسالة رمز تحقق OTP / أمان"
            return buildIgnored(originVal, cleanBody, smsTimestampMillis, fallbackDateIso, "otp_or_security_code_ignored", coreCleanBody, steps)
        }

        // 2b. Reject USSD confirmation / pre-authorization prompts (e.g., "لتأكيد دفع ... اطلب *9*55#")
        if (USSD_OR_PRE_CONFIRMATION_REGEX.containsMatchIn(coreNormBody) && !EXECUTED_CUE_REGEX.containsMatchIn(coreNormBody)) {
            steps += "2. تجاهل: طلب تأكيد مسبق / كود USSD قبل تنفيذ العملية"
            return buildIgnored(originVal, cleanBody, smsTimestampMillis, fallbackDateIso, "ussd_or_pre_confirmation_ignored", coreCleanBody, steps)
        }

        // 3. Reject failed / declined transactions immediately
        if (FAILED_OR_DECLINED_REGEX.containsMatchIn(coreNormBody)) {
            steps += "2. تجاهل: معاملة فاشلة أو مرفوضة"
            return buildIgnored(originVal, cleanBody, smsTimestampMillis, fallbackDateIso, "failed_or_declined_ignored", coreCleanBody, steps)
        }

        // 4. Reject canceled or reversed transactions immediately
        if (CANCELED_OR_REVERSED_REGEX.containsMatchIn(coreNormBody)) {
            steps += "2. تجاهل: معاملة ملغاة أو معكوسة"
            return buildIgnored(originVal, cleanBody, smsTimestampMillis, fallbackDateIso, "canceled_or_reversed_ignored", coreCleanBody, steps)
        }

        // 5. Reject promotional / marketing-only messages immediately
        if (MARKETING_ONLY_REGEX.containsMatchIn(coreNormBody) && !EXECUTED_CUE_REGEX.containsMatchIn(coreNormBody)) {
            steps += "2. تجاهل: رسالة تسويقية بدون معاملة منفذة"
            return buildIgnored(originVal, cleanBody, smsTimestampMillis, fallbackDateIso, "marketing_message_ignored", coreCleanBody, steps)
        }

        // 5b. Reject credit card statements, payment reminders, card admin notices, and pre-auth holds
        if (INFORMATIONAL_OR_STATEMENT_REGEX.containsMatchIn(coreNormBody) && !EXECUTED_CUE_REGEX.containsMatchIn(coreNormBody)) {
            steps += "2. تجاهل: إشعار كشف حساب أو تذكير سداد أو إشعار إداري بدون خصم/إيداع منفذ"
            return buildIgnored(originVal, cleanBody, smsTimestampMillis, fallbackDateIso, "informational_statement_or_reminder_ignored", coreCleanBody, steps)
        }

        // 6. Extract common fields from the isolated financial core
        val maskedId = extractMaskedIdentifier(coreCleanBody, coreNormBody)
        val refNo = extractReferenceNumber(coreCleanBody, coreNormBody)
        val parsedDate = extractDateAndTimestamp(coreCleanBody, smsTimestampMillis)
        val postBalance = extractPostBalanceSnapshot(coreCleanBody, coreNormBody)
        val rawFeeAmt = extractServiceFee(coreCleanBody, coreNormBody)

        val matchedBank = originVal.bank
        val effectiveBankId = originVal.effectiveBankId
        val effectiveCanonicalSender = originVal.effectiveCanonicalSender
        val isLast4DiscoveryCandidate = originVal.trustLevel == SmsOriginValidator.SenderTrustLevel.LAST4_CANDIDATE_MATCH
        val reviewPrompt = if (isLast4DiscoveryCandidate && !originVal.candidateBankName.isNullOrBlank()) {
            "هل الرسالة دي من بنك ${originVal.candidateBankName}؟"
        } else null

        // Resolve previous known balance for arithmetic check (explicit param or from matched linkedAccount)
        val resolvedPrevBalance = previousAccountBalance ?: run {
            val exactMaskMatch = if (effectiveBankId != null && !maskedId.isNullOrBlank()) {
                linkedAccounts.firstOrNull { acc ->
                    acc.bankId.equals(effectiveBankId, ignoreCase = true) && acc.last4 == maskedId
                }
            } else null
            val candidateMatch = if (isLast4DiscoveryCandidate) {
                linkedAccounts.firstOrNull { acc -> acc.accountId == originVal.candidateAccountId }
            } else null
            val bankWalletMatch = if (exactMaskMatch == null && candidateMatch == null && effectiveBankId != null) {
                val bankAccounts = linkedAccounts.filter { it.bankId.equals(effectiveBankId, ignoreCase = true) }
                if (maskedId.isNullOrBlank()) {
                    bankAccounts.singleOrNull { it.last4.isEmpty() } ?: bankAccounts.singleOrNull()
                } else {
                    bankAccounts.singleOrNull { it.last4.isEmpty() }
                }
            } else null
            (exactMaskMatch ?: candidateMatch ?: bankWalletMatch)?.lastKnownBalance
        }

        steps += "3. جهة التحليل: ${originVal.effectiveBankName ?: "غير معروفة"} (${originVal.trustLevel.name})"

        // 7. Refunds -> always route to NEEDS_USER_REVIEW (never auto-record)
        if (REFUND_REGEX.containsMatchIn(coreNormBody)) {
            val revAmt = extractPrimaryTransactionAmount(coreCleanBody, coreNormBody, postBalance, rawFeeAmt)
            val fp = computeFingerprint(effectiveBankId ?: originVal.normalizedOrigin, parsedDate.first, revAmt, postBalance, refNo, cleanBody, smsTimestampMillis)
            val patSig = computePatternSignature(originVal.rawOriginatingAddress, cleanBody)
            val arith = verifyBalanceArithmetic(resolvedPrevBalance, TransactionType.INCOME, TransferDirection.NONE, revAmt, rawFeeAmt, postBalance)
            steps += "4. تم رصد عملية استرداد/مرتجع — تُحوّل للمراجعة"
            return ParsedSmsResult(
                confidence = ParseConfidence.NEEDS_USER_REVIEW,
                institutionId = effectiveBankId,
                canonicalSender = effectiveCanonicalSender,
                rawOriginatingAddress = originVal.rawOriginatingAddress,
                senderTrusted = originVal.isTrustedForAuto,
                txType = TransactionType.INCOME,
                transferDir = TransferDirection.NONE,
                amount = revAmt,
                feeAmount = rawFeeAmt,
                postBalanceSnapshot = postBalance,
                currency = detectCurrency(coreCleanBody, matchedBank?.currency),
                maskedIdentifier = maskedId,
                referenceNumber = refNo,
                counterparty = null,
                txDateIso = parsedDate.first,
                effectiveSmsTimestamp = parsedDate.second,
                fingerprint = fp,
                reason = if (isLast4DiscoveryCandidate) "last4_sender_confirmation_prompt" else "refund_requires_review",
                summaryNoteAr = "عملية استرداد / مرتجع تحتاج مراجعة",
                kind = null,
                arithmeticStatus = arith,
                candidateBankId = originVal.candidateBankId,
                candidateBankName = originVal.candidateBankName,
                candidateAccountId = originVal.candidateAccountId,
                reviewPromptAr = reviewPrompt,
                coreFinancialText = coreCleanBody,
                diagnosticSteps = steps.toList(),
                patternSignature = patSig
            )
        }

        // 8. Generic & extraKeywords financial intent classification
        var classification = classifyFinancialIntent(coreCleanBody, coreNormBody, matchedBank, postBalance, rawFeeAmt, maskedId)

        if (classification == null) {
            if ((effectiveBankId != null || isLast4DiscoveryCandidate) &&
                (postBalance != null || Regex("""\d+(?:\.\d+)?""").containsMatchIn(coreCleanBody))
            ) {
                val fallbackAmt = extractPrimaryTransactionAmount(coreCleanBody, coreNormBody, postBalance, rawFeeAmt, maskedId)
                // If previousBalance & postBalance are both available, infer likely direction for 1-tap review
                var inferredType = if (fallbackAmt == null && postBalance != null) TransactionType.BALANCE_SNAPSHOT_ONLY else TransactionType.UNKNOWN
                var inferredArith = ArithmeticStatus.NO_BALANCE
                if (resolvedPrevBalance != null && postBalance != null && fallbackAmt != null && fallbackAmt > 0.0) {
                    val delta = postBalance - resolvedPrevBalance
                    val fee = rawFeeAmt?.takeIf { it > 0.0 } ?: 0.0
                    if (delta < 0.0 && (abs(abs(delta) - fallbackAmt) <= 0.011 || abs(abs(delta) - (fallbackAmt + fee)) <= 0.011)) {
                        inferredType = TransactionType.EXPENSE
                        inferredArith = ArithmeticStatus.MATCH
                        steps += "4. استنتاج ذكي بالفرق الحسابي: مصروف ($fallbackAmt) مطابق للرصيد السابق"
                    } else if (delta > 0.0 && abs(delta - fallbackAmt) <= 0.011) {
                        inferredType = TransactionType.INCOME
                        inferredArith = ArithmeticStatus.MATCH
                        steps += "4. استنتاج ذكي بالفرق الحسابي: دخل ($fallbackAmt) مطابق للرصيد السابق"
                    }
                }
                val fp = computeFingerprint(effectiveBankId ?: originVal.normalizedOrigin, parsedDate.first, fallbackAmt, postBalance, refNo, cleanBody, smsTimestampMillis)
                val patSig = computePatternSignature(originVal.rawOriginatingAddress, cleanBody)
                if (inferredArith != ArithmeticStatus.MATCH) {
                    steps += "4. قالب غير مألوف لجهة معروفة — تحويل لقائمة المراجعة"
                }
                return ParsedSmsResult(
                    confidence = ParseConfidence.NEEDS_USER_REVIEW,
                    institutionId = effectiveBankId,
                    canonicalSender = effectiveCanonicalSender,
                    rawOriginatingAddress = originVal.rawOriginatingAddress,
                    senderTrusted = originVal.isTrustedForAuto,
                    txType = inferredType,
                    transferDir = TransferDirection.NONE,
                    amount = fallbackAmt,
                    feeAmount = rawFeeAmt,
                    postBalanceSnapshot = postBalance,
                    currency = detectCurrency(coreCleanBody, matchedBank?.currency),
                    maskedIdentifier = maskedId,
                    referenceNumber = refNo,
                    counterparty = null,
                    txDateIso = parsedDate.first,
                    effectiveSmsTimestamp = parsedDate.second,
                    fingerprint = fp,
                    reason = if (isLast4DiscoveryCandidate) "last4_sender_confirmation_prompt" else "unknown_template_requires_review",
                    summaryNoteAr = reviewPrompt ?: "رسالة بنكية بصيغة غير مكتملة أو غير مألوفة تحتاج مراجعة",
                    kind = null,
                    arithmeticStatus = inferredArith,
                    candidateBankId = originVal.candidateBankId,
                    candidateBankName = originVal.candidateBankName,
                    candidateAccountId = originVal.candidateAccountId,
                    reviewPromptAr = reviewPrompt,
                    coreFinancialText = coreCleanBody,
                    diagnosticSteps = steps.toList(),
                    patternSignature = patSig
                )
            }
            steps += "4. لم يُرصد محتوى مالي مكتمل — تجاهل"
            return buildIgnored(originVal, cleanBody, smsTimestampMillis, fallbackDateIso, "non_financial_ignored", coreCleanBody, steps)
        }

        // 8b. Smart Arithmetic Self-Correction:
        // (i) Resolve conflicting direction using exact balance delta when available
        if (classification.isAmbiguous && resolvedPrevBalance != null && postBalance != null &&
            classification.amount != null && classification.amount > 0.0
        ) {
            val delta = postBalance - resolvedPrevBalance
            val fee = classification.feeAmount?.takeIf { it > 0.0 } ?: 0.0
            val amt = classification.amount
            if (classification.txType == TransactionType.TRANSFER &&
                (abs(abs(delta) - amt) <= 0.011 || (fee > 0.0 && abs(abs(delta) - (amt + fee)) <= 0.011))
            ) {
                val resolvedDir = if (delta > 0.0) TransferDirection.IN else TransferDirection.OUT
                classification = classification.copy(
                    transferDir = resolvedDir,
                    isAmbiguous = false,
                    feeAmount = if (resolvedDir == TransferDirection.IN) null else classification.feeAmount,
                    summaryNoteAr = if (resolvedDir == TransferDirection.IN) "تحويل وارد (${originVal.effectiveBankName ?: "الحساب"})" else "تحويل صادر (${originVal.effectiveBankName ?: "الحساب"})"
                )
                steps += "4ب. حسم اتجاه التحويل رياضياً عبر فرق الرصيد (${if (resolvedDir == TransferDirection.IN) "وارد" else "صادر"})"
            } else if (classification.txType == TransactionType.UNKNOWN &&
                (abs(abs(delta) - amt) <= 0.011 || (fee > 0.0 && abs(abs(delta) - (amt + fee)) <= 0.011))
            ) {
                val resolvedType = if (delta > 0.0) TransactionType.INCOME else TransactionType.EXPENSE
                classification = classification.copy(
                    txType = resolvedType,
                    isAmbiguous = false,
                    feeAmount = if (resolvedType == TransactionType.INCOME) null else classification.feeAmount,
                    summaryNoteAr = if (resolvedType == TransactionType.INCOME) "إيداع / إضافة رصيد (${originVal.effectiveBankName ?: "الحساب"})" else "خصم / مشتريات (${originVal.effectiveBankName ?: "الحساب"})"
                )
                steps += "4ب. حسم نوع المعاملة رياضياً عبر فرق الرصيد (${resolvedType.jsValue})"
            }
        }

        var arithDetail = verifyBalanceArithmeticDetailed(
            previousBalance = resolvedPrevBalance,
            txType = classification.txType,
            transferDir = classification.transferDir,
            amount = classification.amount,
            feeAmount = classification.feeAmount,
            postBalanceSnapshot = postBalance
        )

        // (ii) If primary amount yields MISMATCH and multiple candidate amounts exist in the SMS,
        // pick the unique candidate amount that mathematically satisfies the post-balance equation!
        if (arithDetail.status == ArithmeticStatus.MISMATCH && resolvedPrevBalance != null && postBalance != null) {
            val candidates = extractAllCandidateAmounts(coreCleanBody, coreNormBody, postBalance, rawFeeAmt, maskedId)
                .filter { cand -> classification.amount == null || abs(cand - classification.amount!!) > 0.009 }
            val matchingCandidates = candidates.mapNotNull { cand ->
                val check = verifyBalanceArithmeticDetailed(
                    previousBalance = resolvedPrevBalance,
                    txType = classification.txType,
                    transferDir = classification.transferDir,
                    amount = cand,
                    feeAmount = classification.feeAmount,
                    postBalanceSnapshot = postBalance
                )
                if (check.status == ArithmeticStatus.MATCH) cand to check else null
            }
            if (matchingCandidates.size == 1) {
                val (verifiedAmt, verifiedDetail) = matchingCandidates.first()
                classification = classification.copy(amount = verifiedAmt, isAmbiguous = false)
                arithDetail = verifiedDetail
                steps += "4ج. تصحيح ذكي للمبلغ إلى $verifiedAmt لأنه يطابق معادلة الرصيد بدقة"
            }
        }

        val arithStatus = arithDetail.status
        val feeAlreadyIncluded = arithDetail.feeAlreadyIncluded
        steps += "4. التصنيف: ${classification.txType.jsValue}${if (classification.transferDir != TransferDirection.NONE) "/${classification.transferDir.jsValue}" else ""} | المبلغ: ${classification.amount ?: "-"} | الرسوم: ${classification.feeAmount ?: 0.0}${if (feeAlreadyIncluded) " (مشمولة)" else ""} | الرصيد: ${postBalance ?: "-"}"
        steps += "5. التحقق الحسابي: ${arithStatus.name}${if (resolvedPrevBalance != null) " (الرصيد السابق $resolvedPrevBalance)" else " (بدون رصيد سابق)"}"

        val fp = computeFingerprint(
            effectiveBankId ?: originVal.normalizedOrigin,
            parsedDate.first,
            classification.amount,
            postBalance,
            refNo,
            cleanBody,
            smsTimestampMillis
        )

        val hasValidTypeAndDir = when (classification.txType) {
            TransactionType.EXPENSE, TransactionType.INCOME -> true
            TransactionType.TRANSFER -> classification.transferDir == TransferDirection.IN || classification.transferDir == TransferDirection.OUT
            else -> false
        }

        val expectedCurrency = matchedBank?.currency?.trim()?.uppercase(Locale.ROOT)?.ifBlank { "EGP" } ?: "EGP"
        val hasCurrencyMismatch = !classification.currency.equals(expectedCurrency, ignoreCase = true)
        val effectiveReviewPrompt = when {
            !reviewPrompt.isNullOrBlank() -> reviewPrompt
            hasCurrencyMismatch -> "معاملة بعملة أجنبية (${classification.currency}) — يرجى مراجعة القيمة المعادلة بـ $expectedCurrency قبل الترصيد"
            else -> null
        }

        val isBankTrusted = matchedBank != null && (matchedBank.builtIn || (matchedBank.trusted && matchedBank.confirmedCount >= 5))
        val isLearningModeBank = matchedBank != null && !matchedBank.builtIn && (!matchedBank.trusted || matchedBank.confirmedCount < 5)
        val isSenderBoundOrTrusted = originVal.isTrustedForAuto ||
            originVal.trustLevel == SmsOriginValidator.SenderTrustLevel.LEARNING_MODE_BOUND_SENDER

        val qualifiesForAuto = effectiveBankId != null &&
            isBankTrusted &&
            !isLast4DiscoveryCandidate &&
            !hasCurrencyMismatch &&
            (originVal.isTrustedForAuto || isManualPaste) &&
            !classification.isAmbiguous &&
            hasValidTypeAndDir &&
            (classification.amount != null && classification.amount > 0.0) &&
            arithStatus != ArithmeticStatus.MISMATCH

        val finalConfidence = if (qualifiesForAuto) {
            ParseConfidence.CONFIDENT_AUTO
        } else {
            ParseConfidence.NEEDS_USER_REVIEW
        }

        val finalReason = when {
            isLast4DiscoveryCandidate -> "last4_sender_confirmation_prompt"
            hasCurrencyMismatch -> "foreign_currency_requires_review"
            arithStatus == ArithmeticStatus.MISMATCH -> "arithmetic_balance_mismatch_requires_review"
            isLearningModeBank -> "learning_mode_review_required"
            qualifiesForAuto -> "matched_verified_template"
            effectiveBankId == null -> "unknown_institution_requires_review"
            !originVal.isTrustedForAuto && !isManualPaste -> "unverified_sender_origin_requires_approval"
            classification.isAmbiguous || !hasValidTypeAndDir -> "ambiguous_direction_or_fields"
            else -> "missing_required_amount_requires_review"
        }
        steps += "6. القرار النهائي: ${finalConfidence.name} ($finalReason)"

        val patSig = computePatternSignature(originVal.rawOriginatingAddress, cleanBody)

        return ParsedSmsResult(
            confidence = finalConfidence,
            institutionId = effectiveBankId,
            canonicalSender = effectiveCanonicalSender,
            rawOriginatingAddress = originVal.rawOriginatingAddress,
            senderTrusted = isSenderBoundOrTrusted,
            txType = classification.txType,
            transferDir = classification.transferDir,
            amount = classification.amount,
            feeAmount = classification.feeAmount,
            postBalanceSnapshot = postBalance,
            currency = classification.currency,
            maskedIdentifier = maskedId,
            referenceNumber = refNo,
            counterparty = classification.counterparty,
            txDateIso = parsedDate.first,
            effectiveSmsTimestamp = parsedDate.second,
            fingerprint = fp,
            reason = finalReason,
            summaryNoteAr = classification.summaryNoteAr,
            kind = classification.kind,
            arithmeticStatus = arithStatus,
            candidateBankId = originVal.candidateBankId,
            candidateBankName = originVal.candidateBankName,
            candidateAccountId = originVal.candidateAccountId,
            reviewPromptAr = effectiveReviewPrompt,
            coreFinancialText = coreCleanBody,
            diagnosticSteps = steps.toList(),
            patternSignature = patSig,
            feeAlreadyIncluded = feeAlreadyIncluded
        )
    }

    private data class IntentClassification(
        val txType: TransactionType,
        val transferDir: TransferDirection,
        val amount: Double?,
        val feeAmount: Double?,
        val currency: String,
        val counterparty: String?,
        val isAmbiguous: Boolean,
        val summaryNoteAr: String,
        val kind: String? = null
    )

    private fun classifyFinancialIntent(
        cleanBody: String,
        normBody: String,
        bank: SmsOriginValidator.BankRecord?,
        postBalance: Double?,
        extractedFee: Double?,
        maskedId: String? = null
    ): IntentClassification? {
        val extra = bank?.extraKeywords ?: SmsOriginValidator.ExtraKeywords()
        val matchedExtraTransfer = containsExtraKeyword(normBody, extra.transfer)
        val matchedExtraCredit = containsExtraKeyword(normBody, extra.credit)
        val matchedExtraDebit = containsExtraKeyword(normBody, extra.debit)
        val matchedExtraPayment = containsExtraKeyword(normBody, extra.payment)

        val genericTransferIn = Regex(
            """(?i)(?:تم\s*استلام\s*(?:مبلغ|تحويل|قيمه)?|استلمت\s*(?:مبلغ|تحويل)?|تحويل\s*وارد|تحويل\s*لحظي\s*وارد|اضافه\s*(?:مبلغ\s*)?تحويل|تم\s*اضافه\s*تحويل|ايداع\s*تحويل|انستاباي\s*وارد|\breceived\b.*?\bfrom\b|\bincoming\s+transfer\b|\binward\s+transfer\b|\btransfer\s+from\b|\binstant\s+transfer\s+(?:to\s+your\s+account|received)\b)"""
        ).containsMatchIn(normBody)

        val genericTransferOut = Regex(
            """(?i)(?:تم\s*تحويل|تم\s*التحويل|قمت\s*بتحويل|تحويل\s*(?:مبلغ|بقيمه|قيمه)|تحويل\s*صادر|تحويل\s*لحظي\s*صادر|خصم\s*تحويل|لتحويل\s*(?:لحظي|انستاباي|مبلغ|بنكي)?|تحويل\s*الي\s*(?:حساب|رقم|محفظه)|انستاباي\s*صادر|\btransferred\b.*?\bto\b|\btransfer\s+to\b|\boutgoing\s+transfer\b|\boutward\s+transfer\b|\bsent\s+to\b|\btransfer\s+of\b)"""
        ).containsMatchIn(normBody) || (!genericTransferIn && Regex(
            """(?i)(?:تحويل\s*لحظي|تحويل\s*انستاباي|عمليه\s*تحويل|\binstant\s+transfer\b|\bipn\s+transfer\b)"""
        ).containsMatchIn(normBody) && !Regex("""(?i)(?:وارد|استلام|اضافه|ايداع|\bincoming\b|\binward\b|\bcredited\b|\breceived\b)""").containsMatchIn(normBody))

        val hasIncomingCue = Regex("""(?i)(?:وارد|من\s*حساب|من\s*رقم|اضافه|ايداع|\bfrom\b|\bincoming\b|\binward\b|\bcredited\b)""").containsMatchIn(normBody)
        val hasOutgoingCue = Regex("""(?i)(?:صادر|الي\s*حساب|الي\s*رقم|خصم|\bto\b|\boutgoing\b|\boutward\b|\bdebited\b)""").containsMatchIn(normBody)

        val hasTransferOut = genericTransferOut || (matchedExtraTransfer != null && (!hasIncomingCue || hasOutgoingCue))
        val hasTransferIn = genericTransferIn || (matchedExtraTransfer != null && hasIncomingCue && !hasOutgoingCue)

        // Generic Debit / Payment / Withdrawal detection on normalized text
        val genericDebit = Regex(
            """(?i)(?:تم\s*خصم|تم\s*دفع|تم\s*الدفع|تم\s*سداد|و\s*خصم|خصم\s*من\s*(?:حسابكم|حسابك|بطاقتكم|بطاقتك|حساب|بطاقه|محفظتك)|حركه\s*خصم|تم\s*سحب|سحب\s*نقدي|سحب\s*صراف|سحب\s*من|شراء\s*بمبلغ|عمليه\s*شراء|معامله\s*شراء|مشتريات\s*(?:بمبلغ|بطاقه)?|دفع\s*(?:ال)?فاتوره|دفع\s*(?:مبلغ|بقيمه|قيمه|رسوم)|سداد\s*(?:ال)?فاتوره|سداد\s*مستحقات|سداد\s*خدمه|سداد\s*مبلغ|خصم\s*مبلغ|مدفوعات|\bdebited\b|\bpurchase\b|\bwithdrawal\b|\bwithdrawn\b|\bpayment\s+(?:of|completed)\b|\bbill\s+payment\b|\bpos\s+purchase\b|\bcharged\b|\bpaid\b)"""
        ).containsMatchIn(normBody)

        // Generic Credit / Deposit detection on normalized text
        val genericCredit = Regex(
            """(?i)(?:تم\s*ايداع|ايداع\s*(?:نقدي|بمبلغ|في\s*حسابكم|في\s*حسابك|بحسابكم|بحسابك|مرتب)|حركه\s*ايداع|تم\s*اضافه|اضافه\s*(?:مبلغ|الي\s*حسابكم|لحسابكم|لحسابك|بحسابكم)|تحويل\s*مرتب|اضافه\s*راتب|اضافه\s*عائد|\bcredited\b|\bdeposit(?:ed)?\b|\bsalary\b|\bcredit\s+alert\b)"""
        ).containsMatchIn(normBody)

        val hasDebit = genericDebit || matchedExtraDebit != null || matchedExtraPayment != null
        val hasCredit = genericCredit || matchedExtraCredit != null

        val instLabel = bank?.name ?: "الحساب"
        val detectedCurrency = detectCurrency(cleanBody, bank?.currency)

        // 1. Outgoing Transfer
        if (hasTransferOut && !hasTransferIn) {
            val amt = extractTransferOutAmount(cleanBody, normBody)
                ?: extractPrimaryTransactionAmount(cleanBody, normBody, postBalance, extractedFee, maskedId)
            val party = extractCounterparty(cleanBody, normBody, isOutgoing = true)
            val note = buildString {
                append("تحويل صادر")
                if (!party.isNullOrBlank()) append(" إلى $party")
                append(" ($instLabel)")
            }
            return IntentClassification(
                txType = TransactionType.TRANSFER,
                transferDir = TransferDirection.OUT,
                amount = amt,
                feeAmount = extractedFee,
                currency = detectedCurrency,
                counterparty = party,
                isAmbiguous = (amt == null || amt <= 0.0),
                summaryNoteAr = note,
                kind = null
            )
        }

        // 2. Incoming Transfer
        if (hasTransferIn && !hasTransferOut) {
            val amt = extractTransferInAmount(cleanBody, normBody)
                ?: extractPrimaryTransactionAmount(cleanBody, normBody, postBalance, extractedFee, maskedId)
            val party = extractCounterparty(cleanBody, normBody, isOutgoing = false)
            val note = buildString {
                append("تحويل وارد")
                if (!party.isNullOrBlank()) append(" من $party")
                append(" ($instLabel)")
            }
            return IntentClassification(
                txType = TransactionType.TRANSFER,
                transferDir = TransferDirection.IN,
                amount = amt,
                feeAmount = null,
                currency = detectedCurrency,
                counterparty = party,
                isAmbiguous = (amt == null || amt <= 0.0),
                summaryNoteAr = note,
                kind = null
            )
        }

        // Conflicting transfer directions
        if (hasTransferOut && hasTransferIn) {
            val amt = extractPrimaryTransactionAmount(cleanBody, normBody, postBalance, extractedFee, maskedId)
            return IntentClassification(
                txType = TransactionType.TRANSFER,
                transferDir = TransferDirection.OUT,
                amount = amt,
                feeAmount = extractedFee,
                currency = detectedCurrency,
                counterparty = null,
                isAmbiguous = true,
                summaryNoteAr = "تحويل يحتاج مراجعة لتحديد الاتجاه",
                kind = null
            )
        }

        // 3. Expense / Debit / Payment (Purchase, Bill Payment, ATM Withdrawal, Fee)
        if (hasDebit && !hasCredit) {
            val amt = extractPrimaryTransactionAmount(cleanBody, normBody, postBalance, extractedFee, maskedId)
            val merchant = extractMerchantOrReason(cleanBody, normBody)
            val expenseKind = detectExpenseKind(normBody, matchedExtraPayment != null)
            // Prevent double-counting when the SMS itself is a standalone fee payment (e.g. "تم دفع مبلغ 1.0 جنيه رسوم خدمة")
            val effectiveFee = resolveAdditiveFee(normBody, amt, extractedFee, expenseKind)
            val note = if (expenseKind == "bill_payment" && !merchant.isNullOrBlank()) {
                "سداد فاتورة — $merchant"
            } else {
                val actionLabel = when (expenseKind) {
                    "atm_withdrawal" -> "سحب نقدي"
                    "bill_payment" -> "سداد فاتورة / مدفوعات"
                    "fee" -> "رسوم ومصاريف بنكية"
                    else -> "خصم / مشتريات"
                }
                buildString {
                    append(actionLabel)
                    if (!merchant.isNullOrBlank()) append(" — $merchant")
                    append(" ($instLabel)")
                }
            }
            return IntentClassification(
                txType = TransactionType.EXPENSE,
                transferDir = TransferDirection.NONE,
                amount = amt,
                feeAmount = effectiveFee,
                currency = detectedCurrency,
                counterparty = merchant,
                isAmbiguous = (amt == null || amt <= 0.0),
                summaryNoteAr = note,
                kind = expenseKind
            )
        }

        // 4. Income / Deposit / Credit / Salary
        if (hasCredit && !hasDebit) {
            val amt = extractPrimaryTransactionAmount(cleanBody, normBody, postBalance, extractedFee, maskedId)
            val note = "إيداع / إضافة رصيد ($instLabel)"
            return IntentClassification(
                txType = TransactionType.INCOME,
                transferDir = TransferDirection.NONE,
                amount = amt,
                feeAmount = null,
                currency = detectedCurrency,
                counterparty = null,
                isAmbiguous = (amt == null || amt <= 0.0),
                summaryNoteAr = note,
                kind = null
            )
        }

        // Conflicting debit and credit keywords
        if (hasDebit && hasCredit) {
            val amt = extractPrimaryTransactionAmount(cleanBody, normBody, postBalance, extractedFee, maskedId)
            return IntentClassification(
                txType = TransactionType.UNKNOWN,
                transferDir = TransferDirection.NONE,
                amount = amt,
                feeAmount = extractedFee,
                currency = detectedCurrency,
                counterparty = null,
                isAmbiguous = true,
                summaryNoteAr = "معاملة بنكية متعارضة تحتاج مراجعة",
                kind = null
            )
        }

        // 5. Balance Snapshot Only
        if (postBalance != null && extractPrimaryTransactionAmount(cleanBody, normBody, postBalance, extractedFee, maskedId) == null) {
            return IntentClassification(
                txType = TransactionType.BALANCE_SNAPSHOT_ONLY,
                transferDir = TransferDirection.NONE,
                amount = null,
                feeAmount = null,
                currency = detectedCurrency,
                counterparty = null,
                isAmbiguous = true,
                summaryNoteAr = "رسالة استعلام رصيد بدون عملية مالية مكتملة",
                kind = null
            )
        }

        return null
    }

    /**
     * Prevents double-counting a standalone fee transaction (e.g. "تم دفع مبلغ 1.0 جنيه رسوم خدمة")
     * as both `amount = 1.0` AND `feeAmount = 1.0`.
     */
    private fun resolveAdditiveFee(
        normBody: String,
        primaryAmount: Double?,
        extractedFee: Double?,
        expenseKind: String
    ): Double? {
        if (extractedFee == null || extractedFee <= 0.0) return null
        if (primaryAmount == null || abs(primaryAmount - extractedFee) > 0.009) return extractedFee
        if (expenseKind == "fee") {
            val feeTextTokens = Regex("""(?i)\b\d+(?:,\d{3})*(?:\.\d{1,2})?\b(?=\s*(?:ج\.?م\.?|جم|جنيه|EGP|LE|L\.E|USD|EUR|SAR))""")
                .findAll(normBody)
                .mapNotNull { parseAmount(it.value) }
                .count { abs(it - primaryAmount) < 0.009 }
            if (feeTextTokens <= 1) return null
        }
        return extractedFee
    }

    /**
     * Detects the optional expense `kind` sub-type (`purchase`, `bill_payment`, `atm_withdrawal`, `fee`).
     */
    fun detectExpenseKind(normBody: String, matchedPaymentExtra: Boolean = false): String {
        val hasBillCue = Regex("""(?i)(?:دفع\s*(?:ال)?فاتوره|سداد\s*(?:ال)?فاتوره|سداد\s*مستحقات|سداد\s*خدمه|فوري|myfawry|\bfawry|شحن\s*كارت|شحن\s*رصيد|كهرباء|مياه|غاز|\bbill\s+payment\b|\bbill\s+pay\b|\butility\b)""").containsMatchIn(normBody)
        val hasFeeCue = Regex("""(?i)(?:رسوم\s*(?:خدمه|الخدمه|بنكيه|اداريه|سنويه)|مصاريف\s*(?:اداريه|حساب|بنكيه)|عموله\s*(?:بنكيه|التحويل)|دمغه|\bbank\s+fee\b|\bservice\s+charge\b|\bmaintenance\s+fee\b)""").containsMatchIn(normBody)
        return when {
            hasFeeCue && !hasBillCue && !Regex("""(?i)(?:شراء|مشتريات|\bpurchase\b|\bpos\b)""").containsMatchIn(normBody) -> "fee"
            hasBillCue -> "bill_payment"
            Regex("""(?i)(?:سحب\s*نقدي|سحب\s*صراف|ماكينه\s*صراف|سحب\s*من\s*ماكينه|\batm\b|\bcash\s+withdrawal\b|\bwithdrawn\b|\bwithdrawal\b)""").containsMatchIn(normBody) -> "atm_withdrawal"
            hasFeeCue -> "fee"
            Regex("""(?i)(?:شراء|مشتريات|نقاط\s*بيع|\bpos\b|\bpurchase\b|\bcard\s+payment\b)""").containsMatchIn(normBody) -> "purchase"
            matchedPaymentExtra -> "bill_payment"
            else -> "purchase"
        }
    }

    private fun extractTransferOutAmount(cleanBody: String, normBody: String): Double? {
        val patterns = listOf(
            Regex("""(?i)(?:تم\s*تحويل\s*(?:مبلغ|بقيمه|قيمه)?|تم\s*التحويل\s*(?:بمبلغ|بقيمه)?|قمت\s*بتحويل\s*(?:مبلغ|بقيمه)?|تحويل\s*(?:لحظي|انستاباي|صادر)?\s*(?:بمبلغ|مبلغ|بقيمه|قيمه)?)\s*[:\-]?\s*(?:EGP|LE|L\.E|USD|EUR|SAR)?\s*([\d,]+(?:\.\d{1,2})?)\s*(?:ج\.?م\.?|جم|جنيه|جنيه\s*مصري|EGP|LE|L\.E|USD|EUR|SAR)?"""),
            Regex("""(?i)\b(?:transferred|sent|transfer\s+of|instant\s+transfer\s+of)\s*(?:EGP|LE|L\.E|USD|EUR|SAR)?\s*([\d,]+(?:\.\d{1,2})?)\s*(?:EGP|LE|L\.E|USD|EUR|SAR)?""")
        )
        for (p in patterns) {
            val m = p.find(normBody) ?: p.find(cleanBody)
            if (m != null) {
                parseAmount(m.groupValues[1])?.let { if (it > 0) return it }
            }
        }
        return null
    }

    private fun extractTransferInAmount(cleanBody: String, normBody: String): Double? {
        val patterns = listOf(
            Regex("""(?i)(?:تم\s*استلام\s*(?:مبلغ|تحويل\s*(?:بمبلغ|بقيمه)?)?|استلمت\s*(?:مبلغ|بقيمه)?|تحويل\s*(?:لحظي\s*)?وارد\s*(?:بمبلغ|بقيمه)?)\s*[:\-]?\s*(?:EGP|LE|L\.E|USD|EUR|SAR)?\s*([\d,]+(?:\.\d{1,2})?)\s*(?:ج\.?م\.?|جم|جنيه|جنيه\s*مصري|EGP|LE|L\.E|USD|EUR|SAR)?"""),
            Regex("""(?i)\breceived\s*(?:EGP|LE|L\.E|USD|EUR|SAR)?\s*([\d,]+(?:\.\d{1,2})?)\s*(?:EGP|LE|L\.E|USD|EUR|SAR)?""")
        )
        for (p in patterns) {
            val m = p.find(normBody) ?: p.find(cleanBody)
            if (m != null) {
                parseAmount(m.groupValues[1])?.let { if (it > 0) return it }
            }
        }
        return null
    }

    fun extractServiceFee(cleanBody: String, normBody: String = normalizeArabicForMatching(cleanBody)): Double? {
        val patterns = listOf(
            Regex("""(?i)(?:مصاريف\s*الخدمه|رسوم\s*الخدمه|رسوم\s*التحويل(?:\s*اللحظي)?|رسوم\s*انستاباي|عموله\s*التحويل|\bservice\s+fees?\b|\btransfer\s+fees?\b|\bipn\s+fees?\b|\bfees?\b)\s*[:\-]?\s*(?:ج\.?م\.?|جم|جنيه|EGP|LE|L\.E\.?)?\s*([\d,]+(?:\.\d{1,2})?)\s*(?:ج\.?م\.?|جم|جنيه|EGP|LE|L\.E\.?)?"""),
            Regex("""(?i)([\d,]+(?:\.\d{1,2})?)\s*(?:ج\.?م\.?|جم|جنيه|EGP|LE|L\.E\.?)\s*(?:مصاريف\s*الخدمه|رسوم\s*الخدمه|رسوم\s*التحويل|رسوم\s*انستاباي)""")
        )
        for (p in patterns) {
            val m = p.find(normBody) ?: p.find(cleanBody)
            if (m != null) {
                val v = parseAmount(m.groupValues[1])
                if (v != null && v > 0.0) return v
            }
        }
        return null
    }

    fun extractPostBalanceSnapshot(cleanBody: String, normBody: String = normalizeArabicForMatching(cleanBody)): Double? {
        val patterns = listOf(
            Regex("""(?i)(?:رصيد(?:\s+(?:حسابك|حسابكم|محفظتك|محفظتكم|المحفظ[ةه]|بطاقتك|بطاقتكم))?(?:\s+في\s+فودافون\s+كاش)?\s+(?:الحالي|المتاح|الجديد)(?:\s+الحالي)?|الرصيد\s*(?:المتاح|الحالي|الجديد|المتبقي)\s*(?:الحالي)?|رصيدك\s*(?:الحالي|المتاح|المتبقي)\s*(?:هو)?|رصيدك\s*(?:الآن|الان)|الرصيد\s*بعد\s*العملي[ةه]|المتبقي\s*(?:في|ب)(?:حسابك|محفظتك)|رصيد\s*حسابك\s*(?:الحالي|المتاح)?|رصيد\s*حسابكم\s*(?:الحالي|المتاح)?|رصيد\s*المحفظ[ةه]\s*(?:الحالي|المتاح)?|رصيدكم\s*(?:الحالي|المتاح)?|\bavailable\s+balance\b(?:\s+is)?|\bcurrent\s+balance\b(?:\s+is)?|\bnew\s+balance\b(?:\s+is)?|\bremaining\s+balance\b(?:\s+is)?|\bavail\.?\s*bal\.?(?:\s+is)?|\bbalance\s+is\b|\bbal(?:ance)?\s*[:=])(?:\s*هو)?\s*[:\-=]?\s*(?:ج\.?م\.?|جم|جنيها?|EGP|LE|L\.E\.?|USD|EUR|SAR|GBP|AED|KWD)?\s*[:\-=]?\s*([\d,]+(?:\.\d{1,2})?)\s*(?:ج\.?م\.?|جم|جنيها?|EGP|LE|L\.E\.?|USD|EUR|SAR|GBP|AED|KWD)?"""),
            Regex("""(?i)(?:ج\.?م\.?|جم|جنيها?|EGP|LE|L\.E\.?|USD|EUR|SAR|GBP|AED|KWD)\s*([\d,]+(?:\.\d{1,2})?)\s*(?:is\s+your\s+available\s+balance)""")
        )
        for (p in patterns) {
            val m = p.find(normBody) ?: p.find(cleanBody)
            if (m != null) {
                val v = parseAmount(m.groupValues[1])
                if (v != null && v >= 0.0) return v
            }
        }
        return null
    }

    private val NON_TX_AMOUNT_PREFIX_REGEX = Regex(
        """(?i)(?:رصيد|الرصيد|المتبقي\s*(?:في|ب)|الحد\s*(?:الائتماني|المتاح|الادني)|نقاط|مكافاه|balance|\bbal\b|credit\s+limit|available\s+limit|minimum\s+(?:amount\s+)?due|statement\s+balance|points|reward|رسوم\s*الخدمه|مصاريف\s*الخدمه|رسوم\s*التحويل|\bservice\s+fee\b|\btransfer\s+fee\b|\bfee\b)"""
    )

    private val NON_TX_AMOUNT_SUFFIX_REGEX = Regex(
        """(?i)^\s*(?:نقط[هة]|نقاط|\bpoints?\b|\bpts\b|%|مصاريف\s*الخدمه|رسوم\s*الخدمه)"""
    )

    fun extractAllCandidateAmounts(
        cleanBody: String,
        normBody: String = normalizeArabicForMatching(cleanBody),
        postBalance: Double? = null,
        feeAmount: Double? = null,
        maskedId: String? = null
    ): List<Double> {
        val candidates = mutableListOf<Double>()
        fun addIfPlausible(v: Double?, matchStart: Int, matchEnd: Int, sourceText: String) {
            if (v == null || v <= 0.0 || !v.isFinite()) return
            val maskedVal = maskedId?.toDoubleOrNull()
            if (maskedVal != null && abs(v - maskedVal) < 0.0001 && !sourceText.substring(matchStart, matchEnd).contains(".")) {
                val around = sourceText.substring(maxOf(0, matchStart - 12), minOf(sourceText.length, matchEnd + 4))
                if (around.contains("*") || around.contains("x", ignoreCase = true) ||
                    Regex("""(?i)(?:حساب|بطاق|كارت|card|account|ending)""").containsMatchIn(around)
                ) {
                    return
                }
            }
            if (candidates.none { abs(it - v) < 0.005 }) {
                candidates.add(v)
            }
        }

        val explicitPatterns = listOf(
            Regex("""(?i)(?:تم\s*دفع\s*(?:مبلغ|بقيمه)?|تم\s*سداد\s*(?:مبلغ|بقيمه)?|تم\s*خصم\s*(?:مبلغ|بقيمه)?|و\s*خصم\s*(?:مبلغ|بقيمه)?|تم\s*سحب\s*(?:مبلغ|بقيمه)?|تم\s*ايداع\s*(?:مبلغ|بقيمه)?|تم\s*اضافه\s*(?:مبلغ|بقيمه)?|تم\s*تحويل\s*(?:مبلغ|بقيمه)?|تم\s*استلام\s*(?:مبلغ|بقيمه)?|شراء\s*بمبلغ|سداد\s*(?:مبلغ|بقيمه)|دفع\s*(?:مبلغ|بقيمه)|بقيمه|بمبلغ|مبلغ)\s*[:\-]?\s*(?:ج\.?م\.?|جم|جني[هة]|EGP|LE|L\.E\.?|USD|EUR|SAR|GBP|AED|KWD|\$|€)?\s*([\d,]+(?:\.\d{1,2})?)\s*(?:ج\.?م\.?|جم|جني[هة]|EGP|LE|L\.E\.?|USD|EUR|SAR|GBP|AED|KWD)?"""),
            Regex("""(?i)(?:debited\s+(?:with|by)?|credited\s+(?:with|by)?|purchase\s+of|payment\s+of|withdrawal\s+of|transfer\s+of|amount\s+of|for\s+(?:EGP|USD|EUR|SAR|GBP|AED|KWD)|of\s+(?:EGP|USD|EUR|SAR|GBP|AED|KWD))\s*(?:EGP|LE|L\.E\.?|USD|EUR|SAR|GBP|AED|KWD|\$|€)?\s*([\d,]+(?:\.\d{1,2})?)"""),
            Regex("""(?i)(?:EGP|LE|L\.E\.?|USD|EUR|SAR|GBP|AED|KWD|\$|€)\s*([\d,]+(?:\.\d{1,2})?)\s*(?:has\s+been\s+(?:debited|credited|withdrawn|transferred|paid))""")
        )
        for (p in explicitPatterns) {
            for (m in p.findAll(normBody)) {
                val prefixWindow = normBody.substring(maxOf(0, m.range.first - 24), m.range.first)
                val suffixWindow = normBody.substring(m.range.last + 1, minOf(normBody.length, m.range.last + 20))
                if (NON_TX_AMOUNT_PREFIX_REGEX.containsMatchIn(prefixWindow) || NON_TX_AMOUNT_SUFFIX_REGEX.containsMatchIn(suffixWindow)) {
                    continue
                }
                addIfPlausible(parseAmount(m.groupValues[1]), m.range.first, m.range.last + 1, normBody)
            }
        }

        val genericCurrencyAmt = Regex("""(?i)(?:(?:EGP|LE|L\.E\.?|USD|EUR|SAR|GBP|AED|KWD|\$|€|ج\.?م\.?|جم)\s*([\d,]+(?:\.\d{1,2})?)|([\d,]+(?:\.\d{1,2})?)\s*(?:ج\.?م\.?|جم|جني[هة]|ريال|دولار|يورو|درهم|دينار|EGP|LE|L\.E\.?|USD|EUR|SAR|GBP|AED|KWD))""")
        for (m in genericCurrencyAmt.findAll(normBody)) {
            val rawNum = m.groupValues[1].ifEmpty { m.groupValues[2] }
            val v = parseAmount(rawNum) ?: continue
            val prefixWindow = normBody.substring(maxOf(0, m.range.first - 32), m.range.first)
            val suffixWindow = normBody.substring(m.range.last + 1, minOf(normBody.length, m.range.last + 22))
            if (NON_TX_AMOUNT_PREFIX_REGEX.containsMatchIn(prefixWindow) || NON_TX_AMOUNT_SUFFIX_REGEX.containsMatchIn(suffixWindow)) {
                continue
            }
            if (postBalance != null && abs(v - postBalance) < 0.005 &&
                Regex("""(?i)(?:رصيد|المتاح|الحالي|balance|\bbal\b)""").containsMatchIn(prefixWindow)
            ) {
                continue
            }
            if (feeAmount != null && abs(v - feeAmount) < 0.005 &&
                Regex("""(?i)(?:رسوم|مصاريف|\bfee\b)""").containsMatchIn(prefixWindow + suffixWindow)
            ) {
                continue
            }
            addIfPlausible(v, m.range.first, m.range.last + 1, normBody)
        }
        return candidates
    }

    fun extractPrimaryTransactionAmount(
        cleanBody: String,
        normBody: String = normalizeArabicForMatching(cleanBody),
        postBalance: Double?,
        feeAmount: Double?,
        maskedId: String? = null
    ): Double? {
        return extractAllCandidateAmounts(cleanBody, normBody, postBalance, feeAmount, maskedId).firstOrNull()
    }

    fun extractMaskedIdentifier(
        cleanBody: String,
        normBody: String = normalizeArabicForMatching(cleanBody)
    ): String? {
        val patterns = listOf(
            Regex("""(?i)(?:بطاقتكم|بطاقتك|بطاقه\s*(?:رقم|ائتمان|خصم)?|كارت|كرت|حسابكم|حسابك|حساب\s*(?:رقم)?|\bcard\b|\baccount\b|\bacc(?:t)?\b|\ba/c\b|ending\s+(?:with|in)|ending|منتهيه\s*بـ?)\s*(?:رقم)?\s*[:#\-]?\s*(?:[\dX*]{1,12})?(?<!\d)(\d{4})\*?(?!\d)"""),
            Regex("""(?:\*{1,6}|X{2,6}|x{2,6}|#)[\s\-]*(?<!\d)(\d{4})(?!\d)"""),
            Regex("""(?<!\d)(\d{4})\*(?=\s|$|[.,،])""")
        )
        for (p in patterns) {
            val m = p.find(normBody) ?: p.find(cleanBody)
            if (m != null) {
                val candidate = m.groupValues[1]
                if (SmsOriginValidator.matchLast4InContext(cleanBody, candidate)) {
                    return candidate
                }
            }
        }
        return null
    }

    fun extractReferenceNumber(
        cleanBody: String,
        normBody: String = normalizeArabicForMatching(cleanBody)
    ): String? {
        val patterns = listOf(
            Regex("""(?i)(?:رقم\s*العمليه|رقم\s*المرجع|مرجع\s*رقم|\bref(?:erence)?\s*(?:no|num|id)?\b|\btx(?:n)?\s*id\b)\s*[:#\-]?\s*([A-Z0-9]{5,24})""")
        )
        for (p in patterns) {
            val m = p.find(normBody) ?: p.find(cleanBody)
            if (m != null) return m.groupValues[1]
        }
        return null
    }

    private fun cleanExtractedEntity(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace(Regex("""\s+(?:EGY|EG|CAIRO|GIZA|ALEX(?:ANDRIA)?)\s*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[.,،؛:*\-]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return cleaned.takeIf { it.length >= 2 }
    }

    private fun extractCounterparty(cleanBody: String, normBody: String, isOutgoing: Boolean): String? {
        // InstaPay IPA address (e.g. ahmed@instapay)
        Regex("""\b([A-Za-z0-9._\-]{2,30}@instapay)\b""", RegexOption.IGNORE_CASE)
            .find(cleanBody)?.groupValues?.get(1)?.trim()?.let { return it }

        val p = if (isOutgoing) {
            Regex("""(?i)(?:الي\s*رقم|للرقم|الي\s*حساب|الي|\bto\b)\s+([0-9+\-]{8,15}|[A-Za-z\u0600-\u06FF0-9_.\s@]{2,32}?)(?=\s+(?:مصاريف|رسوم|الرصيد|رصيدك|رقم|بتاريخ|في|ومصاريف|عبر|available|balance|ref|on|\.|$))""")
        } else {
            Regex("""(?i)(?:من\s*رقم|من\s*حساب|من|\bfrom\b)\s+([0-9+\-]{8,15}|[A-Za-z\u0600-\u06FF0-9_.\s@]{2,32}?)(?=\s+(?:الرصيد|رصيدك|رقم|بتاريخ|في|عبر|available|balance|ref|on|\.|$))""")
        }
        val match = (p.find(normBody) ?: p.find(cleanBody))?.groupValues?.get(1)?.trim()
        // Avoid capturing masked own-account like "**4821" or "حسابكم" as external counterparty
        if (match != null && Regex("""(?i)^(?:\*+\d{4}|حساب(?:كم|ك)?|بطاق[هة](?:كم|ك)?|account|card)$""").matches(match)) {
            return null
        }
        return cleanExtractedEntity(match)
    }

    private fun extractMerchantOrReason(cleanBody: String, normBody: String = normalizeArabicForMatching(cleanBody)): String? {
        val billerRegex = Regex("""(?i)(?:بشركة|بشركه|لشركة|لشركه)\s+([A-Za-z\u0600-\u06FF0-9_.\-\s]{2,40}?)(?=\s+(?:و\s*خصم|وخصم|بمبلغ|مبلغ|بتاريخ|في|الرصيد|رصيد|المتاح|رسوم|مصاريف|on|avail|bal)|[.,،؛;]|$)""")
        cleanExtractedEntity(billerRegex.find(cleanBody)?.groupValues?.get(1))?.let { return it }

        val toPayeeRegex = Regex(
            """(?i)(?:ج\.?م\.?|جم|جني[هة]|EGP|LE|USD|EUR|SAR)\s+(?:لـ\s*|ل(?=[A-Za-z0-9_])|\bto\b\s+)([A-Za-z\u0600-\u06FF0-9_.\-\s]{2,36}?)(?=\s*(?:[.,،؛;]|$|رصيد|الرصيد|رقم|بتاريخ|تاريخ|في|مصاريف|رسوم|و\s*\d|avail|bal|ref|on))"""
        )
        cleanExtractedEntity((toPayeeRegex.find(cleanBody) ?: toPayeeRegex.find(normBody))?.groupValues?.get(1))?.let { return it }

        val p = Regex("""(?i)(?:لدى|لدي|من\s*تاجر|\bat\b|@)\s+([A-Za-z\u0600-\u06FF0-9_.\-\s]{2,34}?)(?=\s+(?:بمبلغ|بتاريخ|في|الرصيد|رصيد|المتاح|on|avail|bal|\.|$))""")
        return cleanExtractedEntity(p.find(cleanBody)?.groupValues?.get(1))
    }

    private fun isValidCalendarDate(year: Int, month: Int, day: Int): Boolean {
        if (year !in 2020..2100 || month !in 1..12 || day !in 1..31) return false
        val maxDay = when (month) {
            2 -> if ((year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
        return day <= maxDay
    }

    private fun dateIsoToNoonMillis(isoDate: String): Long? {
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            sdf.parse("$isoDate 12:00:00")?.time
        } catch (_: Exception) {
            null
        }
    }

    fun extractDateAndTimestamp(body: String, fallbackSmsTimestamp: Long): Pair<String, Long> {
        val norm = normalizeDigitsAndText(body)
        val ymd4Regex = Regex("""\b(\d{4})[/\-](\d{1,2})[/\-](\d{1,2})\b""")
        val dmy4Regex = Regex("""\b(\d{1,2})[/\-](\d{1,2})[/\-](\d{4})\b""")
        val twoDigitRegex = Regex("""\b(\d{1,2})[/\-](\d{1,2})[/\-](\d{1,2})\b""")

        val ymd4Match = ymd4Regex.find(norm)
        if (ymd4Match != null) {
            val y = ymd4Match.groupValues[1].toIntOrNull() ?: 0
            val m = ymd4Match.groupValues[2].toIntOrNull() ?: 0
            val d = ymd4Match.groupValues[3].toIntOrNull() ?: 0
            if (isValidCalendarDate(y, m, d)) {
                val iso = String.format(Locale.US, "%04d-%02d-%02d", y, m, d)
                return Pair(iso, fallbackSmsTimestamp)
            }
        }

        val dmy4Match = dmy4Regex.find(norm)
        if (dmy4Match != null) {
            val d = dmy4Match.groupValues[1].toIntOrNull() ?: 0
            val m = dmy4Match.groupValues[2].toIntOrNull() ?: 0
            val y = dmy4Match.groupValues[3].toIntOrNull() ?: 0
            if (isValidCalendarDate(y, m, d)) {
                val iso = String.format(Locale.US, "%04d-%02d-%02d", y, m, d)
                return Pair(iso, fallbackSmsTimestamp)
            }
        }

        val twoDigitMatch = twoDigitRegex.find(norm)
        if (twoDigitMatch != null) {
            val p1 = twoDigitMatch.groupValues[1].toIntOrNull() ?: 0
            val p2 = twoDigitMatch.groupValues[2].toIntOrNull() ?: 0
            val p3 = twoDigitMatch.groupValues[3].toIntOrNull() ?: 0

            val dmyValid = isValidCalendarDate(2000 + p3, p2, p1)
            val dmyIso = if (dmyValid) String.format(Locale.US, "%04d-%02d-%02d", 2000 + p3, p2, p1) else null

            val ymdValid = isValidCalendarDate(2000 + p1, p2, p3)
            val ymdIso = if (ymdValid) String.format(Locale.US, "%04d-%02d-%02d", 2000 + p1, p2, p3) else null

            if (dmyIso != null && ymdIso != null) {
                if (dmyIso == ymdIso) {
                    return Pair(dmyIso, fallbackSmsTimestamp)
                }
                val maxDiffMs = 3L * 86_400_000L + 43_200_000L
                val dmyMs = dateIsoToNoonMillis(dmyIso)
                val ymdMs = dateIsoToNoonMillis(ymdIso)
                val dmyDiff = if (dmyMs != null) abs(dmyMs - fallbackSmsTimestamp) else Long.MAX_VALUE
                val ymdDiff = if (ymdMs != null) abs(ymdMs - fallbackSmsTimestamp) else Long.MAX_VALUE

                val chosenIso = when {
                    dmyDiff <= maxDiffMs && dmyDiff <= ymdDiff -> dmyIso
                    ymdDiff <= maxDiffMs && ymdDiff < dmyDiff -> ymdIso
                    else -> formatIsoDate(fallbackSmsTimestamp)
                }
                return Pair(chosenIso, fallbackSmsTimestamp)
            } else if (dmyIso != null) {
                return Pair(dmyIso, fallbackSmsTimestamp)
            } else if (ymdIso != null) {
                return Pair(ymdIso, fallbackSmsTimestamp)
            }
        }

        // Named English month dates (e.g. 06-NOV-2026, 06 Nov 26) common in HSBC/CIB/AAIB/QNB SMS
        val namedMonthRegex = Regex("""(?i)\b(\d{1,2})[\-\s]+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[\-\s]+(\d{2,4})\b""")
        val namedMatch = namedMonthRegex.find(norm)
        if (namedMatch != null) {
            val d = namedMatch.groupValues[1].toIntOrNull() ?: 0
            val m = when (namedMatch.groupValues[2].lowercase(Locale.ROOT).take(3)) {
                "jan" -> 1; "feb" -> 2; "mar" -> 3; "apr" -> 4; "may" -> 5; "jun" -> 6
                "jul" -> 7; "aug" -> 8; "sep" -> 9; "oct" -> 10; "nov" -> 11; "dec" -> 12
                else -> 0
            }
            val rawY = namedMatch.groupValues[3].toIntOrNull() ?: 0
            val y = if (rawY in 20..99) 2000 + rawY else rawY
            if (isValidCalendarDate(y, m, d)) {
                val iso = String.format(Locale.US, "%04d-%02d-%02d", y, m, d)
                return Pair(iso, fallbackSmsTimestamp)
            }
        }

        return Pair(formatIsoDate(fallbackSmsTimestamp), fallbackSmsTimestamp)
    }

    private fun detectCurrency(body: String, fallbackBankCurrency: String? = null): String {
        return when {
            Regex("""(?i)\bUSD\b|\$|دولار""").containsMatchIn(body) -> "USD"
            Regex("""(?i)\bEUR\b|€|يورو""").containsMatchIn(body) -> "EUR"
            Regex("""(?i)\bGBP\b|£|استرليني""").containsMatchIn(body) -> "GBP"
            Regex("""(?i)\bSAR\b|ريال""").containsMatchIn(body) -> "SAR"
            Regex("""(?i)\bAED\b|درهم""").containsMatchIn(body) -> "AED"
            Regex("""(?i)\bKWD\b|دينار""").containsMatchIn(body) -> "KWD"
            Regex("""(?i)\bEGP\b|\bLE\b|L\.E|ج\.?م\.?|جم|جني[هة]""").containsMatchIn(body) -> "EGP"
            !fallbackBankCurrency.isNullOrBlank() -> fallbackBankCurrency
            else -> "EGP"
        }
    }

    private fun parseAmount(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.replace(",", "").trim()
        return cleaned.toDoubleOrNull()
    }

    private fun formatIsoDate(epochMillis: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return sdf.format(Date(if (epochMillis > 0) epochMillis else System.currentTimeMillis()))
    }

    fun computeFingerprint(
        institutionOrOrigin: String,
        txDateIso: String,
        amount: Double?,
        postBalance: Double?,
        refNo: String?,
        normalizedBody: String,
        smsTimestampMillis: Long = 0L
    ): String {
        val canonicalKey = if (!refNo.isNullOrBlank()) {
            "$institutionOrOrigin|REF:$refNo|AMT:${amount ?: 0.0}"
        } else {
            val minuteBucket = smsTimestampMillis / 60000L
            "$institutionOrOrigin|DATE:$txDateIso|MIN:$minuteBucket|AMT:${amount ?: 0.0}|BAL:${postBalance ?: -1.0}|BODY:${normalizedBody.lowercase(Locale.ROOT)}"
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(canonicalKey.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    /**
     * Converts a raw SMS body into a stable template skeleton by normalizing Arabic/English text
     * and replacing variable fields (URLs, dates, times, masked cards, reference IDs, numbers)
     * with canonical placeholders. Never persisted as raw text—only hashed via SHA-256.
     */
    fun normalizePatternSkeleton(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        var s = normalizeArabicForMatching(rawBody).lowercase(Locale.ROOT)
        // URLs
        s = s.replace(Regex("""https?://\S+|www\.\S+"""), " <url> ")
        // Dates (YYYY-MM-DD, DD/MM/YYYY, DD-MM-YY, etc.)
        s = s.replace(Regex("""\b\d{4}[-/.]\d{1,2}[-/.]\d{1,2}\b"""), " <date> ")
        s = s.replace(Regex("""\b\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}\b"""), " <date> ")
        // Times (HH:MM or HH:MM:SS with optional AM/PM or Arabic ص/م)
        s = s.replace(Regex("""\b\d{1,2}:\d{2}(?::\d{2})?(?:\s*(?:am|pm|ص|م))?\b"""), " <time> ")
        // Masked card/account numbers (****1234, xx1234, 1234****5678)
        s = s.replace(Regex("""(?:x+|\*+)[0-9]{2,6}\b"""), " <mask> ")
        s = s.replace(Regex("""\b[0-9]{2,4}[x*]{2,}[0-9]{2,4}\b"""), " <mask> ")
        // Alphanumeric reference/auth codes containing at least one digit (length >= 4)
        s = s.replace(Regex("""\b(?=[a-z0-9_-]*\d)(?=[a-z0-9_-]*[a-z])[a-z0-9_-]{4,}\b"""), " <ref> ")
        // Numbers & currency amounts (integers, decimals, comma-grouped)
        s = s.replace(Regex("""\d+(?:[.,]\d+)*"""), " <num> ")
        // Strip remaining punctuation except placeholder angle brackets and word/Arabic chars
        s = s.replace(Regex("""[^\p{L}\p{N}<>\s]"""), " ")
        // Collapse repeated spaces & repeated identical placeholders (e.g. "<num> <num>" -> "<num>")
        s = s.replace(Regex("""\s+"""), " ").trim()
        s = s.replace(Regex("""(<num>)(?:\s+<num>)+"""), "$1")
        return s.take(400)
    }

    /**
     * Computes a privacy-preserving one-way SHA-256 pattern signature scoped to (sender + template).
     * Suppressing this signature prevents recurring messages of the same template from the same
     * sender from asking again, without blocking other message templates from that sender.
     */
    fun computePatternSignature(rawOrigin: String, rawBody: String): String {
        val skeleton = normalizePatternSkeleton(rawBody)
        if (skeleton.isBlank()) return ""
        val senderKey = SmsOriginValidator.normalizeSenderKey(rawOrigin)
            .ifBlank { rawOrigin.trim().lowercase(Locale.ROOT) }
        val payload = "$senderKey|PAT:$skeleton"
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return "pat:" + digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    /**
     * Fallback pattern signature derived strictly from structured metadata when the raw SMS body
     * was already purged (e.g. legacy review items queued prior to pattern tracking).
     */
    fun computeFallbackPatternSignature(
        rawOrigin: String,
        txType: String,
        kind: String?,
        reason: String,
        summaryNoteAr: String
    ): String {
        val senderKey = SmsOriginValidator.normalizeSenderKey(rawOrigin)
            .ifBlank { rawOrigin.trim().lowercase(Locale.ROOT) }
        val noteSkeleton = normalizePatternSkeleton(summaryNoteAr)
        val payload = "$senderKey|FPAT:${txType.trim().lowercase(Locale.ROOT)}|${kind.orEmpty().trim().lowercase(Locale.ROOT)}|${reason.trim().lowercase(Locale.ROOT)}|$noteSkeleton"
        if (senderKey.isBlank() && noteSkeleton.isBlank()) return ""
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return "fpat:" + digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun buildIgnored(
        originVal: SmsOriginValidator.OriginValidationResult,
        cleanBody: String,
        smsTimestampMillis: Long,
        fallbackDateIso: String,
        reason: String,
        coreFinancialText: String = cleanBody,
        diagnosticSteps: List<String> = emptyList()
    ): ParsedSmsResult {
        val fp = computeFingerprint(originVal.normalizedOrigin, fallbackDateIso, null, null, null, cleanBody, smsTimestampMillis)
        val patSig = computePatternSignature(originVal.rawOriginatingAddress, cleanBody)
        return ParsedSmsResult(
            confidence = ParseConfidence.IGNORED_NON_FINANCIAL,
            institutionId = originVal.normalizedOrigin.let { originVal.effectiveBankId },
            canonicalSender = originVal.effectiveCanonicalSender,
            rawOriginatingAddress = originVal.rawOriginatingAddress,
            senderTrusted = originVal.isTrustedForAuto,
            txType = TransactionType.UNKNOWN,
            transferDir = TransferDirection.NONE,
            amount = null,
            feeAmount = null,
            postBalanceSnapshot = null,
            currency = "EGP",
            maskedIdentifier = null,
            referenceNumber = null,
            counterparty = null,
            txDateIso = fallbackDateIso,
            effectiveSmsTimestamp = smsTimestampMillis,
            fingerprint = fp,
            reason = reason,
            summaryNoteAr = "",
            coreFinancialText = coreFinancialText,
            diagnosticSteps = diagnosticSteps,
            patternSignature = patSig
        )
    }
}
