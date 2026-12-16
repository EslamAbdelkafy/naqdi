package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val schemaVersion: Int = 3,
    val activeAccountId: String? = null,
    val pin: String = "",
    val biometricLockEnabled: Boolean = false,
    val biometricTimeoutSec: Int = 30,
    val lastBackup: Long = 0L,
    val lastBackupLocation: String = "",
    val lastAutoBackup: Long = 0L,
    val lastAutoBackupLocation: String = "",
    val autoBackupMode: String = "daily",
    val seenM: Boolean = true,
    val mtInstalledAt: Long = 0L,
    val mtMigratedV1: Boolean = false,
    val darkMode: Boolean = false,
    val lang: String = "ar",
    val hideBalances: Boolean = false
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0L,
    val kind: String, // "expense" or "income"
    val sortOrder: Int,
    val name: String,
    val color: String
)

@Entity(tableName = "quick_templates")
data class QuickTemplateEntity(
    @PrimaryKey val id: String,
    val sortOrder: Int,
    val name: String,
    val cat: String,
    val amount: Double,
    val type: String,
    val accountId: String = "",
    val icon: String = ""
)

@Entity(tableName = "dash_sections")
data class DashSectionEntity(
    @PrimaryKey val id: String,
    val sortOrder: Int,
    val label: String,
    val visible: Boolean
)

@Entity(tableName = "banks")
data class BankEntity(
    @PrimaryKey val id: String,
    val sortOrder: Int,
    val name: String,
    val builtIn: Boolean,
    val boundSendersJson: String,
    val kwCreditJson: String,
    val kwDebitJson: String,
    val kwTransferJson: String,
    val kwPaymentJson: String,
    val trusted: Boolean,
    val confirmedCount: Int,
    val currency: String,
    val createdAt: Long
)

@Entity(tableName = "rejected_senders")
data class RejectedSenderEntity(
    @PrimaryKey val bindingKey: String,
    val sortOrder: Int
)

@Entity(tableName = "bal_account_order")
data class BalOrderEntity(
    @PrimaryKey val accountId: String,
    val sortOrder: Int
)

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val sortOrder: Int,
    val name: String,
    val budget: Double,
    val carry: Boolean,
    val arch: Boolean,
    val deleted: Boolean,
    val deletedAt: Long?,
    val accountType: String,
    val bankId: String?,
    val institutionId: String?,
    val senderId: String?,
    val last4: String,
    val maskedIdentifier: String,
    val smsSyncEnabled: Boolean,
    val autoReconcile: Boolean,
    val createdAt: Long,
    val smsBalanceSnapshot: Double?,
    val rbIsActive: Boolean,
    val rbBaselineAmount: Double,
    val rbEffectiveTimestamp: Long,
    val rbEffectiveDate: String,
    val rbSource: String,
    val rbSourceFingerprint: String
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("accountId"), Index("date"), Index("transferId")]
)
data class TransactionEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val sortOrder: Int,
    val type: String,
    val cat: String,
    val amount: Double,
    val date: String,
    val note: String,
    val auto: Int,
    val createdAtMs: Long,
    val dir: String,
    val transferScope: String,
    val transferId: String,
    val toAcc: String,
    val toAccId: String,
    val toAccName: String,
    val fromAcc: String,
    val fromAccId: String,
    val fromAccName: String,
    val externalParty: String,
    val feeTxId: String,
    val splitGroupId: String,
    val splitTotal: Double?,
    val kind: String?,
    val feeApplied: Double,
    val smsFingerprint: String,
    val smsSource: String,
    val mtSyncId: String
)

@Entity(
    tableName = "attachments",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["txId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("txId")]
)
data class AttachmentMetaEntity(
    @PrimaryKey val id: String,
    val txId: String,
    val sortOrder: Int,
    val name: String,
    val mime: String
)

@Entity(
    tableName = "auto_adjustments",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("accountId")]
)
data class AutoAdjustmentEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val sortOrder: Int,
    val date: String,
    val delta: Double,
    val prevBalance: Double,
    val newBalance: Double,
    val smsFingerprint: String,
    val reason: String,
    val note: String,
    val createdAtMs: Long
)

@Entity(
    tableName = "recurring_rules",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("accountId")]
)
data class RecurringRuleEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val sortOrder: Int,
    val type: String,
    val cat: String,
    val amount: Double,
    val day: Int,
    val last: String,
    val note: String
)

@Entity(
    tableName = "debts",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("accountId")]
)
data class DebtEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val sortOrder: Int,
    val type: String,
    val who: String,
    val amount: Double,
    val paid: Double,
    val due: String,
    val rem: Boolean,
    val note: String,
    val done: Boolean
)

@Entity(
    tableName = "savings_goals",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("accountId")]
)
data class SavingsGoalEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val sortOrder: Int,
    val name: String,
    val target: Double,
    val saved: Double,
    val deadline: String
)

@Entity(
    tableName = "customers",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("accountId")]
)
data class CustomerEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val sortOrder: Int,
    val name: String,
    val phone: String
)

@Entity(
    tableName = "customer_entries",
    foreignKeys = [
        ForeignKey(
            entity = CustomerEntity::class,
            parentColumns = ["id"],
            childColumns = ["customerId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("customerId")]
)
data class CustomerEntryEntity(
    @PrimaryKey val id: String,
    val customerId: String,
    val sortOrder: Int,
    val type: String,
    val amount: Double,
    val date: String,
    val note: String
)

@Entity(
    tableName = "category_limits",
    primaryKeys = ["accountId", "categoryName"],
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class CategoryLimitEntity(
    val accountId: String,
    val categoryName: String,
    val limitAmount: Double
)

@Entity(tableName = "sms_review_queue", primaryKeys = ["scope", "id"])
data class SmsReviewEntity(
    val scope: String, // "main" or "mt"
    val id: String,
    val sortOrder: Int,
    val confidence: String,
    val institutionId: String?,
    val canonicalSender: String?,
    val rawOriginatingAddress: String,
    val senderTrusted: Boolean,
    val txType: String,
    val transferDir: String,
    val kind: String?,
    val amount: Double?,
    val feeAmount: Double?,
    val postBalanceSnapshot: Double?,
    val arithmeticStatus: String,
    val currency: String,
    val maskedIdentifier: String?,
    val referenceNumber: String?,
    val counterparty: String?,
    val txDateIso: String,
    val effectiveSmsTimestamp: Long,
    val fingerprint: String,
    val reason: String,
    val summaryNoteAr: String,
    val candidateBankId: String?,
    val candidateBankName: String?,
    val candidateAccountId: String?,
    val reviewPromptAr: String?,
    val reviewReasonAr: String?,
    val patternSignature: String = "",
    val feeAlreadyIncluded: Boolean = false
)

@Entity(tableName = "mt_accounts")
data class MtAccountEntity(
    @PrimaryKey val id: String,
    val sortOrder: Int,
    val bankId: String,
    val linkedAccId: String?,
    val name: String,
    val senderId: String,
    val last4: String,
    val currency: String,
    val openingBalance: Double,
    val createdAt: Long,
    val ignoredAlertTxId: String?
)

@Entity(
    tableName = "mt_transactions",
    foreignKeys = [
        ForeignKey(
            entity = MtAccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["mtAccId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("mtAccId")]
)
data class MtTxEntity(
    @PrimaryKey val id: String,
    val mtAccId: String,
    val sortOrder: Int,
    val dir: String,
    val amount: Double,
    val feeApplied: Double,
    val ts: Long,
    val dateIso: String,
    val note: String,
    val bankBalance: Double?,
    val fingerprint: String,
    val source: String,
    val mainTxId: String
)
