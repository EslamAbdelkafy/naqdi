package com.example

import com.example.data.AccountModel
import com.example.data.AttachmentModel
import com.example.data.CustomerEntry
import com.example.data.CustomerModel
import com.example.data.DebtModel
import com.example.data.MoneyTrackerState
import com.example.data.MtAccount
import com.example.data.MtTransaction
import com.example.data.NaqdiAppState
import com.example.data.ReconciliationBaseline
import com.example.data.RecurringRule
import com.example.data.SavingsGoal
import com.example.data.TransactionModel
import com.example.data.cloud.CloudUserProfile
import com.example.data.cloud.FirestoreAuthInfo
import com.example.data.cloud.FirestoreErrorInfo
import com.example.data.cloud.FirestoreProviderInfo
import com.example.data.cloud.FirestoreSyncMapper
import com.example.data.cloud.OperationType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FirebaseCloudSyncTest {

    @Test
    fun userProfileMapNeverLeaksPinOrBiometricAndEnforcesBounds() {
        val user = CloudUserProfile(
            uid = "uid_test_123",
            email = "user@example.com",
            displayName = "Ahmed",
            emailVerified = true
        )
        val state = NaqdiAppState(
            cur = "acc_1",
            pin = "pbkdf2:secret_hash_must_never_upload",
            biometricLockEnabled = true,
            autoBackupMode = "invalid_mode",
            lang = "ar",
            balAccountOrder = (1..150).map { "acc_$it" },
            rejectedSenderBindings = (1..250).map { "sender_$it" }
        )

        val map = FirestoreSyncMapper.toUserProfileMap(
            user = user,
            state = state,
            syncedAtMs = 1_700_000_000_000L,
            createdAtValue = "TS",
            updatedAtValue = "TS"
        )

        assertFalse("PIN must never be written to Firestore", map.containsKey("pin"))
        assertFalse("Biometric config must stay local", map.containsKey("biometricLockEnabled"))
        assertEquals("daily", map["autoBackupMode"])
        assertEquals(100, (map["balAccountOrder"] as List<*>).size)
        assertEquals(200, (map["rejectedSenderBindings"] as List<*>).size)
        assertEquals("uid_test_123", map["ownerId"])
    }

    @Test
    fun transactionMapStripsBinaryBlobsClampsLengthsAndRoundTripsCleanly() {
        val longNote = "x".repeat(1200)
        val tx = TransactionModel(
            id = "tx_100",
            type = "expense",
            cat = "طعام وشراب",
            amount = 245.5,
            date = "2026-05-10",
            note = longNote,
            createdAtMs = 1_715_330_000_000L,
            attachments = listOf(
                AttachmentModel(
                    id = "att_1",
                    name = "receipt.jpg",
                    mime = "image/jpeg",
                    data = "data:image/jpeg;base64,/9j/4AAQSkZJRgABAQAAAQABAAD"
                )
            )
        )

        val map = FirestoreSyncMapper.toTransactionMap(
            ownerId = "uid_1",
            accountDocId = "acc_1",
            tx = tx,
            sortOrder = 0,
            createdAtValue = "TS",
            updatedAtValue = "TS"
        )

        assertFalse("Raw attachment blobs must never be stored in Firestore", map.containsKey("attachments"))
        assertEquals(1, map["attachmentCount"])
        assertEquals(500, (map["note"] as String).length)

        val restored = FirestoreSyncMapper.transactionFromMap("tx_100", map)
        assertEquals("expense", restored.type)
        assertEquals(245.5, restored.amount, 0.0001)
        assertEquals("2026-05-10", restored.date)
        assertEquals(500, restored.note.length)
        assertTrue(restored.attachments.isEmpty())
    }

    @Test
    fun sanitizeFirestoreIdAlwaysMatchesHardenedRegexAndLengthLimit() {
        val regex = Regex("^[a-zA-Z0-9_\\-]+$")
        val inputs = listOf(
            "acc_123-abc",
            "account with spaces & symbols / ..",
            "حساب_عربي_١٢٣",
            "a".repeat(300),
            ""
        )
        for (raw in inputs) {
            val sanitized = FirestoreSyncMapper.sanitizeFirestoreId(raw, "id_")
            assertTrue("Sanitized ID must not be blank: $sanitized", sanitized.isNotEmpty())
            assertTrue("Sanitized ID must be <= 128 chars: ${sanitized.length}", sanitized.length <= 128)
            assertTrue("Sanitized ID must match ^[a-zA-Z0-9_-]+$: $sanitized", regex.matches(sanitized))
        }
    }

    @Test
    fun accountAndChildModelsRoundTripWithExactFinancialParity() {
        val acc = AccountModel(
            id = "acc_main",
            name = "المحفظة الرئيسية",
            budget = 10_000.0,
            carry = true,
            accountType = "manual",
            reconciliationBaseline = ReconciliationBaseline(
                isActive = true,
                baselineAmount = 2500.0,
                effectiveBaselineTimestamp = 1_715_000_000_000L,
                effectiveBaselineDate = "2026-05-01",
                source = "manual"
            ),
            limits = mapOf("طعام وشراب" to 3000.0),
            tx = listOf(
                TransactionModel(id = "tx_1", type = "income", cat = "راتب", amount = 8000.0, date = "2026-05-02")
            ),
            rec = listOf(
                RecurringRule(id = "rec_1", type = "expense", cat = "سكن وإيجار", amount = 2000.0, day = 1, last = "2026-05")
            ),
            debts = listOf(
                DebtModel(id = "d_1", type = "for", who = "محمد", amount = 1500.0, paid = 500.0, due = "2026-06-01")
            ),
            goals = listOf(
                SavingsGoal(id = "g_1", name = "طوارئ", target = 20000.0, saved = 5000.0, deadline = "2026-12-31")
            ),
            cust = listOf(
                CustomerModel(
                    id = "c_1",
                    name = "عميل أ",
                    phone = "01000000000",
                    entries = listOf(CustomerEntry(id = "ce_1", type = "on", amount = 750.0, date = "2026-05-03"))
                )
            )
        )

        val accMap = FirestoreSyncMapper.toAccountMap("uid_1", acc, 0, "TS", "TS")
        val txMap = FirestoreSyncMapper.toTransactionMap("uid_1", acc.id, acc.tx.first(), 0, "TS", "TS")
        val recMap = FirestoreSyncMapper.toRecurringRuleMap("uid_1", acc.id, acc.rec.first(), 0, "TS", "TS")
        val debtMap = FirestoreSyncMapper.toDebtMap("uid_1", acc.id, acc.debts.first(), 0, "TS", "TS")
        val goalMap = FirestoreSyncMapper.toGoalMap("uid_1", acc.id, acc.goals.first(), 0, "TS", "TS")
        val custMap = FirestoreSyncMapper.toCustomerMap("uid_1", acc.id, acc.cust.first(), 0, "TS", "TS")
        val ceMap = FirestoreSyncMapper.toCustomerEntryMap("uid_1", acc.id, "c_1", acc.cust.first().entries.first(), 0, "TS", "TS")

        val restoredAcc = FirestoreSyncMapper.accountFromMap(
            id = acc.id,
            data = accMap,
            tx = listOf(FirestoreSyncMapper.transactionFromMap("tx_1", txMap)),
            rec = listOf(FirestoreSyncMapper.recurringRuleFromMap("rec_1", recMap)),
            debts = listOf(FirestoreSyncMapper.debtFromMap("d_1", debtMap)),
            goals = listOf(FirestoreSyncMapper.goalFromMap("g_1", goalMap)),
            cust = listOf(
                FirestoreSyncMapper.customerFromMap(
                    "c_1",
                    custMap,
                    listOf(FirestoreSyncMapper.customerEntryFromMap("ce_1", ceMap))
                )
            ),
            autoAdjustments = emptyList()
        )

        assertEquals(acc.name, restoredAcc.name)
        assertEquals(acc.budget, restoredAcc.budget, 0.0001)
        assertEquals(acc.reconciliationBaseline.baselineAmount, restoredAcc.reconciliationBaseline.baselineAmount, 0.0001)
        assertEquals(acc.limits, restoredAcc.limits)
        assertEquals(1, restoredAcc.tx.size)
        assertEquals(8000.0, restoredAcc.tx.first().amount, 0.0001)
        assertEquals(1, restoredAcc.debts.size)
        assertEquals(1, restoredAcc.goals.size)
        assertEquals(1, restoredAcc.cust.first().entries.size)
    }

    @Test
    fun mergeCloudAndLocalCombinesDistinctRecordsAndPreservesLocalSecurityAndAttachments() {
        val localAtt = AttachmentModel(id = "att_local", name = "inv.jpg", mime = "image/jpeg", data = "")
        val local = NaqdiAppState(
            cur = "acc_shared",
            pin = "local_hashed_pin",
            biometricLockEnabled = true,
            accounts = listOf(
                AccountModel(
                    id = "acc_shared",
                    name = "الحساب المشترك",
                    tx = listOf(
                        TransactionModel(id = "tx_same", amount = 100.0, createdAtMs = 1000L, attachments = listOf(localAtt)),
                        TransactionModel(id = "tx_local_only", amount = 50.0, createdAtMs = 1500L)
                    )
                ),
                AccountModel(id = "acc_local", name = "كاش محلي")
            ),
            mt = MoneyTrackerState(
                accounts = listOf(MtAccount(id = "mt_1", bankId = "BANQUE_MISR", name = "BM")),
                tx = listOf(MtTransaction(id = "mtx_1", mtAccId = "mt_1", amount = 200.0))
            )
        )

        val cloud = NaqdiAppState(
            cur = "acc_cloud",
            pin = "",
            biometricLockEnabled = false,
            accounts = listOf(
                AccountModel(
                    id = "acc_shared",
                    name = "الحساب المشترك",
                    tx = listOf(
                        TransactionModel(id = "tx_same", amount = 120.0, createdAtMs = 2000L, attachments = emptyList()),
                        TransactionModel(id = "tx_cloud_only", amount = 300.0, createdAtMs = 2500L)
                    )
                ),
                AccountModel(id = "acc_cloud", name = "حساب السحابة")
            ),
            mt = MoneyTrackerState(
                accounts = listOf(MtAccount(id = "mt_2", bankId = "VF_CASH", name = "VF")),
                tx = listOf(MtTransaction(id = "mtx_2", mtAccId = "mt_2", amount = 400.0))
            )
        )

        val merged = FirestoreSyncMapper.mergeCloudAndLocal(local, cloud)

        assertEquals("local_hashed_pin", merged.pin)
        assertTrue(merged.biometricLockEnabled)
        assertEquals(3, merged.accounts.size)

        val sharedAcc = merged.accounts.first { it.id == "acc_shared" }
        assertEquals(3, sharedAcc.tx.size)
        val mergedSameTx = sharedAcc.tx.first { it.id == "tx_same" }
        assertEquals(120.0, mergedSameTx.amount, 0.0001)
        assertEquals(1, mergedSameTx.attachments.size)
        assertEquals("att_local", mergedSameTx.attachments.first().id)

        assertEquals(2, merged.mt.accounts.size)
        assertEquals(2, merged.mt.tx.size)
    }

    @Test
    fun firestoreErrorInfoSerializesToExpectedJsonSchema() {
        val info = FirestoreErrorInfo(
            error = "PERMISSION_DENIED: Missing or insufficient permissions.",
            operationType = OperationType.WRITE,
            path = "users/uid_1/accounts/acc_1",
            authInfo = FirestoreAuthInfo(
                userId = "uid_1",
                email = "test@example.com",
                emailVerified = true,
                isAnonymous = false,
                tenantId = null,
                providerInfo = listOf(FirestoreProviderInfo(providerId = "google.com", email = "test@example.com"))
            )
        )

        val json = JSONObject(info.toJsonString())
        assertEquals("write", json.getString("operationType"))
        assertEquals("users/uid_1/accounts/acc_1", json.getString("path"))
        assertTrue(json.getString("error").contains("PERMISSION_DENIED"))
        val authJson = json.getJSONObject("authInfo")
        assertEquals("uid_1", authJson.getString("userId"))
        assertEquals("test@example.com", authJson.getString("email"))
        assertEquals(true, authJson.getBoolean("emailVerified"))
        assertEquals(1, authJson.getJSONArray("providerInfo").length())
    }

    @Test
    fun bankDocsThemeModeAndDeleteSentinelRoundTripCleanly() {
        val customBank = SmsOriginValidator.BankRecord(
            id = "NBE",
            name = "البنك الأهلي المصري",
            builtIn = false,
            boundSenders = listOf("NBE", "AlAhly"),
            extraKeywords = SmsOriginValidator.ExtraKeywords(credit = listOf("عائد شهادة")),
            trusted = true,
            confirmedCount = 5,
            currency = "EGP",
            createdAt = 1_700_000_000_000L
        )
        val bMap = FirestoreSyncMapper.toBankMap("uid_1", customBank, 0, "TS", "TS")
        val restoredBank = FirestoreSyncMapper.bankFromMap("NBE", bMap)
        assertEquals("NBE", restoredBank.id)
        assertEquals(listOf("NBE", "AlAhly"), restoredBank.boundSenders)
        assertEquals(listOf("عائد شهادة"), restoredBank.extraKeywords.credit)
        assertTrue(restoredBank.trusted)

        // Verify deleteSentinel emits explicit deletion marker for nulled optional fields on updates
        val sentinel = "DELETE_FIELD_SENTINEL"
        val acc = AccountModel(id = "acc_1", name = "Cash", bankId = null, smsBalanceSnapshot = null)
        val updateMap = FirestoreSyncMapper.toAccountMap("uid_1", acc, 0, null, "TS", deleteSentinel = sentinel)
        assertEquals(sentinel, updateMap["bankId"])
        assertEquals(sentinel, updateMap["smsBalanceSnapshot"])
        assertEquals(sentinel, updateMap["deletedAt"])
    }
}
