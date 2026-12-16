package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AccountModel
import com.example.data.AttachmentModel
import com.example.data.CategoryItem
import com.example.data.CustomerEntry
import com.example.data.CustomerModel
import com.example.data.DebtModel
import com.example.data.FinanceCalculator
import com.example.data.JsonBackupCodec
import com.example.data.MtAccount
import com.example.data.MtTransaction
import com.example.data.NaqdiRepository
import com.example.data.QuickTemplate
import com.example.data.SavingsGoal
import com.example.data.TransactionModel
import com.example.data.local.AttachmentFileStore
import com.example.data.local.NaqdiDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PerformanceOptimizationTest {

    private lateinit var context: Context
    private lateinit var db: NaqdiDatabase
    private lateinit var attachmentStore: AttachmentFileStore

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, NaqdiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        attachmentStore = AttachmentFileStore(context)
        attachmentStore.clearAll()
    }

    @After
    fun tearDown() {
        db.close()
        attachmentStore.clearAll()
    }

    @Test
    fun `delta persistence updates existing parent rows without cascading deletes on untouched children`() = runBlocking {
        val repo1 = NaqdiRepository(context, db, attachmentStore)
        repo1.ensureInitialized()

        val attPayload = "data:image/jpeg;base64,/9j/4AAQSkZJRgABAQ=="
        val initialAcc1 = AccountModel(
            id = "acc_a",
            name = "المحفظة الرئيسية",
            budget = 5000.0,
            tx = listOf(
                TransactionModel(
                    id = "tx_1",
                    type = "income",
                    cat = "راتب",
                    amount = 10000.0,
                    date = "2026-11-01",
                    note = "راتب نوفمبر",
                    createdAtMs = 1_700_000_000_000L
                ),
                TransactionModel(
                    id = "tx_2",
                    type = "expense",
                    cat = "طعام وشراب",
                    amount = 250.0,
                    date = "2026-11-02",
                    note = "فاتورة غداء",
                    createdAtMs = 1_700_000_010_000L,
                    attachments = listOf(
                        AttachmentModel(id = "att_keep_1", name = "lunch.jpg", mime = "image/jpeg", data = attPayload)
                    )
                )
            ),
            debts = listOf(DebtModel(id = "d1", type = "on", who = "سالم", amount = 500.0, paid = 100.0)),
            goals = listOf(SavingsGoal(id = "g1", name = "طوارئ", target = 20000.0, saved = 4000.0)),
            cust = listOf(
                CustomerModel(
                    id = "c1",
                    name = "عميل ١",
                    phone = "01000000001",
                    entries = listOf(CustomerEntry(id = "ce1", type = "on", amount = 600.0, date = "2026-11-01", note = "طلب"))
                )
            ),
            limits = mapOf("طعام وشراب" to 2000.0)
        )
        val initialAcc2 = AccountModel(
            id = "acc_b",
            name = "حساب التوفير",
            tx = listOf(
                TransactionModel(id = "tx_b1", type = "income", cat = "استثمار وعوائد", amount = 1500.0, date = "2026-11-03", createdAtMs = 1_700_000_020_000L)
            )
        )

        repo1.updateState { s ->
            s.copy(
                cur = "acc_a",
                accounts = listOf(initialAcc1, initialAcc2),
                mt = s.mt.copy(
                    accounts = listOf(MtAccount(id = "mt_1", bankId = "BANQUE_MISR", name = "بنك مصر", openingBalance = 3000.0)),
                    tx = listOf(MtTransaction(id = "mtx_1", mtAccId = "mt_1", dir = "out", amount = 200.0, dateIso = "2026-11-02"))
                )
            )
        }

        // 1. Settings-only fast path update (darkMode + hideBalances)
        repo1.updateState { s -> s.copy(darkMode = true, hideBalances = true) }

        // 2. Rename account header AND edit tx_2 amount WITHOUT touching tx_1, attachment att_keep_1, debts, goals, cust, or acc_b
        repo1.updateState { s ->
            s.copy(
                accounts = s.accounts.map { a ->
                    if (a.id != "acc_a") a
                    else a.copy(
                        name = "المحفظة المعدّلة",
                        tx = a.tx.map { t ->
                            if (t.id == "tx_2") t.copy(amount = 300.0, note = "فاتورة معدلة") else t
                        } + TransactionModel(
                            id = "tx_3",
                            type = "expense",
                            cat = "مواصلات وبنزين",
                            amount = 100.0,
                            date = "2026-11-04",
                            createdAtMs = 1_700_000_030_000L
                        )
                    )
                },
                tpl = s.tpl + QuickTemplate(id = "tpl_custom_1", name = "قهوة", cat = "طعام وشراب", amount = 45.0, type = "expense"),
                cats = s.cats.copy(expense = s.cats.expense + CategoryItem("هوايات", "#7C3AED")),
                mt = s.mt.copy(
                    accounts = s.mt.accounts.map { it.copy(name = "بنك مصر - جاري") },
                    tx = s.mt.tx + MtTransaction(id = "mtx_2", mtAccId = "mt_1", dir = "in", amount = 500.0, dateIso = "2026-11-05")
                )
            )
        }

        // 3. Cold reload from Room into a brand-new repository instance
        val repo2 = NaqdiRepository(context, db, AttachmentFileStore(context))
        val reloaded = repo2.ensureInitialized()

        assertTrue(reloaded.darkMode)
        assertTrue(reloaded.hideBalances)
        assertEquals(2, reloaded.accounts.size)

        val accA = reloaded.accounts.first { it.id == "acc_a" }
        assertEquals("المحفظة المعدّلة", accA.name)
        assertEquals(3, accA.tx.size)
        val reloadedTx2 = accA.tx.first { it.id == "tx_2" }
        assertEquals(300.0, reloadedTx2.amount, 0.001)
        assertEquals("فاتورة معدلة", reloadedTx2.note)
        // Crucial: updating AccountEntity and TransactionEntity must NOT cascade-delete attachments or sibling children!
        assertEquals(1, reloadedTx2.attachments.size)
        assertEquals("att_keep_1", reloadedTx2.attachments.first().id)
        assertEquals(attPayload, repo2.resolveAttachmentData(reloadedTx2.attachments.first()))
        assertEquals(1, accA.debts.size)
        assertEquals(1, accA.goals.size)
        assertEquals(1, accA.cust.size)
        assertEquals(1, accA.cust.first().entries.size)
        assertEquals(2000.0, accA.limits["طعام وشراب"] ?: 0.0, 0.001)

        val accB = reloaded.accounts.first { it.id == "acc_b" }
        assertEquals(1, accB.tx.size)
        assertEquals(1500.0, accB.tx.first().amount, 0.001)

        assertTrue(reloaded.tpl.any { it.id == "tpl_custom_1" })
        assertTrue(reloaded.cats.expense.any { it.name == "هوايات" })
        assertEquals("بنك مصر - جاري", reloaded.mt.accounts.first().name)
        assertEquals(2, reloaded.mt.tx.size)
    }

    @Test
    fun `lazy attachment lifecycle strips RAM keeps disk on unrelated saves exports losslessly and prunes on delete`() = runBlocking {
        val repo = NaqdiRepository(context, db, attachmentStore)
        repo.ensureInitialized()

        val imgData = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val att = AttachmentModel(id = "att_lazy_1", name = "receipt.png", mime = "image/png", data = imgData)
        val tx = TransactionModel(
            id = "tx_att",
            type = "expense",
            cat = "فواتير وخدمات",
            amount = 420.0,
            date = "2026-11-10",
            attachments = listOf(att)
        )

        val afterSave = repo.updateState { s ->
            s.copy(cur = "acc_1", accounts = listOf(AccountModel(id = "acc_1", name = "نقدي", tx = listOf(tx))))
        }

        // In-memory attachment data must be stripped after persistence
        val memAtt = afterSave.accounts.first().tx.first().attachments.first()
        assertEquals("", memAtt.data)
        assertTrue(attachmentStore.exists("att_lazy_1"))
        assertEquals(imgData, repo.resolveAttachmentData(memAtt))

        // Unrelated state save must NEVER delete the lazy attachment file
        repo.updateState { s ->
            s.copy(
                accounts = s.accounts.map { a ->
                    a.copy(tx = a.tx + TransactionModel(id = "tx_other", type = "expense", cat = "عام", amount = 10.0, date = "2026-11-11"))
                }
            )
        }
        assertTrue(attachmentStore.exists("att_lazy_1"))
        assertEquals(imgData, repo.readAttachmentDataById("att_lazy_1"))

        // JSON backup export with resolver must hydrate attachment losslessly
        val json = JsonBackupCodec.toJson(repo.state.value, repo::readAttachmentDataById)
        val parsed = JsonBackupCodec.parseAndSanitizeJson(json).getOrThrow()
        assertEquals(1, parsed.totalAttachments)
        val exportedData = parsed.state.accounts.first().tx.first { it.id == "tx_att" }.attachments.first().data
        assertEquals(imgData, exportedData)

        // Deleting the transaction must prune the now-unreferenced attachment file from disk
        repo.updateState { s ->
            s.copy(
                accounts = s.accounts.map { a ->
                    a.copy(tx = a.tx.filterNot { it.id == "tx_att" })
                }
            )
        }
        assertFalse(attachmentStore.exists("att_lazy_1"))
        assertEquals("", repo.readAttachmentDataById("att_lazy_1"))
    }

    @Test
    fun `thread-local formatters and single-pass sixMonthChartSeries produce exact results`() {
        assertEquals("1,250.5", FinanceCalculator.moneyFormat(1250.5))
        assertEquals("0", FinanceCalculator.moneyFormat(-0.001))
        assertEquals("+500", FinanceCalculator.signedMoneyFormat(500.0))
        assertEquals("-42.75", FinanceCalculator.signedMoneyFormat(-42.75))
        assertEquals("2026-11-15", FinanceCalculator.shiftDaysIso("2026-11-10", 5))
        assertEquals(5, FinanceCalculator.daysBetweenIso("2026-11-10", "2026-11-15"))

        val acc = AccountModel(
            id = "acc_chart",
            name = "Chart Test",
            tx = listOf(
                TransactionModel(id = "1", type = "income", amount = 5000.0, date = "2026-11-01"),
                TransactionModel(id = "2", type = "expense", amount = 1200.0, date = "2026-11-05"),
                TransactionModel(id = "3", type = "expense", amount = 300.0, date = "2026-11-20"),
                TransactionModel(id = "4", type = "income", amount = 4000.0, date = "2026-09-10"),
                TransactionModel(id = "5", type = "expense", amount = 900.0, date = "2026-06-15"),
                // Outside 6-month window (2026-06..2026-11)
                TransactionModel(id = "6", type = "expense", amount = 9999.0, date = "2026-05-31")
            )
        )
        val series = FinanceCalculator.sixMonthChartSeries(acc, endMonth = "2026-11", lang = "ar")
        assertEquals(6, series.size)
        assertEquals("2026-06", series.first().ym)
        assertEquals(900.0, series.first().expense, 0.001)
        assertEquals("2026-09", series[3].ym)
        assertEquals(4000.0, series[3].income, 0.001)
        assertEquals("2026-11", series.last().ym)
        assertEquals(5000.0, series.last().income, 0.001)
        assertEquals(1500.0, series.last().expense, 0.001)
    }
}
