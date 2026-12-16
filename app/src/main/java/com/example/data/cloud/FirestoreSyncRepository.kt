package com.example.data.cloud

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Immutable
import com.example.data.CategoryItem
import com.example.data.DashSectionConfig
import com.example.data.NaqdiAppState
import com.example.data.QuickTemplate
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Immutable
data class CloudSnapshotInfo(
    val id: String,
    val label: String,
    val accountCount: Int,
    val txCount: Int,
    val deviceName: String,
    val syncedAtMs: Long
)

@Immutable
data class CloudSummary(
    val exists: Boolean,
    val accountCount: Int = 0,
    val txCount: Int = 0,
    val lastSyncedAtMs: Long = 0L
)

private sealed interface BatchOp {
    data class Create(val ref: DocumentReference, val data: Map<String, Any>, val path: String) : BatchOp
    data class Update(val ref: DocumentReference, val data: Map<String, Any>, val path: String) : BatchOp
    data class Delete(val ref: DocumentReference, val path: String) : BatchOp
}

/**
 * Owner-isolated Firestore cloud sync repository adhering strictly to firestore.rules:
 * - Every list query explicitly filters by .whereEqualTo("ownerId", user.uid) (Pillar 8).
 * - Parent documents are committed before child subcollections (Master Gate Pillar 1).
 * - Existing documents use update() preserving immutable createdAt; new documents use set() with server timestamps.
 * - All operations route errors through FirebaseErrorHandler.handleFirestoreError(...).
 */
class FirestoreSyncRepository(private val appContext: Context) {

    private val syncMutex = Mutex()

    private fun requireDb(): FirebaseFirestore =
        FirebaseConfigLoader.getFirestore(appContext)
            ?: throw IllegalStateException("Firebase Firestore is not configured.")

    private fun getAuth(): FirebaseAuth? = FirebaseConfigLoader.getAuth(appContext)

    suspend fun runStartupConnectionTest() = withContext(Dispatchers.IO) {
        val db = FirebaseConfigLoader.getFirestore(appContext)
        FirebaseErrorHandler.testFirestoreConnection(db)
    }

    suspend fun inspectCloudSummary(user: CloudUserProfile): CloudSummary = withContext(Dispatchers.IO) {
        val db = requireDb()
        val auth = getAuth()
        val userPath = "users/${user.uid}"
        val profileSnap = try {
            db.collection("users").document(user.uid).get().awaitResult()
        } catch (e: Throwable) {
            FirebaseErrorHandler.handleFirestoreError(e, OperationType.GET, userPath, auth)
        }
        if (!profileSnap.exists()) {
            return@withContext CloudSummary(exists = false)
        }

        val lastSynced = (profileSnap.get("lastSyncedAt") as? Number)?.toLong() ?: 0L
        val accPath = "$userPath/accounts"
        val accDocs = listOwnedDocs(db.collection(accPath), user.uid, accPath, auth)
        var txCount = 0
        for (accDoc in accDocs) {
            val txPath = "$accPath/${accDoc.id}/transactions"
            val txs = listOwnedDocs(db.collection(txPath), user.uid, txPath, auth)
            txCount += txs.size
        }
        CloudSummary(
            exists = true,
            accountCount = accDocs.size,
            txCount = txCount,
            lastSyncedAtMs = lastSynced
        )
    }

    suspend fun pushStateToCloud(
        user: CloudUserProfile,
        state: NaqdiAppState,
        snapshotLabel: String = "Auto Sync"
    ): Long = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val db = requireDb()
            val auth = getAuth()
            val uid = user.uid
            val userRef = db.collection("users").document(uid)
            val userPath = "users/$uid"
            val nowMs = System.currentTimeMillis()
            val ts = FieldValue.serverTimestamp()

            // Wave 1: Commit parent user profile first (Master Gate Pillar 1)
            val profileSnap = try {
                userRef.get().awaitResult()
            } catch (e: Throwable) {
                FirebaseErrorHandler.handleFirestoreError(e, OperationType.GET, userPath, auth)
            }
            if (profileSnap.exists()) {
                val updateData = FirestoreSyncMapper.toUserProfileMap(
                    user = user,
                    state = state,
                    syncedAtMs = nowMs,
                    createdAtValue = null,
                    updatedAtValue = ts
                )
                updateData.remove("ownerId")
                try {
                    userRef.update(updateData).awaitResult()
                } catch (e: Throwable) {
                    FirebaseErrorHandler.handleFirestoreError(e, OperationType.UPDATE, userPath, auth)
                }
            } else {
                val createData = FirestoreSyncMapper.toUserProfileMap(
                    user = user,
                    state = state,
                    syncedAtMs = nowMs,
                    createdAtValue = ts,
                    updatedAtValue = ts
                )
                try {
                    userRef.set(createData).awaitResult()
                } catch (e: Throwable) {
                    FirebaseErrorHandler.handleFirestoreError(e, OperationType.CREATE, userPath, auth)
                }
            }

            // Wave 2: Direct children of /users/{uid}
            val wave2Ops = mutableListOf<BatchOp>()

            // Categories
            val catColPath = "$userPath/categories"
            val existingCatIds = listOwnedDocIds(userRef.collection("categories"), uid, catColPath, auth)
            val desiredCatIds = HashSet<String>()
            var catOrder = 0
            for (c in state.cats.expense) {
                val docId = FirestoreSyncMapper.categoryDocId("expense", catOrder, c.name)
                desiredCatIds.add(docId)
                val ref = userRef.collection("categories").document(docId)
                wave2Ops += buildUpsertOp(
                    ref = ref,
                    path = "$catColPath/$docId",
                    exists = docId in existingCatIds,
                    createMap = { FirestoreSyncMapper.toCategoryMap(uid, "expense", c, catOrder, ts, ts) },
                    updateMap = { FirestoreSyncMapper.toCategoryMap(uid, "expense", c, catOrder, null, ts).apply { remove("ownerId") } }
                )
                catOrder++
            }
            for (c in state.cats.income) {
                val docId = FirestoreSyncMapper.categoryDocId("income", catOrder, c.name)
                desiredCatIds.add(docId)
                val ref = userRef.collection("categories").document(docId)
                wave2Ops += buildUpsertOp(
                    ref = ref,
                    path = "$catColPath/$docId",
                    exists = docId in existingCatIds,
                    createMap = { FirestoreSyncMapper.toCategoryMap(uid, "income", c, catOrder, ts, ts) },
                    updateMap = { FirestoreSyncMapper.toCategoryMap(uid, "income", c, catOrder, null, ts).apply { remove("ownerId") } }
                )
                catOrder++
            }
            for (staleId in existingCatIds - desiredCatIds) {
                wave2Ops += BatchOp.Delete(userRef.collection("categories").document(staleId), "$catColPath/$staleId")
            }

            // Quick Templates
            val tplColPath = "$userPath/templates"
            val existingTplIds = listOwnedDocIds(userRef.collection("templates"), uid, tplColPath, auth)
            val desiredTplIds = HashSet<String>()
            state.tpl.forEachIndexed { idx, tpl ->
                val docId = FirestoreSyncMapper.sanitizeFirestoreId(tpl.id, "tpl_")
                desiredTplIds.add(docId)
                val ref = userRef.collection("templates").document(docId)
                wave2Ops += buildUpsertOp(
                    ref = ref,
                    path = "$tplColPath/$docId",
                    exists = docId in existingTplIds,
                    createMap = { FirestoreSyncMapper.toTemplateMap(uid, tpl, idx, ts, ts) },
                    updateMap = { FirestoreSyncMapper.toTemplateMap(uid, tpl, idx, null, ts).apply { remove("ownerId") } }
                )
            }
            for (staleId in existingTplIds - desiredTplIds) {
                wave2Ops += BatchOp.Delete(userRef.collection("templates").document(staleId), "$tplColPath/$staleId")
            }

            // Dashboard Sections
            val dashColPath = "$userPath/dashSections"
            val existingDashIds = listOwnedDocIds(userRef.collection("dashSections"), uid, dashColPath, auth)
            val desiredDashIds = HashSet<String>()
            state.dashConfig.forEachIndexed { idx, sec ->
                val docId = FirestoreSyncMapper.sanitizeFirestoreId(sec.id, "sec_")
                desiredDashIds.add(docId)
                val ref = userRef.collection("dashSections").document(docId)
                wave2Ops += buildUpsertOp(
                    ref = ref,
                    path = "$dashColPath/$docId",
                    exists = docId in existingDashIds,
                    createMap = { FirestoreSyncMapper.toDashSectionMap(uid, sec, idx, ts, ts) },
                    updateMap = { FirestoreSyncMapper.toDashSectionMap(uid, sec, idx, null, ts).apply { remove("ownerId") } }
                )
            }
            for (staleId in existingDashIds - desiredDashIds) {
                wave2Ops += BatchOp.Delete(userRef.collection("dashSections").document(staleId), "$dashColPath/$staleId")
            }

            // Banks Registry (custom banks, bound senders, learned keywords)
            val bankColPath = "$userPath/banks"
            val existingBankIds = listOwnedDocIds(userRef.collection("banks"), uid, bankColPath, auth)
            val desiredBankIds = HashSet<String>()
            state.banks.take(100).forEachIndexed { idx, bank ->
                val docId = FirestoreSyncMapper.sanitizeFirestoreId(bank.id, "bank_")
                desiredBankIds.add(docId)
                val ref = userRef.collection("banks").document(docId)
                wave2Ops += buildUpsertOp(
                    ref = ref,
                    path = "$bankColPath/$docId",
                    exists = docId in existingBankIds,
                    createMap = { FirestoreSyncMapper.toBankMap(uid, bank, idx, ts, ts) },
                    updateMap = { FirestoreSyncMapper.toBankMap(uid, bank, idx, null, ts).apply { remove("ownerId") } }
                )
            }
            for (staleId in existingBankIds - desiredBankIds) {
                wave2Ops += BatchOp.Delete(userRef.collection("banks").document(staleId), "$bankColPath/$staleId")
            }

            // Accounts headers
            val accColPath = "$userPath/accounts"
            val existingAccIds = listOwnedDocIds(userRef.collection("accounts"), uid, accColPath, auth)
            val desiredAccIds = HashSet<String>()
            val accountIdMap = LinkedHashMap<String, String>()
            state.accounts.forEachIndexed { idx, acc ->
                val docId = FirestoreSyncMapper.sanitizeFirestoreId(acc.id, "acc_")
                desiredAccIds.add(docId)
                accountIdMap[acc.id] = docId
                val ref = userRef.collection("accounts").document(docId)
                wave2Ops += buildUpsertOp(
                    ref = ref,
                    path = "$accColPath/$docId",
                    exists = docId in existingAccIds,
                    createMap = { FirestoreSyncMapper.toAccountMap(uid, acc, idx, ts, ts) },
                    updateMap = { FirestoreSyncMapper.toAccountMap(uid, acc, idx, null, ts, FieldValue.delete()).apply { remove("ownerId") } }
                )
            }

            // MoneyTracker Accounts
            val mtAccColPath = "$userPath/mtAccounts"
            val existingMtAccIds = listOwnedDocIds(userRef.collection("mtAccounts"), uid, mtAccColPath, auth)
            val desiredMtAccIds = HashSet<String>()
            state.mt.accounts.forEachIndexed { idx, ma ->
                val docId = FirestoreSyncMapper.sanitizeFirestoreId(ma.id, "mt_")
                desiredMtAccIds.add(docId)
                val ref = userRef.collection("mtAccounts").document(docId)
                wave2Ops += buildUpsertOp(
                    ref = ref,
                    path = "$mtAccColPath/$docId",
                    exists = docId in existingMtAccIds,
                    createMap = { FirestoreSyncMapper.toMtAccountMap(uid, ma, idx, ts, ts) },
                    updateMap = { FirestoreSyncMapper.toMtAccountMap(uid, ma, idx, null, ts, FieldValue.delete()).apply { remove("ownerId") } }
                )
            }
            for (staleId in existingMtAccIds - desiredMtAccIds) {
                wave2Ops += BatchOp.Delete(userRef.collection("mtAccounts").document(staleId), "$mtAccColPath/$staleId")
            }

            // MoneyTracker Transactions
            val mtTxColPath = "$userPath/mtTransactions"
            val existingMtTxIds = listOwnedDocIds(userRef.collection("mtTransactions"), uid, mtTxColPath, auth)
            val desiredMtTxIds = HashSet<String>()
            state.mt.tx.forEachIndexed { idx, mtx ->
                val docId = FirestoreSyncMapper.sanitizeFirestoreId(mtx.id, "mtx_")
                desiredMtTxIds.add(docId)
                val ref = userRef.collection("mtTransactions").document(docId)
                wave2Ops += buildUpsertOp(
                    ref = ref,
                    path = "$mtTxColPath/$docId",
                    exists = docId in existingMtTxIds,
                    createMap = { FirestoreSyncMapper.toMtTransactionMap(uid, mtx, idx, ts, ts) },
                    updateMap = { FirestoreSyncMapper.toMtTransactionMap(uid, mtx, idx, null, ts, FieldValue.delete()).apply { remove("ownerId") } }
                )
            }
            for (staleId in existingMtTxIds - desiredMtTxIds) {
                wave2Ops += BatchOp.Delete(userRef.collection("mtTransactions").document(staleId), "$mtTxColPath/$staleId")
            }

            // Keep only a single 'latest' cloud sync record (prune any older checkpoints)
            val snapColPath = "$userPath/cloudSnapshots"
            val existingSnaps = listOwnedDocs(userRef.collection("cloudSnapshots"), uid, snapColPath, auth)
            val latestSnapId = "latest"
            val hasLatestSnap = existingSnaps.any { it.id == latestSnapId }
            val deviceLabel = "${Build.MANUFACTURER.orEmpty()} ${Build.MODEL.orEmpty()}".trim().ifEmpty { "Android" }
            val activeAccountCount = state.accounts.count { !it.deleted }
            val totalTxs = state.accounts.sumOf { it.tx.size }
            wave2Ops += buildUpsertOp(
                ref = userRef.collection("cloudSnapshots").document(latestSnapId),
                path = "$snapColPath/$latestSnapId",
                exists = hasLatestSnap,
                createMap = {
                    FirestoreSyncMapper.toCloudSnapshotMap(
                        ownerId = uid,
                        label = snapshotLabel,
                        accountCount = activeAccountCount,
                        txCount = totalTxs,
                        deviceName = deviceLabel,
                        syncedAtMs = nowMs,
                        createdAtValue = ts,
                        updatedAtValue = ts
                    )
                },
                updateMap = {
                    FirestoreSyncMapper.toCloudSnapshotMap(
                        ownerId = uid,
                        label = snapshotLabel,
                        accountCount = activeAccountCount,
                        txCount = totalTxs,
                        deviceName = deviceLabel,
                        syncedAtMs = nowMs,
                        createdAtValue = null,
                        updatedAtValue = ts
                    ).apply { remove("ownerId") }
                }
            )
            for (oldSnap in existingSnaps) {
                if (oldSnap.id != latestSnapId) {
                    wave2Ops += BatchOp.Delete(oldSnap.reference, "$snapColPath/${oldSnap.id}")
                }
            }

            commitBatches(db, wave2Ops, auth)

            // Wave 3: Children of each account (transactions, recurringRules, debts, goals, customers, autoAdjustments)
            val wave3Ops = mutableListOf<BatchOp>()
            val wave4Ops = mutableListOf<BatchOp>()

            for (acc in state.accounts) {
                val accDocId = accountIdMap[acc.id] ?: continue
                val accRef = userRef.collection("accounts").document(accDocId)
                val accPath = "$accColPath/$accDocId"

                // Transactions
                val txPath = "$accPath/transactions"
                val existingTxIds = listOwnedDocIds(accRef.collection("transactions"), uid, txPath, auth)
                val desiredTxIds = HashSet<String>()
                acc.tx.forEachIndexed { idx, tx ->
                    val txDocId = FirestoreSyncMapper.sanitizeFirestoreId(tx.id, "tx_")
                    desiredTxIds.add(txDocId)
                    wave3Ops += buildUpsertOp(
                        ref = accRef.collection("transactions").document(txDocId),
                        path = "$txPath/$txDocId",
                        exists = txDocId in existingTxIds,
                        createMap = { FirestoreSyncMapper.toTransactionMap(uid, accDocId, tx, idx, ts, ts) },
                        updateMap = {
                            FirestoreSyncMapper.toTransactionMap(uid, accDocId, tx, idx, null, ts, FieldValue.delete()).apply {
                                remove("ownerId")
                                remove("accountId")
                            }
                        }
                    )
                }
                for (staleId in existingTxIds - desiredTxIds) {
                    wave3Ops += BatchOp.Delete(accRef.collection("transactions").document(staleId), "$txPath/$staleId")
                }

                // Recurring Rules
                val recPath = "$accPath/recurringRules"
                val existingRecIds = listOwnedDocIds(accRef.collection("recurringRules"), uid, recPath, auth)
                val desiredRecIds = HashSet<String>()
                acc.rec.forEachIndexed { idx, r ->
                    val rId = FirestoreSyncMapper.sanitizeFirestoreId(r.id, "rec_")
                    desiredRecIds.add(rId)
                    wave3Ops += buildUpsertOp(
                        ref = accRef.collection("recurringRules").document(rId),
                        path = "$recPath/$rId",
                        exists = rId in existingRecIds,
                        createMap = { FirestoreSyncMapper.toRecurringRuleMap(uid, accDocId, r, idx, ts, ts) },
                        updateMap = {
                            FirestoreSyncMapper.toRecurringRuleMap(uid, accDocId, r, idx, null, ts).apply {
                                remove("ownerId")
                                remove("accountId")
                            }
                        }
                    )
                }
                for (staleId in existingRecIds - desiredRecIds) {
                    wave3Ops += BatchOp.Delete(accRef.collection("recurringRules").document(staleId), "$recPath/$staleId")
                }

                // Debts
                val debtPath = "$accPath/debts"
                val existingDebtIds = listOwnedDocIds(accRef.collection("debts"), uid, debtPath, auth)
                val desiredDebtIds = HashSet<String>()
                acc.debts.forEachIndexed { idx, d ->
                    val dId = FirestoreSyncMapper.sanitizeFirestoreId(d.id, "d_")
                    desiredDebtIds.add(dId)
                    wave3Ops += buildUpsertOp(
                        ref = accRef.collection("debts").document(dId),
                        path = "$debtPath/$dId",
                        exists = dId in existingDebtIds,
                        createMap = { FirestoreSyncMapper.toDebtMap(uid, accDocId, d, idx, ts, ts) },
                        updateMap = {
                            FirestoreSyncMapper.toDebtMap(uid, accDocId, d, idx, null, ts).apply {
                                remove("ownerId")
                                remove("accountId")
                            }
                        }
                    )
                }
                for (staleId in existingDebtIds - desiredDebtIds) {
                    wave3Ops += BatchOp.Delete(accRef.collection("debts").document(staleId), "$debtPath/$staleId")
                }

                // Savings Goals
                val goalPath = "$accPath/goals"
                val existingGoalIds = listOwnedDocIds(accRef.collection("goals"), uid, goalPath, auth)
                val desiredGoalIds = HashSet<String>()
                acc.goals.forEachIndexed { idx, g ->
                    val gId = FirestoreSyncMapper.sanitizeFirestoreId(g.id, "g_")
                    desiredGoalIds.add(gId)
                    wave3Ops += buildUpsertOp(
                        ref = accRef.collection("goals").document(gId),
                        path = "$goalPath/$gId",
                        exists = gId in existingGoalIds,
                        createMap = { FirestoreSyncMapper.toGoalMap(uid, accDocId, g, idx, ts, ts) },
                        updateMap = {
                            FirestoreSyncMapper.toGoalMap(uid, accDocId, g, idx, null, ts).apply {
                                remove("ownerId")
                                remove("accountId")
                            }
                        }
                    )
                }
                for (staleId in existingGoalIds - desiredGoalIds) {
                    wave3Ops += BatchOp.Delete(accRef.collection("goals").document(staleId), "$goalPath/$staleId")
                }

                // Auto Adjustments
                val adjPath = "$accPath/autoAdjustments"
                val existingAdjIds = listOwnedDocIds(accRef.collection("autoAdjustments"), uid, adjPath, auth)
                val desiredAdjIds = HashSet<String>()
                acc.autoAdjustments.forEachIndexed { idx, adj ->
                    val aId = FirestoreSyncMapper.sanitizeFirestoreId(adj.id, "adj_")
                    desiredAdjIds.add(aId)
                    wave3Ops += buildUpsertOp(
                        ref = accRef.collection("autoAdjustments").document(aId),
                        path = "$adjPath/$aId",
                        exists = aId in existingAdjIds,
                        createMap = { FirestoreSyncMapper.toAutoAdjustmentMap(uid, accDocId, adj, idx, ts, ts) },
                        updateMap = {
                            FirestoreSyncMapper.toAutoAdjustmentMap(uid, accDocId, adj, idx, null, ts).apply {
                                remove("ownerId")
                                remove("accountId")
                            }
                        }
                    )
                }
                for (staleId in existingAdjIds - desiredAdjIds) {
                    wave3Ops += BatchOp.Delete(accRef.collection("autoAdjustments").document(staleId), "$adjPath/$staleId")
                }

                // Customers (Wave 3) and Customer Entries (Wave 4)
                val custPath = "$accPath/customers"
                val existingCustIds = listOwnedDocIds(accRef.collection("customers"), uid, custPath, auth)
                val desiredCustIds = HashSet<String>()
                acc.cust.forEachIndexed { cIdx, c ->
                    val cId = FirestoreSyncMapper.sanitizeFirestoreId(c.id, "c_")
                    desiredCustIds.add(cId)
                    val custRef = accRef.collection("customers").document(cId)
                    wave3Ops += buildUpsertOp(
                        ref = custRef,
                        path = "$custPath/$cId",
                        exists = cId in existingCustIds,
                        createMap = { FirestoreSyncMapper.toCustomerMap(uid, accDocId, c, cIdx, ts, ts) },
                        updateMap = {
                            FirestoreSyncMapper.toCustomerMap(uid, accDocId, c, cIdx, null, ts).apply {
                                remove("ownerId")
                                remove("accountId")
                            }
                        }
                    )

                    val entryPath = "$custPath/$cId/entries"
                    val existingEntryIds = if (cId in existingCustIds) {
                        listOwnedDocIds(custRef.collection("entries"), uid, entryPath, auth)
                    } else emptySet()
                    val desiredEntryIds = HashSet<String>()
                    c.entries.forEachIndexed { eIdx, e ->
                        val eId = FirestoreSyncMapper.sanitizeFirestoreId(e.id, "ce_")
                        desiredEntryIds.add(eId)
                        wave4Ops += buildUpsertOp(
                            ref = custRef.collection("entries").document(eId),
                            path = "$entryPath/$eId",
                            exists = eId in existingEntryIds,
                            createMap = { FirestoreSyncMapper.toCustomerEntryMap(uid, accDocId, cId, e, eIdx, ts, ts) },
                            updateMap = {
                                FirestoreSyncMapper.toCustomerEntryMap(uid, accDocId, cId, e, eIdx, null, ts).apply {
                                    remove("ownerId")
                                    remove("accountId")
                                    remove("customerId")
                                }
                            }
                        )
                    }
                    for (staleEId in existingEntryIds - desiredEntryIds) {
                        wave4Ops += BatchOp.Delete(custRef.collection("entries").document(staleEId), "$entryPath/$staleEId")
                    }
                }
                for (staleCustId in existingCustIds - desiredCustIds) {
                    val staleCustRef = accRef.collection("customers").document(staleCustId)
                    val staleEntries = listOwnedDocIds(staleCustRef.collection("entries"), uid, "$custPath/$staleCustId/entries", auth)
                    for (se in staleEntries) {
                        wave3Ops += BatchOp.Delete(staleCustRef.collection("entries").document(se), "$custPath/$staleCustId/entries/$se")
                    }
                    wave3Ops += BatchOp.Delete(staleCustRef, "$custPath/$staleCustId")
                }
            }

            // Delete permanently removed accounts and their subcollections
            val staleAccDeleteOps = mutableListOf<BatchOp>()
            for (staleAccId in existingAccIds - desiredAccIds) {
                val staleRef = userRef.collection("accounts").document(staleAccId)
                val stalePath = "$accColPath/$staleAccId"
                for (sub in listOf("transactions", "recurringRules", "debts", "goals", "autoAdjustments")) {
                    val ids = listOwnedDocIds(staleRef.collection(sub), uid, "$stalePath/$sub", auth)
                    for (id in ids) {
                        staleAccDeleteOps += BatchOp.Delete(staleRef.collection(sub).document(id), "$stalePath/$sub/$id")
                    }
                }
                val staleCusts = listOwnedDocIds(staleRef.collection("customers"), uid, "$stalePath/customers", auth)
                for (cid in staleCusts) {
                    val cRef = staleRef.collection("customers").document(cid)
                    val eIds = listOwnedDocIds(cRef.collection("entries"), uid, "$stalePath/customers/$cid/entries", auth)
                    for (eid in eIds) {
                        staleAccDeleteOps += BatchOp.Delete(cRef.collection("entries").document(eid), "$stalePath/customers/$cid/entries/$eid")
                    }
                    staleAccDeleteOps += BatchOp.Delete(cRef, "$stalePath/customers/$cid")
                }
                staleAccDeleteOps += BatchOp.Delete(staleRef, stalePath)
            }

            commitBatches(db, wave3Ops, auth)
            commitBatches(db, wave4Ops, auth)
            commitBatches(db, staleAccDeleteOps, auth)

            nowMs
        }
    }

    suspend fun pullStateFromCloud(user: CloudUserProfile): NaqdiAppState? = withContext(Dispatchers.IO) {
        val db = requireDb()
        val auth = getAuth()
        val uid = user.uid
        val userRef = db.collection("users").document(uid)
        val userPath = "users/$uid"

        val profileSnap = try {
            userRef.get().awaitResult()
        } catch (e: Throwable) {
            FirebaseErrorHandler.handleFirestoreError(e, OperationType.GET, userPath, auth)
        }
        if (!profileSnap.exists()) return@withContext null
        val profileData = profileSnap.data ?: emptyMap()

        // Categories
        val catDocs = listOwnedDocs(userRef.collection("categories"), uid, "$userPath/categories", auth)
            .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
        val expenseCats = mutableListOf<CategoryItem>()
        val incomeCats = mutableListOf<CategoryItem>()
        for (doc in catDocs) {
            val kind = doc.getString("kind") ?: "expense"
            val item = CategoryItem(
                name = doc.getString("name") ?: "عام",
                color = doc.getString("color") ?: "#64748B"
            )
            if (kind == "income") incomeCats += item else expenseCats += item
        }

        // Templates
        val tplDocs = listOwnedDocs(userRef.collection("templates"), uid, "$userPath/templates", auth)
            .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
        val templates = tplDocs.map { doc ->
            QuickTemplate(
                id = doc.id,
                name = doc.getString("name").orEmpty(),
                cat = doc.getString("cat") ?: "عام",
                amount = (doc.get("amount") as? Number)?.toDouble() ?: 0.0,
                type = doc.getString("type") ?: "expense",
                accountId = doc.getString("accountId").orEmpty(),
                icon = doc.getString("icon").orEmpty()
            )
        }

        // Dashboard Sections
        val dashDocs = listOwnedDocs(userRef.collection("dashSections"), uid, "$userPath/dashSections", auth)
            .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
        val dashSections = dashDocs.map { doc ->
            DashSectionConfig(
                id = doc.id,
                label = doc.getString("label").orEmpty(),
                visible = doc.getBoolean("visible") ?: true
            )
        }

        // Accounts + all subcollections
        val accDocs = listOwnedDocs(userRef.collection("accounts"), uid, "$userPath/accounts", auth)
            .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
        val accounts = accDocs.map { accDoc ->
            val accRef = accDoc.reference
            val accPath = "$userPath/accounts/${accDoc.id}"

            val txs = listOwnedDocs(accRef.collection("transactions"), uid, "$accPath/transactions", auth)
                .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
                .map { FirestoreSyncMapper.transactionFromMap(it.id, it.data ?: emptyMap()) }

            val recs = listOwnedDocs(accRef.collection("recurringRules"), uid, "$accPath/recurringRules", auth)
                .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
                .map { FirestoreSyncMapper.recurringRuleFromMap(it.id, it.data ?: emptyMap()) }

            val debts = listOwnedDocs(accRef.collection("debts"), uid, "$accPath/debts", auth)
                .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
                .map { FirestoreSyncMapper.debtFromMap(it.id, it.data ?: emptyMap()) }

            val goals = listOwnedDocs(accRef.collection("goals"), uid, "$accPath/goals", auth)
                .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
                .map { FirestoreSyncMapper.goalFromMap(it.id, it.data ?: emptyMap()) }

            val adjs = listOwnedDocs(accRef.collection("autoAdjustments"), uid, "$accPath/autoAdjustments", auth)
                .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
                .map { FirestoreSyncMapper.autoAdjustmentFromMap(it.id, it.data ?: emptyMap()) }

            val custDocs = listOwnedDocs(accRef.collection("customers"), uid, "$accPath/customers", auth)
                .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
            val customers = custDocs.map { cDoc ->
                val entries = listOwnedDocs(cDoc.reference.collection("entries"), uid, "$accPath/customers/${cDoc.id}/entries", auth)
                    .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
                    .map { FirestoreSyncMapper.customerEntryFromMap(it.id, it.data ?: emptyMap()) }
                FirestoreSyncMapper.customerFromMap(cDoc.id, cDoc.data ?: emptyMap(), entries)
            }

            FirestoreSyncMapper.accountFromMap(
                id = accDoc.id,
                data = accDoc.data ?: emptyMap(),
                tx = txs,
                rec = recs,
                debts = debts,
                goals = goals,
                cust = customers,
                autoAdjustments = adjs
            )
        }

        // Banks Registry
        val bankDocs = try {
            listOwnedDocs(userRef.collection("banks"), uid, "$userPath/banks", auth)
                .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
        } catch (_: Exception) {
            emptyList()
        }
        val banks = bankDocs.map { FirestoreSyncMapper.bankFromMap(it.id, it.data ?: emptyMap()) }

        // MoneyTracker
        val mtAccounts = listOwnedDocs(userRef.collection("mtAccounts"), uid, "$userPath/mtAccounts", auth)
            .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
            .map { FirestoreSyncMapper.mtAccountFromMap(it.id, it.data ?: emptyMap()) }

        val mtTransactions = listOwnedDocs(userRef.collection("mtTransactions"), uid, "$userPath/mtTransactions", auth)
            .sortedBy { (it.get("sortOrder") as? Number)?.toInt() ?: 0 }
            .map { FirestoreSyncMapper.mtTransactionFromMap(it.id, it.data ?: emptyMap()) }

        FirestoreSyncMapper.assembleAppState(
            profile = profileData,
            expenseCats = expenseCats,
            incomeCats = incomeCats,
            templates = templates,
            dashSections = dashSections,
            accounts = accounts,
            mtAccounts = mtAccounts,
            mtTransactions = mtTransactions,
            banks = banks
        )
    }

    suspend fun listCloudSnapshots(user: CloudUserProfile): List<CloudSnapshotInfo> = withContext(Dispatchers.IO) {
        val db = requireDb()
        val auth = getAuth()
        val path = "users/${user.uid}/cloudSnapshots"
        val docs = listOwnedDocs(db.collection(path), user.uid, path, auth)
        docs.map { doc ->
            CloudSnapshotInfo(
                id = doc.id,
                label = doc.getString("label").orEmpty(),
                accountCount = (doc.get("accountCount") as? Number)?.toInt() ?: 0,
                txCount = (doc.get("txCount") as? Number)?.toInt() ?: 0,
                deviceName = doc.getString("deviceName").orEmpty(),
                syncedAtMs = (doc.get("syncedAtMs") as? Number)?.toLong() ?: 0L
            )
        }.sortedByDescending { it.syncedAtMs }
    }

    private suspend fun listOwnedDocs(
        col: CollectionReference,
        ownerId: String,
        path: String,
        auth: FirebaseAuth?
    ): List<DocumentSnapshot> {
        return try {
            col.whereEqualTo("ownerId", ownerId).get().awaitResult().documents
        } catch (e: Throwable) {
            FirebaseErrorHandler.handleFirestoreError(e, OperationType.LIST, path, auth)
        }
    }

    private suspend fun listOwnedDocIds(
        col: CollectionReference,
        ownerId: String,
        path: String,
        auth: FirebaseAuth?
    ): Set<String> = listOwnedDocs(col, ownerId, path, auth).mapTo(HashSet()) { it.id }

    private fun buildUpsertOp(
        ref: DocumentReference,
        path: String,
        exists: Boolean,
        createMap: () -> Map<String, Any>,
        updateMap: () -> Map<String, Any>
    ): BatchOp = if (exists) {
        BatchOp.Update(ref, updateMap(), path)
    } else {
        BatchOp.Create(ref, createMap(), path)
    }

    private fun parentDocKeyOf(path: String): String {
        val parts = path.split('/')
        return if (parts.size >= 4) parts.dropLast(2).joinToString("/") else path
    }

    private suspend fun commitBatches(
        db: FirebaseFirestore,
        ops: List<BatchOp>,
        auth: FirebaseAuth?
    ) {
        if (ops.isEmpty()) return
        // Firestore enforces both a 500-op WriteBatch limit and a 20 get()/exists() rule-evaluation limit per batch.
        // Partitioning by <= 350 ops AND <= 8 distinct parent documents (each parent check uses exists()+get() = 2 reads)
        // guarantees every batch stays safely within Firestore limits.
        val batches = mutableListOf<List<BatchOp>>()
        var currentChunk = mutableListOf<BatchOp>()
        var currentParents = HashSet<String>()

        for (op in ops) {
            val opPath = when (op) {
                is BatchOp.Create -> op.path
                is BatchOp.Update -> op.path
                is BatchOp.Delete -> op.path
            }
            val parentKey = parentDocKeyOf(opPath)
            val wouldExceedParents = parentKey !in currentParents && currentParents.size >= 8
            if (currentChunk.size >= 350 || wouldExceedParents) {
                if (currentChunk.isNotEmpty()) {
                    batches.add(currentChunk)
                    currentChunk = mutableListOf()
                    currentParents = HashSet()
                }
            }
            currentChunk.add(op)
            currentParents.add(parentKey)
        }
        if (currentChunk.isNotEmpty()) batches.add(currentChunk)

        for (chunk in batches) {
            val batch = db.batch()
            for (op in chunk) {
                when (op) {
                    is BatchOp.Create -> batch.set(op.ref, op.data)
                    is BatchOp.Update -> batch.update(op.ref, op.data)
                    is BatchOp.Delete -> batch.delete(op.ref)
                }
            }
            val representativePath = chunk.firstOrNull()?.let {
                when (it) {
                    is BatchOp.Create -> it.path
                    is BatchOp.Update -> it.path
                    is BatchOp.Delete -> it.path
                }
            }
            try {
                batch.commit().awaitResult()
            } catch (e: Throwable) {
                FirebaseErrorHandler.handleFirestoreError(e, OperationType.WRITE, representativePath, auth)
            }
        }
    }
}
