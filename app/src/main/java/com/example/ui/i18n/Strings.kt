package com.example.ui.i18n

/**
 * Bilingual Arabic (RTL) & English (LTR) string helper for Naqdi (نقدي).
 * Arabic is primary/default; English translates every label, modal, and message cleanly.
 */
object Strings {
    fun tr(lang: String, ar: String, en: String): String = if (lang == "en") en else ar

    fun cur(lang: String): String = if (lang == "en") "EGP" else "ج.م"

    fun appName(lang: String): String = if (lang == "en") "Naqdi" else "نقدي"
    fun appTagline(lang: String): String = if (lang == "en") "Every pound accounted for" else "كل قرش محسوب"

    // Navigation Tabs
    fun navHome(lang: String) = tr(lang, "الرئيسية", "Home")
    fun navAccounts(lang: String) = tr(lang, "أرصدة", "Balances")
    fun navTransactions(lang: String) = tr(lang, "المعاملات", "Transactions")
    fun navMore(lang: String) = tr(lang, "المزيد", "More")

    // More hub items
    fun secDebts(lang: String) = tr(lang, "الديون", "Debts")
    fun secDebtsDesc(lang: String) = tr(lang, "إدارة المبالغ المستحقة لك وعليك", "Manage receivables and payables")
    fun secGoals(lang: String) = tr(lang, "أهداف الادخار", "Savings Goals")
    fun secGoalsDesc(lang: String) = tr(lang, "خطط لأهدافك وتابع نسبة الإنجاز", "Plan targets and track progress")
    fun secCustomers(lang: String) = tr(lang, "كشف حساب العملاء", "Customer Ledger")
    fun secCustomersDesc(lang: String) = tr(lang, "متابعة حسابات التجارة والعملاء والديون", "Track merchant & client balances")
    fun secCalc(lang: String) = tr(lang, "حاسبة الربح والتسعير", "Profit Calculator")
    fun secCalcDesc(lang: String) = tr(lang, "احسب صافي الربح وهامش التسعير", "Calculate profit margin and ROI")
    fun secReports(lang: String) = tr(lang, "التقارير وكشف الحساب", "Reports & Statements")
    fun secReportsDesc(lang: String) = tr(lang, "تصدير PDF، صور شهرية، Excel و CSV", "Export PDF, PNG reports, Excel & CSV")
    fun secBackup(lang: String) = tr(lang, "النسخ الاحتياطي والاستيراد (JSON)", "Backup & JSON Import")
    fun secBackupDesc(lang: String) = tr(lang, "تصدير، استيراد، وجدولة النسخ الاحتياطي", "Export, import & schedule JSON backups")
    fun secSettings(lang: String) = tr(lang, "الإعدادات والأمان", "Settings & Security")
    fun secSettingsDesc(lang: String) = tr(lang, "الفئات، القوالب، الميزانية، القفل واللغة", "Categories, templates, PIN, biometrics & SMS")

    // Common actions
    fun save(lang: String) = tr(lang, "حفظ", "Save")
    fun cancel(lang: String) = tr(lang, "إلغاء", "Cancel")
    fun delete(lang: String) = tr(lang, "مسح", "Delete")
    fun edit(lang: String) = tr(lang, "تعديل", "Edit")
    fun add(lang: String) = tr(lang, "إضافة", "Add")
    fun close(lang: String) = tr(lang, "إغلاق", "Close")
    fun undo(lang: String) = tr(lang, "تراجع", "Undo")
    fun confirm(lang: String) = tr(lang, "تأكيد", "Confirm")
    fun share(lang: String) = tr(lang, "مشاركة", "Share")
    fun exportBtn(lang: String) = tr(lang, "تصدير", "Export")
    fun importBtn(lang: String) = tr(lang, "استيراد", "Import")
    fun restore(lang: String) = tr(lang, "استرجاع", "Restore")

    // Transactions & types
    fun expense(lang: String) = tr(lang, "مصروف", "Expense")
    fun income(lang: String) = tr(lang, "دخل", "Income")
    fun transfer(lang: String) = tr(lang, "تحويل", "Transfer")
    fun newMovement(lang: String) = tr(lang, "تسجيل معاملة", "New Transaction")
    fun editMovement(lang: String) = tr(lang, "تعديل المعاملة", "Edit Transaction")
    fun amountLabel(lang: String) = tr(lang, "المبلغ", "Amount")
    fun categoryLabel(lang: String) = tr(lang, "الفئة", "Category")
    fun dateLabel(lang: String) = tr(lang, "التاريخ", "Date")
    fun noteLabel(lang: String) = tr(lang, "ملاحظة (اختياري)", "Note (optional)")

    fun txTypeLabel(type: String, dir: String, lang: String): String = when (type) {
        "income" -> income(lang)
        "transfer" -> if (dir == "in") tr(lang, "تحويل وارد", "Transfer In") else tr(lang, "تحويل صادر", "Transfer Out")
        "snapshot_only" -> tr(lang, "استعلام رصيد فقط", "Balance Snapshot")
        "unknown" -> tr(lang, "غير محدد", "Unknown")
        else -> expense(lang)
    }

    fun categoryLabelLocalized(arCat: String, lang: String): String {
        if (lang != "en") return arCat
        return when (arCat) {
            // Organized Essential Expense Categories
            "طعام وشراب" -> "Food & Drinks"
            "بقالة وسوبرماركت" -> "Groceries & Supermarket"
            "أدوية وصيدلية" -> "Medicine & Pharmacy"
            "صحة وكشف طبي" -> "Healthcare & Doctors"
            "فواتير وخدمات" -> "Bills & Utilities"
            "مواصلات وبنزين" -> "Transport & Fuel"
            "سكن وإيجار" -> "Housing & Rent"
            "التزامات وأقساط" -> "Installments & Obligations"
            "عام" -> "General"
            // Comprehensive Income Categories
            "راتب" -> "Salary"
            "عمل حر" -> "Freelance"
            "أرباح تجارة" -> "Business Profit"
            "تحصيل عملاء" -> "Client Collection"
            "استثمار وعوائد" -> "Investments & Returns"
            "إيجار وعوائد أصول" -> "Rent & Asset Income"
            "عمولات ومكافآت" -> "Commissions & Bonuses"
            "هدايا وتحويلات" -> "Gifts & Transfers"
            "استرداد وكاش باك" -> "Refunds & Cashback"
            "إيرادات أخرى" -> "Other Income"
            // Legacy & System Categories (Backward Compatibility)
            "مواصلات" -> "Transport & Car"
            "صحة" -> "Healthcare"
            "تعليم" -> "Education"
            "تسوق" -> "Shopping"
            "ترفيه" -> "Entertainment"
            "أقساط والتزامات" -> "Installments & Commitments"
            "تجارة وإعلانات" -> "Business & Ads"
            "رسوم بنكية" -> "Bank Fees"
            "مكافآت وهدايا" -> "Bonuses & Gifts"
            "مشتريات المنزل" -> "Home Groceries"
            "مشتريات المنزل والفواتير" -> "Home & Bills"
            "مصاريف وصيانة السيارة" -> "Car & Maintenance"
            "المشتريات والتسوق أونلاين" -> "Online Shopping"
            "مصروفات تجارة أو إعلانات" -> "Business & Ads"
            "أقساط أو التزامات شهرية" -> "Installments & Commitments"
            "مدخلات أخرى" -> "Other Income"
            "استثمار" -> "Investment"
            "مكافأة" -> "Bonus"
            "تحويل" -> "Transfer"
            "سحب نقدي" -> "Cash Withdrawal"
            "رسوم ومصاريف بنكية" -> "Bank Fees"
            "رصيد افتتاحي" -> "Opening Balance"
            else -> arCat
        }
    }
}
