package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.AccountModel
import com.example.data.AttachmentModel
import com.example.data.CalcEvalResult
import com.example.data.CategorySet
import com.example.data.FinanceCalculator
import com.example.data.MiniCalcEvaluator
import com.example.data.QuickTemplate
import com.example.data.TransactionModel
import com.example.ui.SplitLineInput
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionSheet(
    lang: String,
    initialMode: String,
    editingTx: TransactionModel?,
    activeAccount: AccountModel,
    otherAccounts: List<AccountModel>,
    categories: CategorySet,
    templates: List<QuickTemplate>,
    voiceResultFlow: SharedFlow<String>,
    onReadUriAsAttachment: suspend (android.net.Uri) -> AttachmentModel?,
    onLaunchingSystemPicker: () -> Unit = {},
    onSystemPickerReturned: () -> Unit = {},
    onRequestVoice: () -> Unit,
    onSaveStandard: (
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
        sourceAccountId: String?
    ) -> Unit,
    onSaveSplit: (
        type: String,
        totalAmount: Double,
        dateIso: String,
        note: String,
        splits: List<SplitLineInput>,
        attachments: List<AttachmentModel>,
        sourceAccountId: String?
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val allActiveAccounts = remember(activeAccount, otherAccounts) {
        (listOf(activeAccount) + otherAccounts).distinctBy { it.id }
    }

    var selectedAccountId by remember(editingTx, activeAccount.id) { mutableStateOf(activeAccount.id) }
    var accountMenuOpen by remember { mutableStateOf(false) }
    val chosenAccount = remember(selectedAccountId, allActiveAccounts) {
        allActiveAccounts.firstOrNull { it.id == selectedAccountId } ?: activeAccount
    }
    val transferOtherAccounts = remember(chosenAccount, allActiveAccounts) {
        allActiveAccounts.filter { it.id != chosenAccount.id }
    }

    var txType by remember(editingTx, initialMode) { mutableStateOf(editingTx?.type ?: initialMode) }
    var amountStr by remember(editingTx) { mutableStateOf(editingTx?.amount?.let { if (it > 0) MiniCalcEvaluator.formatForAmountField(it) else "" } ?: "") }
    var calcOpen by remember(editingTx) { mutableStateOf(false) }
    var calcExpr by remember(editingTx) { mutableStateOf("") }
    val keyboardController = LocalSoftwareKeyboardController.current
    var selectedCat by remember(editingTx, initialMode) {
        mutableStateOf(
            editingTx?.cat ?: when (editingTx?.type ?: initialMode) {
                "transfer" -> "تحويل"
                "income" -> categories.income.firstOrNull()?.name ?: "راتب"
                else -> categories.expense.firstOrNull()?.name ?: "عام"
            }
        )
    }
    var dateIso by remember(editingTx) { mutableStateOf(editingTx?.date?.ifBlank { FinanceCalculator.todayIso() } ?: FinanceCalculator.todayIso()) }
    var note by remember(editingTx) { mutableStateOf(editingTx?.note ?: "") }

    // Transfer state
    var transferScope by remember(editingTx) {
        mutableStateOf(
            editingTx?.transferScope?.ifBlank { null } ?: if (otherAccounts.isNotEmpty()) "internal" else "external"
        )
    }
    var transferDir by remember(editingTx) { mutableStateOf(editingTx?.dir?.ifBlank { "out" } ?: "out") }
    var targetAccId by remember(editingTx, otherAccounts) {
        mutableStateOf(
            editingTx?.let { if (it.dir == "in") it.fromAccId else it.toAccId }?.ifBlank { null }
                ?: otherAccounts.firstOrNull()?.id.orEmpty()
        )
    }
    var externalParty by remember(editingTx) { mutableStateOf(editingTx?.externalParty ?: "") }
    var makeRecurring by remember { mutableStateOf(false) }

    // Split state
    var splitEnabled by remember { mutableStateOf(false) }
    val splitLines = remember {
        mutableStateListOf(
            SplitLineInput("عام", 0.0, ""),
            SplitLineInput("عام", 0.0, "")
        )
    }

    // Attachments
    val attachments = remember(editingTx) {
        mutableStateListOf<AttachmentModel>().apply {
            editingTx?.attachments?.let { addAll(it) }
        }
    }
    var isImportingAttachments by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        onSystemPickerReturned()
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            isImportingAttachments = true
            try {
                for (u in uris) {
                    if (attachments.size >= 5) break
                    onReadUriAsAttachment(u)?.let { attachments.add(it) }
                }
            } finally {
                isImportingAttachments = false
            }
        }
    }

    LaunchedEffect(voiceResultFlow) {
        voiceResultFlow.collect { spoken ->
            note = if (note.isBlank()) spoken else "$note $spoken"
            if (txType == "expense" || txType == "income") {
                FinanceCalculator.suggestCategoryForNote(note, txType)?.let { selectedCat = it }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = pal.card
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (editingTx != null) Strings.editMovement(lang) else Strings.newMovement(lang),
                    style = MaterialTheme.typography.titleLarge,
                    color = pal.text
                )
                if (editingTx == null && allActiveAccounts.size > 1) {
                    Surface(
                        modifier = Modifier.clickable { accountMenuOpen = true },
                        shape = RoundedCornerShape(8.dp),
                        color = pal.primarySoft,
                        border = BorderStroke(1.dp, pal.primary.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = "${chosenAccount.name} ▾",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = pal.primary
                        )
                        DropdownMenu(expanded = accountMenuOpen, onDismissRequest = { accountMenuOpen = false }) {
                            allActiveAccounts.forEach { accOpt ->
                                DropdownMenuItem(
                                    text = { Text(accOpt.name) },
                                    onClick = {
                                        selectedAccountId = accOpt.id
                                        if (targetAccId == accOpt.id) {
                                            targetAccId = allActiveAccounts.firstOrNull { it.id != accOpt.id }?.id.orEmpty()
                                        }
                                        accountMenuOpen = false
                                    }
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = chosenAccount.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = pal.primary
                    )
                }
            }

            // Quick templates (Expense & Income with Category & Account pre-fill, only when adding)
            if (editingTx == null && templates.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = Strings.tr(lang, "القوالب السريعة (مصروفات وإيرادات)", "Quick Templates (Expense & Income)"),
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.muted
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        templates.forEach { tpl ->
                            val isInc = tpl.type == "income"
                            val accentColor = if (isInc) pal.primary else pal.danger
                            val bgTint = if (isInc) pal.primarySoft else pal.dangerSoft
                            val linkedAccName = allActiveAccounts.firstOrNull { it.id == tpl.accountId }?.name
                            val subMeta = listOfNotNull(
                                Strings.categoryLabelLocalized(tpl.cat, lang),
                                linkedAccName
                            ).joinToString(" · ")
                            val tplIcon = FinanceCalculator.resolveTemplateIcon(tpl.icon, tpl.cat)
                            Surface(
                                modifier = Modifier.clickable {
                                    txType = if (isInc) "income" else "expense"
                                    selectedCat = tpl.cat.ifBlank { if (isInc) "راتب" else "عام" }
                                    val tplAmtFormatted = MiniCalcEvaluator.formatForAmountField(tpl.amount)
                                    amountStr = tplAmtFormatted
                                    if (calcOpen) calcExpr = tplAmtFormatted
                                    note = tpl.name
                                    splitEnabled = false
                                    if (tpl.accountId.isNotBlank() && allActiveAccounts.any { it.id == tpl.accountId }) {
                                        selectedAccountId = tpl.accountId
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = bgTint,
                                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(7.dp),
                                        color = pal.card,
                                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.25f))
                                    ) {
                                        Text(
                                            text = tplIcon,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "${if (isInc) "+" else "-"}${FinanceCalculator.moneyFormat(tpl.amount)} · ${tpl.name}",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = accentColor
                                        )
                                        Text(
                                            text = subMeta,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = pal.muted
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Type Toggle: Expense / Income / Transfer
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val types = listOf(
                    "expense" to Strings.expense(lang),
                    "income" to Strings.income(lang),
                    "transfer" to Strings.transfer(lang)
                )
                for ((tKey, tLabel) in types) {
                    val active = txType == tKey
                    Surface(
                        modifier = Modifier.weight(1f).clickable {
                            txType = tKey
                            selectedCat = when (tKey) {
                                "transfer" -> "تحويل"
                                "income" -> categories.income.firstOrNull()?.name ?: "راتب"
                                else -> categories.expense.firstOrNull()?.name ?: "عام"
                            }
                            if (tKey == "transfer") {
                                splitEnabled = false
                                calcOpen = false
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = when {
                            active && tKey == "expense" -> pal.dangerSoft
                            active && tKey == "income" -> pal.primarySoft
                            active && tKey == "transfer" -> pal.transferSoft
                            else -> pal.cardAlt
                        },
                        border = BorderStroke(
                            1.5.dp,
                            when {
                                active && tKey == "expense" -> pal.danger
                                active && tKey == "income" -> pal.primary
                                active && tKey == "transfer" -> pal.transfer
                                else -> pal.border
                            }
                        )
                    ) {
                        Text(
                            text = tLabel,
                            modifier = Modifier.padding(vertical = 10.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = when {
                                active && tKey == "expense" -> pal.danger
                                active && tKey == "income" -> pal.primary
                                active && tKey == "transfer" -> pal.transfer
                                else -> pal.muted
                            }
                        )
                    }
                }
            }

            // Amount field + collapsible mini-calculator toggle (Expense & Income)
            val showCalcToggle = txType == "expense" || txType == "income"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { next ->
                        amountStr = next
                        if (calcOpen) {
                            calcExpr = MiniCalcEvaluator.seedFromAmount(next)
                        }
                    },
                    label = { Text("${Strings.amountLabel(lang)} (${Strings.cur(lang)})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                if (showCalcToggle) {
                    Surface(
                        modifier = Modifier
                            .size(52.dp)
                            .clickable {
                                if (!calcOpen) {
                                    keyboardController?.hide()
                                    calcExpr = MiniCalcEvaluator.seedFromAmount(amountStr)
                                    calcOpen = true
                                } else {
                                    calcOpen = false
                                }
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = if (calcOpen) pal.primarySoft else pal.cardAlt,
                        border = BorderStroke(1.2.dp, if (calcOpen) pal.primary else pal.border)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Calculate,
                                contentDescription = Strings.tr(lang, "آلة حاسبة مصغّرة", "Mini calculator"),
                                tint = if (calcOpen) pal.primary else pal.muted
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = calcOpen && showCalcToggle,
                enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
            ) {
                MiniAmountCalculator(
                    expression = calcExpr,
                    lang = lang,
                    onExpressionChange = { calcExpr = it },
                    onApplyResult = { formatted, closeAfter ->
                        amountStr = formatted
                        if (closeAfter) calcOpen = false
                    }
                )
            }

            // Note + Voice input (placed directly below Amount for fast entry & live smart category suggestion)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = note,
                    onValueChange = {
                        note = it
                        if (editingTx == null && (txType == "expense" || txType == "income") && !splitEnabled) {
                            FinanceCalculator.suggestCategoryForNote(it, txType)?.let { sug -> selectedCat = sug }
                        }
                    },
                    label = { Text(Strings.noteLabel(lang)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRequestVoice) {
                    Icon(Icons.Default.Mic, contentDescription = Strings.tr(lang, "إدخال صوتي", "Voice input"), tint = pal.primary)
                }
            }

            // Transfer specific controls
            if (txType == "transfer") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "internal" to Strings.tr(lang, "بين حساباتي", "Internal"),
                        "external" to Strings.tr(lang, "تحويل خارجي", "External")
                    ).forEach { (sc, lbl) ->
                        val sel = transferScope == sc
                        Surface(
                            modifier = Modifier.weight(1f).clickable { transferScope = sc },
                            shape = RoundedCornerShape(10.dp),
                            color = if (sel) pal.transferSoft else pal.cardAlt,
                            border = BorderStroke(1.dp, if (sel) pal.transfer else pal.border)
                        ) {
                            Text(
                                text = lbl,
                                modifier = Modifier.padding(vertical = 8.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (sel) pal.transfer else pal.muted
                            )
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "out" to Strings.tr(lang, "صادر (من الحساب)", "Outgoing"),
                        "in" to Strings.tr(lang, "وارد (إلى الحساب)", "Incoming")
                    ).forEach { (dir, lbl) ->
                        val sel = transferDir == dir
                        Surface(
                            modifier = Modifier.weight(1f).clickable { transferDir = dir },
                            shape = RoundedCornerShape(10.dp),
                            color = if (sel) pal.primarySoft else pal.cardAlt,
                            border = BorderStroke(1.dp, if (sel) pal.primary else pal.border)
                        ) {
                            Text(
                                text = lbl,
                                modifier = Modifier.padding(vertical = 8.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (sel) pal.primary else pal.muted
                            )
                        }
                    }
                }

                if (transferScope == "internal") {
                    if (transferOtherAccounts.isEmpty()) {
                        Text(
                            text = Strings.tr(lang, "أنشئ حساباً ثانياً للتحويل الداخلي أو اختر تحويل خارجي.", "Create another account for internal transfers or choose External."),
                            style = MaterialTheme.typography.bodyMedium,
                            color = pal.danger
                        )
                    } else {
                        LaunchedEffect(transferOtherAccounts) {
                            if (transferOtherAccounts.none { it.id == targetAccId }) {
                                targetAccId = transferOtherAccounts.firstOrNull()?.id.orEmpty()
                            }
                        }
                        var accMenuOpen by remember { mutableStateOf(false) }
                        val selAccName = transferOtherAccounts.firstOrNull { it.id == targetAccId }?.name ?: transferOtherAccounts.first().name
                        Column {
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable { accMenuOpen = true },
                                shape = RoundedCornerShape(10.dp),
                                color = pal.cardAlt,
                                border = BorderStroke(1.dp, pal.border)
                            ) {
                                Text(
                                    text = "${Strings.tr(lang, "الحساب الآخر", "Counterparty Account")}: $selAccName",
                                    modifier = Modifier.padding(14.dp),
                                    color = pal.text
                                )
                            }
                            DropdownMenu(expanded = accMenuOpen, onDismissRequest = { accMenuOpen = false }) {
                                transferOtherAccounts.forEach { acc ->
                                    DropdownMenuItem(
                                        text = { Text(acc.name) },
                                        onClick = {
                                            targetAccId = acc.id
                                            accMenuOpen = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = externalParty,
                        onValueChange = { externalParty = it },
                        label = { Text(Strings.tr(lang, "الجهة الخارجية / الشخص", "External party / person")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Category selector (hidden if split mode is enabled)
            val availableCats = when (txType) {
                "income" -> listOf("عام") + categories.income.map { it.name }
                "transfer" -> listOf("تحويل", "عام") + categories.expense.map { it.name } + categories.income.map { it.name }
                else -> listOf("عام") + categories.expense.map { it.name }
            }

            if (!splitEnabled) {
                var catMenuOpen by remember { mutableStateOf(false) }
                Column {
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { catMenuOpen = true },
                        shape = RoundedCornerShape(10.dp),
                        color = pal.cardAlt,
                        border = BorderStroke(1.dp, pal.border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${Strings.categoryLabel(lang)}: ${FinanceCalculator.categoryIcon(selectedCat)} ${Strings.categoryLabelLocalized(selectedCat, lang)}",
                                color = pal.text
                            )
                            Text("▾", color = pal.muted)
                        }
                    }
                    DropdownMenu(expanded = catMenuOpen, onDismissRequest = { catMenuOpen = false }) {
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
            }

            // Date & quick date pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = dateIso,
                    onValueChange = { dateIso = it },
                    label = { Text(Strings.dateLabel(lang)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                NaqdiSecondaryButton(
                    text = Strings.tr(lang, "اليوم", "Today"),
                    onClick = { dateIso = FinanceCalculator.todayIso() }
                )
            }

            // Split Transaction toggle (only for new Expense/Income)
            if (editingTx == null && txType != "transfer") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = splitEnabled, onCheckedChange = { splitEnabled = it })
                        Text(Strings.tr(lang, "تقسيم على عدة فئات", "Split across categories"), color = pal.text, style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = makeRecurring, onCheckedChange = { makeRecurring = it })
                        Text(Strings.tr(lang, "تكرار شهري", "Monthly repeat"), color = pal.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            // Split rows editor
            if (splitEnabled && txType != "transfer") {
                val totalVal = MiniCalcEvaluator.normalize(amountStr).toDoubleOrNull() ?: 0.0
                val splitSum = splitLines.sumOf { it.amount }
                val diff = FinanceCalculator.round2(totalVal - splitSum)
                val splitAmtTexts = remember {
                    mutableStateListOf<String>().apply {
                        splitLines.forEach { add(if (it.amount > 0) it.amount.toString() else "") }
                    }
                }
                while (splitAmtTexts.size < splitLines.size) splitAmtTexts.add("")
                while (splitAmtTexts.size > splitLines.size) splitAmtTexts.removeAt(splitAmtTexts.lastIndex)

                NaqdiCard(backgroundColor = pal.cardAlt) {
                    Text(
                        text = Strings.tr(
                            lang,
                            "توزيع المبلغ — المتبقي: ${FinanceCalculator.moneyFormat(diff)} ج.م",
                            "Split distribution — Remaining: ${FinanceCalculator.moneyFormat(diff)} EGP"
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (abs(diff) < 0.01) pal.primary else pal.danger
                    )
                    Spacer(Modifier.height(8.dp))
                    splitLines.forEachIndexed { idx, line ->
                        var lineCatOpen by remember { mutableStateOf(false) }
                        val amtText = splitAmtTexts.getOrElse(idx) { "" }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                modifier = Modifier.weight(1.2f).clickable { lineCatOpen = true },
                                shape = RoundedCornerShape(8.dp),
                                color = pal.card,
                                border = BorderStroke(1.dp, pal.border)
                            ) {
                                Text(
                                    text = Strings.categoryLabelLocalized(line.category, lang),
                                    modifier = Modifier.padding(10.dp),
                                    maxLines = 1
                                )
                                DropdownMenu(expanded = lineCatOpen, onDismissRequest = { lineCatOpen = false }) {
                                    availableCats.distinct().forEach { cName ->
                                        DropdownMenuItem(
                                            text = { Text(Strings.categoryLabelLocalized(cName, lang)) },
                                            onClick = {
                                                splitLines[idx] = line.copy(category = cName)
                                                lineCatOpen = false
                                            }
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = amtText,
                                onValueChange = { s ->
                                    if (idx < splitAmtTexts.size) splitAmtTexts[idx] = s
                                    val parsed = MiniCalcEvaluator.normalize(s).toDoubleOrNull() ?: 0.0
                                    splitLines[idx] = line.copy(amount = if (parsed.isFinite() && parsed >= 0.0) parsed else 0.0)
                                },
                                placeholder = { Text("0") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(0.9f)
                            )
                            if (splitLines.size > 2) {
                                IconButton(onClick = {
                                    splitLines.removeAt(idx)
                                    if (idx < splitAmtTexts.size) splitAmtTexts.removeAt(idx)
                                }) {
                                    Icon(Icons.Default.Close, contentDescription = null, tint = pal.danger)
                                }
                            }
                        }
                    }
                    if (splitLines.size < 8) {
                        NaqdiSecondaryButton(
                            text = Strings.tr(lang, "+ إضافة جزء", "+ Add line"),
                            onClick = {
                                splitLines.add(SplitLineInput("عام", 0.0, ""))
                                splitAmtTexts.add("")
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Attachments row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NaqdiSecondaryButton(
                        text = Strings.tr(lang, "إرفاق صورة / فاتورة PDF (${attachments.size}/5)", "Attach Photo / PDF (${attachments.size}/5)"),
                        enabled = !isImportingAttachments && attachments.size < 5,
                        onClick = {
                            onLaunchingSystemPicker()
                            filePicker.launch(arrayOf("image/*", "application/pdf"))
                        }
                    )
                    if (isImportingAttachments) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = pal.primary)
                    }
                }
                if (attachments.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        attachments.forEachIndexed { idx, att ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = pal.primarySoft,
                                modifier = Modifier.clickable { attachments.removeAt(idx) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(14.dp), tint = pal.primary)
                                    Text("×", color = pal.danger, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Action Buttons
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NaqdiSecondaryButton(
                    text = Strings.cancel(lang),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                NaqdiPrimaryButton(
                    text = Strings.save(lang),
                    modifier = Modifier.weight(1.4f),
                    onClick = {
                        val calcVal = if (calcOpen && calcExpr.isNotBlank()) {
                            (MiniCalcEvaluator.evaluate(calcExpr, allowTrailingOperator = true) as? CalcEvalResult.Value)
                                ?.amount?.takeIf { it > 0.0 }
                        } else null
                        val directVal = MiniCalcEvaluator.normalize(amountStr).toDoubleOrNull()
                        val totalVal = calcVal ?: directVal ?: 0.0
                        val normDate = MiniCalcEvaluator.normalize(dateIso.trim())
                        val validDateIso = Regex("""^(\d{4})-(\d{2})-(\d{2})$""").matchEntire(normDate)?.let { m ->
                            val y = m.groupValues[1].toIntOrNull() ?: 0
                            val mo = m.groupValues[2].toIntOrNull() ?: 0
                            val d = m.groupValues[3].toIntOrNull() ?: 0
                            if (y in 2000..2100 && mo in 1..12 && d in 1..FinanceCalculator.daysInMonth("$y-${mo.toString().padStart(2, '0')}")) normDate else null
                        } ?: FinanceCalculator.todayIso()
                        val srcId = if (editingTx == null) chosenAccount.id else activeAccount.id
                        if (splitEnabled && txType != "transfer") {
                            onSaveSplit(txType, totalVal, validDateIso, note, splitLines.toList(), attachments.toList(), srcId)
                        } else {
                            val resolvedTargetId = if (txType == "transfer" && transferScope == "internal") {
                                transferOtherAccounts.firstOrNull { it.id == targetAccId }?.id
                                    ?: transferOtherAccounts.firstOrNull()?.id.orEmpty()
                            } else {
                                targetAccId
                            }
                            onSaveStandard(
                                editingTx?.id,
                                txType,
                                totalVal,
                                selectedCat,
                                validDateIso,
                                note,
                                attachments.toList(),
                                transferScope,
                                transferDir,
                                resolvedTargetId,
                                externalParty,
                                makeRecurring,
                                srcId
                            )
                        }
                    }
                )
            }
        }
    }
}
