package com.example.data.cloud

import com.example.SmsOriginValidator
import com.example.data.AccountModel
import com.example.data.AutoAdjustment
import com.example.data.CategoryItem
import com.example.data.CategorySet
import com.example.data.CustomerEntry
import com.example.data.CustomerModel
import com.example.data.DEFAULT_BUILT_IN_BANKS_EXTENDED
import com.example.data.DEFAULT_DASH_SECTIONS
import com.example.data.DEFAULT_EXPENSE_CATS
import com.example.data.DEFAULT_INCOME_CATS
import com.example.data.DashSectionConfig
import com.example.data.DebtModel
import com.example.data.MoneyTrackerState
import com.example.data.MtAccount
import com.example.data.MtTransaction
import com.example.data.NaqdiAppState
import com.example.data.QuickTemplate
import com.example.data.ReconciliationBaseline
import com.example.data.RecurringRule
import com.example.data.SavingsGoal
import com.example.data.THEME_MODE_DARK
import com.example.data.THEME_MODE_LIGHT
import com.example.data.THEME_MODE_SYSTEM
import com.example.data.TransactionModel
import java.security.MessageDigest

/**
 * Pure Kotlin Firestore schema mapper, volumetric sanitizer, and merge engine.
 * Synchronized verbatim with firebase-blueprint.json & firestore.rules constraints:
 * - Never includes PINs, biometric credentials, or Base64 attachment blobs.
 * - Enforces strict document ID regex ^[a-zA-Z0-9_\-]+$ and all field maxLength/list bounds.
 */
object FirestoreSyncMapper {

    private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
    private val VALID_BACKUP_MODES = setOf("daily", "weekly", "on_change", "off")
    private val VALID_THEME_MODES = setOf(THEME_MODE_SYSTEM, THEME_MODE_LIGHT, THEME_MODE_DARK)
    private val VALID_LANGS = setOf("ar", "en")
    private val VALID_ACCOUNT_TYPES = setOf("manual", "bank_wallet")
    private val VALID_TX_TYPES = setOf("expense", "income", "transfer")
    private val VALID_REC_TYPES = setOf("expense", "income")
    private val VALID_DEBT_TYPES = setOf("on", "for")
    private val VALID_MT_DIRS = setOf("in", "out")

    fun sanitizeFirestoreId(raw: String, fallbackPrefix: String = "doc_"): String {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty() && trimmed.length <= 128 && VALID_ID_REGEX.matches(trimmed)) {
            return trimmed
        }
        val cleaned = trimmed.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(80)
        val hash = sha256Hex(raw).take(12)
        val candidate = if (cleaned.isNotEmpty()) "${cleaned}_$hash" else "${fallbackPrefix}$hash"
        return candidate.take(128)
    }

    fun categoryDocId(kind: String, index: Int, name: String): String {
        val normKind = if (kind == "income") "inc" else "exp"
        val hash = sha256Hex("$normKind|$name").take(16)
        return "cat_${normKind}_${index}_$hash"
    }

    private fun clampStr(value: String?, maxLen: Int): String =
        (value ?: "").take(maxLen)

    private fun finiteDouble(value: Double): Double =
        if (value.isFinite()) value else 0.0

    fun toUserProfileMap(
        user: CloudUserProfile,
        state: NaqdiAppState,
        syncedAtMs: Long,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val safeCur = state.cur?.takeIf { it.isNotBlank() }?.let { sanitizeFirestoreId(it, "acc_") } ?: ""
        val map = linkedMapOf<String, Any>(
            "ownerId" to user.uid,
            "cur" to clampStr(safeCur, 128),
            "autoBackupMode" to if (state.autoBackupMode in VALID_BACKUP_MODES) state.autoBackupMode else "daily",
            "darkMode" to state.darkMode,
            "themeMode" to if (state.themeMode in VALID_THEME_MODES) state.themeMode else THEME_MODE_SYSTEM,
            "lang" to if (state.lang in VALID_LANGS) state.lang else "ar",
            "hideBalances" to state.hideBalances,
            "seenM" to state.seenM,
            "schemaVersion" to state.schemaVersion.coerceIn(1, 10),
            "balAccountOrder" to state.balAccountOrder.take(100).map {
                clampStr(if (it.isNotBlank()) sanitizeFirestoreId(it, "acc_") else "", 128)
            },
            "rejectedSenderBindings" to state.rejectedSenderBindings.take(200).map { clampStr(it, 128) },
            "mtInstalledAt" to state.mt.installedAt.coerceAtLeast(0L),
            "mtMigratedV1" to state.mt.migratedV1,
            "lastSyncedAt" to syncedAtMs.coerceAtLeast(0L),
            "updatedAt" to updatedAtValue
        )
        if (user.email.isNotBlank()) {
            map["email"] = clampStr(user.email, 256)
        }
        if (user.displayName.isNotBlank()) {
            map["displayName"] = clampStr(user.displayName, 128)
        }
        if (createdAtValue != null) {
            map["createdAt"] = createdAtValue
        }
        return map
    }

    fun toCategoryMap(
        ownerId: String,
        kind: String,
        item: CategoryItem,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val normKind = if (kind == "income") "income" else "expense"
        val safeName = clampStr(item.name.trim().ifEmpty { "عام" }, 60)
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "kind" to normKind,
            "name" to safeName,
            "color" to clampStr(item.color.ifBlank { "#64748B" }, 16),
            "sortOrder" to sortOrder.coerceIn(0, 5000),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toTemplateMap(
        ownerId: String,
        tpl: QuickTemplate,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val safeName = clampStr(tpl.name.trim().ifEmpty { tpl.cat.ifBlank { "قالب" } }, 80)
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "name" to safeName,
            "cat" to clampStr(tpl.cat, 60),
            "amount" to finiteDouble(tpl.amount).coerceAtLeast(0.0),
            "type" to if (tpl.type in VALID_REC_TYPES) tpl.type else "expense",
            "accountId" to clampStr(if (tpl.accountId.isNotBlank()) sanitizeFirestoreId(tpl.accountId, "acc_") else "", 128),
            "icon" to clampStr(tpl.icon, 32),
            "sortOrder" to sortOrder.coerceIn(0, 5000),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toDashSectionMap(
        ownerId: String,
        sec: DashSectionConfig,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "label" to clampStr(sec.label, 100),
            "visible" to sec.visible,
            "sortOrder" to sortOrder.coerceIn(0, 100),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toAccountMap(
        ownerId: String,
        acc: AccountModel,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any,
        deleteSentinel: Any? = null
    ): MutableMap<String, Any> {
        val safeLimits = linkedMapOf<String, Double>()
        for ((k, v) in acc.limits.entries.take(100)) {
            val cleanKey = clampStr(k.trim(), 60)
            if (cleanKey.isNotEmpty() && v.isFinite()) {
                safeLimits[cleanKey] = v
            }
        }
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "name" to clampStr(acc.name.trim().ifEmpty { "حساب" }, 120),
            "budget" to finiteDouble(acc.budget),
            "carry" to acc.carry,
            "arch" to acc.arch,
            "deleted" to acc.deleted,
            "accountType" to if (acc.accountType in VALID_ACCOUNT_TYPES) acc.accountType else "manual",
            "last4" to clampStr(acc.last4, 16),
            "maskedIdentifier" to clampStr(acc.maskedIdentifier, 64),
            "smsSyncEnabled" to acc.smsSyncEnabled,
            "autoReconcile" to acc.autoReconcile,
            "accountCreatedAtMs" to acc.createdAt.coerceAtLeast(0L),
            "rbIsActive" to acc.reconciliationBaseline.isActive,
            "rbBaselineAmount" to finiteDouble(acc.reconciliationBaseline.baselineAmount),
            "rbEffectiveTimestamp" to acc.reconciliationBaseline.effectiveBaselineTimestamp.coerceAtLeast(0L),
            "rbEffectiveDate" to clampStr(acc.reconciliationBaseline.effectiveBaselineDate, 16),
            "rbSource" to clampStr(acc.reconciliationBaseline.source, 32),
            "rbSourceFingerprint" to clampStr(acc.reconciliationBaseline.sourceFingerprint, 128),
            "limits" to safeLimits,
            "sortOrder" to sortOrder.coerceIn(0, 5000),
            "updatedAt" to updatedAtValue
        )
        if (acc.deletedAt != null) map["deletedAt"] = acc.deletedAt.coerceAtLeast(0L) else if (deleteSentinel != null) map["deletedAt"] = deleteSentinel
        val bId = acc.bankId?.takeIf { it.isNotBlank() }
        if (bId != null) map["bankId"] = clampStr(bId, 64) else if (deleteSentinel != null) map["bankId"] = deleteSentinel
        val iId = acc.institutionId?.takeIf { it.isNotBlank() }
        if (iId != null) map["institutionId"] = clampStr(iId, 64) else if (deleteSentinel != null) map["institutionId"] = deleteSentinel
        val sId = acc.senderId?.takeIf { it.isNotBlank() }
        if (sId != null) map["senderId"] = clampStr(sId, 64) else if (deleteSentinel != null) map["senderId"] = deleteSentinel
        val snap = acc.smsBalanceSnapshot?.takeIf { it.isFinite() }
        if (snap != null) map["smsBalanceSnapshot"] = snap else if (deleteSentinel != null) map["smsBalanceSnapshot"] = deleteSentinel
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toTransactionMap(
        ownerId: String,
        accountDocId: String,
        tx: TransactionModel,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any,
        deleteSentinel: Any? = null
    ): MutableMap<String, Any> {
        fun safeAccFk(raw: String): String =
            if (raw.isNotBlank()) sanitizeFirestoreId(raw, "acc_") else ""
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "accountId" to accountDocId,
            "type" to if (tx.type in VALID_TX_TYPES) tx.type else "expense",
            "cat" to clampStr(tx.cat, 80),
            "amount" to finiteDouble(tx.amount),
            "date" to clampStr(tx.date, 16),
            "note" to clampStr(tx.note, 500),
            "auto" to tx.auto.coerceIn(0, 1),
            "createdAtMs" to tx.createdAtMs.coerceAtLeast(0L),
            "dir" to clampStr(tx.dir, 16),
            "transferScope" to clampStr(tx.transferScope, 32),
            "transferId" to clampStr(tx.transferId, 128),
            "toAcc" to clampStr(safeAccFk(tx.toAcc), 128),
            "toAccId" to clampStr(safeAccFk(tx.toAccId), 128),
            "toAccName" to clampStr(tx.toAccName, 120),
            "fromAcc" to clampStr(safeAccFk(tx.fromAcc), 128),
            "fromAccId" to clampStr(safeAccFk(tx.fromAccId), 128),
            "fromAccName" to clampStr(tx.fromAccName, 120),
            "externalParty" to clampStr(tx.externalParty, 120),
            "feeTxId" to clampStr(tx.feeTxId, 128),
            "splitGroupId" to clampStr(tx.splitGroupId, 128),
            "feeApplied" to finiteDouble(tx.feeApplied),
            "smsFingerprint" to clampStr(tx.smsFingerprint, 128),
            "smsSource" to clampStr(tx.smsSource, 64),
            "mtSyncId" to clampStr(if (tx.mtSyncId.isNotBlank()) sanitizeFirestoreId(tx.mtSyncId, "mtx_") else "", 128),
            "attachmentCount" to tx.attachments.size.coerceIn(0, 50),
            "sortOrder" to sortOrder.coerceIn(0, 1_000_000),
            "updatedAt" to updatedAtValue
        )
        val split = tx.splitTotal?.takeIf { it.isFinite() }
        if (split != null) map["splitTotal"] = split else if (deleteSentinel != null) map["splitTotal"] = deleteSentinel
        val kind = tx.kind?.takeIf { it.isNotBlank() }
        if (kind != null) map["kind"] = clampStr(kind, 32) else if (deleteSentinel != null) map["kind"] = deleteSentinel
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toRecurringRuleMap(
        ownerId: String,
        accountDocId: String,
        rule: RecurringRule,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "accountId" to accountDocId,
            "type" to if (rule.type in VALID_REC_TYPES) rule.type else "expense",
            "cat" to clampStr(rule.cat, 80),
            "amount" to finiteDouble(rule.amount),
            "day" to rule.day.coerceIn(1, 31),
            "last" to clampStr(rule.last, 16),
            "note" to clampStr(rule.note, 500),
            "sortOrder" to sortOrder.coerceIn(0, 5000),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toDebtMap(
        ownerId: String,
        accountDocId: String,
        debt: DebtModel,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "accountId" to accountDocId,
            "type" to if (debt.type in VALID_DEBT_TYPES) debt.type else "on",
            "who" to clampStr(debt.who, 120),
            "amount" to finiteDouble(debt.amount),
            "paid" to finiteDouble(debt.paid),
            "due" to clampStr(debt.due, 16),
            "rem" to debt.rem,
            "note" to clampStr(debt.note, 500),
            "done" to debt.done,
            "sortOrder" to sortOrder.coerceIn(0, 10_000),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toGoalMap(
        ownerId: String,
        accountDocId: String,
        goal: SavingsGoal,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "accountId" to accountDocId,
            "name" to clampStr(goal.name, 120),
            "target" to finiteDouble(goal.target),
            "saved" to finiteDouble(goal.saved),
            "deadline" to clampStr(goal.deadline, 16),
            "sortOrder" to sortOrder.coerceIn(0, 10_000),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toCustomerMap(
        ownerId: String,
        accountDocId: String,
        cust: CustomerModel,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "accountId" to accountDocId,
            "name" to clampStr(cust.name, 120),
            "phone" to clampStr(cust.phone, 32),
            "sortOrder" to sortOrder.coerceIn(0, 10_000),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toCustomerEntryMap(
        ownerId: String,
        accountDocId: String,
        customerDocId: String,
        entry: CustomerEntry,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "accountId" to accountDocId,
            "customerId" to customerDocId,
            "type" to if (entry.type in VALID_DEBT_TYPES) entry.type else "on",
            "amount" to finiteDouble(entry.amount),
            "date" to clampStr(entry.date, 16),
            "note" to clampStr(entry.note, 500),
            "sortOrder" to sortOrder.coerceIn(0, 100_000),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toAutoAdjustmentMap(
        ownerId: String,
        accountDocId: String,
        adj: AutoAdjustment,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "accountId" to accountDocId,
            "date" to clampStr(adj.date, 16),
            "delta" to finiteDouble(adj.delta),
            "prevBalance" to finiteDouble(adj.prevBalance),
            "newBalance" to finiteDouble(adj.newBalance),
            "smsFingerprint" to clampStr(adj.smsFingerprint, 128),
            "reason" to clampStr(adj.reason, 64),
            "note" to clampStr(adj.note, 500),
            "createdAtMs" to adj.createdAtMs.coerceAtLeast(0L),
            "sortOrder" to sortOrder.coerceIn(0, 100_000),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toMtAccountMap(
        ownerId: String,
        ma: MtAccount,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any,
        deleteSentinel: Any? = null
    ): MutableMap<String, Any> {
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "bankId" to clampStr(ma.bankId, 64),
            "name" to clampStr(ma.name, 120),
            "senderId" to clampStr(ma.senderId, 64),
            "last4" to clampStr(ma.last4, 16),
            "currency" to clampStr(ma.currency.ifBlank { "EGP" }, 16),
            "openingBalance" to finiteDouble(ma.openingBalance),
            "accountCreatedAtMs" to ma.createdAt.coerceAtLeast(0L),
            "sortOrder" to sortOrder.coerceIn(0, 5000),
            "updatedAt" to updatedAtValue
        )
        val linked = ma.linkedAccId?.takeIf { it.isNotBlank() }?.let { sanitizeFirestoreId(it, "acc_") }
        if (linked != null) map["linkedAccId"] = clampStr(linked, 128) else if (deleteSentinel != null) map["linkedAccId"] = deleteSentinel
        val ignoredId = ma.ignoredAlertTxId?.takeIf { it.isNotBlank() }
        if (ignoredId != null) map["ignoredAlertTxId"] = clampStr(ignoredId, 128) else if (deleteSentinel != null) map["ignoredAlertTxId"] = deleteSentinel
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toMtTransactionMap(
        ownerId: String,
        tx: MtTransaction,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any,
        deleteSentinel: Any? = null
    ): MutableMap<String, Any> {
        val safeMtAcc = if (tx.mtAccId.isNotBlank()) sanitizeFirestoreId(tx.mtAccId, "mt_") else ""
        val safeMainTx = if (tx.mainTxId.isNotBlank()) sanitizeFirestoreId(tx.mainTxId, "tx_") else ""
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "mtAccId" to clampStr(safeMtAcc, 128),
            "dir" to if (tx.dir in VALID_MT_DIRS) tx.dir else "out",
            "amount" to finiteDouble(tx.amount),
            "feeApplied" to finiteDouble(tx.feeApplied),
            "ts" to tx.ts.coerceAtLeast(0L),
            "dateIso" to clampStr(tx.dateIso, 16),
            "note" to clampStr(tx.note, 500),
            "fingerprint" to clampStr(tx.fingerprint, 128),
            "source" to clampStr(tx.source, 64),
            "mainTxId" to clampStr(safeMainTx, 128),
            "sortOrder" to sortOrder.coerceIn(0, 1_000_000),
            "updatedAt" to updatedAtValue
        )
        val bb = tx.bankBalance?.takeIf { it.isFinite() }
        if (bb != null) map["bankBalance"] = bb else if (deleteSentinel != null) map["bankBalance"] = deleteSentinel
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun toBankMap(
        ownerId: String,
        bank: SmsOriginValidator.BankRecord,
        sortOrder: Int,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "name" to clampStr(bank.name.trim().ifEmpty { bank.id }, 60),
            "builtIn" to bank.builtIn,
            "boundSenders" to bank.boundSenders.take(20).map { clampStr(it, 60) },
            "kwCredit" to bank.extraKeywords.credit.take(20).map { clampStr(it, 40) },
            "kwDebit" to bank.extraKeywords.debit.take(20).map { clampStr(it, 40) },
            "kwTransfer" to bank.extraKeywords.transfer.take(20).map { clampStr(it, 40) },
            "kwPayment" to bank.extraKeywords.payment.take(20).map { clampStr(it, 40) },
            "trusted" to bank.trusted,
            "confirmedCount" to bank.confirmedCount.coerceIn(0, 5),
            "currency" to clampStr(bank.currency.ifBlank { "EGP" }, 16),
            "bankCreatedAtMs" to bank.createdAt.coerceAtLeast(0L),
            "sortOrder" to sortOrder.coerceIn(0, 500),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    fun bankFromMap(id: String, data: Map<String, Any?>): SmsOriginValidator.BankRecord {
        fun strList(key: String) = (data[key] as? List<*>)?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } } ?: emptyList()
        val builtIn = data.bool("builtIn", SmsOriginValidator.Institution.fromId(id) != null)
        val count = data.intVal("confirmedCount", if (builtIn) 5 else 0).coerceIn(0, 5)
        return SmsOriginValidator.BankRecord(
            id = id,
            name = data.str("name", id),
            builtIn = builtIn,
            boundSenders = strList("boundSenders"),
            extraKeywords = SmsOriginValidator.ExtraKeywords(
                credit = strList("kwCredit"),
                debit = strList("kwDebit"),
                transfer = strList("kwTransfer"),
                payment = strList("kwPayment")
            ),
            trusted = if (builtIn) true else (data.bool("trusted", false) && count >= 5),
            confirmedCount = count,
            currency = data.str("currency", "EGP").ifBlank { "EGP" },
            createdAt = data.lng("bankCreatedAtMs", 0L)
        )
    }

    fun toCloudSnapshotMap(
        ownerId: String,
        label: String,
        accountCount: Int,
        txCount: Int,
        deviceName: String,
        syncedAtMs: Long,
        createdAtValue: Any? = null,
        updatedAtValue: Any
    ): MutableMap<String, Any> {
        val map = linkedMapOf<String, Any>(
            "ownerId" to ownerId,
            "label" to clampStr(label, 120),
            "accountCount" to accountCount.coerceAtLeast(0),
            "txCount" to txCount.coerceAtLeast(0),
            "deviceName" to clampStr(deviceName, 120),
            "syncedAtMs" to syncedAtMs.coerceAtLeast(0L),
            "updatedAt" to updatedAtValue
        )
        if (createdAtValue != null) map["createdAt"] = createdAtValue
        return map
    }

    // -------------------------------------------------------------------------
    // Reverse Deserialization (Firestore Maps -> Domain Models)
    // -------------------------------------------------------------------------

    fun accountFromMap(
        id: String,
        data: Map<String, Any?>,
        tx: List<TransactionModel>,
        rec: List<RecurringRule>,
        debts: List<DebtModel>,
        goals: List<SavingsGoal>,
        cust: List<CustomerModel>,
        autoAdjustments: List<AutoAdjustment>
    ): AccountModel {
        val rawLimits = data["limits"] as? Map<*, *>
        val limits = linkedMapOf<String, Double>()
        rawLimits?.forEach { (k, v) ->
            val key = k?.toString()?.trim().orEmpty()
            val num = (v as? Number)?.toDouble()
            if (key.isNotEmpty() && num != null && num.isFinite()) {
                limits[key] = num
            }
        }
        return AccountModel(
            id = id,
            name = data.str("name", "حساب"),
            budget = data.dbl("budget"),
            carry = data.bool("carry", true),
            arch = data.bool("arch", false),
            deleted = data.bool("deleted", false),
            deletedAt = (data["deletedAt"] as? Number)?.toLong(),
            accountType = data.str("accountType", "manual"),
            bankId = data.optStr("bankId"),
            institutionId = data.optStr("institutionId"),
            senderId = data.optStr("senderId"),
            last4 = data.str("last4"),
            maskedIdentifier = data.str("maskedIdentifier"),
            smsSyncEnabled = data.bool("smsSyncEnabled", false),
            autoReconcile = data.bool("autoReconcile", true),
            createdAt = data.lng("accountCreatedAtMs", System.currentTimeMillis()),
            smsBalanceSnapshot = (data["smsBalanceSnapshot"] as? Number)?.toDouble(),
            reconciliationBaseline = ReconciliationBaseline(
                isActive = data.bool("rbIsActive", false),
                baselineAmount = data.dbl("rbBaselineAmount"),
                effectiveBaselineTimestamp = data.lng("rbEffectiveTimestamp", 0L),
                effectiveBaselineDate = data.str("rbEffectiveDate"),
                source = data.str("rbSource", "manual"),
                sourceFingerprint = data.str("rbSourceFingerprint")
            ),
            autoAdjustments = autoAdjustments,
            tx = tx,
            rec = rec,
            debts = debts,
            goals = goals,
            cust = cust,
            limits = limits
        )
    }

    fun transactionFromMap(id: String, data: Map<String, Any?>): TransactionModel = TransactionModel(
        id = id,
        type = data.str("type", "expense"),
        cat = data.str("cat", "عام"),
        amount = data.dbl("amount"),
        date = data.str("date"),
        note = data.str("note"),
        auto = data.intVal("auto", 0),
        createdAtMs = data.lng("createdAtMs", System.currentTimeMillis()),
        dir = data.str("dir"),
        transferScope = data.str("transferScope"),
        transferId = data.str("transferId"),
        toAcc = data.str("toAcc"),
        toAccId = data.str("toAccId"),
        toAccName = data.str("toAccName"),
        fromAcc = data.str("fromAcc"),
        fromAccId = data.str("fromAccId"),
        fromAccName = data.str("fromAccName"),
        externalParty = data.str("externalParty"),
        feeTxId = data.str("feeTxId"),
        splitGroupId = data.str("splitGroupId"),
        splitTotal = (data["splitTotal"] as? Number)?.toDouble(),
        attachments = emptyList(),
        kind = data.optStr("kind"),
        feeApplied = data.dbl("feeApplied"),
        smsFingerprint = data.str("smsFingerprint"),
        smsSource = data.str("smsSource"),
        mtSyncId = data.str("mtSyncId")
    )

    fun recurringRuleFromMap(id: String, data: Map<String, Any?>): RecurringRule = RecurringRule(
        id = id,
        type = data.str("type", "expense"),
        cat = data.str("cat", "عام"),
        amount = data.dbl("amount"),
        day = data.intVal("day", 1).coerceIn(1, 31),
        last = data.str("last"),
        note = data.str("note")
    )

    fun debtFromMap(id: String, data: Map<String, Any?>): DebtModel = DebtModel(
        id = id,
        type = data.str("type", "on"),
        who = data.str("who"),
        amount = data.dbl("amount"),
        paid = data.dbl("paid"),
        due = data.str("due"),
        rem = data.bool("rem", false),
        note = data.str("note"),
        done = data.bool("done", false)
    )

    fun goalFromMap(id: String, data: Map<String, Any?>): SavingsGoal = SavingsGoal(
        id = id,
        name = data.str("name"),
        target = data.dbl("target"),
        saved = data.dbl("saved"),
        deadline = data.str("deadline")
    )

    fun customerFromMap(id: String, data: Map<String, Any?>, entries: List<CustomerEntry>): CustomerModel =
        CustomerModel(
            id = id,
            name = data.str("name"),
            phone = data.str("phone"),
            entries = entries
        )

    fun customerEntryFromMap(id: String, data: Map<String, Any?>): CustomerEntry = CustomerEntry(
        id = id,
        type = data.str("type", "on"),
        amount = data.dbl("amount"),
        date = data.str("date"),
        note = data.str("note")
    )

    fun autoAdjustmentFromMap(id: String, data: Map<String, Any?>): AutoAdjustment = AutoAdjustment(
        id = id,
        date = data.str("date"),
        delta = data.dbl("delta"),
        prevBalance = data.dbl("prevBalance"),
        newBalance = data.dbl("newBalance"),
        smsFingerprint = data.str("smsFingerprint"),
        reason = data.str("reason", "auto_reconcile"),
        note = data.str("note"),
        createdAtMs = data.lng("createdAtMs", System.currentTimeMillis())
    )

    fun mtAccountFromMap(id: String, data: Map<String, Any?>): MtAccount = MtAccount(
        id = id,
        bankId = data.str("bankId"),
        linkedAccId = data.optStr("linkedAccId"),
        name = data.str("name"),
        senderId = data.str("senderId"),
        last4 = data.str("last4"),
        currency = data.str("currency", "EGP"),
        openingBalance = data.dbl("openingBalance"),
        createdAt = data.lng("accountCreatedAtMs", System.currentTimeMillis()),
        ignoredAlertTxId = data.optStr("ignoredAlertTxId")
    )

    fun mtTransactionFromMap(id: String, data: Map<String, Any?>): MtTransaction = MtTransaction(
        id = id,
        mtAccId = data.str("mtAccId"),
        dir = data.str("dir", "out"),
        amount = data.dbl("amount"),
        feeApplied = data.dbl("feeApplied"),
        ts = data.lng("ts", System.currentTimeMillis()),
        dateIso = data.str("dateIso"),
        note = data.str("note"),
        bankBalance = (data["bankBalance"] as? Number)?.toDouble(),
        fingerprint = data.str("fingerprint"),
        source = data.str("source"),
        mainTxId = data.str("mainTxId")
    )

    fun assembleAppState(
        profile: Map<String, Any?>,
        expenseCats: List<CategoryItem>,
        incomeCats: List<CategoryItem>,
        templates: List<QuickTemplate>,
        dashSections: List<DashSectionConfig>,
        accounts: List<AccountModel>,
        mtAccounts: List<MtAccount>,
        mtTransactions: List<MtTransaction>,
        banks: List<SmsOriginValidator.BankRecord> = emptyList()
    ): NaqdiAppState {
        val balOrder = (profile["balAccountOrder"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
        val rejected = (profile["rejectedSenderBindings"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
        val curId = profile.str("cur").takeIf { it.isNotBlank() }
        val activeAccs = accounts.filter { !it.arch && !it.deleted }
        val resolvedCur = when {
            curId != null && activeAccs.any { it.id == curId } -> curId
            activeAccs.isNotEmpty() -> activeAccs.first().id
            else -> null
        }

        val resolvedDash = dashSections.toMutableList()
        for (defSec in DEFAULT_DASH_SECTIONS) {
            if (resolvedDash.none { it.id == defSec.id }) resolvedDash.add(defSec)
        }
        val darkMode = profile.bool("darkMode", false)
        val rawThemeMode = profile.str("themeMode")
        val resolvedThemeMode = if (rawThemeMode in VALID_THEME_MODES) {
            rawThemeMode
        } else {
            if (darkMode) THEME_MODE_DARK else THEME_MODE_SYSTEM
        }
        val resolvedBanks = if (banks.isEmpty()) {
            DEFAULT_BUILT_IN_BANKS_EXTENDED
        } else {
            SmsOriginValidator.mergeWithBuiltInBanks(DEFAULT_BUILT_IN_BANKS_EXTENDED + banks)
        }

        return NaqdiAppState(
            schemaVersion = profile.intVal("schemaVersion", 3).coerceIn(1, 10),
            cur = resolvedCur,
            pin = "", // Never stored in Firestore
            biometricLockEnabled = false, // Device-local only
            autoBackupMode = profile.str("autoBackupMode", "daily"),
            seenM = profile.bool("seenM", true),
            cats = CategorySet(
                expense = expenseCats.ifEmpty { DEFAULT_EXPENSE_CATS },
                income = incomeCats.ifEmpty { DEFAULT_INCOME_CATS }
            ),
            tpl = templates,
            dashConfig = resolvedDash,
            banks = resolvedBanks,
            rejectedSenderBindings = rejected,
            balAccountOrder = balOrder,
            accounts = accounts,
            mt = MoneyTrackerState(
                installedAt = profile.lng("mtInstalledAt", System.currentTimeMillis()),
                migratedV1 = profile.bool("mtMigratedV1", false),
                accounts = mtAccounts,
                tx = mtTransactions
            ),
            darkMode = darkMode,
            themeMode = resolvedThemeMode,
            lang = profile.str("lang", "ar"),
            hideBalances = profile.bool("hideBalances", false)
        )
    }

    /**
     * Lossless union merge of local device state and cloud state by stable IDs.
     * Preserves local device lock settings, local attachment metadata on matching transactions,
     * and combines distinct accounts, transactions, debts, goals, customers, and MoneyTracker records.
     */
    fun mergeCloudAndLocal(local: NaqdiAppState, cloud: NaqdiAppState): NaqdiAppState {
        val localAccById = local.accounts.associateBy { it.id }
        val cloudAccById = cloud.accounts.associateBy { it.id }
        val allAccIds = LinkedHashSet<String>().apply {
            addAll(local.accounts.map { it.id })
            addAll(cloud.accounts.map { it.id })
        }

        val mergedAccounts = allAccIds.map { id ->
            val l = localAccById[id]
            val c = cloudAccById[id]
            when {
                l != null && c == null -> l
                l == null && c != null -> c
                else -> mergeAccount(l!!, c!!)
            }
        }

        val mergedExpCats = (local.cats.expense + cloud.cats.expense).distinctBy { it.name }
        val mergedIncCats = (local.cats.income + cloud.cats.income).distinctBy { it.name }
        val mergedTpls = mergeById(local.tpl, cloud.tpl) { it.id }
        val mergedMtAccs = mergeById(local.mt.accounts, cloud.mt.accounts) { it.id }
        val mergedMtTxs = mergeById(local.mt.tx, cloud.mt.tx) { it.id }
        val mergedBalOrder = (local.balAccountOrder + cloud.balAccountOrder).distinct()
        val mergedRejected = (local.rejectedSenderBindings + cloud.rejectedSenderBindings).distinct()
        val mergedBanks = mergeBanks(local.banks, cloud.banks)

        val activeAccs = mergedAccounts.filter { !it.arch && !it.deleted }
        val resolvedCur = when {
            local.cur != null && activeAccs.any { it.id == local.cur } -> local.cur
            cloud.cur != null && activeAccs.any { it.id == cloud.cur } -> cloud.cur
            activeAccs.isNotEmpty() -> activeAccs.first().id
            else -> null
        }

        return local.copy(
            cur = resolvedCur,
            cats = CategorySet(expense = mergedExpCats, income = mergedIncCats),
            tpl = mergedTpls,
            banks = mergedBanks,
            balAccountOrder = mergedBalOrder,
            rejectedSenderBindings = mergedRejected,
            accounts = mergedAccounts,
            mt = local.mt.copy(
                accounts = mergedMtAccs,
                tx = mergedMtTxs
            )
        )
    }

    private fun mergeBanks(
        local: List<SmsOriginValidator.BankRecord>,
        cloud: List<SmsOriginValidator.BankRecord>
    ): List<SmsOriginValidator.BankRecord> {
        val byId = LinkedHashMap<String, SmsOriginValidator.BankRecord>()
        for (b in cloud) byId[b.id] = b
        for (lb in local) {
            val cb = byId[lb.id]
            byId[lb.id] = if (cb == null) lb else {
                val mergedCount = maxOf(lb.confirmedCount, cb.confirmedCount).coerceIn(0, 5)
                lb.copy(
                    boundSenders = (lb.boundSenders + cb.boundSenders).distinct().take(20),
                    extraKeywords = SmsOriginValidator.ExtraKeywords(
                        credit = (lb.extraKeywords.credit + cb.extraKeywords.credit).distinct().take(20),
                        debit = (lb.extraKeywords.debit + cb.extraKeywords.debit).distinct().take(20),
                        transfer = (lb.extraKeywords.transfer + cb.extraKeywords.transfer).distinct().take(20),
                        payment = (lb.extraKeywords.payment + cb.extraKeywords.payment).distinct().take(20)
                    ),
                    confirmedCount = mergedCount,
                    trusted = lb.builtIn || cb.builtIn || ((lb.trusted || cb.trusted) && mergedCount >= 5)
                )
            }
        }
        return SmsOriginValidator.mergeWithBuiltInBanks(byId.values.toList())
    }

    private fun mergeAccount(local: AccountModel, cloud: AccountModel): AccountModel {
        val localTxById = local.tx.associateBy { it.id }
        val cloudTxById = cloud.tx.associateBy { it.id }
        val allTxIds = LinkedHashSet<String>().apply {
            addAll(local.tx.map { it.id })
            addAll(cloud.tx.map { it.id })
        }
        val mergedTxs = allTxIds.map { txId ->
            val lt = localTxById[txId]
            val ct = cloudTxById[txId]
            when {
                lt != null && ct == null -> lt
                lt == null && ct != null -> ct
                else -> {
                    // Prefer whichever timestamp is newer, while preserving local receipt attachments
                    val chosen = if (ct!!.createdAtMs > lt!!.createdAtMs) ct else lt
                    if (chosen.attachments.isEmpty() && lt.attachments.isNotEmpty()) {
                        chosen.copy(attachments = lt.attachments)
                    } else chosen
                }
            }
        }

        val mergedRecs = mergeById(local.rec, cloud.rec) { it.id }
        val mergedDebts = mergeById(local.debts, cloud.debts) { it.id }
        val mergedGoals = mergeById(local.goals, cloud.goals) { it.id }
        val mergedAdjs = mergeById(local.autoAdjustments, cloud.autoAdjustments) { it.id }
        val mergedCusts = mergeCustomers(local.cust, cloud.cust)
        val mergedLimits = LinkedHashMap<String, Double>().apply {
            putAll(cloud.limits)
            putAll(local.limits)
        }

        return local.copy(
            tx = mergedTxs,
            rec = mergedRecs,
            debts = mergedDebts,
            goals = mergedGoals,
            cust = mergedCusts,
            autoAdjustments = mergedAdjs,
            limits = mergedLimits
        )
    }

    private fun mergeCustomers(local: List<CustomerModel>, cloud: List<CustomerModel>): List<CustomerModel> {
        val localById = local.associateBy { it.id }
        val cloudById = cloud.associateBy { it.id }
        val allIds = LinkedHashSet<String>().apply {
            addAll(local.map { it.id })
            addAll(cloud.map { it.id })
        }
        return allIds.map { id ->
            val l = localById[id]
            val c = cloudById[id]
            when {
                l != null && c == null -> l
                l == null && c != null -> c
                else -> l!!.copy(entries = mergeById(l.entries, c!!.entries) { it.id })
            }
        }
    }

    private fun <T> mergeById(local: List<T>, cloud: List<T>, idSelector: (T) -> String): List<T> {
        val map = LinkedHashMap<String, T>()
        for (item in cloud) map[idSelector(item)] = item
        for (item in local) map[idSelector(item)] = item
        return map.values.toList()
    }

    private fun Map<String, Any?>.str(key: String, default: String = ""): String =
        (this[key] as? String) ?: default

    private fun Map<String, Any?>.optStr(key: String): String? =
        (this[key] as? String)?.takeIf { it.isNotBlank() }

    private fun Map<String, Any?>.dbl(key: String, default: Double = 0.0): Double =
        (this[key] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: default

    private fun Map<String, Any?>.lng(key: String, default: Long = 0L): Long =
        (this[key] as? Number)?.toLong() ?: default

    private fun Map<String, Any?>.intVal(key: String, default: Int = 0): Int =
        (this[key] as? Number)?.toInt() ?: default

    private fun Map<String, Any?>.bool(key: String, default: Boolean = false): Boolean =
        (this[key] as? Boolean) ?: default

    private fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
