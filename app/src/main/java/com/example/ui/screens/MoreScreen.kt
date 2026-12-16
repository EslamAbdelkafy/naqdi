package com.example.ui.screens

import android.app.DatePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.AccountModel
import com.example.data.CATEGORY_PALETTE
import com.example.data.CustomerModel
import com.example.data.DebtModel
import com.example.data.FinanceCalculator
import com.example.data.MiniCalcEvaluator
import com.example.data.TEMPLATE_ICON_CHOICES
import com.example.data.THEME_MODE_DARK
import com.example.data.THEME_MODE_LIGHT
import com.example.data.THEME_MODE_SYSTEM
import com.example.data.NaqdiAppState
import com.example.platform.BackupEntryInfo
import com.example.platform.BackupStorageStatus
import com.example.ui.MoreSubScreen
import com.example.ui.SmsPermissionStatus
import com.example.ui.components.CloudSyncCard
import com.example.ui.components.CloudSyncUiState
import com.example.ui.components.ConfirmDialog
import com.example.ui.components.DebtFormDialog
import com.example.ui.components.NaqdiCard
import com.example.ui.components.NaqdiPrimaryButton
import com.example.ui.components.NaqdiProgressBar
import com.example.ui.components.NaqdiSecondaryButton
import com.example.ui.components.SmallChip
import com.example.ui.components.SmsDisclosureDialog
import com.example.ui.components.StatTile
import com.example.ui.components.hexToColor
import com.example.ui.components.maskAmountIfHidden
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette

@Composable
fun MoreScreen(
    state: NaqdiAppState,
    activeAccount: AccountModel?,
    selectedMonth: String,
    subScreen: MoreSubScreen,
    backupStatus: BackupStorageStatus,
    backups: List<BackupEntryInfo>,
    smsStatus: SmsPermissionStatus,
    cloudState: CloudSyncUiState = CloudSyncUiState(),
    onOpenSub: (MoreSubScreen) -> Unit,
    onSignInGoogle: () -> Unit = {},
    onSignOutCloud: () -> Unit = {},
    onSyncCloudNow: () -> Unit = {},
    onRestoreCloudNow: () -> Unit = {},
    onMergeCloudNow: () -> Unit = {},
    onToggleAutoCloudSync: (Boolean) -> Unit = {},
    onAddOrEditDebt: (String?, String, String, Double, Double, String, Boolean, String) -> Unit,
    onPayDebtInstallment: (String, Double) -> Unit,
    onToggleDebtDone: (String) -> Unit,
    onDeleteDebt: (String) -> Unit,
    onAddGoal: (String, Double, Double, String) -> Unit,
    onAddGoalDeposit: (String, Double) -> Unit,
    onDeleteGoal: (String) -> Unit,
    onAddCustomer: (String, String) -> Unit,
    onAddCustomerEntry: (String, String, Double, String, String) -> Unit,
    onDeleteCustomerEntry: (String, String) -> Unit,
    onDeleteCustomer: (String) -> Unit,
    onShareCustomerPdf: (CustomerModel) -> Unit,
    onShareAccountPdf: (String, String) -> Unit,
    onShareDebtsPdf: () -> Unit,
    onShareMonthlyPng: (String, String) -> Unit,
    onShareCsv: (String, String) -> Unit,
    onImportCsv: () -> Unit,
    onShareExcelXls: (String, String) -> Unit,
    onExportBackupDevice: () -> Unit,
    onExportBackupSaveAs: () -> Unit,
    onShareJsonBackup: () -> Unit,
    onImportJsonBackup: () -> Unit,
    onPickSafFolder: () -> Unit,
    onSetAutoBackupMode: (String) -> Unit,
    onPruneOldAutoBackups: () -> Unit,
    onRefreshBackups: () -> Unit,
    onRestoreBackupEntry: (BackupEntryInfo) -> Unit,
    onShareBackupEntry: (BackupEntryInfo) -> Unit,
    onDeleteBackupEntry: (BackupEntryInfo) -> Unit,
    onSetThemeMode: (String) -> Unit,
    onSetLang: (String) -> Unit,
    onAddCategory: (String, String, String) -> Unit,
    onRenameCategory: (String, String, String) -> Unit,
    onDeleteCategory: (String, String) -> Unit,
    onRestoreDefaultCategories: () -> Unit,
    onAddTemplate: (String, String, Double, String, String, String) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onUpdateBudgetAndLimits: (Double, Map<String, Double>) -> Unit,
    onDeleteRecurringRule: (String, String) -> Unit,
    onToggleDashSection: (String) -> Unit,
    onMoveDashSection: (String, Int) -> Unit,
    onSetPin: (String, String) -> Unit,
    onClearPin: (String) -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onSetBiometricTimeout: (Int) -> Unit,
    onRequestEnableSms: () -> Unit,
    onSetSmsMasterEnabled: (Boolean) -> Unit,
    onResetDismissedSmsPatterns: () -> Unit,
    onClearAllData: () -> Unit
) {
    when (subScreen) {
        MoreSubScreen.HUB -> MoreHubScreen(state = state, onOpenSub = onOpenSub)
        MoreSubScreen.DEBTS -> DebtsScreen(
            account = activeAccount,
            lang = state.lang,
            hideBalances = state.hideBalances,
            onBack = { onOpenSub(MoreSubScreen.HUB) },
            onSaveDebt = onAddOrEditDebt,
            onPayInstallment = onPayDebtInstallment,
            onToggleDone = onToggleDebtDone,
            onDelete = onDeleteDebt,
            onSharePdf = onShareDebtsPdf
        )
        MoreSubScreen.GOALS -> GoalsScreen(
            account = activeAccount,
            lang = state.lang,
            hideBalances = state.hideBalances,
            onBack = { onOpenSub(MoreSubScreen.HUB) },
            onAddGoal = onAddGoal,
            onDeposit = onAddGoalDeposit,
            onDelete = onDeleteGoal
        )
        MoreSubScreen.CUSTOMERS -> CustomersScreen(
            account = activeAccount,
            lang = state.lang,
            hideBalances = state.hideBalances,
            onBack = { onOpenSub(MoreSubScreen.HUB) },
            onAddCustomer = onAddCustomer,
            onAddEntry = onAddCustomerEntry,
            onDeleteEntry = onDeleteCustomerEntry,
            onDeleteCustomer = onDeleteCustomer,
            onSharePdf = onShareCustomerPdf
        )
        MoreSubScreen.PROFIT_CALC -> ProfitCalcScreen(
            lang = state.lang,
            onBack = { onOpenSub(MoreSubScreen.HUB) }
        )
        MoreSubScreen.REPORTS -> ReportsScreen(
            state = state,
            activeAccount = activeAccount,
            selectedMonth = selectedMonth,
            onBack = { onOpenSub(MoreSubScreen.HUB) },
            onShareAccountPdf = onShareAccountPdf,
            onShareDebtsPdf = onShareDebtsPdf,
            onShareMonthlyPng = onShareMonthlyPng,
            onShareCsv = onShareCsv,
            onImportCsv = onImportCsv,
            onShareExcelXls = onShareExcelXls
        )
        MoreSubScreen.BACKUP_JSON -> JsonBackupScreen(
            state = state,
            storageStatus = backupStatus,
            backups = backups,
            cloudState = cloudState,
            onBack = { onOpenSub(MoreSubScreen.HUB) },
            onSignInGoogle = onSignInGoogle,
            onSignOutCloud = onSignOutCloud,
            onSyncCloudNow = onSyncCloudNow,
            onRestoreCloudNow = onRestoreCloudNow,
            onMergeCloudNow = onMergeCloudNow,
            onToggleAutoCloudSync = onToggleAutoCloudSync,
            onExportDevice = onExportBackupDevice,
            onExportSaveAs = onExportBackupSaveAs,
            onShareJson = onShareJsonBackup,
            onImportJsonFile = onImportJsonBackup,
            onPickSafFolder = onPickSafFolder,
            onSetAutoMode = onSetAutoBackupMode,
            onPruneOldAutoBackups = onPruneOldAutoBackups,
            onRefresh = onRefreshBackups,
            onRestoreEntry = onRestoreBackupEntry,
            onShareEntry = onShareBackupEntry,
            onDeleteEntry = onDeleteBackupEntry
        )
        MoreSubScreen.SETTINGS -> SettingsScreen(
            state = state,
            activeAccount = activeAccount,
            smsStatus = smsStatus,
            cloudState = cloudState,
            onBack = { onOpenSub(MoreSubScreen.HUB) },
            onSignInGoogle = onSignInGoogle,
            onSignOutCloud = onSignOutCloud,
            onSyncCloudNow = onSyncCloudNow,
            onRestoreCloudNow = onRestoreCloudNow,
            onMergeCloudNow = onMergeCloudNow,
            onToggleAutoCloudSync = onToggleAutoCloudSync,
            onSetThemeMode = onSetThemeMode,
            onSetLang = onSetLang,
            onAddCategory = onAddCategory,
            onRenameCategory = onRenameCategory,
            onDeleteCategory = onDeleteCategory,
            onRestoreDefaultCategories = onRestoreDefaultCategories,
            onAddTemplate = onAddTemplate,
            onDeleteTemplate = onDeleteTemplate,
            onUpdateBudgetAndLimits = onUpdateBudgetAndLimits,
            onDeleteRecurringRule = onDeleteRecurringRule,
            onToggleDashSection = onToggleDashSection,
            onMoveDashSection = onMoveDashSection,
            onSetPin = onSetPin,
            onClearPin = onClearPin,
            onToggleBiometric = onToggleBiometric,
            onSetBiometricTimeout = onSetBiometricTimeout,
            onRequestEnableSms = onRequestEnableSms,
            onSetSmsMasterEnabled = onSetSmsMasterEnabled,
            onResetDismissedSmsPatterns = onResetDismissedSmsPatterns,
            onOpenJsonBackup = { onOpenSub(MoreSubScreen.BACKUP_JSON) },
            onClearAllData = onClearAllData
        )
    }
}

@Composable
private fun MoreHubScreen(
    state: NaqdiAppState,
    onOpenSub: (MoreSubScreen) -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val lang = state.lang

    data class HubEntry(val sub: MoreSubScreen, val icon: ImageVector, val title: String, val desc: String, val tint: Color)
    val itemsList = listOf(
        HubEntry(MoreSubScreen.BACKUP_JSON, Icons.Default.Backup, Strings.secBackup(lang), Strings.secBackupDesc(lang), pal.primary),
        HubEntry(MoreSubScreen.DEBTS, Icons.Default.AccountBalanceWallet, Strings.secDebts(lang), Strings.secDebtsDesc(lang), pal.danger),
        HubEntry(MoreSubScreen.GOALS, Icons.Default.Flag, Strings.secGoals(lang), Strings.secGoalsDesc(lang), pal.primary),
        HubEntry(MoreSubScreen.CUSTOMERS, Icons.Default.Group, Strings.secCustomers(lang), Strings.secCustomersDesc(lang), pal.transfer),
        HubEntry(MoreSubScreen.PROFIT_CALC, Icons.Default.Calculate, Strings.secCalc(lang), Strings.secCalcDesc(lang), pal.warning),
        HubEntry(MoreSubScreen.REPORTS, Icons.Default.Description, Strings.secReports(lang), Strings.secReportsDesc(lang), pal.primary),
        HubEntry(MoreSubScreen.SETTINGS, Icons.Default.Settings, Strings.secSettings(lang), Strings.secSettingsDesc(lang), pal.muted)
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text(Strings.navMore(lang), style = MaterialTheme.typography.headlineSmall, color = pal.text)
        }
        items(itemsList, key = { it.sub.name }) { entry ->
            NaqdiCard(onClick = { onOpenSub(entry.sub) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(entry.tint.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(entry.icon, contentDescription = null, tint = entry.tint)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = pal.text)
                        Text(entry.desc, style = MaterialTheme.typography.bodySmall, color = pal.muted)
                    }
                    Text(if (lang == "en") "▸" else "◂", color = pal.muted)
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Debts Screen
// -----------------------------------------------------------------------------

@Composable
private fun DebtsScreen(
    account: AccountModel?,
    lang: String,
    hideBalances: Boolean,
    onBack: () -> Unit,
    onSaveDebt: (String?, String, String, Double, Double, String, Boolean, String) -> Unit,
    onPayInstallment: (String, Double) -> Unit,
    onToggleDone: (String) -> Unit,
    onDelete: (String) -> Unit,
    onSharePdf: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val cur = Strings.cur(lang)
    var showForm by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DebtModel?>(null) }
    var payTarget by remember { mutableStateOf<DebtModel?>(null) }

    if (showForm) {
        DebtFormDialog(
            editing = editing,
            lang = lang,
            onSave = onSaveDebt,
            onDismiss = {
                showForm = false
                editing = null
            }
        )
    }

    payTarget?.let { d ->
        var amtStr by remember(d.id) { mutableStateOf(FinanceCalculator.round2(maxOf(0.0, d.amount - d.paid)).toString()) }
        AlertDialog(
            onDismissRequest = { payTarget = null },
            containerColor = pal.card,
            title = { Text(Strings.tr(lang, "سداد دفعة لـ ${d.who}", "Pay installment: ${d.who}"), fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = amtStr,
                    onValueChange = { amtStr = it },
                    label = { Text(Strings.amountLabel(lang)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                NaqdiPrimaryButton(
                    text = Strings.save(lang),
                    onClick = {
                        MiniCalcEvaluator.normalize(amtStr).toDoubleOrNull()?.let { v ->
                            if (v > 0) onPayInstallment(d.id, v)
                        }
                        payTarget = null
                    }
                )
            },
            dismissButton = { TextButton(onClick = { payTarget = null }) { Text(Strings.cancel(lang)) } }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = pal.text) }
                    Text(Strings.secDebts(lang), style = MaterialTheme.typography.titleLarge, color = pal.text)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = onSharePdf, enabled = account != null) { Text("PDF", color = if (account != null) pal.transfer else pal.muted) }
                    NaqdiPrimaryButton(text = "+ ${Strings.add(lang)}", enabled = account != null, onClick = { editing = null; showForm = true })
                }
            }
        }

        if (account == null) return@LazyColumn
        val (owedByMe, owedToMe, _) = FinanceCalculator.debtSummary(account)
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(Strings.tr(lang, "عليّ", "Owed by me"), "${maskAmountIfHidden(FinanceCalculator.moneyFormat(owedByMe), hideBalances)} $cur", pal.danger, Modifier.weight(1f))
                StatTile(Strings.tr(lang, "لي", "Owed to me"), "${maskAmountIfHidden(FinanceCalculator.moneyFormat(owedToMe), hideBalances)} $cur", pal.primary, Modifier.weight(1f))
            }
        }

        if (account.debts.isEmpty()) {
            item { NaqdiCard { Text(Strings.tr(lang, "لا توجد ديون مسجلة.", "No debts recorded."), color = pal.muted) } }
        } else {
            items(account.debts, key = { it.id }) { d ->
                val rem = FinanceCalculator.round2(maxOf(0.0, d.amount - d.paid))
                val progress = if (d.amount > 0) (d.paid / d.amount).toFloat() else 0f
                NaqdiCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(d.who, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = pal.text)
                                SmallChip(
                                    label = if (d.type == "on") Strings.tr(lang, "عليّ", "Owed by me") else Strings.tr(lang, "لي", "Owed to me"),
                                    bgColor = if (d.type == "on") pal.dangerSoft else pal.primarySoft,
                                    textColor = if (d.type == "on") pal.danger else pal.primary
                                )
                            }
                            Text(
                                text = "${Strings.tr(lang, "المتبقي:", "Remaining:")} ${maskAmountIfHidden(FinanceCalculator.moneyFormat(rem), hideBalances)} $cur • ${d.due}",
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.muted
                            )
                        }
                        IconButton(onClick = { onDelete(d.id) }) { Icon(Icons.Default.Delete, null, tint = pal.danger) }
                    }
                    Spacer(Modifier.height(6.dp))
                    NaqdiProgressBar(progress = progress, barColor = if (d.done) pal.primary else if (d.type == "on") pal.danger else pal.primary)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!d.done && rem > 0) {
                            NaqdiSecondaryButton(text = Strings.tr(lang, "سداد دفعة", "Pay"), onClick = { payTarget = d })
                        }
                        TextButton(onClick = { onToggleDone(d.id) }) {
                            Text(if (d.done) Strings.tr(lang, "إعادة فتح", "Reopen") else Strings.tr(lang, "تم السداد", "Mark Paid"), color = pal.primary)
                        }
                        TextButton(onClick = { editing = d; showForm = true }) {
                            Text(Strings.edit(lang), color = pal.muted)
                        }
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Goals Screen
// -----------------------------------------------------------------------------

@Composable
private fun GoalsScreen(
    account: AccountModel?,
    lang: String,
    hideBalances: Boolean,
    onBack: () -> Unit,
    onAddGoal: (String, Double, Double, String) -> Unit,
    onDeposit: (String, Double) -> Unit,
    onDelete: (String) -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val cur = Strings.cur(lang)
    var showAdd by remember { mutableStateOf(false) }
    var depositGoalId by remember { mutableStateOf<String?>(null) }

    if (showAdd) {
        var name by remember { mutableStateOf("") }
        var target by remember { mutableStateOf("") }
        var saved by remember { mutableStateOf("0") }
        var deadline by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            containerColor = pal.card,
            title = { Text(Strings.tr(lang, "هدف ادخار جديد", "New Savings Goal"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(Strings.tr(lang, "اسم الهدف", "Goal Name")) }, singleLine = true)
                    OutlinedTextField(value = target, onValueChange = { target = it }, label = { Text(Strings.tr(lang, "المبلغ المستهدف", "Target Amount")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(value = saved, onValueChange = { saved = it }, label = { Text(Strings.tr(lang, "المدخر حالياً", "Saved so far")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(value = deadline, onValueChange = { deadline = it }, label = { Text(Strings.tr(lang, "الموعد (اختياري)", "Deadline (YYYY-MM-DD)")) }, singleLine = true)
                }
            },
            confirmButton = {
                NaqdiPrimaryButton(text = Strings.save(lang), onClick = {
                    val t = MiniCalcEvaluator.normalize(target).toDoubleOrNull() ?: 0.0
                    val s = MiniCalcEvaluator.normalize(saved).toDoubleOrNull() ?: 0.0
                    if (name.isNotBlank() && t > 0) {
                        onAddGoal(name, t, s, MiniCalcEvaluator.normalize(deadline))
                        showAdd = false
                    }
                })
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text(Strings.cancel(lang)) } }
        )
    }

    depositGoalId?.let { gId ->
        var amt by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { depositGoalId = null },
            containerColor = pal.card,
            title = { Text(Strings.tr(lang, "إضافة مبلغ للهدف", "Deposit to Goal"), fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(value = amt, onValueChange = { amt = it }, label = { Text(Strings.amountLabel(lang)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            },
            confirmButton = {
                NaqdiPrimaryButton(text = Strings.add(lang), onClick = {
                    MiniCalcEvaluator.normalize(amt).toDoubleOrNull()?.let { if (it > 0) onDeposit(gId, it) }
                    depositGoalId = null
                })
            },
            dismissButton = { TextButton(onClick = { depositGoalId = null }) { Text(Strings.cancel(lang)) } }
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = pal.text) }
                    Text(Strings.secGoals(lang), style = MaterialTheme.typography.titleLarge, color = pal.text)
                }
                NaqdiPrimaryButton(text = "+ ${Strings.add(lang)}", enabled = account != null, onClick = { showAdd = true })
            }
        }
        if (account == null || account.goals.isEmpty()) {
            item { NaqdiCard { Text(Strings.tr(lang, "لا توجد أهداف ادخار بعد.", "No savings goals yet."), color = pal.muted) } }
        } else {
            items(account.goals, key = { it.id }) { g ->
                val pct = if (g.target > 0) ((g.saved / g.target) * 100).toInt() else 0
                NaqdiCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(g.name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = pal.text)
                            Text(
                                text = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(g.saved), hideBalances)} / ${maskAmountIfHidden(FinanceCalculator.moneyFormat(g.target), hideBalances)} $cur ($pct%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.primary
                            )
                        }
                        IconButton(onClick = { onDelete(g.id) }) { Icon(Icons.Default.Delete, null, tint = pal.danger) }
                    }
                    Spacer(Modifier.height(6.dp))
                    NaqdiProgressBar(progress = if (g.target > 0) (g.saved / g.target).toFloat() else 0f, barColor = pal.primary)
                    Spacer(Modifier.height(8.dp))
                    NaqdiSecondaryButton(text = "+ ${Strings.tr(lang, "إيداع في الهدف", "Add Savings")}", onClick = { depositGoalId = g.id })
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Customers Screen
// -----------------------------------------------------------------------------

@Composable
private fun CustomersScreen(
    account: AccountModel?,
    lang: String,
    hideBalances: Boolean,
    onBack: () -> Unit,
    onAddCustomer: (String, String) -> Unit,
    onAddEntry: (String, String, Double, String, String) -> Unit,
    onDeleteEntry: (String, String) -> Unit,
    onDeleteCustomer: (String) -> Unit,
    onSharePdf: (CustomerModel) -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val cur = Strings.cur(lang)
    var showAddCustomer by remember { mutableStateOf(false) }
    var selectedCustomerId by remember { mutableStateOf<String?>(null) }
    var showAddEntryFor by remember { mutableStateOf<String?>(null) }

    if (showAddCustomer) {
        var name by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddCustomer = false },
            containerColor = pal.card,
            title = { Text(Strings.tr(lang, "إضافة عميل جديد", "Add Customer"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(Strings.tr(lang, "اسم العميل", "Name")) }, singleLine = true)
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text(Strings.tr(lang, "رقم الهاتف (اختياري)", "Phone (optional)")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true)
                }
            },
            confirmButton = {
                NaqdiPrimaryButton(text = Strings.save(lang), onClick = {
                    if (name.isNotBlank()) {
                        onAddCustomer(name, phone)
                        showAddCustomer = false
                    }
                })
            },
            dismissButton = { TextButton(onClick = { showAddCustomer = false }) { Text(Strings.cancel(lang)) } }
        )
    }

    showAddEntryFor?.let { custId ->
        var type by remember { mutableStateOf("on") }
        var amt by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddEntryFor = null },
            containerColor = pal.card,
            title = { Text(Strings.tr(lang, "حركة جديدة في كشف العميل", "New Customer Entry"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("on" to Strings.tr(lang, "عليه (آجل/بضاعة)", "Charge (Owes you)"), "for" to Strings.tr(lang, "له (سداد/دفعة)", "Payment Received")).forEach { (k, lbl) ->
                            val sel = type == k
                            Surface(
                                modifier = Modifier.weight(1f).clickable { type = k },
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) pal.primarySoft else pal.cardAlt,
                                border = BorderStroke(1.dp, if (sel) pal.primary else pal.border)
                            ) {
                                Text(lbl, modifier = Modifier.padding(9.dp), style = MaterialTheme.typography.labelSmall, color = if (sel) pal.primary else pal.muted)
                            }
                        }
                    }
                    OutlinedTextField(value = amt, onValueChange = { amt = it }, label = { Text(Strings.amountLabel(lang)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text(Strings.noteLabel(lang)) }, singleLine = true)
                }
            },
            confirmButton = {
                NaqdiPrimaryButton(text = Strings.save(lang), onClick = {
                    MiniCalcEvaluator.normalize(amt).toDoubleOrNull()?.let { if (it > 0) onAddEntry(custId, type, it, FinanceCalculator.todayIso(), note) }
                    showAddEntryFor = null
                })
            },
            dismissButton = { TextButton(onClick = { showAddEntryFor = null }) { Text(Strings.cancel(lang)) } }
        )
    }

    val selectedCustomer = account?.cust?.firstOrNull { it.id == selectedCustomerId }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (selectedCustomer != null) selectedCustomerId = null else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = pal.text)
                    }
                    Text(selectedCustomer?.name ?: Strings.secCustomers(lang), style = MaterialTheme.typography.titleLarge, color = pal.text)
                }
                if (selectedCustomer != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { onSharePdf(selectedCustomer) }) { Text("PDF", color = pal.transfer) }
                        NaqdiPrimaryButton(text = "+ ${Strings.add(lang)}", onClick = { showAddEntryFor = selectedCustomer.id })
                    }
                } else {
                    NaqdiPrimaryButton(text = "+ ${Strings.add(lang)}", enabled = account != null, onClick = { showAddCustomer = true })
                }
            }
        }

        if (selectedCustomer != null) {
            val (charges, payments, net) = FinanceCalculator.customerTotals(selectedCustomer)
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile(Strings.tr(lang, "عليه", "Charges"), "${maskAmountIfHidden(FinanceCalculator.moneyFormat(charges), hideBalances)} $cur", pal.danger, Modifier.weight(1f))
                    StatTile(Strings.tr(lang, "له", "Payments"), "${maskAmountIfHidden(FinanceCalculator.moneyFormat(payments), hideBalances)} $cur", pal.primary, Modifier.weight(1f))
                    StatTile(Strings.tr(lang, "الصافي", "Net"), "${maskAmountIfHidden(FinanceCalculator.moneyFormat(net), hideBalances)} $cur", pal.transfer, Modifier.weight(1f))
                }
            }
            items(selectedCustomer.entries, key = { it.id }) { e ->
                NaqdiCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(if (e.type == "on") Strings.tr(lang, "عليه (آجل)", "Charge") else Strings.tr(lang, "له (سداد)", "Payment"), fontWeight = FontWeight.Bold, color = if (e.type == "on") pal.danger else pal.primary)
                            Text("${e.date} ${if (e.note.isNotBlank()) "• ${e.note}" else ""}", style = MaterialTheme.typography.bodySmall, color = pal.muted)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${maskAmountIfHidden(FinanceCalculator.moneyFormat(e.amount), hideBalances)} $cur", fontWeight = FontWeight.Bold, color = pal.text)
                            IconButton(onClick = { onDeleteEntry(selectedCustomer.id, e.id) }) { Icon(Icons.Default.Delete, null, tint = pal.danger) }
                        }
                    }
                }
            }
        } else if (account == null || account.cust.isEmpty()) {
            item { NaqdiCard { Text(Strings.tr(lang, "لا يوجد عملاء مسجلون بعد.", "No customers yet."), color = pal.muted) } }
        } else {
            items(account.cust, key = { it.id }) { c ->
                val (_, _, net) = FinanceCalculator.customerTotals(c)
                NaqdiCard(onClick = { selectedCustomerId = c.id }) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = pal.text)
                            if (c.phone.isNotBlank()) Text(c.phone, style = MaterialTheme.typography.bodySmall, color = pal.muted)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${maskAmountIfHidden(FinanceCalculator.moneyFormat(net), hideBalances)} $cur", fontWeight = FontWeight.Bold, color = if (net >= 0) pal.primary else pal.danger)
                            IconButton(onClick = { onDeleteCustomer(c.id) }) { Icon(Icons.Default.Delete, null, tint = pal.danger) }
                        }
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Profit Calculator Screen
// -----------------------------------------------------------------------------

@Composable
private fun ProfitCalcScreen(lang: String, onBack: () -> Unit) {
    val pal = LocalNaqdiPalette.current
    val cur = Strings.cur(lang)
    var cost by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var extra by remember { mutableStateOf("") }

    val c = MiniCalcEvaluator.normalize(cost).toDoubleOrNull() ?: 0.0
    val p = MiniCalcEvaluator.normalize(price).toDoubleOrNull() ?: 0.0
    val x = MiniCalcEvaluator.normalize(extra).toDoubleOrNull() ?: 0.0
    val totalCost = c + x
    val profit = p - totalCost
    val marginPct = if (p > 0) (profit / p) * 100.0 else 0.0
    val roiPct = if (totalCost > 0) (profit / totalCost) * 100.0 else 0.0

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = pal.text) }
                Text(Strings.secCalc(lang), style = MaterialTheme.typography.titleLarge, color = pal.text)
            }
        }
        item {
            NaqdiCard {
                OutlinedTextField(value = cost, onValueChange = { cost = it }, label = { Text(Strings.tr(lang, "التكلفة الأساسية", "Base Cost")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = extra, onValueChange = { extra = it }, label = { Text(Strings.tr(lang, "شحن / إعلانات / عمولات", "Shipping / Ads / Fees")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = price, onValueChange = { price = it }, label = { Text(Strings.tr(lang, "سعر البيع", "Selling Price")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(Strings.tr(lang, "صافي الربح", "Net Profit"), "${FinanceCalculator.moneyFormat(profit)} $cur", if (profit >= 0) pal.primary else pal.danger, Modifier.weight(1f))
                StatTile(Strings.tr(lang, "هامش الربح", "Margin %"), "${String.format(java.util.Locale.US, "%.1f", marginPct)}%", pal.transfer, Modifier.weight(1f))
                StatTile(Strings.tr(lang, "العائد ROI", "ROI %"), "${String.format(java.util.Locale.US, "%.1f", roiPct)}%", pal.primary, Modifier.weight(1f))
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Reports & Statements Screen
// -----------------------------------------------------------------------------

@Composable
private fun ReportsScreen(
    state: NaqdiAppState,
    activeAccount: AccountModel?,
    selectedMonth: String,
    onBack: () -> Unit,
    onShareAccountPdf: (String, String) -> Unit,
    onShareDebtsPdf: () -> Unit,
    onShareMonthlyPng: (String, String) -> Unit,
    onShareCsv: (String, String) -> Unit,
    onImportCsv: () -> Unit,
    onShareExcelXls: (String, String) -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val ctx = LocalContext.current
    val lang = state.lang
    val cur = Strings.cur(lang)

    val initialRange = remember(selectedMonth, activeAccount?.id) {
        FinanceCalculator.defaultDateRangeForMonth(selectedMonth, activeAccount)
    }
    var fromDate by remember(selectedMonth, activeAccount?.id) { mutableStateOf(initialRange.first) }
    var toDate by remember(selectedMonth, activeAccount?.id) { mutableStateOf(initialRange.second) }

    val (normFrom, normTo) = FinanceCalculator.normalizeDateRange(fromDate, toDate)

    fun openDayPicker(currentIso: String, onPicked: (String) -> Unit) {
        val parts = currentIso.split("-")
        val y = parts.getOrNull(0)?.toIntOrNull() ?: 2026
        val m = ((parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1).coerceIn(0, 11)
        val d = (parts.getOrNull(2)?.toIntOrNull() ?: 1).coerceIn(1, 31)
        DatePickerDialog(ctx, { _, yy, mm, dd ->
            onPicked(String.format(java.util.Locale.US, "%04d-%02d-%02d", yy, mm + 1, dd))
        }, y, m, d).show()
    }

    val today = FinanceCalculator.todayIso()
    val thisMonthStart = "${FinanceCalculator.currentMonthIso()}-01"
    val thisYearStart = "${today.take(4)}-01-01"
    val earliestTxDate = remember(activeAccount?.tx) {
        activeAccount?.tx?.mapNotNull { it.date.takeIf { d -> d.length == 10 } }?.minOrNull()
            ?: FinanceCalculator.shiftDaysIso(today, -29)
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = pal.text) }
                Text(Strings.secReports(lang), style = MaterialTheme.typography.titleLarge, color = pal.text)
            }
        }

        // Exact Day-Range Picker Card (From -> To + Presets)
        item {
            NaqdiCard {
                Text(
                    text = Strings.tr(lang, "تحديد مدة كشف الحساب باليوم", "Statement Date Range (Day to Day)"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = pal.text
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = Strings.tr(
                        lang,
                        "اختر تاريخ البداية والنهاية لتضمين المعاملات والرسوم البيانية المطابقة للصفحة الرئيسية",
                        "Pick start and end days to include transactions and dashboard-style charts"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.muted
                )
                Spacer(Modifier.height(10.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                openDayPicker(normFrom) { picked ->
                                    fromDate = picked
                                    if (picked > toDate) toDate = picked
                                }
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = pal.bg,
                        border = BorderStroke(1.dp, pal.border)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(Strings.tr(lang, "من يوم", "From Day"), style = MaterialTheme.typography.labelSmall, color = pal.muted)
                            Spacer(Modifier.height(2.dp))
                            Text(normFrom, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = pal.text)
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                openDayPicker(normTo) { picked ->
                                    toDate = picked
                                    if (picked < fromDate) fromDate = picked
                                }
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = pal.bg,
                        border = BorderStroke(1.dp, pal.border)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(Strings.tr(lang, "إلى يوم", "To Day"), style = MaterialTheme.typography.labelSmall, color = pal.muted)
                            Spacer(Modifier.height(2.dp))
                            Text(normTo, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = pal.text)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                val presets = listOf(
                    Triple(Strings.tr(lang, "هذا الشهر", "This Month"), thisMonthStart, today),
                    Triple(Strings.tr(lang, "آخر 7 أيام", "Last 7 Days"), FinanceCalculator.shiftDaysIso(today, -6), today),
                    Triple(Strings.tr(lang, "آخر 30 يوماً", "Last 30 Days"), FinanceCalculator.shiftDaysIso(today, -29), today),
                    Triple(Strings.tr(lang, "آخر 90 يوماً", "Last 90 Days"), FinanceCalculator.shiftDaysIso(today, -89), today),
                    Triple(Strings.tr(lang, "هذه السنة", "This Year"), thisYearStart, today),
                    Triple(Strings.tr(lang, "كل المدة", "All Time"), earliestTxDate, today)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { (label, pFrom, pTo) ->
                        val active = normFrom == pFrom && normTo == pTo
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    fromDate = pFrom
                                    toDate = pTo
                                },
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) pal.primarySoft else pal.bg,
                            border = BorderStroke(1.dp, if (active) pal.primary else pal.border)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (active) pal.primary else pal.text,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        }

        if (activeAccount != null) {
            val st = FinanceCalculator.calcAccountStatsByDateRange(activeAccount, normFrom, normTo)
            item {
                NaqdiCard {
                    Text(
                        text = "${activeAccount.name} — $normFrom → $normTo (${st.rows.size} ${Strings.tr(lang, "حركة", "entries")})",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = pal.text
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(Strings.income(lang), "${maskAmountIfHidden(FinanceCalculator.moneyFormat(st.inc), state.hideBalances)} $cur", pal.primary, Modifier.weight(1f))
                        StatTile(Strings.expense(lang), "${maskAmountIfHidden(FinanceCalculator.moneyFormat(st.exp), state.hideBalances)} $cur", pal.danger, Modifier.weight(1f))
                        StatTile(Strings.tr(lang, "الصافي", "Net"), "${maskAmountIfHidden(FinanceCalculator.signedMoneyFormat(st.net), state.hideBalances)} $cur", if (st.net >= 0) pal.primary else pal.danger, Modifier.weight(1f))
                    }
                }
            }
        }

        item {
            NaqdiCard {
                Text(Strings.tr(lang, "تصدير التقارير وكشوف الحساب", "Export Statements & Reports"), style = MaterialTheme.typography.titleMedium, color = pal.text)
                Spacer(Modifier.height(10.dp))
                NaqdiPrimaryButton(
                    text = "📄 ${Strings.tr(lang, "تصدير كشف الحساب PDF (بالرسوم البيانية)", "Export Statement PDF (with Charts)")}",
                    onClick = { onShareAccountPdf(normFrom, normTo) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                NaqdiSecondaryButton(
                    text = "🖼️ ${Strings.tr(lang, "تصدير صورة التقرير PNG (بالرسوم البيانية)", "Share Visual Report PNG (with Charts)")}",
                    onClick = { onShareMonthlyPng(normFrom, normTo) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                NaqdiSecondaryButton(
                    text = "📋 ${Strings.tr(lang, "تصدير كشف الديون PDF", "Share Debts Statement PDF")}",
                    onClick = onShareDebtsPdf,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NaqdiSecondaryButton(text = "CSV ${Strings.exportBtn(lang)}", onClick = { onShareCsv(normFrom, normTo) }, modifier = Modifier.weight(1f))
                    NaqdiSecondaryButton(text = "Excel (.xls)", onClick = { onShareExcelXls(normFrom, normTo) }, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                NaqdiSecondaryButton(text = "📥 ${Strings.tr(lang, "استيراد معاملات من ملف CSV", "Import CSV Rows")}", onClick = onImportCsv, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Settings & Security Screen (6 Accordions)
// -----------------------------------------------------------------------------

@Composable
private fun SettingsScreen(
    state: NaqdiAppState,
    activeAccount: AccountModel?,
    smsStatus: SmsPermissionStatus,
    cloudState: CloudSyncUiState,
    onBack: () -> Unit,
    onSignInGoogle: () -> Unit,
    onSignOutCloud: () -> Unit,
    onSyncCloudNow: () -> Unit,
    onRestoreCloudNow: () -> Unit,
    onMergeCloudNow: () -> Unit,
    onToggleAutoCloudSync: (Boolean) -> Unit,
    onSetThemeMode: (String) -> Unit,
    onSetLang: (String) -> Unit,
    onAddCategory: (String, String, String) -> Unit,
    onRenameCategory: (String, String, String) -> Unit,
    onDeleteCategory: (String, String) -> Unit,
    onRestoreDefaultCategories: () -> Unit,
    onAddTemplate: (String, String, Double, String, String, String) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onUpdateBudgetAndLimits: (Double, Map<String, Double>) -> Unit,
    onDeleteRecurringRule: (String, String) -> Unit,
    onToggleDashSection: (String) -> Unit,
    onMoveDashSection: (String, Int) -> Unit,
    onSetPin: (String, String) -> Unit,
    onClearPin: (String) -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onSetBiometricTimeout: (Int) -> Unit,
    onRequestEnableSms: () -> Unit,
    onSetSmsMasterEnabled: (Boolean) -> Unit,
    onResetDismissedSmsPatterns: () -> Unit,
    onOpenJsonBackup: () -> Unit,
    onClearAllData: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val lang = state.lang
    var openSection by remember { mutableStateOf("appearance") }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showSmsDisclosure by remember { mutableStateOf(false) }
    var showResetDismissedSmsConfirm by remember { mutableStateOf(false) }

    if (showClearConfirm) {
        ConfirmDialog(
            title = Strings.tr(lang, "مسح جميع البيانات", "Reset All Data"),
            message = Strings.tr(lang, "سيتم حفظ نسخة احتياطية أمان ثم مسح جميع الحسابات والمعاملات.", "A safety backup will be saved first, then all data will be cleared."),
            danger = true,
            lang = lang,
            onConfirm = {
                onClearAllData()
                showClearConfirm = false
            },
            onDismiss = { showClearConfirm = false }
        )
    }

    if (showResetDismissedSmsConfirm) {
        ConfirmDialog(
            title = Strings.tr(lang, "إعادة ضبط الرسائل المتجاهلة", "Reset Ignored SMS Patterns"),
            message = Strings.tr(
                lang,
                "سيتم مسح قائمة أنماط رسائل SMS التي اخترت تجاهلها سابقاً، مما يسمح بظهورها للمراجعة مجدداً عند وصولها.",
                "This clears previously ignored SMS templates so future matching messages can appear for review again."
            ),
            danger = false,
            lang = lang,
            onConfirm = {
                onResetDismissedSmsPatterns()
                showResetDismissedSmsConfirm = false
            },
            onDismiss = { showResetDismissedSmsConfirm = false }
        )
    }

    if (showSmsDisclosure) {
        SmsDisclosureDialog(
            lang = lang,
            onAccept = {
                showSmsDisclosure = false
                onRequestEnableSms()
            },
            onDismiss = { showSmsDisclosure = false }
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = pal.text) }
                Text(Strings.secSettings(lang), style = MaterialTheme.typography.titleLarge, color = pal.text)
            }
        }

        // 1. Appearance & Language
        item {
            AccordionCard(
                title = Strings.tr(lang, "1. المظهر واللغة (RTL/LTR)", "1. Appearance & Language"),
                expanded = openSection == "appearance",
                onToggle = { openSection = if (openSection == "appearance") "" else "appearance" }
            ) {
                Text(
                    text = Strings.tr(lang, "مظهر التطبيق", "App Theme"),
                    style = MaterialTheme.typography.labelLarge,
                    color = pal.text
                )
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        Triple(THEME_MODE_SYSTEM, Strings.tr(lang, "تلقائي", "System"), Icons.Default.BrightnessAuto),
                        Triple(THEME_MODE_LIGHT, Strings.tr(lang, "فاتح", "Light"), Icons.Default.LightMode),
                        Triple(THEME_MODE_DARK, Strings.tr(lang, "ليلي", "Dark"), Icons.Default.DarkMode)
                    ).forEach { (mode, lbl, icon) ->
                        val active = state.themeMode == mode
                        Surface(
                            modifier = Modifier.weight(1f).clickable { onSetThemeMode(mode) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) pal.primarySoft else pal.cardAlt,
                            border = BorderStroke(1.dp, if (active) pal.primary else pal.border)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = if (active) pal.primary else pal.muted,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = lbl,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) pal.primary else pal.muted,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                if (state.themeMode == THEME_MODE_SYSTEM) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = Strings.tr(
                            lang,
                            "يتبدّل تلقائياً بين الفاتح والليلي حسب إعدادات نظام الهاتف.",
                            "Automatically switches between Light and Dark based on your phone's OS setting."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.muted
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ar" to "العربية (RTL)", "en" to "English (LTR)").forEach { (code, lbl) ->
                        val active = state.lang == code
                        Surface(
                            modifier = Modifier.weight(1f).clickable { onSetLang(code) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) pal.primarySoft else pal.cardAlt,
                            border = BorderStroke(1.dp, if (active) pal.primary else pal.border)
                        ) {
                            Text(lbl, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.labelMedium, color = if (active) pal.primary else pal.muted)
                        }
                    }
                }
            }
        }

        // 2. Categories & Quick Templates
        item {
            val activeAccounts = remember(state.accounts) { state.accounts.filter { !it.arch && !it.deleted } }
            AccordionCard(
                title = Strings.tr(lang, "2. الفئات والقوالب السريعة", "2. Categories & Quick Templates"),
                expanded = openSection == "cats",
                onToggle = { openSection = if (openSection == "cats") "" else "cats" }
            ) {
                var catKind by remember { mutableStateOf("expense") }
                var newCatName by remember { mutableStateOf("") }
                var selectedColor by remember { mutableStateOf(CATEGORY_PALETTE.first()) }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("expense" to Strings.expense(lang), "income" to Strings.income(lang)).forEach { (k, lbl) ->
                        val sel = catKind == k
                        Surface(
                            modifier = Modifier.weight(1f).clickable { catKind = k },
                            shape = RoundedCornerShape(8.dp),
                            color = if (sel) pal.primarySoft else pal.cardAlt,
                            border = BorderStroke(1.dp, if (sel) pal.primary else pal.border)
                        ) {
                            Text(lbl, modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.labelMedium, color = if (sel) pal.primary else pal.muted)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                var renameTargetCat by remember { mutableStateOf<String?>(null) }
                var renameInput by remember { mutableStateOf("") }
                renameTargetCat?.let { oldCat ->
                    AlertDialog(
                        onDismissRequest = { renameTargetCat = null },
                        containerColor = pal.card,
                        title = { Text(Strings.tr(lang, "تعديل اسم الفئة", "Rename Category"), fontWeight = FontWeight.Bold) },
                        text = {
                            OutlinedTextField(
                                value = renameInput,
                                onValueChange = { renameInput = it },
                                label = { Text(Strings.tr(lang, "الاسم الجديد", "New Name")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        confirmButton = {
                            NaqdiPrimaryButton(text = Strings.save(lang), onClick = {
                                if (renameInput.isNotBlank()) {
                                    onRenameCategory(catKind, oldCat, renameInput)
                                    renameTargetCat = null
                                }
                            })
                        },
                        dismissButton = {
                            TextButton(onClick = { renameTargetCat = null }) { Text(Strings.cancel(lang), color = pal.muted) }
                        }
                    )
                }
                val curCats = if (catKind == "income") state.cats.income else state.cats.expense
                curCats.forEach { c ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                            Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(hexToColor(c.color)))
                            Text("${FinanceCalculator.categoryIcon(c.name)} ${Strings.categoryLabelLocalized(c.name, lang)}", color = pal.text)
                        }
                        Row {
                            IconButton(onClick = {
                                renameTargetCat = c.name
                                renameInput = c.name
                            }) {
                                Icon(Icons.Default.Edit, null, tint = pal.primary, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDeleteCategory(catKind, c.name) }) {
                                Icon(Icons.Default.Delete, null, tint = pal.danger, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CATEGORY_PALETTE.forEach { hex ->
                        val picked = selectedColor == hex
                        Surface(
                            modifier = Modifier.size(26.dp).clickable { selectedColor = hex },
                            shape = CircleShape,
                            color = hexToColor(hex),
                            border = BorderStroke(if (picked) 2.5.dp else 1.dp, if (picked) pal.text else pal.border)
                        ) {}
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = newCatName, onValueChange = { newCatName = it }, label = { Text(Strings.tr(lang, "فئة جديدة", "New Category")) }, singleLine = true, modifier = Modifier.weight(1f))
                    NaqdiPrimaryButton(text = Strings.add(lang), onClick = {
                        if (newCatName.isNotBlank()) {
                            onAddCategory(catKind, newCatName, selectedColor)
                            newCatName = ""
                        }
                    })
                }
                Spacer(Modifier.height(6.dp))
                NaqdiSecondaryButton(
                    text = Strings.tr(lang, "استعادة الفئات الافتراضية الناقصة", "Restore Missing Default Categories"),
                    onClick = onRestoreDefaultCategories,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(14.dp))
                Text(
                    text = Strings.tr(lang, "القوالب السريعة (مصروفات وإيرادات)", "Quick Templates (Expense & Income)"),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = pal.text
                )
                Spacer(Modifier.height(6.dp))
                if (state.tpl.isEmpty()) {
                    Text(
                        text = Strings.tr(
                            lang,
                            "تُصمَّم القوالب السريعة تلقائياً عند تكرار معاملاتك (مرتين فأكثر)، أو يمكنك إضافة قالب يدوياً أدناه.",
                            "Quick templates are learned automatically when transactions repeat (2+ times), or add one manually below."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.muted
                    )
                } else {
                    state.tpl.forEach { t ->
                        val isInc = t.type == "income"
                        val isAuto = FinanceCalculator.isAutoLearnedTemplate(t)
                        val accName = activeAccounts.firstOrNull { it.id == t.accountId }?.name
                            ?: Strings.tr(lang, "الحساب النشط", "Active Account")
                        val tplIcon = FinanceCalculator.resolveTemplateIcon(t.icon, t.cat)
                        val metaParts = buildList {
                            add(if (isInc) Strings.income(lang) else Strings.expense(lang))
                            add(Strings.categoryLabelLocalized(t.cat, lang))
                            add(accName)
                            if (isAuto) add(Strings.tr(lang, "تلقائي من معاملاتك", "Auto-learned"))
                        }.joinToString(" · ")
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isInc) pal.primarySoft else pal.dangerSoft,
                                    border = BorderStroke(1.dp, (if (isInc) pal.primary else pal.danger).copy(alpha = 0.25f))
                                ) {
                                    Text(
                                        text = tplIcon,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                                Column {
                                    Text(
                                        text = "${if (isInc) "+" else "-"}${maskAmountIfHidden(FinanceCalculator.moneyFormat(t.amount), state.hideBalances)} · ${t.name}",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (isInc) pal.primary else pal.danger
                                    )
                                    Text(
                                        text = metaParts,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = pal.muted
                                    )
                                }
                            }
                            IconButton(onClick = { onDeleteTemplate(t.id) }) {
                                Icon(Icons.Default.Delete, null, tint = pal.danger, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                var tplType by remember { mutableStateOf("expense") }
                var tplName by remember { mutableStateOf("") }
                var tplAmt by remember { mutableStateOf("") }
                val tplCats = if (tplType == "income") state.cats.income else state.cats.expense
                var tplCat by remember(tplType, tplCats) {
                    mutableStateOf(tplCats.firstOrNull()?.name ?: if (tplType == "income") "راتب" else "عام")
                }
                var tplIconKey by remember(tplType) {
                    mutableStateOf(FinanceCalculator.defaultIconKeyForCategory(tplCat))
                }
                var tplIconCustom by remember(tplType) { mutableStateOf(false) }
                var tplAccId by remember { mutableStateOf("") }
                var tplCatMenuOpen by remember { mutableStateOf(false) }
                var tplAccMenuOpen by remember { mutableStateOf(false) }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("expense" to Strings.expense(lang), "income" to Strings.income(lang)).forEach { (k, lbl) ->
                        val sel = tplType == k
                        Surface(
                            modifier = Modifier.weight(1f).clickable { tplType = k },
                            shape = RoundedCornerShape(8.dp),
                            color = if (sel) (if (k == "income") pal.primarySoft else pal.dangerSoft) else pal.cardAlt,
                            border = BorderStroke(1.dp, if (sel) (if (k == "income") pal.primary else pal.danger) else pal.border)
                        ) {
                            Text(
                                text = lbl,
                                modifier = Modifier.padding(8.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (sel) (if (k == "income") pal.primary else pal.danger) else pal.muted
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = tplName,
                        onValueChange = { tplName = it },
                        label = { Text(Strings.tr(lang, "اسم القالب", "Template Name")) },
                        singleLine = true,
                        modifier = Modifier.weight(1.2f)
                    )
                    OutlinedTextField(
                        value = tplAmt,
                        onValueChange = { tplAmt = it },
                        label = { Text(Strings.amountLabel(lang)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(0.8f)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        modifier = Modifier.weight(1f).clickable { tplCatMenuOpen = true },
                        shape = RoundedCornerShape(8.dp),
                        color = pal.cardAlt,
                        border = BorderStroke(1.dp, pal.border)
                    ) {
                        Text(
                            text = "${Strings.categoryLabel(lang)}: ${Strings.categoryLabelLocalized(tplCat, lang)} ▾",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = pal.text
                        )
                        androidx.compose.material3.DropdownMenu(
                            expanded = tplCatMenuOpen,
                            onDismissRequest = { tplCatMenuOpen = false }
                        ) {
                            tplCats.forEach { c ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("${FinanceCalculator.categoryIcon(c.name)} ${Strings.categoryLabelLocalized(c.name, lang)}") },
                                    onClick = {
                                        tplCat = c.name
                                        if (!tplIconCustom) {
                                            tplIconKey = FinanceCalculator.defaultIconKeyForCategory(c.name)
                                        }
                                        tplCatMenuOpen = false
                                    }
                                )
                            }
                        }
                    }
                    Surface(
                        modifier = Modifier.weight(1f).clickable { tplAccMenuOpen = true },
                        shape = RoundedCornerShape(8.dp),
                        color = pal.cardAlt,
                        border = BorderStroke(1.dp, pal.border)
                    ) {
                        val pickedAccLabel = activeAccounts.firstOrNull { it.id == tplAccId }?.name
                            ?: Strings.tr(lang, "الحساب النشط", "Active Account")
                        Text(
                            text = "${Strings.tr(lang, "الحساب", "Account")}: $pickedAccLabel ▾",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = pal.text
                        )
                        androidx.compose.material3.DropdownMenu(
                            expanded = tplAccMenuOpen,
                            onDismissRequest = { tplAccMenuOpen = false }
                        ) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(Strings.tr(lang, "الحساب النشط تلقائياً", "Active Account (Auto)")) },
                                onClick = {
                                    tplAccId = ""
                                    tplAccMenuOpen = false
                                }
                            )
                            activeAccounts.forEach { accOpt ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(accOpt.name) },
                                    onClick = {
                                        tplAccId = accOpt.id
                                        tplAccMenuOpen = false
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = Strings.tr(lang, "أيقونة القالب", "Template Icon"),
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.muted
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TEMPLATE_ICON_CHOICES.forEach { (key, glyph) ->
                        val selected = tplIconKey == key
                        Surface(
                            modifier = Modifier.clickable {
                                tplIconKey = key
                                tplIconCustom = true
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) pal.primarySoft else pal.cardAlt,
                            border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) pal.primary else pal.border)
                        ) {
                            Text(
                                text = glyph,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                NaqdiPrimaryButton(
                    text = Strings.tr(lang, "+ إضافة قالب سريع", "+ Add Quick Template"),
                    onClick = {
                        val a = MiniCalcEvaluator.normalize(tplAmt).toDoubleOrNull() ?: 0.0
                        if (tplName.isNotBlank() && a > 0) {
                            onAddTemplate(tplName, tplCat, a, tplType, tplAccId, tplIconKey)
                            tplName = ""
                            tplAmt = ""
                            tplIconCustom = false
                            tplIconKey = FinanceCalculator.defaultIconKeyForCategory(tplCat)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 3. Budget, Category Limits & Recurring
        item {
            AccordionCard(
                title = Strings.tr(lang, "3. الميزانية والحدود والتكرار الشهري", "3. Budget, Limits & Recurring"),
                expanded = openSection == "budget",
                onToggle = { openSection = if (openSection == "budget") "" else "budget" }
            ) {
                if (activeAccount == null) {
                    Text(Strings.tr(lang, "اختر حساباً أولاً.", "Select an account first."), color = pal.muted)
                } else {
                    var budgetStr by remember(activeAccount.id, activeAccount.budget) { mutableStateOf(activeAccount.budget.takeIf { it > 0 }?.toString() ?: "") }
                    val limitMap = remember(activeAccount.id, activeAccount.limits, state.cats.expense) {
                        mutableStateMapOf<String, String>().apply {
                            state.cats.expense.forEach { c ->
                                put(c.name, activeAccount.limits[c.name]?.takeIf { it > 0 }?.toString() ?: "")
                            }
                        }
                    }
                    OutlinedTextField(
                        value = budgetStr,
                        onValueChange = { budgetStr = it },
                        label = { Text(Strings.tr(lang, "الميزانية الشهرية لحساب (${activeAccount.name})", "Monthly Budget (${activeAccount.name})")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    state.cats.expense.forEach { c ->
                        OutlinedTextField(
                            value = limitMap[c.name] ?: "",
                            onValueChange = { limitMap[c.name] = it },
                            label = { Text("${Strings.tr(lang, "حد", "Limit")}: ${Strings.categoryLabelLocalized(c.name, lang)}") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    NaqdiPrimaryButton(
                        text = Strings.tr(lang, "حفظ الميزانية", "Save Budget & Limits"),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val b = MiniCalcEvaluator.normalize(budgetStr).toDoubleOrNull() ?: 0.0
                            val parsedLimits = limitMap.mapValues { (_, v) -> MiniCalcEvaluator.normalize(v).toDoubleOrNull() ?: 0.0 }.filterValues { it > 0 }
                            onUpdateBudgetAndLimits(b, parsedLimits)
                        }
                    )
                    if (activeAccount.rec.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(Strings.tr(lang, "المعاملات المتكررة شهرياً", "Monthly Recurring Rules"), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                        activeAccount.rec.forEach { r ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${Strings.categoryLabelLocalized(r.cat, lang)} (${maskAmountIfHidden(FinanceCalculator.moneyFormat(r.amount), state.hideBalances)}) • ${Strings.tr(lang, "يوم", "Day")} ${r.day}", color = pal.text)
                                IconButton(onClick = { onDeleteRecurringRule(activeAccount.id, r.id) }) {
                                    Icon(Icons.Default.Delete, null, tint = pal.danger)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Dashboard Sections Order & Visibility
        item {
            AccordionCard(
                title = Strings.tr(lang, "4. ترتيب وأقسام الصفحة الرئيسية", "4. Home Dashboard Sections"),
                expanded = openSection == "dash",
                onToggle = { openSection = if (openSection == "dash") "" else "dash" }
            ) {
                state.dashConfig.forEach { sec ->
                    val localizedSecLabel = when (sec.id) {
                        "stats" -> Strings.tr(lang, "إحصائيات الحساب والأرصدة", "Account Stats & Balances")
                        "expenseChart" -> Strings.tr(lang, "توزيع المصروفات حسب الفئة", "Expenses by Category")
                        "activityChart" -> Strings.tr(lang, "مخطط النشاط المالي", "Financial Activity Chart")
                        "latestTx" -> Strings.tr(lang, "أحدث المعاملات", "Recent Transactions")
                        "debts" -> Strings.tr(lang, "ملخص الديون والمستحقات", "Debts & Receivables Summary")
                        "goals" -> Strings.tr(lang, "أهداف الادخار", "Savings Goals")
                        "budget" -> Strings.tr(lang, "مؤشر الميزانية الشهرية", "Monthly Budget Tracker")
                        else -> sec.label
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(localizedSecLabel, color = pal.text, modifier = Modifier.weight(1f))
                        Row {
                            IconButton(onClick = { onMoveDashSection(sec.id, -1) }) { Icon(Icons.Default.ArrowUpward, null, tint = pal.muted, modifier = Modifier.size(18.dp)) }
                            IconButton(onClick = { onMoveDashSection(sec.id, 1) }) { Icon(Icons.Default.ArrowDownward, null, tint = pal.muted, modifier = Modifier.size(18.dp)) }
                            IconButton(onClick = { onToggleDashSection(sec.id) }) {
                                Icon(if (sec.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff, null, tint = if (sec.visible) pal.primary else pal.muted, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // 5. Security, PIN, Biometrics & SMS Control
        item {
            AccordionCard(
                title = Strings.tr(lang, "5. الأمان والقفل ورسائل SMS", "5. Security, PIN, Biometrics & SMS"),
                expanded = openSection == "security",
                onToggle = { openSection = if (openSection == "security") "" else "security" }
            ) {
                var currentPinInput by remember { mutableStateOf("") }
                var pinInput by remember { mutableStateOf("") }
                if (state.pin.isNotEmpty()) {
                    OutlinedTextField(
                        value = currentPinInput,
                        onValueChange = { raw ->
                            val digits = MiniCalcEvaluator.normalize(raw).filter { ch -> ch in '0'..'9' }
                            if (digits.length <= 8) currentPinInput = digits
                        },
                        label = { Text(Strings.tr(lang, "كود القفل الحالي (مطلوب للتغيير أو الإزالة)", "Current PIN (required to change/remove)")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { raw ->
                            val digits = MiniCalcEvaluator.normalize(raw).filter { ch -> ch in '0'..'9' }
                            if (digits.length <= 8) pinInput = digits
                        },
                        label = { Text(if (state.pin.isEmpty()) Strings.tr(lang, "تعيين كود قفل (4-8 أرقام)", "Set PIN (4-8 digits)") else Strings.tr(lang, "كود القفل الجديد (4-8 أرقام)", "New PIN (4-8 digits)")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    NaqdiPrimaryButton(text = Strings.save(lang), onClick = {
                        onSetPin(pinInput, currentPinInput)
                        pinInput = ""
                        currentPinInput = ""
                    })
                }
                if (state.pin.isNotEmpty()) {
                    TextButton(onClick = {
                        onClearPin(currentPinInput)
                        currentPinInput = ""
                    }) { Text(Strings.tr(lang, "إزالة كود القفل", "Remove PIN"), color = pal.danger) }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(Strings.tr(lang, "قفل البصمة التلقائي", "Biometric Lock"), color = pal.text)
                    Switch(checked = state.biometricLockEnabled, onCheckedChange = onToggleBiometric)
                }
                if (state.pin.isNotEmpty() || state.biometricLockEnabled) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        Strings.tr(lang, "مهلة إعادة القفل التلقائي في الخلفية:", "Auto-lock background timeout:"),
                        style = MaterialTheme.typography.labelMedium,
                        color = pal.muted
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            0 to Strings.tr(lang, "فوري", "Instant"),
                            30 to Strings.tr(lang, "30 ث", "30s"),
                            60 to Strings.tr(lang, "دقيقة", "1m"),
                            300 to Strings.tr(lang, "5 د", "5m")
                        ).forEach { (sec, label) ->
                            val selected = state.biometricTimeoutSec == sec
                            Surface(
                                modifier = Modifier.weight(1f).clickable { onSetBiometricTimeout(sec) },
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) pal.primarySoft else pal.cardAlt,
                                border = BorderStroke(1.dp, if (selected) pal.primary else pal.border)
                            ) {
                                Text(
                                    text = label,
                                    modifier = Modifier.padding(vertical = 6.dp),
                                    color = if (selected) pal.primary else pal.muted,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(Strings.tr(lang, "قراءة رسائل البنوك التلقائية (SMS)", "Automatic Bank SMS Sync"), color = pal.text)
                    Switch(
                        checked = smsStatus.masterEnabled && smsStatus.permissionGranted,
                        onCheckedChange = { enabled ->
                            if (enabled && !smsStatus.permissionGranted) {
                                if (smsStatus.disclosureAccepted) onRequestEnableSms() else showSmsDisclosure = true
                            } else {
                                onSetSmsMasterEnabled(enabled)
                            }
                        }
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = Strings.tr(
                            lang,
                            "أنماط رسائل SMS المتجاهلة: ${smsStatus.dismissedPatternCount}",
                            "Ignored SMS patterns: ${smsStatus.dismissedPatternCount}"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.muted
                    )
                    if (smsStatus.dismissedPatternCount > 0) {
                        TextButton(onClick = { showResetDismissedSmsConfirm = true }) {
                            Text(
                                text = Strings.tr(lang, "إعادة ضبط", "Reset"),
                                color = pal.primary,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }

        // 6. Cloud Sync, Backup & Danger Zone
        item {
            AccordionCard(
                title = Strings.tr(lang, "6. السحابة (Firebase) والنسخ الاحتياطي", "6. Cloud Sync (Firebase) & Backup"),
                expanded = openSection == "backup",
                onToggle = { openSection = if (openSection == "backup") "" else "backup" }
            ) {
                CloudSyncCard(
                    cloudState = cloudState,
                    lang = lang,
                    compact = true,
                    onSignInGoogle = onSignInGoogle,
                    onSignOut = onSignOutCloud,
                    onSyncNow = onSyncCloudNow,
                    onRestoreCloud = onRestoreCloudNow,
                    onMergeCloud = onMergeCloudNow,
                    onToggleAutoSync = onToggleAutoCloudSync
                )
                Spacer(Modifier.height(10.dp))
                NaqdiPrimaryButton(
                    text = "💾 ${Strings.tr(lang, "فتح شاشة النسخ الاحتياطي والاستيراد (JSON)", "Open JSON Backup & Import")}",
                    onClick = onOpenJsonBackup,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                NaqdiSecondaryButton(
                    text = "⚠️ ${Strings.tr(lang, "مسح جميع البيانات", "Reset All Data")}",
                    textColor = pal.danger,
                    onClick = { showClearConfirm = true },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun AccordionCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    NaqdiCard {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onToggle() },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = pal.text)
            Text(if (expanded) "▴" else "▾", color = pal.muted)
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}
