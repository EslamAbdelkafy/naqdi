package com.example

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Privacy-preserving local native storage for SMS financial automation.
 *
 * Strict Privacy & Data Minimization Rules:
 * 1. `pullPendingSmsEvents()` returns ONLY structured metadata JSON (`id`, `confidence`, `institutionId`,
 *    `canonicalSender`, `rawOriginatingAddress`, `senderTrusted`, `txType`, `transferDir`, `amount`,
 *    `feeAmount`, `postBalanceSnapshot`, `maskedIdentifier`, `referenceNumber`, `counterparty`,
 *    `txDateIso`, `effectiveSmsTimestamp`, `fingerprint`, `reason`, `summaryNoteAr`, `kind`,
 *    `arithmeticStatus`, `candidateBankId`, `candidateBankName`, `candidateAccountId`, `reviewPromptAr`).
 *    It NEVER includes raw SMS text (`rawBody`), so JavaScript `localStorage` and JSON backups never
 *    contain raw SMS bodies.
 * 2. Raw SMS text for `NEEDS_USER_REVIEW` events is stored ONLY in native private storage
 *    (`File(filesDir, "sms_raw_vault.json")`) and is fetched on-demand via `getPendingSmsRawBody(eventId)`
 *    only when the user opens that specific review item, then purged immediately upon approval or dismissal
 *    (`ackAndPurgeSmsEvent(eventId)`).
 * 3. Maintains a 500-entry rolling SHA-256 fingerprint buffer (`sms_seen_fingerprints.json`) to prevent
 *    duplicate ingestion of multi-part or repeated SMS notifications.
 * 4. Stores the data-driven bank registry, linked account last-4 records, and rejected sender bindings in
 *    `sms_bank_registry.json` (excluded from Android cloud backup) so background `RECEIVE_SMS` works
 *    even when the app is closed.
 */
object SmsLocalStore {

    private const val PREFS_NAME = "hesabaty_sms_prefs"
    private const val KEY_MASTER_ENABLED = "sms_master_enabled"
    private const val KEY_DISCLOSURE_ACCEPTED = "sms_disclosure_accepted"
    private const val KEY_APPROVED_SENDERS_JSON = "sms_approved_senders_json"
    private const val KEY_REJECTED_SENDERS_JSON = "sms_rejected_senders_json"
    private const val KEY_BIOMETRIC_ENABLED = "biometric_lock_enabled"
    private const val KEY_BIOMETRIC_TIMEOUT_SEC = "biometric_lock_timeout_sec"
    private const val KEY_PIN_ENABLED = "pin_lock_enabled"
    private const val KEY_PIN_FAILED_ATTEMPTS = "pin_failed_attempts"
    private const val KEY_PIN_LOCKOUT_UNTIL_MS = "pin_lockout_until_ms"

    private const val QUEUE_FILE_NAME = "sms_pending_queue.json"
    private const val RAW_VAULT_FILE_NAME = "sms_raw_vault.json"
    private const val FINGERPRINTS_FILE_NAME = "sms_seen_fingerprints.json"
    private const val DISMISSED_FILE_NAME = "sms_dismissed_patterns.json"
    private const val REGISTRY_FILE_NAME = "sms_bank_registry.json"
    private const val MAX_FINGERPRINTS = 500
    private const val MAX_DISMISSED_FINGERPRINTS = 500
    private const val MAX_DISMISSED_PATTERNS = 500

    private val lock = Any()

    fun isMasterEnabled(ctx: Context): Boolean {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_MASTER_ENABLED, false)
    }

    fun setMasterEnabled(ctx: Context, enabled: Boolean, disclosureAccepted: Boolean = true) {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            putBoolean(KEY_MASTER_ENABLED, enabled)
            if (disclosureAccepted) putBoolean(KEY_DISCLOSURE_ACCEPTED, true)
            apply()
        }
    }

    fun isDisclosureAccepted(ctx: Context): Boolean {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_DISCLOSURE_ACCEPTED, false)
    }

    fun isBiometricEnabled(ctx: Context): Boolean {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_BIOMETRIC_ENABLED, false)
    }

    fun setBiometricEnabled(ctx: Context, enabled: Boolean) {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply()
    }

    fun getBiometricTimeoutSec(ctx: Context): Int {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_BIOMETRIC_TIMEOUT_SEC, 30).coerceIn(0, 3600)
    }

    fun setBiometricTimeoutSec(ctx: Context, seconds: Int) {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_BIOMETRIC_TIMEOUT_SEC, seconds.coerceIn(0, 3600)).apply()
    }

    fun isPinEnabled(ctx: Context): Boolean {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_PIN_ENABLED, false)
    }

    fun setPinEnabled(ctx: Context, enabled: Boolean) {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_PIN_ENABLED, enabled).apply()
    }

    fun isAnyLockEnabled(ctx: Context): Boolean =
        isBiometricEnabled(ctx) || isPinEnabled(ctx)

    fun getPinFailedAttempts(ctx: Context): Int {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_PIN_FAILED_ATTEMPTS, 0).coerceAtLeast(0)
    }

    fun getPinLockoutUntilMs(ctx: Context): Long {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_PIN_LOCKOUT_UNTIL_MS, 0L).coerceAtLeast(0L)
    }

    fun recordPinFailure(ctx: Context, nowMs: Long = System.currentTimeMillis()): Pair<Int, Long> {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val attempts = prefs.getInt(KEY_PIN_FAILED_ATTEMPTS, 0).coerceAtLeast(0) + 1
        val cooldownMs = when {
            attempts >= 10 -> 5L * 60_000L // 5 minutes
            attempts >= 8 -> 2L * 60_000L  // 2 minutes
            attempts >= 5 -> 30_000L       // 30 seconds
            else -> 0L
        }
        val lockoutUntil = if (cooldownMs > 0L) nowMs + cooldownMs else 0L
        prefs.edit()
            .putInt(KEY_PIN_FAILED_ATTEMPTS, attempts)
            .putLong(KEY_PIN_LOCKOUT_UNTIL_MS, lockoutUntil)
            .apply()
        return attempts to lockoutUntil
    }

    fun resetPinFailures(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(KEY_PIN_FAILED_ATTEMPTS, 0)
            .putLong(KEY_PIN_LOCKOUT_UNTIL_MS, 0L)
            .apply()
    }

    fun getApprovedSenderBindings(ctx: Context): Map<String, String> {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_APPROVED_SENDERS_JSON, "{}") ?: "{}"
        return try {
            val obj = JSONObject(raw)
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (k.isNotBlank() && v.isNotBlank()) {
                    map[k] = v
                }
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /**
     * Approves an SMS originating address for any built-in or user-added bank ID.
     */
    fun approveSenderOrigin(ctx: Context, rawOrigin: String, institutionId: String): Boolean {
        val cleanOrigin = rawOrigin.trim().take(40)
        val cleanBankId = SmsOriginValidator.sanitizeBankId(institutionId)
        if (cleanOrigin.isEmpty() || cleanBankId.isEmpty() || SmsOriginValidator.isPersonalSubscriberNumber(cleanOrigin)) {
            return false
        }
        synchronized(lock) {
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = JSONObject(prefs.getString(KEY_APPROVED_SENDERS_JSON, "{}") ?: "{}")
            current.put(cleanOrigin, cleanBankId)
            current.put(SmsOriginValidator.normalizeSenderKey(cleanOrigin), cleanBankId)
            prefs.edit().putString(KEY_APPROVED_SENDERS_JSON, current.toString()).apply()

            // Also update boundSenders in sms_bank_registry.json if present
            val regObj = readRegistryLocked(ctx)
            val banksArr = regObj.optJSONArray("banks")
            if (banksArr != null) {
                var updated = false
                for (i in 0 until banksArr.length()) {
                    val bObj = banksArr.optJSONObject(i) ?: continue
                    if (SmsOriginValidator.sanitizeBankId(bObj.optString("id")) == cleanBankId) {
                        val sendersArr = bObj.optJSONArray("boundSenders") ?: JSONArray()
                        var exists = false
                        for (j in 0 until sendersArr.length()) {
                            if (sendersArr.optString(j) == cleanOrigin) {
                                exists = true
                                break
                            }
                        }
                        if (!exists) {
                            sendersArr.put(cleanOrigin)
                            bObj.put("boundSenders", sendersArr)
                            updated = true
                        }
                    }
                }
                if (updated) {
                    writeRegistryLocked(ctx, regObj)
                }
            }
        }
        return true
    }

    /**
     * Records a permanent user rejection of a sender binding to an accountId or bankId so the app
     * never prompts again for that sender + account/bank combination.
     */
    fun rejectSenderBinding(ctx: Context, rawOrigin: String, targetId: String): Boolean {
        val cleanOrigin = rawOrigin.trim().take(40)
        val cleanTarget = targetId.trim().take(60)
        if (cleanOrigin.isEmpty() || cleanTarget.isEmpty()) return false
        val normOrigin = SmsOriginValidator.normalizeSenderKey(cleanOrigin)
        synchronized(lock) {
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val arr = try {
                JSONArray(prefs.getString(KEY_REJECTED_SENDERS_JSON, "[]") ?: "[]")
            } catch (_: Exception) {
                JSONArray()
            }
            val set = linkedSetOf<String>()
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) set.add(s)
            }
            set.add("$cleanOrigin|$cleanTarget")
            if (normOrigin.isNotEmpty()) {
                set.add("$normOrigin|$cleanTarget")
            }
            val nextArr = JSONArray()
            set.forEach { nextArr.put(it) }
            prefs.edit().putString(KEY_REJECTED_SENDERS_JSON, nextArr.toString()).apply()
        }
        return true
    }

    fun getRejectedSenderBindings(ctx: Context): Set<String> {
        synchronized(lock) {
            val result = linkedSetOf<String>()
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            try {
                val arr = JSONArray(prefs.getString(KEY_REJECTED_SENDERS_JSON, "[]") ?: "[]")
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) result.add(s)
                }
            } catch (_: Exception) {
            }
            val regObj = readRegistryLocked(ctx)
            val regArr = regObj.optJSONArray("rejectedSenderBindings")
            if (regArr != null) {
                for (i in 0 until regArr.length()) {
                    val s = regArr.optString(i, "").trim()
                    if (s.isNotEmpty()) result.add(s)
                }
            }
            return result
        }
    }

    /**
     * Synchronizes the data-driven bank registry, linked accounts (with last4 & lastKnownBalance),
     * and rejected sender bindings from JS into native storage (`sms_bank_registry.json`).
     */
    fun syncBankRegistryJson(ctx: Context, rawRegistryJson: String): Boolean {
        if (rawRegistryJson.isBlank()) return false
        return try {
            val incoming = JSONObject(rawRegistryJson)
            synchronized(lock) {
                val sanitizedRoot = JSONObject()
                val rawBanks = incoming.optJSONArray("banks") ?: JSONArray()
                val parsedBanks = mutableListOf<SmsOriginValidator.BankRecord>()

                for (i in 0 until minOf(rawBanks.length(), 100)) {
                    val b = rawBanks.optJSONObject(i) ?: continue
                    val id = SmsOriginValidator.sanitizeBankId(b.optString("id", ""))
                    val name = SmsOriginValidator.sanitizeBankName(b.optString("name", ""))
                    if (id.isEmpty() || name.isEmpty()) continue
                    val builtIn = b.optBoolean("builtIn", SmsOriginValidator.Institution.fromId(id) != null)
                    val senders = mutableListOf<String>()
                    val sArr = b.optJSONArray("boundSenders")
                    if (sArr != null) {
                        for (j in 0 until sArr.length()) {
                            if (senders.size >= 20) break
                            val s = sArr.optString(j, "").trim().take(40)
                            if (s.isNotEmpty() && !SmsOriginValidator.isPersonalSubscriberNumber(s) && !senders.contains(s)) {
                                senders.add(s)
                            }
                        }
                    }

                    val ekObj = b.optJSONObject("extraKeywords")
                    fun parseKwList(key: String): List<String> {
                        val arr = ekObj?.optJSONArray(key) ?: return emptyList()
                        val list = mutableListOf<String>()
                        for (j in 0 until arr.length()) {
                            if (list.size >= 20) break
                            val kw = SmsOriginValidator.sanitizeKeyword(arr.optString(j, ""))
                            if (kw.isNotEmpty() && !list.contains(kw)) {
                                list.add(kw)
                            }
                        }
                        return list
                    }

                    val confirmedCount = b.optInt("confirmedCount", if (builtIn) 5 else 0).coerceIn(0, 5)
                    val trusted = if (builtIn) true else (b.optBoolean("trusted", false) || confirmedCount >= 5)
                    val currency = b.optString("currency", "EGP").trim().uppercase().take(6).ifEmpty { "EGP" }
                    val createdAt = b.optLong("createdAt", 0L)

                    parsedBanks.add(
                        SmsOriginValidator.BankRecord(
                            id = id,
                            name = name,
                            builtIn = builtIn,
                            boundSenders = senders,
                            extraKeywords = SmsOriginValidator.ExtraKeywords(
                                credit = parseKwList("credit"),
                                debit = parseKwList("debit"),
                                transfer = parseKwList("transfer"),
                                payment = parseKwList("payment")
                            ),
                            trusted = trusted,
                            confirmedCount = confirmedCount,
                            currency = currency,
                            createdAt = createdAt
                        )
                    )
                }

                val mergedBanks = SmsOriginValidator.mergeWithBuiltInBanks(parsedBanks).take(100)
                val outBanks = JSONArray()
                val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val prevApproved = try {
                    JSONObject(prefs.getString(KEY_APPROVED_SENDERS_JSON, "{}") ?: "{}")
                } catch (_: Exception) {
                    JSONObject()
                }
                val trustedBankIds = mergedBanks.filter { it.trusted }.map { it.id }.toSet()
                val rebuiltApproved = JSONObject()
                // Preserve prior manual approvals ONLY for banks that still exist and are trusted
                val prevKeys = prevApproved.keys()
                while (prevKeys.hasNext()) {
                    val k = prevKeys.next()
                    val v = prevApproved.optString(k, "")
                    if (k.isNotBlank() && v in trustedBankIds) {
                        rebuiltApproved.put(k, v)
                    }
                }

                for (bank in mergedBanks) {
                    val bJson = JSONObject()
                    bJson.put("id", bank.id)
                    bJson.put("name", bank.name)
                    bJson.put("builtIn", bank.builtIn)
                    val bsArr = JSONArray()
                    bank.boundSenders.take(20).forEach { s ->
                        bsArr.put(s)
                        // Only promote senders of TRUSTED banks into approvedSenders so learning-mode banks are not bypassed
                        if (bank.trusted) {
                            rebuiltApproved.put(s, bank.id)
                            rebuiltApproved.put(SmsOriginValidator.normalizeSenderKey(s), bank.id)
                        }
                    }
                    bJson.put("boundSenders", bsArr)
                    val ekJson = JSONObject()
                    ekJson.put("credit", JSONArray(bank.extraKeywords.credit))
                    ekJson.put("debit", JSONArray(bank.extraKeywords.debit))
                    ekJson.put("transfer", JSONArray(bank.extraKeywords.transfer))
                    ekJson.put("payment", JSONArray(bank.extraKeywords.payment))
                    bJson.put("extraKeywords", ekJson)
                    bJson.put("trusted", bank.trusted)
                    bJson.put("confirmedCount", bank.confirmedCount)
                    bJson.put("currency", bank.currency)
                    bJson.put("createdAt", bank.createdAt)
                    outBanks.put(bJson)
                }
                prefs.edit().putString(KEY_APPROVED_SENDERS_JSON, rebuiltApproved.toString()).apply()
                sanitizedRoot.put("banks", outBanks)

                val outAccounts = JSONArray()
                val rawAccounts = incoming.optJSONArray("linkedAccounts") ?: JSONArray()
                for (i in 0 until minOf(rawAccounts.length(), 200)) {
                    val a = rawAccounts.optJSONObject(i) ?: continue
                    val accId = a.optString("accountId", "").trim().take(60)
                    val bankId = SmsOriginValidator.sanitizeBankId(a.optString("bankId", ""))
                    val rawDigits = a.optString("last4", "").filter { it.isDigit() }.takeLast(4)
                    val cleanLast4 = if (rawDigits.length == 4) rawDigits else ""
                    if (accId.isEmpty() || bankId.isEmpty()) continue
                    val aJson = JSONObject()
                        .put("accountId", accId)
                        .put("bankId", bankId)
                        .put("last4", cleanLast4)
                    if (a.has("lastKnownBalance") && !a.isNull("lastKnownBalance")) {
                        val bal = a.optDouble("lastKnownBalance", Double.NaN)
                        if (!bal.isNaN() && bal.isFinite()) {
                            aJson.put("lastKnownBalance", bal)
                        }
                    }
                    outAccounts.put(aJson)
                }
                sanitizedRoot.put("linkedAccounts", outAccounts)

                val outRejected = JSONArray()
                val rawRejected = incoming.optJSONArray("rejectedSenderBindings")
                if (rawRejected != null) {
                    for (i in 0 until minOf(rawRejected.length(), 500)) {
                        val r = rawRejected.optString(i, "").trim().take(120)
                        if (r.isNotEmpty()) outRejected.put(r)
                    }
                }
                sanitizedRoot.put("rejectedSenderBindings", outRejected)

                writeRegistryLocked(ctx, sanitizedRoot)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getBankRegistry(ctx: Context): List<SmsOriginValidator.BankRecord> {
        synchronized(lock) {
            val regObj = readRegistryLocked(ctx)
            val rawBanks = regObj.optJSONArray("banks")
            if (rawBanks == null || rawBanks.length() == 0) {
                return SmsOriginValidator.DEFAULT_BUILT_IN_BANKS
            }
            val list = mutableListOf<SmsOriginValidator.BankRecord>()
            for (i in 0 until rawBanks.length()) {
                val b = rawBanks.optJSONObject(i) ?: continue
                val id = SmsOriginValidator.sanitizeBankId(b.optString("id", ""))
                val name = SmsOriginValidator.sanitizeBankName(b.optString("name", ""))
                if (id.isEmpty() || name.isEmpty()) continue
                val builtIn = b.optBoolean("builtIn", SmsOriginValidator.Institution.fromId(id) != null)
                val senders = mutableListOf<String>()
                val sArr = b.optJSONArray("boundSenders")
                if (sArr != null) {
                    for (j in 0 until sArr.length()) {
                        val s = sArr.optString(j, "").trim()
                        if (s.isNotEmpty()) senders.add(s)
                    }
                }
                val ekObj = b.optJSONObject("extraKeywords")
                fun readKw(key: String): List<String> {
                    val arr = ekObj?.optJSONArray(key) ?: return emptyList()
                    val out = mutableListOf<String>()
                    for (j in 0 until arr.length()) {
                        val kw = SmsOriginValidator.sanitizeKeyword(arr.optString(j, ""))
                        if (kw.isNotEmpty()) out.add(kw)
                    }
                    return out
                }
                val confirmedCount = b.optInt("confirmedCount", if (builtIn) 5 else 0).coerceIn(0, 5)
                val trusted = if (builtIn) true else (b.optBoolean("trusted", false) || confirmedCount >= 5)
                list.add(
                    SmsOriginValidator.BankRecord(
                        id = id,
                        name = name,
                        builtIn = builtIn,
                        boundSenders = senders,
                        extraKeywords = SmsOriginValidator.ExtraKeywords(
                            credit = readKw("credit"),
                            debit = readKw("debit"),
                            transfer = readKw("transfer"),
                            payment = readKw("payment")
                        ),
                        trusted = trusted,
                        confirmedCount = confirmedCount,
                        currency = b.optString("currency", "EGP").ifEmpty { "EGP" },
                        createdAt = b.optLong("createdAt", 0L)
                    )
                )
            }
            return SmsOriginValidator.mergeWithBuiltInBanks(list)
        }
    }

    fun getLinkedAccounts(ctx: Context): List<SmsOriginValidator.LinkedAccountRecord> {
        synchronized(lock) {
            val regObj = readRegistryLocked(ctx)
            val arr = regObj.optJSONArray("linkedAccounts") ?: return emptyList()
            val list = mutableListOf<SmsOriginValidator.LinkedAccountRecord>()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val accId = a.optString("accountId", "").trim()
                val bankId = SmsOriginValidator.sanitizeBankId(a.optString("bankId", ""))
                val rawDigits = a.optString("last4", "").filter { it.isDigit() }.takeLast(4)
                val last4 = if (rawDigits.length == 4) rawDigits else ""
                if (accId.isEmpty() || bankId.isEmpty()) continue
                val bal = if (a.has("lastKnownBalance") && !a.isNull("lastKnownBalance")) {
                    val v = a.optDouble("lastKnownBalance", Double.NaN)
                    if (!v.isNaN() && v.isFinite()) v else null
                } else null
                list.add(
                    SmsOriginValidator.LinkedAccountRecord(
                        accountId = accId,
                        bankId = bankId,
                        last4 = last4,
                        lastKnownBalance = bal
                    )
                )
            }
            return list
        }
    }

    fun isDuplicateFingerprint(ctx: Context, fingerprint: String): Boolean {
        if (fingerprint.isBlank()) return false
        synchronized(lock) {
            val list = readFingerprintsLocked(ctx)
            return list.contains(fingerprint)
        }
    }

    fun recordDismissedSms(
        ctx: Context,
        fingerprint: String?,
        patternSignature: String?,
        senderOrigin: String? = null
    ) {
        val cleanFp = fingerprint?.trim().orEmpty()
        val cleanPat = patternSignature?.trim().orEmpty()
        if (cleanFp.isEmpty() && cleanPat.isEmpty()) return
        val senderKey = SmsOriginValidator.normalizeSenderKey(senderOrigin)
        synchronized(lock) {
            val obj = readDismissedLocked(ctx)
            if (cleanFp.isNotEmpty()) {
                val fps = mutableListOf(cleanFp)
                val existingFps = obj.optJSONArray("fingerprints")
                if (existingFps != null) {
                    for (i in 0 until existingFps.length()) {
                        val s = existingFps.optString(i, "").trim()
                        if (s.isNotEmpty() && s != cleanFp) fps.add(s)
                    }
                }
                val nextFps = JSONArray()
                fps.take(MAX_DISMISSED_FINGERPRINTS).forEach { nextFps.put(it) }
                obj.put("fingerprints", nextFps)
            }
            if (cleanPat.isNotEmpty()) {
                val patterns = mutableListOf(
                    JSONObject().apply {
                        put("hash", cleanPat)
                        put("senderKey", senderKey)
                        put("createdAt", System.currentTimeMillis())
                    }
                )
                val existingPats = obj.optJSONArray("patterns")
                if (existingPats != null) {
                    for (i in 0 until existingPats.length()) {
                        val item = existingPats.optJSONObject(i) ?: continue
                        val h = item.optString("hash", "").trim()
                        if (h.isNotEmpty() && h != cleanPat) patterns.add(item)
                    }
                }
                val nextPats = JSONArray()
                patterns.take(MAX_DISMISSED_PATTERNS).forEach { nextPats.put(it) }
                obj.put("patterns", nextPats)
            }
            writeDismissedLocked(ctx, obj)
        }
    }

    fun isDismissedSms(ctx: Context, fingerprint: String?, patternSignature: String?): Boolean {
        val cleanFp = fingerprint?.trim().orEmpty()
        val cleanPat = patternSignature?.trim().orEmpty()
        if (cleanFp.isEmpty() && cleanPat.isEmpty()) return false
        synchronized(lock) {
            return isDismissedSmsLocked(ctx, cleanFp, cleanPat)
        }
    }

    fun getDismissedPatternCount(ctx: Context): Int {
        synchronized(lock) {
            val obj = readDismissedLocked(ctx)
            val patCount = obj.optJSONArray("patterns")?.length() ?: 0
            val fpCount = obj.optJSONArray("fingerprints")?.length() ?: 0
            return if (patCount > 0) patCount else fpCount
        }
    }

    fun clearDismissedSmsPatterns(ctx: Context) {
        synchronized(lock) {
            dismissedFile(ctx).delete()
        }
    }

    private fun isDismissedSmsLocked(ctx: Context, fingerprint: String, patternSignature: String): Boolean {
        if (fingerprint.isEmpty() && patternSignature.isEmpty()) return false
        val obj = readDismissedLocked(ctx)
        if (fingerprint.isNotEmpty()) {
            val fps = obj.optJSONArray("fingerprints")
            if (fps != null) {
                for (i in 0 until fps.length()) {
                    if (fps.optString(i, "") == fingerprint) return true
                }
            }
        }
        if (patternSignature.isNotEmpty()) {
            val pats = obj.optJSONArray("patterns")
            if (pats != null) {
                for (i in 0 until pats.length()) {
                    val item = pats.optJSONObject(i) ?: continue
                    if (item.optString("hash", "") == patternSignature) return true
                }
            }
        }
        return false
    }

    fun enqueueParsedSmsEvent(
        ctx: Context,
        parsed: SmsParserEngine.ParsedSmsResult,
        rawBodyForReviewOnly: String?
    ): String? {
        if (parsed.confidence == SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL) {
            return null
        }
        val resolvedPattern = parsed.patternSignature.ifBlank {
            if (!rawBodyForReviewOnly.isNullOrBlank()) {
                SmsParserEngine.computePatternSignature(parsed.rawOriginatingAddress, rawBodyForReviewOnly)
            } else ""
        }
        val fallbackPattern = SmsParserEngine.computeFallbackPatternSignature(
            rawOrigin = parsed.rawOriginatingAddress,
            txType = parsed.txType.jsValue,
            kind = parsed.kind,
            reason = parsed.reason,
            summaryNoteAr = parsed.summaryNoteAr
        )
        synchronized(lock) {
            if (isDismissedSmsLocked(ctx, parsed.fingerprint, resolvedPattern) ||
                (fallbackPattern.isNotEmpty() && isDismissedSmsLocked(ctx, "", fallbackPattern))
            ) {
                return null // Permanently ignored by user (exact message or same sender+template)
            }
            val fps = readFingerprintsLocked(ctx)
            if (fps.contains(parsed.fingerprint)) {
                return null // Duplicate SMS suppressed
            }
            // Also guard rapid carrier redeliveries spanning a 1-minute boundary (same institution + amount + postBalance + type within 12s)
            val queueArr = readQueueLocked(ctx)
            if (parsed.referenceNumber.isNullOrBlank() && parsed.amount != null && parsed.postBalanceSnapshot != null) {
                for (qi in 0 until queueArr.length()) {
                    val existing = queueArr.optJSONObject(qi) ?: continue
                    val sameInst = existing.optString("institutionId", "") == (parsed.institutionId ?: "")
                    val sameType = existing.optString("txType", "") == parsed.txType.jsValue
                    val sameMask = existing.optString("maskedIdentifier", "") == (parsed.maskedIdentifier ?: "")
                    val exAmt = existing.optDouble("amount", Double.NaN)
                    val exBal = existing.optDouble("postBalanceSnapshot", Double.NaN)
                    val exTs = existing.optLong("effectiveSmsTimestamp", 0L)
                    if (sameInst && sameType && sameMask &&
                        exAmt.isFinite() && kotlin.math.abs(exAmt - parsed.amount) < 0.005 &&
                        exBal.isFinite() && kotlin.math.abs(exBal - parsed.postBalanceSnapshot) < 0.005 &&
                        kotlin.math.abs(exTs - parsed.effectiveSmsTimestamp) <= 12_000L
                    ) {
                        return null
                    }
                }
            }
            fps.add(0, parsed.fingerprint)
            while (fps.size > MAX_FINGERPRINTS) {
                fps.removeAt(fps.lastIndex)
            }
            writeFingerprintsLocked(ctx, fps)

            val eventId = "sms_" + System.currentTimeMillis() + "_" + UUID.randomUUID().toString().take(6)
            val metaObj = parsedResultToMetaJson(eventId, parsed.copy(patternSignature = resolvedPattern))

            queueArr.put(metaObj)
            writeQueueLocked(ctx, queueArr)

            // Advance cached lastKnownBalance for sequential background SMS continuity
            if (parsed.confidence == SmsParserEngine.ParseConfidence.CONFIDENT_AUTO &&
                parsed.postBalanceSnapshot != null &&
                !parsed.institutionId.isNullOrBlank()
            ) {
                val regObj = readRegistryLocked(ctx)
                val accArr = regObj.optJSONArray("linkedAccounts")
                if (accArr != null) {
                    val exactMaskIndices = mutableListOf<Int>()
                    val bankFallbackIndices = mutableListOf<Int>()
                    for (i in 0 until accArr.length()) {
                        val a = accArr.optJSONObject(i) ?: continue
                        val bId = SmsOriginValidator.sanitizeBankId(a.optString("bankId", ""))
                        val l4 = a.optString("last4", "").filter { it.isDigit() }.takeLast(4)
                        val sameBank = bId.equals(parsed.institutionId, ignoreCase = true)
                        if (!sameBank) continue
                        if (!parsed.maskedIdentifier.isNullOrBlank() && l4 == parsed.maskedIdentifier) {
                            exactMaskIndices.add(i)
                        } else if (parsed.maskedIdentifier.isNullOrBlank() || l4.isEmpty()) {
                            bankFallbackIndices.add(i)
                        }
                    }
                    val targetIndices = if (exactMaskIndices.isNotEmpty()) exactMaskIndices else bankFallbackIndices
                    if (targetIndices.size == 1) {
                        accArr.optJSONObject(targetIndices[0])
                            ?.put("lastKnownBalance", parsed.postBalanceSnapshot)
                        writeRegistryLocked(ctx, regObj)
                    }
                }
            }

            // Store raw SMS text ONLY in native private vault and ONLY if user review is needed
            if (parsed.confidence == SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW && !rawBodyForReviewOnly.isNullOrBlank()) {
                val vault = readVaultLocked(ctx)
                vault.put(eventId, rawBodyForReviewOnly)
                writeVaultLocked(ctx, vault)
            }
            return eventId
        }
    }

    fun parsedResultToMetaJson(eventId: String, parsed: SmsParserEngine.ParsedSmsResult): JSONObject {
        return JSONObject().apply {
            put("id", eventId)
            put("confidence", parsed.confidence.name)
            put("institutionId", parsed.institutionId ?: JSONObject.NULL)
            put("canonicalSender", parsed.canonicalSender ?: JSONObject.NULL)
            put("rawOriginatingAddress", parsed.rawOriginatingAddress)
            put("senderTrusted", parsed.senderTrusted)
            put("txType", parsed.txType.jsValue)
            put("transferDir", parsed.transferDir.jsValue)
            if (parsed.kind != null) put("kind", parsed.kind) else put("kind", JSONObject.NULL)
            if (parsed.amount != null) put("amount", parsed.amount) else put("amount", JSONObject.NULL)
            if (parsed.feeAmount != null) put("feeAmount", parsed.feeAmount) else put("feeAmount", JSONObject.NULL)
            if (parsed.postBalanceSnapshot != null) put("postBalanceSnapshot", parsed.postBalanceSnapshot) else put("postBalanceSnapshot", JSONObject.NULL)
            put("arithmeticStatus", parsed.arithmeticStatus.name)
            put("currency", parsed.currency)
            put("maskedIdentifier", parsed.maskedIdentifier ?: JSONObject.NULL)
            put("referenceNumber", parsed.referenceNumber ?: JSONObject.NULL)
            put("counterparty", parsed.counterparty ?: JSONObject.NULL)
            put("txDateIso", parsed.txDateIso)
            put("effectiveSmsTimestamp", parsed.effectiveSmsTimestamp)
            put("fingerprint", parsed.fingerprint)
            put("reason", parsed.reason)
            put("summaryNoteAr", parsed.summaryNoteAr)
            put("candidateBankId", parsed.candidateBankId ?: JSONObject.NULL)
            put("candidateBankName", parsed.candidateBankName ?: JSONObject.NULL)
            put("candidateAccountId", parsed.candidateAccountId ?: JSONObject.NULL)
            put("reviewPromptAr", parsed.reviewPromptAr ?: JSONObject.NULL)
            put("patternSignature", parsed.patternSignature)
            put("feeAlreadyIncluded", parsed.feeAlreadyIncluded)
        }
    }

    /**
     * Returns metadata-only JSON array of pending SMS events.
     * NEVER includes raw SMS text.
     */
    fun pullPendingEventsJson(ctx: Context): String {
        synchronized(lock) {
            return readQueueLocked(ctx).toString()
        }
    }

    /**
     * On-demand retrieval of a single pending review item's raw SMS text from native private storage.
     */
    fun getPendingRawBody(ctx: Context, eventId: String?): String {
        if (eventId.isNullOrBlank()) return ""
        synchronized(lock) {
            val vault = readVaultLocked(ctx)
            return vault.optString(eventId, "")
        }
    }

    /**
     * Removes the event from the native pending queue ONLY, while preserving its raw SMS body in
     * the native vault (`sms_raw_vault.json`) so on-demand review preview continues to work until
     * the user explicitly approves or dismisses the review item via `ackAndPurgeEvent`.
     */
    fun ackQueueMetadataOnly(ctx: Context, eventId: String?): Boolean {
        if (eventId.isNullOrBlank()) return false
        synchronized(lock) {
            val queue = readQueueLocked(ctx)
            val nextQueue = JSONArray()
            var removed = false
            for (i in 0 until queue.length()) {
                val item = queue.optJSONObject(i) ?: continue
                if (item.optString("id") == eventId) {
                    removed = true
                } else {
                    nextQueue.put(item)
                }
            }
            if (removed) {
                writeQueueLocked(ctx, nextQueue)
            }
            return removed
        }
    }

    /**
     * Removes the event from the native pending queue and immediately purges any raw SMS body from the native vault.
     */
    fun ackAndPurgeEvent(ctx: Context, eventId: String?): Boolean {
        if (eventId.isNullOrBlank()) return false
        synchronized(lock) {
            val queue = readQueueLocked(ctx)
            val nextQueue = JSONArray()
            var removed = false
            for (i in 0 until queue.length()) {
                val item = queue.optJSONObject(i) ?: continue
                if (item.optString("id") == eventId) {
                    removed = true
                } else {
                    nextQueue.put(item)
                }
            }
            writeQueueLocked(ctx, nextQueue)

            val vault = readVaultLocked(ctx)
            if (vault.has(eventId)) {
                vault.remove(eventId)
                writeVaultLocked(ctx, vault)
                removed = true
            }
            return removed
        }
    }

    fun clearAllSmsData(ctx: Context) {
        synchronized(lock) {
            File(ctx.filesDir, QUEUE_FILE_NAME).delete()
            File(ctx.filesDir, RAW_VAULT_FILE_NAME).delete()
            File(ctx.filesDir, FINGERPRINTS_FILE_NAME).delete()
            File(ctx.filesDir, REGISTRY_FILE_NAME).delete()
            dismissedFile(ctx).delete()
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val bioEnabled = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, false)
            val bioTimeout = prefs.getInt(KEY_BIOMETRIC_TIMEOUT_SEC, 30)
            prefs.edit()
                .clear()
                .putBoolean(KEY_BIOMETRIC_ENABLED, bioEnabled)
                .putInt(KEY_BIOMETRIC_TIMEOUT_SEC, bioTimeout)
                .apply()
        }
    }

    private fun readRegistryLocked(ctx: Context): JSONObject {
        val f = File(ctx.filesDir, REGISTRY_FILE_NAME)
        if (!f.exists()) return JSONObject()
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun writeTextAtomically(target: File, content: String) {
        try {
            val parent = target.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val tmp = File(parent ?: target.absoluteFile.parentFile, "${target.name}.tmp")
            tmp.writeText(content, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(content, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
            try {
                target.writeText(content, Charsets.UTF_8)
            } catch (_: Exception) {
            }
        }
    }

    private fun writeRegistryLocked(ctx: Context, obj: JSONObject) {
        writeTextAtomically(File(ctx.filesDir, REGISTRY_FILE_NAME), obj.toString())
    }

    private fun readQueueLocked(ctx: Context): JSONArray {
        val f = File(ctx.filesDir, QUEUE_FILE_NAME)
        if (!f.exists()) return JSONArray()
        return try {
            JSONArray(f.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun writeQueueLocked(ctx: Context, arr: JSONArray) {
        writeTextAtomically(File(ctx.filesDir, QUEUE_FILE_NAME), arr.toString())
    }

    private fun readVaultLocked(ctx: Context): JSONObject {
        val f = File(ctx.filesDir, RAW_VAULT_FILE_NAME)
        if (!f.exists()) return JSONObject()
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun writeVaultLocked(ctx: Context, obj: JSONObject) {
        writeTextAtomically(File(ctx.filesDir, RAW_VAULT_FILE_NAME), obj.toString())
    }

    private fun readFingerprintsLocked(ctx: Context): MutableList<String> {
        val f = File(ctx.filesDir, FINGERPRINTS_FILE_NAME)
        if (!f.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "")
                if (s.isNotBlank()) list.add(s)
            }
            list
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun writeFingerprintsLocked(ctx: Context, list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        writeTextAtomically(File(ctx.filesDir, FINGERPRINTS_FILE_NAME), arr.toString())
    }

    private fun dismissedFile(ctx: Context): File {
        val baseDir = try { ctx.noBackupFilesDir } catch (_: Exception) { null } ?: ctx.filesDir
        return File(baseDir, DISMISSED_FILE_NAME)
    }

    private fun readDismissedLocked(ctx: Context): JSONObject {
        val f = dismissedFile(ctx)
        if (!f.exists()) return JSONObject()
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun writeDismissedLocked(ctx: Context, obj: JSONObject) {
        writeTextAtomically(dismissedFile(ctx), obj.toString())
    }
}
