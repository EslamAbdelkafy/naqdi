package com.example.data

import android.content.Context
import androidx.room.withTransaction
import com.example.Reminders
import com.example.SmsLocalStore
import com.example.SmsOriginValidator
import com.example.security.PinSecurity
import com.example.data.local.AccountEntity
import com.example.data.local.AppSettingsEntity
import com.example.data.local.AttachmentFileStore
import com.example.data.local.AttachmentMetaEntity
import com.example.data.local.AutoAdjustmentEntity
import com.example.data.local.BalOrderEntity
import com.example.data.local.BankEntity
import com.example.data.local.CategoryEntity
import com.example.data.local.CategoryLimitEntity
import com.example.data.local.CustomerEntity
import com.example.data.local.CustomerEntryEntity
import com.example.data.local.DashSectionEntity
import com.example.data.local.DebtEntity
import com.example.data.local.MtAccountEntity
import com.example.data.local.MtTxEntity
import com.example.data.local.NaqdiDatabase
import com.example.data.local.QuickTemplateEntity
import com.example.data.local.RecurringRuleEntity
import com.example.data.local.RejectedSenderEntity
import com.example.data.local.SavingsGoalEntity
import com.example.data.local.SmsReviewEntity
import com.example.data.local.TransactionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NaqdiRepository(
    private val context: Context,
    private val database: NaqdiDatabase = NaqdiDatabase.getInstance(context),
    private val attachmentStore: AttachmentFileStore = AttachmentFileStore(context)
) {
    private val dao = database.dao()
    private val writeMutex = Mutex()
    private val _state = MutableStateFlow(NaqdiAppState())
    val state: StateFlow<NaqdiAppState> = _state.asStateFlow()

    private var initialized = false

    fun resolveAttachmentData(att: AttachmentModel): String =
        attachmentStore.resolveData(att.id, att.data)

    fun readAttachmentDataById(attId: String): String =
        attachmentStore.readData(attId)

    suspend fun ensureInitialized(): NaqdiAppState {
        return withContext(Dispatchers.IO) {
            writeMutex.withLock {
                if (!initialized) {
                    val loaded = loadFromRoomLocked()
                    val prefs = context.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
                    val themeModePref = normalizeThemeMode(
                        prefs.getString("theme_mode", THEME_MODE_SYSTEM)
                    )
                    val darkPref = when (themeModePref) {
                        THEME_MODE_DARK -> true
                        THEME_MODE_LIGHT -> false
                        else -> loaded.darkMode
                    }

                    val upgradedPin = PinSecurity.upgradeIfLegacy(loaded.pin)
                    val pinMigrated = upgradedPin != loaded.pin

                    var current = loaded.copy(
                        pin = upgradedPin,
                        darkMode = darkPref,
                        themeMode = themeModePref,
                        biometricLockEnabled = SmsLocalStore.isBiometricEnabled(context) || loaded.biometricLockEnabled,
                        biometricTimeoutSec = SmsLocalStore.getBiometricTimeoutSec(context)
                    )

                    val savedCatPackRev = prefs.getInt("cat_pack_rev", 0)
                    var catPackMigrated = false
                    if (savedCatPackRev < CATEGORY_PACK_REVISION) {
                        val cleanedTemplates = current.tpl.filterNot { it.id in LEGACY_STARTER_TEMPLATE_IDS }
                        current = current.copy(
                            cats = if (savedCatPackRev < 2) {
                                CategorySet(
                                    expense = DEFAULT_EXPENSE_CATS,
                                    income = DEFAULT_INCOME_CATS
                                )
                            } else {
                                current.cats
                            },
                            tpl = cleanedTemplates
                        )
                        catPackMigrated = true
                    }

                    val (updatedAccounts, recChanged) = FinanceCalculator.applyDueRecurringRules(current.accounts)
                    val dismissedAutoIds = getDismissedAutoTemplateIds()
                    val learnedTemplates = FinanceCalculator.syncLearnedTemplates(
                        accounts = updatedAccounts,
                        existingTemplates = current.tpl,
                        dismissedAutoIds = dismissedAutoIds
                    )
                    val tplChanged = learnedTemplates != current.tpl

                    if (recChanged || pinMigrated || catPackMigrated || tplChanged) {
                        val nextState = current.copy(
                            accounts = updatedAccounts,
                            tpl = learnedTemplates
                        )
                        current = persistDeltaToRoomLocked(loaded, nextState)
                    }

                    SmsLocalStore.setPinEnabled(context, current.pin.isNotEmpty())
                    SmsLocalStore.setBiometricEnabled(context, current.biometricLockEnabled)
                    prefs.edit()
                        .putBoolean("dark_mode", current.darkMode)
                        .putString("theme_mode", current.themeMode)
                        .putInt("cat_pack_rev", CATEGORY_PACK_REVISION)
                        .apply()
                    syncBankRegistryToNative(current)
                    syncAllReminders(current)
                    _state.value = current
                    initialized = true
                }
                _state.value
            }
        }
    }

    fun getDismissedAutoTemplateIds(): Set<String> {
        val prefs = context.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
        return prefs.getStringSet("dismissed_auto_tpl_keys", emptySet())?.toSet() ?: emptySet()
    }

    fun dismissAutoTemplateId(id: String) {
        if (!id.startsWith(AUTO_TEMPLATE_ID_PREFIX)) return
        val prefs = context.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
        val next = getDismissedAutoTemplateIds().toMutableSet()
        next.add(id)
        prefs.edit().putStringSet("dismissed_auto_tpl_keys", next).apply()
    }

    suspend fun updateState(transform: (NaqdiAppState) -> NaqdiAppState): NaqdiAppState {
        return withContext(Dispatchers.IO) {
            writeMutex.withLock {
                val base = if (initialized) _state.value else loadFromRoomLocked().also { initialized = true }
                val nextRaw = transform(base)
                val active = nextRaw.accounts.filter { !it.arch && !it.deleted }
                val resolvedCur = when {
                    nextRaw.cur != null && active.any { it.id == nextRaw.cur } -> nextRaw.cur
                    active.isNotEmpty() -> active.first().id
                    else -> null
                }
                val next = nextRaw.copy(schemaVersion = 3, cur = resolvedCur)
                if (next == base) {
                    return@withLock base
                }
                val leanNext = persistDeltaToRoomLocked(base, next)
                _state.value = leanNext
                if (leanNext.darkMode != base.darkMode || leanNext.themeMode != base.themeMode) {
                    context.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean("dark_mode", leanNext.darkMode)
                        .putString("theme_mode", leanNext.themeMode)
                        .apply()
                }
                if (shouldSyncBankRegistry(base, leanNext)) {
                    syncBankRegistryToNative(leanNext)
                }
                if (shouldSyncReminders(base, leanNext)) {
                    syncAllReminders(leanNext)
                }
                leanNext
            }
        }
    }

    private fun shouldSyncBankRegistry(base: NaqdiAppState, next: NaqdiAppState): Boolean {
        if (base.banks != next.banks ||
            base.rejectedSenderBindings != next.rejectedSenderBindings ||
            base.mt.accounts != next.mt.accounts ||
            base.mt.tx != next.mt.tx
        ) {
            return true
        }
        if (base.accounts === next.accounts) return false
        val baseBanks = base.accounts.filter { !it.arch && !it.deleted && it.accountType == "bank_wallet" }
        val nextBanks = next.accounts.filter { !it.arch && !it.deleted && it.accountType == "bank_wallet" }
        if (baseBanks.size != nextBanks.size) return true
        for (i in baseBanks.indices) {
            val a = baseBanks[i]
            val b = nextBanks[i]
            if (a === b) continue
            if (a.id != b.id ||
                a.bankId != b.bankId ||
                a.institutionId != b.institutionId ||
                a.last4 != b.last4 ||
                a.smsBalanceSnapshot != b.smsBalanceSnapshot ||
                a.reconciliationBaseline != b.reconciliationBaseline ||
                a.tx != b.tx
            ) {
                return true
            }
        }
        return false
    }

    private fun shouldSyncReminders(base: NaqdiAppState, next: NaqdiAppState): Boolean {
        if (base.autoBackupMode != next.autoBackupMode) return true
        if (base.accounts === next.accounts) return false
        val baseActive = base.accounts.filter { !it.arch && !it.deleted }
        val nextActive = next.accounts.filter { !it.arch && !it.deleted }
        if (baseActive.size != nextActive.size) return true
        for (i in baseActive.indices) {
            val a = baseActive[i]
            val b = nextActive[i]
            if (a === b) continue
            if (a.id != b.id || a.debts != b.debts) return true
        }
        return false
    }

    suspend fun replaceStateFromBackup(
        imported: NaqdiAppState,
        preserveLocalAttachments: Boolean = false
    ): NaqdiAppState {
        return updateState { current ->
            val localAttByTxId = if (preserveLocalAttachments) {
                buildMap<String, List<AttachmentModel>> {
                    current.accounts.forEach { acc ->
                        acc.tx.forEach { tx ->
                            if (tx.attachments.isNotEmpty()) put(tx.id, tx.attachments)
                        }
                    }
                }
            } else emptyMap()

            val accountsWithAttachments = if (localAttByTxId.isEmpty()) {
                imported.accounts
            } else {
                imported.accounts.map { acc ->
                    acc.copy(
                        tx = acc.tx.map { tx ->
                            if (tx.attachments.isEmpty()) {
                                val localAtts = localAttByTxId[tx.id]
                                if (!localAtts.isNullOrEmpty()) tx.copy(attachments = localAtts) else tx
                            } else tx
                        }
                    )
                }
            }
            val (appliedAccounts, _) = FinanceCalculator.applyDueRecurringRules(accountsWithAttachments)
            // Preserve local device security lock configuration when restoring data backups.
            SmsLocalStore.setPinEnabled(context, current.pin.isNotEmpty())
            SmsLocalStore.setBiometricEnabled(context, current.biometricLockEnabled)
            SmsLocalStore.setBiometricTimeoutSec(context, current.biometricTimeoutSec)
            imported.copy(
                pin = current.pin,
                biometricLockEnabled = current.biometricLockEnabled,
                biometricTimeoutSec = current.biometricTimeoutSec,
                accounts = appliedAccounts,
                darkMode = current.darkMode,
                themeMode = current.themeMode,
                lang = current.lang,
                hideBalances = current.hideBalances
            )
        }
    }

    suspend fun resetAllData(): NaqdiAppState {
        return withContext(Dispatchers.IO) {
            writeMutex.withLock {
                val current = _state.value
                val fresh = NaqdiAppState(
                    darkMode = current.darkMode,
                    themeMode = current.themeMode,
                    lang = current.lang,
                    hideBalances = false,
                    seenM = true
                )
                val leanFresh = persistFullToRoomLocked(fresh)
                attachmentStore.clearAll()
                SmsLocalStore.clearAllSmsData(context)
                SmsLocalStore.setPinEnabled(context, false)
                SmsLocalStore.setBiometricEnabled(context, false)
                SmsLocalStore.resetPinFailures(context)
                Reminders.syncActiveIds(context, "[]")
                context.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putInt("cat_pack_rev", CATEGORY_PACK_REVISION)
                    .remove("dismissed_auto_tpl_keys")
                    .apply()
                _state.value = leanFresh
                initialized = true
                leanFresh
            }
        }
    }

    fun syncBankRegistryToNative(s: NaqdiAppState) {
        try {
            val banksArr = JSONArray()
            for (b in s.banks.take(100)) {
                banksArr.put(JSONObject().apply {
                    put("id", b.id)
                    put("name", b.name)
                    put("builtIn", b.builtIn)
                    put("boundSenders", JSONArray(b.boundSenders.take(20)))
                    put("extraKeywords", JSONObject().apply {
                        put("credit", JSONArray(b.extraKeywords.credit.take(20)))
                        put("debit", JSONArray(b.extraKeywords.debit.take(20)))
                        put("transfer", JSONArray(b.extraKeywords.transfer.take(20)))
                        put("payment", JSONArray(b.extraKeywords.payment.take(20)))
                    })
                    put("trusted", b.trusted)
                    put("confirmedCount", b.confirmedCount.coerceIn(0, 5))
                    put("currency", b.currency)
                    put("createdAt", b.createdAt)
                })
            }

            val linkedArr = JSONArray()
            for (acc in s.accounts) {
                if (acc.arch || acc.deleted || acc.accountType != "bank_wallet") continue
                val bId = acc.bankId ?: acc.institutionId ?: continue
                val rawDigits = acc.last4.filter { it.isDigit() }.takeLast(4)
                val l4 = if (rawDigits.length == 4) rawDigits else ""
                val hasKnownBal = acc.smsBalanceSnapshot != null || acc.reconciliationBaseline.isActive || acc.tx.isNotEmpty()
                val lastBal = if (hasKnownBal) {
                    acc.smsBalanceSnapshot ?: FinanceCalculator.calcAccountStats(acc, "all").ledgerBal
                } else null
                linkedArr.put(JSONObject().apply {
                    put("accountId", acc.id)
                    put("bankId", bId)
                    put("last4", l4)
                    if (lastBal != null) put("lastKnownBalance", lastBal)
                })
            }
            for (ma in s.mt.accounts) {
                val rawDigits = ma.last4.filter { it.isDigit() }.takeLast(4)
                val l4 = if (rawDigits.length == 4) rawDigits else ""
                val st = FinanceCalculator.calcMoneyTrackerAccountStats(ma, s.mt.tx)
                val latestBankBal = st.list.filter { it.bankBalance != null }.maxByOrNull { it.ts }?.bankBalance
                val hasMtActivity = kotlin.math.abs(ma.openingBalance) >= 0.01 || st.list.isNotEmpty()
                val lastBal = latestBankBal ?: if (hasMtActivity) st.appBalance else null
                linkedArr.put(JSONObject().apply {
                    put("accountId", "mt_${ma.id}")
                    put("bankId", ma.bankId)
                    put("last4", l4)
                    if (lastBal != null) put("lastKnownBalance", lastBal)
                })
            }

            val root = JSONObject()
                .put("banks", banksArr)
                .put("linkedAccounts", linkedArr)
                .put("rejectedSenderBindings", JSONArray(s.rejectedSenderBindings))
            SmsLocalStore.syncBankRegistryJson(context, root.toString())
        } catch (_: Exception) {
        }
    }

    private fun syncAllReminders(s: NaqdiAppState) {
        try {
            val activeIds = mutableListOf<Int>()
            val now = System.currentTimeMillis()
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

            for (acc in s.accounts) {
                if (acc.arch || acc.deleted) continue
                for (d in acc.debts) {
                    if (d.done || !d.rem || d.due.isBlank()) continue
                    val remAmt = FinanceCalculator.round2(maxOf(0.0, d.amount - d.paid))
                    if (remAmt <= 0.0) continue
                    val atMs = try {
                        sdf.parse("${d.due} 09:00")?.time ?: 0L
                    } catch (_: Exception) {
                        0L
                    }
                    if (atMs > now) {
                        val remId = FinanceCalculator.hs(d.id)
                        activeIds.add(remId)
                        val title = if (d.type == "on") "تذكير دين مستحق" else "تذكير مستحق لك"
                        val body = "${d.who} — ${FinanceCalculator.moneyFormat(remAmt)} ج.م"
                        Reminders.schedule(context, remId, title, body, atMs)
                    }
                }
            }
            Reminders.syncActiveIds(context, JSONArray(activeIds).toString())
        } catch (_: Exception) {
        }
    }

    private suspend fun loadFromRoomLocked(): NaqdiAppState {
        val settings = dao.getSettings()
        if (settings == null) {
            // Fresh DB initialization with defaults
            val fresh = NaqdiAppState()
            return persistFullToRoomLocked(fresh)
        }

        val allCats = dao.getAllCategories()
        val expCats = allCats.filter { it.kind == "expense" }.map { CategoryItem(it.name, it.color) }
            .ifEmpty { DEFAULT_EXPENSE_CATS }
        val incCats = allCats.filter { it.kind == "income" }.map { CategoryItem(it.name, it.color) }
            .ifEmpty { DEFAULT_INCOME_CATS }

        val templates = dao.getAllTemplates().map {
            QuickTemplate(
                id = it.id,
                name = it.name,
                cat = it.cat,
                amount = it.amount,
                type = it.type,
                accountId = it.accountId,
                icon = it.icon
            )
        }

        val dashList = dao.getAllDashSections().map {
            DashSectionConfig(id = it.id, label = it.label, visible = it.visible)
        }.toMutableList()
        for (defSec in DEFAULT_DASH_SECTIONS) {
            if (dashList.none { it.id == defSec.id }) dashList.add(defSec)
        }

        val banks = dao.getAllBanks().map { b ->
            SmsOriginValidator.BankRecord(
                id = b.id,
                name = b.name,
                builtIn = b.builtIn,
                boundSenders = jsonArrayToList(b.boundSendersJson),
                extraKeywords = SmsOriginValidator.ExtraKeywords(
                    credit = jsonArrayToList(b.kwCreditJson),
                    debit = jsonArrayToList(b.kwDebitJson),
                    transfer = jsonArrayToList(b.kwTransferJson),
                    payment = jsonArrayToList(b.kwPaymentJson)
                ),
                trusted = b.trusted,
                confirmedCount = b.confirmedCount,
                currency = b.currency,
                createdAt = b.createdAt
            )
        }.ifEmpty { DEFAULT_BUILT_IN_BANKS_EXTENDED }

        val rejected = dao.getAllRejectedSenders().map { it.bindingKey }
        val balOrder = dao.getAllBalOrders().map { it.accountId }

        val attsByTx = dao.getAllAttachments().groupBy { it.txId }
        val txByAcc = dao.getAllTransactions().groupBy { it.accountId }
        val adjByAcc = dao.getAllAutoAdjustments().groupBy { it.accountId }
        val recByAcc = dao.getAllRecurringRules().groupBy { it.accountId }
        val debtByAcc = dao.getAllDebts().groupBy { it.accountId }
        val goalByAcc = dao.getAllGoals().groupBy { it.accountId }
        val entriesByCust = dao.getAllCustomerEntries().groupBy { it.customerId }
        val custByAcc = dao.getAllCustomers().groupBy { it.accountId }
        val limitsByAcc = dao.getAllCategoryLimits().groupBy { it.accountId }

        val accounts = dao.getAllAccounts().map { a ->
            val txs = (txByAcc[a.id] ?: emptyList()).map { t ->
                val atts = (attsByTx[t.id] ?: emptyList()).mapNotNull { am ->
                    if (!attachmentStore.exists(am.id)) {
                        null
                    } else {
                        AttachmentModel(
                            id = am.id,
                            name = am.name,
                            mime = am.mime,
                            data = "" // Loaded lazily on demand via AttachmentFileStore
                        )
                    }
                }
                TransactionModel(
                    id = t.id,
                    type = t.type,
                    cat = t.cat,
                    amount = t.amount,
                    date = t.date,
                    note = t.note,
                    auto = t.auto,
                    createdAtMs = t.createdAtMs,
                    dir = t.dir,
                    transferScope = t.transferScope,
                    transferId = t.transferId,
                    toAcc = t.toAcc,
                    toAccId = t.toAccId,
                    toAccName = t.toAccName,
                    fromAcc = t.fromAcc,
                    fromAccId = t.fromAccId,
                    fromAccName = t.fromAccName,
                    externalParty = t.externalParty,
                    feeTxId = t.feeTxId,
                    splitGroupId = t.splitGroupId,
                    splitTotal = t.splitTotal,
                    attachments = atts,
                    kind = t.kind,
                    feeApplied = t.feeApplied,
                    smsFingerprint = t.smsFingerprint,
                    smsSource = t.smsSource,
                    mtSyncId = t.mtSyncId
                )
            }
            val adjs = (adjByAcc[a.id] ?: emptyList()).map {
                AutoAdjustment(
                    id = it.id,
                    date = it.date,
                    delta = it.delta,
                    prevBalance = it.prevBalance,
                    newBalance = it.newBalance,
                    smsFingerprint = it.smsFingerprint,
                    reason = it.reason,
                    note = it.note,
                    createdAtMs = it.createdAtMs
                )
            }
            val recs = (recByAcc[a.id] ?: emptyList()).map {
                RecurringRule(
                    id = it.id,
                    type = it.type,
                    cat = it.cat,
                    amount = it.amount,
                    day = it.day,
                    last = it.last,
                    note = it.note
                )
            }
            val debts = (debtByAcc[a.id] ?: emptyList()).map {
                DebtModel(
                    id = it.id,
                    type = it.type,
                    who = it.who,
                    amount = it.amount,
                    paid = it.paid,
                    due = it.due,
                    rem = it.rem,
                    note = it.note,
                    done = it.done
                )
            }
            val goals = (goalByAcc[a.id] ?: emptyList()).map {
                SavingsGoal(
                    id = it.id,
                    name = it.name,
                    target = it.target,
                    saved = it.saved,
                    deadline = it.deadline
                )
            }
            val custs = (custByAcc[a.id] ?: emptyList()).map { c ->
                val entries = (entriesByCust[c.id] ?: emptyList()).map { e ->
                    CustomerEntry(
                        id = e.id,
                        type = e.type,
                        amount = e.amount,
                        date = e.date,
                        note = e.note
                    )
                }
                CustomerModel(id = c.id, name = c.name, phone = c.phone, entries = entries)
            }
            val lims = (limitsByAcc[a.id] ?: emptyList()).associate { it.categoryName to it.limitAmount }

            AccountModel(
                id = a.id,
                name = a.name,
                budget = a.budget,
                carry = a.carry,
                arch = a.arch,
                deleted = a.deleted,
                deletedAt = a.deletedAt,
                accountType = a.accountType,
                bankId = a.bankId,
                institutionId = a.institutionId,
                senderId = a.senderId,
                last4 = a.last4,
                maskedIdentifier = a.maskedIdentifier,
                smsSyncEnabled = a.smsSyncEnabled,
                autoReconcile = a.autoReconcile,
                createdAt = a.createdAt,
                smsBalanceSnapshot = a.smsBalanceSnapshot,
                reconciliationBaseline = ReconciliationBaseline(
                    isActive = a.rbIsActive,
                    baselineAmount = a.rbBaselineAmount,
                    effectiveBaselineTimestamp = a.rbEffectiveTimestamp,
                    effectiveBaselineDate = a.rbEffectiveDate,
                    source = a.rbSource,
                    sourceFingerprint = a.rbSourceFingerprint
                ),
                autoAdjustments = adjs,
                tx = txs,
                rec = recs,
                debts = debts,
                goals = goals,
                cust = custs,
                limits = lims
            )
        }

        val allReviews = dao.getAllSmsReviewItems()
        val mainReviews = allReviews.filter { it.scope == "main" }.map { it.toModel() }
        val mtReviews = allReviews.filter { it.scope == "mt" }.map { it.toModel() }

        val mtAccounts = dao.getAllMtAccounts().map { ma ->
            MtAccount(
                id = ma.id,
                bankId = ma.bankId,
                linkedAccId = ma.linkedAccId,
                name = ma.name,
                senderId = ma.senderId,
                last4 = ma.last4,
                currency = ma.currency,
                openingBalance = ma.openingBalance,
                createdAt = ma.createdAt,
                ignoredAlertTxId = ma.ignoredAlertTxId
            )
        }
        val mtTxs = dao.getAllMtTransactions().map { t ->
            MtTransaction(
                id = t.id,
                mtAccId = t.mtAccId,
                dir = t.dir,
                amount = t.amount,
                feeApplied = t.feeApplied,
                ts = t.ts,
                dateIso = t.dateIso,
                note = t.note,
                bankBalance = t.bankBalance,
                fingerprint = t.fingerprint,
                source = t.source,
                mainTxId = t.mainTxId
            )
        }

        val activeAccs = accounts.filter { !it.arch && !it.deleted }
        val resolvedCur = when {
            settings.activeAccountId != null && activeAccs.any { it.id == settings.activeAccountId } -> settings.activeAccountId
            activeAccs.isNotEmpty() -> activeAccs.first().id
            else -> null
        }

        return NaqdiAppState(
            schemaVersion = settings.schemaVersion,
            cur = resolvedCur,
            pin = settings.pin,
            biometricLockEnabled = settings.biometricLockEnabled,
            biometricTimeoutSec = settings.biometricTimeoutSec,
            lastBackup = settings.lastBackup,
            lastBackupLocation = settings.lastBackupLocation,
            lastAutoBackup = settings.lastAutoBackup,
            lastAutoBackupLocation = settings.lastAutoBackupLocation,
            autoBackupMode = settings.autoBackupMode,
            seenM = settings.seenM,
            cats = CategorySet(expense = expCats, income = incCats),
            tpl = templates,
            dashConfig = dashList,
            banks = banks,
            rejectedSenderBindings = rejected,
            balAccountOrder = balOrder,
            smsReviewQueue = mainReviews,
            accounts = accounts,
            mt = MoneyTrackerState(
                installedAt = if (settings.mtInstalledAt > 0L) settings.mtInstalledAt else System.currentTimeMillis(),
                migratedV1 = settings.mtMigratedV1,
                accounts = mtAccounts,
                tx = mtTxs,
                reviewQueue = mtReviews
            ),
            darkMode = settings.darkMode,
            themeMode = normalizeThemeMode(
                context.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
                    .getString("theme_mode", THEME_MODE_SYSTEM)
            ),
            lang = settings.lang,
            hideBalances = settings.hideBalances
        )
    }

    private fun normalizeThemeMode(raw: String?): String = when (raw) {
        THEME_MODE_LIGHT -> THEME_MODE_LIGHT
        THEME_MODE_DARK -> THEME_MODE_DARK
        else -> THEME_MODE_SYSTEM
    }

    /**
     * Writes any newly attached inline payloads to disk and returns a lean state copy
     * where persisted attachment.data fields are cleared to "" so RAM stays minimal.
     */
    private fun writeAttachmentsAndStripMemory(s: NaqdiAppState): Pair<NaqdiAppState, Set<String>> {
        val activeAttIds = HashSet<String>()
        var anyStripped = false
        val leanAccounts = s.accounts.map { acc ->
            var accModified = false
            val leanTxs = acc.tx.map { tx ->
                if (tx.attachments.isEmpty()) {
                    tx
                } else {
                    var txModified = false
                    val leanAtts = tx.attachments.map { att ->
                        if (att.data.isNotEmpty()) {
                            attachmentStore.writeDataIfMissing(att.id, att.data)
                            activeAttIds.add(att.id)
                            txModified = true
                            att.copy(data = "")
                        } else {
                            if (attachmentStore.exists(att.id)) {
                                activeAttIds.add(att.id)
                            }
                            att
                        }
                    }
                    if (txModified) {
                        accModified = true
                        anyStripped = true
                        tx.copy(attachments = leanAtts)
                    } else {
                        tx
                    }
                }
            }
            if (accModified) acc.copy(tx = leanTxs) else acc
        }
        val leanState = if (anyStripped) s.copy(accounts = leanAccounts) else s
        return leanState to activeAttIds
    }

    private fun collectAttachmentIds(accounts: List<AccountModel>): Set<String> {
        val ids = HashSet<String>()
        for (acc in accounts) {
            for (tx in acc.tx) {
                for (att in tx.attachments) {
                    ids.add(att.id)
                }
            }
        }
        return ids
    }

    private fun settingsEntityOf(s: NaqdiAppState) = AppSettingsEntity(
        id = 1,
        schemaVersion = 3,
        activeAccountId = s.cur,
        pin = s.pin,
        biometricLockEnabled = s.biometricLockEnabled,
        biometricTimeoutSec = s.biometricTimeoutSec,
        lastBackup = s.lastBackup,
        lastBackupLocation = s.lastBackupLocation,
        lastAutoBackup = s.lastAutoBackup,
        lastAutoBackupLocation = s.lastAutoBackupLocation,
        autoBackupMode = s.autoBackupMode,
        seenM = s.seenM,
        mtInstalledAt = s.mt.installedAt,
        mtMigratedV1 = s.mt.migratedV1,
        darkMode = s.darkMode,
        lang = s.lang,
        hideBalances = s.hideBalances
    )

    private fun accountEntityOf(a: AccountModel, sortOrder: Int) = AccountEntity(
        id = a.id,
        sortOrder = sortOrder,
        name = a.name,
        budget = a.budget,
        carry = a.carry,
        arch = a.arch,
        deleted = a.deleted,
        deletedAt = a.deletedAt,
        accountType = a.accountType,
        bankId = a.bankId,
        institutionId = a.institutionId,
        senderId = a.senderId,
        last4 = a.last4,
        maskedIdentifier = a.maskedIdentifier,
        smsSyncEnabled = a.smsSyncEnabled,
        autoReconcile = a.autoReconcile,
        createdAt = a.createdAt,
        smsBalanceSnapshot = a.smsBalanceSnapshot,
        rbIsActive = a.reconciliationBaseline.isActive,
        rbBaselineAmount = a.reconciliationBaseline.baselineAmount,
        rbEffectiveTimestamp = a.reconciliationBaseline.effectiveBaselineTimestamp,
        rbEffectiveDate = a.reconciliationBaseline.effectiveBaselineDate,
        rbSource = a.reconciliationBaseline.source,
        rbSourceFingerprint = a.reconciliationBaseline.sourceFingerprint
    )

    private fun txEntityOf(accountId: String, t: TransactionModel, sortOrder: Int) = TransactionEntity(
        id = t.id,
        accountId = accountId,
        sortOrder = sortOrder,
        type = t.type,
        cat = t.cat,
        amount = t.amount,
        date = t.date,
        note = t.note,
        auto = t.auto,
        createdAtMs = t.createdAtMs,
        dir = t.dir,
        transferScope = t.transferScope,
        transferId = t.transferId,
        toAcc = t.toAcc,
        toAccId = t.toAccId,
        toAccName = t.toAccName,
        fromAcc = t.fromAcc,
        fromAccId = t.fromAccId,
        fromAccName = t.fromAccName,
        externalParty = t.externalParty,
        feeTxId = t.feeTxId,
        splitGroupId = t.splitGroupId,
        splitTotal = t.splitTotal,
        kind = t.kind,
        feeApplied = t.feeApplied,
        smsFingerprint = t.smsFingerprint,
        smsSource = t.smsSource,
        mtSyncId = t.mtSyncId
    )

    private fun attEntitiesOf(txId: String, atts: List<AttachmentModel>): List<AttachmentMetaEntity> =
        atts.mapIndexed { aIdx, att ->
            AttachmentMetaEntity(
                id = att.id,
                txId = txId,
                sortOrder = aIdx,
                name = att.name,
                mime = att.mime
            )
        }

    private fun adjEntitiesOf(accountId: String, items: List<AutoAdjustment>): List<AutoAdjustmentEntity> =
        items.mapIndexed { jIdx, adj ->
            AutoAdjustmentEntity(
                id = adj.id,
                accountId = accountId,
                sortOrder = jIdx,
                date = adj.date,
                delta = adj.delta,
                prevBalance = adj.prevBalance,
                newBalance = adj.newBalance,
                smsFingerprint = adj.smsFingerprint,
                reason = adj.reason,
                note = adj.note,
                createdAtMs = adj.createdAtMs
            )
        }

    private fun recEntitiesOf(accountId: String, items: List<RecurringRule>): List<RecurringRuleEntity> =
        items.mapIndexed { rIdx, r ->
            RecurringRuleEntity(
                id = r.id,
                accountId = accountId,
                sortOrder = rIdx,
                type = r.type,
                cat = r.cat,
                amount = r.amount,
                day = r.day,
                last = r.last,
                note = r.note
            )
        }

    private fun debtEntitiesOf(accountId: String, items: List<DebtModel>): List<DebtEntity> =
        items.mapIndexed { dIdx, d ->
            DebtEntity(
                id = d.id,
                accountId = accountId,
                sortOrder = dIdx,
                type = d.type,
                who = d.who,
                amount = d.amount,
                paid = d.paid,
                due = d.due,
                rem = d.rem,
                note = d.note,
                done = d.done
            )
        }

    private fun goalEntitiesOf(accountId: String, items: List<SavingsGoal>): List<SavingsGoalEntity> =
        items.mapIndexed { gIdx, g ->
            SavingsGoalEntity(
                id = g.id,
                accountId = accountId,
                sortOrder = gIdx,
                name = g.name,
                target = g.target,
                saved = g.saved,
                deadline = g.deadline
            )
        }

    private fun customerEntitiesOf(
        accountId: String,
        items: List<CustomerModel>
    ): Pair<List<CustomerEntity>, List<CustomerEntryEntity>> {
        val custEntities = ArrayList<CustomerEntity>(items.size)
        val entryEntities = ArrayList<CustomerEntryEntity>()
        items.forEachIndexed { cIdx, c ->
            custEntities.add(
                CustomerEntity(
                    id = c.id,
                    accountId = accountId,
                    sortOrder = cIdx,
                    name = c.name,
                    phone = c.phone
                )
            )
            c.entries.forEachIndexed { eIdx, e ->
                entryEntities.add(
                    CustomerEntryEntity(
                        id = e.id,
                        customerId = c.id,
                        sortOrder = eIdx,
                        type = e.type,
                        amount = e.amount,
                        date = e.date,
                        note = e.note
                    )
                )
            }
        }
        return custEntities to entryEntities
    }

    private fun limitEntitiesOf(accountId: String, limits: Map<String, Double>): List<CategoryLimitEntity> =
        limits.map { (catName, limAmt) ->
            CategoryLimitEntity(accountId = accountId, categoryName = catName, limitAmount = limAmt)
        }

    private fun mtAccountEntityOf(ma: MtAccount, sortOrder: Int) = MtAccountEntity(
        id = ma.id,
        sortOrder = sortOrder,
        bankId = ma.bankId,
        linkedAccId = ma.linkedAccId,
        name = ma.name,
        senderId = ma.senderId,
        last4 = ma.last4,
        currency = ma.currency,
        openingBalance = ma.openingBalance,
        createdAt = ma.createdAt,
        ignoredAlertTxId = ma.ignoredAlertTxId
    )

    private fun mtTxEntityOf(t: MtTransaction, sortOrder: Int) = MtTxEntity(
        id = t.id,
        mtAccId = t.mtAccId,
        sortOrder = sortOrder,
        dir = t.dir,
        amount = t.amount,
        feeApplied = t.feeApplied,
        ts = t.ts,
        dateIso = t.dateIso,
        note = t.note,
        bankBalance = t.bankBalance,
        fingerprint = t.fingerprint,
        source = t.source,
        mainTxId = t.mainTxId
    )

    /**
     * Incremental delta persistence: writes ONLY the tables and rows that actually changed
     * between [previous] and [next], using @Update on existing parent rows so SQLite never
     * triggers cascading deletes on untouched child tables.
     */
    private suspend fun persistDeltaToRoomLocked(previous: NaqdiAppState, next: NaqdiAppState): NaqdiAppState {
        val (leanNext, activeAttIds) = writeAttachmentsAndStripMemory(next)
        val prevSettings = settingsEntityOf(previous)
        val nextSettings = settingsEntityOf(leanNext)

        val accountsChanged = previous.accounts !== leanNext.accounts && previous.accounts != leanNext.accounts
        val attachmentsPotentiallyRemoved = if (accountsChanged) {
            val prevAttIds = collectAttachmentIds(previous.accounts)
            prevAttIds.any { it !in activeAttIds }
        } else {
            false
        }

        database.withTransaction {
            if (prevSettings != nextSettings) {
                dao.insertSettings(nextSettings)
            }

            if (previous.cats != leanNext.cats) {
                dao.clearCategories()
                val catEntities = buildList {
                    leanNext.cats.expense.forEachIndexed { idx, c ->
                        add(CategoryEntity(kind = "expense", sortOrder = idx, name = c.name, color = c.color))
                    }
                    leanNext.cats.income.forEachIndexed { idx, c ->
                        add(CategoryEntity(kind = "income", sortOrder = idx, name = c.name, color = c.color))
                    }
                }
                if (catEntities.isNotEmpty()) dao.insertCategories(catEntities)
            }

            if (previous.tpl != leanNext.tpl) {
                dao.clearTemplates()
                val tplEntities = leanNext.tpl.mapIndexed { idx, t ->
                    QuickTemplateEntity(
                        id = t.id,
                        sortOrder = idx,
                        name = t.name,
                        cat = t.cat,
                        amount = t.amount,
                        type = t.type,
                        accountId = t.accountId,
                        icon = t.icon
                    )
                }
                if (tplEntities.isNotEmpty()) dao.insertTemplates(tplEntities)
            }

            if (previous.dashConfig != leanNext.dashConfig) {
                dao.clearDashSections()
                val dashEntities = leanNext.dashConfig.mapIndexed { idx, d ->
                    DashSectionEntity(id = d.id, sortOrder = idx, label = d.label, visible = d.visible)
                }
                if (dashEntities.isNotEmpty()) dao.insertDashSections(dashEntities)
            }

            if (previous.banks != leanNext.banks) {
                dao.clearBanks()
                val bankEntities = leanNext.banks.mapIndexed { idx, b ->
                    BankEntity(
                        id = b.id,
                        sortOrder = idx,
                        name = b.name,
                        builtIn = b.builtIn,
                        boundSendersJson = JSONArray(b.boundSenders).toString(),
                        kwCreditJson = JSONArray(b.extraKeywords.credit).toString(),
                        kwDebitJson = JSONArray(b.extraKeywords.debit).toString(),
                        kwTransferJson = JSONArray(b.extraKeywords.transfer).toString(),
                        kwPaymentJson = JSONArray(b.extraKeywords.payment).toString(),
                        trusted = b.trusted,
                        confirmedCount = b.confirmedCount,
                        currency = b.currency,
                        createdAt = b.createdAt
                    )
                }
                if (bankEntities.isNotEmpty()) dao.insertBanks(bankEntities)
            }

            if (previous.rejectedSenderBindings != leanNext.rejectedSenderBindings) {
                dao.clearRejectedSenders()
                val rejEntities = leanNext.rejectedSenderBindings.mapIndexed { idx, k ->
                    RejectedSenderEntity(bindingKey = k, sortOrder = idx)
                }
                if (rejEntities.isNotEmpty()) dao.insertRejectedSenders(rejEntities)
            }

            if (previous.balAccountOrder != leanNext.balAccountOrder) {
                dao.clearBalOrders()
                val balOrderEntities = leanNext.balAccountOrder.mapIndexed { idx, id ->
                    BalOrderEntity(accountId = id, sortOrder = idx)
                }
                if (balOrderEntities.isNotEmpty()) dao.insertBalOrders(balOrderEntities)
            }

            if (previous.smsReviewQueue != leanNext.smsReviewQueue ||
                previous.mt.reviewQueue != leanNext.mt.reviewQueue
            ) {
                dao.clearSmsReviewItems()
                val reviewEntities = buildList {
                    leanNext.smsReviewQueue.forEachIndexed { idx, r -> add(r.toEntity("main", idx)) }
                    leanNext.mt.reviewQueue.forEachIndexed { idx, r -> add(r.toEntity("mt", idx)) }
                }
                if (reviewEntities.isNotEmpty()) dao.insertSmsReviewItems(reviewEntities)
            }

            if (accountsChanged) {
                persistAccountsDeltaLocked(previous.accounts, leanNext.accounts)
            }

            if (previous.mt.accounts !== leanNext.mt.accounts || previous.mt.tx !== leanNext.mt.tx) {
                persistMoneyTrackerDeltaLocked(previous.mt, leanNext.mt)
            }
        }

        // Only scan/prune attachment directory AFTER Room commits when at least one attachment ID was dropped.
        if (attachmentsPotentiallyRemoved) {
            attachmentStore.deleteUnreferenced(activeAttIds)
        }
        return leanNext
    }

    private suspend fun persistAccountsDeltaLocked(
        prevAccounts: List<AccountModel>,
        nextAccounts: List<AccountModel>
    ) {
        val prevById = HashMap<String, IndexedValue<AccountModel>>(prevAccounts.size)
        prevAccounts.forEachIndexed { idx, acc -> prevById[acc.id] = IndexedValue(idx, acc) }
        val nextIds = nextAccounts.mapTo(HashSet(nextAccounts.size)) { it.id }

        // 1. Delete removed accounts (cascades their children only)
        val removedAccIds = prevAccounts.mapNotNull { if (it.id !in nextIds) it.id else null }
        if (removedAccIds.isNotEmpty()) {
            removedAccIds.chunked(500).forEach { dao.deleteAccountsByIds(it) }
        }

        // 2. Partition accounts into brand-new vs updated headers (NEVER use REPLACE on existing parent rows!)
        val newAccEntities = mutableListOf<AccountEntity>()
        val updatedAccEntities = mutableListOf<AccountEntity>()
        nextAccounts.forEachIndexed { idx, nextAcc ->
            val prevIndexed = prevById[nextAcc.id]
            val nextEnt = accountEntityOf(nextAcc, idx)
            if (prevIndexed == null) {
                newAccEntities.add(nextEnt)
            } else {
                val prevEnt = accountEntityOf(prevIndexed.value, prevIndexed.index)
                if (prevEnt != nextEnt) {
                    updatedAccEntities.add(nextEnt)
                }
            }
        }
        if (newAccEntities.isNotEmpty()) dao.insertAccounts(newAccEntities)
        if (updatedAccEntities.isNotEmpty()) dao.updateAccounts(updatedAccEntities)

        // 3. Collect all removed transaction IDs across existing accounts BEFORE inserting/updating
        //    so even if a tx ID moved between accounts it will not collide on PK.
        val allRemovedTxIds = mutableListOf<String>()
        for (nextAcc in nextAccounts) {
            val prevAcc = prevById[nextAcc.id]?.value ?: continue
            if (prevAcc === nextAcc || prevAcc.tx === nextAcc.tx) continue
            val nextTxIds = nextAcc.tx.mapTo(HashSet(nextAcc.tx.size)) { it.id }
            for (pt in prevAcc.tx) {
                if (pt.id !in nextTxIds) allRemovedTxIds.add(pt.id)
            }
        }
        if (allRemovedTxIds.isNotEmpty()) {
            allRemovedTxIds.chunked(500).forEach { dao.deleteTransactionsByIds(it) }
        }

        // 4. Diff children per account
        val newTxEntities = mutableListOf<TransactionEntity>()
        val updatedTxEntities = mutableListOf<TransactionEntity>()
        val txIdsWithChangedAtts = mutableListOf<String>()
        val newAttEntities = mutableListOf<AttachmentMetaEntity>()

        for (nextAcc in nextAccounts) {
            val prevAcc = prevById[nextAcc.id]?.value
            if (prevAcc == null) {
                // Brand new account: insert all its child collections
                nextAcc.tx.forEachIndexed { tIdx, t ->
                    newTxEntities.add(txEntityOf(nextAcc.id, t, tIdx))
                    if (t.attachments.isNotEmpty()) newAttEntities.addAll(attEntitiesOf(t.id, t.attachments))
                }
                val adjs = adjEntitiesOf(nextAcc.id, nextAcc.autoAdjustments)
                if (adjs.isNotEmpty()) dao.insertAutoAdjustments(adjs)
                val recs = recEntitiesOf(nextAcc.id, nextAcc.rec)
                if (recs.isNotEmpty()) dao.insertRecurringRules(recs)
                val debts = debtEntitiesOf(nextAcc.id, nextAcc.debts)
                if (debts.isNotEmpty()) dao.insertDebts(debts)
                val goals = goalEntitiesOf(nextAcc.id, nextAcc.goals)
                if (goals.isNotEmpty()) dao.insertGoals(goals)
                val (custs, entries) = customerEntitiesOf(nextAcc.id, nextAcc.cust)
                if (custs.isNotEmpty()) dao.insertCustomers(custs)
                if (entries.isNotEmpty()) dao.insertCustomerEntries(entries)
                val lims = limitEntitiesOf(nextAcc.id, nextAcc.limits)
                if (lims.isNotEmpty()) dao.insertCategoryLimits(lims)
                continue
            }

            if (prevAcc === nextAcc) continue

            // Transactions diff
            if (prevAcc.tx !== nextAcc.tx && prevAcc.tx != nextAcc.tx) {
                val prevTxById = HashMap<String, IndexedValue<TransactionModel>>(prevAcc.tx.size)
                prevAcc.tx.forEachIndexed { idx, t -> prevTxById[t.id] = IndexedValue(idx, t) }

                nextAcc.tx.forEachIndexed { tIdx, nextTx ->
                    val prevTxIndexed = prevTxById[nextTx.id]
                    val nextTxEnt = txEntityOf(nextAcc.id, nextTx, tIdx)
                    if (prevTxIndexed == null) {
                        newTxEntities.add(nextTxEnt)
                        if (nextTx.attachments.isNotEmpty()) {
                            newAttEntities.addAll(attEntitiesOf(nextTx.id, nextTx.attachments))
                        }
                    } else {
                        val prevTx = prevTxIndexed.value
                        if (prevTx !== nextTx || prevTxIndexed.index != tIdx) {
                            val prevTxEnt = txEntityOf(nextAcc.id, prevTx, prevTxIndexed.index)
                            if (prevTxEnt != nextTxEnt) {
                                updatedTxEntities.add(nextTxEnt)
                            }
                            if (prevTx.attachments !== nextTx.attachments) {
                                val prevAttMeta = attEntitiesOf(prevTx.id, prevTx.attachments)
                                val nextAttMeta = attEntitiesOf(nextTx.id, nextTx.attachments)
                                if (prevAttMeta != nextAttMeta) {
                                    txIdsWithChangedAtts.add(nextTx.id)
                                    newAttEntities.addAll(nextAttMeta)
                                }
                            }
                        }
                    }
                }
            }

            // Account child lists (typically small per account; replaced only when that specific list changed)
            if (prevAcc.autoAdjustments !== nextAcc.autoAdjustments && prevAcc.autoAdjustments != nextAcc.autoAdjustments) {
                dao.deleteAutoAdjustmentsForAccount(nextAcc.id)
                val adjs = adjEntitiesOf(nextAcc.id, nextAcc.autoAdjustments)
                if (adjs.isNotEmpty()) dao.insertAutoAdjustments(adjs)
            }
            if (prevAcc.rec !== nextAcc.rec && prevAcc.rec != nextAcc.rec) {
                dao.deleteRecurringRulesForAccount(nextAcc.id)
                val recs = recEntitiesOf(nextAcc.id, nextAcc.rec)
                if (recs.isNotEmpty()) dao.insertRecurringRules(recs)
            }
            if (prevAcc.debts !== nextAcc.debts && prevAcc.debts != nextAcc.debts) {
                dao.deleteDebtsForAccount(nextAcc.id)
                val debts = debtEntitiesOf(nextAcc.id, nextAcc.debts)
                if (debts.isNotEmpty()) dao.insertDebts(debts)
            }
            if (prevAcc.goals !== nextAcc.goals && prevAcc.goals != nextAcc.goals) {
                dao.deleteGoalsForAccount(nextAcc.id)
                val goals = goalEntitiesOf(nextAcc.id, nextAcc.goals)
                if (goals.isNotEmpty()) dao.insertGoals(goals)
            }
            if (prevAcc.cust !== nextAcc.cust && prevAcc.cust != nextAcc.cust) {
                dao.deleteCustomersForAccount(nextAcc.id)
                val (custs, entries) = customerEntitiesOf(nextAcc.id, nextAcc.cust)
                if (custs.isNotEmpty()) dao.insertCustomers(custs)
                if (entries.isNotEmpty()) dao.insertCustomerEntries(entries)
            }
            if (prevAcc.limits !== nextAcc.limits && prevAcc.limits != nextAcc.limits) {
                dao.deleteCategoryLimitsForAccount(nextAcc.id)
                val lims = limitEntitiesOf(nextAcc.id, nextAcc.limits)
                if (lims.isNotEmpty()) dao.insertCategoryLimits(lims)
            }
        }

        if (newTxEntities.isNotEmpty()) dao.insertTransactions(newTxEntities)
        if (updatedTxEntities.isNotEmpty()) dao.updateTransactions(updatedTxEntities)
        if (txIdsWithChangedAtts.isNotEmpty()) {
            txIdsWithChangedAtts.chunked(500).forEach { dao.deleteAttachmentsForTxIds(it) }
        }
        if (newAttEntities.isNotEmpty()) dao.insertAttachments(newAttEntities)
    }

    private suspend fun persistMoneyTrackerDeltaLocked(
        prevMt: MoneyTrackerState,
        nextMt: MoneyTrackerState
    ) {
        val removedMtAccIds = HashSet<String>()
        if (prevMt.accounts != nextMt.accounts) {
            val prevById = HashMap<String, IndexedValue<MtAccount>>(prevMt.accounts.size)
            prevMt.accounts.forEachIndexed { idx, ma -> prevById[ma.id] = IndexedValue(idx, ma) }
            val nextIds = nextMt.accounts.mapTo(HashSet(nextMt.accounts.size)) { it.id }

            prevMt.accounts.forEach { if (it.id !in nextIds) removedMtAccIds.add(it.id) }
            if (removedMtAccIds.isNotEmpty()) {
                removedMtAccIds.toList().chunked(500).forEach { dao.deleteMtAccountsByIds(it) }
            }

            val newAccs = mutableListOf<MtAccountEntity>()
            val updatedAccs = mutableListOf<MtAccountEntity>()
            nextMt.accounts.forEachIndexed { idx, ma ->
                val nextEnt = mtAccountEntityOf(ma, idx)
                val prevIndexed = prevById[ma.id]
                if (prevIndexed == null) {
                    newAccs.add(nextEnt)
                } else {
                    val prevEnt = mtAccountEntityOf(prevIndexed.value, prevIndexed.index)
                    if (prevEnt != nextEnt) updatedAccs.add(nextEnt)
                }
            }
            if (newAccs.isNotEmpty()) dao.insertMtAccounts(newAccs)
            if (updatedAccs.isNotEmpty()) dao.updateMtAccounts(updatedAccs)
        }

        if (prevMt.tx != nextMt.tx) {
            val prevTxById = HashMap<String, IndexedValue<MtTransaction>>(prevMt.tx.size)
            prevMt.tx.forEachIndexed { idx, t -> prevTxById[t.id] = IndexedValue(idx, t) }
            val nextTxIds = nextMt.tx.mapTo(HashSet(nextMt.tx.size)) { it.id }

            val removedTxIds = prevMt.tx.mapNotNull { t ->
                if (t.id !in nextTxIds && t.mtAccId !in removedMtAccIds) t.id else null
            }
            if (removedTxIds.isNotEmpty()) {
                removedTxIds.chunked(500).forEach { dao.deleteMtTransactionsByIds(it) }
            }

            val newTxs = mutableListOf<MtTxEntity>()
            val updatedTxs = mutableListOf<MtTxEntity>()
            nextMt.tx.forEachIndexed { idx, t ->
                val nextEnt = mtTxEntityOf(t, idx)
                val prevIndexed = prevTxById[t.id]
                if (prevIndexed == null) {
                    newTxs.add(nextEnt)
                } else {
                    val prevEnt = mtTxEntityOf(prevIndexed.value, prevIndexed.index)
                    if (prevEnt != nextEnt) updatedTxs.add(nextEnt)
                }
            }
            if (newTxs.isNotEmpty()) dao.insertMtTransactions(newTxs)
            if (updatedTxs.isNotEmpty()) dao.updateMtTransactions(updatedTxs)
        }
    }

    private suspend fun persistFullToRoomLocked(s: NaqdiAppState): NaqdiAppState {
        val (leanNext, activeAttIds) = writeAttachmentsAndStripMemory(s)

        database.withTransaction {
            dao.clearAccounts()
            dao.clearMtAccounts()
            dao.clearCategories()
            dao.clearTemplates()
            dao.clearDashSections()
            dao.clearBanks()
            dao.clearRejectedSenders()
            dao.clearBalOrders()
            dao.clearSmsReviewItems()
            dao.clearSettings()

            dao.insertSettings(settingsEntityOf(leanNext))

            val catEntities = buildList {
                leanNext.cats.expense.forEachIndexed { idx, c ->
                    add(CategoryEntity(kind = "expense", sortOrder = idx, name = c.name, color = c.color))
                }
                leanNext.cats.income.forEachIndexed { idx, c ->
                    add(CategoryEntity(kind = "income", sortOrder = idx, name = c.name, color = c.color))
                }
            }
            if (catEntities.isNotEmpty()) dao.insertCategories(catEntities)

            val tplEntities = leanNext.tpl.mapIndexed { idx, t ->
                QuickTemplateEntity(
                    id = t.id,
                    sortOrder = idx,
                    name = t.name,
                    cat = t.cat,
                    amount = t.amount,
                    type = t.type,
                    accountId = t.accountId,
                    icon = t.icon
                )
            }
            if (tplEntities.isNotEmpty()) dao.insertTemplates(tplEntities)

            val dashEntities = leanNext.dashConfig.mapIndexed { idx, d ->
                DashSectionEntity(id = d.id, sortOrder = idx, label = d.label, visible = d.visible)
            }
            if (dashEntities.isNotEmpty()) dao.insertDashSections(dashEntities)

            val bankEntities = leanNext.banks.mapIndexed { idx, b ->
                BankEntity(
                    id = b.id,
                    sortOrder = idx,
                    name = b.name,
                    builtIn = b.builtIn,
                    boundSendersJson = JSONArray(b.boundSenders).toString(),
                    kwCreditJson = JSONArray(b.extraKeywords.credit).toString(),
                    kwDebitJson = JSONArray(b.extraKeywords.debit).toString(),
                    kwTransferJson = JSONArray(b.extraKeywords.transfer).toString(),
                    kwPaymentJson = JSONArray(b.extraKeywords.payment).toString(),
                    trusted = b.trusted,
                    confirmedCount = b.confirmedCount,
                    currency = b.currency,
                    createdAt = b.createdAt
                )
            }
            if (bankEntities.isNotEmpty()) dao.insertBanks(bankEntities)

            val rejEntities = leanNext.rejectedSenderBindings.mapIndexed { idx, k ->
                RejectedSenderEntity(bindingKey = k, sortOrder = idx)
            }
            if (rejEntities.isNotEmpty()) dao.insertRejectedSenders(rejEntities)

            val balOrderEntities = leanNext.balAccountOrder.mapIndexed { idx, id ->
                BalOrderEntity(accountId = id, sortOrder = idx)
            }
            if (balOrderEntities.isNotEmpty()) dao.insertBalOrders(balOrderEntities)

            val accEntities = mutableListOf<AccountEntity>()
            val txEntities = mutableListOf<TransactionEntity>()
            val attEntities = mutableListOf<AttachmentMetaEntity>()
            val adjEntities = mutableListOf<AutoAdjustmentEntity>()
            val recEntities = mutableListOf<RecurringRuleEntity>()
            val debtEntities = mutableListOf<DebtEntity>()
            val goalEntities = mutableListOf<SavingsGoalEntity>()
            val custEntities = mutableListOf<CustomerEntity>()
            val ceEntities = mutableListOf<CustomerEntryEntity>()
            val limitEntities = mutableListOf<CategoryLimitEntity>()

            leanNext.accounts.forEachIndexed { idx, a ->
                accEntities.add(accountEntityOf(a, idx))
                a.tx.forEachIndexed { tIdx, t ->
                    txEntities.add(txEntityOf(a.id, t, tIdx))
                    if (t.attachments.isNotEmpty()) attEntities.addAll(attEntitiesOf(t.id, t.attachments))
                }
                adjEntities.addAll(adjEntitiesOf(a.id, a.autoAdjustments))
                recEntities.addAll(recEntitiesOf(a.id, a.rec))
                debtEntities.addAll(debtEntitiesOf(a.id, a.debts))
                goalEntities.addAll(goalEntitiesOf(a.id, a.goals))
                val (custs, entries) = customerEntitiesOf(a.id, a.cust)
                custEntities.addAll(custs)
                ceEntities.addAll(entries)
                limitEntities.addAll(limitEntitiesOf(a.id, a.limits))
            }

            if (accEntities.isNotEmpty()) dao.insertAccounts(accEntities)
            if (txEntities.isNotEmpty()) dao.insertTransactions(txEntities)
            if (attEntities.isNotEmpty()) dao.insertAttachments(attEntities)
            if (adjEntities.isNotEmpty()) dao.insertAutoAdjustments(adjEntities)
            if (recEntities.isNotEmpty()) dao.insertRecurringRules(recEntities)
            if (debtEntities.isNotEmpty()) dao.insertDebts(debtEntities)
            if (goalEntities.isNotEmpty()) dao.insertGoals(goalEntities)
            if (custEntities.isNotEmpty()) dao.insertCustomers(custEntities)
            if (ceEntities.isNotEmpty()) dao.insertCustomerEntries(ceEntities)
            if (limitEntities.isNotEmpty()) dao.insertCategoryLimits(limitEntities)

            val reviewEntities = buildList {
                leanNext.smsReviewQueue.forEachIndexed { idx, r -> add(r.toEntity("main", idx)) }
                leanNext.mt.reviewQueue.forEachIndexed { idx, r -> add(r.toEntity("mt", idx)) }
            }
            if (reviewEntities.isNotEmpty()) dao.insertSmsReviewItems(reviewEntities)

            val mtAccEntities = leanNext.mt.accounts.mapIndexed { idx, ma -> mtAccountEntityOf(ma, idx) }
            if (mtAccEntities.isNotEmpty()) dao.insertMtAccounts(mtAccEntities)

            val mtTxEntities = leanNext.mt.tx.mapIndexed { idx, t -> mtTxEntityOf(t, idx) }
            if (mtTxEntities.isNotEmpty()) dao.insertMtTransactions(mtTxEntities)
        }

        // Only prune unreferenced attachment files AFTER Room transaction commits cleanly.
        attachmentStore.deleteUnreferenced(activeAttIds)
        return leanNext
    }

    private fun jsonArrayToList(raw: String): List<String> {
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun SmsReviewEntity.toModel() = SmsReviewItem(
        id = id,
        confidence = confidence,
        institutionId = institutionId,
        canonicalSender = canonicalSender,
        rawOriginatingAddress = rawOriginatingAddress,
        senderTrusted = senderTrusted,
        txType = txType,
        transferDir = transferDir,
        kind = kind,
        amount = amount,
        feeAmount = feeAmount,
        postBalanceSnapshot = postBalanceSnapshot,
        arithmeticStatus = arithmeticStatus,
        currency = currency,
        maskedIdentifier = maskedIdentifier,
        referenceNumber = referenceNumber,
        counterparty = counterparty,
        txDateIso = txDateIso,
        effectiveSmsTimestamp = effectiveSmsTimestamp,
        fingerprint = fingerprint,
        reason = reason,
        summaryNoteAr = summaryNoteAr,
        candidateBankId = candidateBankId,
        candidateBankName = candidateBankName,
        candidateAccountId = candidateAccountId,
        reviewPromptAr = reviewPromptAr,
        reviewReasonAr = reviewReasonAr,
        patternSignature = patternSignature,
        feeAlreadyIncluded = feeAlreadyIncluded
    )

    private fun SmsReviewItem.toEntity(scope: String, sortOrder: Int) = SmsReviewEntity(
        scope = scope,
        id = id,
        sortOrder = sortOrder,
        confidence = confidence,
        institutionId = institutionId,
        canonicalSender = canonicalSender,
        rawOriginatingAddress = rawOriginatingAddress,
        senderTrusted = senderTrusted,
        txType = txType,
        transferDir = transferDir,
        kind = kind,
        amount = amount,
        feeAmount = feeAmount,
        postBalanceSnapshot = postBalanceSnapshot,
        arithmeticStatus = arithmeticStatus,
        currency = currency,
        maskedIdentifier = maskedIdentifier,
        referenceNumber = referenceNumber,
        counterparty = counterparty,
        txDateIso = txDateIso,
        effectiveSmsTimestamp = effectiveSmsTimestamp,
        fingerprint = fingerprint,
        reason = reason,
        summaryNoteAr = summaryNoteAr,
        candidateBankId = candidateBankId,
        candidateBankName = candidateBankName,
        candidateAccountId = candidateAccountId,
        reviewPromptAr = reviewPromptAr,
        reviewReasonAr = reviewReasonAr,
        patternSignature = patternSignature,
        feeAlreadyIncluded = feeAlreadyIncluded
    )
}
