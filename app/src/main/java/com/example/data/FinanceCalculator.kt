package com.example.data

import androidx.compose.runtime.Immutable
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

@Immutable
data class AccountStats(
    val inc: Double,
    val exp: Double,
    val trIn: Double,
    val trOut: Double,
    val net: Double,
    val bal: Double,
    val ledgerBal: Double,
    val baselineAmount: Double,
    val baselineActive: Boolean,
    val byCategory: Map<String, Double>,
    val rows: List<TransactionModel>
)

@Immutable
data class MoneyTrackerAccountStats(
    val openingBalance: Double,
    val totalIn: Double,
    val totalOut: Double,
    val appBalance: Double,
    val txCount: Int,
    val list: List<MtTransaction>
)

@Immutable
data class MoneyTrackerAlert(
    val hasBankBalance: Boolean,
    val bankBalance: Double?,
    val latestTx: MtTransaction?,
    val diff: Double,
    val hasMismatch: Boolean,
    val showWarning: Boolean
)

@Immutable
data class CategoryBudgetStatus(
    val category: String,
    val color: String,
    val limit: Double,
    val spent: Double,
    val percent: Int,
    val remaining: Double
)

@Immutable
data class MonthPoint(
    val ym: String,
    val shortLabel: String,
    val income: Double,
    val expense: Double
)

@Immutable
data class MonthlyComparisonPoint(
    val ym: String,
    val shortLabel: String,
    val fullLabel: String,
    val income: Double,
    val expense: Double,
    val net: Double,
    val savingsRatePct: Double?,
    val momExpensePct: Double?,
    val txCount: Int,
    val byCategory: Map<String, Double>
)

@Immutable
data class StatementChartBucket(
    val key: String,
    val label: String,
    val income: Double,
    val expense: Double,
    val net: Double
)

object FinanceCalculator {

    private val MONEY_FORMAT_TL: ThreadLocal<DecimalFormat> = object : ThreadLocal<DecimalFormat>() {
        override fun initialValue(): DecimalFormat = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))
    }

    private val ISO_DATE_FORMAT_TL: ThreadLocal<SimpleDateFormat> = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    }

    private val ISO_DATE_REGEX = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")

    private val AR_MONTHS = listOf(
        "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
        "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
    )
    private val EN_MONTHS = listOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )
    private val AR_MONTHS_SHORT = listOf(
        "ين", "فبر", "مار", "أبر", "ماي", "يون",
        "يول", "أغس", "سبت", "أكت", "نوف", "ديس"
    )

    private val KW_GROCERY = Regex("""سوبر ?ماركت|بقال|خضار|فاكهة|لحوم|لحم|فراخ|تموين|كارفور|كازيون|هايبر|مشتريات المنزل|grocer|supermarket|hyper|carrefour|market""", RegexOption.IGNORE_CASE)
    private val KW_FOOD = Regex("""طعام|مطعم|أكل|اكل|قهو|فطار|غداء|عشاء|كافيه|بيتزا|برجر|شاورما|food|cafe|coffee|restaurant|meal|lunch|dinner""", RegexOption.IGNORE_CASE)
    private val KW_PHARMACY = Regex("""صيدل|دواء|أدوية|ادوية|علاج|روشت|فيتامين|pharmacy|medicine|drug|meds|prescription""", RegexOption.IGNORE_CASE)
    private val KW_HEALTH = Regex("""دكتور|طبيب|كشف|تحاليل|تحليل|أشعة|اشعة|مستشف|عيادة|اسنان|أسنان|doctor|clinic|hospital|health|medical|lab""", RegexOption.IGNORE_CASE)
    private val KW_RENT = Regex("""ايجار|إيجار|سكن|شقة|عقار|صيانة منزل|rent|housing|apartment""", RegexOption.IGNORE_CASE)
    private val KW_BILLS = Regex("""كهرب|مياه|غاز|انترنت|إنترنت|نت|فاتور|باقة|موبايل|فوري|electric|water|gas|internet|bill|fawry|telecom""", RegexOption.IGNORE_CASE)
    private val KW_CAR = Regex("""بنزين|وقود|سيار|عربي|زيت|كاوتش|ميكانيك|اوبر|أوبر|كريم|مواصلات|مترو|تاكس|fuel|petrol|uber|\bcar\b|\boil\b|tire|mechanic|transport""", RegexOption.IGNORE_CASE)
    private val KW_INST = Regex("""قسط|أقساط|اقساط|التزام|جمعي|اشتراك|install|loan|subscription""", RegexOption.IGNORE_CASE)
    private val KW_SALARY = Regex("""راتب|مرتب|معاش|salary|payroll|wage""", RegexOption.IGNORE_CASE)
    private val KW_FREELANCE = Regex("""عمل حر|مشروع|تصميم|برمج|استشار|freelance|project|consult|design""", RegexOption.IGNORE_CASE)
    private val KW_TRADE = Regex("""مبيعات|تجارة|ربح|أرباح|ارباح|بضاعة|sales|trade|profit""", RegexOption.IGNORE_CASE)
    private val KW_CLIENT = Regex("""عميل|تحصيل|دفعة|فاتورة عميل|client|invoice|collection""", RegexOption.IGNORE_CASE)
    private val KW_ASSET_RENT = Regex("""إيجار محصل|ايجار شقة|عائد إيجار|عوائد أصول|rental income|property rent""", RegexOption.IGNORE_CASE)
    private val KW_INVEST = Regex("""شهادة|عائد|استثمار|فائدة|اسهم|أسهم|invest|dividend|yield|interest""", RegexOption.IGNORE_CASE)
    private val KW_COMMISSION = Regex("""عمول|مكافأ|مكافا|حافز|commission|bonus|incentive""", RegexOption.IGNORE_CASE)
    private val KW_GIFT = Regex("""هدية|هدايا|عيدية|تحويل وارد|gift|transfer in""", RegexOption.IGNORE_CASE)
    private val KW_REFUND = Regex("""استرداد|مرتجع|كاش باك|refund|cashback|rebate""", RegexOption.IGNORE_CASE)

    fun round2(value: Double): Double =
        if (value.isFinite()) (value * 100.0).roundToLong() / 100.0 else 0.0

    fun moneyFormat(value: Double): String {
        val v = round2(value)
        val df = MONEY_FORMAT_TL.get()!!
        return df.format(if (abs(v) < 0.005) 0.0 else v)
    }

    fun signedMoneyFormat(value: Double): String {
        val v = round2(value)
        return when {
            v > 0.004 -> "+${moneyFormat(v)}"
            v < -0.004 -> "-${moneyFormat(abs(v))}"
            else -> "0"
        }
    }

    fun categoryIcon(name: String?): String = CATEGORY_ICONS[name] ?: "🏷️"

    fun defaultIconKeyForCategory(name: String?): String = CATEGORY_DEFAULT_ICON_KEYS[name] ?: "tag"

    fun resolveTemplateIcon(icon: String?, cat: String?): String {
        val raw = icon?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            return TEMPLATE_ICON_MAP[raw] ?: raw
        }
        return categoryIcon(cat)
    }

    fun todayIso(): String {
        return ISO_DATE_FORMAT_TL.get()!!.format(Date())
    }

    fun currentMonthIso(): String = todayIso().take(7)

    fun dateIsoFromMillis(ms: Long): String {
        return ISO_DATE_FORMAT_TL.get()!!.format(Date(ms))
    }

    fun nextMonth(ym: String): String {
        val parts = ym.split("-")
        if (parts.size < 2) return currentMonthIso()
        var y = parts[0].toIntOrNull() ?: 2026
        var m = (parts[1].toIntOrNull() ?: 1) + 1
        if (m > 12) {
            m = 1
            y += 1
        }
        return String.format(Locale.US, "%04d-%02d", y, m)
    }

    fun prevMonth(ym: String): String {
        val parts = ym.split("-")
        if (parts.size < 2) return currentMonthIso()
        var y = parts[0].toIntOrNull() ?: 2026
        var m = (parts[1].toIntOrNull() ?: 1) - 1
        if (m < 1) {
            m = 12
            y -= 1
        }
        return String.format(Locale.US, "%04d-%02d", y, m)
    }

    fun daysInMonth(ym: String): Int {
        val parts = ym.split("-")
        val y = parts.getOrNull(0)?.toIntOrNull() ?: 2026
        val m = (parts.getOrNull(1)?.toIntOrNull() ?: 1).coerceIn(1, 12)
        val cal = Calendar.getInstance(Locale.US)
        cal.set(y, m - 1, 1)
        return cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    }

    fun monthLabel(ym: String?, lang: String = "ar"): String {
        if (ym.isNullOrBlank() || ym == "all") {
            return if (lang == "en") "All months" else "كل الشهور"
        }
        val parts = ym.split("-")
        val y = parts.getOrNull(0) ?: ""
        val mIdx = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
        val names = if (lang == "en") EN_MONTHS else AR_MONTHS
        val mName = names.getOrElse(mIdx) { parts.getOrNull(1) ?: "" }
        return "$mName $y"
    }

    fun monthShortLabel(ym: String, lang: String = "ar"): String {
        val parts = ym.split("-")
        val mIdx = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
        return if (lang == "en") EN_MONTHS.getOrElse(mIdx) { ym } else AR_MONTHS_SHORT.getOrElse(mIdx) { ym }
    }

    fun dateLabel(isoDate: String, lang: String = "ar"): String {
        val sdf = ISO_DATE_FORMAT_TL.get()!!
        val td = sdf.format(Date())
        if (isoDate == td) return if (lang == "en") "Today" else "اليوم"
        val cal = Calendar.getInstance(Locale.US)
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val yd = sdf.format(cal.time)
        return if (isoDate == yd) {
            if (lang == "en") "Yesterday" else "امبارح"
        } else {
            isoDate
        }
    }

    /**
     * Deterministic reminder ID hash matching Reminders.kt hs(id)
     */
    fun hs(id: String): Int {
        var h = 7L
        for (ch in id) {
            h = (h * 31L + ch.code.toLong()) % 2_000_000_000L
        }
        return (h.toInt() and 0x7FFFFFFF) + 10
    }

    fun suggestCategoryForNote(note: String, type: String = "expense"): String? {
        if (note.isBlank()) return null
        if (type == "income") {
            return when {
                KW_SALARY.containsMatchIn(note) -> "راتب"
                KW_FREELANCE.containsMatchIn(note) -> "عمل حر"
                KW_CLIENT.containsMatchIn(note) -> "تحصيل عملاء"
                KW_REFUND.containsMatchIn(note) -> "استرداد وكاش باك"
                KW_ASSET_RENT.containsMatchIn(note) -> "إيجار وعوائد أصول"
                KW_COMMISSION.containsMatchIn(note) -> "عمولات ومكافآت"
                KW_GIFT.containsMatchIn(note) -> "هدايا وتحويلات"
                KW_INVEST.containsMatchIn(note) -> "استثمار وعوائد"
                KW_TRADE.containsMatchIn(note) -> "أرباح تجارة"
                else -> null
            }
        }
        return when {
            KW_PHARMACY.containsMatchIn(note) -> "أدوية وصيدلية"
            KW_HEALTH.containsMatchIn(note) -> "صحة وكشف طبي"
            KW_GROCERY.containsMatchIn(note) -> "بقالة وسوبرماركت"
            KW_FOOD.containsMatchIn(note) -> "طعام وشراب"
            KW_INST.containsMatchIn(note) -> "التزامات وأقساط"
            KW_RENT.containsMatchIn(note) -> "سكن وإيجار"
            KW_BILLS.containsMatchIn(note) -> "فواتير وخدمات"
            KW_CAR.containsMatchIn(note) -> "مواصلات وبنزين"
            else -> null
        }
    }

    private val NON_LABEL_DIGITS_AND_PUNCT = Regex("""[0-9٠-٩#/\-:._]+""")
    private val MULTI_SPACE = Regex("""\s+""")

    fun isAutoLearnedTemplate(tpl: QuickTemplate): Boolean =
        tpl.id.startsWith(AUTO_TEMPLATE_ID_PREFIX)

    private fun normalizeTemplateLabelKey(text: String): String {
        val stripped = text.trim()
            .replace(NON_LABEL_DIGITS_AND_PUNCT, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
            .lowercase(Locale.ROOT)
        return stripped
    }

    /**
     * Automatically learns quick templates from the user's repeated past expense & income transactions.
     * - Groups transactions by (type + normalized note), or (type + category) when note is blank.
     * - Promotes any pattern repeated >= minOccurrences (default 2) into a ready-to-use quick template.
     * - Uses the latest transaction's amount, most frequent account, and automatic small category icon.
     * - Preserves all user-created manual templates and respects dismissed auto-learned template IDs.
     */
    fun syncLearnedTemplates(
        accounts: List<AccountModel>,
        existingTemplates: List<QuickTemplate>,
        dismissedAutoIds: Set<String> = emptySet(),
        minOccurrences: Int = 2,
        maxLearned: Int = 12
    ): List<QuickTemplate> {
        val manualTemplates = existingTemplates.filterNot { isAutoLearnedTemplate(it) }
        val manualSignatureSet = manualTemplates.map { tpl ->
            val norm = normalizeTemplateLabelKey(tpl.name).ifEmpty { tpl.name.trim().lowercase(Locale.ROOT) }
            "${tpl.type}|$norm"
        }.toSet()

        val activeAccounts = accounts.filter { !it.arch && !it.deleted }
        val activeAccIds = activeAccounts.map { it.id }.toSet()

        data class TxSample(
            val accountId: String,
            val tx: TransactionModel,
            val cleanNote: String
        )

        val groups = linkedMapOf<String, MutableList<TxSample>>()
        for (acc in activeAccounts) {
            for (tx in acc.tx) {
                if (tx.type != "expense" && tx.type != "income") continue
                if (tx.amount <= 0.0) continue
                if (tx.cat == "رصيد افتتاحي") continue

                val cleanNote = tx.note.trim().replace(MULTI_SPACE, " ")
                val normNote = normalizeTemplateLabelKey(cleanNote)
                val groupKey = if (normNote.length >= 2) {
                    "${tx.type}|n|$normNote"
                } else {
                    val catNorm = tx.cat.trim().ifEmpty { if (tx.type == "income") "راتب" else "عام" }
                    "${tx.type}|c|$catNorm"
                }
                groups.getOrPut(groupKey) { mutableListOf() }
                    .add(TxSample(acc.id, tx, cleanNote))
            }
        }

        data class RankedLearned(
            val template: QuickTemplate,
            val count: Int,
            val latestDate: String,
            val latestTs: Long
        )

        val candidates = mutableListOf<RankedLearned>()
        for ((groupKey, samples) in groups) {
            if (samples.size < minOccurrences) continue
            val autoId = "$AUTO_TEMPLATE_ID_PREFIX${hs(groupKey)}"
            if (autoId in dismissedAutoIds) continue

            val sortedDesc = samples.sortedWith(
                compareByDescending<TxSample> { it.tx.date }
                    .thenByDescending { it.tx.createdAtMs }
            )
            val latest = sortedDesc.first()
            val txType = latest.tx.type

            val resolvedCat = sortedDesc
                .firstOrNull { it.tx.cat.isNotBlank() && it.tx.cat != "عام" }?.tx?.cat
                ?: latest.tx.cat.ifBlank { if (txType == "income") "راتب" else "عام" }

            val resolvedName = (sortedDesc.firstOrNull { it.cleanNote.isNotEmpty() }?.cleanNote
                ?: resolvedCat).take(50)

            val normResolvedName = normalizeTemplateLabelKey(resolvedName).ifEmpty { resolvedName.lowercase(Locale.ROOT) }
            if ("$txType|$normResolvedName" in manualSignatureSet) continue

            // Most frequently used active account (tie-broken by most recent occurrence)
            val accCounts = samples.groupingBy { it.accountId }.eachCount()
            val bestAccId = accCounts.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Int>> { it.value }
                        .thenByDescending { entry ->
                            sortedDesc.firstOrNull { it.accountId == entry.key }?.tx?.createdAtMs ?: 0L
                        }
                )
                .firstOrNull { it.key in activeAccIds }?.key.orEmpty()

            val iconKey = defaultIconKeyForCategory(resolvedCat)

            candidates.add(
                RankedLearned(
                    template = QuickTemplate(
                        id = autoId,
                        name = resolvedName,
                        cat = resolvedCat,
                        amount = round2(latest.tx.amount),
                        type = txType,
                        accountId = bestAccId,
                        icon = iconKey
                    ),
                    count = samples.size,
                    latestDate = latest.tx.date,
                    latestTs = latest.tx.createdAtMs
                )
            )
        }

        val learned = candidates
            .sortedWith(
                compareByDescending<RankedLearned> { it.count }
                    .thenByDescending { it.latestDate }
                    .thenByDescending { it.latestTs }
            )
            .take(maxLearned)
            .map { it.template }

        return manualTemplates + learned
    }

    /**
     * Exact port of `applyRec(a)` — applies due recurring entries on active accounts only.
     */
    fun applyDueRecurringRules(accounts: List<AccountModel>, today: String = todayIso()): Pair<List<AccountModel>, Boolean> {
        val cm = today.take(7)
        var changed = false
        val updatedAccounts = accounts.map { acc ->
            if (acc.arch || acc.deleted || acc.rec.isEmpty()) {
                acc
            } else {
                var accChanged = false
                val newTxs = acc.tx.toMutableList()
                val updatedRecs = acc.rec.map { rule ->
                    var curLast = rule.last.trim()
                    if (!Regex("""^\d{4}-\d{2}$""").matches(curLast)) curLast = cm
                    var guard = 0
                    while (curLast < cm && guard < 60) {
                        guard++
                        val nxt = nextMonth(curLast)
                        if (nxt <= curLast) break
                        val maxDay = daysInMonth(nxt)
                        val dNum = rule.day.coerceIn(1, maxDay)
                        val dateStr = "$nxt-${dNum.toString().padStart(2, '0')}"
                        if (dateStr > today) break
                        curLast = nxt
                        newTxs.add(
                            TransactionModel(
                                id = newUid(),
                                type = rule.type,
                                cat = rule.cat,
                                amount = rule.amount,
                                date = dateStr,
                                note = rule.note,
                                auto = 1,
                                createdAtMs = System.currentTimeMillis()
                            )
                        )
                        accChanged = true
                        changed = true
                    }
                    if (curLast != rule.last) rule.copy(last = curLast) else rule
                }
                if (accChanged) acc.copy(tx = newTxs, rec = updatedRecs) else acc
            }
        }
        return updatedAccounts to changed
    }

    fun isIncludedInCumulativeBalance(tx: TransactionModel, baseline: ReconciliationBaseline?): Boolean {
        if (baseline == null || !baseline.isActive) return true
        if (baseline.sourceFingerprint.isNotEmpty() && tx.smsFingerprint == baseline.sourceFingerprint) {
            return false
        }
        val bTs = baseline.effectiveBaselineTimestamp
        if (bTs > 0L) {
            if (tx.createdAtMs > 0L) {
                return tx.createdAtMs > bTs
            }
            if (tx.date.isNotEmpty()) {
                val bDateStr = baseline.effectiveBaselineDate.ifEmpty { dateIsoFromMillis(bTs) }
                if (tx.date < bDateStr) return false
                if (tx.date > bDateStr) return true
                return false
            }
        }
        if (baseline.effectiveBaselineDate.isNotEmpty() && tx.date.isNotEmpty()) {
            return tx.date > baseline.effectiveBaselineDate
        }
        return true
    }

    fun calcAccountStats(account: AccountModel?, monthFilter: String = "all"): AccountStats {
        if (account == null) {
            return AccountStats(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false, emptyMap(), emptyList())
        }
        var inc = 0.0
        var exp = 0.0
        var trIn = 0.0
        var trOut = 0.0
        val by = linkedMapOf<String, Double>()

        val rows = if (monthFilter == "all" || monthFilter.isBlank()) {
            account.tx
        } else {
            account.tx.filter { it.date.startsWith(monthFilter) }
        }

        for (d in rows) {
            val amt = d.amount
            when (d.type) {
                "income" -> inc += amt
                "expense" -> {
                    exp += amt
                    val cName = d.cat.ifBlank { "عام" }
                    by[cName] = round2((by[cName] ?: 0.0) + amt)
                }
                "transfer" -> {
                    if (d.dir == "in") trIn += amt else trOut += amt
                }
            }
        }
        val netMovement = inc - exp

        val rb = if (account.reconciliationBaseline.isActive) account.reconciliationBaseline else null
        val baselineAmt = rb?.baselineAmount ?: 0.0
        var cumInc = 0.0
        var cumExp = 0.0
        var cumTrIn = 0.0
        var cumTrOut = 0.0
        for (d in account.tx) {
            if (!isIncludedInCumulativeBalance(d, rb)) continue
            val amt = d.amount
            when (d.type) {
                "income" -> cumInc += amt
                "expense" -> cumExp += amt
                "transfer" -> if (d.dir == "in") cumTrIn += amt else cumTrOut += amt
            }
        }
        val ledgerBalance = baselineAmt + cumInc - cumExp + cumTrIn - cumTrOut
        val periodBalance = if (monthFilter == "all" || monthFilter.isBlank()) {
            ledgerBalance
        } else {
            inc - exp + trIn - trOut
        }

        return AccountStats(
            inc = round2(inc),
            exp = round2(exp),
            trIn = round2(trIn),
            trOut = round2(trOut),
            net = round2(netMovement),
            bal = round2(periodBalance),
            ledgerBal = round2(ledgerBalance),
            baselineAmount = round2(baselineAmt),
            baselineActive = rb != null,
            byCategory = by,
            rows = rows
        )
    }

    fun calcMoneyTrackerAccountStats(mtAcc: MtAccount?, allTxs: List<MtTransaction>): MoneyTrackerAccountStats {
        if (mtAcc == null) {
            return MoneyTrackerAccountStats(0.0, 0.0, 0.0, 0.0, 0, emptyList())
        }
        val list = allTxs.filter { it.mtAccId == mtAcc.id }
        var totalIn = 0.0
        var totalOut = 0.0
        for (t in list) {
            if (t.dir == "in") totalIn += t.amount else totalOut += t.amount
        }
        val ob = mtAcc.openingBalance
        return MoneyTrackerAccountStats(
            openingBalance = round2(ob),
            totalIn = round2(totalIn),
            totalOut = round2(totalOut),
            appBalance = round2(ob + totalIn - totalOut),
            txCount = list.size,
            list = list
        )
    }

    fun getMoneyTrackerAlert(mtAcc: MtAccount, appBalance: Double, accTxs: List<MtTransaction>): MoneyTrackerAlert {
        var latestBankTx: MtTransaction? = null
        for (t in accTxs) {
            if (t.bankBalance == null) continue
            if (latestBankTx == null || t.ts >= latestBankTx.ts) {
                latestBankTx = t
            }
        }
        if (latestBankTx == null || latestBankTx.bankBalance == null) {
            return MoneyTrackerAlert(false, null, null, 0.0, false, false)
        }
        val diff = round2(latestBankTx.bankBalance - appBalance)
        val hasMismatch = abs(diff) >= 0.01
        val showWarning = hasMismatch && mtAcc.ignoredAlertTxId != latestBankTx.id
        return MoneyTrackerAlert(
            hasBankBalance = true,
            bankBalance = round2(latestBankTx.bankBalance),
            latestTx = latestBankTx,
            diff = diff,
            hasMismatch = hasMismatch,
            showWarning = showWarning
        )
    }

    fun categoryColor(catName: String, cats: CategorySet, type: String = "expense"): String {
        val list = if (type == "income") cats.income else cats.expense
        return list.firstOrNull { it.name == catName }?.color ?: when (catName) {
            "تحويل" -> "#2E86C1"
            "راتب" -> "#16865A"
            else -> "#16865A"
        }
    }

    fun categoryBudgetsSummary(
        account: AccountModel,
        cats: CategorySet,
        monthFilter: String
    ): List<CategoryBudgetStatus> {
        val targetMonth = if (monthFilter == "all" || monthFilter.isBlank()) currentMonthIso() else monthFilter
        val monthStats = calcAccountStats(account, targetMonth)
        return cats.expense.mapNotNull { c ->
            val lim = account.limits[c.name] ?: 0.0
            if (lim <= 0.0) return@mapNotNull null
            val spent = round2(monthStats.byCategory[c.name] ?: 0.0)
            val pct = ((spent / lim) * 100.0).roundToLong().toInt()
            CategoryBudgetStatus(
                category = c.name,
                color = c.color,
                limit = round2(lim),
                spent = spent,
                percent = pct,
                remaining = round2(maxOf(0.0, lim - spent))
            )
        }
    }

    fun sixMonthChartSeries(account: AccountModel, endMonth: String = currentMonthIso(), lang: String = "ar"): List<MonthPoint> {
        val months = ArrayList<String>(6)
        var m = if (endMonth == "all" || endMonth.isBlank()) currentMonthIso() else endMonth
        repeat(6) {
            months.add(0, m)
            m = prevMonth(m)
        }
        val monthSet = months.toHashSet()
        val incMap = HashMap<String, Double>(6)
        val expMap = HashMap<String, Double>(6)
        for (tx in account.tx) {
            if (tx.date.length < 7) continue
            val ym = tx.date.substring(0, 7)
            if (ym !in monthSet) continue
            when (tx.type) {
                "income" -> incMap[ym] = (incMap[ym] ?: 0.0) + tx.amount
                "expense" -> expMap[ym] = (expMap[ym] ?: 0.0) + tx.amount
            }
        }
        return months.map { ym ->
            MonthPoint(
                ym = ym,
                shortLabel = monthShortLabel(ym, lang),
                income = round2(incMap[ym] ?: 0.0),
                expense = round2(expMap[ym] ?: 0.0)
            )
        }
    }

    /**
     * Computes a rolling multi-month comparison series across either all active accounts
     * or a single active account. Internal transfers between the user's own accounts are
     * excluded from income/expense aggregation to prevent double-counting.
     */
    fun monthlyComparisonSeries(
        accounts: List<AccountModel>,
        activeAccount: AccountModel?,
        includeAllAccounts: Boolean = true,
        monthCount: Int = 12,
        endMonth: String = currentMonthIso(),
        lang: String = "ar"
    ): List<MonthlyComparisonPoint> {
        val count = monthCount.coerceIn(1, 24)
        val targetAccounts = if (includeAllAccounts) {
            accounts.filter { !it.arch && !it.deleted }
        } else {
            listOfNotNull(activeAccount)
        }

        val months = mutableListOf<String>()
        var cursor = if (endMonth == "all" || endMonth.isBlank()) currentMonthIso() else endMonth
        repeat(count + 1) {
            months.add(0, cursor)
            cursor = prevMonth(cursor)
        }

        val incomeByMonth = HashMap<String, Double>(months.size)
        val expenseByMonth = HashMap<String, Double>(months.size)
        val countByMonth = HashMap<String, Int>(months.size)
        val catByMonth = HashMap<String, LinkedHashMap<String, Double>>(months.size)
        val monthSet = months.toHashSet()

        for (acc in targetAccounts) {
            for (tx in acc.tx) {
                val ym = tx.date.take(7)
                if (ym !in monthSet) continue
                val amt = tx.amount
                if (!amt.isFinite() || amt <= 0.0) continue

                when (tx.type) {
                    "income" -> {
                        incomeByMonth[ym] = (incomeByMonth[ym] ?: 0.0) + amt
                        countByMonth[ym] = (countByMonth[ym] ?: 0) + 1
                    }
                    "expense" -> {
                        expenseByMonth[ym] = (expenseByMonth[ym] ?: 0.0) + amt
                        countByMonth[ym] = (countByMonth[ym] ?: 0) + 1
                        val catMap = catByMonth.getOrPut(ym) { linkedMapOf() }
                        val cName = tx.cat.ifBlank { "عام" }
                        catMap[cName] = round2((catMap[cName] ?: 0.0) + amt)
                    }
                    "transfer" -> {
                        if (tx.transferScope == "external") {
                            countByMonth[ym] = (countByMonth[ym] ?: 0) + 1
                            if (tx.dir == "in") {
                                incomeByMonth[ym] = (incomeByMonth[ym] ?: 0.0) + amt
                            } else {
                                expenseByMonth[ym] = (expenseByMonth[ym] ?: 0.0) + amt
                                val catMap = catByMonth.getOrPut(ym) { linkedMapOf() }
                                val cName = tx.cat.ifBlank { "تحويل" }
                                catMap[cName] = round2((catMap[cName] ?: 0.0) + amt)
                            }
                        }
                    }
                }
            }
        }

        val result = ArrayList<MonthlyComparisonPoint>(count)
        for (i in 1 until months.size) {
            val ym = months[i]
            val prevYm = months[i - 1]
            val inc = round2(incomeByMonth[ym] ?: 0.0)
            val exp = round2(expenseByMonth[ym] ?: 0.0)
            val net = round2(inc - exp)
            val prevExp = round2(expenseByMonth[prevYm] ?: 0.0)
            val savingsRate = if (inc > 0.0) round2((net / inc) * 100.0) else null
            val momExp = if (prevExp > 0.0) round2(((exp - prevExp) / prevExp) * 100.0) else null
            result.add(
                MonthlyComparisonPoint(
                    ym = ym,
                    shortLabel = monthShortLabel(ym, lang),
                    fullLabel = monthLabel(ym, lang),
                    income = inc,
                    expense = exp,
                    net = net,
                    savingsRatePct = savingsRate,
                    momExpensePct = momExp,
                    txCount = countByMonth[ym] ?: 0,
                    byCategory = catByMonth[ym]?.toMap() ?: emptyMap()
                )
            )
        }
        return result
    }

    fun checkCategoryBudgetAlert(
        account: AccountModel,
        catName: String,
        dateIso: String,
        cats: CategorySet,
        lang: String = "ar"
    ): String? {
        if (catName.isBlank()) return null
        val lim = account.limits[catName] ?: 0.0
        if (lim <= 0.0) return null
        val m = dateIso.take(7).ifBlank { currentMonthIso() }
        val spent = calcAccountStats(account, m).byCategory[catName] ?: 0.0
        val pct = ((spent / lim) * 100.0).roundToLong().toInt()
        return when {
            pct >= 100 -> if (lang == "en") {
                "⚠ Alert: Exceeded \"$catName\" budget ($pct% — ${moneyFormat(spent)} / ${moneyFormat(lim)} EGP)"
            } else {
                "⚠ تنبيه: تجاوزت ميزانية \"$catName\" ($pct% — ${moneyFormat(spent)} من ${moneyFormat(lim)} ج.م)"
            }
            pct >= 80 -> if (lang == "en") {
                "⚠ Alert: Used $pct% of \"$catName\" budget (${moneyFormat(spent)} / ${moneyFormat(lim)} EGP)"
            } else {
                "⚠ تنبيه: استهلكت $pct% من ميزانية \"$catName\" (${moneyFormat(spent)} من ${moneyFormat(lim)} ج.م)"
            }
            else -> null
        }
    }

    fun debtSummary(account: AccountModel): Triple<Double, Double, Double> {
        var owedByMe = 0.0
        var owedToMe = 0.0
        var overdue = 0.0
        val td = todayIso()
        for (d in account.debts) {
            if (d.done) continue
            val rem = round2(maxOf(0.0, d.amount - d.paid))
            if (d.type == "on") owedByMe += rem else owedToMe += rem
            if (d.due.isNotBlank() && d.due <= td && rem > 0.0) overdue += rem
        }
        return Triple(round2(owedByMe), round2(owedToMe), round2(overdue))
    }

    fun customerTotals(customer: CustomerModel): Triple<Double, Double, Double> {
        var charges = 0.0 // "on" عليه
        var payments = 0.0 // "for" له
        for (e in customer.entries) {
            if (e.type == "on") charges += e.amount else payments += e.amount
        }
        return Triple(round2(charges), round2(payments), round2(charges - payments))
    }

    fun allMonthsInAccount(account: AccountModel): List<String> {
        val set = linkedSetOf(currentMonthIso())
        for (t in account.tx) {
            if (t.date.length >= 7) set.add(t.date.take(7))
        }
        return set.sortedDescending()
    }

    private fun parseIsoToCalendar(iso: String): Calendar? {
        val m = ISO_DATE_REGEX.matchEntire(iso.trim()) ?: return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        val mo = (m.groupValues[2].toIntOrNull() ?: return null).coerceIn(1, 12)
        val d = (m.groupValues[3].toIntOrNull() ?: return null).coerceIn(1, 31)
        val cal = Calendar.getInstance(Locale.US)
        cal.clear()
        cal.set(y, mo - 1, d)
        return cal
    }

    private fun parseIsoToUtcCalendar(iso: String): Calendar? {
        val m = ISO_DATE_REGEX.matchEntire(iso.trim()) ?: return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        val mo = (m.groupValues[2].toIntOrNull() ?: return null).coerceIn(1, 12)
        val d = (m.groupValues[3].toIntOrNull() ?: return null).coerceIn(1, 31)
        val cal = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"), Locale.US)
        cal.clear()
        cal.set(y, mo - 1, d)
        return cal
    }

    fun shiftDaysIso(isoDate: String, deltaDays: Int): String {
        val cal = parseIsoToCalendar(isoDate) ?: Calendar.getInstance(Locale.US)
        cal.add(Calendar.DAY_OF_YEAR, deltaDays)
        return ISO_DATE_FORMAT_TL.get()!!.format(cal.time)
    }

    fun daysBetweenIso(fromDate: String, toDate: String): Int {
        val c1 = parseIsoToUtcCalendar(fromDate) ?: return 0
        val c2 = parseIsoToUtcCalendar(toDate) ?: return 0
        val diffMs = c2.timeInMillis - c1.timeInMillis
        return (diffMs / 86_400_000L).toInt()
    }

    fun defaultDateRangeForMonth(monthFilter: String, account: AccountModel?): Pair<String, String> {
        val today = todayIso()
        if (monthFilter.isBlank() || monthFilter == "all") {
            val earliest = account?.tx
                ?.mapNotNull { it.date.takeIf { d -> d.length == 10 } }
                ?.minOrNull()
                ?: shiftDaysIso(today, -29)
            return normalizeDateRange(earliest, today, currentMonthIso())
        }
        val ym = monthFilter.take(7)
        val start = "$ym-01"
        val maxDay = daysInMonth(ym)
        val monthEnd = "$ym-${maxDay.toString().padStart(2, '0')}"
        val end = if (ym == currentMonthIso() && today < monthEnd) today else monthEnd
        return normalizeDateRange(start, end, ym)
    }

    fun normalizeDateRange(
        fromDate: String?,
        toDate: String?,
        fallbackMonth: String = currentMonthIso()
    ): Pair<String, String> {
        val today = todayIso()
        val fallbackYm = if (fallbackMonth.isBlank() || fallbackMonth == "all") currentMonthIso() else fallbackMonth.take(7)
        val defaultFrom = "$fallbackYm-01"
        val defaultTo = if (fallbackYm == currentMonthIso()) today else "$fallbackYm-${daysInMonth(fallbackYm).toString().padStart(2, '0')}"

        val cleanFrom = fromDate?.trim()?.takeIf { ISO_DATE_REGEX.matches(it) } ?: defaultFrom
        val cleanTo = toDate?.trim()?.takeIf { ISO_DATE_REGEX.matches(it) } ?: defaultTo
        return if (cleanFrom <= cleanTo) cleanFrom to cleanTo else cleanTo to cleanFrom
    }

    fun calcAccountStatsByDateRange(
        account: AccountModel?,
        fromDate: String,
        toDate: String
    ): AccountStats {
        if (account == null) {
            return AccountStats(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false, emptyMap(), emptyList())
        }
        val (normFrom, normTo) = normalizeDateRange(fromDate, toDate)
        var inc = 0.0
        var exp = 0.0
        var trIn = 0.0
        var trOut = 0.0
        val by = linkedMapOf<String, Double>()

        val rows = account.tx.filter { tx ->
            tx.date.length >= 10 && tx.date >= normFrom && tx.date <= normTo
        }

        for (d in rows) {
            val amt = d.amount
            when (d.type) {
                "income" -> inc += amt
                "expense" -> {
                    exp += amt
                    val cName = d.cat.ifBlank { "عام" }
                    by[cName] = round2((by[cName] ?: 0.0) + amt)
                }
                "transfer" -> {
                    if (d.dir == "in") trIn += amt else trOut += amt
                }
            }
        }
        val netMovement = inc - exp

        val rb = if (account.reconciliationBaseline.isActive) account.reconciliationBaseline else null
        val baselineAmt = rb?.baselineAmount ?: 0.0
        var cumInc = 0.0
        var cumExp = 0.0
        var cumTrIn = 0.0
        var cumTrOut = 0.0
        for (d in account.tx) {
            if (!isIncludedInCumulativeBalance(d, rb)) continue
            val amt = d.amount
            when (d.type) {
                "income" -> cumInc += amt
                "expense" -> cumExp += amt
                "transfer" -> if (d.dir == "in") cumTrIn += amt else cumTrOut += amt
            }
        }
        val ledgerBalance = baselineAmt + cumInc - cumExp + cumTrIn - cumTrOut
        val periodBalance = inc - exp + trIn - trOut

        return AccountStats(
            inc = round2(inc),
            exp = round2(exp),
            trIn = round2(trIn),
            trOut = round2(trOut),
            net = round2(netMovement),
            bal = round2(periodBalance),
            ledgerBal = round2(ledgerBalance),
            baselineAmount = round2(baselineAmt),
            baselineActive = rb != null,
            byCategory = by,
            rows = rows
        )
    }

    /**
     * Builds grouped Income vs. Expense + Net buckets over an arbitrary inclusive day range,
     * automatically choosing Daily (<=16d), Weekly (17..92d), or Monthly (>92d) resolution
     * to mirror the Dashboard comparison chart cleanly inside exported statements.
     */
    fun statementFlowSeries(
        rows: List<TransactionModel>,
        fromDate: String,
        toDate: String,
        lang: String = "ar"
    ): List<StatementChartBucket> {
        val (normFrom, normTo) = normalizeDateRange(fromDate, toDate)
        val spanDays = maxOf(0, daysBetweenIso(normFrom, normTo))

        data class MutableBucket(val key: String, val startIso: String, val endIso: String, val label: String, var inc: Double = 0.0, var exp: Double = 0.0)

        val buckets = mutableListOf<MutableBucket>()
        val sdf = ISO_DATE_FORMAT_TL.get()!!

        when {
            spanDays <= 16 -> {
                val cal = parseIsoToCalendar(normFrom) ?: Calendar.getInstance(Locale.US)
                for (i in 0..spanDays) {
                    val iso = sdf.format(cal.time)
                    val label = "${iso.substring(8, 10)}/${iso.substring(5, 7)}"
                    buckets.add(MutableBucket(iso, iso, iso, label))
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
            }
            spanDays <= 92 -> {
                var curStart = normFrom
                var idx = 0
                while (curStart <= normTo && idx < 16) {
                    val rawEnd = shiftDaysIso(curStart, 6)
                    val curEnd = if (rawEnd > normTo) normTo else rawEnd
                    val label = "${curStart.substring(8, 10)}/${curStart.substring(5, 7)}"
                    buckets.add(MutableBucket("$curStart..$curEnd", curStart, curEnd, label))
                    curStart = shiftDaysIso(curEnd, 1)
                    idx++
                }
            }
            else -> {
                var ym = normFrom.take(7)
                val endYm = normTo.take(7)
                val multiYear = normFrom.take(4) != normTo.take(4)
                var guard = 0
                while (ym <= endYm && guard < 24) {
                    val maxD = daysInMonth(ym)
                    val mStart = "$ym-01"
                    val mEnd = "$ym-${maxD.toString().padStart(2, '0')}"
                    val shortM = monthShortLabel(ym, lang)
                    val label = if (multiYear) "$shortM ${ym.substring(2, 4)}" else shortM
                    buckets.add(MutableBucket(ym, mStart, mEnd, label))
                    ym = nextMonth(ym)
                    guard++
                }
            }
        }

        for (tx in rows) {
            if (tx.date.length < 10 || tx.date < normFrom || tx.date > normTo) continue
            val amt = tx.amount
            if (!amt.isFinite() || amt <= 0.0) continue
            val target = buckets.firstOrNull { tx.date >= it.startIso && tx.date <= it.endIso } ?: continue
            when (tx.type) {
                "income" -> target.inc += amt
                "expense" -> target.exp += amt
                "transfer" -> {
                    if (tx.transferScope == "external") {
                        if (tx.dir == "in") target.inc += amt else target.exp += amt
                    }
                }
            }
        }

        return buckets.map { b ->
            val inc = round2(b.inc)
            val exp = round2(b.exp)
            StatementChartBucket(
                key = b.key,
                label = b.label,
                income = inc,
                expense = exp,
                net = round2(inc - exp)
            )
        }
    }
}
