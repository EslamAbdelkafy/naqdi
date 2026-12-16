package com.example

/**
 * Data-driven SMS origin validator and bank registry matcher for Naqdi.
 *
 * Security & Anti-Spoofing Rules:
 * 1. Immediately reject personal/subscriber phone numbers (+201..., 010/011/012/015..., international numeric).
 * 2. Never auto-trust a sender by keywords alone (sender IDs can be spoofed).
 * 3. Only exact boundSenders on a trusted bank (built-in seed banks or user-added banks that completed
 *    the 5-message learning mode) qualify as trusted for auto-recording.
 * 4. When an SMS arrives from an unbound non-phone sender and contains a pending/linked account's
 *    last 4 digits as a standalone token next to account/card context (and not part of a larger number,
 *    amount, or date), route it to the Review Queue asking: "هل الرسالة دي من بنك <name>؟".
 * 5. Respect permanent rejections (sender + accountId / bankId) so rejected pairs are never prompted again.
 */
object SmsOriginValidator {

    enum class Institution(val id: String, val canonicalSender: String, val displayNameAr: String) {
        CA_EGYPT("CA_EGYPT", "CA-Egypt", "كريدي أجريكول مصر"),
        VF_CASH("VF_CASH", "VF-Cash", "فودافون كاش"),
        BANQUE_MISR("BANQUE_MISR", "Banque Misr", "بنك مصر");

        companion object {
            fun fromId(id: String?): Institution? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
        }
    }

    data class ExtraKeywords(
        val credit: List<String> = emptyList(),
        val debit: List<String> = emptyList(),
        val transfer: List<String> = emptyList(),
        val payment: List<String> = emptyList()
    )

    data class BankRecord(
        val id: String,
        val name: String,
        val builtIn: Boolean,
        val boundSenders: List<String> = emptyList(),
        val extraKeywords: ExtraKeywords = ExtraKeywords(),
        val trusted: Boolean = builtIn,
        val confirmedCount: Int = if (builtIn) 5 else 0,
        val currency: String = "EGP",
        val createdAt: Long = 0L
    ) {
        val canonicalSender: String
            get() = boundSenders.firstOrNull() ?: name
    }

    data class LinkedAccountRecord(
        val accountId: String,
        val bankId: String,
        val last4: String,
        val lastKnownBalance: Double? = null
    )

    val DEFAULT_BUILT_IN_BANKS: List<BankRecord> = listOf(
        BankRecord(
            id = "CA_EGYPT",
            name = "كريدي أجريكول مصر",
            builtIn = true,
            boundSenders = listOf("CA-Egypt"),
            extraKeywords = ExtraKeywords(),
            trusted = true,
            confirmedCount = 5,
            currency = "EGP",
            createdAt = 1700000000000L
        ),
        BankRecord(
            id = "VF_CASH",
            name = "فودافون كاش",
            builtIn = true,
            boundSenders = listOf("VF-Cash"),
            extraKeywords = ExtraKeywords(),
            trusted = true,
            confirmedCount = 5,
            currency = "EGP",
            createdAt = 1700000000000L
        ),
        BankRecord(
            id = "BANQUE_MISR",
            name = "بنك مصر",
            builtIn = true,
            boundSenders = listOf("Banque Misr"),
            extraKeywords = ExtraKeywords(),
            trusted = true,
            confirmedCount = 5,
            currency = "EGP",
            createdAt = 1700000000000L
        )
    )

    data class BankPreset(
        val id: String,
        val nameAr: String,
        val nameEn: String,
        val category: String, // "bank" | "wallet" | "network"
        val suggestedSenders: List<String>,
        val bodyKeywords: List<String> = emptyList(),
        val currency: String = "EGP"
    )

    val EGYPTIAN_FINANCIAL_PRESETS: List<BankPreset> = listOf(
        BankPreset("NBE", "البنك الأهلي المصري", "NBE Egypt", "bank", listOf("NBE", "AlAhly", "NBE-Egypt", "NBE_SMS", "19623"), listOf("الاهلي المصري", "البنك الاهلي", "National Bank of Egypt", "AlAhly")),
        BankPreset("CIB", "البنك التجاري الدولي CIB", "CIB Egypt", "bank", listOf("CIB", "CIBEgypt", "CIB-Egypt", "19666"), listOf("التجاري الدولي", "Commercial International Bank")),
        BankPreset("QNB", "بنك QNB مصر", "QNB Egypt", "bank", listOf("QNB", "QNB ALAHLI", "QNB-Egypt", "QNBEgypt", "19700"), listOf("QNB", "الاهلي سوسيتيه")),
        BankPreset("ALEXBANK", "بنك الإسكندرية", "ALEXBANK", "bank", listOf("ALEXBANK", "AlexBank", "19033"), listOf("بنك الاسكندريه", "ALEXBANK")),
        BankPreset("AAIB", "البنك العربي الأفريقي", "AAIB", "bank", listOf("AAIB", "AAIB-EG", "19555"), listOf("العربي الافريقي", "Arab African")),
        BankPreset("HSBC_EG", "بنك HSBC مصر", "HSBC Egypt", "bank", listOf("HSBC", "HSBC-EG", "HSBC Egypt"), listOf("HSBC")),
        BankPreset("ADIB_EG", "مصرف أبوظبي الإسلامي", "ADIB Egypt", "bank", listOf("ADIB", "ADIB-Egypt", "ADIB Egypt", "19951"), listOf("ابوظبي الاسلامي", "ADIB")),
        BankPreset("FAISAL", "بنك فيصل الإسلامي", "Faisal Bank", "bank", listOf("Faisal", "FaisalBank", "FIB-EG"), listOf("فيصل الاسلامي")),
        BankPreset("BDC", "بنك القاهرة", "Banque du Caire", "bank", listOf("BDC", "Banque du Caire", "BanqueDuCaire", "16990"), listOf("بنك القاهره", "Banque du Caire")),
        BankPreset("FABMISR", "بنك أبوظبي الأول مصر", "FABMISR", "bank", listOf("FABMISR", "FAB", "FAB-EG"), listOf("ابوظبي الاول", "FABMISR")),
        BankPreset("ABK_EG", "البنك الأهلي الكويتي", "ABK Egypt", "bank", listOf("ABK", "ABK-Egypt"), listOf("الاهلي الكويتي")),
        BankPreset("SCB_EG", "بنك قناة السويس", "Suez Canal Bank", "bank", listOf("SCB", "SCBank"), listOf("قناه السويس")),
        BankPreset("HDB", "بنك التعمير والإسكان", "HDBank", "bank", listOf("HDB", "HDBank"), listOf("التعمير والاسكان")),
        BankPreset("EGBANK", "البنك المصري الخليجي", "EG Bank", "bank", listOf("EGBANK", "EGB"), listOf("المصري الخليجي")),
        BankPreset("INSTAPAY", "إنستاباي مصر", "InstaPay", "network", listOf("InstaPay", "IPN", "INSTAPAY-EG"), listOf("انستاباي", "InstaPay", "IPN")),
        BankPreset("ETISALAT_CASH", "إي آند / اتصالات كاش", "e& money", "wallet", listOf("e& money", "EtisalatCash", "Etisalat", "778"), listOf("اتصالات كاش", "اي اند ماني", "Etisalat Cash", "e& money")),
        BankPreset("ORANGE_CASH", "أورنج كاش", "Orange Cash", "wallet", listOf("OrangeCash", "Orange Cash", "OrangeMoney", "7115"), listOf("اورنج كاش", "اورانج كاش", "Orange Cash")),
        BankPreset("WE_PAY", "محفظة WE Pay", "WE Pay", "wallet", listOf("WEPay", "WE-Pay", "WE Pay"), listOf("WE Pay", "وي باي")),
        BankPreset("TELDA", "بطاقة تيلدا", "Telda", "wallet", listOf("Telda", "TELDA"), listOf("تيلدا", "Telda")),
        BankPreset("KLIVVR", "بطاقة كليفر", "Klivvr", "wallet", listOf("Klivvr", "KLIVVR"), listOf("كليفر", "Klivvr")),
        BankPreset("VALU", "فاليو valU", "valU", "wallet", listOf("valU", "VALU", "ValU"), listOf("فاليو", "valU")),
        BankPreset("FAWRY", "فوري myFawry", "Fawry", "wallet", listOf("Fawry", "myFawry", "FAWRY"), listOf("فوري", "myFawry", "Fawry")),
        BankPreset("ENBD_EG", "بنك الإمارات دبي الوطني مصر", "Emirates NBD Egypt", "bank", listOf("EmiratesNBD", "ENBD", "ENBD-EG", "16664"), listOf("الامارات دبي الوطني", "Emirates NBD")),
        BankPreset("NBK_EG", "بنك الكويت الوطني مصر", "NBK Egypt", "bank", listOf("NBK", "NBK-Egypt", "NBKEgypt", "19336"), listOf("الكويت الوطني", "NBK")),
        BankPreset("SAIB", "بنك saib", "saib Bank", "bank", listOf("saib", "SAIB", "SAIBBank", "16668"), listOf("بنك saib", "سايب")),
        BankPreset("ARAB_BANK_EG", "البنك العربي مصر", "Arab Bank Egypt", "bank", listOf("ArabBank", "Arab Bank", "19100"), listOf("البنك العربي", "Arab Bank"))
    )

    enum class SenderTrustLevel {
        CONFIRMED_ALLOWLIST,
        USER_APPROVED_BINDING,
        LEARNING_MODE_BOUND_SENDER,
        LAST4_CANDIDATE_MATCH,
        UNVERIFIED_CANDIDATE,
        REJECTED_SUBSCRIBER_NUMBER,
        UNKNOWN_SENDER
    }

    data class OriginValidationResult(
        val rawOriginatingAddress: String,
        val normalizedOrigin: String,
        val institution: Institution?,
        val bank: BankRecord?,
        val trustLevel: SenderTrustLevel,
        val reason: String,
        val candidateBankId: String? = null,
        val candidateBankName: String? = null,
        val candidateAccountId: String? = null
    ) {
        val effectiveBankId: String?
            get() = bank?.id ?: institution?.id ?: candidateBankId

        val effectiveBankName: String?
            get() = bank?.name ?: institution?.displayNameAr ?: candidateBankName

        val effectiveCanonicalSender: String?
            get() = bank?.canonicalSender ?: institution?.canonicalSender ?: rawOriginatingAddress.ifBlank { null }

        /**
         * Sender is trusted for automatic recording ONLY if:
         * 1. It matched a confirmed built-in allowlist or user-approved binding, AND
         * 2. The bank itself is marked `trusted = true` (built-in or completed 5/5 learning mode).
         */
        val isTrustedForAuto: Boolean
            get() = (trustLevel == SenderTrustLevel.CONFIRMED_ALLOWLIST ||
                    trustLevel == SenderTrustLevel.USER_APPROVED_BINDING) &&
                    (bank?.trusted ?: true)
    }

    // Personal/subscriber phone numbers (Egyptian mobile 010/011/012/015, +201..., 00201..., or >= 10 digits)
    private val SUBSCRIBER_PHONE_REGEX = Regex(
        """^(?:\+?20|0020|0)?1[0125]\d{8}$|^\+?\d{10,15}$"""
    )

    const val MAX_KEYWORDS_PER_BANK = 20
    private val SAFE_ID_REGEX = Regex("""[^A-Za-z0-9_-]""")

    fun sanitizeBankId(rawId: String?): String {
        val raw = (rawId ?: "").trim()
        val cleaned = raw.replace(SAFE_ID_REGEX, "").take(40)
        val meaningfulSuffix = cleaned.removePrefix("BANK_").removePrefix("bank_").trim('_', '-')
        if (cleaned.isNotEmpty() && meaningfulSuffix.isNotEmpty()) {
            return cleaned
        }
        if (raw.isNotEmpty()) {
            return try {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(raw.lowercase(java.util.Locale.ROOT).toByteArray(Charsets.UTF_8))
                val hex = digest.joinToString("") { "%02X".format(it) }.take(10)
                "BANK_$hex"
            } catch (_: Exception) {
                "BANK_" + raw.hashCode().toUInt().toString(16).uppercase(java.util.Locale.ROOT)
            }
        }
        return "BANK_" + System.currentTimeMillis()
    }

    fun sanitizeBankName(rawName: String?): String {
        return (rawName ?: "")
            .replace(Regex("""[<>'"&\\]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(40)
    }

    fun sanitizeKeyword(rawKw: String?): String {
        return (rawKw ?: "")
            .replace(Regex("[<>'\"&\\\\*+?^\${}()|\\[\\]]"), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(30)
    }

    fun normalizeSenderKey(origin: String?): String {
        if (origin.isNullOrBlank()) return ""
        val decomposed = java.text.Normalizer.normalize(origin.trim(), java.text.Normalizer.Form.NFD)
        val ascii = decomposed.replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
        return ascii
            .uppercase(java.util.Locale.ROOT)
            .replace(Regex("""[\s_\-.]+"""), "")
    }

    fun isPersonalSubscriberNumber(origin: String?): Boolean {
        if (origin.isNullOrBlank()) return true
        val cleaned = origin.trim().replace(Regex("""[\s\-().]+"""), "")
        return SUBSCRIBER_PHONE_REGEX.matches(cleaned)
    }

    fun mergeWithBuiltInBanks(customBanks: List<BankRecord>): List<BankRecord> {
        val byId = linkedMapOf<String, BankRecord>()
        for (seed in DEFAULT_BUILT_IN_BANKS) {
            byId[seed.id] = seed
        }
        for (b in customBanks) {
            val cleanId = sanitizeBankId(b.id)
            val existingSeed = byId[cleanId]
            if (existingSeed != null && existingSeed.builtIn) {
                val mergedSenders = (existingSeed.boundSenders + b.boundSenders)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !isPersonalSubscriberNumber(it) }
                    .distinct()
                    .take(20)
                byId[cleanId] = existingSeed.copy(
                    boundSenders = mergedSenders,
                    extraKeywords = b.extraKeywords
                )
            } else {
                val cleanName = sanitizeBankName(b.name)
                if (cleanName.isNotEmpty()) {
                    byId[cleanId] = b.copy(
                        id = cleanId,
                        name = cleanName,
                        boundSenders = b.boundSenders
                            .map { it.trim() }
                            .filter { it.isNotEmpty() && !isPersonalSubscriberNumber(it) }
                            .distinct()
                            .take(20),
                        confirmedCount = b.confirmedCount.coerceIn(0, 5),
                        trusted = if (b.builtIn) true else (b.trusted && b.confirmedCount >= 5)
                    )
                }
            }
        }
        return byId.values.toList()
    }

    /**
     * Checks whether `last4` (exactly 4 digits) appears in `rawBody` as a standalone token
     * adjacent to explicit account/card context (`حساب`, `بطاقة`, `كارت`, `رصيد`, `account`,
     * `card`, `acct`, `a/c`, `ending`, `xxxx`, `****`), and is NOT part of a larger number,
     * monetary amount, decimal, comma-grouped number, time, or date.
     */
    fun matchLast4InContext(rawBody: String?, last4: String?): Boolean {
        val cleanLast4 = (last4 ?: "").trim()
        if (!Regex("""^\d{4}$""").matches(cleanLast4)) return false
        if (rawBody.isNullOrBlank()) return false

        val normBody = SmsParserEngine.normalizeArabicForMatching(rawBody.take(1000))
        val target = Regex.escape(cleanLast4)

        // Find all standalone 4-digit occurrences of last4 (not preceded or followed by another digit)
        val tokenRegex = Regex("""(?<!\d)$target(?!\d)""")
        val matches = tokenRegex.findAll(normBody).toList()
        if (matches.isEmpty()) return false

        for (m in matches) {
            val start = m.range.first
            val endExclusive = m.range.last + 1

            val charBefore = if (start > 0) normBody[start - 1] else ' '
            val charAfter = if (endExclusive < normBody.length) normBody[endExclusive] else ' '

            // 1. Reject if part of a decimal or comma-formatted number (e.g. 1500.00, 1,500, 0.1500)
            if (charBefore == '.' || charBefore == ',' || charAfter == '.' || charAfter == ',') {
                continue
            }
            if (endExclusive + 1 < normBody.length && normBody[endExclusive] == '.' && normBody[endExclusive + 1].isDigit()) {
                continue
            }

            // 2. Reject if part of a date or time (e.g. 06/11/2026, 2026-11-06, 14:30)
            if (charBefore == '/' || charBefore == ':' || charAfter == '/' || charAfter == ':') {
                continue
            }
            if (charBefore == '-' && start >= 2 && normBody[start - 2].isDigit()) {
                continue
            }
            if (charAfter == '-' && endExclusive + 1 < normBody.length && normBody[endExclusive + 1].isDigit()) {
                continue
            }

            val prefixWindow = normBody.substring(maxOf(0, start - 36), start)
            val suffixWindow = normBody.substring(endExclusive, minOf(normBody.length, endExclusive + 24))

            // 3. Reject if immediately preceded by date/reference/amount prepositions or currency
            if (Regex("""(?i)(?:بتاريخ|تاريخ|في\s+يوم|\bon\b|بمبلغ|مبلغ|\bamount\b|\bfor\b|مصاريف|رسوم|مرجع|عمليه\s*رقم|\bref(?:erence)?\b|\btx(?:n)?\b|\bEGP\b|\bUSD\b|\bEUR\b|\bSAR\b|\bLE\b|L\.E)\s*[:#\-]?\s*$""").containsMatchIn(prefixWindow)) {
                continue
            }

            // 4. Reject if immediately followed by currency units
            if (Regex("""(?i)^\s*(?:ج\.?م\.?|جم|جنيه|جنيه\s*مصري|قرش|ريال|دولار|\bEGP\b|\bLE\b|L\.E|\bUSD\b|\bEUR\b|\bSAR\b|\$|€)""").containsMatchIn(suffixWindow)) {
                continue
            }

            // 5. Require explicit account/card context or masking symbols in the immediate prefix (or trailing *)
            val hasMaskPrefix = Regex("""(?:\*{1,8}|[xX]{2,8}|#)\s*[-:]?\s*$""").containsMatchIn(prefixWindow)
            val hasTrailingStarWithContext = charAfter == '*' &&
                Regex("""(?i)(?:حساب\w*|بطاق\w*|كارت|كرت|رصيد\w*|\baccount\b|\bcard\b|\bacct\b|\ba/c\b|\bending\b)""").containsMatchIn(prefixWindow)
            val hasAccountContextPrefix = Regex(
                """(?i)(?:حساب(?:كم|ك|ي)?|الحساب|بطاق[هة](?:كم|ك)?|البطاق[هة]|بطاقت(?:كم|ك)|كارت|الكارت|كرت|رصيد\s*(?:حساب|بطاق)|منتهي[هة]?\s*بـ?|ينتهي\s*بـ?|تنتهي\s*بـ?|نهايتها|عبر\s*حساب|من\s*حساب|علي\s*بطاق[هة]|\baccount\b|\bcard\b|\bacct\b|\ba/c\b|\bending(?:\s+with|\s+in)?\b|\bxxxx\b|\*{2,8})(?:\s+(?:رقم|ائتمان|خصم|بنكي|بنكيه|محفظه|التوفير|الجاري|\bno\.?\b|\bnumber\b|\bending\b|\bwith\b))?\s*[:#\-*]?\s*(?:[\dxX*]{1,12})?$"""
            ).containsMatchIn(prefixWindow)

            if (hasMaskPrefix || hasTrailingStarWithContext || hasAccountContextPrefix) {
                return true
            }
        }
        return false
    }

    fun validateOrigin(
        rawOrigin: String?,
        userApprovedBindings: Map<String, String> = emptyMap(),
        bodyHint: String = "",
        bankRegistry: List<BankRecord> = DEFAULT_BUILT_IN_BANKS,
        linkedAccounts: List<LinkedAccountRecord> = emptyList(),
        rejectedSenderBindings: Set<String> = emptySet()
    ): OriginValidationResult {
        val raw = (rawOrigin ?: "").trim()
        val effectiveBanks = mergeWithBuiltInBanks(bankRegistry)

        if (raw.isEmpty()) {
            return OriginValidationResult(
                rawOriginatingAddress = raw,
                normalizedOrigin = "",
                institution = null,
                bank = null,
                trustLevel = SenderTrustLevel.UNKNOWN_SENDER,
                reason = "empty_origin"
            )
        }

        // Rule 1: Immediately reject personal subscriber phone numbers
        if (isPersonalSubscriberNumber(raw)) {
            return OriginValidationResult(
                rawOriginatingAddress = raw,
                normalizedOrigin = normalizeSenderKey(raw),
                institution = null,
                bank = null,
                trustLevel = SenderTrustLevel.REJECTED_SUBSCRIBER_NUMBER,
                reason = "personal_subscriber_phone_rejected"
            )
        }

        val norm = normalizeSenderKey(raw)

        // Rule 2: Check Bank Registry boundSenders (built-in allowlist & user-bound senders)
        for (bank in effectiveBanks) {
            val matchedSender = bank.boundSenders.any { s ->
                s.equals(raw, ignoreCase = true) || normalizeSenderKey(s) == norm
            }
            if (matchedSender) {
                val instEnum = Institution.fromId(bank.id)
                val trustLvl = when {
                    bank.builtIn && (raw.equals("CA-Egypt", true) || norm == "CAEGYPT" ||
                            raw.equals("VF-Cash", true) || norm == "VFCASH" ||
                            raw.equals("Banque Misr", true) || norm == "BANQUEMISR") ->
                        SenderTrustLevel.CONFIRMED_ALLOWLIST
                    bank.trusted -> SenderTrustLevel.USER_APPROVED_BINDING
                    else -> SenderTrustLevel.LEARNING_MODE_BOUND_SENDER
                }
                val reasonStr = when (trustLvl) {
                    SenderTrustLevel.CONFIRMED_ALLOWLIST -> "canonical_allowlist_match"
                    SenderTrustLevel.USER_APPROVED_BINDING -> "user_approved_sender_binding"
                    else -> "learning_mode_review_required"
                }
                return OriginValidationResult(
                    rawOriginatingAddress = raw,
                    normalizedOrigin = norm,
                    institution = instEnum,
                    bank = bank,
                    trustLevel = trustLvl,
                    reason = reasonStr
                )
            }
        }

        // Rule 3: Check legacy/explicit userApprovedBindings map (maps sender -> bankId)
        val boundBankId = userApprovedBindings[raw] ?: userApprovedBindings[norm]
        if (!boundBankId.isNullOrBlank()) {
            val bank = effectiveBanks.firstOrNull { it.id.equals(boundBankId, ignoreCase = true) }
            val instEnum = Institution.fromId(boundBankId)
            if (bank != null || instEnum != null) {
                val effectiveTrust = if (bank == null || bank.trusted || bank.builtIn) {
                    SenderTrustLevel.USER_APPROVED_BINDING
                } else {
                    SenderTrustLevel.LEARNING_MODE_BOUND_SENDER
                }
                return OriginValidationResult(
                    rawOriginatingAddress = raw,
                    normalizedOrigin = norm,
                    institution = instEnum,
                    bank = bank,
                    trustLevel = effectiveTrust,
                    reason = if (effectiveTrust == SenderTrustLevel.USER_APPROVED_BINDING) {
                        "user_approved_sender_binding"
                    } else {
                        "learning_mode_review_required"
                    }
                )
            }
        }

        // Rule 4: Last-4 Account Context Discovery for unbound non-phone senders
        if (bodyHint.isNotBlank() && linkedAccounts.isNotEmpty()) {
            for (acc in linkedAccounts) {
                if (acc.last4.length != 4) continue
                val rejKeyAcc = "$norm|${acc.accountId}"
                val rejKeyBank = "$norm|${acc.bankId}"
                val rejRawAcc = "$raw|${acc.accountId}"
                val rejRawBank = "$raw|${acc.bankId}"
                val isRejected = rejectedSenderBindings.any {
                    it.equals(rejKeyAcc, ignoreCase = true) ||
                        it.equals(rejKeyBank, ignoreCase = true) ||
                        it.equals(rejRawAcc, ignoreCase = true) ||
                        it.equals(rejRawBank, ignoreCase = true)
                }
                if (isRejected) {
                    continue
                }
                if (matchLast4InContext(bodyHint, acc.last4)) {
                    val matchedBank = effectiveBanks.firstOrNull { it.id.equals(acc.bankId, ignoreCase = true) }
                    if (matchedBank != null) {
                        return OriginValidationResult(
                            rawOriginatingAddress = raw,
                            normalizedOrigin = norm,
                            institution = Institution.fromId(matchedBank.id),
                            bank = matchedBank,
                            trustLevel = SenderTrustLevel.LAST4_CANDIDATE_MATCH,
                            reason = "last4_context_candidate_match",
                            candidateBankId = matchedBank.id,
                            candidateBankName = matchedBank.name,
                            candidateAccountId = acc.accountId
                        )
                    }
                }
            }
        }

        // Rule 5: Unverified alphanumeric / short-code sender variations that resemble a known bank name
        val candidateBank = detectCandidateBank(raw, norm, bodyHint, effectiveBanks)
        if (candidateBank != null) {
            val rejKeyBank = "$norm|${candidateBank.id}"
            val rejRawBank = "$raw|${candidateBank.id}"
            val isRejectedBank = rejectedSenderBindings.any {
                it.equals(rejKeyBank, ignoreCase = true) || it.equals(rejRawBank, ignoreCase = true)
            }
            if (!isRejectedBank) {
                return OriginValidationResult(
                    rawOriginatingAddress = raw,
                    normalizedOrigin = norm,
                    institution = Institution.fromId(candidateBank.id),
                    bank = candidateBank,
                    trustLevel = SenderTrustLevel.UNVERIFIED_CANDIDATE,
                    reason = "unverified_sender_variation_requires_review",
                    candidateBankId = candidateBank.id,
                    candidateBankName = candidateBank.name
                )
            }
        }

        // Rule 5b: Match against built-in Egyptian bank/wallet/InstaPay preset catalog for review discovery (never auto-trusted)
        val presetCandidate = detectCandidatePreset(raw, norm, bodyHint)
        if (presetCandidate != null) {
            val rejKeyPreset = "$norm|${presetCandidate.id}"
            val rejRawPreset = "$raw|${presetCandidate.id}"
            val isRejectedPreset = rejectedSenderBindings.any {
                it.equals(rejKeyPreset, ignoreCase = true) || it.equals(rejRawPreset, ignoreCase = true)
            }
            if (!isRejectedPreset) {
                return OriginValidationResult(
                    rawOriginatingAddress = raw,
                    normalizedOrigin = norm,
                    institution = null,
                    bank = null,
                    trustLevel = SenderTrustLevel.UNVERIFIED_CANDIDATE,
                    reason = "unverified_egyptian_preset_candidate_requires_review",
                    candidateBankId = presetCandidate.id,
                    candidateBankName = presetCandidate.nameAr
                )
            }
        }

        return OriginValidationResult(
            rawOriginatingAddress = raw,
            normalizedOrigin = norm,
            institution = null,
            bank = null,
            trustLevel = SenderTrustLevel.UNKNOWN_SENDER,
            reason = "unknown_sender"
        )
    }

    private fun detectCandidatePreset(
        raw: String,
        norm: String,
        bodyHint: String
    ): BankPreset? {
        val normBody = SmsParserEngine.normalizeArabicForMatching(bodyHint)
        val normBodyLatin = java.text.Normalizer.normalize(bodyHint, java.text.Normalizer.Form.NFD)
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
        for (preset in EGYPTIAN_FINANCIAL_PRESETS) {
            val matchedSender = preset.suggestedSenders.any { alias ->
                val na = normalizeSenderKey(alias)
                na.length >= 2 && (norm == na || (na.length >= 3 && norm.contains(na)))
            }
            if (matchedSender) return preset
            val matchedBody = preset.bodyKeywords.any { kw ->
                val nkw = SmsParserEngine.normalizeArabicForMatching(kw)
                nkw.length >= 3 && (normBody.contains(nkw, ignoreCase = true) || normBodyLatin.contains(kw, ignoreCase = true))
            }
            if (matchedBody) return preset
        }
        return null
    }

    private fun detectCandidateBank(
        raw: String,
        norm: String,
        bodyHint: String,
        banks: List<BankRecord>
    ): BankRecord? {
        val combined = "$raw $bodyHint"
        val normCombined = SmsParserEngine.normalizeArabicForMatching(combined)
        val normBody = SmsParserEngine.normalizeArabicForMatching(bodyHint)
        val normBodyLatin = java.text.Normalizer.normalize(bodyHint, java.text.Normalizer.Form.NFD)
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")

        // Check built-in heuristics first to preserve 100% compatibility
        when {
            norm.contains("CREDITAGRICOLE") || norm.contains("CAEG") || norm == "CA" || norm == "CAE" ||
                normBody.contains("كريدي اجريكول") || normBody.contains("كريدى اجريكول") ||
                normBodyLatin.contains("Credit Agricole", ignoreCase = true) ||
                normBodyLatin.contains("banki Mobile", ignoreCase = true) ->
                banks.firstOrNull { it.id == "CA_EGYPT" }?.let { return it }

            norm.contains("VODAFONE") || norm.contains("VFCASH") ||
                normBody.contains("فودافون كاش") ||
                normBodyLatin.contains("Vodafone Cash", ignoreCase = true) ->
                banks.firstOrNull { it.id == "VF_CASH" }?.let { return it }

            norm.contains("BANQUEMISR") || norm.contains("BMISR") || norm == "BM" || norm == "19888" ||
                normBody.contains("بنك مصر") ||
                normBodyLatin.contains("Banque Misr", ignoreCase = true) ->
                banks.firstOrNull { it.id == "BANQUE_MISR" }?.let { return it }
        }

        // Check user-added bank names OR preset aliases in sender or body (only as an unverified candidate for review, never auto-trusted)
        for (b in banks) {
            if (b.builtIn) continue
            val normBankName = SmsParserEngine.normalizeArabicForMatching(b.name)
            if (normBankName.length >= 3 && normCombined.contains(normBankName, ignoreCase = true)) {
                return b
            }
            val preset = EGYPTIAN_FINANCIAL_PRESETS.firstOrNull { it.id.equals(b.id, ignoreCase = true) }
            if (preset != null) {
                val matchedSenderAlias = preset.suggestedSenders.any { alias ->
                    val na = normalizeSenderKey(alias)
                    na.length >= 2 && (norm == na || (na.length >= 3 && norm.contains(na)))
                }
                val matchedBodyAlias = preset.bodyKeywords.any { kw ->
                    val nkw = SmsParserEngine.normalizeArabicForMatching(kw)
                    nkw.length >= 3 && normBody.contains(nkw, ignoreCase = true)
                }
                if (matchedSenderAlias || matchedBodyAlias) return b
            }
        }
        return null
    }
}
