package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.FinanceCalculator
import com.example.data.JsonBackupCodec
import com.example.data.NaqdiRepository
import com.example.data.local.AttachmentFileStore
import com.example.data.local.NaqdiDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class NaqdiRoomAndBackupTest {

    private lateinit var context: Context
    private lateinit var db: NaqdiDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, NaqdiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `import legacy v1 backup upgrades transfers and attachments losslessly`() {
        val sampleLegacyJson = """
        {
          "schemaVersion": 1,
          "cur": "acc_cash",
          "pin": "1234",
          "autoBackupMode": "weekly",
          "cats": {
            "expense": [{"name": "مشتريات المنزل والفواتير", "color": "#16865A"}],
            "income": [{"name": "راتب", "color": "#16865A"}]
          },
          "tpl": [{"id": "t1", "name": "قهوة", "cat": "عام", "amount": 50, "type": "expense"}],
          "accounts": [
            {
              "id": "acc_cash",
              "name": "نقدي يد",
              "budget": 5000,
              "limits": {"مشتريات المنزل والفواتير": 2000},
              "reconciliationBaseline": {
                "isActive": true,
                "baselineAmount": 1000,
                "effectiveBaselineTimestamp": 1700000000000,
                "effectiveBaselineDate": "2026-01-01",
                "source": "opening"
              },
              "tx": [
                {
                  "id": "tx1",
                  "type": "income",
                  "cat": "راتب",
                  "amount": 3000,
                  "date": "2026-05-01",
                  "note": "مرتب مايو",
                  "createdAtMs": 1710000000000,
                  "img": "data:image/png;base64,iVBORw0KGgo="
                },
                {
                  "id": "tx2",
                  "type": "expense",
                  "cat": "تحويل",
                  "amount": 500,
                  "date": "2026-05-02",
                  "note": "تحويل قديم (⇄ البنك)",
                  "createdAtMs": 1710000005000
                }
              ],
              "debts": [
                {"id": "d1", "type": "on", "who": "أحمد", "amount": 800, "paid": 200, "due": "2026-06-01", "rem": false, "note": "سلفة", "done": false}
              ],
              "goals": [
                {"id": "g1", "name": "صندوق طوارئ", "target": 10000, "saved": 2500, "deadline": "2026-12-31"}
              ],
              "cust": [
                {
                  "id": "c1",
                  "name": "عميل تجاري",
                  "phone": "01000000000",
                  "e": [
                    {"id": "e1", "type": "on", "amount": 1200, "date": "2026-05-03", "note": "بضاعة"}
                  ]
                }
              ]
            },
            {
              "id": "acc_bank",
              "name": "البنك",
              "accountType": "bank_wallet",
              "bankId": "BANQUE_MISR",
              "last4": "4321",
              "tx": []
            }
          ],
          "mt": {
            "installedAt": 1700000000000,
            "migratedV1": true,
            "accounts": [
              {"id": "mt1", "bankId": "BANQUE_MISR", "linkedAccId": "acc_bank", "name": "بنك مصر", "senderId": "Banque Misr", "last4": "4321", "currency": "EGP", "openingBalance": 2000}
            ],
            "tx": [
              {"id": "mtx1", "mtAccId": "mt1", "dir": "in", "amount": 500, "ts": 1710000010000, "dateIso": "2026-05-02", "note": "إيداع", "bankBalance": 2500}
            ],
            "reviewQueue": []
          }
        }
        """.trimIndent()

        val parsed = JsonBackupCodec.parseAndSanitizeJson(sampleLegacyJson).getOrThrow()
        assertEquals(1, parsed.schemaVersionOriginal)
        assertEquals(2, parsed.totalAccounts)
        assertEquals(2, parsed.totalTransactions)
        assertEquals(1, parsed.totalDebts)
        assertEquals(1, parsed.totalGoals)
        assertEquals(1, parsed.totalCustomers)
        assertEquals(1, parsed.totalAttachments)
        assertEquals(1, parsed.mtAccountsCount)
        assertEquals(1, parsed.mtTxCount)
        assertEquals(1, parsed.upgradedLegacyTransfers)

        val cashAcc = parsed.state.accounts.first { it.id == "acc_cash" }
        assertEquals(1, cashAcc.tx.first { it.id == "tx1" }.attachments.size)
        val upgradedTransfer = cashAcc.tx.first { it.id == "tx2" }
        assertEquals("transfer", upgradedTransfer.type)
        assertEquals("out", upgradedTransfer.dir)
        assertEquals(1, cashAcc.cust.first().entries.size)

        // Ledger balance = baseline(1000) + income(3000) - transferOut(500) = 3500
        val stats = FinanceCalculator.calcAccountStats(cashAcc, "all")
        assertEquals(3500.0, stats.ledgerBal, 0.01)

        // Re-export and re-parse must preserve exact counts & values
        val exportedJson = JsonBackupCodec.toJson(parsed.state)
        val roundTrip = JsonBackupCodec.parseAndSanitizeJson(exportedJson).getOrThrow()
        assertEquals(3, roundTrip.schemaVersionOriginal)
        assertEquals(parsed.totalTransactions, roundTrip.totalTransactions)
        assertEquals(parsed.totalAttachments, roundTrip.totalAttachments)
        assertEquals(3500.0, FinanceCalculator.calcAccountStats(roundTrip.state.accounts.first { it.id == "acc_cash" }, "all").ledgerBal, 0.01)
    }

    @Test
    fun `room repository persists and reloads complete backup state losslessly`() = runBlocking {
        val rawJson = """
        {
          "schemaVersion": 3,
          "cur": "acc_1",
          "pin": "5678",
          "cats": {
            "expense": [{"name": "مصاريف وصيانة السيارة", "color": "#E08A2E"}],
            "income": [{"name": "راتب", "color": "#16865A"}]
          },
          "accounts": [
            {
              "id": "acc_1",
              "name": "حسابي الرئيسي",
              "budget": 4000,
              "limits": {"مصاريف وصيانة السيارة": 1500},
              "tx": [
                {
                  "id": "t_inc",
                  "type": "income",
                  "cat": "راتب",
                  "amount": 7000,
                  "date": "2026-05-10",
                  "note": "دخل",
                  "createdAtMs": 1715300000000
                },
                {
                  "id": "t_exp",
                  "type": "expense",
                  "cat": "مصاريف وصيانة السيارة",
                  "amount": 1300,
                  "date": "2026-05-11",
                  "note": "صيانة وبنزين",
                  "createdAtMs": 1715386400000,
                  "attachments": [
                    {"id": "att_99", "name": "bill.jpg", "mime": "image/jpeg", "data": "data:image/jpeg;base64,/9j/4AAQSkZJRg=="}
                  ]
                }
              ],
              "debts": [
                {"id": "d_9", "type": "for", "who": "محمود", "amount": 900, "paid": 300, "due": "2026-07-01", "rem": false, "note": "دين قديم", "done": false}
              ],
              "goals": [
                {"id": "g_9", "name": "سفر", "target": 15000, "saved": 5000, "deadline": "2026-10-01"}
              ],
              "cust": [
                {
                  "id": "c_9",
                  "name": "شركة النور",
                  "phone": "01234567890",
                  "e": [
                    {"id": "ce_1", "type": "on", "amount": 2000, "date": "2026-05-01", "note": "فاتورة ١"},
                    {"id": "ce_2", "type": "for", "amount": 750, "date": "2026-05-05", "note": "دفعة"}
                  ]
                }
              ]
            }
          ]
        }
        """.trimIndent()

        val imported = JsonBackupCodec.parseAndSanitizeJson(rawJson).getOrThrow().state

        val repo1 = NaqdiRepository(context, db, AttachmentFileStore(context))
        // Verify untrusted PIN in JSON backup is NOT imported
        repo1.replaceStateFromBackup(imported)

        // Create a fresh repository against the same Room DB instance (simulates app cold restart)
        val repo2 = NaqdiRepository(context, db, AttachmentFileStore(context))
        val reloaded = repo2.ensureInitialized()

        assertEquals("", reloaded.pin)
        assertEquals("acc_1", reloaded.cur)
        assertEquals(1, reloaded.accounts.size)
        val acc = reloaded.accounts.first()
        assertEquals(2, acc.tx.size)
        assertEquals(5700.0, FinanceCalculator.calcAccountStats(acc, "all").ledgerBal, 0.01)

        val expTx = acc.tx.first { it.id == "t_exp" }
        assertEquals(1, expTx.attachments.size)
        // Attachments are loaded lazily on cold restart so heap RAM stays lean
        assertEquals("", expTx.attachments.first().data)
        assertTrue(repo2.resolveAttachmentData(expTx.attachments.first()).startsWith("data:image/jpeg;base64,"))
        val reExported = JsonBackupCodec.toJson(reloaded, repo2::readAttachmentDataById)
        val reParsed = JsonBackupCodec.parseAndSanitizeJson(reExported).getOrThrow()
        assertEquals(1, reParsed.totalAttachments)

        assertEquals(1, acc.debts.size)
        assertEquals(1, acc.goals.size)
        assertEquals(1, acc.cust.size)
        val (_, _, netCust) = FinanceCalculator.customerTotals(acc.cust.first())
        assertEquals(1250.0, netCust, 0.01)

        val alert = FinanceCalculator.checkCategoryBudgetAlert(acc, "مصاريف وصيانة السيارة", "2026-05-11", reloaded.cats, "ar")
        assertNotNull("Expected 87% category budget warning alert", alert)
        assertFalse(alert!!.isBlank())
    }
}
