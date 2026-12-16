package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface NaqdiDao {
    @Query("SELECT * FROM app_settings WHERE id = 1")
    suspend fun getSettings(): AppSettingsEntity?

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC")
    suspend fun getAllCategories(): List<CategoryEntity>

    @Query("SELECT * FROM quick_templates ORDER BY sortOrder ASC")
    suspend fun getAllTemplates(): List<QuickTemplateEntity>

    @Query("SELECT * FROM dash_sections ORDER BY sortOrder ASC")
    suspend fun getAllDashSections(): List<DashSectionEntity>

    @Query("SELECT * FROM banks ORDER BY sortOrder ASC")
    suspend fun getAllBanks(): List<BankEntity>

    @Query("SELECT * FROM rejected_senders ORDER BY sortOrder ASC")
    suspend fun getAllRejectedSenders(): List<RejectedSenderEntity>

    @Query("SELECT * FROM bal_account_order ORDER BY sortOrder ASC")
    suspend fun getAllBalOrders(): List<BalOrderEntity>

    @Query("SELECT * FROM accounts ORDER BY sortOrder ASC")
    suspend fun getAllAccounts(): List<AccountEntity>

    @Query("SELECT * FROM transactions ORDER BY sortOrder ASC")
    suspend fun getAllTransactions(): List<TransactionEntity>

    @Query("SELECT * FROM attachments ORDER BY sortOrder ASC")
    suspend fun getAllAttachments(): List<AttachmentMetaEntity>

    @Query("SELECT * FROM auto_adjustments ORDER BY sortOrder ASC")
    suspend fun getAllAutoAdjustments(): List<AutoAdjustmentEntity>

    @Query("SELECT * FROM recurring_rules ORDER BY sortOrder ASC")
    suspend fun getAllRecurringRules(): List<RecurringRuleEntity>

    @Query("SELECT * FROM debts ORDER BY sortOrder ASC")
    suspend fun getAllDebts(): List<DebtEntity>

    @Query("SELECT * FROM savings_goals ORDER BY sortOrder ASC")
    suspend fun getAllGoals(): List<SavingsGoalEntity>

    @Query("SELECT * FROM customers ORDER BY sortOrder ASC")
    suspend fun getAllCustomers(): List<CustomerEntity>

    @Query("SELECT * FROM customer_entries ORDER BY sortOrder ASC")
    suspend fun getAllCustomerEntries(): List<CustomerEntryEntity>

    @Query("SELECT * FROM category_limits")
    suspend fun getAllCategoryLimits(): List<CategoryLimitEntity>

    @Query("SELECT * FROM sms_review_queue ORDER BY sortOrder ASC")
    suspend fun getAllSmsReviewItems(): List<SmsReviewEntity>

    @Query("SELECT * FROM mt_accounts ORDER BY sortOrder ASC")
    suspend fun getAllMtAccounts(): List<MtAccountEntity>

    @Query("SELECT * FROM mt_transactions ORDER BY sortOrder ASC")
    suspend fun getAllMtTransactions(): List<MtTxEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSettings(settings: AppSettingsEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(items: List<CategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTemplates(items: List<QuickTemplateEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDashSections(items: List<DashSectionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBanks(items: List<BankEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRejectedSenders(items: List<RejectedSenderEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBalOrders(items: List<BalOrderEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAccounts(items: List<AccountEntity>)

    @Update
    suspend fun updateAccounts(items: List<AccountEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransactions(items: List<TransactionEntity>)

    @Update
    suspend fun updateTransactions(items: List<TransactionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttachments(items: List<AttachmentMetaEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAutoAdjustments(items: List<AutoAdjustmentEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecurringRules(items: List<RecurringRuleEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDebts(items: List<DebtEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGoals(items: List<SavingsGoalEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCustomers(items: List<CustomerEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCustomerEntries(items: List<CustomerEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategoryLimits(items: List<CategoryLimitEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSmsReviewItems(items: List<SmsReviewEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMtAccounts(items: List<MtAccountEntity>)

    @Update
    suspend fun updateMtAccounts(items: List<MtAccountEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMtTransactions(items: List<MtTxEntity>)

    @Update
    suspend fun updateMtTransactions(items: List<MtTxEntity>)

    // Targeted delta delete operations (preserve untouched rows & avoid FK cascade wipes)
    @Query("DELETE FROM accounts WHERE id IN (:ids)")
    suspend fun deleteAccountsByIds(ids: List<String>)

    @Query("DELETE FROM transactions WHERE id IN (:ids)")
    suspend fun deleteTransactionsByIds(ids: List<String>)

    @Query("DELETE FROM attachments WHERE txId IN (:txIds)")
    suspend fun deleteAttachmentsForTxIds(txIds: List<String>)

    @Query("DELETE FROM auto_adjustments WHERE accountId = :accountId")
    suspend fun deleteAutoAdjustmentsForAccount(accountId: String)

    @Query("DELETE FROM recurring_rules WHERE accountId = :accountId")
    suspend fun deleteRecurringRulesForAccount(accountId: String)

    @Query("DELETE FROM debts WHERE accountId = :accountId")
    suspend fun deleteDebtsForAccount(accountId: String)

    @Query("DELETE FROM savings_goals WHERE accountId = :accountId")
    suspend fun deleteGoalsForAccount(accountId: String)

    @Query("DELETE FROM customers WHERE accountId = :accountId")
    suspend fun deleteCustomersForAccount(accountId: String)

    @Query("DELETE FROM category_limits WHERE accountId = :accountId")
    suspend fun deleteCategoryLimitsForAccount(accountId: String)

    @Query("DELETE FROM mt_accounts WHERE id IN (:ids)")
    suspend fun deleteMtAccountsByIds(ids: List<String>)

    @Query("DELETE FROM mt_transactions WHERE id IN (:ids)")
    suspend fun deleteMtTransactionsByIds(ids: List<String>)

    @Query("DELETE FROM app_settings")
    suspend fun clearSettings()

    @Query("DELETE FROM categories")
    suspend fun clearCategories()

    @Query("DELETE FROM quick_templates")
    suspend fun clearTemplates()

    @Query("DELETE FROM dash_sections")
    suspend fun clearDashSections()

    @Query("DELETE FROM banks")
    suspend fun clearBanks()

    @Query("DELETE FROM rejected_senders")
    suspend fun clearRejectedSenders()

    @Query("DELETE FROM bal_account_order")
    suspend fun clearBalOrders()

    @Query("DELETE FROM accounts")
    suspend fun clearAccounts()

    @Query("DELETE FROM sms_review_queue")
    suspend fun clearSmsReviewItems()

    @Query("DELETE FROM mt_accounts")
    suspend fun clearMtAccounts()
}
