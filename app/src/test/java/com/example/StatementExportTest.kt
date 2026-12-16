package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.AccountModel
import com.example.data.CategorySet
import com.example.data.FinanceCalculator
import com.example.data.TransactionModel
import com.example.platform.ExportManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StatementExportTest {

    private fun sampleAccount(): AccountModel = AccountModel(
        id = "acc_stmt",
        name = "حساب بنك مصر",
        tx = listOf(
            TransactionModel(id = "t1", type = "income", cat = "راتب", amount = 18000.0, date = "2026-10-02", note = "راتب أكتوبر"),
            TransactionModel(id = "t2", type = "expense", cat = "سكن وإيجار", amount = 4500.0, date = "2026-10-05", note = "إيجار الشقة"),
            TransactionModel(id = "t3", type = "expense", cat = "طعام وشراب", amount = 1200.0, date = "2026-10-12", note = "سوبرماركت"),
            TransactionModel(id = "t4", type = "expense", cat = "مواصلات", amount = 650.0, date = "2026-10-15", note = "بنزين"),
            TransactionModel(id = "t5", type = "income", cat = "عمل حر", amount = 5000.0, date = "2026-11-04", note = "مشروع تصميم"),
            TransactionModel(id = "t6", type = "expense", cat = "فواتير وخدمات", amount = 850.0, date = "2026-11-10", note = "فاتورة كهرباء")
        )
    )

    @Test
    fun dateRangeFilteringIncludesBoundaryDaysAndHandlesReversedBounds() {
        val acc = sampleAccount()
        val stats = FinanceCalculator.calcAccountStatsByDateRange(acc, "2026-10-05", "2026-10-15")
        assertEquals(3, stats.rows.size)
        assertEquals(0.0, stats.inc, 0.01)
        assertEquals(6350.0, stats.exp, 0.01)
        assertEquals(-6350.0, stats.net, 0.01)
        assertEquals(4500.0, stats.byCategory["سكن وإيجار"] ?: 0.0, 0.01)

        // Reversed range should auto-normalize to the same inclusive result
        val reversed = FinanceCalculator.calcAccountStatsByDateRange(acc, "2026-10-15", "2026-10-05")
        assertEquals(stats.rows.size, reversed.rows.size)
        assertEquals(stats.exp, reversed.exp, 0.01)
    }

    @Test
    fun statementFlowSeriesAdaptsGranularityDailyWeeklyMonthly() {
        val acc = sampleAccount()

        // 1) Daily (<= 16 days): 2026-10-05 .. 2026-10-15 = 11 days
        val daily = FinanceCalculator.statementFlowSeries(acc.tx, "2026-10-05", "2026-10-15", "ar")
        assertEquals(11, daily.size)
        assertEquals(4500.0, daily.first { it.key == "2026-10-05" }.expense, 0.01)
        assertEquals(650.0, daily.first { it.key == "2026-10-15" }.expense, 0.01)

        // 2) Weekly (17..92 days): 2026-10-01 .. 2026-11-15 = 46 days -> 7 weekly buckets
        val weekly = FinanceCalculator.statementFlowSeries(acc.tx, "2026-10-01", "2026-11-15", "ar")
        assertTrue("Expected 6..8 weekly buckets, got ${weekly.size}", weekly.size in 6..8)
        assertEquals(23000.0, weekly.sumOf { it.income }, 0.01)
        assertEquals(7200.0, weekly.sumOf { it.expense }, 0.01)

        // 3) Monthly (> 92 days): 2026-06-01 .. 2026-11-15 = 6 monthly buckets
        val monthly = FinanceCalculator.statementFlowSeries(acc.tx, "2026-06-01", "2026-11-15", "ar")
        assertEquals(6, monthly.size)
        assertEquals(18000.0, monthly.first { it.key == "2026-10" }.income, 0.01)
        assertEquals(5000.0, monthly.first { it.key == "2026-11" }.income, 0.01)
    }

    @Test
    fun exportManagerGeneratesPngChartsAndRangeScopedExports() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val exporter = ExportManager(ctx)
        val acc = sampleAccount()
        val cats = CategorySet()

        // Exercises both drawCashflowChartOnCanvas() and drawCategoryDonutOnCanvas() on real Canvas
        val pngFile = exporter.renderReportPngFile(acc, "2026-10-01", "2026-11-15", "ar", cats)
        assertNotNull("PNG chart report file should be created", pngFile)
        assertTrue("PNG file should exist on disk", pngFile!!.exists())
        assertTrue("PNG file should be non-empty", pngFile.length() > 0L)
        assertTrue("PNG filename should include selected day range", pngFile.name.contains("2026-10-01_to_2026-11-15"))

        // Also test English LTR rendering path + empty range handling without crash
        val emptyPng = exporter.renderReportPngFile(acc, "2025-01-01", "2025-01-10", "en", cats)
        assertNotNull("Empty-range PNG report should render cleanly", emptyPng)
        assertTrue("Empty-range PNG should exist on disk", emptyPng!!.exists())
    }
}
