package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AUTO_TEMPLATE_ID_PREFIX
import com.example.data.AccountModel
import com.example.data.CATEGORY_PACK_REVISION
import com.example.data.CategoryItem
import com.example.data.CategorySet
import com.example.data.DEFAULT_EXPENSE_CATS
import com.example.data.DEFAULT_INCOME_CATS
import com.example.data.FinanceCalculator
import com.example.data.JsonBackupCodec
import com.example.data.NaqdiAppState
import com.example.data.NaqdiRepository
import com.example.data.QuickTemplate
import com.example.data.TransactionModel
import com.example.data.local.NaqdiDatabase
import com.example.ui.i18n.Strings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CategoriesAndTemplatesTest {

    @Test
    fun defaultCategoriesPack_containsFocusedEssentialExpensesComprehensiveIncomeAndNoHardcodedTemplates() {
        assertEquals(9, DEFAULT_EXPENSE_CATS.size)
        assertEquals(10, DEFAULT_INCOME_CATS.size)
        assertTrue("Fresh state should start with zero hardcoded quick templates", NaqdiAppState().tpl.isEmpty())

        val expNames = DEFAULT_EXPENSE_CATS.map { it.name }
        val incNames = DEFAULT_INCOME_CATS.map { it.name }
        assertEquals(expNames.size, expNames.distinct().size)
        assertEquals(incNames.size, incNames.distinct().size)

        assertTrue(expNames.contains("طعام وشراب"))
        assertTrue(expNames.contains("بقالة وسوبرماركت"))
        assertTrue(expNames.contains("أدوية وصيدلية"))
        assertTrue(expNames.contains("صحة وكشف طبي"))
        assertTrue(expNames.contains("فواتير وخدمات"))
        assertTrue(expNames.contains("مواصلات وبنزين"))

        assertTrue(incNames.contains("راتب"))
        assertTrue(incNames.contains("عمل حر"))
        assertTrue(incNames.contains("إيجار وعوائد أصول"))
        assertTrue(incNames.contains("عمولات ومكافآت"))
        assertTrue(incNames.contains("هدايا وتحويلات"))

        val hexRegex = Regex("^#[0-9A-Fa-f]{6}$")
        (DEFAULT_EXPENSE_CATS + DEFAULT_INCOME_CATS).forEach { cat ->
            assertTrue("Color ${cat.color} should be valid hex for ${cat.name}", hexRegex.matches(cat.color))
            assertTrue("Icon should be non-blank for ${cat.name}", FinanceCalculator.categoryIcon(cat.name).isNotBlank())
            val enLabel = Strings.categoryLabelLocalized(cat.name, "en")
            assertTrue("English label should be translated for ${cat.name}", enLabel.isNotBlank() && enLabel != cat.name)
        }
    }

    @Test
    fun jsonBackupCodec_roundTripsExpenseAndIncomeTemplatesWithAccountId() {
        val state = NaqdiAppState(
            cur = "acc_bm_main",
            accounts = listOf(
                AccountModel(id = "acc_bm_main", name = "بنك مصر الرئيسي")
            ),
            tpl = listOf(
                QuickTemplate(
                    id = "tpl_exp_1",
                    name = "بنزين السيارة",
                    cat = "مواصلات وبنزين",
                    amount = 450.0,
                    type = "expense",
                    accountId = "acc_bm_main",
                    icon = "car"
                ),
                QuickTemplate(
                    id = "tpl_inc_1",
                    name = "راتب شهري",
                    cat = "راتب",
                    amount = 24500.0,
                    type = "income",
                    accountId = "acc_bm_main",
                    icon = "briefcase"
                ),
                QuickTemplate(
                    id = "tpl_med_1",
                    name = "أدوية وصيدلية",
                    cat = "أدوية وصيدلية",
                    amount = 200.0,
                    type = "expense",
                    accountId = "",
                    icon = "pill"
                )
            )
        )

        val json = JsonBackupCodec.toJson(state)
        val restored = JsonBackupCodec.parseAndSanitizeJson(json).getOrThrow().state

        assertEquals(3, restored.tpl.size)

        val exp = restored.tpl.first { it.id == "tpl_exp_1" }
        assertEquals("expense", exp.type)
        assertEquals("مواصلات وبنزين", exp.cat)
        assertEquals(450.0, exp.amount, 0.001)
        assertEquals("acc_bm_main", exp.accountId)
        assertEquals("car", exp.icon)
        assertEquals("🚗", FinanceCalculator.resolveTemplateIcon(exp.icon, exp.cat))

        val inc = restored.tpl.first { it.id == "tpl_inc_1" }
        assertEquals("income", inc.type)
        assertEquals("راتب", inc.cat)
        assertEquals(24500.0, inc.amount, 0.001)
        assertEquals("acc_bm_main", inc.accountId)
        assertEquals("briefcase", inc.icon)
        assertEquals("💼", FinanceCalculator.resolveTemplateIcon(inc.icon, inc.cat))

        val med = restored.tpl.first { it.id == "tpl_med_1" }
        assertEquals("", med.accountId)
        assertEquals("pill", med.icon)
        assertEquals("💊", FinanceCalculator.resolveTemplateIcon(med.icon, med.cat))
    }

    @Test
    fun jsonBackupCodec_parsesLegacyTemplateMissingAccountIdSafely() {
        val legacyJson = """
            {
              "schemaVersion": 3,
              "cur": "acc1",
              "accounts": [
                { "id": "acc1", "name": "رئيسي", "tx": [] }
              ],
              "tpl": [
                { "id": "legacy_1", "name": "إيجار", "cat": "سكن وإيجار", "amount": 5000, "type": "expense" }
              ]
            }
        """.trimIndent()

        val restored = JsonBackupCodec.parseAndSanitizeJson(legacyJson).getOrThrow().state
        assertEquals(1, restored.tpl.size)
        assertEquals("legacy_1", restored.tpl[0].id)
        assertEquals("", restored.tpl[0].accountId)
        assertEquals("", restored.tpl[0].icon)
        assertEquals("🏠", FinanceCalculator.resolveTemplateIcon(restored.tpl[0].icon, restored.tpl[0].cat))
    }

    @Test
    fun suggestCategoryForNote_supportsOrganizedExpenseAndIncomeCategories() {
        assertEquals("أدوية وصيدلية", FinanceCalculator.suggestCategoryForNote("روشتة أدوية صيدلية العزبي", "expense"))
        assertEquals("صحة وكشف طبي", FinanceCalculator.suggestCategoryForNote("كشف دكتور باطنة وتحاليل", "expense"))
        assertEquals("بقالة وسوبرماركت", FinanceCalculator.suggestCategoryForNote("مشتريات سوبرماركت وخضار", "expense"))
        assertEquals("طعام وشراب", FinanceCalculator.suggestCategoryForNote("غداء مطعم وقهوة", "expense"))
        assertEquals("مواصلات وبنزين", FinanceCalculator.suggestCategoryForNote("بنزين أوبر مشوار", "expense"))
        assertEquals("سكن وإيجار", FinanceCalculator.suggestCategoryForNote("إيجار الشقة الشهري", "expense"))
        assertEquals("فواتير وخدمات", FinanceCalculator.suggestCategoryForNote("شحن كهرباء ونت", "expense"))
        assertEquals("التزامات وأقساط", FinanceCalculator.suggestCategoryForNote("قسط السيارة الشهري", "expense"))

        assertEquals("راتب", FinanceCalculator.suggestCategoryForNote("راتب شهر نوفمبر", "income"))
        assertEquals("استرداد وكاش باك", FinanceCalculator.suggestCategoryForNote("كاش باك بطاقة ائتمان", "income"))
        assertEquals("عمل حر", FinanceCalculator.suggestCategoryForNote("دفعة مشروع freelance", "income"))
        assertEquals("استثمار وعوائد", FinanceCalculator.suggestCategoryForNote("عائد شهادة ادخار", "income"))
        assertEquals("عمولات ومكافآت", FinanceCalculator.suggestCategoryForNote("مكافأة وعمولة مبيعات", "income"))
    }

    @Test
    fun syncLearnedTemplates_learnsRepeatedPatternsUsesLatestAmountAndRespectsDismissals() {
        val accounts = listOf(
            AccountModel(
                id = "acc_cash",
                name = "النقدية",
                tx = listOf(
                    TransactionModel(id = "t1", type = "expense", cat = "أدوية وصيدلية", amount = 180.0, date = "2026-11-01", note = "صيدلية العزبي", createdAtMs = 1000L),
                    TransactionModel(id = "t2", type = "expense", cat = "أدوية وصيدلية", amount = 245.0, date = "2026-11-15", note = "صيدلية العزبي", createdAtMs = 2000L),
                    TransactionModel(id = "t3", type = "expense", cat = "طعام وشراب", amount = 90.0, date = "2026-11-12", note = "شاورما مرة واحدة", createdAtMs = 1500L),
                    TransactionModel(id = "t4", type = "income", cat = "راتب", amount = 15000.0, date = "2026-10-01", note = "راتب الشركة", createdAtMs = 500L),
                    TransactionModel(id = "t5", type = "income", cat = "راتب", amount = 16500.0, date = "2026-11-01", note = "راتب الشركة", createdAtMs = 2500L)
                )
            )
        )
        val manualTpl = QuickTemplate(id = "tpl_custom_1", name = "قالب يدوي", cat = "عام", amount = 50.0, type = "expense")

        val learned = FinanceCalculator.syncLearnedTemplates(
            accounts = accounts,
            existingTemplates = listOf(manualTpl),
            dismissedAutoIds = emptySet()
        )

        // Manual template preserved + 2 learned templates (pharmacy & salary), single transaction NOT promoted
        assertEquals(3, learned.size)
        assertTrue(learned.any { it.id == "tpl_custom_1" })

        val pharm = learned.first { it.name == "صيدلية العزبي" }
        assertTrue(pharm.id.startsWith(AUTO_TEMPLATE_ID_PREFIX))
        assertEquals("أدوية وصيدلية", pharm.cat)
        assertEquals(245.0, pharm.amount, 0.001)
        assertEquals("acc_cash", pharm.accountId)
        assertEquals("pill", pharm.icon)

        val salary = learned.first { it.name == "راتب الشركة" }
        assertEquals("income", salary.type)
        assertEquals(16500.0, salary.amount, 0.001)
        assertEquals("briefcase", salary.icon)

        assertFalse(learned.any { it.name == "شاورما مرة واحدة" })

        // Dismissing an auto-learned template prevents it from coming back
        val afterDismiss = FinanceCalculator.syncLearnedTemplates(
            accounts = accounts,
            existingTemplates = listOf(manualTpl),
            dismissedAutoIds = setOf(pharm.id)
        )
        assertFalse(afterDismiss.any { it.name == "صيدلية العزبي" })
        assertTrue(afterDismiss.any { it.name == "راتب الشركة" })
    }

    @Test
    fun repositoryEnsureInitialized_purgesHardcodedStartersLearnsFromHistoryAndKeepsManualTemplates() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("hesabaty_prefs", Context.MODE_PRIVATE)
        prefs.edit().remove("cat_pack_rev").remove("dismissed_auto_tpl_keys").commit()

        val db = Room.inMemoryDatabaseBuilder(context, NaqdiDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            // Seed Room state containing old hardcoded starter templates + 1 manual template + repeated user tx
            val seedRepo = NaqdiRepository(context, db)
            seedRepo.updateState {
                NaqdiAppState(
                    cur = "acc_1",
                    cats = CategorySet(
                        expense = listOf(
                            CategoryItem("مشتريات المنزل", "#0D9488"),
                            CategoryItem("مصاريف وصيانة السيارة", "#C26B09")
                        ),
                        income = listOf(CategoryItem("راتب", "#15803D"))
                    ),
                    tpl = listOf(
                        QuickTemplate(id = "tpl_meal", name = "وجبة / مطعم", cat = "طعام وشراب", amount = 150.0, type = "expense", icon = "utensils"),
                        QuickTemplate(id = "tpl_coffee", name = "قهوة ومشروبات", cat = "طعام وشراب", amount = 65.0, type = "expense", icon = "coffee"),
                        QuickTemplate(id = "tpl_user_manual", name = "جيم شهري", cat = "عام", amount = 600.0, type = "expense", icon = "tag")
                    ),
                    accounts = listOf(
                        AccountModel(
                            id = "acc_1",
                            name = "المحفظة",
                            tx = listOf(
                                TransactionModel(id = "tx_1", type = "expense", cat = "مواصلات وبنزين", amount = 280.0, date = "2026-11-05", note = "بنزين 92", createdAtMs = 1000L),
                                TransactionModel(id = "tx_2", type = "expense", cat = "مواصلات وبنزين", amount = 320.0, date = "2026-11-18", note = "بنزين 92", createdAtMs = 2000L)
                            )
                        )
                    )
                )
            }

            // Simulate upgrade launch
            val upgradedRepo = NaqdiRepository(context, db)
            val migrated = upgradedRepo.ensureInitialized()

            assertEquals(DEFAULT_EXPENSE_CATS.map { it.name }, migrated.cats.expense.map { it.name })
            assertEquals(DEFAULT_INCOME_CATS.map { it.name }, migrated.cats.income.map { it.name })
            assertEquals(CATEGORY_PACK_REVISION, prefs.getInt("cat_pack_rev", 0))

            // Hardcoded starters removed, manual kept, repeated fuel transaction learned automatically!
            assertFalse(migrated.tpl.any { it.id == "tpl_meal" || it.id == "tpl_coffee" })
            assertTrue(migrated.tpl.any { it.id == "tpl_user_manual" })
            val autoFuel = migrated.tpl.first { it.name == "بنزين 92" }
            assertTrue(autoFuel.id.startsWith(AUTO_TEMPLATE_ID_PREFIX))
            assertEquals(320.0, autoFuel.amount, 0.001)
            assertEquals("car", autoFuel.icon)

            // Dismissing the auto-learned template persists across relaunches
            upgradedRepo.dismissAutoTemplateId(autoFuel.id)
            upgradedRepo.updateState { s -> s.copy(tpl = s.tpl.filterNot { it.id == autoFuel.id }) }

            val relaunchedRepo = NaqdiRepository(context, db)
            val afterRelaunch = relaunchedRepo.ensureInitialized()
            assertFalse(afterRelaunch.tpl.any { it.id == autoFuel.id })
            assertTrue(afterRelaunch.tpl.any { it.id == "tpl_user_manual" })
        } finally {
            db.close()
        }
    }
}


