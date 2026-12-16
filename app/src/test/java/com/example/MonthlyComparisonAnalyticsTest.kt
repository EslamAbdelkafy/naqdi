package com.example

import com.example.data.AccountModel
import com.example.data.FinanceCalculator
import com.example.data.TransactionModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonthlyComparisonAnalyticsTest {

    @Test
    fun monthlyComparisonSeries_returns12OrderedMonthsEndingAtEndMonth() {
        val acc = AccountModel(id = "a1", name = "Main", tx = emptyList())
        val series = FinanceCalculator.monthlyComparisonSeries(
            accounts = listOf(acc),
            activeAccount = acc,
            includeAllAccounts = true,
            monthCount = 12,
            endMonth = "2026-04",
            lang = "en"
        )
        assertEquals(12, series.size)
        assertEquals("2025-05", series.first().ym)
        assertEquals("2026-04", series.last().ym)
        assertTrue(series.all { it.income == 0.0 && it.expense == 0.0 && it.net == 0.0 })
    }

    @Test
    fun monthlyComparisonSeries_aggregatesActiveAccountsAndExcludesArchivedDeletedAndInternalTransfers() {
        val bank = AccountModel(
            id = "bank",
            name = "Bank",
            tx = listOf(
                TransactionModel(id = "1", type = "income", cat = "راتب", amount = 20000.0, date = "2026-04-01"),
                TransactionModel(id = "2", type = "expense", cat = "سكن وإيجار", amount = 6000.0, date = "2026-04-02"),
                // Internal transfer out — must be excluded from combined expense
                TransactionModel(
                    id = "3",
                    type = "transfer",
                    dir = "out",
                    transferScope = "internal",
                    cat = "تحويل",
                    amount = 3000.0,
                    date = "2026-04-05"
                ),
                // External transfer out — must be included as expense
                TransactionModel(
                    id = "4",
                    type = "transfer",
                    dir = "out",
                    transferScope = "external",
                    cat = "تحويل",
                    amount = 1000.0,
                    date = "2026-04-06"
                ),
                // Previous month expense for MoM comparison
                TransactionModel(id = "5", type = "expense", cat = "طعام وشراب", amount = 5000.0, date = "2026-03-10")
            )
        )
        val wallet = AccountModel(
            id = "wallet",
            name = "Wallet",
            tx = listOf(
                // Internal transfer in — must be excluded from combined income
                TransactionModel(
                    id = "6",
                    type = "transfer",
                    dir = "in",
                    transferScope = "internal",
                    cat = "تحويل",
                    amount = 3000.0,
                    date = "2026-04-05"
                ),
                TransactionModel(id = "7", type = "expense", cat = "طعام وشراب", amount = 3000.0, date = "2026-04-12"),
                // External transfer in — must be included as income
                TransactionModel(
                    id = "8",
                    type = "transfer",
                    dir = "in",
                    transferScope = "external",
                    cat = "تحصيل",
                    amount = 5000.0,
                    date = "2026-04-15"
                )
            )
        )
        val archived = AccountModel(
            id = "arch",
            name = "Archived",
            arch = true,
            tx = listOf(
                TransactionModel(id = "9", type = "income", cat = "راتب", amount = 99999.0, date = "2026-04-01")
            )
        )
        val deleted = AccountModel(
            id = "del",
            name = "Deleted",
            deleted = true,
            tx = listOf(
                TransactionModel(id = "10", type = "expense", cat = "عام", amount = 88888.0, date = "2026-04-01")
            )
        )

        val series = FinanceCalculator.monthlyComparisonSeries(
            accounts = listOf(bank, wallet, archived, deleted),
            activeAccount = bank,
            includeAllAccounts = true,
            monthCount = 12,
            endMonth = "2026-04",
            lang = "ar"
        )

        val april = series.last()
        assertEquals("2026-04", april.ym)
        // Income: 20000 (bank salary) + 5000 (wallet external in) = 25000
        assertEquals(25000.0, april.income, 0.001)
        // Expense: 6000 (bank rent) + 1000 (bank external out) + 3000 (wallet food) = 10000
        assertEquals(10000.0, april.expense, 0.001)
        assertEquals(15000.0, april.net, 0.001)
        assertNotNull(april.savingsRatePct)
        assertEquals(60.0, april.savingsRatePct!!, 0.01)
        // March expense = 5000 -> April expense = 10000 -> +100% MoM
        assertNotNull(april.momExpensePct)
        assertEquals(100.0, april.momExpensePct!!, 0.01)
        assertEquals(5, april.txCount)
        assertEquals(6000.0, april.byCategory["سكن وإيجار"] ?: 0.0, 0.001)
        assertEquals(3000.0, april.byCategory["طعام وشراب"] ?: 0.0, 0.001)
        assertEquals(1000.0, april.byCategory["تحويل"] ?: 0.0, 0.001)
    }

    @Test
    fun monthlyComparisonSeries_activeAccountModeIsolatesSingleAccountAndHandlesNegativeNet() {
        val acc1 = AccountModel(
            id = "a1",
            name = "Main",
            tx = listOf(
                TransactionModel(id = "1", type = "income", cat = "راتب", amount = 4000.0, date = "2026-04-01"),
                TransactionModel(id = "2", type = "expense", cat = "تسوق", amount = 6500.0, date = "2026-04-10")
            )
        )
        val acc2 = AccountModel(
            id = "a2",
            name = "Second",
            tx = listOf(
                TransactionModel(id = "3", type = "income", cat = "عمل حر", amount = 15000.0, date = "2026-04-03")
            )
        )

        val series = FinanceCalculator.monthlyComparisonSeries(
            accounts = listOf(acc1, acc2),
            activeAccount = acc1,
            includeAllAccounts = false,
            monthCount = 12,
            endMonth = "2026-04",
            lang = "en"
        )

        val april = series.last()
        assertEquals(4000.0, april.income, 0.001)
        assertEquals(6500.0, april.expense, 0.001)
        assertEquals(-2500.0, april.net, 0.001)
        assertNotNull(april.savingsRatePct)
        assertEquals(-62.5, april.savingsRatePct!!, 0.01)
        assertNull(april.momExpensePct)
    }
}
