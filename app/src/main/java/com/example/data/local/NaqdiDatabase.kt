package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AppSettingsEntity::class,
        CategoryEntity::class,
        QuickTemplateEntity::class,
        DashSectionEntity::class,
        BankEntity::class,
        RejectedSenderEntity::class,
        BalOrderEntity::class,
        AccountEntity::class,
        TransactionEntity::class,
        AttachmentMetaEntity::class,
        AutoAdjustmentEntity::class,
        RecurringRuleEntity::class,
        DebtEntity::class,
        SavingsGoalEntity::class,
        CustomerEntity::class,
        CustomerEntryEntity::class,
        CategoryLimitEntity::class,
        SmsReviewEntity::class,
        MtAccountEntity::class,
        MtTxEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class NaqdiDatabase : RoomDatabase() {
    abstract fun dao(): NaqdiDao

    companion object {
        @Volatile
        private var INSTANCE: NaqdiDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE quick_templates ADD COLUMN accountId TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE quick_templates ADD COLUMN icon TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sms_review_queue ADD COLUMN patternSignature TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sms_review_queue ADD COLUMN feeAlreadyIncluded INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): NaqdiDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    NaqdiDatabase::class.java,
                    "naqdi_room.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build().also { INSTANCE = it }
            }
        }
    }
}
