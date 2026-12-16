package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.speech.RecognizerIntent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.data.AttachmentModel
import com.example.data.THEME_MODE_DARK
import com.example.data.THEME_MODE_LIGHT
import com.example.data.THEME_MODE_SYSTEM
import com.example.ui.MoreSubScreen
import com.example.ui.NaqdiTab
import com.example.ui.NaqdiViewModel
import com.example.ui.PlatformEffect
import com.example.ui.components.AttachmentViewerDialog
import com.example.ui.components.CloudConflictDialog
import com.example.ui.components.JsonRestorePreviewDialog
import com.example.ui.components.TransactionSheet
import com.example.ui.i18n.Strings
import com.example.ui.screens.AccountsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LockScreen
import com.example.ui.screens.MoreScreen
import com.example.ui.screens.TransactionsScreen
import com.example.ui.theme.LocalNaqdiPalette
import com.example.ui.theme.NaqdiTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val viewModel: NaqdiViewModel by viewModels()

    private var isWaitingForSystemResult = false
    private var lastBackgroundAtMs = 0L
    private var biometricCancellationSignal: CancellationSignal? = null
    private var pendingBiometricPurpose = "unlock"
    private var pendingSaveAsJsonContent: String? = null
    private var pendingShortcutMode by mutableStateOf<String?>(null)

    private val internalSmsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == SmsBroadcastReceiver.ACTION_INTERNAL_SMS_EVENT) {
                viewModel.syncPendingSmsEvents(silent = true)
            }
        }
    }

    private val reqNotificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        isWaitingForSystemResult = false
    }

    private val reqBiometricCredLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        isWaitingForSystemResult = false
        val ok = res.resultCode == RESULT_OK
        viewModel.onBiometricResult(ok, pendingBiometricPurpose, if (ok) "" else "تم إلغاء التحقق")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                isWaitingForSystemResult = true
                reqNotificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (SmsLocalStore.isAnyLockEnabled(this)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        val prefs = getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
        val savedThemeMode = prefs.getString("theme_mode", THEME_MODE_SYSTEM) ?: THEME_MODE_SYSTEM
        val osDarkNow = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val initialDark = when (savedThemeMode) {
            THEME_MODE_DARK -> true
            THEME_MODE_LIGHT -> false
            else -> osDarkNow
        }
        applyNativeThemeChrome(initialDark)

        extractShortcutIntent(intent)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                viewModel.handleBackPress()
            }
        })

        setContent {
            val initialized by viewModel.isInitialized.collectAsState()
            val state by viewModel.appState.collectAsState()
            val isLocked by viewModel.isLocked.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val effectiveDark = when (state.themeMode) {
                THEME_MODE_DARK -> true
                THEME_MODE_LIGHT -> false
                else -> systemDark
            }

            LaunchedEffect(effectiveDark) {
                applyNativeThemeChrome(effectiveDark)
            }

            val shouldSecureWindow = !initialized || isLocked || state.pin.isNotEmpty() || state.biometricLockEnabled || state.hideBalances
            LaunchedEffect(shouldSecureWindow) {
                if (shouldSecureWindow) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            LaunchedEffect(initialized, isLocked, pendingShortcutMode) {
                if (initialized && !isLocked && !pendingShortcutMode.isNullOrBlank()) {
                    val m = pendingShortcutMode!!
                    pendingShortcutMode = null
                    viewModel.handleShortcutMode(m)
                }
            }

            NaqdiTheme(darkTheme = effectiveDark, lang = state.lang) {
                if (!initialized) {
                    // Cold-start privacy gate: never flash financial screens before lock state resolves
                    val pal = LocalNaqdiPalette.current
                    Surface(modifier = Modifier.fillMaxSize(), color = pal.bg) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = pal.primary,
                                    modifier = Modifier.size(44.dp)
                                )
                                CircularProgressIndicator(color = pal.primary, strokeWidth = 3.dp)
                            }
                        }
                    }
                } else {
                    NaqdiRootContent(
                        viewModel = viewModel,
                        onMarkWaitingSystem = { isWaitingForSystemResult = true },
                        onClearWaitingSystem = { isWaitingForSystemResult = false },
                        onLaunchBiometric = { purpose -> authenticateBiometric(purpose) },
                        onThemeChanged = { dark -> applyNativeThemeChrome(dark) },
                        onFinishActivity = { finish() },
                        onStorePendingSaveAsJson = { json -> pendingSaveAsJsonContent = json },
                        onTakePendingSaveAsJson = {
                            val content = pendingSaveAsJsonContent
                            pendingSaveAsJsonContent = null
                            content
                        }
                    )
                }
            }
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onStart() {
        super.onStart()
        try {
            val filter = IntentFilter(SmsBroadcastReceiver.ACTION_INTERNAL_SMS_EVENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(internalSmsReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(internalSmsReceiver, filter)
            }
        } catch (_: Exception) {
        }
    }

    override fun onResume() {
        super.onResume()
        val wasWaiting = isWaitingForSystemResult
        isWaitingForSystemResult = false
        val bgAt = lastBackgroundAtMs
        lastBackgroundAtMs = 0L

        if (!wasWaiting && bgAt > 0L && SmsLocalStore.isAnyLockEnabled(this)) {
            val elapsedMs = System.currentTimeMillis() - bgAt
            val timeoutMs = SmsLocalStore.getBiometricTimeoutSec(this) * 1000L
            if (elapsedMs >= timeoutMs) {
                viewModel.onAppBackgroundTimeoutElapsed()
            }
        }
        viewModel.refreshSmsStatus()
        viewModel.syncPendingSmsEvents(silent = true)
    }

    override fun onStop() {
        try {
            unregisterReceiver(internalSmsReceiver)
        } catch (_: Exception) {
        }
        if (!isChangingConfigurations && !isWaitingForSystemResult) {
            lastBackgroundAtMs = System.currentTimeMillis()
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractShortcutIntent(intent)
    }

    @Suppress("DEPRECATION")
    private fun applyNativeThemeChrome(dark: Boolean) {
        try {
            val bgColor = if (dark) android.graphics.Color.parseColor("#0D1511") else android.graphics.Color.parseColor("#F5F8F6")
            window.statusBarColor = bgColor
            window.navigationBarColor = bgColor
            val ctrl = WindowCompat.getInsetsController(window, window.decorView)
            ctrl.isAppearanceLightStatusBars = !dark
            ctrl.isAppearanceLightNavigationBars = !dark
        } catch (_: Exception) {
        }
    }

    private fun extractShortcutIntent(i: Intent?) {
        if (i == null) return
        val mode = i.getStringExtra("shortcut_mode") ?: when (i.action) {
            "com.example.SHORTCUT_EXPENSE" -> "expense"
            "com.example.SHORTCUT_INCOME" -> "income"
            "com.example.SHORTCUT_TRANSFER" -> "transfer"
            else -> null
        }
        if (!mode.isNullOrBlank()) {
            pendingShortcutMode = mode
        }
    }

    @Suppress("DEPRECATION")
    private fun authenticateBiometric(purpose: String) {
        runOnUiThread {
            pendingBiometricPurpose = purpose
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                    val deviceSecure = km?.isDeviceSecure == true
                    val canAuth = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val bm = getSystemService(BiometricManager::class.java)
                        val r = bm?.canAuthenticate(
                            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                                BiometricManager.Authenticators.DEVICE_CREDENTIAL
                        )
                        r == BiometricManager.BIOMETRIC_SUCCESS || deviceSecure
                    } else true
                    if (!canAuth) {
                        viewModel.onBiometricResult(false, purpose, "البصمة أو قفل الشاشة غير متاح على هذا الجهاز")
                        return@runOnUiThread
                    }

                    biometricCancellationSignal?.cancel()
                    val sig = CancellationSignal()
                    biometricCancellationSignal = sig

                    val builder = BiometricPrompt.Builder(this)
                        .setTitle("نقدي — التحقق بالبصمة")
                        .setSubtitle(
                            if (purpose == "enable_verify") "أكد بصمتك لتفعيل قفل التطبيق"
                            else "استخدم البصمة لفتح التطبيق"
                        )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        builder.setAllowedAuthenticators(
                            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                                BiometricManager.Authenticators.DEVICE_CREDENTIAL
                        )
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        builder.setDeviceCredentialAllowed(true)
                    } else {
                        builder.setNegativeButton("إلغاء", mainExecutor) { _, _ ->
                            viewModel.onBiometricResult(false, purpose, "تم إلغاء التحقق")
                        }
                    }

                    builder.build().authenticate(sig, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                            super.onAuthenticationSucceeded(result)
                            viewModel.onBiometricResult(true, purpose, "")
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                            super.onAuthenticationError(errorCode, errString)
                            if (Build.VERSION.SDK_INT == Build.VERSION_CODES.P &&
                                deviceSecure &&
                                (errorCode == BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS ||
                                    errorCode == BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT ||
                                    errorCode == BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE)
                            ) {
                                val fallbackIntent = km?.createConfirmDeviceCredentialIntent(
                                    "نقدي — التحقق من الهوية",
                                    "تحقق من هويتك للمتابعة"
                                )
                                if (fallbackIntent != null) {
                                    isWaitingForSystemResult = true
                                    reqBiometricCredLauncher.launch(fallbackIntent)
                                    return
                                }
                            }
                            viewModel.onBiometricResult(false, purpose, errString?.toString() ?: "تعذر التحقق")
                        }
                    })
                } else {
                    val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                    val intent = km?.createConfirmDeviceCredentialIntent("نقدي — التحقق من الهوية", "تحقق من هويتك للمتابعة")
                    if (intent != null) {
                        isWaitingForSystemResult = true
                        reqBiometricCredLauncher.launch(intent)
                    } else {
                        viewModel.onBiometricResult(false, purpose, "قفل الجهاز غير متاح")
                    }
                }
            } catch (e: Exception) {
                viewModel.onBiometricResult(false, purpose, e.localizedMessage ?: "تعذر تشغيل البصمة")
            }
        }
    }
}

@Composable
private fun NaqdiRootContent(
    viewModel: NaqdiViewModel,
    onMarkWaitingSystem: () -> Unit,
    onClearWaitingSystem: () -> Unit,
    onLaunchBiometric: (String) -> Unit,
    onThemeChanged: (Boolean) -> Unit,
    onFinishActivity: () -> Unit,
    onStorePendingSaveAsJson: (String) -> Unit,
    onTakePendingSaveAsJson: () -> String?
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val pal = LocalNaqdiPalette.current

    val state by viewModel.appState.collectAsState()
    val selectedTab by viewModel.selectedTab.collectAsState()
    val moreSub by viewModel.moreSub.collectAsState()
    val inspectAccId by viewModel.inspectAccId.collectAsState()
    val selectedMonth by viewModel.selectedMonth.collectAsState()
    val isLocked by viewModel.isLocked.collectAsState()
    val pinLockoutUntilMs by viewModel.pinLockoutUntilMs.collectAsState()
    val toastMsg by viewModel.toastMsg.collectAsState()
    val undoSnapshot by viewModel.undoSnapshot.collectAsState()
    val txSheetOpen by viewModel.txSheetOpen.collectAsState()
    val editingTx by viewModel.editingTx.collectAsState()
    val txInitialMode by viewModel.txInitialMode.collectAsState()
    val backupEntries by viewModel.backupEntries.collectAsState()
    val backupStatus by viewModel.backupStorageStatus.collectAsState()
    val pendingJsonPreview by viewModel.pendingJsonPreview.collectAsState()
    val smsStatus by viewModel.smsStatus.collectAsState()
    val cloudSyncState by viewModel.cloudSyncState.collectAsState()

    var lightboxState by remember { mutableStateOf<Pair<List<AttachmentModel>, Int>?>(null) }

    // Activity Result Launchers
    val shareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        onClearWaitingSystem()
    }
    val openJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        onClearWaitingSystem()
        viewModel.onJsonUriPickedForRestore(uri)
    }
    val openCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        onClearWaitingSystem()
        viewModel.onCsvUriPicked(uri)
    }
    val createBackupDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        onClearWaitingSystem()
        viewModel.onCreateBackupDocResult(uri, onTakePendingSaveAsJson())
    }
    val pickSafFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        onClearWaitingSystem()
        val rwFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        viewModel.onSafBackupFolderPicked(uri, rwFlags)
    }
    val smsPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onClearWaitingSystem()
        if (granted) {
            SmsLocalStore.setMasterEnabled(context, enabled = true, disclosureAccepted = true)
            viewModel.refreshSmsStatus()
            viewModel.syncPendingSmsEvents(silent = false)
        } else {
            viewModel.refreshSmsStatus()
        }
    }
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        onClearWaitingSystem()
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            viewModel.onVoiceRecognized(spoken)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { eff ->
            when (eff) {
                is PlatformEffect.LaunchShareIntent -> {
                    onMarkWaitingSystem()
                    shareLauncher.launch(Intent.createChooser(eff.intent, "Naqdi"))
                }
                is PlatformEffect.LaunchCreateBackupDoc -> {
                    onMarkWaitingSystem()
                    onStorePendingSaveAsJson(eff.jsonContent)
                    createBackupDocLauncher.launch(eff.fileName)
                }
                PlatformEffect.LaunchOpenJsonRestore -> {
                    onMarkWaitingSystem()
                    openJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
                PlatformEffect.LaunchPickBackupFolder -> {
                    onMarkWaitingSystem()
                    pickSafFolderLauncher.launch(null)
                }
                PlatformEffect.LaunchOpenCsvImport -> {
                    onMarkWaitingSystem()
                    openCsvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*"))
                }
                PlatformEffect.LaunchVoiceInput -> {
                    try {
                        onMarkWaitingSystem()
                        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (state.lang == "en") "en-US" else "ar-EG")
                        }
                        voiceLauncher.launch(i)
                    } catch (_: Exception) {
                        onClearWaitingSystem()
                        viewModel.showToast(Strings.tr(state.lang, "الإدخال الصوتي غير مدعوم على هذا الجهاز", "Voice input not supported"))
                    }
                }
                PlatformEffect.RequestSmsPermission -> {
                    onMarkWaitingSystem()
                    smsPermLauncher.launch(Manifest.permission.RECEIVE_SMS)
                }
                is PlatformEffect.AuthenticateBiometric -> onLaunchBiometric(eff.purpose)
                is PlatformEffect.ThemeChanged -> onThemeChanged(eff.dark)
                is PlatformEffect.PrintHtml -> {}
                PlatformEffect.FinishActivity -> onFinishActivity()
            }
        }
    }

    // Auto-clear toast & undo banners
    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(3200L)
            viewModel.clearToast()
        }
    }
    LaunchedEffect(undoSnapshot) {
        if (undoSnapshot != null) {
            delay(5000L)
            viewModel.dismissUndo()
        }
    }

    val activeAccount = viewModel.activeAccount(state)
    val otherAccounts = remember(state.accounts, activeAccount?.id) {
        state.accounts.filter { !it.arch && !it.deleted && it.id != activeAccount?.id }
    }

    Box(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        if (isLocked) {
            LockScreen(
                lang = state.lang,
                hasPin = state.pin.isNotEmpty(),
                biometricEnabled = state.biometricLockEnabled,
                lockoutUntilMs = pinLockoutUntilMs,
                onUnlockPin = { entered -> viewModel.unlockWithPin(entered) },
                onRequestBiometric = { viewModel.requestBiometricUnlock() }
            )
            return@Box
        }

        Scaffold(
            containerColor = pal.bg,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            floatingActionButton = {
                val showFab = selectedTab == NaqdiTab.HOME || selectedTab == NaqdiTab.TRANSACTIONS
                if (showFab && activeAccount != null) {
                    FloatingActionButton(
                        onClick = { viewModel.openNewTransactionSheet("expense") },
                        containerColor = pal.primary,
                        contentColor = Color.White,
                        shape = CircleShape
                    ) {
                        Icon(Icons.Default.Add, contentDescription = Strings.newMovement(state.lang))
                    }
                }
            },
            bottomBar = {
                NavigationBar(
                    containerColor = pal.card,
                    tonalElevation = 2.dp
                ) {
                    val navItems = listOf(
                        Triple(NaqdiTab.HOME, Icons.Default.Home, Strings.navHome(state.lang)),
                        Triple(NaqdiTab.ACCOUNTS, Icons.Default.AccountBalance, Strings.navAccounts(state.lang)),
                        Triple(NaqdiTab.TRANSACTIONS, Icons.AutoMirrored.Filled.ReceiptLong, Strings.navTransactions(state.lang)),
                        Triple(NaqdiTab.MORE, Icons.Default.Menu, Strings.navMore(state.lang))
                    )
                    navItems.forEach { (tab, icon, label) ->
                        val selected = selectedTab == tab
                        NavigationBarItem(
                            selected = selected,
                            onClick = { viewModel.selectTab(tab) },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = pal.primary,
                                selectedTextColor = pal.primary,
                                indicatorColor = pal.primarySoft,
                                unselectedIconColor = pal.muted,
                                unselectedTextColor = pal.muted
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                when (selectedTab) {
                    NaqdiTab.HOME -> HomeScreen(
                        state = state,
                        activeAccount = activeAccount,
                        selectedMonth = selectedMonth,
                        onSelectAccount = viewModel::switchAccount,
                        onSelectMonth = viewModel::selectMonth,
                        onToggleHideBalances = viewModel::toggleHideBalances,
                        onCycleThemeMode = viewModel::cycleThemeMode,
                        onSyncSmsNow = { viewModel.syncPendingSmsEvents(silent = false) },
                        onOpenNewTx = { viewModel.openNewTransactionSheet("expense") },
                        onEditTx = viewModel::openEditTransactionSheet,
                        onViewAttachments = { list, idx -> lightboxState = list to idx },
                        onReconcile = viewModel::reconcileManualAccountBalance,
                        onCreateFirstAccount = { viewModel.selectTab(NaqdiTab.ACCOUNTS) },
                        onOpenJsonBackup = { viewModel.openMoreSub(MoreSubScreen.BACKUP_JSON) },
                        onOpenAccountsTab = { viewModel.selectTab(NaqdiTab.ACCOUNTS) },
                        onOpenTransactionsTab = { viewModel.selectTab(NaqdiTab.TRANSACTIONS) },
                        onOpenMonthTransactions = { ym ->
                            viewModel.selectMonth(ym)
                            viewModel.selectTab(NaqdiTab.TRANSACTIONS)
                        },
                        onOpenDebts = { viewModel.openMoreSub(MoreSubScreen.DEBTS) },
                        onOpenGoals = { viewModel.openMoreSub(MoreSubScreen.GOALS) }
                    )

                    NaqdiTab.ACCOUNTS -> AccountsScreen(
                        state = state,
                        inspectAccId = inspectAccId,
                        smsStatus = smsStatus,
                        onOpenInspect = viewModel::openAccountInspect,
                        onSelectAccount = viewModel::switchAccount,
                        onSaveAccount = viewModel::createOrUpdateAccount,
                        onReconcileAccount = viewModel::reconcileManualAccountBalance,
                        onArchiveAccount = viewModel::archiveAccount,
                        onSoftDeleteAccount = viewModel::softDeleteAccount,
                        onRestoreAccount = viewModel::restoreDeletedAccount,
                        onPermanentlyDeleteAccount = viewModel::permanentlyDeleteAccount,
                        onMoveAccount = viewModel::moveAccountOrder,
                        onRequestEnableSms = viewModel::requestEnableSmsWithDisclosureAccepted,
                        onSyncSmsNow = { viewModel.syncPendingSmsEvents(silent = false) },
                        onGetRawSmsBody = viewModel::getPendingSmsRawBody,
                        onApproveSmsReview = viewModel::approveSmsReviewItem,
                        onDismissSmsReview = viewModel::dismissSmsReviewItem,
                        onSaveBank = viewModel::addOrUpdateBank,
                        onDeleteBank = viewModel::deleteCustomBank,
                        onAddPresetBank = viewModel::addBankFromPreset,
                        onAdoptMtBankBalance = viewModel::adoptMtBankBalance,
                        onIgnoreMtAlert = viewModel::ignoreMtAlert,
                        onMatchMtBalance = viewModel::matchMtBalance,
                        onMigrateBankWallets = viewModel::migrateBankWalletsToMt,
                        onEditTx = viewModel::openEditTransactionSheet,
                        onViewAttachments = { list, idx -> lightboxState = list to idx }
                    )

                    NaqdiTab.TRANSACTIONS -> TransactionsScreen(
                        state = state,
                        activeAccount = activeAccount,
                        selectedMonth = selectedMonth,
                        onSelectAccount = viewModel::switchAccount,
                        onSelectMonth = viewModel::selectMonth,
                        onEditTx = viewModel::openEditTransactionSheet,
                        onDeleteTx = viewModel::deleteTransactionWithUndo,
                        onUndoAutoAdj = viewModel::undoAutoAdjustment,
                        onViewAttachments = { list, idx -> lightboxState = list to idx },
                        onApplyTemplate = viewModel::applyQuickTemplate,
                        onManageTemplates = { viewModel.openMoreSub(MoreSubScreen.SETTINGS) }
                    )

                    NaqdiTab.MORE -> MoreScreen(
                        state = state,
                        activeAccount = activeAccount,
                        selectedMonth = selectedMonth,
                        subScreen = moreSub,
                        backupStatus = backupStatus,
                        backups = backupEntries,
                        smsStatus = smsStatus,
                        cloudState = cloudSyncState,
                        onOpenSub = viewModel::openMoreSub,
                        onSignInGoogle = {
                            onMarkWaitingSystem()
                            viewModel.signInWithGoogle(context) { onClearWaitingSystem() }
                        },
                        onSignOutCloud = viewModel::signOutFromCloud,
                        onSyncCloudNow = viewModel::syncToCloudNow,
                        onRestoreCloudNow = viewModel::restoreFromCloudNow,
                        onMergeCloudNow = viewModel::mergeWithCloudNow,
                        onToggleAutoCloudSync = viewModel::toggleAutoCloudSync,
                        onAddOrEditDebt = viewModel::addOrEditDebt,
                        onPayDebtInstallment = viewModel::payDebtInstallment,
                        onToggleDebtDone = viewModel::toggleDebtDone,
                        onDeleteDebt = viewModel::deleteDebt,
                        onAddGoal = viewModel::addGoal,
                        onAddGoalDeposit = viewModel::addGoalDeposit,
                        onDeleteGoal = viewModel::deleteGoal,
                        onAddCustomer = viewModel::addCustomer,
                        onAddCustomerEntry = viewModel::addCustomerEntry,
                        onDeleteCustomerEntry = viewModel::deleteCustomerEntry,
                        onDeleteCustomer = viewModel::deleteCustomer,
                        onShareCustomerPdf = viewModel::shareCustomerPdf,
                        onShareAccountPdf = { f, t -> viewModel.shareAccountPdf(f, t) },
                        onShareDebtsPdf = viewModel::shareDebtsPdf,
                        onShareMonthlyPng = { f, t -> viewModel.shareMonthlyReportPng(f, t) },
                        onShareCsv = { f, t -> viewModel.shareCsv(f, t) },
                        onImportCsv = viewModel::requestImportCsv,
                        onShareExcelXls = { f, t -> viewModel.shareExcelXls(f, t) },
                        onExportBackupDevice = viewModel::exportJsonToDeviceStorage,
                        onExportBackupSaveAs = viewModel::exportJsonSaveAs,
                        onShareJsonBackup = { viewModel.shareJsonBackup() },
                        onImportJsonBackup = viewModel::requestPickJsonToRestore,
                        onPickSafFolder = viewModel::requestPickSafBackupFolder,
                        onSetAutoBackupMode = viewModel::setAutoBackupMode,
                        onPruneOldAutoBackups = viewModel::pruneOldAutoBackupsNow,
                        onRefreshBackups = viewModel::refreshBackupHistory,
                        onRestoreBackupEntry = viewModel::previewBackupEntryForRestore,
                        onShareBackupEntry = viewModel::shareExistingBackupFile,
                        onDeleteBackupEntry = viewModel::deleteBackupFile,
                        onSetThemeMode = viewModel::setThemeMode,
                        onSetLang = viewModel::setLanguage,
                        onAddCategory = viewModel::addCategory,
                        onRenameCategory = viewModel::renameCategory,
                        onDeleteCategory = viewModel::deleteCategory,
                        onRestoreDefaultCategories = viewModel::restoreMissingDefaultCategories,
                        onAddTemplate = viewModel::addQuickTemplate,
                        onDeleteTemplate = viewModel::deleteQuickTemplate,
                        onUpdateBudgetAndLimits = viewModel::updateActiveAccountBudgetAndLimits,
                        onDeleteRecurringRule = viewModel::deleteRecurringRule,
                        onToggleDashSection = viewModel::toggleDashSectionVisibility,
                        onMoveDashSection = viewModel::moveDashSection,
                        onSetPin = viewModel::setPin,
                        onClearPin = viewModel::clearPin,
                        onToggleBiometric = viewModel::toggleBiometricLock,
                        onSetBiometricTimeout = viewModel::setBiometricTimeout,
                        onRequestEnableSms = viewModel::requestEnableSmsWithDisclosureAccepted,
                        onSetSmsMasterEnabled = viewModel::setSmsMasterEnabled,
                        onResetDismissedSmsPatterns = viewModel::resetDismissedSmsPatterns,
                        onClearAllData = viewModel::clearAllDataWithSafetyBackup
                    )
                }
            }
        }

        // Transaction Bottom Sheet
        if (txSheetOpen && activeAccount != null) {
            TransactionSheet(
                lang = state.lang,
                initialMode = txInitialMode,
                editingTx = editingTx,
                activeAccount = activeAccount,
                otherAccounts = otherAccounts,
                categories = state.cats,
                templates = state.tpl,
                voiceResultFlow = viewModel.voiceResultEvent,
                onReadUriAsAttachment = viewModel::readUriAsAttachment,
                onLaunchingSystemPicker = onMarkWaitingSystem,
                onSystemPickerReturned = onClearWaitingSystem,
                onRequestVoice = viewModel::launchVoiceInput,
                onSaveStandard = viewModel::saveStandardOrTransferTransaction,
                onSaveSplit = viewModel::saveSplitTransaction,
                onDismiss = viewModel::closeTransactionSheet
            )
        }

        // Attachment Viewer Lightbox
        lightboxState?.let { (list, idx) ->
            AttachmentViewerDialog(
                attachments = list,
                initialIndex = idx,
                lang = state.lang,
                onLoadAttachmentData = viewModel::loadAttachmentData,
                onShare = viewModel::shareAttachment,
                onDismiss = { lightboxState = null }
            )
        }

        // JSON Import Preview Dialog
        pendingJsonPreview?.let { (preview, fileName) ->
            JsonRestorePreviewDialog(
                preview = preview,
                fileName = fileName,
                lang = state.lang,
                onConfirm = viewModel::confirmJsonRestore,
                onCancel = viewModel::cancelJsonRestorePreview
            )
        }

        // Cloud Sign-In Conflict Resolution Dialog
        cloudSyncState.pendingConflict?.let { conflict ->
            CloudConflictDialog(
                conflict = conflict,
                lang = state.lang,
                onMerge = { viewModel.resolveCloudConflict("merge") },
                onRestoreCloud = { viewModel.resolveCloudConflict("restore_cloud") },
                onPushLocal = { viewModel.resolveCloudConflict("push_local") },
                onDismiss = viewModel::dismissCloudConflict
            )
        }

        // Undo Banner above bottom navigation
        undoSnapshot?.let { snap ->
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 82.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = pal.text,
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(snap.label, color = pal.card, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = viewModel::performUndo) {
                        Text(Strings.undo(state.lang), color = Color(0xFF4CD99B), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Toast Overlay
        toastMsg?.let { msg ->
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp, start = 20.dp, end = 20.dp),
                shape = RoundedCornerShape(14.dp),
                color = pal.card,
                border = BorderStroke(1.5.dp, pal.primary),
                shadowElevation = 6.dp
            ) {
                Text(
                    text = msg,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    color = pal.text,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                )
            }
        }
    }
}
