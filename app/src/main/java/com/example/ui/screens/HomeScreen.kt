package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Balance
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AccountModel
import com.example.data.AttachmentModel
import com.example.data.FinanceCalculator
import com.example.data.NaqdiAppState
import com.example.data.THEME_MODE_DARK
import com.example.data.THEME_MODE_LIGHT
import com.example.data.THEME_MODE_SYSTEM
import com.example.data.TransactionModel
import com.example.ui.components.AccountPillsBar
import com.example.ui.components.ExpenseDonutChart
import com.example.ui.components.MonthFilterRow
import com.example.ui.components.MonthlyComparisonChart
import com.example.ui.components.NaqdiCard
import com.example.ui.components.NaqdiPrimaryButton
import com.example.ui.components.NaqdiProgressBar
import com.example.ui.components.NaqdiSecondaryButton
import com.example.ui.components.ReconcileDialog
import com.example.ui.components.SmallChip
import com.example.ui.components.StatTile
import com.example.ui.components.maskAmountIfHidden
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette

@Composable
fun HomeScreen(
    state: NaqdiAppState,
    activeAccount: AccountModel?,
    selectedMonth: String,
    onSelectAccount: (String) -> Unit,
    onSelectMonth: (String) -> Unit,
    onToggleHideBalances: () -> Unit,
    onCycleThemeMode: () -> Unit,
    onSyncSmsNow: () -> Unit,
    onOpenNewTx: () -> Unit,
    onEditTx: (TransactionModel) -> Unit,
    onViewAttachments: (List<AttachmentModel>, Int) -> Unit,
    onReconcile: (String, Double) -> Unit,
    onCreateFirstAccount: () -> Unit,
    onOpenJsonBackup: () -> Unit,
    onOpenAccountsTab: () -> Unit,
    onOpenTransactionsTab: () -> Unit,
    onOpenMonthTransactions: (String) -> Unit,
    onOpenDebts: () -> Unit,
    onOpenGoals: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val lang = state.lang
    val cur = Strings.cur(lang)
    val activeAccounts = remember(state.accounts) { state.accounts.filter { !it.arch && !it.deleted } }
    val pendingSmsCount = state.smsReviewQueue.size + state.mt.reviewQueue.size

    var showReconcile by remember { mutableStateOf(false) }
    var analyticsAllAccounts by remember { mutableStateOf(true) }
    var analyticsMonth by remember(selectedMonth) {
        mutableStateOf(
            if (selectedMonth == "all" || selectedMonth.isBlank()) FinanceCalculator.currentMonthIso()
            else selectedMonth
        )
    }
    var focusedDonutCategory by remember(analyticsMonth, analyticsAllAccounts) {
        mutableStateOf<String?>(null)
    }

    if (showReconcile && activeAccount != null) {
        val ledgerBal = FinanceCalculator.calcAccountStats(activeAccount, selectedMonth).ledgerBal
        ReconcileDialog(
            accountName = activeAccount.name,
            currentLedgerBal = ledgerBal,
            lang = lang,
            onConfirm = { actual ->
                onReconcile(activeAccount.id, actual)
                showReconcile = false
            },
            onDismiss = { showReconcile = false }
        )
    }

    val stats = remember(activeAccount, selectedMonth) {
        FinanceCalculator.calcAccountStats(activeAccount, selectedMonth)
    }
    val totalAllAccountsNetWorth by produceState(
        initialValue = stats.ledgerBal,
        key1 = activeAccounts
    ) {
        value = withContext(Dispatchers.Default) {
            activeAccounts.sumOf { FinanceCalculator.calcAccountStats(it, "all").ledgerBal }
        }
    }
    val analyticsEndMonth = remember(selectedMonth) {
        if (selectedMonth == "all" || selectedMonth.isBlank()) FinanceCalculator.currentMonthIso()
        else selectedMonth
    }
    val monthlySeries by produceState(
        initialValue = emptyList<com.example.data.MonthlyComparisonPoint>(),
        key1 = state.accounts,
        key2 = activeAccount,
        key3 = Triple(analyticsAllAccounts, analyticsEndMonth, lang)
    ) {
        value = withContext(Dispatchers.Default) {
            FinanceCalculator.monthlyComparisonSeries(
                accounts = state.accounts,
                activeAccount = activeAccount,
                includeAllAccounts = analyticsAllAccounts,
                monthCount = 12,
                endMonth = analyticsEndMonth,
                lang = lang
            )
        }
    }
    val selectedAnalyticsPoint = remember(monthlySeries, analyticsMonth) {
        monthlySeries.firstOrNull { it.ym == analyticsMonth } ?: monthlySeries.lastOrNull()
    }
    val catBudgets = remember(activeAccount, state.cats, selectedMonth) {
        if (activeAccount == null) emptyList()
        else FinanceCalculator.categoryBudgetsSummary(activeAccount, state.cats, selectedMonth)
    }
    val debtSummaryTriple = remember(activeAccount) {
        if (activeAccount == null) Triple(0.0, 0.0, 0.0)
        else FinanceCalculator.debtSummary(activeAccount)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header Bar
        item(key = "home_header", contentType = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        modifier = Modifier.size(40.dp),
                        shape = RoundedCornerShape(11.dp),
                        color = Color(0xFF17835F),
                        border = BorderStroke(1.dp, pal.border)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.naqdi_icon_fg_1794830375726),
                            contentDescription = Strings.appName(lang),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Column {
                        Text(Strings.appName(lang), style = MaterialTheme.typography.titleLarge, color = pal.text)
                        Text(Strings.appTagline(lang), style = MaterialTheme.typography.labelSmall, color = pal.muted)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onSyncSmsNow) {
                        Icon(Icons.Default.Sms, contentDescription = "SMS", tint = if (pendingSmsCount > 0) pal.warning else pal.primary)
                    }
                    IconButton(onClick = onToggleHideBalances) {
                        Icon(
                            imageVector = if (state.hideBalances) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = null,
                            tint = pal.muted
                        )
                    }
                    IconButton(onClick = onCycleThemeMode) {
                        Icon(
                            imageVector = when (state.themeMode) {
                                THEME_MODE_LIGHT -> Icons.Default.LightMode
                                THEME_MODE_DARK -> Icons.Default.DarkMode
                                else -> Icons.Default.BrightnessAuto
                            },
                            contentDescription = Strings.tr(lang, "تغيير المظهر", "Change theme"),
                            tint = if (state.themeMode == THEME_MODE_SYSTEM) pal.primary else pal.muted
                        )
                    }
                }
            }
        }

        // Pending SMS banner
        if (pendingSmsCount > 0) {
            item {
                NaqdiCard(
                    backgroundColor = pal.warningSoft,
                    borderColor = pal.warning.copy(alpha = 0.5f),
                    onClick = onOpenAccountsTab
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = Strings.tr(
                                lang,
                                "📩 لديك $pendingSmsCount رسالة بنكية بانتظار المراجعة",
                                "📩 $pendingSmsCount bank SMS alert(s) pending review"
                            ),
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = pal.text,
                            modifier = Modifier.weight(1f)
                        )
                        Text(Strings.tr(lang, "مراجعة", "Review"), color = pal.primary, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Empty State if no active accounts
        if (activeAccounts.isEmpty() || activeAccount == null) {
            item {
                NaqdiCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = Strings.tr(lang, "أهلاً بك في نقدي 👋", "Welcome to Naqdi 👋"),
                            style = MaterialTheme.typography.headlineSmall,
                            color = pal.text
                        )
                        Text(
                            text = Strings.tr(
                                lang,
                                "أنشئ أول حساب نقدي أو محفظة بنكية للبدء، أو استورد نسختك الاحتياطية الحالية بصيغة JSON.",
                                "Create your first cash or bank account to start, or restore your existing JSON backup."
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = pal.muted
                        )
                        Spacer(Modifier.height(4.dp))
                        NaqdiPrimaryButton(
                            text = Strings.tr(lang, "+ إنشاء أول حساب", "+ Create First Account"),
                            onClick = onCreateFirstAccount,
                            modifier = Modifier.fillMaxWidth()
                        )
                        NaqdiSecondaryButton(
                            text = "📥 ${Strings.tr(lang, "استيراد نسخة احتياطية (JSON)", "Import JSON Backup")}",
                            onClick = onOpenJsonBackup,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            return@LazyColumn
        }

        // Account Selector Pills
        item(key = "home_accounts", contentType = "pills") {
            AccountPillsBar(
                accounts = activeAccounts,
                activeId = activeAccount.id,
                onSelect = onSelectAccount
            )
        }

        // Month Selector Row
        item(key = "home_months", contentType = "pills") {
            val months = remember(activeAccount.tx) { FinanceCalculator.allMonthsInAccount(activeAccount) }
            MonthFilterRow(
                months = months,
                selectedMonth = selectedMonth,
                lang = lang,
                onSelect = onSelectMonth
            )
        }

        // Account Balance Hero Card
        item(key = "home_hero", contentType = "hero") {
            NaqdiCard(backgroundColor = pal.primarySoft, borderColor = pal.primary.copy(alpha = 0.3f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${activeAccount.name} — ${Strings.tr(lang, "الرصيد الحالي", "Current Balance")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = pal.muted
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(stats.ledgerBal), state.hideBalances)} $cur",
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (stats.ledgerBal < 0) pal.danger else pal.primary
                        )
                        if (activeAccounts.size > 1) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${Strings.tr(lang, "إجمالي كل الحسابات:", "Total all accounts:")} ${maskAmountIfHidden(FinanceCalculator.moneyFormat(totalAllAccountsNetWorth), state.hideBalances)} $cur",
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.muted
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier.clickable { showReconcile = true },
                        shape = RoundedCornerShape(10.dp),
                        color = pal.card,
                        border = BorderStroke(1.dp, pal.primary.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Default.Balance, contentDescription = null, modifier = Modifier.size(16.dp), tint = pal.primary)
                            Text(Strings.tr(lang, "تسوية", "Reconcile"), style = MaterialTheme.typography.labelMedium, color = pal.primary)
                        }
                    }
                }
            }
        }

        // Dynamic Ordered Dashboard Sections
        for (sec in state.dashConfig.filter { it.visible }) {
            when (sec.id) {
                "stats" -> item(key = "sec_stats", contentType = "stats") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatTile(
                                label = Strings.tr(lang, "الدخل (${FinanceCalculator.monthLabel(selectedMonth, lang)})", "Income"),
                                value = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(stats.inc), state.hideBalances)} $cur",
                                valueColor = pal.primary,
                                modifier = Modifier.weight(1f)
                            )
                            StatTile(
                                label = Strings.tr(lang, "المصروفات", "Expenses"),
                                value = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(stats.exp), state.hideBalances)} $cur",
                                valueColor = pal.danger,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatTile(
                                label = Strings.tr(lang, "صافي الحركة", "Net Flow"),
                                value = "${maskAmountIfHidden(FinanceCalculator.signedMoneyFormat(stats.net), state.hideBalances)} $cur",
                                valueColor = if (stats.net >= 0) pal.primary else pal.danger,
                                modifier = Modifier.weight(1f)
                            )
                            StatTile(
                                label = Strings.tr(lang, "التحويلات (صادر / وارد)", "Transfers (Out/In)"),
                                value = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(stats.trOut), state.hideBalances)} / ${maskAmountIfHidden(FinanceCalculator.moneyFormat(stats.trIn), state.hideBalances)}",
                                valueColor = pal.transfer,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                "budget" -> {
                    if (activeAccount.budget > 0.0 || catBudgets.isNotEmpty()) {
                        item(key = "sec_budget", contentType = "budget") {
                            NaqdiCard {
                                Text(Strings.tr(lang, "مؤشر الميزانية الشهرية", "Monthly Budget"), style = MaterialTheme.typography.titleMedium, color = pal.text)
                                Spacer(Modifier.height(8.dp))
                                if (activeAccount.budget > 0.0) {
                                    val spent = remember(activeAccount, selectedMonth, stats.exp) {
                                        if (selectedMonth == "all") {
                                            FinanceCalculator.calcAccountStats(activeAccount, FinanceCalculator.currentMonthIso()).exp
                                        } else {
                                            stats.exp
                                        }
                                    }
                                    val ratio = (spent / activeAccount.budget).toFloat()
                                    val pct = (ratio * 100).toInt()
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(
                                            text = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(spent), state.hideBalances)} / ${maskAmountIfHidden(FinanceCalculator.moneyFormat(activeAccount.budget), state.hideBalances)} $cur",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = pal.text
                                        )
                                        Text(
                                            text = "$pct%",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (pct >= 100) pal.danger else if (pct >= 80) pal.warning else pal.primary
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    NaqdiProgressBar(
                                        progress = ratio,
                                        barColor = if (pct >= 100) pal.danger else if (pct >= 80) pal.warning else pal.primary
                                    )
                                }
                                if (catBudgets.isNotEmpty()) {
                                    Spacer(Modifier.height(10.dp))
                                    catBudgets.forEach { cb ->
                                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(
                                                    text = "${FinanceCalculator.categoryIcon(cb.category)} ${Strings.categoryLabelLocalized(cb.category, lang)}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = pal.text
                                                )
                                                Text(
                                                    text = "${cb.percent}% (${maskAmountIfHidden(FinanceCalculator.moneyFormat(cb.spent), state.hideBalances)}/${maskAmountIfHidden(FinanceCalculator.moneyFormat(cb.limit), state.hideBalances)})",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (cb.percent >= 100) pal.danger else if (cb.percent >= 80) pal.warning else pal.muted
                                                )
                                            }
                                            Spacer(Modifier.height(4.dp))
                                            NaqdiProgressBar(
                                                progress = (cb.spent / cb.limit).toFloat(),
                                                barColor = if (cb.percent >= 100) pal.danger else if (cb.percent >= 80) pal.warning else pal.primary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                "expenseChart" -> item(key = "sec_expenseChart", contentType = "chart") {
                    val point = selectedAnalyticsPoint
                    val chartCategories = point?.byCategory ?: stats.byCategory
                    val scopeTag = if (analyticsAllAccounts) {
                        Strings.tr(lang, "كل الحسابات", "All Accounts")
                    } else {
                        activeAccount.name
                    }
                    NaqdiCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = Strings.tr(lang, "تفصيل فئات المصروفات", "Expenses by Category"),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = pal.text
                                )
                                Text(
                                    text = "${point?.fullLabel ?: FinanceCalculator.monthLabel(selectedMonth, lang)} · $scopeTag",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = pal.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            point?.momExpensePct?.let { mom ->
                                val deltaPct = mom.toInt()
                                SmallChip(
                                    label = "${if (deltaPct >= 0) "+" else ""}$deltaPct% ${Strings.tr(lang, "عن السابق", "MoM")}",
                                    bgColor = if (deltaPct > 0) pal.dangerSoft else pal.primarySoft,
                                    textColor = if (deltaPct > 0) pal.danger else pal.primary
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        ExpenseDonutChart(
                            byCategory = chartCategories,
                            cats = state.cats,
                            lang = lang,
                            hideBalances = state.hideBalances,
                            selectedCategory = focusedDonutCategory,
                            onSelectCategory = { focusedDonutCategory = it },
                            animationKey = (point?.ym ?: selectedMonth) to analyticsAllAccounts
                        )
                        if (point != null) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Text(
                                    text = Strings.tr(
                                        lang,
                                        "عرض معاملات ${point.fullLabel} ◂",
                                        "View ${point.fullLabel} Transactions ▸"
                                    ),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = pal.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { onOpenMonthTransactions(point.ym) }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                "activityChart" -> item(key = "sec_activityChart", contentType = "chart") {
                    NaqdiCard {
                        Text(
                            text = Strings.tr(lang, "المقارنة الشهرية (12 شهراً)", "12-Month Income vs. Expense"),
                            style = MaterialTheme.typography.titleMedium,
                            color = pal.text
                        )
                        Text(
                            text = Strings.tr(
                                lang,
                                "اضغط على أي شهر لتحديث تفصيل الفئات وعرض معاملاته",
                                "Tap any month to update category breakdown and inspect transactions"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.muted
                        )
                        Spacer(Modifier.height(10.dp))
                        MonthlyComparisonChart(
                            points = monthlySeries,
                            selectedMonthYm = selectedAnalyticsPoint?.ym ?: analyticsMonth,
                            includeAllAccounts = analyticsAllAccounts,
                            lang = lang,
                            hideBalances = state.hideBalances,
                            onToggleScope = { analyticsAllAccounts = it },
                            onSelectMonth = { analyticsMonth = it },
                            onViewMonthTransactions = onOpenMonthTransactions
                        )
                    }
                }

                "debts" -> item(key = "sec_debts", contentType = "debts") {
                    val (owedByMe, owedToMe, overdue) = debtSummaryTriple
                    NaqdiCard(onClick = onOpenDebts) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(Strings.secDebts(lang), style = MaterialTheme.typography.titleMedium, color = pal.text)
                            Text(Strings.tr(lang, "التفاصيل ◂", "Details ▸"), style = MaterialTheme.typography.labelMedium, color = pal.primary)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatTile(
                                label = Strings.tr(lang, "مبالغ عليّ", "Owed by me"),
                                value = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(owedByMe), state.hideBalances)} $cur",
                                valueColor = pal.danger,
                                modifier = Modifier.weight(1f)
                            )
                            StatTile(
                                label = Strings.tr(lang, "مبالغ لي", "Owed to me"),
                                value = "${maskAmountIfHidden(FinanceCalculator.moneyFormat(owedToMe), state.hideBalances)} $cur",
                                valueColor = pal.primary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (overdue > 0.0) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = Strings.tr(
                                    lang,
                                    "⚠ ديون متأخرة: ${maskAmountIfHidden(FinanceCalculator.moneyFormat(overdue), state.hideBalances)} $cur",
                                    "⚠ Overdue: ${maskAmountIfHidden(FinanceCalculator.moneyFormat(overdue), state.hideBalances)} $cur"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.danger
                            )
                        }
                    }
                }

                "goals" -> item(key = "sec_goals", contentType = "goals") {
                    NaqdiCard(onClick = onOpenGoals) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(Strings.secGoals(lang), style = MaterialTheme.typography.titleMedium, color = pal.text)
                            Text(Strings.tr(lang, "عرض الكل ◂", "View all ▸"), style = MaterialTheme.typography.labelMedium, color = pal.primary)
                        }
                        Spacer(Modifier.height(8.dp))
                        if (activeAccount.goals.isEmpty()) {
                            Text(Strings.tr(lang, "لم تحدد أهداف ادخار بعد — اضغط لإضافة هدف.", "No savings goals yet — tap to add one."), style = MaterialTheme.typography.bodySmall, color = pal.muted)
                        } else {
                            activeAccount.goals.take(3).forEach { g ->
                                val ratio = if (g.target > 0) (g.saved / g.target).toFloat() else 0f
                                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(g.name, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = pal.text)
                                        Text("${(ratio * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = pal.primary)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    NaqdiProgressBar(progress = ratio, barColor = pal.primary)
                                }
                            }
                        }
                    }
                }

                "latestTx" -> item(key = "sec_latestTx", contentType = "latestTx") {
                    NaqdiCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(Strings.tr(lang, "أحدث المعاملات", "Latest Transactions"), style = MaterialTheme.typography.titleMedium, color = pal.text)
                            Text(
                                text = Strings.tr(lang, "كل المعاملات ◂", "All ▸"),
                                style = MaterialTheme.typography.labelMedium,
                                color = pal.primary,
                                modifier = Modifier.clickable { onOpenTransactionsTab() }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        val latest = remember(stats.rows) {
                            stats.rows.sortedWith(compareByDescending<TransactionModel> { it.date }.thenByDescending { it.createdAtMs }).take(6)
                        }
                        if (latest.isEmpty()) {
                            Text(Strings.tr(lang, "لا توجد معاملات مسجلة في هذه الفترة.", "No transactions in this period."), style = MaterialTheme.typography.bodySmall, color = pal.muted)
                        } else {
                            latest.forEachIndexed { idx, tx ->
                                if (idx > 0) {
                                    HorizontalDivider(color = pal.border.copy(alpha = 0.65f))
                                }
                                TransactionRowItem(
                                    tx = tx,
                                    lang = lang,
                                    hideBalances = state.hideBalances,
                                    onClick = { onEditTx(tx) },
                                    onAttachmentClick = { attIdx -> onViewAttachments(tx.attachments, attIdx) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TransactionRowItem(
    tx: TransactionModel,
    lang: String,
    hideBalances: Boolean,
    onClick: () -> Unit,
    onAttachmentClick: (Int) -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val cur = Strings.cur(lang)
    val amountColor = when {
        tx.type == "income" || (tx.type == "transfer" && tx.dir == "in") -> pal.primary
        tx.type == "transfer" -> pal.transfer
        else -> pal.danger
    }
    val prefix = when {
        tx.type == "income" || (tx.type == "transfer" && tx.dir == "in") -> "+"
        else -> "-"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(pal.cardAlt),
                contentAlignment = Alignment.Center
            ) {
                Text(FinanceCalculator.categoryIcon(tx.cat), fontSize = 16.sp)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = if (tx.type == "transfer") {
                        Strings.txTypeLabel(tx.type, tx.dir, lang)
                    } else {
                        Strings.categoryLabelLocalized(tx.cat, lang)
                    },
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = pal.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val sub = listOfNotNull(
                    tx.note.takeIf { it.isNotBlank() },
                    FinanceCalculator.dateLabel(tx.date, lang)
                ).joinToString(" • ")
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall.copy(lineHeight = 18.sp),
                    color = pal.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "$prefix${maskAmountIfHidden(FinanceCalculator.moneyFormat(tx.amount), hideBalances)} $cur",
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                    textDirection = TextDirection.Ltr
                ),
                color = amountColor,
                maxLines = 1,
                softWrap = false
            )
            if (tx.attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier.clickable { onAttachmentClick(0) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(13.dp), tint = pal.primary)
                    Text("${tx.attachments.size}", style = MaterialTheme.typography.labelSmall, color = pal.primary)
                }
            }
        }
    }
}
