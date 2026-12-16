package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.SmsOriginValidator
import com.example.data.AccountModel
import com.example.data.AttachmentModel
import com.example.data.CategorySet
import com.example.data.FinanceCalculator
import com.example.data.MiniCalcEvaluator
import com.example.data.MtAccount
import com.example.data.NaqdiAppState
import com.example.data.SmsReviewItem
import com.example.data.TransactionModel
import com.example.ui.SmsPermissionStatus
import com.example.ui.components.AccountFormDialog
import com.example.ui.components.ConfirmDialog
import com.example.ui.components.ManageBanksDialog
import com.example.ui.components.NaqdiCard
import com.example.ui.components.NaqdiPrimaryButton
import com.example.ui.components.NaqdiSecondaryButton
import com.example.ui.components.RawSmsPreviewDialog
import com.example.ui.components.ReconcileDialog
import com.example.ui.components.SmallChip
import com.example.ui.components.SmsDisclosureDialog
import com.example.ui.components.StatTile
import com.example.ui.components.maskAmountIfHidden
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette

@Composable
fun AccountsScreen(
    state: NaqdiAppState,
    inspectAccId: String?,
    smsStatus: SmsPermissionStatus,
    onOpenInspect: (String?) -> Unit,
    onSelectAccount: (String) -> Unit,
    onSaveAccount: (
        editingId: String?,
        name: String,
        accountType: String,
        bankId: String?,
        last4: String,
        smsSyncEnabled: Boolean,
        autoReconcile: Boolean,
        openingBalance: Double
    ) -> Unit,
    onReconcileAccount: (String, Double) -> Unit,
    onArchiveAccount: (String, Boolean) -> Unit,
    onSoftDeleteAccount: (String) -> Unit,
    onRestoreAccount: (String) -> Unit,
    onPermanentlyDeleteAccount: (String) -> Unit,
    onMoveAccount: (String, Int) -> Unit,
    onRequestEnableSms: () -> Unit,
    onSyncSmsNow: () -> Unit,
    onGetRawSmsBody: (String) -> String,
    onApproveSmsReview: (
        ev: SmsReviewItem,
        targetAccId: String,
        bindBankId: String?,
        overrideType: String?,
        overrideAmount: Double?,
        overrideCategory: String?,
        overrideNote: String?
    ) -> Unit,
    onDismissSmsReview: (SmsReviewItem, Boolean) -> Unit,
    onSaveBank: (String?, String, String, String) -> Unit,
    onDeleteBank: (String) -> Unit,
    onAddPresetBank: (SmsOriginValidator.BankPreset) -> Unit,
    onAdoptMtBankBalance: (String) -> Unit,
    onIgnoreMtAlert: (String, String) -> Unit,
    onMatchMtBalance: (String, Double) -> Unit,
    onMigrateBankWallets: () -> Unit,
    onEditTx: (TransactionModel) -> Unit = {},
    onViewAttachments: (List<AttachmentModel>, Int) -> Unit = { _, _ -> }
) {
    val pal = LocalNaqdiPalette.current
    val lang = state.lang
    val cur = Strings.cur(lang)

    val activeAccounts = remember(state.accounts) { state.accounts.filter { !it.arch && !it.deleted } }
    val archivedAccounts = remember(state.accounts) { state.accounts.filter { it.arch && !it.deleted } }
    val deletedAccounts = remember(state.accounts) { state.accounts.filter { it.deleted } }
    val combinedReviewQueue = remember(state.smsReviewQueue, state.mt.reviewQueue) {
        (state.smsReviewQueue + state.mt.reviewQueue).distinctBy { it.id }
    }
    val hasLegacyBankWalletsNeedingMigration = remember(state.accounts, state.mt) {
        !state.mt.migratedV1 && state.accounts.any {
            !it.deleted && (it.accountType == "bank_wallet" || it.tx.any { t -> t.smsSource == "sms_auto" || t.smsFingerprint.isNotEmpty() })
        }
    }

    var reorderMode by remember { mutableStateOf(false) }
    var toolsExpanded by remember { mutableStateOf(false) }
    var listSubTab by remember { mutableStateOf("archived") } // archived | bin
    var showAccountForm by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<AccountModel?>(null) }
    var reconcileTarget by remember { mutableStateOf<AccountModel?>(null) }
    var permanentDeleteId by remember { mutableStateOf<String?>(null) }
    var showSmsDisclosure by remember { mutableStateOf(false) }
    var showManageBanks by remember { mutableStateOf(false) }
    var rawSmsPreviewText by remember { mutableStateOf<String?>(null) }
    var matchMtTarget by remember { mutableStateOf<MtAccount?>(null) }

    if (showAccountForm) {
        AccountFormDialog(
            editingAccount = editingAccount,
            banks = state.banks,
            lang = lang,
            onSave = { id, name, type, bId, l4, sync, autoRec, openBal ->
                onSaveAccount(id, name, type, bId, l4, sync, autoRec, openBal)
                showAccountForm = false
                editingAccount = null
            },
            onDismiss = {
                showAccountForm = false
                editingAccount = null
            }
        )
    }

    reconcileTarget?.let { acc ->
        val bal = FinanceCalculator.calcAccountStats(acc, "all").ledgerBal
        ReconcileDialog(
            accountName = acc.name,
            currentLedgerBal = bal,
            lang = lang,
            onConfirm = { actual ->
                onReconcileAccount(acc.id, actual)
                reconcileTarget = null
            },
            onDismiss = { reconcileTarget = null }
        )
    }

    permanentDeleteId?.let { delId ->
        ConfirmDialog(
            title = Strings.tr(lang, "حذف نهائي", "Permanent Delete"),
            message = Strings.tr(lang, "سيتم مسح الحساب وجميع معاملاته نهائياً بدون استرجاع.", "This account and all its transactions will be permanently deleted."),
            danger = true,
            lang = lang,
            onConfirm = {
                onPermanentlyDeleteAccount(delId)
                permanentDeleteId = null
            },
            onDismiss = { permanentDeleteId = null }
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

    if (showManageBanks) {
        ManageBanksDialog(
            banks = state.banks,
            lang = lang,
            onSaveBank = onSaveBank,
            onDeleteBank = onDeleteBank,
            onAddPresetBank = onAddPresetBank,
            onDismiss = { showManageBanks = false }
        )
    }

    rawSmsPreviewText?.let { raw ->
        RawSmsPreviewDialog(rawBody = raw, lang = lang, onDismiss = { rawSmsPreviewText = null })
    }

    matchMtTarget?.let { mtAcc ->
        var amtStr by remember(mtAcc) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { matchMtTarget = null },
            containerColor = pal.card,
            title = { Text(Strings.tr(lang, "مطابقة رصيد ${mtAcc.name}", "Match Balance: ${mtAcc.name}"), fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = amtStr,
                    onValueChange = { amtStr = it },
                    label = { Text(Strings.tr(lang, "أدخل الرصيد الحقيقي الحالي", "Real current balance")) },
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
                            onMatchMtBalance(mtAcc.id, v)
                            matchMtTarget = null
                        }
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { matchMtTarget = null }) { Text(Strings.cancel(lang), color = pal.muted) }
            }
        )
    }

    // Account Inspect Sub-view
    val inspected = inspectAccId?.let { id -> state.accounts.firstOrNull { it.id == id } }
    if (inspected != null) {
        AccountInspectView(
            account = inspected,
            mtAccount = state.mt.accounts.firstOrNull { it.linkedAccId == inspected.id },
            mtTxs = state.mt.tx,
            hideBalances = state.hideBalances,
            lang = lang,
            onBack = { onOpenInspect(null) },
            onSelectAndUse = {
                onSelectAccount(inspected.id)
                onOpenInspect(null)
            },
            onReconcile = { reconcileTarget = inspected },
            onEdit = {
                editingAccount = inspected
                showAccountForm = true
            },
            onEditTx = { tx ->
                onSelectAccount(inspected.id)
                onEditTx(tx)
            },
            onViewAttachments = onViewAttachments
        )
        return
    }

    val totalBalance = remember(activeAccounts) {
        activeAccounts.sumOf { FinanceCalculator.calcAccountStats(it, "all").ledgerBal }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(Strings.tr(lang, "الحسابات والأرصدة", "Accounts & Balances"), style = MaterialTheme.typography.headlineSmall, color = pal.text)
                Row {
                    IconButton(onClick = { reorderMode = !reorderMode }) {
                        Icon(Icons.Default.SwapVert, contentDescription = null, tint = if (reorderMode) pal.primary else pal.muted)
                    }
                    IconButton(onClick = {
                        editingAccount = null
                        showAccountForm = true
                    }) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = pal.primary)
                    }
                }
            }
        }

        // Total Balances Hero
        item {
            NaqdiCard(backgroundColor = pal.primarySoft, borderColor = pal.primary.copy(alpha = 0.35f)) {
                Text(Strings.tr(lang, "صافي الأرصدة النشطة (${activeAccounts.size} حساب)", "Total Active Net Worth (${activeAccounts.size})"), style = MaterialTheme.typography.labelMedium, color = pal.muted)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(totalBalance), state.hideBalances)} $cur",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    color = pal.primary
                )
            }
        }

        // SMS Permission Banner
        if (!smsStatus.permissionGranted) {
            item {
                NaqdiCard(backgroundColor = pal.cardAlt) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(Strings.tr(lang, "القراءة التلقائية لرسائل البنوك", "Automatic Bank SMS Sync"), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = pal.text)
                            Text(Strings.tr(lang, "فعّل إذن استقبال الرسائل لتسجيل خصومات وإيداعات البنوك تلقائياً.", "Enable RECEIVE_SMS to record bank & wallet alerts automatically."), style = MaterialTheme.typography.bodySmall, color = pal.muted)
                        }
                        NaqdiPrimaryButton(
                            text = Strings.tr(lang, "تفعيل", "Enable"),
                            onClick = {
                                if (smsStatus.disclosureAccepted) onRequestEnableSms() else showSmsDisclosure = true
                            }
                        )
                    }
                }
            }
        }

        // Migration banner for legacy bank wallets -> MoneyTracker
        if (hasLegacyBankWalletsNeedingMigration) {
            item {
                NaqdiCard(backgroundColor = pal.transferSoft, borderColor = pal.transfer.copy(alpha = 0.4f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(Strings.tr(lang, "ترقية متتبع الحسابات البنكية", "Upgrade Bank Tracker Sync"), fontWeight = FontWeight.Bold, color = pal.text)
                            Text(Strings.tr(lang, "ربط محافظك البنكية لمتابعة الفروقات وتنبيهات البنك بدقة.", "Link your bank wallets with real-time bank balance mismatch detection."), style = MaterialTheme.typography.bodySmall, color = pal.muted)
                        }
                        NaqdiPrimaryButton(text = Strings.tr(lang, "ترقية", "Upgrade"), onClick = onMigrateBankWallets)
                    }
                }
            }
        }

        // Pending SMS Review Queue
        if (combinedReviewQueue.isNotEmpty()) {
            item {
                Text(
                    text = Strings.tr(lang, "📩 رسائل بانتظار المراجعة (${combinedReviewQueue.size})", "📩 SMS Review Queue (${combinedReviewQueue.size})"),
                    style = MaterialTheme.typography.titleMedium,
                    color = pal.warning
                )
            }
            items(combinedReviewQueue, key = { "sms_${it.id}" }) { ev ->
                SmsReviewCard(
                    ev = ev,
                    accounts = activeAccounts,
                    mtAccounts = state.mt.accounts,
                    banks = state.banks,
                    cats = state.cats,
                    lang = lang,
                    onPreviewRaw = { rawSmsPreviewText = onGetRawSmsBody(ev.id) },
                    onApprove = onApproveSmsReview,
                    onDismiss = onDismissSmsReview
                )
            }
        }

        // Active Accounts List
        items(activeAccounts, key = { it.id }) { acc ->
            val stats = FinanceCalculator.calcAccountStats(acc, "all")
            val isSelected = acc.id == state.cur
            val linkedMt = state.mt.accounts.firstOrNull { it.linkedAccId == acc.id }
            val mtStats = linkedMt?.let { FinanceCalculator.calcMoneyTrackerAccountStats(it, state.mt.tx) }
            val mtAlert = if (linkedMt != null && mtStats != null) {
                FinanceCalculator.getMoneyTrackerAlert(linkedMt, mtStats.appBalance, mtStats.list)
            } else null

            NaqdiCard(
                borderColor = if (isSelected) pal.primary else pal.border,
                onClick = { onSelectAccount(acc.id) }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (acc.accountType == "bank_wallet") {
                                Icon(Icons.Default.AccountBalance, contentDescription = null, modifier = Modifier.size(16.dp), tint = pal.primary)
                            }
                            Text(acc.name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = pal.text)
                            if (isSelected) {
                                SmallChip(Strings.tr(lang, "نشط", "Active"), pal.primarySoft, pal.primary)
                            }
                        }
                        if (acc.last4.isNotEmpty()) {
                            Text("•••• ${acc.last4}", style = MaterialTheme.typography.labelSmall, color = pal.muted)
                        }
                    }

                    Text(
                        text = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(stats.ledgerBal), state.hideBalances)} $cur",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (stats.ledgerBal < 0) pal.danger else pal.primary
                    )
                }

                // Bank mismatch alert if applicable
                if (mtAlert != null && mtAlert.showWarning && linkedMt != null) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = pal.warningSoft,
                        border = BorderStroke(1.dp, pal.warning.copy(alpha = 0.5f))
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = Strings.tr(
                                    lang,
                                    "⚠ فرق في رصيد البنك (${maskAmountIfHidden(FinanceCalculator.moneyFormat(mtAlert.bankBalance ?: 0.0), state.hideBalances)} vs ${maskAmountIfHidden(FinanceCalculator.moneyFormat(mtStats?.appBalance ?: 0.0), state.hideBalances)})",
                                    "⚠ Bank balance mismatch (${maskAmountIfHidden(FinanceCalculator.moneyFormat(mtAlert.bankBalance ?: 0.0), state.hideBalances)} vs ${maskAmountIfHidden(FinanceCalculator.moneyFormat(mtStats?.appBalance ?: 0.0), state.hideBalances)})"
                                ),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = pal.text
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                NaqdiPrimaryButton(
                                    text = Strings.tr(lang, "اعتماد رصيد البنك", "Adopt Bank"),
                                    onClick = { onAdoptMtBankBalance(linkedMt.id) },
                                    modifier = Modifier.weight(1f)
                                )
                                NaqdiSecondaryButton(
                                    text = Strings.tr(lang, "مطابقة", "Match"),
                                    onClick = { matchMtTarget = linkedMt }
                                )
                                TextButton(onClick = {
                                    mtAlert.latestTx?.id?.let { txId -> onIgnoreMtAlert(linkedMt.id, txId) }
                                }) {
                                    Text(Strings.tr(lang, "تجاهل", "Ignore"), color = pal.muted)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (reorderMode) {
                        Row {
                            IconButton(onClick = { onMoveAccount(acc.id, -1) }) {
                                Icon(Icons.Default.ArrowUpward, contentDescription = null, tint = pal.primary)
                            }
                            IconButton(onClick = { onMoveAccount(acc.id, 1) }) {
                                Icon(Icons.Default.ArrowDownward, contentDescription = null, tint = pal.primary)
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { onOpenInspect(acc.id) }) {
                                Text(Strings.tr(lang, "كشف", "Inspect"), color = pal.primary)
                            }
                            TextButton(onClick = { reconcileTarget = acc }) {
                                Text(Strings.tr(lang, "تسوية", "Reconcile"), color = pal.transfer)
                            }
                        }
                    }

                    Row {
                        IconButton(onClick = {
                            editingAccount = acc
                            showAccountForm = true
                        }) {
                            Icon(Icons.Default.Edit, contentDescription = null, tint = pal.muted, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { onArchiveAccount(acc.id, true) }) {
                            Icon(Icons.Default.Archive, contentDescription = null, tint = pal.muted, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { onSoftDeleteAccount(acc.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = pal.danger.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Collapsible Tools & Archived / Recycle Bin
        item {
            NaqdiCard {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { toolsExpanded = !toolsExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = Strings.tr(lang, "أدوات SMS والبنوك والأرشيف", "SMS Tools, Banks & Archive"),
                        style = MaterialTheme.typography.titleMedium,
                        color = pal.text
                    )
                    Text(if (toolsExpanded) "▴" else "▾", color = pal.muted)
                }

                if (toolsExpanded) {
                    Spacer(Modifier.height(10.dp))
                    NaqdiSecondaryButton(
                        text = Strings.tr(lang, "فحص رسائل SMS", "Sync SMS Now"),
                        onClick = onSyncSmsNow,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    NaqdiSecondaryButton(
                        text = "🏦 ${Strings.tr(lang, "إدارة البنوك والمرسلين (${state.banks.size})", "Manage Banks (${state.banks.size})")}",
                        onClick = { showManageBanks = true },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "archived" to "${Strings.tr(lang, "المؤرشفة", "Archived")} (${archivedAccounts.size})",
                            "bin" to "${Strings.tr(lang, "سلة المحذوفات", "Recycle Bin")} (${deletedAccounts.size})"
                        ).forEach { (k, lbl) ->
                            val sel = listSubTab == k
                            Surface(
                                modifier = Modifier.weight(1f).clickable { listSubTab = k },
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) pal.primarySoft else pal.cardAlt,
                                border = BorderStroke(1.dp, if (sel) pal.primary else pal.border)
                            ) {
                                Text(lbl, modifier = Modifier.padding(9.dp), style = MaterialTheme.typography.labelMedium, color = if (sel) pal.primary else pal.muted)
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    val subList = if (listSubTab == "archived") archivedAccounts else deletedAccounts
                    if (subList.isEmpty()) {
                        Text(Strings.tr(lang, "لا توجد عناصر هنا.", "No accounts here."), style = MaterialTheme.typography.bodySmall, color = pal.muted)
                    } else {
                        subList.forEach { acc ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(acc.name, color = pal.text, modifier = Modifier.weight(1f))
                                if (listSubTab == "archived") {
                                    Row {
                                        IconButton(onClick = { onArchiveAccount(acc.id, false) }) {
                                            Icon(Icons.Default.Unarchive, contentDescription = null, tint = pal.primary)
                                        }
                                        IconButton(onClick = { onSoftDeleteAccount(acc.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = null, tint = pal.danger)
                                        }
                                    }
                                } else {
                                    Row {
                                        IconButton(onClick = { onRestoreAccount(acc.id) }) {
                                            Icon(Icons.Default.Restore, contentDescription = null, tint = pal.primary)
                                        }
                                        IconButton(onClick = { permanentDeleteId = acc.id }) {
                                            Icon(Icons.Default.Delete, contentDescription = null, tint = pal.danger)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmsReviewCard(
    ev: SmsReviewItem,
    accounts: List<AccountModel>,
    mtAccounts: List<MtAccount>,
    banks: List<SmsOriginValidator.BankRecord>,
    cats: CategorySet,
    lang: String,
    onPreviewRaw: () -> Unit,
    onApprove: (SmsReviewItem, String, String?, String?, Double?, String?, String?) -> Unit,
    onDismiss: (SmsReviewItem, Boolean) -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val initialAccId = remember(ev.id, accounts, mtAccounts) {
        val cand = ev.candidateAccountId
        val fromCand = when {
            cand.isNullOrBlank() -> null
            accounts.any { it.id == cand } -> cand
            cand.startsWith("mt_") -> mtAccounts.firstOrNull { it.id == cand.removePrefix("mt_") }?.linkedAccId
                ?.takeIf { lid -> accounts.any { it.id == lid } }
            else -> null
        }
        val fromBank = if (fromCand == null) {
            val bId = ev.institutionId ?: ev.candidateBankId
            if (!bId.isNullOrBlank()) {
                val mask = ev.maskedIdentifier.orEmpty()
                accounts.firstOrNull { it.bankId == bId && mask.isNotEmpty() && it.last4 == mask }?.id
                    ?: accounts.firstOrNull { it.bankId == bId }?.id
            } else null
        } else null
        fromCand ?: fromBank ?: accounts.firstOrNull()?.id.orEmpty()
    }
    var targetAccId by remember(ev.id, initialAccId) { mutableStateOf(initialAccId) }
    var accMenuOpen by remember { mutableStateOf(false) }
    var catMenuOpen by remember { mutableStateOf(false) }
    var bankMenuOpen by remember { mutableStateOf(false) }
    var editingFields by remember(ev.id) {
        mutableStateOf(ev.reason.contains("foreign_currency", true) || (ev.amount ?: 0.0) <= 0.0)
    }
    var amtStr by remember(ev.id) { mutableStateOf(ev.amount?.toString() ?: "") }
    var noteStr by remember(ev.id) { mutableStateOf(ev.summaryNoteAr) }
    var selectedCat by remember(ev.id) { mutableStateOf("") } // empty = let smart categorizer / merchant history decide
    var txType by remember(ev.id) {
        mutableStateOf(
            when (ev.txType) {
                "income", "transfer" -> ev.txType
                else -> "expense"
            }
        )
    }
    var bindBankId by remember(ev.id) {
        mutableStateOf(ev.candidateBankId ?: ev.institutionId)
    }

    val availableCats = when (txType) {
        "income" -> cats.income.map { it.name }
        "transfer" -> listOf("تحويل") + cats.expense.map { it.name }
        else -> cats.expense.map { it.name }
    }

    NaqdiCard(borderColor = pal.warning) {
        Text(
            text = ev.reviewPromptAr ?: ev.candidateBankName ?: ev.canonicalSender ?: ev.rawOriginatingAddress,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = pal.text
        )
        Text(
            text = "${Strings.txTypeLabel(txType, ev.transferDir, lang)} • ${ev.amount?.let { FinanceCalculator.moneyFormat(it) } ?: "-"} ${ev.currency} • ${ev.txDateIso}",
            style = MaterialTheme.typography.bodySmall,
            color = pal.primary
        )
        // Intelligence diagnostic badges (arithmetic verification, post-balance, foreign currency, card mask)
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (ev.arithmeticStatus) {
                "MATCH" -> SmallChip(Strings.tr(lang, "✓ تطابق حسابي", "✓ Math Match"), pal.primarySoft, pal.primary)
                "MISMATCH" -> SmallChip(Strings.tr(lang, "⚠ فرق رصيد", "⚠ Balance Diff"), pal.dangerSoft, pal.danger)
            }
            if (!ev.currency.equals("EGP", ignoreCase = true)) {
                SmallChip("💱 ${ev.currency}", pal.warningSoft, pal.warning)
            }
            if (!ev.maskedIdentifier.isNullOrBlank()) {
                SmallChip("••••${ev.maskedIdentifier}", pal.cardAlt, pal.muted)
            }
            ev.postBalanceSnapshot?.let { snap ->
                SmallChip("${Strings.tr(lang, "رصيد:", "Bal:")} ${FinanceCalculator.moneyFormat(snap)}", pal.cardAlt, pal.muted)
            }
        }
        if (!ev.reviewReasonAr.isNullOrBlank() && ev.reviewReasonAr != ev.reviewPromptAr) {
            Text(ev.reviewReasonAr, style = MaterialTheme.typography.labelSmall, color = pal.warning)
        }
        if (ev.summaryNoteAr.isNotBlank()) {
            Text(ev.summaryNoteAr, style = MaterialTheme.typography.bodySmall, color = pal.muted)
        }

        if (editingFields) {
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "expense" to Strings.expense(lang),
                    "income" to Strings.income(lang),
                    "transfer" to Strings.transfer(lang)
                ).forEach { (t, lbl) ->
                    val sel = txType == t
                    Surface(
                        modifier = Modifier.weight(1f).clickable {
                            txType = t
                            selectedCat = ""
                        },
                        shape = RoundedCornerShape(8.dp),
                        color = if (sel) pal.primarySoft else pal.cardAlt,
                        border = BorderStroke(1.dp, if (sel) pal.primary else pal.border)
                    ) {
                        Text(
                            text = lbl,
                            modifier = Modifier.padding(vertical = 7.dp, horizontal = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (sel) pal.primary else pal.muted
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = amtStr,
                onValueChange = { amtStr = it },
                label = {
                    Text(
                        if (!ev.currency.equals("EGP", ignoreCase = true)) {
                            Strings.tr(lang, "المبلغ المعادل بالجنيه", "Amount in EGP")
                        } else Strings.amountLabel(lang)
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { catMenuOpen = true },
                shape = RoundedCornerShape(8.dp),
                color = pal.cardAlt,
                border = BorderStroke(1.dp, pal.border)
            ) {
                val catDisplay = selectedCat.ifBlank { Strings.tr(lang, "تصنيف ذكي تلقائي", "Smart Auto Category") }
                Text(
                    text = "${Strings.categoryLabel(lang)}: $catDisplay ▾",
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.text
                )
                DropdownMenu(expanded = catMenuOpen, onDismissRequest = { catMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(Strings.tr(lang, "تصنيف ذكي تلقائي", "Smart Auto Category")) },
                        onClick = {
                            selectedCat = ""
                            catMenuOpen = false
                        }
                    )
                    availableCats.distinct().forEach { cName ->
                        DropdownMenuItem(
                            text = { Text("${FinanceCalculator.categoryIcon(cName)} ${Strings.categoryLabelLocalized(cName, lang)}") },
                            onClick = {
                                selectedCat = cName
                                catMenuOpen = false
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = noteStr,
                onValueChange = { noteStr = it },
                label = { Text(Strings.noteLabel(lang)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (banks.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { bankMenuOpen = true },
                    shape = RoundedCornerShape(8.dp),
                    color = pal.cardAlt,
                    border = BorderStroke(1.dp, pal.border)
                ) {
                    val bName = bindBankId?.let { id -> banks.firstOrNull { it.id == id }?.name }
                        ?: Strings.tr(lang, "بدون ربط مرسل ببنك", "Do not bind sender to bank")
                    Text(
                        text = "${Strings.tr(lang, "ربط المرسل ببنك", "Bind sender to bank")}: $bName ▾",
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.text
                    )
                    DropdownMenu(expanded = bankMenuOpen, onDismissRequest = { bankMenuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(Strings.tr(lang, "بدون ربط", "None")) },
                            onClick = {
                                bindBankId = null
                                bankMenuOpen = false
                            }
                        )
                        banks.forEach { b ->
                            DropdownMenuItem(
                                text = { Text(b.name) },
                                onClick = {
                                    bindBankId = b.id
                                    bankMenuOpen = false
                                }
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        if (accounts.isNotEmpty()) {
            val accName = accounts.firstOrNull { it.id == targetAccId }?.name ?: accounts.first().name
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { accMenuOpen = true },
                shape = RoundedCornerShape(8.dp),
                color = pal.cardAlt,
                border = BorderStroke(1.dp, pal.border)
            ) {
                Text(
                    text = "${Strings.tr(lang, "تسجيل في", "Target Account")}: $accName ▾",
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.text
                )
                DropdownMenu(expanded = accMenuOpen, onDismissRequest = { accMenuOpen = false }) {
                    accounts.forEach { a ->
                        DropdownMenuItem(
                            text = { Text(a.name) },
                            onClick = {
                                targetAccId = a.id
                                accMenuOpen = false
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        val parsedAmt = MiniCalcEvaluator.normalize(amtStr).toDoubleOrNull()
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NaqdiPrimaryButton(
                text = Strings.tr(lang, "اعتماد وتعلّم", "Approve"),
                enabled = targetAccId.isNotEmpty() && ((parsedAmt ?: ev.amount ?: 0.0) > 0.0),
                onClick = {
                    val resolvedAcc = accounts.firstOrNull { it.id == targetAccId }?.id
                        ?: accounts.firstOrNull()?.id.orEmpty()
                    onApprove(
                        ev,
                        resolvedAcc,
                        bindBankId,
                        txType,
                        parsedAmt,
                        selectedCat.takeIf { it.isNotBlank() },
                        noteStr
                    )
                },
                modifier = Modifier.weight(1f)
            )
            NaqdiSecondaryButton(
                text = Strings.tr(lang, if (editingFields) "إخفاء" else "تعديل", if (editingFields) "Done" else "Edit"),
                onClick = { editingFields = !editingFields }
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onPreviewRaw) {
                Text(Strings.tr(lang, "عرض نص الرسالة", "View SMS"), color = pal.transfer)
            }
            TextButton(onClick = { onDismiss(ev, false) }) {
                Text(Strings.tr(lang, "تجاهل", "Dismiss"), color = pal.muted)
            }
            TextButton(onClick = { onDismiss(ev, true) }) {
                Text(Strings.tr(lang, "حظر المرسل", "Never Ask"), color = pal.danger)
            }
        }
    }
}

@Composable
private fun AccountInspectView(
    account: AccountModel,
    mtAccount: MtAccount?,
    mtTxs: List<com.example.data.MtTransaction>,
    hideBalances: Boolean,
    lang: String,
    onBack: () -> Unit,
    onSelectAndUse: () -> Unit,
    onReconcile: () -> Unit,
    onEdit: () -> Unit,
    onEditTx: (TransactionModel) -> Unit = {},
    onViewAttachments: (List<AttachmentModel>, Int) -> Unit = { _, _ -> }
) {
    val pal = LocalNaqdiPalette.current
    val cur = Strings.cur(lang)
    val stats = FinanceCalculator.calcAccountStats(account, "all")
    val recentTxs = account.tx.sortedWith(compareByDescending<com.example.data.TransactionModel> { it.date }.thenByDescending { it.createdAtMs }).take(15)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = pal.text)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(account.name, style = MaterialTheme.typography.titleLarge, color = pal.text)
                    Text(
                        text = if (account.accountType == "bank_wallet") Strings.tr(lang, "حساب بنكي مرتبط بـ SMS", "Bank / SMS Wallet") else Strings.tr(lang, "حساب يدوي", "Manual Account"),
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.muted
                    )
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = null, tint = pal.primary)
                }
            }
        }

        item {
            NaqdiCard(backgroundColor = pal.primarySoft) {
                Text(Strings.tr(lang, "الرصيد التراكمي", "Ledger Balance"), style = MaterialTheme.typography.labelMedium, color = pal.muted)
                Text(
                    text = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(stats.ledgerBal), hideBalances)} $cur",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    color = pal.primary
                )
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile(Strings.tr(lang, "إجمالي الدخل", "Total Income"), "${maskAmountIfHidden(FinanceCalculator.moneyFormat(stats.inc), hideBalances)} $cur", pal.primary, Modifier.weight(1f))
                    StatTile(Strings.tr(lang, "إجمالي المصروف", "Total Expense"), "${maskAmountIfHidden(FinanceCalculator.moneyFormat(stats.exp), hideBalances)} $cur", pal.danger, Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NaqdiPrimaryButton(text = Strings.tr(lang, "تعيين كحساب نشط", "Set Active"), onClick = onSelectAndUse, modifier = Modifier.weight(1f))
                    NaqdiSecondaryButton(text = Strings.tr(lang, "تسوية الرصيد", "Reconcile"), onClick = onReconcile, modifier = Modifier.weight(1f))
                }
            }
        }

        if (mtAccount != null) {
            val mtStats = FinanceCalculator.calcMoneyTrackerAccountStats(mtAccount, mtTxs)
            item {
                NaqdiCard {
                    Text(Strings.tr(lang, "سجل المراقبة البنكية (${mtStats.txCount})", "Bank Tracker Ledger (${mtStats.txCount})"), style = MaterialTheme.typography.titleMedium, color = pal.text)
                    Text(
                        text = "${Strings.tr(lang, "رصيد المتتبع:", "Tracker balance:")} ${maskAmountIfHidden(FinanceCalculator.moneyFormat(mtStats.appBalance), hideBalances)} ${mtAccount.currency}",
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.primary
                    )
                }
            }
        }

        item {
            Text(Strings.tr(lang, "أحدث حركات الحساب (${recentTxs.size})", "Recent Account Activity (${recentTxs.size})"), style = MaterialTheme.typography.titleMedium, color = pal.text)
        }

        items(recentTxs, key = { it.id }) { tx ->
            NaqdiCard {
                TransactionRowItem(
                    tx = tx,
                    lang = lang,
                    hideBalances = hideBalances,
                    onClick = { onEditTx(tx) },
                    onAttachmentClick = { idx ->
                        if (tx.attachments.isNotEmpty()) onViewAttachments(tx.attachments, idx)
                    }
                )
            }
        }
    }
}
