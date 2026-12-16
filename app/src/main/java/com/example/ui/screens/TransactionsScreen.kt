package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AccountModel
import com.example.data.AttachmentModel
import com.example.data.FinanceCalculator
import com.example.data.NaqdiAppState
import com.example.data.QuickTemplate
import com.example.data.TransactionModel
import com.example.ui.components.AccountPillsBar
import com.example.ui.components.MonthFilterRow
import com.example.ui.components.NaqdiCard
import com.example.ui.components.maskAmountIfHidden
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Immutable
private data class TxDayGroup(
    val dateIso: String,
    val dayNet: Double,
    val txs: List<TransactionModel>
)

@Composable
fun TransactionsScreen(
    state: NaqdiAppState,
    activeAccount: AccountModel?,
    selectedMonth: String,
    onSelectAccount: (String) -> Unit,
    onSelectMonth: (String) -> Unit,
    onEditTx: (TransactionModel) -> Unit,
    onDeleteTx: (String, String) -> Unit,
    onUndoAutoAdj: (String, String) -> Unit,
    onViewAttachments: (List<AttachmentModel>, Int) -> Unit,
    onApplyTemplate: (QuickTemplate) -> Unit,
    onManageTemplates: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val lang = state.lang
    val cur = Strings.cur(lang)
    val activeAccounts = remember(state.accounts) { state.accounts.filter { !it.arch && !it.deleted } }

    var searchQuery by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var typeFilter by remember { mutableStateOf("all") } // all | expense | income | transfer
    var catFilter by remember { mutableStateOf("all") }
    var catMenuOpen by remember { mutableStateOf(false) }
    var tplFilter by remember { mutableStateOf("all") } // all | expense | income

    LaunchedEffect(searchQuery) {
        if (searchQuery.isBlank()) {
            debouncedQuery = ""
        } else {
            delay(150L)
            debouncedQuery = searchQuery.trim()
        }
    }

    if (activeAccount == null) {
        Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(Strings.tr(lang, "لا توجد حسابات نشطة بعد.", "No active accounts yet."), color = pal.muted)
        }
        return
    }

    val months = remember(activeAccount.tx) { FinanceCalculator.allMonthsInAccount(activeAccount) }
    val allCats = remember(activeAccount.tx, state.cats) {
        (listOf("all") + state.cats.expense.map { it.name } + state.cats.income.map { it.name } + activeAccount.tx.map { it.cat }).distinct()
    }

    val dayGroups by produceState<List<TxDayGroup>>(
        initialValue = emptyList(),
        key1 = activeAccount.tx,
        key2 = selectedMonth,
        key3 = Triple(debouncedQuery, typeFilter, catFilter)
    ) {
        value = withContext(Dispatchers.Default) {
            val q = debouncedQuery
            val qNorm = com.example.data.MiniCalcEvaluator.normalize(q)
            val filtered = activeAccount.tx.filter { tx ->
                val okMonth = selectedMonth == "all" || tx.date.startsWith(selectedMonth)
                val okType = typeFilter == "all" || tx.type == typeFilter
                val okCat = catFilter == "all" || tx.cat == catFilter
                val okSearch = q.isEmpty() ||
                    tx.note.contains(q, ignoreCase = true) ||
                    tx.cat.contains(q, ignoreCase = true) ||
                    tx.externalParty.contains(q, ignoreCase = true) ||
                    tx.toAccName.contains(q, ignoreCase = true) ||
                    tx.fromAccName.contains(q, ignoreCase = true) ||
                    tx.amount.toString().contains(qNorm)
                okMonth && okType && okCat && okSearch
            }.sortedWith(compareByDescending<TransactionModel> { it.date }.thenByDescending { it.createdAtMs })

            val todayFallback = FinanceCalculator.todayIso()
            val byDate = LinkedHashMap<String, MutableList<TransactionModel>>()
            for (tx in filtered) {
                val dateKey = tx.date.ifBlank { todayFallback }
                byDate.getOrPut(dateKey) { mutableListOf() }.add(tx)
            }
            byDate.entries.map { (dateIso, dayTxs) ->
                var net = 0.0
                for (t in dayTxs) {
                    net += if (t.type == "income" || (t.type == "transfer" && t.dir == "in")) t.amount else -t.amount
                }
                TxDayGroup(dateIso = dateIso, dayNet = FinanceCalculator.round2(net), txs = dayTxs)
            }
        }
    }

    val filteredAutoAdj = remember(activeAccount.autoAdjustments, selectedMonth) {
        activeAccount.autoAdjustments.filter { adj ->
            selectedMonth == "all" || adj.date.startsWith(selectedMonth)
        }.sortedByDescending { it.createdAtMs }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "tx_title", contentType = "header") {
            Text(Strings.navTransactions(lang), style = MaterialTheme.typography.headlineSmall, color = pal.text)
        }

        item(key = "tx_accounts", contentType = "pills") {
            AccountPillsBar(accounts = activeAccounts, activeId = activeAccount.id, onSelect = onSelectAccount)
        }

        item(key = "tx_months", contentType = "pills") {
            MonthFilterRow(months = months, selectedMonth = selectedMonth, lang = lang, onSelect = onSelectMonth)
        }

        // Quick Templates Strip (Expense & Income with Category & Account binding)
        item(key = "tx_templates", contentType = "templates") {
            val filteredTpls = remember(state.tpl, tplFilter) {
                state.tpl.filter { tplFilter == "all" || it.type == tplFilter }
            }
            NaqdiCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = Strings.tr(lang, "القوالب السريعة", "Quick Templates"),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = pal.text
                    )
                    Text(
                        text = Strings.tr(lang, "إدارة القوالب ◂", "Manage ▸"),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = pal.primary,
                        modifier = Modifier.clickable { onManageTemplates() }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "all" to Strings.tr(lang, "الكل", "All"),
                        "expense" to Strings.tr(lang, "مصروفات", "Expenses"),
                        "income" to Strings.tr(lang, "إيرادات", "Income")
                    ).forEach { (k, lbl) ->
                        val active = tplFilter == k
                        Surface(
                            modifier = Modifier.weight(1f).clickable { tplFilter = k },
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) pal.primarySoft else pal.cardAlt,
                            border = BorderStroke(1.dp, if (active) pal.primary else pal.border)
                        ) {
                            Text(
                                text = lbl,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (active) pal.primary else pal.muted
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (filteredTpls.isEmpty()) {
                    Text(
                        text = Strings.tr(
                            lang,
                            "تُبنى القوالب السريعة تلقائياً عند تكرار معاملاتك (مرتين فأكثر)، أو أضف قالباً يدوياً من «إدارة القوالب».",
                            "Quick templates are learned automatically as transactions repeat (2+ times), or add one via Manage."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.muted
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        filteredTpls.forEach { tpl ->
                            val isInc = tpl.type == "income"
                            val accent = if (isInc) pal.primary else pal.danger
                            val bgTint = if (isInc) pal.primarySoft else pal.dangerSoft
                            val linkedAccName = activeAccounts.firstOrNull { it.id == tpl.accountId }?.name
                            val sub = listOfNotNull(
                                Strings.categoryLabelLocalized(tpl.cat, lang),
                                linkedAccName ?: Strings.tr(lang, "الحساب النشط", "Active Account")
                            ).joinToString(" · ")
                            val tplIcon = FinanceCalculator.resolveTemplateIcon(tpl.icon, tpl.cat)
                            Surface(
                                modifier = Modifier.clickable { onApplyTemplate(tpl) },
                                shape = RoundedCornerShape(10.dp),
                                color = bgTint,
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(7.dp),
                                        color = pal.card,
                                        border = BorderStroke(1.dp, accent.copy(alpha = 0.25f))
                                    ) {
                                        Text(
                                            text = tplIcon,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "${if (isInc) "+" else "-"}${maskAmountIfHidden(FinanceCalculator.moneyFormat(tpl.amount), state.hideBalances)} $cur · ${tpl.name}",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = accent
                                        )
                                        Text(
                                            text = sub,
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
        }

        // Search box
        item(key = "tx_search", contentType = "search") {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = null)
                        }
                    }
                },
                placeholder = { Text(Strings.tr(lang, "بحث بالملاحظة أو الفئة أو المبلغ...", "Search note, category or amount...")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Type & Category filter chips
        item(key = "tx_filters", contentType = "filters") {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    "all" to Strings.tr(lang, "الكل", "All"),
                    "expense" to Strings.expense(lang),
                    "income" to Strings.income(lang),
                    "transfer" to Strings.transfer(lang)
                ).forEach { (k, lbl) ->
                    val sel = typeFilter == k
                    Surface(
                        modifier = Modifier.clickable { typeFilter = k },
                        shape = RoundedCornerShape(10.dp),
                        color = if (sel) pal.primarySoft else pal.card,
                        border = BorderStroke(1.dp, if (sel) pal.primary else pal.border)
                    ) {
                        Text(
                            text = lbl,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (sel) pal.primary else pal.muted
                        )
                    }
                }

                // Category dropdown chip
                Surface(
                    modifier = Modifier.clickable { catMenuOpen = true },
                    shape = RoundedCornerShape(10.dp),
                    color = if (catFilter != "all") pal.primarySoft else pal.card,
                    border = BorderStroke(1.dp, if (catFilter != "all") pal.primary else pal.border)
                ) {
                    Text(
                        text = if (catFilter == "all") Strings.tr(lang, "الفئة: الكل ▾", "Category: All ▾")
                        else "${Strings.categoryLabelLocalized(catFilter, lang)} ▾",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (catFilter != "all") pal.primary else pal.muted
                    )
                    DropdownMenu(expanded = catMenuOpen, onDismissRequest = { catMenuOpen = false }) {
                        allCats.forEach { cName ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (cName == "all") Strings.tr(lang, "كل الفئات", "All categories")
                                        else "${FinanceCalculator.categoryIcon(cName)} ${Strings.categoryLabelLocalized(cName, lang)}"
                                    )
                                },
                                onClick = {
                                    catFilter = cName
                                    catMenuOpen = false
                                }
                            )
                        }
                    }
                }
            }
        }

        // Auto-adjustment audit cards
        if (filteredAutoAdj.isNotEmpty()) {
            items(filteredAutoAdj, key = { "adj_${it.id}" }, contentType = { "auto_adj" }) { adj ->
                NaqdiCard(backgroundColor = pal.warningSoft, borderColor = pal.warning.copy(alpha = 0.45f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = Strings.tr(lang, "تسوية تلقائية للرصيد (${adj.date})", "Auto-reconciliation (${adj.date})"),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = pal.text
                            )
                            Text(
                                text = "${maskAmountIfHidden(FinanceCalculator.signedMoneyFormat(adj.delta), state.hideBalances)} $cur (${maskAmountIfHidden(FinanceCalculator.moneyFormat(adj.prevBalance), state.hideBalances)} → ${maskAmountIfHidden(FinanceCalculator.moneyFormat(adj.newBalance), state.hideBalances)})",
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.muted
                            )
                        }
                        TextButton(onClick = { onUndoAutoAdj(activeAccount.id, adj.id) }) {
                            Text(Strings.undo(lang), color = pal.danger)
                        }
                    }
                }
            }
        }

        if (dayGroups.isEmpty()) {
            item(key = "tx_empty", contentType = "empty") {
                NaqdiCard {
                    Text(
                        text = Strings.tr(lang, "لا توجد معاملات مطابقة.", "No matching transactions."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = pal.muted
                    )
                }
            }
        } else {
            dayGroups.forEach { group ->
                item(key = "hdr_${group.dateIso}", contentType = "day_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = FinanceCalculator.dateLabel(group.dateIso, lang),
                            style = MaterialTheme.typography.labelLarge,
                            color = pal.muted
                        )
                        Text(
                            text = "${maskAmountIfHidden(FinanceCalculator.signedMoneyFormat(group.dayNet), state.hideBalances)} $cur",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (group.dayNet >= 0) pal.primary else pal.danger
                        )
                    }
                }

                items(group.txs, key = { it.id }, contentType = { "tx" }) { tx ->
                    NaqdiCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                TransactionRowItem(
                                    tx = tx,
                                    lang = lang,
                                    hideBalances = state.hideBalances,
                                    onClick = { onEditTx(tx) },
                                    onAttachmentClick = { idx -> onViewAttachments(tx.attachments, idx) }
                                )
                            }
                            IconButton(
                                onClick = { onDeleteTx(activeAccount.id, tx.id) },
                                modifier = Modifier.padding(top = 2.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = Strings.delete(lang), tint = pal.danger.copy(alpha = 0.8f))
                            }
                        }
                    }
                }
            }
        }
    }
}
