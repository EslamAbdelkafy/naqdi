package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.Reminders
import com.example.SmsLocalStore
import com.example.SmsOriginValidator
import com.example.SmsParserEngine
import com.example.data.AccountModel
import com.example.data.AttachmentModel
import com.example.data.CategoryItem
import com.example.data.CustomerEntry
import com.example.data.CustomerModel
import com.example.data.DebtModel
import com.example.data.FinanceCalculator
import com.example.data.JsonBackupCodec
import com.example.data.JsonImportPreview
import com.example.data.MiniCalcEvaluator
import com.example.data.MtAccount
import com.example.data.MtTransaction
import com.example.data.NaqdiAppState
import com.example.data.NaqdiRepository
import com.example.data.QuickTemplate
import com.example.data.ReconciliationBaseline
import com.example.data.RecurringRule
import com.example.data.SavingsGoal
import com.example.data.SmsReviewItem
import com.example.data.SmsSyncEngine
import com.example.data.THEME_MODE_DARK
import com.example.data.THEME_MODE_LIGHT
import com.example.data.THEME_MODE_SYSTEM
import com.example.data.TransactionModel
import com.example.data.cloud.CloudUserProfile
import com.example.data.cloud.FirebaseAuthManager
import com.example.data.cloud.FirestoreSyncMapper
import com.example.data.cloud.FirestoreSyncRepository
import com.example.data.cloud.GoogleSignInOutcome
import com.example.data.newUid
import com.example.platform.AttachmentCodec
import com.example.platform.BackupEntryInfo
import com.example.platform.BackupStorageManager
import com.example.platform.BackupStorageStatus
import com.example.platform.ExportManager
import com.example.security.PinSecurity
import com.example.security.SharedExportsCache
import com.example.ui.components.CloudConflictPrompt
import com.example.ui.components.CloudSyncStatus
import com.example.ui.components.CloudSyncUiState
import com.example.ui.i18n.Strings
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

enum class NaqdiTab { HOME, ACCOUNTS, TRANSACTIONS, MORE }

enum class MoreSubScreen {
    HUB, DEBTS, GOALS, CUSTOMERS, PROFIT_CALC, REPORTS, BACKUP_JSON, SETTINGS
}

sealed interface PlatformEffect {
    data class LaunchShareIntent(val intent: Intent) : PlatformEffect
    data class LaunchCreateBackupDoc(val fileName: String, val jsonContent: String) : PlatformEffect
    data object LaunchOpenJsonRestore : PlatformEffect
    data object LaunchPickBackupFolder : PlatformEffect
    data object LaunchOpenCsvImport : PlatformEffect
    data object LaunchVoiceInput : PlatformEffect
    data object RequestSmsPermission : PlatformEffect
    data class AuthenticateBiometric(val purpose: String) : PlatformEffect
    data class PrintHtml(val html: String, val jobName: String) : PlatformEffect
    data class ThemeChanged(val dark: Boolean) : PlatformEffect
    data object FinishActivity : PlatformEffect
}

data class SplitLineInput(
    val category: String,
    val amount: Double,
    val note: String
)

sealed interface UndoAction {
    data class RestoreTransactions(
        val removedAccountTxs: List<Pair<String, TransactionModel>>,
        val removedMtTxs: List<MtTransaction>
    ) : UndoAction

    data class RestoreAutoAdjustment(
        val accountId: String,
        val adjustment: com.example.data.AutoAdjustment,
        val hadActiveBaseline: Boolean
    ) : UndoAction

    data class RestoreSoftDeletedAccount(
        val accountId: String
    ) : UndoAction

    data class RemoveTransaction(
        val accountId: String,
        val txId: String
    ) : UndoAction
}

data class UndoSnapshot(
    val label: String,
    val action: UndoAction
)

data class SmsPermissionStatus(
    val permissionGranted: Boolean,
    val masterEnabled: Boolean,
    val disclosureAccepted: Boolean,
    val dismissedPatternCount: Int = 0
)

sealed interface PinUnlockResult {
    data object Success : PinUnlockResult
    data class WrongPin(val attempts: Int, val lockoutUntilMs: Long) : PinUnlockResult
    data class LockedOut(val remainingSec: Int) : PinUnlockResult
}

class NaqdiViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx = app.applicationContext
    private val repo = NaqdiRepository(ctx)
    private val backupStorage = BackupStorageManager(ctx)
    private val exportManager = ExportManager(ctx)
    private val authManager = FirebaseAuthManager(ctx)
    private val cloudRepo = FirestoreSyncRepository(ctx)

    val appState: StateFlow<NaqdiAppState> = repo.state

    private val _cloudSyncState = MutableStateFlow(readInitialCloudUiState())
    val cloudSyncState: StateFlow<CloudSyncUiState> = _cloudSyncState.asStateFlow()

    @Volatile
    private var suppressNextAutoCloudPush = false
    @Volatile
    private var cloudConflictUnresolved = false
    private var lastCloudRelevantSnapshot: NaqdiAppState? = null
    private var autoCloudSyncJob: Job? = null

    private val _selectedTab = MutableStateFlow(NaqdiTab.HOME)
    val selectedTab: StateFlow<NaqdiTab> = _selectedTab.asStateFlow()

    private val _moreSub = MutableStateFlow(MoreSubScreen.HUB)
    val moreSub: StateFlow<MoreSubScreen> = _moreSub.asStateFlow()

    private val _inspectAccId = MutableStateFlow<String?>(null)
    val inspectAccId: StateFlow<String?> = _inspectAccId.asStateFlow()

    private val _selectedMonth = MutableStateFlow(FinanceCalculator.currentMonthIso())
    val selectedMonth: StateFlow<String> = _selectedMonth.asStateFlow()

    private val _isLocked = MutableStateFlow(false)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    private val _toastMsg = MutableStateFlow<String?>(null)
    val toastMsg: StateFlow<String?> = _toastMsg.asStateFlow()

    private val _undoSnapshot = MutableStateFlow<UndoSnapshot?>(null)
    val undoSnapshot: StateFlow<UndoSnapshot?> = _undoSnapshot.asStateFlow()

    private val _txSheetOpen = MutableStateFlow(false)
    val txSheetOpen: StateFlow<Boolean> = _txSheetOpen.asStateFlow()

    private val _editingTx = MutableStateFlow<TransactionModel?>(null)
    val editingTx: StateFlow<TransactionModel?> = _editingTx.asStateFlow()

    private val _txInitialMode = MutableStateFlow("expense")
    val txInitialMode: StateFlow<String> = _txInitialMode.asStateFlow()

    private val _voiceResultEvent = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val voiceResultEvent: SharedFlow<String> = _voiceResultEvent.asSharedFlow()

    private val _effects = MutableSharedFlow<PlatformEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<PlatformEffect> = _effects.asSharedFlow()

    private val _backupEntries = MutableStateFlow<List<BackupEntryInfo>>(emptyList())
    val backupEntries: StateFlow<List<BackupEntryInfo>> = _backupEntries.asStateFlow()

    private val _backupStorageStatus = MutableStateFlow(backupStorage.getStorageStatus())
    val backupStorageStatus: StateFlow<BackupStorageStatus> = _backupStorageStatus.asStateFlow()

    private val _pendingJsonPreview = MutableStateFlow<Pair<JsonImportPreview, String>?>(null)
    val pendingJsonPreview: StateFlow<Pair<JsonImportPreview, String>?> = _pendingJsonPreview.asStateFlow()

    private val _smsStatus = MutableStateFlow(readSmsStatus())
    val smsStatus: StateFlow<SmsPermissionStatus> = _smsStatus.asStateFlow()

    private val _isInitialized = MutableStateFlow(false)
    val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    private val _pinLockoutUntilMs = MutableStateFlow(SmsLocalStore.getPinLockoutUntilMs(ctx))
    val pinLockoutUntilMs: StateFlow<Long> = _pinLockoutUntilMs.asStateFlow()

    private val _pinFailedAttempts = MutableStateFlow(SmsLocalStore.getPinFailedAttempts(ctx))
    val pinFailedAttempts: StateFlow<Int> = _pinFailedAttempts.asStateFlow()

    private var lastRootBackMs = 0L

    init {
        // Track Firebase Auth user state changes
        viewModelScope.launch {
            authManager.currentUser.collect { user ->
                if (user == null) {
                    cloudConflictUnresolved = false
                    autoCloudSyncJob?.cancel()
                }
                _cloudSyncState.update { current ->
                    current.copy(
                        isConfigured = authManager.isConfigured,
                        user = user,
                        errorMessage = if (user == null) null else current.errorMessage,
                        snapshots = if (user == null) emptyList() else current.snapshots,
                        pendingConflict = if (user == null) null else current.pendingConflict
                    )
                }
            }
        }

        // Debounced background auto-sync to Firestore whenever cloud-relevant local Room state changes
        viewModelScope.launch {
            repo.state.drop(1).collect { updatedState ->
                val cloudNormalized = updatedState.cloudComparable()
                if (suppressNextAutoCloudPush) {
                    suppressNextAutoCloudPush = false
                    lastCloudRelevantSnapshot = cloudNormalized
                    return@collect
                }
                if (cloudNormalized == lastCloudRelevantSnapshot) {
                    return@collect
                }
                lastCloudRelevantSnapshot = cloudNormalized
                val cs = _cloudSyncState.value
                val user = cs.user ?: return@collect
                if (!user.emailVerified) return@collect
                if (!cs.autoSyncEnabled || cs.pendingConflict != null || cloudConflictUnresolved || !_isInitialized.value) return@collect
                if (updatedState.accounts.isEmpty() && updatedState.mt.accounts.isEmpty()) return@collect
                autoCloudSyncJob?.cancel()
                autoCloudSyncJob = launch(Dispatchers.IO) {
                    delay(4000L)
                    if (!cloudConflictUnresolved && _cloudSyncState.value.pendingConflict == null) {
                        pushStateToCloudInternal(user, repo.state.value, label = "Auto Sync", silent = true)
                    }
                }
            }
        }

        viewModelScope.launch {
            val loaded = repo.ensureInitialized()
            val shouldLock = loaded.pin.isNotEmpty() || loaded.biometricLockEnabled
            _isLocked.value = shouldLock
            _isInitialized.value = true

            // Defer non-critical disk, SMS & Firebase startup checks so the first frame renders without I/O contention.
            launch(Dispatchers.IO) {
                delay(250L)
                SharedExportsCache.cleanupStaleExports(ctx)
                backupStorage.pruneAllAutoBackups()
                _backupEntries.value = backupStorage.listAllBackups()
                _backupStorageStatus.value = backupStorage.getStorageStatus()
                syncPendingSmsEvents(silent = true)
                checkScheduledAutoBackup(loaded)
                cloudRepo.runStartupConnectionTest()
                authManager.currentUser.value?.let { user ->
                    refreshCloudSnapshotsInternal(user)
                }
            }
        }
    }

    private fun NaqdiAppState.cloudComparable(): NaqdiAppState = copy(
        pin = "",
        biometricLockEnabled = false,
        biometricTimeoutSec = 0,
        lastBackup = 0L,
        lastBackupLocation = "",
        lastAutoBackup = 0L,
        lastAutoBackupLocation = ""
    )

    private fun readInitialCloudUiState(): CloudSyncUiState {
        val prefs = ctx.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
        return CloudSyncUiState(
            isConfigured = authManager.isConfigured,
            user = authManager.currentUser.value,
            autoSyncEnabled = prefs.getBoolean("cloud_auto_sync_enabled", true),
            lastCloudSyncAtMs = prefs.getLong("last_cloud_sync_at_ms", 0L)
        )
    }

    override fun onCleared() {
        authManager.cleanup()
        super.onCleared()
    }

    private fun readSmsStatus(): SmsPermissionStatus {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        } else true
        return SmsPermissionStatus(
            permissionGranted = granted,
            masterEnabled = SmsLocalStore.isMasterEnabled(ctx),
            disclosureAccepted = SmsLocalStore.isDisclosureAccepted(ctx),
            dismissedPatternCount = SmsLocalStore.getDismissedPatternCount(ctx)
        )
    }

    fun refreshSmsStatus() {
        _smsStatus.value = readSmsStatus()
    }

    fun selectTab(tab: NaqdiTab) {
        _selectedTab.value = tab
        if (tab != NaqdiTab.MORE) _moreSub.value = MoreSubScreen.HUB
        if (tab != NaqdiTab.ACCOUNTS) _inspectAccId.value = null
    }

    fun openMoreSub(sub: MoreSubScreen) {
        _selectedTab.value = NaqdiTab.MORE
        _moreSub.value = sub
        if (sub == MoreSubScreen.BACKUP_JSON) {
            viewModelScope.launch(Dispatchers.IO) {
                backupStorage.pruneAllAutoBackups()
                _backupEntries.value = backupStorage.listAllBackups()
                _backupStorageStatus.value = backupStorage.getStorageStatus()
                authManager.currentUser.value?.let { user ->
                    refreshCloudSnapshotsInternal(user)
                }
            }
        }
    }

    fun openAccountInspect(accountId: String?) {
        _inspectAccId.value = accountId
    }

    fun selectMonth(ym: String) {
        _selectedMonth.value = ym
    }

    fun showToast(msg: String) {
        _toastMsg.value = msg
    }

    fun clearToast() {
        _toastMsg.value = null
    }

    fun activeAccount(state: NaqdiAppState = appState.value): AccountModel? {
        val act = state.accounts.filter { !it.arch && !it.deleted }
        return act.firstOrNull { it.id == state.cur } ?: act.firstOrNull()
    }

    // -------------------------------------------------------------------------
    // Lock & Biometric
    // -------------------------------------------------------------------------

    fun onAppBackgroundTimeoutElapsed() {
        val s = appState.value
        if (s.biometricLockEnabled || s.pin.isNotEmpty()) {
            _isLocked.value = true
        }
    }

    suspend fun unlockWithPin(enteredPin: String): PinUnlockResult {
        val now = System.currentTimeMillis()
        val lockoutUntil = SmsLocalStore.getPinLockoutUntilMs(ctx)
        if (lockoutUntil > now) {
            _pinLockoutUntilMs.value = lockoutUntil
            val remSec = (((lockoutUntil - now) + 999L) / 1000L).toInt().coerceAtLeast(1)
            return PinUnlockResult.LockedOut(remSec)
        }
        val normalizedEntered = MiniCalcEvaluator.normalize(enteredPin).filter { it in '0'..'9' }
        val storedPin = appState.value.pin
        val matched = withContext(Dispatchers.Default) {
            storedPin.isNotEmpty() && PinSecurity.verifyPin(normalizedEntered, storedPin)
        }
        return if (matched) {
            SmsLocalStore.resetPinFailures(ctx)
            _pinFailedAttempts.value = 0
            _pinLockoutUntilMs.value = 0L
            _isLocked.value = false
            PinUnlockResult.Success
        } else {
            val (attempts, nextLockout) = SmsLocalStore.recordPinFailure(ctx, now)
            _pinFailedAttempts.value = attempts
            _pinLockoutUntilMs.value = nextLockout
            PinUnlockResult.WrongPin(attempts, nextLockout)
        }
    }

    fun requestBiometricUnlock() {
        _effects.tryEmit(PlatformEffect.AuthenticateBiometric("unlock"))
    }

    fun onBiometricResult(success: Boolean, purpose: String, messageAr: String) {
        if (purpose == "unlock") {
            if (success) {
                SmsLocalStore.resetPinFailures(ctx)
                _pinFailedAttempts.value = 0
                _pinLockoutUntilMs.value = 0L
                _isLocked.value = false
            } else if (messageAr.isNotBlank()) {
                showToast(messageAr)
            }
        } else if (purpose == "enable_verify") {
            viewModelScope.launch {
                repo.updateState { it.copy(biometricLockEnabled = success) }
                SmsLocalStore.setBiometricEnabled(ctx, success)
                showToast(
                    if (success) Strings.tr(appState.value.lang, "تم تفعيل قفل البصمة", "Biometric lock enabled")
                    else messageAr.ifBlank { Strings.tr(appState.value.lang, "لم يتم التفعيل", "Verification cancelled") }
                )
            }
        }
    }

    fun setPin(newPin: String, currentPin: String = "") {
        val clean = MiniCalcEvaluator.normalize(newPin).filter { it in '0'..'9' }.take(8)
        if (!PinSecurity.isValidPlainPin(clean)) {
            showToast(Strings.tr(appState.value.lang, "الكود يجب أن يكون 4 إلى 8 أرقام", "PIN must be 4 to 8 digits"))
            return
        }
        viewModelScope.launch {
            val existingPin = appState.value.pin
            if (existingPin.isNotEmpty()) {
                val cleanCur = MiniCalcEvaluator.normalize(currentPin).filter { it in '0'..'9' }
                val verified = withContext(Dispatchers.Default) {
                    PinSecurity.verifyPin(cleanCur, existingPin)
                }
                if (!verified) {
                    showToast(Strings.tr(appState.value.lang, "كود القفل الحالي غير صحيح", "Current PIN is incorrect"))
                    return@launch
                }
            }
            val hashed = withContext(Dispatchers.Default) { PinSecurity.hashPin(clean) }
            repo.updateState { it.copy(pin = hashed) }
            SmsLocalStore.setPinEnabled(ctx, true)
            SmsLocalStore.resetPinFailures(ctx)
            _pinFailedAttempts.value = 0
            _pinLockoutUntilMs.value = 0L
            showToast(Strings.tr(appState.value.lang, "تم حفظ كود القفل بشكل مشفّر", "PIN securely saved"))
        }
    }

    fun clearPin(currentPin: String = "") {
        viewModelScope.launch {
            val existingPin = appState.value.pin
            if (existingPin.isNotEmpty()) {
                val cleanCur = MiniCalcEvaluator.normalize(currentPin).filter { it in '0'..'9' }
                val verified = withContext(Dispatchers.Default) {
                    PinSecurity.verifyPin(cleanCur, existingPin)
                }
                if (!verified) {
                    showToast(Strings.tr(appState.value.lang, "أدخل كود القفل الحالي الصحيح أولاً", "Enter the correct current PIN first"))
                    return@launch
                }
            }
            repo.updateState { it.copy(pin = "") }
            SmsLocalStore.setPinEnabled(ctx, false)
            SmsLocalStore.resetPinFailures(ctx)
            _pinFailedAttempts.value = 0
            _pinLockoutUntilMs.value = 0L
            showToast(Strings.tr(appState.value.lang, "تم إلغاء كود القفل", "PIN removed"))
        }
    }

    fun toggleBiometricLock(enabled: Boolean) {
        if (!enabled) {
            SmsLocalStore.setBiometricEnabled(ctx, false)
            viewModelScope.launch {
                repo.updateState { it.copy(biometricLockEnabled = false) }
                showToast(Strings.tr(appState.value.lang, "تم إيقاف قفل البصمة", "Biometric lock disabled"))
            }
        } else {
            _effects.tryEmit(PlatformEffect.AuthenticateBiometric("enable_verify"))
        }
    }

    fun setBiometricTimeout(seconds: Int) {
        SmsLocalStore.setBiometricTimeoutSec(ctx, seconds)
        viewModelScope.launch {
            repo.updateState { it.copy(biometricTimeoutSec = seconds.coerceIn(0, 3600)) }
        }
    }

    // -------------------------------------------------------------------------
    // Preferences & Categories & Templates & Dashboard Config
    // -------------------------------------------------------------------------

    fun setThemeMode(mode: String) {
        val norm = when (mode) {
            THEME_MODE_LIGHT -> THEME_MODE_LIGHT
            THEME_MODE_DARK -> THEME_MODE_DARK
            else -> THEME_MODE_SYSTEM
        }
        viewModelScope.launch {
            val isSysDark = (ctx.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            val effectiveDark = when (norm) {
                THEME_MODE_DARK -> true
                THEME_MODE_LIGHT -> false
                else -> isSysDark
            }
            repo.updateState { it.copy(themeMode = norm, darkMode = effectiveDark) }
            _effects.emit(PlatformEffect.ThemeChanged(effectiveDark))
        }
    }

    fun cycleThemeMode() {
        val cur = appState.value.themeMode
        val next = when (cur) {
            THEME_MODE_SYSTEM -> THEME_MODE_LIGHT
            THEME_MODE_LIGHT -> THEME_MODE_DARK
            else -> THEME_MODE_SYSTEM
        }
        setThemeMode(next)
        val lang = appState.value.lang
        val msg = when (next) {
            THEME_MODE_LIGHT -> Strings.tr(lang, "المظهر: الوضع الفاتح", "Theme: Light Mode")
            THEME_MODE_DARK -> Strings.tr(lang, "المظهر: الوضع الليلي", "Theme: Dark Mode")
            else -> Strings.tr(lang, "المظهر: تلقائي (حسب النظام)", "Theme: System Auto")
        }
        showToast(msg)
    }

    fun toggleDarkMode(dark: Boolean) {
        setThemeMode(if (dark) THEME_MODE_DARK else THEME_MODE_LIGHT)
    }

    fun setLanguage(lang: String) {
        val norm = if (lang == "en") "en" else "ar"
        viewModelScope.launch {
            repo.updateState { it.copy(lang = norm) }
        }
    }

    fun toggleHideBalances() {
        viewModelScope.launch {
            repo.updateState { it.copy(hideBalances = !it.hideBalances) }
        }
    }

    fun switchAccount(accountId: String) {
        viewModelScope.launch {
            repo.updateState { it.copy(cur = accountId) }
        }
    }

    fun addCategory(kind: String, name: String, color: String) {
        val clean = name.trim().take(30)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repo.updateState { s ->
                val item = CategoryItem(clean, color)
                if (kind == "income") {
                    if (s.cats.income.any { it.name == clean }) s
                    else s.copy(cats = s.cats.copy(income = s.cats.income + item))
                } else {
                    if (s.cats.expense.any { it.name == clean }) s
                    else s.copy(cats = s.cats.copy(expense = s.cats.expense + item))
                }
            }
            showToast(Strings.tr(appState.value.lang, "تمت إضافة الفئة", "Category added"))
        }
    }

    fun renameCategory(kind: String, oldName: String, newName: String) {
        val clean = newName.trim().take(30)
        if (clean.isEmpty() || clean == oldName) return
        viewModelScope.launch {
            var renamed = false
            repo.updateState { s ->
                val isIncome = kind == "income"
                val existingList = if (isIncome) s.cats.income else s.cats.expense
                if (existingList.any { it.name.equals(clean, ignoreCase = true) }) {
                    return@updateState s
                }
                renamed = true
                val nextCats = if (isIncome) {
                    s.cats.copy(income = s.cats.income.map { if (it.name == oldName) it.copy(name = clean) else it })
                } else {
                    s.cats.copy(expense = s.cats.expense.map { if (it.name == oldName) it.copy(name = clean) else it })
                }
                val nextAccounts = s.accounts.map { a ->
                    val newTx = a.tx.map { t ->
                        val sameKind = if (isIncome) t.type == "income" else t.type != "income"
                        if (sameKind && t.cat == oldName) t.copy(cat = clean) else t
                    }
                    val newRec = a.rec.map { r ->
                        val sameKind = if (isIncome) r.type == "income" else r.type != "income"
                        if (sameKind && r.cat == oldName) r.copy(cat = clean) else r
                    }
                    val newLimits = if (!isIncome) a.limits.mapKeys { (k, _) -> if (k == oldName) clean else k } else a.limits
                    a.copy(tx = newTx, rec = newRec, limits = newLimits)
                }
                val nextTpl = s.tpl.map { tpl ->
                    val sameKind = if (isIncome) tpl.type == "income" else tpl.type != "income"
                    if (sameKind && tpl.cat == oldName) tpl.copy(cat = clean) else tpl
                }
                s.copy(cats = nextCats, accounts = nextAccounts, tpl = nextTpl)
            }
            if (renamed) {
                showToast(Strings.tr(appState.value.lang, "تم تعديل اسم الفئة", "Category renamed"))
            } else {
                showToast(Strings.tr(appState.value.lang, "يوجد فئة بنفس الاسم بالفعل", "A category with this name already exists"))
            }
        }
    }

    fun deleteCategory(kind: String, name: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                val isIncome = kind == "income"
                val fallbackCat = if (isIncome) "إيرادات أخرى" else "عام"
                val nextCats = if (isIncome) {
                    s.cats.copy(income = s.cats.income.filterNot { it.name == name })
                } else {
                    s.cats.copy(expense = s.cats.expense.filterNot { it.name == name })
                }
                val nextAccounts = s.accounts.map { a ->
                    a.copy(
                        tx = a.tx.map { t ->
                            val sameKind = if (isIncome) t.type == "income" else t.type != "income"
                            if (sameKind && t.cat == name) t.copy(cat = fallbackCat) else t
                        },
                        rec = a.rec.map { r ->
                            val sameKind = if (isIncome) r.type == "income" else r.type != "income"
                            if (sameKind && r.cat == name) r.copy(cat = fallbackCat) else r
                        },
                        limits = if (!isIncome) a.limits - name else a.limits
                    )
                }
                val nextTpl = s.tpl.map { tpl ->
                    val sameKind = if (isIncome) tpl.type == "income" else tpl.type != "income"
                    if (sameKind && tpl.cat == name) tpl.copy(cat = fallbackCat) else tpl
                }
                s.copy(cats = nextCats, accounts = nextAccounts, tpl = nextTpl)
            }
        }
    }

    fun restoreMissingDefaultCategories() {
        viewModelScope.launch {
            val next = repo.updateState { s ->
                val expNames = s.cats.expense.map { it.name }.toSet()
                val incNames = s.cats.income.map { it.name }.toSet()
                val missingExp = com.example.data.DEFAULT_EXPENSE_CATS.filter { it.name !in expNames }
                val missingInc = com.example.data.DEFAULT_INCOME_CATS.filter { it.name !in incNames }
                s.copy(
                    cats = com.example.data.CategorySet(
                        expense = s.cats.expense + missingExp,
                        income = s.cats.income + missingInc
                    )
                )
            }
            showToast(
                Strings.tr(
                    next.lang,
                    "تمت استعادة الفئات الافتراضية الناقصة مع الحفاظ على فئاتك",
                    "Missing default categories restored"
                )
            )
        }
    }

    private fun withSyncedLearnedTemplates(state: NaqdiAppState): NaqdiAppState {
        val synced = FinanceCalculator.syncLearnedTemplates(
            accounts = state.accounts,
            existingTemplates = state.tpl,
            dismissedAutoIds = repo.getDismissedAutoTemplateIds()
        )
        return if (synced == state.tpl) state else state.copy(tpl = synced)
    }

    fun addQuickTemplate(
        name: String,
        cat: String,
        amount: Double,
        type: String,
        accountId: String = "",
        icon: String = ""
    ) {
        val clean = name.trim().take(50)
        if (clean.isEmpty() || amount <= 0.0) return
        val normalizedType = if (type == "income") "income" else "expense"
        val cleanCat = cat.trim().ifEmpty {
            if (normalizedType == "income") "راتب" else "عام"
        }
        val cleanIcon = icon.trim().take(32)
        viewModelScope.launch {
            repo.updateState { s ->
                val validAccId = accountId.takeIf { id ->
                    id.isNotBlank() && s.accounts.any { it.id == id && !it.arch && !it.deleted }
                }.orEmpty()
                val tpl = QuickTemplate(
                    id = newUid("tpl_"),
                    name = clean,
                    cat = cleanCat,
                    amount = FinanceCalculator.round2(amount),
                    type = normalizedType,
                    accountId = validAccId,
                    icon = cleanIcon
                )
                s.copy(tpl = s.tpl + tpl)
            }
            showToast(Strings.tr(appState.value.lang, "تم حفظ القالب السريع", "Quick template saved"))
        }
    }

    fun applyQuickTemplate(tpl: QuickTemplate) {
        val roundedAmt = FinanceCalculator.round2(tpl.amount)
        if (roundedAmt <= 0.0) return
        viewModelScope.launch {
            var createdTxId = ""
            var targetAccId = ""
            var targetAccName = ""
            val nextState = repo.updateState { s ->
                val acc = s.accounts.firstOrNull {
                    it.id == tpl.accountId && !it.arch && !it.deleted
                } ?: activeAccount(s) ?: return@updateState s
                val txType = if (tpl.type == "income") "income" else "expense"
                val tx = TransactionModel(
                    id = newUid(),
                    type = txType,
                    cat = tpl.cat.ifBlank { if (txType == "income") "راتب" else "عام" },
                    amount = roundedAmt,
                    date = FinanceCalculator.todayIso(),
                    note = tpl.name,
                    createdAtMs = System.currentTimeMillis()
                )
                createdTxId = tx.id
                targetAccId = acc.id
                targetAccName = acc.name
                var working = s.copy(
                    accounts = s.accounts.map { a ->
                        if (a.id == acc.id) a.copy(tx = a.tx + tx) else a
                    }
                )
                working = SmsSyncEngine.syncMainTxAdded(working, acc.id, tx)
                withSyncedLearnedTemplates(working)
            }
            if (createdTxId.isNotEmpty() && targetAccId.isNotEmpty()) {
                _undoSnapshot.value = UndoSnapshot(
                    label = Strings.tr(
                        nextState.lang,
                        "تم تسجيل «${tpl.name}» في $targetAccName",
                        "Logged \"${tpl.name}\" in $targetAccName"
                    ),
                    action = UndoAction.RemoveTransaction(targetAccId, createdTxId)
                )
                maybeTriggerOnChangeAutoBackup(nextState)
            }
        }
    }

    fun deleteQuickTemplate(id: String) {
        viewModelScope.launch {
            repo.dismissAutoTemplateId(id)
            repo.updateState { s -> s.copy(tpl = s.tpl.filterNot { it.id == id }) }
        }
    }

    fun updateActiveAccountBudgetAndLimits(budget: Double, limits: Map<String, Double>) {
        val accId = activeAccount()?.id ?: return
        viewModelScope.launch {
            repo.updateState { s ->
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != accId) a else a.copy(
                        budget = FinanceCalculator.round2(maxOf(0.0, budget)),
                        limits = limits.filterValues { it > 0.0 }
                    )
                })
            }
            showToast(Strings.tr(appState.value.lang, "تم حفظ الميزانية والحدود", "Budget & limits saved"))
        }
    }

    fun toggleDashSectionVisibility(sectionId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                s.copy(dashConfig = s.dashConfig.map {
                    if (it.id == sectionId) it.copy(visible = !it.visible) else it
                })
            }
        }
    }

    fun moveDashSection(sectionId: String, direction: Int) {
        viewModelScope.launch {
            repo.updateState { s ->
                val list = s.dashConfig.toMutableList()
                val idx = list.indexOfFirst { it.id == sectionId }
                val target = idx + direction
                if (idx >= 0 && target in list.indices) {
                    val item = list.removeAt(idx)
                    list.add(target, item)
                }
                s.copy(dashConfig = list)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Transactions Sheet, Add, Edit, Split, Transfer, Undo
    // -------------------------------------------------------------------------

    fun openNewTransactionSheet(initialType: String = "expense") {
        if (activeAccount() == null) {
            showToast(Strings.tr(appState.value.lang, "أنشئ حساباً أولاً", "Create an account first"))
            selectTab(NaqdiTab.ACCOUNTS)
            return
        }
        _editingTx.value = null
        _txInitialMode.value = initialType
        _txSheetOpen.value = true
    }

    fun openEditTransactionSheet(tx: TransactionModel) {
        _editingTx.value = tx
        _txInitialMode.value = tx.type
        _txSheetOpen.value = true
    }

    fun closeTransactionSheet() {
        _txSheetOpen.value = false
        _editingTx.value = null
    }

    fun saveStandardOrTransferTransaction(
        editingId: String?,
        type: String,
        amount: Double,
        cat: String,
        dateIso: String,
        note: String,
        attachments: List<AttachmentModel>,
        transferScope: String,
        transferDir: String,
        targetAccId: String,
        externalParty: String,
        makeRecurring: Boolean,
        sourceAccountId: String? = null
    ) {
        val state = appState.value
        val curAcc = sourceAccountId?.let { sid ->
            state.accounts.firstOrNull { it.id == sid && !it.arch && !it.deleted }
        } ?: activeAccount(state) ?: return
        val roundedAmt = FinanceCalculator.round2(amount)
        if (roundedAmt <= 0.0) {
            showToast(Strings.tr(state.lang, "أدخل مبلغاً صحيحاً", "Enter a valid amount"))
            return
        }

        viewModelScope.launch {
            var alertMessage: String? = null
            var invalidInternalTarget = false
            val nextState = repo.updateState { s ->
                val acc = sourceAccountId?.let { sid ->
                    s.accounts.firstOrNull { it.id == sid && !it.arch && !it.deleted }
                } ?: activeAccount(s) ?: return@updateState s

                // Validate internal transfer target BEFORE mutating or deleting old transactions
                val targetOther = if (type == "transfer" && transferScope == "internal") {
                    workingAccountTarget(s, targetAccId, acc.id)
                } else null
                if (type == "transfer" && transferScope == "internal" && targetOther == null) {
                    invalidInternalTarget = true
                    return@updateState s
                }

                var working = s
                var preservedOldTx: TransactionModel? = null

                // If editing an existing transaction
                if (editingId != null) {
                    val oldTx = acc.tx.firstOrNull { it.id == editingId }
                    preservedOldTx = oldTx
                    if (oldTx != null) {
                        if (oldTx.transferId.isNotEmpty()) {
                            // Remove MoneyTracker sync entries for BOTH legs of the internal transfer
                            val allLegs = working.accounts.flatMap { a ->
                                a.tx.filter { it.transferId == oldTx.transferId }
                            }
                            for (leg in allLegs) {
                                working = SmsSyncEngine.syncMainTxRemoved(working, leg)
                            }
                            working = working.copy(
                                accounts = working.accounts.map { a ->
                                    a.copy(tx = a.tx.filterNot { it.transferId == oldTx.transferId })
                                }
                            )
                        } else {
                            working = SmsSyncEngine.syncMainTxRemoved(working, oldTx)
                            working = working.copy(
                                accounts = working.accounts.map { a ->
                                    if (a.id == acc.id) a.copy(tx = a.tx.filterNot { it.id == editingId }) else a
                                }
                            )
                        }
                    }
                }

                val effectiveCreatedAtMs = preservedOldTx?.createdAtMs?.takeIf { it > 0L } ?: System.currentTimeMillis()

                if (type == "transfer") {
                    if (transferScope == "internal") {
                        val other = targetOther!!
                        val tid = preservedOldTx?.transferId?.takeIf { it.isNotEmpty() } ?: newUid("tr_")
                        val isOut = transferDir != "in"
                        val outAcc = if (isOut) acc else other
                        val inAcc = if (isOut) other else acc
                        val outAttachments = attachments
                        // Clone attachment IDs with hydrated disk data for the second leg to avoid Room PK collisions & data loss
                        val inAttachments = cloneAttachmentsWithFreshIds(attachments)
                        val outTx = TransactionModel(
                            id = newUid(),
                            type = "transfer",
                            cat = cat.ifBlank { "تحويل" },
                            amount = roundedAmt,
                            date = dateIso,
                            note = note.ifBlank { "تحويل إلى ${inAcc.name}" },
                            createdAtMs = effectiveCreatedAtMs,
                            dir = "out",
                            transferScope = "internal",
                            transferId = tid,
                            toAcc = inAcc.id,
                            toAccId = inAcc.id,
                            toAccName = inAcc.name,
                            attachments = outAttachments
                        )
                        val inTx = TransactionModel(
                            id = newUid(),
                            type = "transfer",
                            cat = cat.ifBlank { "تحويل" },
                            amount = roundedAmt,
                            date = dateIso,
                            note = note.ifBlank { "تحويل من ${outAcc.name}" },
                            createdAtMs = effectiveCreatedAtMs,
                            dir = "in",
                            transferScope = "internal",
                            transferId = tid,
                            fromAcc = outAcc.id,
                            fromAccId = outAcc.id,
                            fromAccName = outAcc.name,
                            attachments = inAttachments
                        )
                        working = working.copy(
                            accounts = working.accounts.map { a ->
                                when (a.id) {
                                    outAcc.id -> a.copy(tx = a.tx + outTx)
                                    inAcc.id -> a.copy(tx = a.tx + inTx)
                                    else -> a
                                }
                            }
                        )
                        working = SmsSyncEngine.syncMainTxAdded(working, outAcc.id, outTx)
                        working = SmsSyncEngine.syncMainTxAdded(working, inAcc.id, inTx)
                    } else {
                        val dir = if (transferDir == "in") "in" else "out"
                        val reuseId = preservedOldTx?.takeIf { it.transferId.isEmpty() }?.id ?: newUid()
                        val tx = TransactionModel(
                            id = reuseId,
                            type = "transfer",
                            cat = cat.ifBlank { "تحويل" },
                            amount = roundedAmt,
                            date = dateIso,
                            note = note.ifBlank {
                                if (dir == "in") "تحويل وارد من $externalParty" else "تحويل صادر إلى $externalParty"
                            },
                            auto = preservedOldTx?.auto ?: 0,
                            createdAtMs = effectiveCreatedAtMs,
                            dir = dir,
                            transferScope = "external",
                            externalParty = externalParty.trim(),
                            toAccName = if (dir == "out") externalParty.trim() else "",
                            fromAccName = if (dir == "in") externalParty.trim() else "",
                            kind = preservedOldTx?.kind,
                            feeApplied = preservedOldTx?.feeApplied ?: 0.0,
                            feeTxId = preservedOldTx?.feeTxId ?: "",
                            smsFingerprint = preservedOldTx?.smsFingerprint ?: "",
                            smsSource = preservedOldTx?.smsSource ?: "",
                            attachments = attachments
                        )
                        working = working.copy(
                            accounts = working.accounts.map { a ->
                                if (a.id == acc.id) a.copy(tx = a.tx + tx) else a
                            }
                        )
                        working = SmsSyncEngine.syncMainTxAdded(working, acc.id, tx)
                    }
                } else {
                    val reuseId = preservedOldTx?.takeIf { it.transferId.isEmpty() }?.id ?: newUid()
                    val tx = TransactionModel(
                        id = reuseId,
                        type = type,
                        cat = cat.ifBlank { "عام" },
                        amount = roundedAmt,
                        date = dateIso,
                        note = note.trim(),
                        auto = preservedOldTx?.auto ?: 0,
                        createdAtMs = effectiveCreatedAtMs,
                        kind = preservedOldTx?.kind,
                        feeApplied = preservedOldTx?.feeApplied ?: 0.0,
                        feeTxId = preservedOldTx?.feeTxId ?: "",
                        splitGroupId = preservedOldTx?.splitGroupId ?: "",
                        splitTotal = preservedOldTx?.splitTotal,
                        smsFingerprint = preservedOldTx?.smsFingerprint ?: "",
                        smsSource = preservedOldTx?.smsSource ?: "",
                        attachments = attachments
                    )
                    val newRecs = if (makeRecurring && editingId == null) {
                        val dayOfMonth = dateIso.split("-").getOrNull(2)?.toIntOrNull()?.coerceIn(1, 31) ?: 1
                        acc.rec + RecurringRule(
                            id = newUid("rec_"),
                            type = type,
                            cat = cat.ifBlank { "عام" },
                            amount = roundedAmt,
                            day = dayOfMonth,
                            last = dateIso.take(7),
                            note = note.trim()
                        )
                    } else acc.rec

                    working = working.copy(
                        accounts = working.accounts.map { a ->
                            if (a.id == acc.id) a.copy(tx = a.tx + tx, rec = newRecs) else a
                        }
                    )
                    working = SmsSyncEngine.syncMainTxAdded(working, acc.id, tx)

                    if (type == "expense") {
                        val updatedAcc = working.accounts.firstOrNull { it.id == acc.id }
                        if (updatedAcc != null) {
                            alertMessage = FinanceCalculator.checkCategoryBudgetAlert(
                                updatedAcc, cat, dateIso, working.cats, working.lang
                            )
                        }
                    }
                    working = withSyncedLearnedTemplates(working)
                }
                working
            }

            if (invalidInternalTarget) {
                showToast(Strings.tr(nextState.lang, "اختر حساباً آخر صالحاً للتحويل الداخلي", "Select a valid target account for internal transfer"))
                return@launch
            }

            closeTransactionSheet()
            maybeTriggerOnChangeAutoBackup(nextState)
            showToast(
                alertMessage ?: Strings.tr(
                    nextState.lang,
                    if (editingId != null) "تم تحديث المعاملة" else "تم تسجيل المعاملة",
                    if (editingId != null) "Transaction updated" else "Transaction saved"
                )
            )
        }
    }

    private fun workingAccountTarget(s: NaqdiAppState, targetAccId: String, currentAccId: String): AccountModel? =
        s.accounts.firstOrNull { !it.arch && !it.deleted && it.id == targetAccId && it.id != currentAccId }

    private fun cloneAttachmentsWithFreshIds(attachments: List<AttachmentModel>): List<AttachmentModel> =
        attachments.map { att ->
            val resolved = att.data.ifEmpty { repo.resolveAttachmentData(att) }
            att.copy(id = newUid("att_"), data = resolved)
        }

    fun saveSplitTransaction(
        type: String,
        totalAmount: Double,
        dateIso: String,
        note: String,
        splits: List<SplitLineInput>,
        attachments: List<AttachmentModel>,
        sourceAccountId: String? = null
    ) {
        val state = appState.value
        val curAcc = sourceAccountId?.let { sid ->
            state.accounts.firstOrNull { it.id == sid && !it.arch && !it.deleted }
        } ?: activeAccount(state) ?: return
        if (splits.any { !it.amount.isFinite() || it.amount <= 0.0 }) {
            showToast(Strings.tr(state.lang, "كل جزء في التقسيم يجب أن يكون أكبر من صفر", "Each split line must be greater than zero"))
            return
        }
        val sum = splits.sumOf { it.amount }
        if (totalAmount <= 0.0 || splits.size < 2 || abs(sum - totalAmount) >= 0.01) {
            showToast(Strings.tr(state.lang, "تأكد أن مجموع الأجزاء يساوي المبلغ الكلي", "Split amounts must equal total"))
            return
        }
        viewModelScope.launch {
            val nextState = repo.updateState { s ->
                val acc = sourceAccountId?.let { sid ->
                    s.accounts.firstOrNull { it.id == sid && !it.arch && !it.deleted }
                } ?: activeAccount(s) ?: return@updateState s
                val groupId = newUid("sp_")
                val createdTxs = splits.mapIndexed { idx, sp ->
                    val mergedNote = listOfNotNull(
                        note.trim().takeIf { it.isNotEmpty() },
                        sp.note.trim().takeIf { it.isNotEmpty() }
                    ).joinToString(" — ")
                    // Give each split line unique attachment IDs so Room AttachmentMetaEntity PK never collides
                    val lineAttachments = if (idx == 0) attachments else cloneAttachmentsWithFreshIds(attachments)
                    TransactionModel(
                        id = newUid(),
                        type = type,
                        cat = sp.category.ifBlank { "عام" },
                        amount = FinanceCalculator.round2(sp.amount),
                        date = dateIso,
                        note = mergedNote,
                        createdAtMs = System.currentTimeMillis(),
                        splitGroupId = groupId,
                        splitTotal = FinanceCalculator.round2(totalAmount),
                        attachments = lineAttachments
                    )
                }
                var working = s.copy(
                    accounts = s.accounts.map { a ->
                        if (a.id == acc.id) a.copy(tx = a.tx + createdTxs) else a
                    }
                )
                for (tx in createdTxs) {
                    working = SmsSyncEngine.syncMainTxAdded(working, acc.id, tx)
                }
                withSyncedLearnedTemplates(working)
            }
            closeTransactionSheet()
            maybeTriggerOnChangeAutoBackup(nextState)
            showToast(Strings.tr(nextState.lang, "تم حفظ المعاملة المقسمة", "Split transaction saved"))
        }
    }

    fun deleteTransactionWithUndo(accountId: String, txId: String) {
        viewModelScope.launch {
            var removedPairs: List<Pair<String, TransactionModel>> = emptyList()
            var removedMtTxs: List<MtTransaction> = emptyList()
            val nextState = repo.updateState { s ->
                val acc = s.accounts.firstOrNull { it.id == accountId } ?: return@updateState s
                val target = acc.tx.firstOrNull { it.id == txId } ?: return@updateState s
                val legsToRemove = if (target.transferId.isNotEmpty()) {
                    s.accounts.flatMap { a ->
                        a.tx.filter { it.transferId == target.transferId }.map { a.id to it }
                    }
                } else {
                    listOf(accountId to target)
                }
                removedPairs = legsToRemove.map { (accId, tx) ->
                    if (tx.attachments.isEmpty()) {
                        accId to tx
                    } else {
                        accId to tx.copy(
                            attachments = tx.attachments.map { att ->
                                val resolved = repo.resolveAttachmentData(att)
                                if (resolved != att.data) att.copy(data = resolved) else att
                            }
                        )
                    }
                }
                val removedTxIds = legsToRemove.map { it.second.id }.toSet()
                val removedMtSyncIds = legsToRemove.mapNotNull { it.second.mtSyncId.takeIf(String::isNotEmpty) }.toSet()
                removedMtTxs = s.mt.tx.filter { it.id in removedMtSyncIds || it.mainTxId in removedTxIds }

                var working = s
                for ((_, leg) in legsToRemove) {
                    working = SmsSyncEngine.syncMainTxRemoved(working, leg)
                }
                if (target.transferId.isNotEmpty()) {
                    working = working.copy(
                        accounts = working.accounts.map { a ->
                            a.copy(tx = a.tx.filterNot { it.transferId == target.transferId })
                        }
                    )
                } else {
                    working = working.copy(
                        accounts = working.accounts.map { a ->
                            if (a.id == accountId) a.copy(tx = a.tx.filterNot { it.id == txId }) else a
                        }
                    )
                }
                working
            }
            if (removedPairs.isNotEmpty()) {
                _undoSnapshot.value = UndoSnapshot(
                    label = Strings.tr(nextState.lang, "تم حذف المعاملة", "Transaction deleted"),
                    action = UndoAction.RestoreTransactions(removedPairs, removedMtTxs)
                )
            }
            maybeTriggerOnChangeAutoBackup(nextState)
        }
    }

    fun deleteRecurringRule(accountId: String, ruleId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id == accountId) a.copy(rec = a.rec.filterNot { it.id == ruleId }) else a
                })
            }
            showToast(Strings.tr(appState.value.lang, "تم إيقاف التكرار الشهري", "Recurring rule stopped"))
        }
    }

    fun undoAutoAdjustment(accountId: String, adjId: String) {
        viewModelScope.launch {
            var removedAdj: com.example.data.AutoAdjustment? = null
            var hadActiveBaseline = false
            val next = repo.updateState { s ->
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != accountId) a else {
                        val target = a.autoAdjustments.firstOrNull { it.id == adjId }
                        if (target == null) a else {
                            removedAdj = target
                            hadActiveBaseline = a.reconciliationBaseline.isActive
                            val filtered = a.autoAdjustments.filterNot { it.id == adjId }
                            // Subtract target.delta from active baseline instead of blindly clobbering newer adjustments
                            val nextBaseline = if (a.reconciliationBaseline.isActive) {
                                a.reconciliationBaseline.copy(
                                    baselineAmount = FinanceCalculator.round2(
                                        a.reconciliationBaseline.baselineAmount - target.delta
                                    )
                                )
                            } else a.reconciliationBaseline
                            a.copy(autoAdjustments = filtered, reconciliationBaseline = nextBaseline)
                        }
                    }
                })
            }
            removedAdj?.let { adj ->
                _undoSnapshot.value = UndoSnapshot(
                    label = Strings.tr(next.lang, "تم التراجع عن التسوية التلقائية", "Auto-adjustment undone"),
                    action = UndoAction.RestoreAutoAdjustment(accountId, adj, hadActiveBaseline)
                )
            }
        }
    }

    fun performUndo() {
        val snap = _undoSnapshot.value ?: return
        _undoSnapshot.value = null
        viewModelScope.launch {
            repo.updateState { current ->
                when (val act = snap.action) {
                    is UndoAction.RestoreTransactions -> {
                        val byAcc = act.removedAccountTxs.groupBy({ it.first }, { it.second })
                        val restoredAccounts = current.accounts.map { a ->
                            val toAdd = byAcc[a.id] ?: return@map a
                            val existingIds = a.tx.map { it.id }.toSet()
                            val missing = toAdd.filterNot { it.id in existingIds }
                            if (missing.isEmpty()) a else a.copy(tx = a.tx + missing)
                        }
                        val existingMtIds = current.mt.tx.map { it.id }.toSet()
                        val missingMt = act.removedMtTxs.filterNot { it.id in existingMtIds }
                        current.copy(
                            accounts = restoredAccounts,
                            mt = if (missingMt.isEmpty()) current.mt else current.mt.copy(
                                tx = (missingMt + current.mt.tx).take(5000)
                            )
                        )
                    }
                    is UndoAction.RestoreAutoAdjustment -> {
                        current.copy(accounts = current.accounts.map { a ->
                            if (a.id != act.accountId) a else {
                                if (a.autoAdjustments.any { it.id == act.adjustment.id }) a else {
                                    val nextBaseline = if (act.hadActiveBaseline && a.reconciliationBaseline.isActive) {
                                        a.reconciliationBaseline.copy(
                                            baselineAmount = FinanceCalculator.round2(
                                                a.reconciliationBaseline.baselineAmount + act.adjustment.delta
                                            )
                                        )
                                    } else a.reconciliationBaseline
                                    a.copy(
                                        autoAdjustments = a.autoAdjustments + act.adjustment,
                                        reconciliationBaseline = nextBaseline
                                    )
                                }
                            }
                        })
                    }
                    is UndoAction.RestoreSoftDeletedAccount -> {
                        current.copy(accounts = current.accounts.map { a ->
                            if (a.id == act.accountId) a.copy(deleted = false, deletedAt = null) else a
                        })
                    }
                    is UndoAction.RemoveTransaction -> {
                        val acc = current.accounts.firstOrNull { it.id == act.accountId }
                        val target = acc?.tx?.firstOrNull { it.id == act.txId }
                        var working = current
                        if (target != null) {
                            working = SmsSyncEngine.syncMainTxRemoved(working, target)
                            working = working.copy(accounts = working.accounts.map { a ->
                                if (a.id == act.accountId) a.copy(tx = a.tx.filterNot { it.id == act.txId }) else a
                            })
                        }
                        working
                    }
                }
            }
            showToast(Strings.tr(appState.value.lang, "تم التراجع بنجاح", "Action undone"))
        }
    }

    fun dismissUndo() {
        _undoSnapshot.value = null
    }

    // -------------------------------------------------------------------------
    // Accounts & Reconcile
    // -------------------------------------------------------------------------

    fun createOrUpdateAccount(
        editingId: String?,
        name: String,
        accountType: String,
        bankId: String?,
        last4: String,
        smsSyncEnabled: Boolean,
        autoReconcile: Boolean,
        openingBalance: Double
    ) {
        val cleanName = SmsOriginValidator.sanitizeBankName(name).ifEmpty { "حساب" }
        val cleanLast4 = SmsParserEngine.normalizeDigitsAndText(last4).filter { it.isDigit() }.takeLast(4).let {
            if (it.length == 4) it else ""
        }
        viewModelScope.launch {
            val next = repo.updateState { s ->
                val isBank = accountType == "bank_wallet" && !bankId.isNullOrBlank()
                val bank = if (isBank) s.banks.firstOrNull { it.id == bankId } else null

                if (editingId != null) {
                    s.copy(accounts = s.accounts.map { a ->
                        if (a.id != editingId) a else {
                            if (isBank && bank != null) {
                                a.copy(
                                    name = cleanName,
                                    accountType = "bank_wallet",
                                    bankId = bank.id,
                                    institutionId = bank.id,
                                    senderId = bank.boundSenders.firstOrNull() ?: bank.name,
                                    last4 = cleanLast4,
                                    maskedIdentifier = cleanLast4,
                                    smsSyncEnabled = smsSyncEnabled,
                                    autoReconcile = autoReconcile
                                )
                            } else {
                                a.copy(
                                    name = cleanName,
                                    accountType = "manual",
                                    bankId = null,
                                    institutionId = null,
                                    senderId = null,
                                    last4 = "",
                                    maskedIdentifier = "",
                                    smsSyncEnabled = false,
                                    autoReconcile = false
                                )
                            }
                        }
                    })
                } else {
                    val newId = newUid("acc_")
                    val baseline = if (abs(openingBalance) >= 0.01) {
                        ReconciliationBaseline(
                            isActive = true,
                            baselineAmount = FinanceCalculator.round2(openingBalance),
                            effectiveBaselineTimestamp = System.currentTimeMillis(),
                            effectiveBaselineDate = FinanceCalculator.todayIso(),
                            source = "opening"
                        )
                    } else ReconciliationBaseline()
                    val newAcc = AccountModel(
                        id = newId,
                        name = cleanName,
                        accountType = if (isBank && bank != null) "bank_wallet" else "manual",
                        bankId = bank?.id,
                        institutionId = bank?.id,
                        senderId = bank?.boundSenders?.firstOrNull() ?: bank?.name,
                        last4 = if (isBank) cleanLast4 else "",
                        maskedIdentifier = if (isBank) cleanLast4 else "",
                        smsSyncEnabled = if (isBank) smsSyncEnabled else false,
                        autoReconcile = if (isBank) autoReconcile else false,
                        createdAt = System.currentTimeMillis(),
                        reconciliationBaseline = baseline
                    )
                    s.copy(
                        cur = newId,
                        accounts = s.accounts + newAcc,
                        balAccountOrder = s.balAccountOrder + newId
                    )
                }
            }
            maybeTriggerOnChangeAutoBackup(next)
            showToast(Strings.tr(next.lang, if (editingId != null) "تم تعديل الحساب" else "تم إنشاء الحساب", if (editingId != null) "Account updated" else "Account created"))
        }
    }

    fun reconcileManualAccountBalance(accountId: String, actualBalance: Double) {
        viewModelScope.launch {
            repo.updateState { s ->
                val acc = s.accounts.firstOrNull { it.id == accountId } ?: return@updateState s
                val rounded = FinanceCalculator.round2(actualBalance)
                val now = System.currentTimeMillis()
                val updated = acc.copy(
                    reconciliationBaseline = ReconciliationBaseline(
                        isActive = true,
                        baselineAmount = rounded,
                        effectiveBaselineTimestamp = now,
                        effectiveBaselineDate = FinanceCalculator.todayIso(),
                        source = "manual"
                    )
                )
                s.copy(accounts = s.accounts.map { if (it.id == accountId) updated else it })
            }
            showToast(Strings.tr(appState.value.lang, "تمت تسوية الرصيد بنجاح", "Balance reconciled"))
        }
    }

    fun archiveAccount(accountId: String, archived: Boolean) {
        viewModelScope.launch {
            repo.updateState { s ->
                s.copy(accounts = s.accounts.map {
                    if (it.id == accountId) it.copy(arch = archived) else it
                })
            }
        }
    }

    fun softDeleteAccount(accountId: String) {
        viewModelScope.launch {
            val next = repo.updateState { s ->
                s.copy(accounts = s.accounts.map {
                    if (it.id == accountId) it.copy(deleted = true, deletedAt = System.currentTimeMillis()) else it
                })
            }
            _undoSnapshot.value = UndoSnapshot(
                label = Strings.tr(next.lang, "تم نقل الحساب لسلة المحذوفات", "Moved to recycle bin"),
                action = UndoAction.RestoreSoftDeletedAccount(accountId)
            )
        }
    }

    fun restoreDeletedAccount(accountId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                s.copy(accounts = s.accounts.map {
                    if (it.id == accountId) it.copy(deleted = false, arch = false, deletedAt = null) else it
                })
            }
        }
    }

    fun permanentlyDeleteAccount(accountId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                s.copy(
                    accounts = s.accounts.filterNot { it.id == accountId },
                    balAccountOrder = s.balAccountOrder.filterNot { it == accountId },
                    mt = s.mt.copy(accounts = s.mt.accounts.map {
                        if (it.linkedAccId == accountId) it.copy(linkedAccId = null) else it
                    })
                )
            }
        }
    }

    fun moveAccountOrder(accountId: String, direction: Int) {
        viewModelScope.launch {
            repo.updateState { s ->
                val list = s.accounts.toMutableList()
                val idx = list.indexOfFirst { it.id == accountId }
                val target = idx + direction
                if (idx >= 0 && target in list.indices) {
                    val item = list.removeAt(idx)
                    list.add(target, item)
                }
                s.copy(accounts = list, balAccountOrder = list.map { it.id })
            }
        }
    }

    // -------------------------------------------------------------------------
    // Debts, Goals, Customers
    // -------------------------------------------------------------------------

    fun addOrEditDebt(
        editingId: String?,
        type: String,
        who: String,
        amount: Double,
        paid: Double,
        due: String,
        rem: Boolean,
        note: String
    ) {
        val cleanWho = who.trim().take(80)
        if (cleanWho.isEmpty() || amount <= 0.0) return
        viewModelScope.launch {
            var savedOk = false
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                savedOk = true
                val cleanAmt = FinanceCalculator.round2(amount)
                val cleanPaid = FinanceCalculator.round2(paid.coerceIn(0.0, cleanAmt))
                val isDone = cleanPaid >= cleanAmt
                val newDebt = DebtModel(
                    id = editingId ?: newUid("d_"),
                    type = type,
                    who = cleanWho,
                    amount = cleanAmt,
                    paid = cleanPaid,
                    due = due,
                    rem = rem,
                    note = note.trim(),
                    done = isDone
                )
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != acc.id) a else {
                        val updatedDebts = if (editingId != null) {
                            a.debts.map { if (it.id == editingId) newDebt else it }
                        } else a.debts + newDebt
                        a.copy(debts = updatedDebts)
                    }
                })
            }
            if (savedOk) {
                showToast(Strings.tr(appState.value.lang, "تم حفظ الدين", "Debt saved"))
            } else {
                showToast(Strings.tr(appState.value.lang, "أنشئ حساباً أولاً قبل إضافة دين", "Create an account first"))
            }
        }
    }

    fun payDebtInstallment(debtId: String, paymentAmount: Double) {
        if (paymentAmount <= 0.0) return
        viewModelScope.launch {
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != acc.id) a else a.copy(debts = a.debts.map { d ->
                        if (d.id != debtId) d else {
                            val newPaid = FinanceCalculator.round2((d.paid + paymentAmount).coerceAtMost(d.amount))
                            d.copy(paid = newPaid, done = newPaid >= d.amount)
                        }
                    })
                })
            }
        }
    }

    fun toggleDebtDone(debtId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != acc.id) a else a.copy(debts = a.debts.map { d ->
                        if (d.id != debtId) d else {
                            val nextDone = !d.done
                            val nextPaid = if (!nextDone && d.paid >= d.amount) 0.0 else d.paid
                            d.copy(done = nextDone, paid = nextPaid)
                        }
                    })
                })
            }
        }
    }

    fun deleteDebt(debtId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != acc.id) a else a.copy(debts = a.debts.filterNot { it.id == debtId })
                })
            }
            Reminders.cancel(ctx, FinanceCalculator.hs(debtId))
        }
    }

    fun addGoal(name: String, target: Double, saved: Double, deadline: String) {
        val clean = name.trim().take(80)
        if (clean.isEmpty() || target <= 0.0) return
        viewModelScope.launch {
            var savedOk = false
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                savedOk = true
                val g = SavingsGoal(
                    id = newUid("g_"),
                    name = clean,
                    target = FinanceCalculator.round2(target),
                    saved = FinanceCalculator.round2(saved.coerceAtLeast(0.0)),
                    deadline = deadline
                )
                s.copy(accounts = s.accounts.map { if (it.id == acc.id) it.copy(goals = it.goals + g) else it })
            }
            if (savedOk) {
                showToast(Strings.tr(appState.value.lang, "تم إضافة الهدف", "Goal added"))
            } else {
                showToast(Strings.tr(appState.value.lang, "أنشئ حساباً أولاً قبل إضافة هدف", "Create an account first"))
            }
        }
    }

    fun addGoalDeposit(goalId: String, deposit: Double) {
        if (deposit <= 0.0) return
        viewModelScope.launch {
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != acc.id) a else a.copy(goals = a.goals.map { g ->
                        if (g.id != goalId) g else g.copy(saved = FinanceCalculator.round2(g.saved + deposit))
                    })
                })
            }
        }
    }

    fun deleteGoal(goalId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != acc.id) a else a.copy(goals = a.goals.filterNot { it.id == goalId })
                })
            }
        }
    }

    fun addCustomer(name: String, phone: String) {
        val clean = name.trim().take(80)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            var savedOk = false
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                savedOk = true
                val c = CustomerModel(id = newUid("c_"), name = clean, phone = phone.trim().take(30))
                s.copy(accounts = s.accounts.map { if (it.id == acc.id) it.copy(cust = it.cust + c) else it })
            }
            if (savedOk) {
                showToast(Strings.tr(appState.value.lang, "تم إضافة العميل", "Customer added"))
            } else {
                showToast(Strings.tr(appState.value.lang, "أنشئ حساباً أولاً قبل إضافة عميل", "Create an account first"))
            }
        }
    }

    fun addCustomerEntry(customerId: String, type: String, amount: Double, date: String, note: String) {
        if (amount <= 0.0) return
        viewModelScope.launch {
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                val entry = CustomerEntry(
                    id = newUid("ce_"),
                    type = if (type == "for") "for" else "on",
                    amount = FinanceCalculator.round2(amount),
                    date = date.ifBlank { FinanceCalculator.todayIso() },
                    note = note.trim()
                )
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != acc.id) a else a.copy(cust = a.cust.map { c ->
                        if (c.id == customerId) c.copy(entries = listOf(entry) + c.entries) else c
                    })
                })
            }
        }
    }

    fun deleteCustomerEntry(customerId: String, entryId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != acc.id) a else a.copy(cust = a.cust.map { c ->
                        if (c.id == customerId) c.copy(entries = c.entries.filterNot { it.id == entryId }) else c
                    })
                })
            }
        }
    }

    fun deleteCustomer(customerId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                val acc = activeAccount(s) ?: return@updateState s
                s.copy(accounts = s.accounts.map { a ->
                    if (a.id != acc.id) a else a.copy(cust = a.cust.filterNot { it.id == customerId })
                })
            }
        }
    }

    // -------------------------------------------------------------------------
    // SMS Automation, Banks, MoneyTracker
    // -------------------------------------------------------------------------

    fun requestEnableSmsWithDisclosureAccepted() {
        SmsLocalStore.setMasterEnabled(ctx, enabled = true, disclosureAccepted = true)
        refreshSmsStatus()
        _effects.tryEmit(PlatformEffect.RequestSmsPermission)
    }

    fun setSmsMasterEnabled(enabled: Boolean) {
        SmsLocalStore.setMasterEnabled(ctx, enabled, disclosureAccepted = true)
        refreshSmsStatus()
    }

    suspend fun syncPendingSmsEventsNow(): SmsSyncEngine.SmsProcessingSummary {
        return withContext(Dispatchers.IO) {
            repo.ensureInitialized()
            val rawPending = SmsLocalStore.pullPendingEventsJson(ctx)
            if (rawPending == "[]" || rawPending.isBlank()) {
                return@withContext SmsSyncEngine.SmsProcessingSummary(appState.value, 0, 0)
            }
            var summary = SmsSyncEngine.SmsProcessingSummary(appState.value, 0, 0)
            repo.updateState { current ->
                val res = SmsSyncEngine.processPendingNativeEvents(ctx, current)
                summary = res
                res.nextState
            }
            summary
        }
    }

    fun syncPendingSmsEvents(silent: Boolean = false) {
        viewModelScope.launch {
            val result = syncPendingSmsEventsNow()
            if (result.autoAppliedCount > 0 || result.queuedReviewCount > 0) {
                val msg = buildString {
                    if (result.autoAppliedCount > 0) append("تم تسجيل ${result.autoAppliedCount} معاملة تلقائياً")
                    if (result.queuedReviewCount > 0) {
                        if (isNotEmpty()) append(" • ")
                        append("${result.queuedReviewCount} رسالة بانتظار المراجعة")
                    }
                }
                showToast(msg)
            } else if (!silent) {
                showToast(Strings.tr(appState.value.lang, "لا توجد رسائل جديدة", "No new financial SMS events"))
            }
        }
    }

    fun addOrUpdateBank(id: String?, name: String, sendersCsv: String, currency: String) {
        val cleanName = SmsOriginValidator.sanitizeBankName(name)
        if (cleanName.isEmpty()) return
        val senders = sendersCsv.split(",", "،")
            .map { it.trim().take(40) }
            .filter { it.isNotEmpty() && !SmsOriginValidator.isPersonalSubscriberNumber(it) }
            .distinct()
            .take(20)
        viewModelScope.launch {
            repo.updateState { s ->
                val existing = id?.let { targetId -> s.banks.firstOrNull { it.id == targetId } }
                if (existing != null) {
                    s.copy(banks = s.banks.map { b ->
                        if (b.id != existing.id) b else b.copy(
                            name = cleanName,
                            boundSenders = senders,
                            currency = currency.uppercase().take(6).ifEmpty { "EGP" }
                        )
                    })
                } else {
                    val newId = SmsOriginValidator.sanitizeBankId("BANK_${cleanName.uppercase()}")
                    val rec = SmsOriginValidator.BankRecord(
                        id = newId,
                        name = cleanName,
                        builtIn = false,
                        boundSenders = senders,
                        trusted = false,
                        confirmedCount = 0,
                        currency = currency.uppercase().take(6).ifEmpty { "EGP" },
                        createdAt = System.currentTimeMillis()
                    )
                    s.copy(banks = (s.banks + rec).take(100))
                }
            }
            showToast(Strings.tr(appState.value.lang, "تم حفظ البنك", "Bank saved"))
        }
    }

    fun deleteCustomBank(bankId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                s.copy(banks = s.banks.filterNot { it.id == bankId && !it.builtIn })
            }
        }
    }

    fun addBankFromPreset(preset: SmsOriginValidator.BankPreset) {
        viewModelScope.launch {
            repo.updateState { s ->
                val displayName = if (s.lang == "en") preset.nameEn else preset.nameAr
                val existing = s.banks.firstOrNull { it.id.equals(preset.id, ignoreCase = true) }
                if (existing != null) {
                    val mergedSenders = (existing.boundSenders + preset.suggestedSenders).distinct().take(20)
                    s.copy(banks = s.banks.map { b ->
                        if (b.id == existing.id) b.copy(boundSenders = mergedSenders) else b
                    })
                } else {
                    val rec = SmsOriginValidator.BankRecord(
                        id = SmsOriginValidator.sanitizeBankId(preset.id),
                        name = displayName,
                        builtIn = false,
                        boundSenders = preset.suggestedSenders.take(20),
                        extraKeywords = SmsOriginValidator.ExtraKeywords(),
                        trusted = false,
                        confirmedCount = 0,
                        currency = preset.currency,
                        createdAt = System.currentTimeMillis()
                    )
                    s.copy(banks = (s.banks + rec).take(100))
                }
            }
            showToast(Strings.tr(appState.value.lang, "تمت إضافة البنك بنجاح", "Bank preset added"))
        }
    }

    fun getPendingSmsRawBody(eventId: String): String =
        SmsLocalStore.getPendingRawBody(ctx, eventId)

    fun approveSmsReviewItem(
        ev: SmsReviewItem,
        targetAccountId: String,
        bindSenderToBankId: String?,
        overrideType: String? = null,
        overrideAmount: Double? = null,
        overrideCategory: String? = null,
        overrideNote: String? = null
    ) {
        viewModelScope.launch {
            var applied = false
            val nextState = repo.updateState { s ->
                val resolvedAccId = when {
                    s.accounts.any { it.id == targetAccountId && !it.deleted } -> targetAccountId
                    targetAccountId.startsWith("mt_") -> {
                        val mtId = targetAccountId.removePrefix("mt_")
                        s.mt.accounts.firstOrNull { it.id == mtId }?.linkedAccId
                            ?.takeIf { lid -> s.accounts.any { it.id == lid && !it.deleted } }
                            ?: activeAccount(s)?.id
                    }
                    else -> activeAccount(s)?.id
                } ?: return@updateState s

                val prevTxCount = s.accounts.firstOrNull { it.id == resolvedAccId }?.tx?.size ?: 0
                val evWithBank = if (!bindSenderToBankId.isNullOrBlank()) {
                    ev.copy(institutionId = bindSenderToBankId)
                } else ev
                val afterMain = SmsSyncEngine.applyParsedSmsToMainAccount(
                    state = s,
                    accountId = resolvedAccId,
                    ev = evWithBank,
                    learnBank = true,
                    overrideType = overrideType?.takeIf { it.isNotBlank() },
                    overrideAmount = overrideAmount,
                    overrideCategory = overrideCategory?.takeIf { it.isNotBlank() },
                    overrideNote = overrideNote?.takeIf { it.isNotBlank() }
                )
                val newTxCount = afterMain.accounts.firstOrNull { it.id == resolvedAccId }?.tx?.size ?: 0
                if (newTxCount <= prevTxCount) {
                    return@updateState s
                }
                applied = true
                withSyncedLearnedTemplates(
                    afterMain.copy(
                        mt = afterMain.mt.copy(reviewQueue = afterMain.mt.reviewQueue.filterNot { it.id == ev.id })
                    )
                )
            }
            if (applied) {
                if (!bindSenderToBankId.isNullOrBlank() && ev.rawOriginatingAddress.isNotBlank()) {
                    val boundBank = nextState.banks.firstOrNull { it.id == bindSenderToBankId }
                    if (boundBank == null || boundBank.trusted || boundBank.builtIn) {
                        SmsLocalStore.approveSenderOrigin(ctx, ev.rawOriginatingAddress, bindSenderToBankId)
                    }
                }
                SmsLocalStore.ackAndPurgeEvent(ctx, ev.id)
                maybeTriggerOnChangeAutoBackup(nextState)
                showToast(Strings.tr(nextState.lang, "تم اعتماد الرسالة وتسجيل المعاملة", "SMS approved & saved"))
            } else {
                showToast(Strings.tr(appState.value.lang, "تعذر تسجيل الرسالة — تأكد من اختيار حساب ومبلغ صحيح", "Could not save SMS — verify account & amount"))
            }
        }
    }

    fun dismissSmsReviewItem(ev: SmsReviewItem, rejectSenderBinding: Boolean) {
        viewModelScope.launch {
            val targetId = ev.candidateAccountId ?: ev.candidateBankId ?: ev.institutionId ?: ""
            if (rejectSenderBinding && ev.rawOriginatingAddress.isNotBlank() && targetId.isNotBlank()) {
                SmsLocalStore.rejectSenderBinding(ctx, ev.rawOriginatingAddress, targetId)
            }
            // Read raw SMS body BEFORE purging so we can derive a privacy-preserving SHA-256 pattern signature
            val rawBody = withContext(Dispatchers.IO) {
                SmsLocalStore.getPendingRawBody(ctx, ev.id)
            }
            val primaryPattern = ev.patternSignature.ifBlank {
                if (rawBody.isNotBlank()) {
                    SmsParserEngine.computePatternSignature(ev.rawOriginatingAddress, rawBody)
                } else ""
            }
            val effectivePattern = primaryPattern.ifBlank {
                SmsParserEngine.computeFallbackPatternSignature(
                    rawOrigin = ev.rawOriginatingAddress,
                    txType = ev.txType,
                    kind = ev.kind,
                    reason = ev.reason,
                    summaryNoteAr = ev.summaryNoteAr
                )
            }
            val extraPurgeIds = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                SmsLocalStore.recordDismissedSms(
                    ctx = ctx,
                    fingerprint = ev.fingerprint,
                    patternSignature = effectivePattern,
                    senderOrigin = ev.rawOriginatingAddress
                )
                SmsLocalStore.ackAndPurgeEvent(ctx, ev.id)
            }
            repo.updateState { s ->
                val newRejected = if (rejectSenderBinding && ev.rawOriginatingAddress.isNotBlank() && targetId.isNotBlank()) {
                    (s.rejectedSenderBindings + "${ev.rawOriginatingAddress}|$targetId").distinct()
                } else s.rejectedSenderBindings
                fun matchesDismissed(item: SmsReviewItem): Boolean {
                    if (item.id == ev.id) return true
                    if (ev.fingerprint.isNotBlank() && item.fingerprint == ev.fingerprint) return true
                    if (effectivePattern.isNotBlank() && item.patternSignature.isNotBlank() && item.patternSignature == effectivePattern) return true
                    return false
                }
                s.smsReviewQueue.filter(::matchesDismissed).forEach { if (it.id != ev.id) extraPurgeIds.add(it.id) }
                s.mt.reviewQueue.filter(::matchesDismissed).forEach { if (it.id != ev.id) extraPurgeIds.add(it.id) }
                s.copy(
                    rejectedSenderBindings = newRejected,
                    smsReviewQueue = s.smsReviewQueue.filterNot(::matchesDismissed),
                    mt = s.mt.copy(reviewQueue = s.mt.reviewQueue.filterNot(::matchesDismissed))
                )
            }
            if (extraPurgeIds.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    extraPurgeIds.distinct().forEach { SmsLocalStore.ackAndPurgeEvent(ctx, it) }
                }
            }
            refreshSmsStatus()
            val lang = appState.value.lang
            showToast(
                if (rejectSenderBinding) {
                    Strings.tr(lang, "تم حظر المرسِل وتجاهل الرسالة", "Sender blocked & message ignored")
                } else {
                    Strings.tr(lang, "تم تجاهل الرسالة ولن يتكرر نفس النمط مستقبلاً", "Message ignored — this pattern won't ask again")
                }
            )
        }
    }

    fun resetDismissedSmsPatterns() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                SmsLocalStore.clearDismissedSmsPatterns(ctx)
            }
            refreshSmsStatus()
            showToast(
                Strings.tr(
                    appState.value.lang,
                    "تمت إعادة ضبط أنماط الرسائل المتجاهلة",
                    "Ignored SMS patterns reset"
                )
            )
        }
    }

    fun adoptMtBankBalance(mtAccId: String) {
        viewModelScope.launch {
            repo.updateState { SmsSyncEngine.mtAdoptBankBalance(it, mtAccId) }
            showToast(Strings.tr(appState.value.lang, "تم اعتماد رصيد البنك ومزامنته", "Bank balance adopted"))
        }
    }

    fun ignoreMtAlert(mtAccId: String, txId: String) {
        viewModelScope.launch {
            repo.updateState { s ->
                s.copy(mt = s.mt.copy(accounts = s.mt.accounts.map {
                    if (it.id == mtAccId) it.copy(ignoredAlertTxId = txId) else it
                }))
            }
        }
    }

    fun matchMtBalance(mtAccId: String, realBalance: Double) {
        viewModelScope.launch {
            repo.updateState { SmsSyncEngine.mtMatchBalance(it, mtAccId, realBalance) }
            showToast(Strings.tr(appState.value.lang, "تم ضبط ومطابقة الرصيد", "Balance matched"))
        }
    }

    fun migrateBankWalletsToMt() {
        viewModelScope.launch {
            val safetyName = "pre_v3_migration_${System.currentTimeMillis()}.json"
            withContext(Dispatchers.IO) {
                val preJson = JsonBackupCodec.toJson(appState.value, repo::readAttachmentDataById)
                backupStorage.saveBackup(safetyName, preJson, pruneAutoBackups = false)
            }
            var count = 0
            repo.updateState { s ->
                val (next, c) = SmsSyncEngine.migrateBankWalletsToMoneyTracker(s)
                count = c
                next
            }
            showToast(Strings.tr(appState.value.lang, "تم ترحيل وربط $count حساب بنكي", "Migrated $count bank accounts"))
        }
    }

    // -------------------------------------------------------------------------
    // JSON Backup & Restore (Dedicated Screen + Auto Backup)
    // -------------------------------------------------------------------------

    fun refreshBackupHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            _backupEntries.value = backupStorage.listAllBackups()
            _backupStorageStatus.value = backupStorage.getStorageStatus()
        }
    }

    fun pruneOldAutoBackupsNow() {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                val r = backupStorage.pruneAllAutoBackups(BackupStorageManager.MAX_AUTO_BACKUPS)
                _backupEntries.value = backupStorage.listAllBackups()
                _backupStorageStatus.value = backupStorage.getStorageStatus()
                r
            }
            val lang = appState.value.lang
            val maxKeep = BackupStorageManager.MAX_AUTO_BACKUPS
            val msg = when {
                res.deletedCount > 0 && res.undeletableExternalCount > 0 -> Strings.tr(
                    lang,
                    "تم حذف ${res.deletedCount} نسخة قديمة • توجد ${res.undeletableExternalCount} ملفات من إصدار سابق في Downloads يمكنك حذفها يدوياً",
                    "Deleted ${res.deletedCount} old auto-backups • ${res.undeletableExternalCount} legacy files in Downloads must be removed manually"
                )
                res.deletedCount > 0 -> Strings.tr(
                    lang,
                    "تم حذف ${res.deletedCount} نسخة تلقائية قديمة (المتبقي أحدث $maxKeep نسخ)",
                    "Deleted ${res.deletedCount} old auto-backups (keeping latest $maxKeep)"
                )
                res.undeletableExternalCount > 0 -> Strings.tr(
                    lang,
                    "توجد ${res.undeletableExternalCount} ملفات قديمة من إصدار سابق في مجلد Downloads لا يسمح أندرويد بحذفها تلقائياً — احذفها يدوياً من مدير الملفات",
                    "${res.undeletableExternalCount} legacy files in Downloads are owned by a previous install — remove them manually via Files"
                )
                else -> Strings.tr(
                    lang,
                    "النسخ التلقائية منظَّمة بالفعل (بحد أقصى $maxKeep نسخ)",
                    "Auto-backups are already tidy (max $maxKeep)"
                )
            }
            showToast(msg)
        }
    }

    fun setAutoBackupMode(mode: String) {
        viewModelScope.launch {
            repo.updateState { it.copy(autoBackupMode = mode) }
            showToast(Strings.tr(appState.value.lang, "تم تحديث جدول النسخ التلقائي", "Auto-backup schedule updated"))
        }
    }

    fun exportJsonToDeviceStorage() {
        viewModelScope.launch {
            val state = appState.value
            val fileName = "naqdi-backup-${FinanceCalculator.todayIso()}.json"
            val result = withContext(Dispatchers.IO) {
                val json = JsonBackupCodec.toJson(state, repo::readAttachmentDataById)
                backupStorage.saveBackup(fileName, json, pruneAutoBackups = false)
            }
            if (result.ok) {
                repo.updateState { it.copy(lastBackup = System.currentTimeMillis(), lastBackupLocation = result.locationLabel) }
                refreshBackupHistory()
                showToast(Strings.tr(state.lang, "تم حفظ النسخة الاحتياطية في ${result.locationLabel}", "Saved backup to ${result.locationLabel}"))
            } else {
                showToast(Strings.tr(state.lang, "تعذر حفظ النسخة الاحتياطية", "Failed to save backup"))
            }
        }
    }

    fun exportJsonSaveAs() {
        viewModelScope.launch {
            val json = withContext(Dispatchers.IO) {
                JsonBackupCodec.toJson(appState.value, repo::readAttachmentDataById)
            }
            val fileName = "naqdi-backup-${FinanceCalculator.todayIso()}.json"
            _effects.emit(PlatformEffect.LaunchCreateBackupDoc(fileName, json))
        }
    }

    fun shareJsonBackup(fileName: String = "naqdi-backup-${FinanceCalculator.todayIso()}.json") {
        viewModelScope.launch {
            val intent = withContext(Dispatchers.IO) {
                val json = JsonBackupCodec.toJson(appState.value, repo::readAttachmentDataById)
                backupStorage.createShareJsonIntent(fileName, json)
            }
            if (intent != null) {
                repo.updateState { it.copy(lastBackup = System.currentTimeMillis(), lastBackupLocation = "share") }
                _effects.emit(PlatformEffect.LaunchShareIntent(intent))
            }
        }
    }

    fun shareExistingBackupFile(entry: BackupEntryInfo) {
        viewModelScope.launch(Dispatchers.IO) {
            val content = backupStorage.readBackup(entry.name)
            if (content.isNotBlank()) {
                val intent = backupStorage.createShareJsonIntent(entry.name, content)
                if (intent != null) {
                    _effects.emit(PlatformEffect.LaunchShareIntent(intent))
                }
            }
        }
    }

    fun deleteBackupFile(entry: BackupEntryInfo) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = backupStorage.deleteBackup(entry.name)
            refreshBackupHistory()
            showToast(
                if (ok) Strings.tr(appState.value.lang, "تم حذف النسخة الاحتياطية", "Backup deleted")
                else Strings.tr(appState.value.lang, "تعذر حذف النسخة", "Could not delete backup")
            )
        }
    }

    fun requestPickSafBackupFolder() {
        _effects.tryEmit(PlatformEffect.LaunchPickBackupFolder)
    }

    fun onSafBackupFolderPicked(uri: Uri?, flags: Int) {
        if (uri == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val ok = backupStorage.persistSafFolderSelection(uri, flags)
            refreshBackupHistory()
            showToast(
                if (ok) Strings.tr(appState.value.lang, "تم اختيار مجلد النسخ الاحتياطي بنجاح", "Backup folder selected")
                else Strings.tr(appState.value.lang, "تعذر حفظ صلاحية المجلد", "Failed to save folder permission")
            )
        }
    }

    fun onCreateBackupDocResult(uri: Uri?, jsonContent: String?) {
        if (uri == null || jsonContent == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, name) = backupStorage.writeJsonToUri(uri, jsonContent)
            if (ok) {
                repo.updateState { it.copy(lastBackup = System.currentTimeMillis(), lastBackupLocation = name) }
                refreshBackupHistory()
                showToast(Strings.tr(appState.value.lang, "تم حفظ الملف: $name", "Saved file: $name"))
            } else {
                showToast(Strings.tr(appState.value.lang, "فشل حفظ الملف", "Save failed"))
            }
        }
    }

    fun requestPickJsonToRestore() {
        _effects.tryEmit(PlatformEffect.LaunchOpenJsonRestore)
    }

    fun previewBackupEntryForRestore(entry: BackupEntryInfo) {
        viewModelScope.launch(Dispatchers.IO) {
            val raw = backupStorage.readBackup(entry.name)
            previewRawJsonForRestore(raw, entry.name)
        }
    }

    fun onJsonUriPickedForRestore(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val raw = backupStorage.readTextFromContentUri(uri)
            val name = backupStorage.queryDisplayName(uri) ?: "backup.json"
            if (raw.isNullOrBlank()) {
                showToast(Strings.tr(appState.value.lang, "تعذر قراءة الملف المحدد", "Could not read selected file"))
            } else {
                previewRawJsonForRestore(raw, name)
            }
        }
    }

    fun previewRawJsonForRestore(rawJson: String, fileName: String) {
        val current = appState.value
        val result = JsonBackupCodec.parseAndSanitizeJson(
            rawJson = rawJson,
            currentDarkMode = current.darkMode,
            currentLang = current.lang,
            currentHideBalances = current.hideBalances
        )
        result.onSuccess { preview ->
            _pendingJsonPreview.value = preview to fileName
        }.onFailure { err ->
            showToast(err.message ?: Strings.tr(current.lang, "ملف JSON غير صالح", "Invalid JSON backup"))
        }
    }

    fun cancelJsonRestorePreview() {
        _pendingJsonPreview.value = null
    }

    fun confirmJsonRestore() {
        val preview = _pendingJsonPreview.value?.first ?: return
        _pendingJsonPreview.value = null
        viewModelScope.launch {
            repo.replaceStateFromBackup(preview.state)
            refreshBackupHistory()
            _isLocked.value = false
            showToast(
                Strings.tr(
                    appState.value.lang,
                    "تم استيراد ${preview.totalAccounts} حساب و ${preview.totalTransactions} معاملة بنجاح",
                    "Restored ${preview.totalAccounts} accounts & ${preview.totalTransactions} transactions"
                )
            )
        }
    }

    private fun checkScheduledAutoBackup(state: NaqdiAppState) {
        val mode = state.autoBackupMode
        if (mode != "daily" && mode != "weekly") return
        val thresholdMs = if (mode == "weekly") 7L * 86400_000L else 86400_000L
        if (System.currentTimeMillis() - state.lastAutoBackup >= thresholdMs && state.accounts.isNotEmpty()) {
            performAutoBackup(state)
        }
    }

    private fun maybeTriggerOnChangeAutoBackup(state: NaqdiAppState) {
        if (state.autoBackupMode == "on_change") {
            performAutoBackup(state)
        }
    }

    private fun performAutoBackup(state: NaqdiAppState) {
        viewModelScope.launch(Dispatchers.IO) {
            val json = JsonBackupCodec.toJson(state, repo::readAttachmentDataById)
            val stamp = FinanceCalculator.todayIso()
            val res = backupStorage.saveBackup("naqdi-autobackup-$stamp.json", json, pruneAutoBackups = true)
            if (res.ok) {
                repo.updateState {
                    it.copy(lastAutoBackup = System.currentTimeMillis(), lastAutoBackupLocation = res.locationLabel)
                }
                refreshBackupHistory()
            }
        }
    }

    fun clearAllDataWithSafetyBackup() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val preJson = JsonBackupCodec.toJson(appState.value, repo::readAttachmentDataById)
                backupStorage.saveBackup("naqdi-backup-pre-reset-${FinanceCalculator.todayIso()}.json", preJson, pruneAutoBackups = false)
            }
            repo.resetAllData()
            refreshBackupHistory()
            showToast(Strings.tr(appState.value.lang, "تم مسح جميع البيانات (وحفظ نسخة أمان)", "All data cleared (safety backup saved)"))
        }
    }

    // -------------------------------------------------------------------------
    // Exports (PDF, PNG, CSV, XLS) & Attachments & Voice & Back
    // -------------------------------------------------------------------------

    fun shareAccountPdf(fromDate: String? = null, toDate: String? = null) {
        val acc = activeAccount() ?: return
        val state = appState.value
        val (resolvedFrom, resolvedTo) = if (!fromDate.isNullOrBlank() && !toDate.isNullOrBlank()) {
            FinanceCalculator.normalizeDateRange(fromDate, toDate)
        } else {
            FinanceCalculator.defaultDateRangeForMonth(selectedMonth.value, acc)
        }
        viewModelScope.launch(Dispatchers.IO) {
            exportManager.shareAccountPdfByRange(acc, resolvedFrom, resolvedTo, state.lang, state.cats)?.let {
                _effects.emit(PlatformEffect.LaunchShareIntent(it))
            }
        }
    }

    fun shareDebtsPdf() {
        val acc = activeAccount() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            exportManager.shareDebtsPdf(acc, appState.value.lang)?.let {
                _effects.emit(PlatformEffect.LaunchShareIntent(it))
            }
        }
    }

    fun shareCustomerPdf(customer: CustomerModel) {
        val acc = activeAccount() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            exportManager.shareCustomerPdf(customer, acc.name, appState.value.lang)?.let {
                _effects.emit(PlatformEffect.LaunchShareIntent(it))
            }
        }
    }

    fun shareMonthlyReportPng(fromDate: String? = null, toDate: String? = null) {
        val acc = activeAccount() ?: return
        val state = appState.value
        val (resolvedFrom, resolvedTo) = if (!fromDate.isNullOrBlank() && !toDate.isNullOrBlank()) {
            FinanceCalculator.normalizeDateRange(fromDate, toDate)
        } else {
            FinanceCalculator.defaultDateRangeForMonth(selectedMonth.value, acc)
        }
        viewModelScope.launch(Dispatchers.IO) {
            exportManager.shareReportPngByRange(acc, resolvedFrom, resolvedTo, state.lang, state.cats)?.let {
                _effects.emit(PlatformEffect.LaunchShareIntent(it))
            }
        }
    }

    fun shareCsv(fromDate: String? = null, toDate: String? = null) {
        val acc = activeAccount() ?: return
        val (resolvedFrom, resolvedTo) = if (!fromDate.isNullOrBlank() && !toDate.isNullOrBlank()) {
            FinanceCalculator.normalizeDateRange(fromDate, toDate)
        } else {
            FinanceCalculator.defaultDateRangeForMonth(selectedMonth.value, acc)
        }
        viewModelScope.launch(Dispatchers.IO) {
            exportManager.shareCsvByRange(acc, resolvedFrom, resolvedTo, appState.value.lang)?.let {
                _effects.emit(PlatformEffect.LaunchShareIntent(it))
            }
        }
    }

    fun shareExcelXls(fromDate: String? = null, toDate: String? = null) {
        val acc = activeAccount() ?: return
        val (resolvedFrom, resolvedTo) = if (!fromDate.isNullOrBlank() && !toDate.isNullOrBlank()) {
            FinanceCalculator.normalizeDateRange(fromDate, toDate)
        } else {
            FinanceCalculator.defaultDateRangeForMonth(selectedMonth.value, acc)
        }
        viewModelScope.launch(Dispatchers.IO) {
            exportManager.shareExcelXlsByRange(acc, resolvedFrom, resolvedTo, appState.value.lang)?.let {
                _effects.emit(PlatformEffect.LaunchShareIntent(it))
            }
        }
    }

    fun requestImportCsv() {
        _effects.tryEmit(PlatformEffect.LaunchOpenCsvImport)
    }

    fun onCsvUriPicked(uri: Uri?) {
        if (uri == null) return
        val acc = activeAccount() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val raw = backupStorage.readTextFromContentUri(uri) ?: ""
            val rows = exportManager.parseCsvImport(raw)
            if (rows.isEmpty()) {
                showToast(Strings.tr(appState.value.lang, "لم يتم العثور على معاملات في ملف CSV", "No valid CSV rows found"))
                return@launch
            }
            val nextState = repo.updateState { s ->
                var working = s.copy(accounts = s.accounts.map { a ->
                    if (a.id == acc.id) a.copy(tx = a.tx + rows) else a
                })
                for (tx in rows) {
                    working = SmsSyncEngine.syncMainTxAdded(working, acc.id, tx)
                }
                withSyncedLearnedTemplates(working)
            }
            maybeTriggerOnChangeAutoBackup(nextState)
            showToast(Strings.tr(nextState.lang, "تم استيراد ${rows.size} معاملة من CSV", "Imported ${rows.size} CSV rows"))
        }
    }

    suspend fun loadAttachmentData(att: AttachmentModel): String = withContext(Dispatchers.IO) {
        repo.resolveAttachmentData(att)
    }

    fun shareAttachment(att: AttachmentModel) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val resolvedData = repo.resolveAttachmentData(att)
                if (resolvedData.isBlank()) {
                    showToast(Strings.tr(appState.value.lang, "تعذر قراءة المرفق", "Could not read attachment"))
                    return@launch
                }
                val clean = if (resolvedData.contains(",")) resolvedData.substringAfter(",") else resolvedData
                val bytes = Base64.decode(clean, Base64.DEFAULT)
                val f = java.io.File(SharedExportsCache.getDir(ctx), att.name.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").ifEmpty { "attachment" })
                f.writeBytes(bytes)
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fp", f)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = att.mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                _effects.emit(PlatformEffect.LaunchShareIntent(intent))
            } catch (_: Exception) {
                showToast(Strings.tr(appState.value.lang, "تعذر مشاركة المرفق", "Failed to share attachment"))
            }
        }
    }

    suspend fun readUriAsAttachment(uri: Uri): AttachmentModel? {
        val result = withContext(Dispatchers.IO) {
            val name = backupStorage.queryDisplayName(uri)
            AttachmentCodec.encodeUriToAttachment(ctx, uri, name)
        }
        if (result == null) {
            showToast(
                Strings.tr(
                    appState.value.lang,
                    "تعذر إرفاق الملف (الحد الأقصى 8 ميجابايت للصور وملفات PDF)",
                    "Could not attach file (max 8 MB image or PDF)"
                )
            )
        }
        return result
    }

    fun launchVoiceInput() {
        _effects.tryEmit(PlatformEffect.LaunchVoiceInput)
    }

    fun onVoiceRecognized(text: String) {
        _voiceResultEvent.tryEmit(text)
    }

    fun handleShortcutMode(mode: String) {
        val norm = when (mode) {
            "income", "transfer" -> mode
            else -> "expense"
        }
        if (!_isLocked.value && activeAccount() != null) {
            openNewTransactionSheet(norm)
        }
    }

    fun handleBackPress(): Boolean {
        if (_isLocked.value) {
            val now = System.currentTimeMillis()
            if (now - lastRootBackMs < 2200L) {
                _effects.tryEmit(PlatformEffect.FinishActivity)
                return true
            }
            lastRootBackMs = now
            showToast(Strings.tr(appState.value.lang, "اضغط رجوع مرة أخرى للخروج", "Press back again to exit"))
            return true
        }
        if (_pendingJsonPreview.value != null) {
            _pendingJsonPreview.value = null
            return true
        }
        if (_txSheetOpen.value) {
            closeTransactionSheet()
            return true
        }
        if (_inspectAccId.value != null) {
            _inspectAccId.value = null
            return true
        }
        if (_selectedTab.value == NaqdiTab.MORE && _moreSub.value != MoreSubScreen.HUB) {
            _moreSub.value = MoreSubScreen.HUB
            return true
        }
        if (_selectedTab.value != NaqdiTab.HOME) {
            _selectedTab.value = NaqdiTab.HOME
            return true
        }
        val now = System.currentTimeMillis()
        if (now - lastRootBackMs < 2200L) {
            _effects.tryEmit(PlatformEffect.FinishActivity)
            return true
        }
        lastRootBackMs = now
        showToast(Strings.tr(appState.value.lang, "اضغط رجوع مرة أخرى للخروج", "Press back again to exit"))
        return true
    }

    // -------------------------------------------------------------------------
    // Firebase Auth & Cloud Firestore Sync
    // -------------------------------------------------------------------------

    fun signInWithGoogle(activityContext: Context, onFinished: () -> Unit = {}) {
        viewModelScope.launch {
            _cloudSyncState.update { it.copy(status = CloudSyncStatus.SIGNING_IN, errorMessage = null) }
            try {
                when (val outcome = authManager.signInWithGoogle(activityContext)) {
                    is GoogleSignInOutcome.Success -> {
                        val user = outcome.user
                        _cloudSyncState.update {
                            it.copy(
                                user = user,
                                status = CloudSyncStatus.SYNCING,
                                errorMessage = null
                            )
                        }
                        showToast(
                            Strings.tr(
                                appState.value.lang,
                                "تم تسجيل الدخول بحساب ${user.email.ifBlank { user.displayName }}",
                                "Signed in as ${user.email.ifBlank { user.displayName }}"
                            )
                        )
                        handlePostSignInSyncCheck(user)
                    }
                    GoogleSignInOutcome.Cancelled -> {
                        _cloudSyncState.update { it.copy(status = CloudSyncStatus.IDLE) }
                    }
                    is GoogleSignInOutcome.Error -> {
                        val msg = Strings.tr(appState.value.lang, outcome.messageAr, outcome.messageEn)
                        _cloudSyncState.update { it.copy(status = CloudSyncStatus.ERROR, errorMessage = msg) }
                        showToast(msg)
                    }
                }
            } finally {
                onFinished()
            }
        }
    }

    private suspend fun handlePostSignInSyncCheck(user: CloudUserProfile) {
        if (!user.emailVerified) {
            val msg = Strings.tr(
                appState.value.lang,
                "يرجى تفعيل البريد الإلكتروني لحساب Google قبل استخدام المزامنة السحابية.",
                "Please verify your Google account email before using cloud sync."
            )
            _cloudSyncState.update { it.copy(status = CloudSyncStatus.ERROR, errorMessage = msg) }
            showToast(msg)
            return
        }
        try {
            val summary = cloudRepo.inspectCloudSummary(user)
            val local = appState.value
            val localAccCount = local.accounts.count { !it.deleted }
            val localTxCount = local.accounts.sumOf { it.tx.size }
            val localHasData = localAccCount > 0 || local.mt.accounts.isNotEmpty()

            when {
                summary.exists && !localHasData && summary.accountCount > 0 -> {
                    cloudConflictUnresolved = false
                    restoreFromCloudInternal(user, silent = false)
                }
                summary.exists && localHasData && summary.accountCount > 0 -> {
                    cloudConflictUnresolved = true
                    autoCloudSyncJob?.cancel()
                    _cloudSyncState.update {
                        it.copy(
                            status = CloudSyncStatus.IDLE,
                            lastCloudSyncAtMs = maxOf(it.lastCloudSyncAtMs, summary.lastSyncedAtMs),
                            pendingConflict = CloudConflictPrompt(
                                localAccountCount = maxOf(localAccCount, local.mt.accounts.size),
                                localTxCount = localTxCount + local.mt.tx.size,
                                cloudAccountCount = summary.accountCount,
                                cloudTxCount = summary.txCount,
                                cloudLastSyncedAtMs = summary.lastSyncedAtMs
                            )
                        )
                    }
                    refreshCloudSnapshotsInternal(user)
                }
                localHasData -> {
                    cloudConflictUnresolved = false
                    pushStateToCloudInternal(user, local, label = "Initial Sync", silent = false)
                }
                else -> {
                    cloudConflictUnresolved = false
                    _cloudSyncState.update { it.copy(status = CloudSyncStatus.SYNCED) }
                    refreshCloudSnapshotsInternal(user)
                }
            }
        } catch (e: Throwable) {
            val msg = formatCloudErrorMessage(e, appState.value.lang)
            _cloudSyncState.update { it.copy(status = CloudSyncStatus.ERROR, errorMessage = msg) }
            showToast(msg)
        }
    }

    fun resolveCloudConflict(action: String) {
        val user = _cloudSyncState.value.user ?: return
        cloudConflictUnresolved = false
        _cloudSyncState.update { it.copy(pendingConflict = null) }
        viewModelScope.launch {
            when (action) {
                "merge" -> mergeWithCloudInternal(user)
                "restore_cloud" -> restoreFromCloudInternal(user, silent = false)
                "push_local" -> pushStateToCloudInternal(user, appState.value, label = "Manual Upload", silent = false)
            }
        }
    }

    fun dismissCloudConflict() {
        // Keep auto-push paused until user explicitly chooses Merge, Restore, or Upload in Cloud Backup settings
        cloudConflictUnresolved = true
        autoCloudSyncJob?.cancel()
        _cloudSyncState.update { it.copy(pendingConflict = null) }
        showToast(
            Strings.tr(
                appState.value.lang,
                "تم إيقاف الرفع التلقائي مؤقتاً لحماية بيانات السحابة — اختر الدمج أو الاستعادة من النسخ السحابي",
                "Auto-upload paused to protect cloud data — choose Merge or Restore in Cloud Backup"
            )
        )
    }

    fun signOutFromCloud() {
        viewModelScope.launch {
            cloudConflictUnresolved = false
            autoCloudSyncJob?.cancel()
            authManager.signOut()
            _cloudSyncState.update {
                it.copy(
                    user = null,
                    status = CloudSyncStatus.IDLE,
                    errorMessage = null,
                    snapshots = emptyList(),
                    pendingConflict = null
                )
            }
            showToast(Strings.tr(appState.value.lang, "تم تسجيل الخروج من السحابة", "Signed out of cloud account"))
        }
    }

    fun toggleAutoCloudSync(enabled: Boolean) {
        ctx.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("cloud_auto_sync_enabled", enabled)
            .apply()
        _cloudSyncState.update { it.copy(autoSyncEnabled = enabled) }
        if (!enabled) {
            autoCloudSyncJob?.cancel()
        }
    }

    fun syncToCloudNow() {
        val user = _cloudSyncState.value.user
        if (user == null) {
            showToast(Strings.tr(appState.value.lang, "سجّل الدخول بحساب Google أولاً", "Sign in with Google first"))
            return
        }
        cloudConflictUnresolved = false
        viewModelScope.launch {
            pushStateToCloudInternal(user, appState.value, label = "Manual Backup", silent = false)
        }
    }

    fun restoreFromCloudNow() {
        val user = _cloudSyncState.value.user
        if (user == null) {
            showToast(Strings.tr(appState.value.lang, "سجّل الدخول بحساب Google أولاً", "Sign in with Google first"))
            return
        }
        cloudConflictUnresolved = false
        viewModelScope.launch {
            restoreFromCloudInternal(user, silent = false)
        }
    }

    fun mergeWithCloudNow() {
        val user = _cloudSyncState.value.user
        if (user == null) {
            showToast(Strings.tr(appState.value.lang, "سجّل الدخول بحساب Google أولاً", "Sign in with Google first"))
            return
        }
        cloudConflictUnresolved = false
        viewModelScope.launch {
            mergeWithCloudInternal(user)
        }
    }

    private suspend fun pushStateToCloudInternal(
        user: CloudUserProfile,
        state: NaqdiAppState,
        label: String,
        silent: Boolean
    ) {
        if (!user.emailVerified) {
            val msg = Strings.tr(state.lang, "يرجى تفعيل البريد الإلكتروني لحساب Google أولاً.", "Verify your Google account email first.")
            _cloudSyncState.update { it.copy(status = CloudSyncStatus.ERROR, errorMessage = msg) }
            if (!silent) showToast(msg)
            return
        }
        _cloudSyncState.update { it.copy(status = CloudSyncStatus.SYNCING, errorMessage = null) }
        try {
            val syncedAt = cloudRepo.pushStateToCloud(user, state, snapshotLabel = label)
            ctx.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
                .edit()
                .putLong("last_cloud_sync_at_ms", syncedAt)
                .apply()
            _cloudSyncState.update {
                it.copy(
                    status = CloudSyncStatus.SYNCED,
                    lastCloudSyncAtMs = syncedAt,
                    errorMessage = null
                )
            }
            refreshCloudSnapshotsInternal(user)
            if (!silent) {
                showToast(Strings.tr(state.lang, "تمت المزامنة السحابية بنجاح", "Synced to cloud successfully"))
            }
        } catch (e: Throwable) {
            val msg = formatCloudErrorMessage(e, state.lang)
            _cloudSyncState.update { it.copy(status = CloudSyncStatus.ERROR, errorMessage = msg) }
            if (!silent) showToast(msg)
        }
    }

    private suspend fun restoreFromCloudInternal(user: CloudUserProfile, silent: Boolean) {
        _cloudSyncState.update { it.copy(status = CloudSyncStatus.SYNCING, errorMessage = null) }
        try {
            val cloudState = cloudRepo.pullStateFromCloud(user)
            if (cloudState == null) {
                _cloudSyncState.update { it.copy(status = CloudSyncStatus.IDLE) }
                if (!silent) {
                    showToast(Strings.tr(appState.value.lang, "لا توجد نسخة سحابية محفوظة بعد", "No cloud backup found yet"))
                }
                return
            }
            suppressNextAutoCloudPush = true
            try {
                val restored = repo.replaceStateFromBackup(cloudState, preserveLocalAttachments = true)
                lastCloudRelevantSnapshot = restored.cloudComparable()
            } finally {
                suppressNextAutoCloudPush = false
            }
            val nowMs = System.currentTimeMillis()
            ctx.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
                .edit()
                .putLong("last_cloud_sync_at_ms", nowMs)
                .apply()
            _cloudSyncState.update {
                it.copy(
                    status = CloudSyncStatus.SYNCED,
                    lastCloudSyncAtMs = nowMs,
                    errorMessage = null
                )
            }
            refreshCloudSnapshotsInternal(user)
            if (!silent) {
                showToast(Strings.tr(appState.value.lang, "تمت استعادة البيانات من السحابة بنجاح", "Cloud backup restored successfully"))
            }
        } catch (e: Throwable) {
            val msg = formatCloudErrorMessage(e, appState.value.lang)
            _cloudSyncState.update { it.copy(status = CloudSyncStatus.ERROR, errorMessage = msg) }
            if (!silent) showToast(msg)
        }
    }

    private suspend fun mergeWithCloudInternal(user: CloudUserProfile) {
        _cloudSyncState.update { it.copy(status = CloudSyncStatus.SYNCING, errorMessage = null) }
        try {
            val cloudState = cloudRepo.pullStateFromCloud(user)
            if (cloudState == null) {
                pushStateToCloudInternal(user, appState.value, label = "Initial Upload", silent = false)
                return
            }
            val merged = FirestoreSyncMapper.mergeCloudAndLocal(appState.value, cloudState)
            suppressNextAutoCloudPush = true
            val persisted = try {
                val saved = repo.replaceStateFromBackup(merged, preserveLocalAttachments = true)
                lastCloudRelevantSnapshot = saved.cloudComparable()
                saved
            } finally {
                suppressNextAutoCloudPush = false
            }
            pushStateToCloudInternal(user, persisted, label = "Merged Sync", silent = true)
            showToast(Strings.tr(persisted.lang, "تم دمج البيانات المحلية والسحابية ومزامنتها", "Local and cloud data merged & synced"))
        } catch (e: Throwable) {
            val msg = formatCloudErrorMessage(e, appState.value.lang)
            _cloudSyncState.update { it.copy(status = CloudSyncStatus.ERROR, errorMessage = msg) }
            showToast(msg)
        }
    }

    private suspend fun refreshCloudSnapshotsInternal(user: CloudUserProfile) {
        try {
            val snaps = cloudRepo.listCloudSnapshots(user)
            _cloudSyncState.update { it.copy(snapshots = snaps) }
        } catch (_: Throwable) {
        }
    }

    private fun formatCloudErrorMessage(error: Throwable, lang: String): String {
        val raw = error.message.orEmpty()
        return when {
            raw.contains("Quota exceeded", ignoreCase = true) ->
                Strings.tr(lang, "تم تجاوز الحد اليومي المجاني لقاعدة البيانات السحابية. سيتجدد غداً.", "Daily free Firestore quota exceeded. It will reset tomorrow.")
            raw.contains("PERMISSION_DENIED", ignoreCase = true) ->
                Strings.tr(lang, "تأكد من تفعيل البريد الإلكتروني وصلاحيات الحساب في Firebase.", "Permission denied. Ensure your Google account email is verified.")
            raw.contains("UNAVAILABLE", ignoreCase = true) || raw.contains("offline", ignoreCase = true) ->
                Strings.tr(lang, "لا يوجد اتصال بالإنترنت حالياً. بياناتك محفوظة محلياً بأمان.", "Currently offline. Your data remains safely saved on this device.")
            else ->
                Strings.tr(lang, "تعذر إتمام المزامنة السحابية حالياً. حاول مرة أخرى.", "Could not complete cloud sync right now. Please try again.")
        }
    }
}
