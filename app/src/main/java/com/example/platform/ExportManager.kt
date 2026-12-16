package com.example.platform

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.example.data.AccountModel
import com.example.data.CategorySet
import com.example.data.CustomerModel
import com.example.data.FinanceCalculator
import com.example.data.MiniCalcEvaluator
import com.example.data.StatementChartBucket
import com.example.data.TransactionModel
import com.example.data.newUid
import com.example.security.SharedExportsCache
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * Generates native PDF statements with embedded dashboard-style charts (grouped Income/Expense + Net line
 * and Category Donut + share bars), PNG report cards, UTF-8 CSV exports/imports, and Excel SpreadsheetML (.xls)
 * files filtered by exact day-to-day date ranges, shared via FileProvider.
 */
class ExportManager(private val context: Context) {

    fun shareCsv(account: AccountModel, monthFilter: String, lang: String): Intent? {
        val (from, to) = FinanceCalculator.defaultDateRangeForMonth(monthFilter, account)
        return shareCsvByRange(account, from, to, lang)
    }

    fun shareCsvByRange(account: AccountModel, fromDate: String, toDate: String, lang: String): Intent? {
        val (normFrom, normTo) = FinanceCalculator.normalizeDateRange(fromDate, toDate)
        val stats = FinanceCalculator.calcAccountStatsByDateRange(account, normFrom, normTo)
        val rows = stats.rows.sortedByDescending { it.date }
        val sb = StringBuilder("\uFEFF")
        sb.appendLine("Type,Direction,Scope,Category,Amount,Date,Note,Counterparty")
        for (t in rows) {
            val cparty = when {
                t.type == "transfer" && t.transferScope == "external" -> t.externalParty
                t.dir == "out" -> t.toAccName
                t.dir == "in" -> t.fromAccName
                else -> ""
            }
            val vals = listOf(
                sanitizeSpreadsheetFormula(t.type),
                sanitizeSpreadsheetFormula(t.dir),
                sanitizeSpreadsheetFormula(t.transferScope),
                sanitizeSpreadsheetFormula(t.cat),
                t.amount.toString(),
                sanitizeSpreadsheetFormula(t.date),
                sanitizeSpreadsheetFormula(t.note),
                sanitizeSpreadsheetFormula(cparty)
            ).joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" }
            sb.appendLine(vals)
        }
        return shareFileContent(
            "naqdi-${safeSlug(account.name)}-${normFrom}_to_${normTo}.csv",
            sb.toString().toByteArray(Charsets.UTF_8),
            "text/csv"
        )
    }

    fun parseCsvImport(rawCsv: String): List<TransactionModel> {
        val records = parseCsvRecords(rawCsv.removePrefix("\uFEFF"))
        if (records.size <= 1) return emptyList()
        val imported = mutableListOf<TransactionModel>()
        val maxRecords = minOf(records.size, MAX_CSV_IMPORT_ROWS + 1)
        for (idx in 1 until maxRecords) {
            val cols = records[idx]
            if (cols.size < 6) continue
            val rawType = cols[0].trim().lowercase()
            val dir = cols[1].trim().lowercase()
            val scope = cols[2].trim().lowercase()
            val cat = cols[3].trim().take(60).ifEmpty { "عام" }
            val amt = MiniCalcEvaluator.normalize(cols[4].trim()).toDoubleOrNull() ?: continue
            if (!amt.isFinite() || amt <= 0.0 || amt > 1_000_000_000.0) continue
            val date = normalizeCsvDateIso(cols[5].trim())
            val note = cols.getOrElse(6) { "" }.trim().take(240)
            val party = cols.getOrElse(7) { "" }.trim().take(80)
            val type = when (rawType) {
                "income", "دخل" -> "income"
                "transfer", "تحويل" -> "transfer"
                else -> "expense"
            }
            val resolvedDir = if (type == "transfer") (if (dir == "in") "in" else "out") else ""
            val resolvedScope = if (type == "transfer") (if (scope == "external") "external" else "internal") else ""
            imported.add(
                TransactionModel(
                    id = newUid(),
                    type = type,
                    cat = cat,
                    amount = FinanceCalculator.round2(amt),
                    date = date,
                    note = note,
                    dir = resolvedDir,
                    transferScope = resolvedScope,
                    externalParty = if (type == "transfer" && resolvedScope == "external") party else "",
                    toAccName = if (type == "transfer" && resolvedScope == "internal" && resolvedDir == "out") party else "",
                    fromAccName = if (type == "transfer" && resolvedScope == "internal" && resolvedDir == "in") party else ""
                )
            )
        }
        return imported
    }

    private fun parseCsvRecords(input: String): List<List<String>> {
        val records = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < input.length) {
            val c = input[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < input.length && input[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    row.add(cur.toString())
                    cur.clear()
                }
                (c == '\n' || c == '\r') && !inQuotes -> {
                    if (c == '\r' && i + 1 < input.length && input[i + 1] == '\n') i++
                    row.add(cur.toString())
                    cur.clear()
                    if (row.any { it.isNotBlank() }) {
                        records.add(row.toList())
                    }
                    row.clear()
                }
                else -> cur.append(c)
            }
            i++
        }
        if (cur.isNotEmpty() || row.isNotEmpty()) {
            row.add(cur.toString())
            if (row.any { it.isNotBlank() }) {
                records.add(row.toList())
            }
        }
        return records
    }

    private fun normalizeCsvDateIso(raw: String): String {
        val norm = MiniCalcEvaluator.normalize(raw)
        val m = Regex("""^(\d{4})-(\d{2})-(\d{2})$""").matchEntire(norm) ?: return FinanceCalculator.todayIso()
        val year = m.groupValues[1].toIntOrNull() ?: return FinanceCalculator.todayIso()
        val month = m.groupValues[2].toIntOrNull() ?: return FinanceCalculator.todayIso()
        val day = m.groupValues[3].toIntOrNull() ?: return FinanceCalculator.todayIso()
        if (year !in 2000..2100 || month !in 1..12 || day !in 1..31) return FinanceCalculator.todayIso()
        return norm
    }

    fun shareExcelXls(account: AccountModel, monthFilter: String, lang: String): Intent? {
        val (from, to) = FinanceCalculator.defaultDateRangeForMonth(monthFilter, account)
        return shareExcelXlsByRange(account, from, to, lang)
    }

    fun shareExcelXlsByRange(account: AccountModel, fromDate: String, toDate: String, lang: String): Intent? {
        val (normFrom, normTo) = FinanceCalculator.normalizeDateRange(fromDate, toDate)
        val stats = FinanceCalculator.calcAccountStatsByDateRange(account, normFrom, normTo)
        val rows = stats.rows.sortedByDescending { it.date }

        val sb = StringBuilder()
        sb.append(
            """<?xml version="1.0" encoding="UTF-8"?>
<?mso-application progid="Excel.Sheet"?>
<Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet"
 xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet">
<Worksheet ss:Name="Naqdi Statement">
<Table>
<Row>
  <Cell><Data ss:Type="String">${if (lang == "en") "Account" else "الحساب"}</Data></Cell>
  <Cell><Data ss:Type="String">${escapeExcelXml(account.name)}</Data></Cell>
  <Cell><Data ss:Type="String">${if (lang == "en") "From" else "من"}</Data></Cell>
  <Cell><Data ss:Type="String">${escapeExcelXml(normFrom)}</Data></Cell>
  <Cell><Data ss:Type="String">${if (lang == "en") "To" else "إلى"}</Data></Cell>
  <Cell><Data ss:Type="String">${escapeExcelXml(normTo)}</Data></Cell>
</Row>
<Row>
  <Cell><Data ss:Type="String">${if (lang == "en") "Date" else "التاريخ"}</Data></Cell>
  <Cell><Data ss:Type="String">${if (lang == "en") "Type" else "النوع"}</Data></Cell>
  <Cell><Data ss:Type="String">${if (lang == "en") "Direction" else "الاتجاه"}</Data></Cell>
  <Cell><Data ss:Type="String">${if (lang == "en") "Category" else "الفئة"}</Data></Cell>
  <Cell><Data ss:Type="String">${if (lang == "en") "Amount" else "المبلغ"}</Data></Cell>
  <Cell><Data ss:Type="String">${if (lang == "en") "Counterparty" else "الطرف المقابل"}</Data></Cell>
  <Cell><Data ss:Type="String">${if (lang == "en") "Note" else "ملاحظة"}</Data></Cell>
</Row>"""
        )
        for (t in rows) {
            val typeStr = when (t.type) {
                "income" -> if (lang == "en") "Income" else "دخل"
                "transfer" -> if (lang == "en") "Transfer" else "تحويل"
                else -> if (lang == "en") "Expense" else "مصروف"
            }
            val dirStr = when {
                t.type == "transfer" && t.dir == "in" -> if (lang == "en") "In" else "وارد"
                t.type == "transfer" -> if (lang == "en") "Out" else "صادر"
                else -> ""
            }
            val partyStr = t.externalParty.ifEmpty { if (t.dir == "out") t.toAccName else t.fromAccName }
            sb.append(
                """
<Row>
  <Cell><Data ss:Type="String">${escapeExcelXml(t.date)}</Data></Cell>
  <Cell><Data ss:Type="String">${escapeExcelXml(typeStr)}</Data></Cell>
  <Cell><Data ss:Type="String">${escapeExcelXml(dirStr)}</Data></Cell>
  <Cell><Data ss:Type="String">${escapeExcelXml(t.cat)}</Data></Cell>
  <Cell><Data ss:Type="Number">${t.amount}</Data></Cell>
  <Cell><Data ss:Type="String">${escapeExcelXml(partyStr)}</Data></Cell>
  <Cell><Data ss:Type="String">${escapeExcelXml(t.note)}</Data></Cell>
</Row>"""
            )
        }
        sb.append("\n</Table>\n</Worksheet>\n</Workbook>")
        return shareFileContent(
            "naqdi-${safeSlug(account.name)}-${normFrom}_to_${normTo}.xls",
            sb.toString().toByteArray(Charsets.UTF_8),
            "application/vnd.ms-excel"
        )
    }

    fun shareAccountPdf(
        account: AccountModel,
        monthFilter: String,
        lang: String,
        cats: CategorySet = CategorySet()
    ): Intent? {
        val (from, to) = FinanceCalculator.defaultDateRangeForMonth(monthFilter, account)
        return shareAccountPdfByRange(account, from, to, lang, cats)
    }

    /**
     * Generates a rich multi-page A4 Account Statement PDF for an exact day range [fromDate..toDate],
     * including Dashboard-matching charts:
     *  1) Grouped Income vs. Expense bars + Net Cashflow trend line
     *  2) Expenses by Category Donut Chart + ranked category share bars
     *  3) Full itemized transaction ledger table with pagination
     */
    fun shareAccountPdfByRange(
        account: AccountModel,
        fromDate: String,
        toDate: String,
        lang: String,
        cats: CategorySet = CategorySet()
    ): Intent? {
        return try {
            val file = renderAccountPdfFile(account, fromDate, toDate, lang, cats)
            shareCachedFile(file, "application/pdf")
        } catch (_: Exception) {
            null
        }
    }

    internal fun renderAccountPdfFile(
        account: AccountModel,
        fromDate: String,
        toDate: String,
        lang: String,
        cats: CategorySet = CategorySet()
    ): File {
        val isAr = lang != "en"
        val cur = if (isAr) "ج.م" else "EGP"
        val (normFrom, normTo) = FinanceCalculator.normalizeDateRange(fromDate, toDate)
        val stats = FinanceCalculator.calcAccountStatsByDateRange(account, normFrom, normTo)
        val buckets = FinanceCalculator.statementFlowSeries(stats.rows, normFrom, normTo, lang)
        val sortedRows = stats.rows.sortedWith(
            compareByDescending<TransactionModel> { it.date }.thenByDescending { it.createdAtMs }
        )

        val doc = PdfDocument()
        try {
            val pageW = 595
            val pageH = 842
            val margin = 32f
            val contentW = pageW - margin * 2f
            var pageNo = 1

            fun startNewPage(): PdfDocument.Page =
                doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())

            fun drawFooter(canvas: Canvas, pageNum: Int) {
                val fp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#6B7280")
                    textSize = 8.5f
                    textAlign = Paint.Align.CENTER
                }
                val divP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#E5E7EB")
                    strokeWidth = 0.8f
                }
                canvas.drawLine(margin, pageH - 34f, pageW - margin, pageH - 34f, divP)
                val footerText = if (isAr) {
                    "نقدي — كشف حساب ${account.name} ($normFrom → $normTo)  •  صفحة $pageNum"
                } else {
                    "Naqdi — Statement: ${account.name} ($normFrom → $normTo)  •  Page $pageNum"
                }
                canvas.drawText(footerText, pageW / 2f, pageH - 18f, fp)
            }

            var page = startNewPage()
            var canvas = page.canvas
            var y = margin

            // 1) Header Banner
            val bannerH = 74f
            val bannerRect = RectF(margin, y, margin + contentW, y + bannerH)
            canvas.drawRoundRect(
                bannerRect, 10f, 10f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#16865A") }
            )
            val anchorX = if (isAr) margin + contentW - 16f else margin + 16f
            val oppX = if (isAr) margin + 16f else margin + contentW - 16f

            val hTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
            }
            val hSubPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#DCFCE7")
                textSize = 9.8f
                textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
            }
            val hMetaRightPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#DCFCE7")
                textSize = 9f
                textAlign = if (isAr) Paint.Align.LEFT else Paint.Align.RIGHT
            }
            canvas.drawText(
                if (isAr) "كشف حساب: ${account.name}" else "Account Statement: ${account.name}",
                anchorX, y + 30f, hTitlePaint
            )
            canvas.drawText(
                if (isAr) "الفترة: من $normFrom إلى $normTo  •  ${sortedRows.size} حركة"
                else "Period: $normFrom to $normTo  •  ${sortedRows.size} entries",
                anchorX, y + 52f, hSubPaint
            )
            canvas.drawText(
                if (isAr) "تاريخ التقرير: ${FinanceCalculator.todayIso()}" else "Generated: ${FinanceCalculator.todayIso()}",
                oppX, y + 52f, hMetaRightPaint
            )
            y += bannerH + 14f

            // 2) 4-Column KPI Summary Strip
            val kpiH = 54f
            val kpiGap = 8f
            val kpiW = (contentW - kpiGap * 3f) / 4f
            data class KpiBox(val label: String, val value: String, val accent: Int)
            val kpis = listOf(
                KpiBox(
                    if (isAr) "إجمالي الدخل" else "Total Income",
                    "+${FinanceCalculator.moneyFormat(stats.inc)} $cur",
                    Color.parseColor("#15803D")
                ),
                KpiBox(
                    if (isAr) "إجمالي المصروف" else "Total Expense",
                    "-${FinanceCalculator.moneyFormat(stats.exp)} $cur",
                    Color.parseColor("#DC2626")
                ),
                KpiBox(
                    if (isAr) "صافي الفترة" else "Period Net",
                    "${FinanceCalculator.signedMoneyFormat(stats.net)} $cur",
                    if (stats.net >= 0) Color.parseColor("#15803D") else Color.parseColor("#DC2626")
                ),
                KpiBox(
                    if (isAr) "الرصيد الحالي" else "Current Balance",
                    "${FinanceCalculator.moneyFormat(stats.ledgerBal)} $cur",
                    Color.parseColor("#111827")
                )
            )
            val kpiBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F9FAFB") }
            val kpiBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E5E7EB")
                style = Paint.Style.STROKE
                strokeWidth = 0.9f
            }
            val kpiLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#6B7280")
                textSize = 8.5f
                textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
            }
            val kpiValPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
            }
            kpis.forEachIndexed { idx, box ->
                val bx = if (isAr) margin + contentW - (idx + 1) * kpiW - idx * kpiGap else margin + idx * (kpiW + kpiGap)
                val r = RectF(bx, y, bx + kpiW, y + kpiH)
                canvas.drawRoundRect(r, 7f, 7f, kpiBgPaint)
                canvas.drawRoundRect(r, 7f, 7f, kpiBorderPaint)
                val tx = if (isAr) bx + kpiW - 9f else bx + 9f
                canvas.drawText(box.label, tx, y + 20f, kpiLabelPaint)
                kpiValPaint.color = box.accent
                canvas.drawText(box.value, tx, y + 40f, kpiValPaint)
            }
            y += kpiH + 14f

            // 3) Chart 1: Income vs. Expense Grouped Bars + Net Trend Line
            val cashChartH = 192f
            drawCashflowChartOnCanvas(
                canvas = canvas,
                rect = RectF(margin, y, margin + contentW, y + cashChartH),
                buckets = buckets,
                isAr = isAr,
                scale = 1f
            )
            y += cashChartH + 12f

            // 4) Chart 2: Expenses by Category Donut Chart + Ranked Top Categories
            val donutChartH = 176f
            drawCategoryDonutOnCanvas(
                canvas = canvas,
                rect = RectF(margin, y, margin + contentW, y + donutChartH),
                byCategory = stats.byCategory,
                totalExpense = stats.exp,
                cats = cats,
                cur = cur,
                isAr = isAr,
                scale = 1f
            )
            y += donutChartH + 16f

            // 5) Detailed Transactions Table
            val secTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#111827")
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
            }
            if (y + 56f > pageH - 46f) {
                drawFooter(canvas, pageNo)
                doc.finishPage(page)
                pageNo++
                page = startNewPage()
                canvas = page.canvas
                y = margin
            }
            canvas.drawText(
                if (isAr) "تفاصيل المعاملات (${sortedRows.size})" else "Transactions Ledger (${sortedRows.size})",
                if (isAr) margin + contentW else margin,
                y + 12f,
                secTitlePaint
            )
            y += 20f

            fun drawTableHeader(c: Canvas, topY: Float): Float {
                val hRect = RectF(margin, topY, margin + contentW, topY + 22f)
                c.drawRoundRect(
                    hRect, 4f, 4f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EEF2F0") }
                )
                val hp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#374151")
                    textSize = 8.8f
                    typeface = Typeface.DEFAULT_BOLD
                }
                if (isAr) {
                    hp.textAlign = Paint.Align.RIGHT
                    c.drawText("التاريخ", margin + contentW - 8f, topY + 14.5f, hp)
                    c.drawText("الفئة والملاحظة", margin + contentW - 88f, topY + 14.5f, hp)
                    hp.textAlign = Paint.Align.LEFT
                    c.drawText("المبلغ", margin + 8f, topY + 14.5f, hp)
                } else {
                    hp.textAlign = Paint.Align.LEFT
                    c.drawText("Date", margin + 8f, topY + 14.5f, hp)
                    c.drawText("Category & Note", margin + 86f, topY + 14.5f, hp)
                    hp.textAlign = Paint.Align.RIGHT
                    c.drawText("Amount", margin + contentW - 8f, topY + 14.5f, hp)
                }
                return topY + 26f
            }

            if (sortedRows.isEmpty()) {
                val emptyP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#6B7280")
                    textSize = 10.5f
                    textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
                }
                canvas.drawText(
                    if (isAr) "لا توجد معاملات مسجلة خلال هذه الفترة ($normFrom — $normTo)."
                    else "No transactions recorded between $normFrom and $normTo.",
                    if (isAr) margin + contentW else margin,
                    y + 16f,
                    emptyP
                )
            } else {
                y = drawTableHeader(canvas, y)
                val zebraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F9FAFB") }
                val rowLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#ECEFEF")
                    strokeWidth = 0.6f
                }
                val datePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#4B5563")
                    textSize = 9f
                }
                val descPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#111827")
                    textSize = 9.2f
                }
                val amtPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 9.5f
                    typeface = Typeface.DEFAULT_BOLD
                }

                sortedRows.forEachIndexed { idx, t ->
                    val rowH = 22f
                    if (y + rowH > pageH - 46f) {
                        drawFooter(canvas, pageNo)
                        doc.finishPage(page)
                        pageNo++
                        page = startNewPage()
                        canvas = page.canvas
                        y = margin
                        y = drawTableHeader(canvas, y)
                    }
                    if (idx % 2 == 1) {
                        canvas.drawRect(margin, y, margin + contentW, y + rowH, zebraPaint)
                    }
                    val sign = if (t.type == "income" || (t.type == "transfer" && t.dir == "in")) "+" else "-"
                    val amtColor = when {
                        t.type == "income" -> Color.parseColor("#15803D")
                        t.type == "transfer" -> Color.parseColor("#1D4ED8")
                        else -> Color.parseColor("#DC2626")
                    }
                    val peer = when {
                        t.type == "transfer" && t.transferScope == "external" && t.externalParty.isNotBlank() -> " (${t.externalParty})"
                        t.type == "transfer" && t.dir == "out" && t.toAccName.isNotBlank() -> " → ${t.toAccName}"
                        t.type == "transfer" && t.dir == "in" && t.fromAccName.isNotBlank() -> " ← ${t.fromAccName}"
                        else -> ""
                    }
                    val rawDesc = buildString {
                        append(t.cat.ifBlank { if (isAr) "عام" else "General" })
                        if (t.note.isNotBlank()) append(" — ").append(t.note)
                        append(peer)
                    }
                    val trimmedDesc = if (rawDesc.length > 54) rawDesc.take(51) + "…" else rawDesc
                    val amtStr = "$sign${FinanceCalculator.moneyFormat(t.amount)} $cur"
                    val baseY = y + 14.5f

                    if (isAr) {
                        datePaint.textAlign = Paint.Align.RIGHT
                        descPaint.textAlign = Paint.Align.RIGHT
                        amtPaint.textAlign = Paint.Align.LEFT
                        amtPaint.color = amtColor
                        canvas.drawText(t.date, margin + contentW - 8f, baseY, datePaint)
                        canvas.drawText(trimmedDesc, margin + contentW - 88f, baseY, descPaint)
                        canvas.drawText(amtStr, margin + 8f, baseY, amtPaint)
                    } else {
                        datePaint.textAlign = Paint.Align.LEFT
                        descPaint.textAlign = Paint.Align.LEFT
                        amtPaint.textAlign = Paint.Align.RIGHT
                        amtPaint.color = amtColor
                        canvas.drawText(t.date, margin + 8f, baseY, datePaint)
                        canvas.drawText(trimmedDesc, margin + 86f, baseY, descPaint)
                        canvas.drawText(amtStr, margin + contentW - 8f, baseY, amtPaint)
                    }
                    canvas.drawLine(margin, y + rowH, margin + contentW, y + rowH, rowLinePaint)
                    y += rowH
                }
            }

            drawFooter(canvas, pageNo)
            doc.finishPage(page)

            val fileName = "naqdi-statement-${safeSlug(account.name)}-${normFrom}_to_${normTo}.pdf"
            val f = File(SharedExportsCache.getDir(context), fileName)
            FileOutputStream(f).use { doc.writeTo(it) }
            return f
        } finally {
            try {
                doc.close()
            } catch (_: Exception) {
            }
        }
    }

    fun shareDebtsPdf(account: AccountModel, lang: String): Intent? {
        val isAr = lang != "en"
        val cur = if (isAr) "ج.م" else "EGP"
        val (owedByMe, owedToMe, overdue) = FinanceCalculator.debtSummary(account)
        val lines = buildList {
            add(PdfLine(if (isAr) "كشف الديون والمستحقات — ${account.name}" else "Debts Statement — ${account.name}", bold = true, size = 18f, color = Color.parseColor("#16865A")))
            add(PdfLine(if (isAr) "تاريخ التقرير: ${FinanceCalculator.todayIso()}" else "Date: ${FinanceCalculator.todayIso()}", size = 11f, color = Color.DKGRAY))
            add(PdfLine("", size = 6f))
            add(PdfLine(
                if (isAr) {
                    "عليّ: ${FinanceCalculator.moneyFormat(owedByMe)} $cur  |  لي: ${FinanceCalculator.moneyFormat(owedToMe)} $cur  |  متأخر: ${FinanceCalculator.moneyFormat(overdue)} $cur"
                } else {
                    "Owed by me: ${FinanceCalculator.moneyFormat(owedByMe)} $cur  |  Owed to me: ${FinanceCalculator.moneyFormat(owedToMe)} $cur  |  Overdue: ${FinanceCalculator.moneyFormat(overdue)} $cur"
                },
                bold = true, size = 12f
            ))
            add(PdfLine("─".repeat(64), size = 10f, color = Color.LTGRAY))
            if (account.debts.isEmpty()) {
                add(PdfLine(if (isAr) "لا توجد ديون مسجلة." else "No debts recorded.", size = 12f))
            } else {
                for (d in account.debts) {
                    val rem = FinanceCalculator.round2(maxOf(0.0, d.amount - d.paid))
                    val dir = if (d.type == "on") (if (isAr) "عليّ" else "Payable") else (if (isAr) "لي" else "Receivable")
                    val status = if (d.done) (if (isAr) "مسدد" else "Settled") else (if (isAr) "متبقي ${FinanceCalculator.moneyFormat(rem)} $cur" else "Rem ${FinanceCalculator.moneyFormat(rem)} $cur")
                    val color = if (d.done) Color.GRAY else if (d.type == "on") Color.parseColor("#D2443A") else Color.parseColor("#16865A")
                    add(PdfLine("$dir • ${d.who} • ${FinanceCalculator.moneyFormat(d.amount)} $cur • $status ${d.due}", size = 11f, color = color))
                }
            }
        }
        return generateAndSharePdf("naqdi-debts-${safeSlug(account.name)}.pdf", lines, isAr)
    }

    fun shareCustomerPdf(customer: CustomerModel, accountName: String, lang: String): Intent? {
        val isAr = lang != "en"
        val cur = if (isAr) "ج.م" else "EGP"
        val (charges, payments, net) = FinanceCalculator.customerTotals(customer)
        val lines = buildList {
            add(PdfLine(if (isAr) "كشف حساب العميل: ${customer.name}" else "Customer Statement: ${customer.name}", bold = true, size = 18f, color = Color.parseColor("#16865A")))
            add(PdfLine(if (isAr) "الحساب: $accountName  •  ${customer.phone}  •  ${FinanceCalculator.todayIso()}" else "$accountName • ${customer.phone} • ${FinanceCalculator.todayIso()}", size = 11f, color = Color.DKGRAY))
            add(PdfLine("", size = 6f))
            add(PdfLine(
                if (isAr) {
                    "عليه: ${FinanceCalculator.moneyFormat(charges)} $cur  |  له: ${FinanceCalculator.moneyFormat(payments)} $cur  |  الصافي: ${FinanceCalculator.signedMoneyFormat(net)} $cur"
                } else {
                    "Charges: ${FinanceCalculator.moneyFormat(charges)} $cur  |  Paid: ${FinanceCalculator.moneyFormat(payments)} $cur  |  Net: ${FinanceCalculator.signedMoneyFormat(net)} $cur"
                },
                bold = true, size = 12f
            ))
            add(PdfLine("─".repeat(64), size = 10f, color = Color.LTGRAY))
            for (e in customer.entries.sortedByDescending { it.date }) {
                val tag = if (e.type == "on") (if (isAr) "عليه" else "Charge") else (if (isAr) "له" else "Payment")
                val notePart = if (e.note.isNotBlank()) " — ${e.note}" else ""
                val color = if (e.type == "on") Color.parseColor("#D2443A") else Color.parseColor("#16865A")
                add(PdfLine("${e.date}  |  $tag  |  ${FinanceCalculator.moneyFormat(e.amount)} $cur$notePart", size = 11f, color = color))
            }
        }
        return generateAndSharePdf("naqdi-customer-${safeSlug(customer.name)}.pdf", lines, isAr)
    }

    fun shareMonthlyReportPng(
        account: AccountModel,
        monthFilter: String,
        lang: String,
        cats: CategorySet = CategorySet()
    ): Intent? {
        val (from, to) = FinanceCalculator.defaultDateRangeForMonth(monthFilter, account)
        return shareReportPngByRange(account, from, to, lang, cats)
    }

    /**
     * Generates a high-DPI 1080px PNG visual statement report for [fromDate..toDate]
     * containing both Dashboard-style charts (Income/Expense+Net and Category Donut).
     */
    fun shareReportPngByRange(
        account: AccountModel,
        fromDate: String,
        toDate: String,
        lang: String,
        cats: CategorySet = CategorySet()
    ): Intent? {
        return try {
            val file = renderReportPngFile(account, fromDate, toDate, lang, cats) ?: return null
            shareCachedFile(file, "image/png")
        } catch (_: Exception) {
            null
        }
    }

    internal fun renderReportPngFile(
        account: AccountModel,
        fromDate: String,
        toDate: String,
        lang: String,
        cats: CategorySet = CategorySet()
    ): File? {
        val isAr = lang != "en"
        val cur = if (isAr) "ج.م" else "EGP"
        val (normFrom, normTo) = FinanceCalculator.normalizeDateRange(fromDate, toDate)
        val stats = FinanceCalculator.calcAccountStatsByDateRange(account, normFrom, normTo)
        val buckets = FinanceCalculator.statementFlowSeries(stats.rows, normFrom, normTo, lang)

        val width = 1080
        val height = 1480
        val bmp = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            return null
        }
        return try {
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.parseColor("#F3F6F4"))

            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            canvas.drawRoundRect(RectF(32f, 32f, width - 32f, height - 32f), 28f, 28f, cardPaint)

            val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#16865A") }
            canvas.drawRoundRect(RectF(32f, 32f, width - 32f, 204f), 28f, 28f, headPaint)

            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 40f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
            }
            val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#DCFCE7")
                textSize = 24f
                textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
            }
            val anchorX = if (isAr) width - 68f else 68f
            canvas.drawText(
                if (isAr) "نقدي — كشف حساب (${account.name})" else "Naqdi — Statement (${account.name})",
                anchorX, 112f, titlePaint
            )
            canvas.drawText(
                if (isAr) "من $normFrom إلى $normTo  •  ${stats.rows.size} معاملة"
                else "$normFrom to $normTo  •  ${stats.rows.size} entries",
                anchorX, 162f, subPaint
            )

            // 4 KPI Boxes
            val kpiY = 236f
            val kpiH = 112f
            val padX = 64f
            val gap = 16f
            val boxW = (width - padX * 2f - gap * 3f) / 4f
            val kpiBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F9FAFB") }
            val kpiStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E5E7EB")
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            val lblP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#6B7280")
                textSize = 20f
                textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
            }
            val valP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 25f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
            }
            val metrics = listOf(
                Triple(if (isAr) "الدخل" else "Income", "+${FinanceCalculator.moneyFormat(stats.inc)}", Color.parseColor("#15803D")),
                Triple(if (isAr) "المصروف" else "Expense", "-${FinanceCalculator.moneyFormat(stats.exp)}", Color.parseColor("#DC2626")),
                Triple(if (isAr) "الصافي" else "Net", FinanceCalculator.signedMoneyFormat(stats.net), if (stats.net >= 0) Color.parseColor("#15803D") else Color.parseColor("#DC2626")),
                Triple(if (isAr) "الرصيد" else "Balance", FinanceCalculator.moneyFormat(stats.ledgerBal), Color.parseColor("#111827"))
            )
            metrics.forEachIndexed { idx, (lbl, vStr, col) ->
                val bx = if (isAr) width - padX - (idx + 1) * boxW - idx * gap else padX + idx * (boxW + gap)
                val rect = RectF(bx, kpiY, bx + boxW, kpiY + kpiH)
                canvas.drawRoundRect(rect, 16f, 16f, kpiBg)
                canvas.drawRoundRect(rect, 16f, 16f, kpiStroke)
                val tx = if (isAr) bx + boxW - 18f else bx + 18f
                canvas.drawText(lbl, tx, kpiY + 40f, lblP)
                valP.color = col
                canvas.drawText("$vStr $cur", tx, kpiY + 84f, valP)
            }

            // Chart 1: Income vs Expense + Net Trend
            drawCashflowChartOnCanvas(
                canvas = canvas,
                rect = RectF(padX, 384f, width - padX, 854f),
                buckets = buckets,
                isAr = isAr,
                scale = 1.85f
            )

            // Chart 2: Category Donut + Ranked Breakdown
            drawCategoryDonutOnCanvas(
                canvas = canvas,
                rect = RectF(padX, 886f, width - padX, 1396f),
                byCategory = stats.byCategory,
                totalExpense = stats.exp,
                cats = cats,
                cur = cur,
                isAr = isAr,
                scale = 1.85f
            )

            val f = File(SharedExportsCache.getDir(context), "naqdi-report-${safeSlug(account.name)}-${normFrom}_to_${normTo}.png")
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
            f
        } finally {
            bmp.recycle()
        }
    }

    // -------------------------------------------------------------------------
    // Native Canvas Chart Renderers (Shared by PDF A4 & High-DPI PNG Reports)
    // -------------------------------------------------------------------------

    private fun drawCashflowChartOnCanvas(
        canvas: Canvas,
        rect: RectF,
        buckets: List<StatementChartBucket>,
        isAr: Boolean,
        scale: Float
    ) {
        val pad = 12f * scale
        val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E7EB")
            style = Paint.Style.STROKE
            strokeWidth = 1f * scale
        }
        canvas.drawRoundRect(rect, 8f * scale, 8f * scale, cardBg)
        canvas.drawRoundRect(rect, 8f * scale, 8f * scale, cardBorder)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 10.5f * scale
            typeface = Typeface.DEFAULT_BOLD
            textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
        }
        val titleX = if (isAr) rect.right - pad else rect.left + pad
        canvas.drawText(
            if (isAr) "مقارنة الدخل والمصروفات وصافي التدفق" else "Income vs. Expense & Net Cashflow",
            titleX, rect.top + 18f * scale, titlePaint
        )

        // Legend (Income green, Expense red, Net blue line)
        val legPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4B5563")
            textSize = 8.2f * scale
        }
        val legY = rect.top + 17f * scale
        val incCol = Color.parseColor("#15803D")
        val expCol = Color.parseColor("#DC2626")
        val netCol = Color.parseColor("#1D4ED8")

        val items = listOf(
            Triple(if (isAr) "الدخل" else "Income", incCol, false),
            Triple(if (isAr) "المصروف" else "Expense", expCol, false),
            Triple(if (isAr) "الصافي" else "Net", netCol, true)
        )
        var cursorX = if (isAr) rect.left + pad else rect.right - pad
        val dotSize = 7f * scale
        for ((lbl, col, isLine) in items) {
            val w = legPaint.measureText(lbl)
            if (isAr) {
                if (isLine) {
                    canvas.drawLine(cursorX, legY - 3f * scale, cursorX + dotSize * 1.4f, legY - 3f * scale, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; strokeWidth = 2f * scale; strokeCap = Paint.Cap.ROUND })
                    cursorX += dotSize * 1.4f + 4f * scale
                } else {
                    canvas.drawRoundRect(RectF(cursorX, legY - 6.5f * scale, cursorX + dotSize, legY + 0.5f * scale), 2f * scale, 2f * scale, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
                    cursorX += dotSize + 4f * scale
                }
                legPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(lbl, cursorX, legY, legPaint)
                cursorX += w + 10f * scale
            } else {
                legPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(lbl, cursorX, legY, legPaint)
                cursorX -= w + 4f * scale
                if (isLine) {
                    canvas.drawLine(cursorX - dotSize * 1.4f, legY - 3f * scale, cursorX, legY - 3f * scale, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; strokeWidth = 2f * scale; strokeCap = Paint.Cap.ROUND })
                    cursorX -= dotSize * 1.4f + 10f * scale
                } else {
                    canvas.drawRoundRect(RectF(cursorX - dotSize, legY - 6.5f * scale, cursorX, legY + 0.5f * scale), 2f * scale, 2f * scale, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
                    cursorX -= dotSize + 10f * scale
                }
            }
        }

        val plotLeft = rect.left + 38f * scale
        val plotRight = rect.right - 12f * scale
        val plotTop = rect.top + 32f * scale
        val plotBottom = rect.bottom - 24f * scale
        val plotW = (plotRight - plotLeft).coerceAtLeast(40f)
        val plotH = (plotBottom - plotTop).coerceAtLeast(40f)

        if (buckets.isEmpty()) {
            val emptyP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#9CA3AF")
                textSize = 9.5f * scale
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(
                if (isAr) "لا توجد بيانات للفترة المحددة" else "No data in selected range",
                (plotLeft + plotRight) / 2f, (plotTop + plotBottom) / 2f, emptyP
            )
            return
        }

        val maxPos = maxOf(
            100.0,
            buckets.maxOf { maxOf(it.income, it.expense, it.net, 0.0) } * 1.12
        )
        val minNeg = minOf(0.0, buckets.minOf { it.net } * 1.15)
        val spanVal = (maxPos - minNeg).coerceAtLeast(1.0)
        fun yFor(v: Double): Float = plotBottom - (((v - minNeg) / spanVal) * plotH).toFloat()
        val zeroY = yFor(0.0)

        // Horizontal gridlines & Y ticks
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E7EB")
            strokeWidth = 0.7f * scale
            pathEffect = DashPathEffect(floatArrayOf(3f * scale, 3f * scale), 0f)
        }
        val tickPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6B7280")
            textSize = 7.5f * scale
            textAlign = Paint.Align.RIGHT
        }
        val ticks = 4
        for (i in 0..ticks) {
            val v = minNeg + (spanVal * i / ticks)
            val gy = yFor(v)
            canvas.drawLine(plotLeft, gy, plotRight, gy, gridPaint)
            canvas.drawText(formatCompactNumber(v), plotLeft - 5f * scale, gy + 2.5f * scale, tickPaint)
        }

        // Zero baseline
        val zeroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9CA3AF")
            strokeWidth = 1f * scale
        }
        canvas.drawLine(plotLeft, zeroY, plotRight, zeroY, zeroPaint)

        // Bars + Net Trend Path
        val n = buckets.size
        val slotW = plotW / n
        val barGap = (slotW * 0.08f).coerceIn(1.5f * scale, 5f * scale)
        val barW = ((slotW * 0.72f - barGap) / 2f).coerceIn(3f * scale, 18f * scale)
        val incPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = incCol }
        val expPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = expCol }
        val xLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6B7280")
            textSize = 7.3f * scale
            textAlign = Paint.Align.CENTER
        }
        val labelStep = when {
            n <= 10 -> 1
            n <= 18 -> 2
            else -> 3
        }

        val netPath = Path()
        val netPoints = ArrayList<Pair<Float, Float>>(n)

        buckets.forEachIndexed { idx, b ->
            val cx = plotLeft + slotW * idx + slotW / 2f
            if (b.income > 0.0) {
                val top = yFor(b.income).coerceAtMost(zeroY - 1.5f * scale)
                canvas.drawRoundRect(
                    RectF(cx - barGap / 2f - barW, top, cx - barGap / 2f, zeroY),
                    2f * scale, 2f * scale, incPaint
                )
            }
            if (b.expense > 0.0) {
                val top = yFor(b.expense).coerceAtMost(zeroY - 1.5f * scale)
                canvas.drawRoundRect(
                    RectF(cx + barGap / 2f, top, cx + barGap / 2f + barW, zeroY),
                    2f * scale, 2f * scale, expPaint
                )
            }
            val ny = yFor(b.net)
            netPoints.add(cx to ny)
            if (idx == 0) netPath.moveTo(cx, ny) else netPath.lineTo(cx, ny)

            if (idx % labelStep == 0 || idx == n - 1) {
                canvas.drawText(b.label, cx, plotBottom + 13f * scale, xLabelPaint)
            }
        }

        // Net Trend Line + Nodes
        val netLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = netCol
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * scale
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(netPath, netLinePaint)

        val dotFill = Paint(Paint.ANTI_ALIAS_FLAG)
        val dotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * scale
        }
        netPoints.forEachIndexed { idx, (px, py) ->
            dotFill.color = if (buckets[idx].net < 0) expCol else netCol
            canvas.drawCircle(px, py, 3f * scale, dotFill)
            canvas.drawCircle(px, py, 3f * scale, dotStroke)
        }
    }

    private fun drawCategoryDonutOnCanvas(
        canvas: Canvas,
        rect: RectF,
        byCategory: Map<String, Double>,
        totalExpense: Double,
        cats: CategorySet,
        cur: String,
        isAr: Boolean,
        scale: Float
    ) {
        val pad = 12f * scale
        val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E7EB")
            style = Paint.Style.STROKE
            strokeWidth = 1f * scale
        }
        canvas.drawRoundRect(rect, 8f * scale, 8f * scale, cardBg)
        canvas.drawRoundRect(rect, 8f * scale, 8f * scale, cardBorder)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 10.5f * scale
            typeface = Typeface.DEFAULT_BOLD
            textAlign = if (isAr) Paint.Align.RIGHT else Paint.Align.LEFT
        }
        val titleX = if (isAr) rect.right - pad else rect.left + pad
        canvas.drawText(
            if (isAr) "توزيع المصروفات حسب الفئة" else "Expenses by Category",
            titleX, rect.top + 18f * scale, titlePaint
        )

        val entries = byCategory.entries
            .filter { it.value > 0.0 }
            .sortedByDescending { it.value }
        val total = if (totalExpense > 0.0) totalExpense else entries.sumOf { it.value }

        if (entries.isEmpty() || total <= 0.0) {
            val emptyP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#9CA3AF")
                textSize = 9.5f * scale
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(
                if (isAr) "لا توجد مصروفات خلال الفترة المحددة" else "No expenses recorded in this date range",
                rect.centerX(), rect.centerY() + 8f * scale, emptyP
            )
            return
        }

        // Donut geometry
        val bodyTop = rect.top + 28f * scale
        val bodyBottom = rect.bottom - 10f * scale
        val bodyH = (bodyBottom - bodyTop).coerceAtLeast(60f)
        val donutDiam = minOf(bodyH - 10f * scale, (rect.width() * 0.30f))
        val strokeW = donutDiam * 0.24f
        val donutCx = if (isAr) rect.right - pad - donutDiam / 2f - 6f * scale else rect.left + pad + donutDiam / 2f + 6f * scale
        val donutCy = bodyTop + bodyH / 2f
        val oval = RectF(
            donutCx - donutDiam / 2f + strokeW / 2f,
            donutCy - donutDiam / 2f + strokeW / 2f,
            donutCx + donutDiam / 2f - strokeW / 2f,
            donutCy + donutDiam / 2f - strokeW / 2f
        )

        val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeCap = Paint.Cap.BUTT
        }
        var startAngle = -90f
        for ((catName, value) in entries) {
            val sweep = ((value / total) * 360.0).toFloat()
            val hex = FinanceCalculator.categoryColor(catName, cats, "expense")
            arcPaint.color = try { Color.parseColor(hex) } catch (_: Exception) { Color.parseColor("#16865A") }
            canvas.drawArc(oval, startAngle, maxOf(1.5f, sweep - 0.8f), false, arcPaint)
            startAngle += sweep
        }

        // Donut center total callout
        val centerLbl = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6B7280")
            textSize = 7.5f * scale
            textAlign = Paint.Align.CENTER
        }
        val centerVal = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 10f * scale
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(if (isAr) "المصروفات" else "Expenses", donutCx, donutCy - 3f * scale, centerLbl)
        canvas.drawText(FinanceCalculator.moneyFormat(total), donutCx, donutCy + 11f * scale, centerVal)

        // Ranked Top-6 Category Share Bars beside Donut
        val listLeft = if (isAr) rect.left + pad else rect.left + pad + donutDiam + 24f * scale
        val listRight = if (isAr) rect.right - pad - donutDiam - 24f * scale else rect.right - pad
        val listW = (listRight - listLeft).coerceAtLeast(80f)
        val topList = entries.take(6)
        val rowStep = (bodyH / maxOf(topList.size, 1)).coerceAtMost(24f * scale)
        var rowY = bodyTop + 10f * scale

        val catNamePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2937")
            textSize = 8.6f * scale
            typeface = Typeface.DEFAULT_BOLD
        }
        val catValPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4B5563")
            textSize = 8.2f * scale
        }
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EEF2F0") }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        for ((catName, value) in topList) {
            val pct = ((value / total) * 100.0).toInt()
            val hex = FinanceCalculator.categoryColor(catName, cats, "expense")
            val catColor = try { Color.parseColor(hex) } catch (_: Exception) { Color.parseColor("#16865A") }
            val rightMeta = "${FinanceCalculator.moneyFormat(value)} $cur · $pct%"

            if (isAr) {
                canvas.drawCircle(listRight - 4f * scale, rowY - 2.5f * scale, 3.2f * scale, fillPaint.apply { color = catColor })
                catNamePaint.textAlign = Paint.Align.RIGHT
                catValPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(catName.take(24), listRight - 12f * scale, rowY, catNamePaint)
                canvas.drawText(rightMeta, listLeft, rowY, catValPaint)
            } else {
                canvas.drawCircle(listLeft + 4f * scale, rowY - 2.5f * scale, 3.2f * scale, fillPaint.apply { color = catColor })
                catNamePaint.textAlign = Paint.Align.LEFT
                catValPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(catName.take(24), listLeft + 12f * scale, rowY, catNamePaint)
                canvas.drawText(rightMeta, listRight, rowY, catValPaint)
            }

            val barTop = rowY + 4.5f * scale
            val barH = 4.2f * scale
            canvas.drawRoundRect(RectF(listLeft, barTop, listRight, barTop + barH), 2f * scale, 2f * scale, trackPaint)
            val fillW = (listW * (value / total).toFloat()).coerceIn(3f * scale, listW)
            val fillRect = if (isAr) {
                RectF(listRight - fillW, barTop, listRight, barTop + barH)
            } else {
                RectF(listLeft, barTop, listLeft + fillW, barTop + barH)
            }
            canvas.drawRoundRect(fillRect, 2f * scale, 2f * scale, fillPaint.apply { color = catColor })
            rowY += rowStep
        }
    }

    private fun formatCompactNumber(v: Double): String {
        val a = abs(v)
        val sign = if (v < -0.5) "-" else ""
        return when {
            a >= 1_000_000 -> "${sign}${String.format(java.util.Locale.US, "%.1f", a / 1_000_000.0)}M"
            a >= 1_000 -> {
                val k = a / 1000.0
                val formatted = if (abs(k - k.toInt()) < 0.05) "${k.toInt()}" else String.format(java.util.Locale.US, "%.1f", k)
                "${sign}${formatted}k"
            }
            else -> "${sign}${a.toInt()}"
        }
    }

    private data class PdfLine(val text: String, val bold: Boolean = false, val size: Float = 12f, val color: Int = Color.parseColor("#14211A"))

    private fun generateAndSharePdf(fileName: String, lines: List<PdfLine>, isRtl: Boolean): Intent? {
        val doc = PdfDocument()
        return try {
            val pageW = 595
            val pageH = 842
            val margin = 36f
            val maxW = (pageW - margin * 2).toInt()
            var pageNo = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
            var canvas = page.canvas
            var y = 44f

            for (line in lines) {
                if (line.text.isEmpty()) {
                    y += line.size * 2f
                    continue
                }
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = line.color
                    textSize = line.size
                    typeface = if (line.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                }
                val align = if (isRtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
                val layout = StaticLayout.Builder.obtain(line.text, 0, line.text.length, tp, maxW)
                    .setAlignment(align)
                    .setLineSpacing(2f, 1.15f)
                    .build()

                if (y + layout.height > pageH - 44f) {
                    doc.finishPage(page)
                    pageNo++
                    page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
                    canvas = page.canvas
                    y = 44f
                }
                canvas.save()
                canvas.translate(margin, y)
                layout.draw(canvas)
                canvas.restore()
                y += layout.height + 6f
            }
            doc.finishPage(page)

            val f = File(SharedExportsCache.getDir(context), fileName)
            FileOutputStream(f).use { doc.writeTo(it) }
            shareCachedFile(f, "application/pdf")
        } catch (_: Exception) {
            null
        } finally {
            try {
                doc.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun shareFileContent(fileName: String, bytes: ByteArray, mime: String): Intent? {
        return try {
            val f = File(SharedExportsCache.getDir(context), fileName)
            f.writeBytes(bytes)
            shareCachedFile(f, mime)
        } catch (_: Exception) {
            null
        }
    }

    private fun shareCachedFile(f: File, mime: String): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fp", f)
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun safeSlug(name: String): String =
        name.replace(Regex("""[^\p{L}\p{N}_-]+"""), "_").take(30).ifEmpty { "account" }

    companion object {
        const val MAX_CSV_IMPORT_ROWS = 2000
        private val FORMULA_TRIGGERS = setOf('=', '+', '-', '@', '\t', '\r')

        /**
         * Neutralizes CSV / Excel formula injection (CWE-1236) by prefixing a single quote
         * whenever a cell begins with a formula trigger character (even after leading spaces).
         */
        fun sanitizeSpreadsheetFormula(raw: String): String {
            if (raw.isEmpty()) return raw
            val firstNonSpace = raw.firstOrNull { it != ' ' }
            return if (raw[0] in FORMULA_TRIGGERS || (firstNonSpace != null && firstNonSpace in FORMULA_TRIGGERS)) {
                "'$raw"
            } else {
                raw
            }
        }

        /**
         * Strips illegal XML 1.0 control characters, neutralizes Excel formula prefixes,
         * and escapes all XML special characters.
         */
        fun escapeExcelXml(raw: String): String {
            val stripped = buildString(raw.length) {
                for (ch in raw) {
                    val code = ch.code
                    val validXml10 = code == 0x09 || code == 0x0A || code == 0x0D || code >= 0x20
                    if (validXml10) append(ch)
                }
            }
            val safe = sanitizeSpreadsheetFormula(stripped)
            return safe
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;")
        }
    }
}
