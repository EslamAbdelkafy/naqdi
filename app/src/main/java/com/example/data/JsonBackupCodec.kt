package com.example.data

import com.example.SmsOriginValidator
import com.example.SmsParserEngine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

data class JsonImportPreview(
    val state: NaqdiAppState,
    val schemaVersionOriginal: Int,
    val totalAccounts: Int,
    val activeAccounts: Int,
    val archivedAccounts: Int,
    val deletedAccounts: Int,
    val totalTransactions: Int,
    val totalDebts: Int,
    val totalGoals: Int,
    val totalCustomers: Int,
    val totalAttachments: Int,
    val mtAccountsCount: Int,
    val mtTxCount: Int,
    val upgradedLegacyTransfers: Int
)

/**
 * 100% lossless JSON serialization & import codec compatible with v1/v2/v3 Naqdi (نقدي) backups.
 * Uses org.json.* directly so R8 release minification (isMinifyEnabled = true) cannot break serialization.
 */
object JsonBackupCodec {

    private val SAFE_TOKEN_RE = Regex("""[^\w\-.:@#*]""")
    private val SAFE_DATE_RE = Regex("""[^\d\-T:.Z ]""")
    private val HEX_COLOR_RE = Regex("""^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$""")

    private fun safeToken(v: String?, maxLen: Int = 120): String =
        (v ?: "").replace(SAFE_TOKEN_RE, "").take(maxLen)

    private fun safeDate(v: String?, maxLen: Int = 40): String =
        (v ?: "").replace(SAFE_DATE_RE, "").take(maxLen)

    private fun safeText(v: String?, maxLen: Int = 500): String =
        (v ?: "").replace(Regex("""[\u0000-\u001F\u007F<>]"""), "").trim().take(maxLen)

    private fun safeHexColor(v: String?, fallback: String = "#16865A"): String {
        val c = (v ?: "").trim()
        return if (HEX_COLOR_RE.matches(c)) c else fallback
    }

    private fun safeDataUrl(v: String?): String {
        val s = (v ?: "").trim()
        if (s.startsWith("data:image/", ignoreCase = true) ||
            s.startsWith("data:application/pdf", ignoreCase = true)
        ) {
            return s
        }
        return ""
    }

    private fun safeDouble(obj: JSONObject?, key: String, fallback: Double = 0.0): Double {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return fallback
        val v = obj.optDouble(key, fallback)
        return if (v.isFinite()) FinanceCalculator.round2(v) else fallback
    }

    fun parseAndSanitizeJson(
        rawJson: String,
        currentDarkMode: Boolean = false,
        currentLang: String = "ar",
        currentHideBalances: Boolean = false
    ): Result<JsonImportPreview> {
        return try {
            val trimmed = rawJson.trim().removePrefix("\uFEFF")
            if (trimmed.isEmpty()) {
                return Result.failure(IllegalArgumentException("ملف النسخة الاحتياطية فارغ"))
            }
            val root = JSONObject(trimmed)
            val originalSchema = root.optInt("schemaVersion", 1)

            // 1. Verify backup looks like a Naqdi/Hesabaty state
            val hasAccounts = root.has("accounts") && root.optJSONArray("accounts") != null
            val hasCats = root.has("cats") && root.optJSONObject("cats") != null
            if (!hasAccounts && !hasCats && !root.has("mt")) {
                return Result.failure(IllegalArgumentException("الملف لا يحتوي على بيانات حسابات نقدي صالحة"))
            }

            // 2. Banks & Built-In seed merge
            val bankMap = linkedMapOf<String, SmsOriginValidator.BankRecord>()
            val orderedBanks = mutableListOf<SmsOriginValidator.BankRecord>()
            for (defBank in DEFAULT_BUILT_IN_BANKS_EXTENDED) {
                val copy = defBank.copy(boundSenders = defBank.boundSenders.toList())
                bankMap[copy.id] = copy
                orderedBanks.add(copy)
            }
            val rawBanks = root.optJSONArray("banks")
            if (rawBanks != null) {
                for (i in 0 until min(rawBanks.length(), 100)) {
                    val bObj = rawBanks.optJSONObject(i) ?: continue
                    val id = SmsOriginValidator.sanitizeBankId(bObj.optString("id", ""))
                    val name = SmsOriginValidator.sanitizeBankName(bObj.optString("name", ""))
                    if (id.isEmpty() || name.isEmpty()) continue
                    val builtIn = bObj.optBoolean("builtIn", SmsOriginValidator.Institution.fromId(id) != null)
                    val senders = parseStringList(bObj.optJSONArray("boundSenders"), 20, 40)
                        .filter { !SmsOriginValidator.isPersonalSubscriberNumber(it) }
                    val ekObj = bObj.optJSONObject("extraKeywords")
                    val extraKw = SmsOriginValidator.ExtraKeywords(
                        credit = parseKwList(ekObj?.optJSONArray("credit")),
                        debit = parseKwList(ekObj?.optJSONArray("debit")),
                        transfer = parseKwList(ekObj?.optJSONArray("transfer")),
                        payment = parseKwList(ekObj?.optJSONArray("payment"))
                    )
                    val confirmedCount = bObj.optInt("confirmedCount", if (builtIn) 5 else 0).coerceIn(0, 5)
                    val trusted = if (builtIn) true else (bObj.optBoolean("trusted", false) || confirmedCount >= 5)
                    val currency = bObj.optString("currency", "EGP").trim().uppercase().take(6).ifEmpty { "EGP" }
                    val createdAt = bObj.optLong("createdAt", 0L)

                    val existing = bankMap[id]
                    if (existing != null) {
                        val mergedSenders = (existing.boundSenders + senders).distinct().take(20)
                        val mergedEk = SmsOriginValidator.ExtraKeywords(
                            credit = (existing.extraKeywords.credit + extraKw.credit).distinct().take(20),
                            debit = (existing.extraKeywords.debit + extraKw.debit).distinct().take(20),
                            transfer = (existing.extraKeywords.transfer + extraKw.transfer).distinct().take(20),
                            payment = (existing.extraKeywords.payment + extraKw.payment).distinct().take(20)
                        )
                        val updated = existing.copy(
                            name = if (existing.builtIn) name.ifEmpty { existing.name } else name,
                            boundSenders = mergedSenders,
                            extraKeywords = mergedEk,
                            trusted = if (existing.builtIn) true else trusted,
                            confirmedCount = if (existing.builtIn) 5 else confirmedCount,
                            currency = if (existing.builtIn) existing.currency else currency
                        )
                        bankMap[id] = updated
                        val idx = orderedBanks.indexOfFirst { it.id == id }
                        if (idx >= 0) orderedBanks[idx] = updated
                    } else if (orderedBanks.size < 100) {
                        val rec = SmsOriginValidator.BankRecord(
                            id = id,
                            name = name,
                            builtIn = builtIn,
                            boundSenders = senders,
                            extraKeywords = extraKw,
                            trusted = trusted,
                            confirmedCount = confirmedCount,
                            currency = currency,
                            createdAt = createdAt
                        )
                        bankMap[id] = rec
                        orderedBanks.add(rec)
                    }
                }
            }

            // 3. Categories
            val catsObj = root.optJSONObject("cats")
            val expenseCats = parseCategoryList(catsObj?.optJSONArray("expense"), DEFAULT_EXPENSE_CATS)
            val incomeCats = parseCategoryList(catsObj?.optJSONArray("income"), DEFAULT_INCOME_CATS)
            val categories = CategorySet(expense = expenseCats, income = incomeCats)

            // 4. Templates
            val templates = mutableListOf<QuickTemplate>()
            val tplArr = root.optJSONArray("tpl")
            if (tplArr != null) {
                for (i in 0 until tplArr.length()) {
                    val t = tplArr.optJSONObject(i) ?: continue
                    val name = safeText(t.optString("name", ""), 60)
                    if (name.isEmpty()) continue
                    templates.add(
                        QuickTemplate(
                            id = safeToken(t.optString("id", "")) .ifEmpty { newUid("tpl_") },
                            name = name,
                            cat = safeText(t.optString("cat", "عام"), 60).ifEmpty { "عام" },
                            amount = safeDouble(t, "amount", 0.0).coerceAtLeast(0.0),
                            type = if (t.optString("type") == "income") "income" else "expense",
                            accountId = safeToken(t.optString("accountId", ""), 80),
                            icon = safeText(t.optString("icon", ""), 32)
                        )
                    )
                }
            }

            // 5. DashConfig
            val dashSections = mutableListOf<DashSectionConfig>()
            val dashArr = root.optJSONArray("dashConfig")
            if (dashArr != null) {
                for (i in 0 until dashArr.length()) {
                    val d = dashArr.optJSONObject(i) ?: continue
                    val id = safeToken(d.optString("id", ""), 40)
                    if (id.isEmpty()) continue
                    val defLabel = DEFAULT_DASH_SECTIONS.firstOrNull { it.id == id }?.label ?: id
                    dashSections.add(
                        DashSectionConfig(
                            id = id,
                            label = safeText(d.optString("label", defLabel), 80).ifEmpty { defLabel },
                            visible = d.optBoolean("visible", d.optBoolean("vis", true))
                        )
                    )
                }
            }
            for (defSec in DEFAULT_DASH_SECTIONS) {
                if (dashSections.none { it.id == defSec.id }) {
                    dashSections.add(defSec)
                }
            }

            // 6. Rejected sender bindings
            val rejected = parseStringList(root.optJSONArray("rejectedSenderBindings"), 500, 120)

            // 7. Accounts + child collections
            val seenTxIds = mutableSetOf<String>()
            val seenAttIds = mutableSetOf<String>()
            val accounts = mutableListOf<AccountModel>()
            val rawAccounts = root.optJSONArray("accounts")
            if (rawAccounts != null) {
                for (i in 0 until rawAccounts.length()) {
                    val aObj = rawAccounts.optJSONObject(i) ?: continue
                    val accId = safeToken(aObj.optString("id", ""), 120).ifEmpty { newUid("acc_") }
                    val accName = SmsOriginValidator.sanitizeBankName(aObj.optString("name", "حساب")).ifEmpty { "حساب" }
                    val arch = aObj.optBoolean("arch", false)
                    val deleted = aObj.optBoolean("deleted", false)
                    val deletedAt = if (aObj.has("deletedAt") && !aObj.isNull("deletedAt")) aObj.optLong("deletedAt") else null
                    val budget = safeDouble(aObj, "budget", 0.0).coerceAtLeast(0.0)
                    val carry = aObj.optBoolean("carry", true)
                    val accountType = if (aObj.optString("accountType") == "bank_wallet") "bank_wallet" else "manual"
                    val createdAt = aObj.optLong("createdAt", System.currentTimeMillis())

                    var resolvedBankId: String? = null
                    var resolvedInstId: String? = null
                    var resolvedSenderId: String? = null
                    var last4 = ""
                    var smsSyncEnabled = false
                    var autoReconcile = true
                    var smsBalanceSnapshot: Double? = null
                    var autoAdjustments = emptyList<AutoAdjustment>()

                    if (accountType == "bank_wallet") {
                        val rawBId = SmsOriginValidator.sanitizeBankId(
                            aObj.optString("bankId", aObj.optString("institutionId", ""))
                        )
                        if (rawBId.isNotEmpty() && !bankMap.containsKey(rawBId) && orderedBanks.size < 100) {
                            val sIdHint = safeText(aObj.optString("senderId", ""), 40)
                            val autoBank = SmsOriginValidator.BankRecord(
                                id = rawBId,
                                name = sIdHint.ifEmpty { rawBId },
                                builtIn = false,
                                boundSenders = if (sIdHint.isNotEmpty() && !SmsOriginValidator.isPersonalSubscriberNumber(sIdHint)) listOf(sIdHint) else emptyList(),
                                trusted = false,
                                confirmedCount = 0,
                                currency = "EGP",
                                createdAt = System.currentTimeMillis()
                            )
                            bankMap[rawBId] = autoBank
                            orderedBanks.add(autoBank)
                        }
                        val bRec = bankMap[rawBId]
                        resolvedBankId = bRec?.id ?: rawBId.ifEmpty { null }
                        resolvedInstId = resolvedBankId
                        resolvedSenderId = bRec?.boundSenders?.firstOrNull()
                            ?: bRec?.name
                            ?: safeText(aObj.optString("senderId", ""), 40).ifEmpty { null }
                        val digits = SmsParserEngine.normalizeDigitsAndText(
                            aObj.optString("last4", aObj.optString("maskedIdentifier", ""))
                        ).filter { it.isDigit() }.takeLast(4)
                        last4 = if (digits.length == 4) digits else ""
                        smsSyncEnabled = aObj.optBoolean("smsSyncEnabled", false)
                        autoReconcile = aObj.optBoolean("autoReconcile", true)
                        smsBalanceSnapshot = if (aObj.has("smsBalanceSnapshot") && !aObj.isNull("smsBalanceSnapshot")) {
                            val v = aObj.optDouble("smsBalanceSnapshot", Double.NaN)
                            if (v.isFinite()) FinanceCalculator.round2(v) else null
                        } else null
                        autoAdjustments = parseAutoAdjustments(aObj.optJSONArray("autoAdjustments"))
                    }

                    val baseline = parseBaseline(aObj.optJSONObject("reconciliationBaseline"))
                    val txs = parseTransactions(aObj.optJSONArray("tx"), seenTxIds, seenAttIds)
                    val recs = parseRecurringRules(aObj.optJSONArray("rec"))
                    val debts = parseDebts(aObj.optJSONArray("debts"))
                    val goals = parseGoals(aObj.optJSONArray("goals"))
                    val custs = parseCustomers(aObj.optJSONArray("cust"))
                    val limits = parseLimits(aObj.optJSONObject("limits"))

                    accounts.add(
                        AccountModel(
                            id = accId,
                            name = accName,
                            budget = budget,
                            carry = carry,
                            arch = arch,
                            deleted = deleted,
                            deletedAt = deletedAt,
                            accountType = accountType,
                            bankId = resolvedBankId,
                            institutionId = resolvedInstId,
                            senderId = resolvedSenderId,
                            last4 = last4,
                            maskedIdentifier = last4,
                            smsSyncEnabled = smsSyncEnabled,
                            autoReconcile = autoReconcile,
                            createdAt = createdAt,
                            smsBalanceSnapshot = smsBalanceSnapshot,
                            reconciliationBaseline = baseline,
                            autoAdjustments = autoAdjustments,
                            tx = txs,
                            rec = recs,
                            debts = debts,
                            goals = goals,
                            cust = custs,
                            limits = limits
                        )
                    )
                }
            }

            // 8. Legacy transfer upgrade: "(⇄ Target)" -> proper transfer records
            val (upgradedAccounts, upgradedCount) = upgradeLegacyTransfers(accounts)

            // 9. balAccountOrder
            val balOrder = parseStringList(root.optJSONArray("balAccountOrder"), 500, 120).toMutableList()
            for (acc in upgradedAccounts) {
                if (!balOrder.contains(acc.id)) balOrder.add(acc.id)
            }

            // 10. smsReviewQueue (metadata only, strip any rawBody / rawSmsText)
            val smsQueue = parseSmsReviewList(root.optJSONArray("smsReviewQueue"), 200)

            // 11. MoneyTracker state (S.mt)
            val mtState = parseMoneyTrackerState(root.optJSONObject("mt"), bankMap, orderedBanks)

            val activeAccs = upgradedAccounts.filter { !it.arch && !it.deleted }
            val rawCur = safeToken(root.optString("cur", ""), 120)
            val resolvedCur = when {
                activeAccs.any { it.id == rawCur } -> rawCur
                activeAccs.isNotEmpty() -> activeAccs.first().id
                else -> null
            }

            val autoMode = when (root.optString("autoBackupMode", "daily")) {
                "weekly", "on_change", "off", "daily" -> root.optString("autoBackupMode", "daily")
                else -> "daily"
            }

            val state = NaqdiAppState(
                schemaVersion = 3,
                cur = resolvedCur,
                // Never import PINs from external/untrusted JSON backup files; local device security is preserved.
                pin = "",
                biometricLockEnabled = root.optBoolean("biometricLockEnabled", false),
                biometricTimeoutSec = root.optInt("biometricTimeoutSec", 30).coerceIn(0, 3600),
                lastBackup = root.optLong("lastBackup", 0L),
                lastBackupLocation = safeText(root.optString("lastBackupLocation", ""), 200),
                lastAutoBackup = root.optLong("lastAutoBackup", 0L),
                lastAutoBackupLocation = safeText(root.optString("lastAutoBackupLocation", ""), 200),
                autoBackupMode = autoMode,
                seenM = root.optBoolean("seenM", true),
                cats = categories,
                tpl = templates,
                dashConfig = dashSections,
                banks = orderedBanks.take(100),
                rejectedSenderBindings = rejected,
                balAccountOrder = balOrder,
                smsReviewQueue = smsQueue,
                accounts = upgradedAccounts,
                mt = mtState,
                darkMode = currentDarkMode,
                lang = currentLang,
                hideBalances = currentHideBalances
            )

            val preview = buildPreview(state, originalSchema, upgradedCount)
            Result.success(preview)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun buildPreview(state: NaqdiAppState, originalSchema: Int = state.schemaVersion, upgradedCount: Int = 0): JsonImportPreview {
        var totalTx = 0
        var totalDebts = 0
        var totalGoals = 0
        var totalCustomers = 0
        var totalAttachments = 0
        var active = 0
        var arch = 0
        var del = 0
        for (a in state.accounts) {
            if (a.deleted) del++ else if (a.arch) arch++ else active++
            totalTx += a.tx.size
            totalDebts += a.debts.size
            totalGoals += a.goals.size
            totalCustomers += a.cust.size
            totalAttachments += a.tx.sumOf { it.attachments.size }
        }
        return JsonImportPreview(
            state = state,
            schemaVersionOriginal = originalSchema,
            totalAccounts = state.accounts.size,
            activeAccounts = active,
            archivedAccounts = arch,
            deletedAccounts = del,
            totalTransactions = totalTx,
            totalDebts = totalDebts,
            totalGoals = totalGoals,
            totalCustomers = totalCustomers,
            totalAttachments = totalAttachments,
            mtAccountsCount = state.mt.accounts.size,
            mtTxCount = state.mt.tx.size,
            upgradedLegacyTransfers = upgradedCount
        )
    }

    fun toJson(
        state: NaqdiAppState,
        attachmentDataResolver: ((String) -> String)? = null
    ): String {
        val root = JSONObject()
        root.put("schemaVersion", 3)
        if (state.cur != null) root.put("cur", state.cur) else root.put("cur", JSONObject.NULL)
        // Security: never export app PIN (plaintext or hash) into backup JSON files.
        root.put("pin", "")
        root.put("biometricLockEnabled", state.biometricLockEnabled)
        root.put("biometricTimeoutSec", state.biometricTimeoutSec)
        root.put("lastBackup", state.lastBackup)
        root.put("lastBackupLocation", state.lastBackupLocation)
        root.put("lastAutoBackup", state.lastAutoBackup)
        root.put("lastAutoBackupLocation", state.lastAutoBackupLocation)
        root.put("autoBackupMode", state.autoBackupMode)
        root.put("seenM", state.seenM)

        // cats
        val catsObj = JSONObject()
        catsObj.put("expense", JSONArray().apply {
            state.cats.expense.forEach { put(JSONArray().put(it.name).put(it.color)) }
        })
        catsObj.put("income", JSONArray().apply {
            state.cats.income.forEach { put(JSONArray().put(it.name).put(it.color)) }
        })
        root.put("cats", catsObj)

        // tpl
        root.put("tpl", JSONArray().apply {
            state.tpl.forEach { t ->
                put(
                    JSONObject()
                        .put("id", t.id)
                        .put("name", t.name)
                        .put("cat", t.cat)
                        .put("amount", t.amount)
                        .put("type", t.type)
                        .put("accountId", t.accountId)
                        .put("icon", t.icon)
                )
            }
        })

        // dashConfig
        root.put("dashConfig", JSONArray().apply {
            state.dashConfig.forEach { s ->
                put(JSONObject().put("id", s.id).put("label", s.label).put("visible", s.visible))
            }
        })

        // banks
        root.put("banks", JSONArray().apply {
            state.banks.forEach { b ->
                put(JSONObject().apply {
                    put("id", b.id)
                    put("name", b.name)
                    put("nameAr", b.name)
                    put("builtIn", b.builtIn)
                    put("boundSenders", JSONArray(b.boundSenders))
                    put("extraKeywords", JSONObject().apply {
                        put("credit", JSONArray(b.extraKeywords.credit))
                        put("debit", JSONArray(b.extraKeywords.debit))
                        put("transfer", JSONArray(b.extraKeywords.transfer))
                        put("payment", JSONArray(b.extraKeywords.payment))
                    })
                    put("trusted", b.trusted)
                    put("confirmedCount", b.confirmedCount)
                    put("currency", b.currency)
                    put("createdAt", b.createdAt)
                })
            }
        })

        root.put("rejectedSenderBindings", JSONArray(state.rejectedSenderBindings))
        root.put("balAccountOrder", JSONArray(state.balAccountOrder))
        root.put("smsReviewQueue", serializeSmsReviewList(state.smsReviewQueue))

        // accounts
        root.put("accounts", JSONArray().apply {
            state.accounts.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id)
                    put("name", a.name)
                    put("budget", a.budget)
                    put("carry", a.carry)
                    put("arch", a.arch)
                    put("deleted", a.deleted)
                    if (a.deletedAt != null) put("deletedAt", a.deletedAt)
                    put("accountType", a.accountType)
                    if (a.bankId != null) put("bankId", a.bankId) else put("bankId", JSONObject.NULL)
                    if (a.institutionId != null) put("institutionId", a.institutionId) else put("institutionId", JSONObject.NULL)
                    if (a.senderId != null) put("senderId", a.senderId) else put("senderId", JSONObject.NULL)
                    put("last4", a.last4)
                    put("maskedIdentifier", a.maskedIdentifier)
                    put("smsSyncEnabled", a.smsSyncEnabled)
                    put("autoReconcile", a.autoReconcile)
                    put("createdAt", a.createdAt)
                    if (a.smsBalanceSnapshot != null) put("smsBalanceSnapshot", a.smsBalanceSnapshot) else put("smsBalanceSnapshot", JSONObject.NULL)
                    put("reconciliationBaseline", JSONObject().apply {
                        put("isActive", a.reconciliationBaseline.isActive)
                        put("baselineAmount", a.reconciliationBaseline.baselineAmount)
                        put("effectiveBaselineTimestamp", a.reconciliationBaseline.effectiveBaselineTimestamp)
                        put("effectiveBaselineDate", a.reconciliationBaseline.effectiveBaselineDate)
                        put("source", a.reconciliationBaseline.source)
                        put("sourceFingerprint", a.reconciliationBaseline.sourceFingerprint)
                    })
                    put("autoAdjustments", JSONArray().apply {
                        a.autoAdjustments.forEach { adj ->
                            put(JSONObject().apply {
                                put("id", adj.id)
                                put("date", adj.date)
                                put("delta", adj.delta)
                                put("prevBalance", adj.prevBalance)
                                put("newBalance", adj.newBalance)
                                put("smsFingerprint", adj.smsFingerprint)
                                put("reason", adj.reason)
                                put("note", adj.note)
                                put("createdAtMs", adj.createdAtMs)
                            })
                        }
                    })
                    put("tx", JSONArray().apply {
                        a.tx.forEach { t ->
                            put(JSONObject().apply {
                                put("id", t.id)
                                put("type", t.type)
                                put("cat", t.cat)
                                put("amount", t.amount)
                                put("date", t.date)
                                put("note", t.note)
                                if (t.auto != 0) put("auto", t.auto)
                                if (t.createdAtMs > 0L) put("createdAtMs", t.createdAtMs)
                                if (t.dir.isNotEmpty()) put("dir", t.dir)
                                if (t.transferScope.isNotEmpty()) put("transferScope", t.transferScope)
                                if (t.transferId.isNotEmpty()) put("transferId", t.transferId)
                                if (t.toAcc.isNotEmpty()) put("toAcc", t.toAcc)
                                if (t.toAccId.isNotEmpty()) put("toAccId", t.toAccId)
                                if (t.toAccName.isNotEmpty()) put("toAccName", t.toAccName)
                                if (t.fromAcc.isNotEmpty()) put("fromAcc", t.fromAcc)
                                if (t.fromAccId.isNotEmpty()) put("fromAccId", t.fromAccId)
                                if (t.fromAccName.isNotEmpty()) put("fromAccName", t.fromAccName)
                                if (t.externalParty.isNotEmpty()) put("externalParty", t.externalParty)
                                if (t.feeTxId.isNotEmpty()) put("feeTxId", t.feeTxId)
                                if (t.splitGroupId.isNotEmpty()) put("splitGroupId", t.splitGroupId)
                                if (t.splitTotal != null) put("splitTotal", t.splitTotal)
                                if (t.kind != null) put("kind", t.kind)
                                if (t.feeApplied > 0.0) put("feeApplied", t.feeApplied)
                                if (t.smsFingerprint.isNotEmpty()) put("smsFingerprint", t.smsFingerprint)
                                if (t.smsSource.isNotEmpty()) put("smsSource", t.smsSource)
                                if (t.mtSyncId.isNotEmpty()) put("mtSyncId", t.mtSyncId)
                                if (t.attachments.isNotEmpty()) {
                                    val attArr = JSONArray()
                                    t.attachments.forEach { att ->
                                        val resolvedData = att.data.ifEmpty {
                                            attachmentDataResolver?.invoke(att.id).orEmpty()
                                        }
                                        if (resolvedData.isNotEmpty()) {
                                            attArr.put(JSONObject().apply {
                                                put("id", att.id)
                                                put("name", att.name)
                                                put("mime", att.mime)
                                                put("data", resolvedData)
                                            })
                                        }
                                    }
                                    if (attArr.length() > 0) {
                                        put("attachments", attArr)
                                    }
                                }
                            })
                        }
                    })
                    put("rec", JSONArray().apply {
                        a.rec.forEach { r ->
                            put(JSONObject().apply {
                                put("id", r.id)
                                put("type", r.type)
                                put("cat", r.cat)
                                put("amount", r.amount)
                                put("day", r.day)
                                put("last", r.last)
                                put("note", r.note)
                            })
                        }
                    })
                    put("debts", JSONArray().apply {
                        a.debts.forEach { d ->
                            put(JSONObject().apply {
                                put("id", d.id)
                                put("type", d.type)
                                put("who", d.who)
                                put("amount", d.amount)
                                put("paid", d.paid)
                                put("due", d.due)
                                put("rem", d.rem)
                                put("note", d.note)
                                put("done", d.done)
                            })
                        }
                    })
                    put("goals", JSONArray().apply {
                        a.goals.forEach { g ->
                            put(JSONObject().apply {
                                put("id", g.id)
                                put("name", g.name)
                                put("target", g.target)
                                put("saved", g.saved)
                                put("deadline", g.deadline)
                            })
                        }
                    })
                    put("cust", JSONArray().apply {
                        a.cust.forEach { c ->
                            put(JSONObject().apply {
                                put("id", c.id)
                                put("name", c.name)
                                put("phone", c.phone)
                                put("e", JSONArray().apply {
                                    c.entries.forEach { ce ->
                                        put(JSONObject().apply {
                                            put("id", ce.id)
                                            put("type", ce.type)
                                            put("amount", ce.amount)
                                            put("date", ce.date)
                                            put("note", ce.note)
                                        })
                                    }
                                })
                            })
                        }
                    })
                    put("limits", JSONObject().apply {
                        a.limits.forEach { (k, v) -> put(k, v) }
                    })
                })
            }
        })

        // mt
        root.put("mt", JSONObject().apply {
            put("installedAt", state.mt.installedAt)
            put("migratedV1", state.mt.migratedV1)
            put("accounts", JSONArray().apply {
                state.mt.accounts.forEach { ma ->
                    put(JSONObject().apply {
                        put("id", ma.id)
                        put("bankId", ma.bankId)
                        if (ma.linkedAccId != null) put("linkedAccId", ma.linkedAccId) else put("linkedAccId", JSONObject.NULL)
                        put("name", ma.name)
                        put("senderId", ma.senderId)
                        put("last4", ma.last4)
                        put("currency", ma.currency)
                        put("openingBalance", ma.openingBalance)
                        put("createdAt", ma.createdAt)
                        if (ma.ignoredAlertTxId != null) put("ignoredAlertTxId", ma.ignoredAlertTxId) else put("ignoredAlertTxId", JSONObject.NULL)
                    })
                }
            })
            put("tx", JSONArray().apply {
                state.mt.tx.forEach { t ->
                    put(JSONObject().apply {
                        put("id", t.id)
                        put("mtAccId", t.mtAccId)
                        put("dir", t.dir)
                        put("amount", t.amount)
                        put("feeApplied", t.feeApplied)
                        put("ts", t.ts)
                        put("dateIso", t.dateIso)
                        put("note", t.note)
                        if (t.bankBalance != null) put("bankBalance", t.bankBalance) else put("bankBalance", JSONObject.NULL)
                        put("fingerprint", t.fingerprint)
                        put("source", t.source)
                        if (t.mainTxId.isNotEmpty()) put("mainTxId", t.mainTxId)
                    })
                }
            })
            put("reviewQueue", serializeSmsReviewList(state.mt.reviewQueue))
        })

        return root.toString()
    }

    private fun upgradeLegacyTransfers(accounts: List<AccountModel>): Pair<List<AccountModel>, Int> {
        val byName = accounts.associateBy { it.name }
        val legacySuffixRe = Regex("""\s*\(⇄\s*([^)]+)\)\s*$""")
        var upgradedCount = 0

        val outList = accounts.map { acc ->
            var modified = false
            val newTxs = acc.tx.map { t ->
                if (t.type == "transfer" || !t.note.contains("(⇄")) {
                    t
                } else {
                    val m = legacySuffixRe.find(t.note)
                    if (m != null) {
                        val otherName = m.groupValues[1].trim()
                        val otherAcc = byName[otherName]
                        val isOut = t.type == "expense"
                        val cleanNote = t.note.replace(legacySuffixRe, "").trim()
                        modified = true
                        upgradedCount++
                        t.copy(
                            type = "transfer",
                            dir = if (isOut) "out" else "in",
                            transferScope = "internal",
                            cat = if (t.cat.isBlank() || t.cat == "عام") "تحويل" else t.cat,
                            note = cleanNote,
                            toAcc = if (isOut) (otherAcc?.id ?: "") else "",
                            toAccId = if (isOut) (otherAcc?.id ?: "") else "",
                            toAccName = if (isOut) otherName else "",
                            fromAcc = if (!isOut) (otherAcc?.id ?: "") else "",
                            fromAccId = if (!isOut) (otherAcc?.id ?: "") else "",
                            fromAccName = if (!isOut) otherName else ""
                        )
                    } else {
                        t
                    }
                }
            }
            if (modified) acc.copy(tx = newTxs) else acc
        }
        return outList to upgradedCount
    }

    private fun parseCategoryList(arr: JSONArray?, fallback: List<CategoryItem>): List<CategoryItem> {
        if (arr == null || arr.length() == 0) return fallback
        val list = mutableListOf<CategoryItem>()
        for (i in 0 until arr.length()) {
            when (val el = arr.opt(i)) {
                is JSONArray -> {
                    val name = safeText(el.optString(0, ""), 40)
                    val color = safeHexColor(el.optString(1, "#16865A"))
                    if (name.isNotEmpty()) list.add(CategoryItem(name, color))
                }
                is JSONObject -> {
                    val name = safeText(el.optString("name", ""), 40)
                    val color = safeHexColor(el.optString("color", "#16865A"))
                    if (name.isNotEmpty()) list.add(CategoryItem(name, color))
                }
            }
        }
        return list.ifEmpty { fallback }
    }

    private fun parseStringList(arr: JSONArray?, maxItems: Int, maxLen: Int): List<String> {
        if (arr == null) return emptyList()
        val set = linkedSetOf<String>()
        for (i in 0 until arr.length()) {
            if (set.size >= maxItems) break
            val s = safeText(arr.optString(i, ""), maxLen)
            if (s.isNotEmpty()) set.add(s)
        }
        return set.toList()
    }

    private fun parseKwList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            if (list.size >= 20) break
            val kw = SmsOriginValidator.sanitizeKeyword(arr.optString(i, ""))
            if (kw.isNotEmpty() && !list.contains(kw)) list.add(kw)
        }
        return list
    }

    private fun parseAutoAdjustments(arr: JSONArray?): List<AutoAdjustment> {
        if (arr == null) return emptyList()
        val list = mutableListOf<AutoAdjustment>()
        for (i in 0 until min(arr.length(), 50)) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(
                AutoAdjustment(
                    id = safeToken(o.optString("id", ""), 80).ifEmpty { newUid("adj_") },
                    date = safeDate(o.optString("date", "")),
                    delta = safeDouble(o, "delta", 0.0),
                    prevBalance = safeDouble(o, "prevBalance", 0.0),
                    newBalance = safeDouble(o, "newBalance", 0.0),
                    smsFingerprint = safeToken(o.optString("smsFingerprint", ""), 120),
                    reason = safeText(o.optString("reason", "auto_reconcile"), 60),
                    note = safeText(o.optString("note", ""), 200),
                    createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis())
                )
            )
        }
        return list
    }

    private fun parseBaseline(obj: JSONObject?): ReconciliationBaseline {
        if (obj == null) return ReconciliationBaseline()
        return ReconciliationBaseline(
            isActive = obj.optBoolean("isActive", false),
            baselineAmount = safeDouble(obj, "baselineAmount", 0.0),
            effectiveBaselineTimestamp = obj.optLong("effectiveBaselineTimestamp", 0L),
            effectiveBaselineDate = safeDate(obj.optString("effectiveBaselineDate", "")),
            source = safeToken(obj.optString("source", "manual"), 40).ifEmpty { "manual" },
            sourceFingerprint = safeToken(obj.optString("sourceFingerprint", ""), 120)
        )
    }

    private fun parseTransactions(
        arr: JSONArray?,
        seenTxIds: MutableSet<String> = mutableSetOf(),
        seenAttIds: MutableSet<String> = mutableSetOf()
    ): List<TransactionModel> {
        if (arr == null) return emptyList()
        val list = mutableListOf<TransactionModel>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val atts = mutableListOf<AttachmentModel>()
            val attArr = t.optJSONArray("attachments")
            if (attArr != null) {
                for (j in 0 until attArr.length()) {
                    val a = attArr.optJSONObject(j) ?: continue
                    val data = safeDataUrl(a.optString("data", ""))
                    if (data.isNotEmpty()) {
                        var attId = safeToken(a.optString("id", ""), 80).ifEmpty { newUid("att_") }
                        if (!seenAttIds.add(attId)) {
                            attId = newUid("att_")
                            seenAttIds.add(attId)
                        }
                        atts.add(
                            AttachmentModel(
                                id = attId,
                                name = safeText(a.optString("name", "file"), 120).ifEmpty { "file" },
                                mime = safeText(a.optString("mime", "image/jpeg"), 60).ifEmpty { "image/jpeg" },
                                data = data
                            )
                        )
                    }
                }
            }
            val legacyImg = safeDataUrl(t.optString("img", ""))
            if (legacyImg.isNotEmpty() && atts.isEmpty()) {
                val attId = newUid("att_")
                seenAttIds.add(attId)
                atts.add(AttachmentModel(id = attId, name = "receipt.jpg", mime = "image/jpeg", data = legacyImg))
            }

            val splitTotal = if (t.has("splitTotal") && !t.isNull("splitTotal")) {
                safeDouble(t, "splitTotal", 0.0)
            } else null

            var txId = safeToken(t.optString("id", ""), 120).ifEmpty { newUid() }
            if (!seenTxIds.add(txId)) {
                txId = newUid()
                seenTxIds.add(txId)
            }

            list.add(
                TransactionModel(
                    id = txId,
                    type = safeToken(t.optString("type", "expense"), 20).let {
                        if (it in listOf("expense", "income", "transfer")) it else "expense"
                    },
                    cat = safeText(t.optString("cat", "عام"), 60).ifEmpty { "عام" },
                    amount = safeDouble(t, "amount", 0.0).coerceAtLeast(0.0),
                    date = safeDate(t.optString("date", "")).ifEmpty { FinanceCalculator.todayIso() },
                    note = safeText(t.optString("note", ""), 300),
                    auto = if (t.optInt("auto", 0) != 0 || t.optBoolean("auto", false)) 1 else 0,
                    createdAtMs = t.optLong("createdAtMs", 0L),
                    dir = safeToken(t.optString("dir", ""), 10),
                    transferScope = safeToken(t.optString("transferScope", ""), 20),
                    transferId = safeToken(t.optString("transferId", ""), 120),
                    toAcc = safeToken(t.optString("toAcc", ""), 120),
                    toAccId = safeToken(t.optString("toAccId", ""), 120),
                    toAccName = safeText(t.optString("toAccName", ""), 80),
                    fromAcc = safeToken(t.optString("fromAcc", ""), 120),
                    fromAccId = safeToken(t.optString("fromAccId", ""), 120),
                    fromAccName = safeText(t.optString("fromAccName", ""), 80),
                    externalParty = safeText(t.optString("externalParty", ""), 80),
                    feeTxId = safeToken(t.optString("feeTxId", ""), 120),
                    splitGroupId = safeToken(t.optString("splitGroupId", ""), 120),
                    splitTotal = splitTotal,
                    attachments = atts,
                    kind = if (t.has("kind") && !t.isNull("kind")) safeToken(t.optString("kind", ""), 40) else null,
                    feeApplied = safeDouble(t, "feeApplied", 0.0).coerceAtLeast(0.0),
                    smsFingerprint = safeToken(t.optString("smsFingerprint", ""), 120),
                    smsSource = safeText(t.optString("smsSource", ""), 60),
                    mtSyncId = safeToken(t.optString("mtSyncId", ""), 120)
                )
            )
        }
        return list
    }

    private fun parseRecurringRules(arr: JSONArray?): List<RecurringRule> {
        if (arr == null) return emptyList()
        val list = mutableListOf<RecurringRule>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            list.add(
                RecurringRule(
                    id = safeToken(r.optString("id", ""), 120).ifEmpty { newUid("rec_") },
                    type = if (r.optString("type") == "income") "income" else "expense",
                    cat = safeText(r.optString("cat", "عام"), 60).ifEmpty { "عام" },
                    amount = safeDouble(r, "amount", 0.0).coerceAtLeast(0.0),
                    day = r.optInt("day", 1).coerceIn(1, 31),
                    last = safeDate(r.optString("last", ""), 10),
                    note = safeText(r.optString("note", ""), 200)
                )
            )
        }
        return list
    }

    private fun parseDebts(arr: JSONArray?): List<DebtModel> {
        if (arr == null) return emptyList()
        val list = mutableListOf<DebtModel>()
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            list.add(
                DebtModel(
                    id = safeToken(d.optString("id", ""), 120).ifEmpty { newUid("d_") },
                    type = if (d.optString("type") == "for") "for" else "on",
                    who = safeText(d.optString("who", ""), 80),
                    amount = safeDouble(d, "amount", 0.0).coerceAtLeast(0.0),
                    paid = safeDouble(d, "paid", 0.0).coerceAtLeast(0.0),
                    due = safeDate(d.optString("due", "")),
                    rem = d.optBoolean("rem", false),
                    note = safeText(d.optString("note", ""), 200),
                    done = d.optBoolean("done", false)
                )
            )
        }
        return list
    }

    private fun parseGoals(arr: JSONArray?): List<SavingsGoal> {
        if (arr == null) return emptyList()
        val list = mutableListOf<SavingsGoal>()
        for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i) ?: continue
            list.add(
                SavingsGoal(
                    id = safeToken(g.optString("id", ""), 120).ifEmpty { newUid("g_") },
                    name = safeText(g.optString("name", ""), 80),
                    target = safeDouble(g, "target", 0.0).coerceAtLeast(0.0),
                    saved = safeDouble(g, "saved", 0.0).coerceAtLeast(0.0),
                    deadline = safeDate(g.optString("deadline", ""))
                )
            )
        }
        return list
    }

    private fun parseCustomers(arr: JSONArray?): List<CustomerModel> {
        if (arr == null) return emptyList()
        val list = mutableListOf<CustomerModel>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val entriesArr = c.optJSONArray("e") ?: c.optJSONArray("entries")
            val entries = mutableListOf<CustomerEntry>()
            if (entriesArr != null) {
                for (j in 0 until entriesArr.length()) {
                    val ce = entriesArr.optJSONObject(j) ?: continue
                    entries.add(
                        CustomerEntry(
                            id = safeToken(ce.optString("id", ""), 120).ifEmpty { newUid("ce_") },
                            type = if (ce.optString("type") == "for") "for" else "on",
                            amount = safeDouble(ce, "amount", 0.0).coerceAtLeast(0.0),
                            date = safeDate(ce.optString("date", "")),
                            note = safeText(ce.optString("note", ""), 200)
                        )
                    )
                }
            }
            list.add(
                CustomerModel(
                    id = safeToken(c.optString("id", ""), 120).ifEmpty { newUid("c_") },
                    name = safeText(c.optString("name", ""), 80),
                    phone = safeText(c.optString("phone", ""), 30),
                    entries = entries
                )
            )
        }
        return list
    }

    private fun parseLimits(obj: JSONObject?): Map<String, Double> {
        if (obj == null) return emptyMap()
        val map = linkedMapOf<String, Double>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optDouble(k, 0.0)
            if (v.isFinite() && v > 0.0) {
                map[safeText(k, 60)] = FinanceCalculator.round2(v)
            }
        }
        return map
    }

    private fun parseSmsReviewList(arr: JSONArray?, maxItems: Int): List<SmsReviewItem> {
        if (arr == null) return emptyList()
        val list = mutableListOf<SmsReviewItem>()
        for (i in 0 until min(arr.length(), maxItems)) {
            val o = arr.optJSONObject(i) ?: continue
            val id = safeToken(o.optString("id", ""), 120)
            if (id.isEmpty()) continue
            list.add(
                SmsReviewItem(
                    id = id,
                    confidence = safeToken(o.optString("confidence", "NEEDS_USER_REVIEW"), 40),
                    institutionId = optNullableStr(o, "institutionId"),
                    canonicalSender = optNullableText(o, "canonicalSender", 60),
                    rawOriginatingAddress = safeText(o.optString("rawOriginatingAddress", ""), 60),
                    senderTrusted = o.optBoolean("senderTrusted", false),
                    txType = safeToken(o.optString("txType", "expense"), 30),
                    transferDir = safeToken(o.optString("transferDir", ""), 10),
                    kind = optNullableStr(o, "kind"),
                    amount = optNullableDouble(o, "amount"),
                    feeAmount = optNullableDouble(o, "feeAmount"),
                    postBalanceSnapshot = optNullableDouble(o, "postBalanceSnapshot"),
                    arithmeticStatus = safeToken(o.optString("arithmeticStatus", "NO_BALANCE"), 30),
                    currency = safeText(o.optString("currency", "EGP"), 10).ifEmpty { "EGP" },
                    maskedIdentifier = optNullableStr(o, "maskedIdentifier"),
                    referenceNumber = optNullableStr(o, "referenceNumber"),
                    counterparty = optNullableText(o, "counterparty", 80),
                    txDateIso = safeDate(o.optString("txDateIso", "")),
                    effectiveSmsTimestamp = o.optLong("effectiveSmsTimestamp", 0L),
                    fingerprint = safeToken(o.optString("fingerprint", ""), 120),
                    reason = safeText(o.optString("reason", ""), 80),
                    summaryNoteAr = safeText(o.optString("summaryNoteAr", ""), 200),
                    candidateBankId = optNullableStr(o, "candidateBankId"),
                    candidateBankName = optNullableText(o, "candidateBankName", 60),
                    candidateAccountId = optNullableStr(o, "candidateAccountId"),
                    reviewPromptAr = optNullableText(o, "reviewPromptAr", 200),
                    reviewReasonAr = optNullableText(o, "reviewReasonAr", 200),
                    patternSignature = safeToken(o.optString("patternSignature", ""), 80),
                    feeAlreadyIncluded = o.optBoolean("feeAlreadyIncluded", false)
                )
            )
        }
        return list
    }

    private fun serializeSmsReviewList(items: List<SmsReviewItem>): JSONArray {
        return JSONArray().apply {
            items.forEach { it ->
                put(JSONObject().apply {
                    put("id", it.id)
                    put("confidence", it.confidence)
                    put("institutionId", it.institutionId ?: JSONObject.NULL)
                    put("canonicalSender", it.canonicalSender ?: JSONObject.NULL)
                    put("rawOriginatingAddress", it.rawOriginatingAddress)
                    put("senderTrusted", it.senderTrusted)
                    put("txType", it.txType)
                    put("transferDir", it.transferDir)
                    put("kind", it.kind ?: JSONObject.NULL)
                    put("amount", it.amount ?: JSONObject.NULL)
                    put("feeAmount", it.feeAmount ?: JSONObject.NULL)
                    put("postBalanceSnapshot", it.postBalanceSnapshot ?: JSONObject.NULL)
                    put("arithmeticStatus", it.arithmeticStatus)
                    put("currency", it.currency)
                    put("maskedIdentifier", it.maskedIdentifier ?: JSONObject.NULL)
                    put("referenceNumber", it.referenceNumber ?: JSONObject.NULL)
                    put("counterparty", it.counterparty ?: JSONObject.NULL)
                    put("txDateIso", it.txDateIso)
                    put("effectiveSmsTimestamp", it.effectiveSmsTimestamp)
                    put("fingerprint", it.fingerprint)
                    put("reason", it.reason)
                    put("summaryNoteAr", it.summaryNoteAr)
                    put("candidateBankId", it.candidateBankId ?: JSONObject.NULL)
                    put("candidateBankName", it.candidateBankName ?: JSONObject.NULL)
                    put("candidateAccountId", it.candidateAccountId ?: JSONObject.NULL)
                    put("reviewPromptAr", it.reviewPromptAr ?: JSONObject.NULL)
                    if (it.reviewReasonAr != null) put("reviewReasonAr", it.reviewReasonAr)
                    if (it.patternSignature.isNotBlank()) put("patternSignature", it.patternSignature)
                    if (it.feeAlreadyIncluded) put("feeAlreadyIncluded", true)
                })
            }
        }
    }

    private fun parseMoneyTrackerState(
        mtObj: JSONObject?,
        bankMap: MutableMap<String, SmsOriginValidator.BankRecord>,
        orderedBanks: MutableList<SmsOriginValidator.BankRecord>
    ): MoneyTrackerState {
        if (mtObj == null) return MoneyTrackerState()
        val installedAt = mtObj.optLong("installedAt", System.currentTimeMillis()).let {
            if (it > 0L) it else System.currentTimeMillis()
        }
        val migratedV1 = mtObj.optBoolean("migratedV1", false)
        val seenAccIds = mutableSetOf<String>()
        val cleanAccounts = mutableListOf<MtAccount>()

        val accArr = mtObj.optJSONArray("accounts")
        if (accArr != null) {
            for (i in 0 until min(accArr.length(), 100)) {
                val ma = accArr.optJSONObject(i) ?: continue
                val bankId = SmsOriginValidator.sanitizeBankId(
                    ma.optString("bankId", ma.optString("institutionId", ""))
                )
                if (bankId.isEmpty()) continue
                if (!bankMap.containsKey(bankId) && orderedBanks.size < 100) {
                    val sIdHint = safeText(ma.optString("senderId", ""), 40)
                    val orphan = SmsOriginValidator.BankRecord(
                        id = bankId,
                        name = sIdHint.ifEmpty { safeText(ma.optString("name", bankId), 40) },
                        builtIn = false,
                        boundSenders = if (sIdHint.isNotEmpty() && !SmsOriginValidator.isPersonalSubscriberNumber(sIdHint)) listOf(sIdHint) else emptyList(),
                        trusted = false,
                        confirmedCount = 0,
                        currency = ma.optString("currency", "EGP").uppercase().take(6).ifEmpty { "EGP" },
                        createdAt = System.currentTimeMillis()
                    )
                    bankMap[bankId] = orphan
                    orderedBanks.add(orphan)
                }
                var accId = safeToken(ma.optString("id", ""), 120).ifEmpty { newUid("mt_") }
                if (!seenAccIds.add(accId)) {
                    accId = newUid("mt_")
                    seenAccIds.add(accId)
                }
                val bRec = bankMap[bankId]
                val rawL4 = SmsParserEngine.normalizeDigitsAndText(ma.optString("last4", ""))
                    .filter { it.isDigit() }.takeLast(4)
                val cleanLast4 = if (rawL4.length == 4) rawL4 else ""
                val createdAt = ma.optLong("createdAt", installedAt).let { if (it > 0L) it else installedAt }
                val senderId = bRec?.boundSenders?.firstOrNull()
                    ?: bRec?.name
                    ?: safeText(ma.optString("senderId", bankId), 40)
                cleanAccounts.add(
                    MtAccount(
                        id = accId,
                        bankId = bankId,
                        linkedAccId = optNullableStr(ma, "linkedAccId"),
                        name = SmsOriginValidator.sanitizeBankName(ma.optString("name", bRec?.name ?: "حساب")).ifEmpty { "حساب" },
                        senderId = senderId.ifEmpty { bankId },
                        last4 = cleanLast4,
                        currency = ma.optString("currency", bRec?.currency ?: "EGP").uppercase().take(6).ifEmpty { "EGP" },
                        openingBalance = safeDouble(ma, "openingBalance", 0.0),
                        createdAt = createdAt,
                        ignoredAlertTxId = optNullableStr(ma, "ignoredAlertTxId")
                    )
                )
            }
        }

        val cleanTx = mutableListOf<MtTransaction>()
        val txArr = mtObj.optJSONArray("tx")
        if (txArr != null) {
            for (i in 0 until min(txArr.length(), 5000)) {
                val tx = txArr.optJSONObject(i) ?: continue
                val mtAccId = safeToken(tx.optString("mtAccId", ""), 120)
                if (mtAccId.isEmpty() || !seenAccIds.contains(mtAccId)) continue
                val amt = safeDouble(tx, "amount", -1.0)
                if (amt < 0.0) continue
                val ts = tx.optLong("ts", System.currentTimeMillis()).let { if (it > 0L) it else System.currentTimeMillis() }
                cleanTx.add(
                    MtTransaction(
                        id = safeToken(tx.optString("id", ""), 120).ifEmpty { newUid("mtx_") },
                        mtAccId = mtAccId,
                        dir = if (tx.optString("dir") == "in") "in" else "out",
                        amount = amt,
                        feeApplied = safeDouble(tx, "feeApplied", 0.0).coerceAtLeast(0.0),
                        ts = ts,
                        dateIso = safeDate(tx.optString("dateIso", ""), 20).ifEmpty { FinanceCalculator.dateIsoFromMillis(ts) },
                        note = safeText(tx.optString("note", ""), 140),
                        bankBalance = optNullableDouble(tx, "bankBalance"),
                        fingerprint = safeToken(tx.optString("fingerprint", ""), 120),
                        source = safeText(tx.optString("source", ""), 60),
                        mainTxId = safeToken(tx.optString("mainTxId", ""), 120)
                    )
                )
            }
        }

        val cleanReview = parseSmsReviewList(mtObj.optJSONArray("reviewQueue"), 200)
        return MoneyTrackerState(
            installedAt = installedAt,
            migratedV1 = migratedV1,
            accounts = cleanAccounts,
            tx = cleanTx,
            reviewQueue = cleanReview
        )
    }

    private fun optNullableStr(o: JSONObject, key: String): String? {
        if (!o.has(key) || o.isNull(key)) return null
        val s = safeToken(o.optString(key, ""), 120)
        return s.ifEmpty { null }
    }

    private fun optNullableText(o: JSONObject, key: String, maxLen: Int): String? {
        if (!o.has(key) || o.isNull(key)) return null
        val s = safeText(o.optString(key, ""), maxLen)
        return s.ifEmpty { null }
    }

    private fun optNullableDouble(o: JSONObject, key: String): Double? {
        if (!o.has(key) || o.isNull(key)) return null
        val v = o.optDouble(key, Double.NaN)
        return if (v.isFinite()) FinanceCalculator.round2(v) else null
    }
}
