package com.example.data

import android.content.Context
import com.example.SmsLocalStore
import com.example.SmsOriginValidator
import com.example.SmsParserEngine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Pure Kotlin SMS ingestion, MoneyTracker bidirectional sync, learning mode,
 * bank registry keyword learning, and balance reconciliation engine.
 */
object SmsSyncEngine {

    private const val CLOCK_SKEW_TOLERANCE_MS = 5L * 60L * 1000L

    data class SmsProcessingSummary(
        val nextState: NaqdiAppState,
        val autoAppliedCount: Int,
        val queuedReviewCount: Int
    )

    fun processPendingNativeEvents(ctx: Context, state: NaqdiAppState): SmsProcessingSummary {
        val raw = SmsLocalStore.pullPendingEventsJson(ctx)
        val arr = try { JSONArray(raw) } catch (_: Exception) { return SmsProcessingSummary(state, 0, 0) }
        if (arr.length() == 0) return SmsProcessingSummary(state, 0, 0)

        var working = state
        var applied = 0
        var queued = 0
        val ackPurgeIds = mutableListOf<String>()
        val ackMetaIds = mutableListOf<String>()

        val parsedEvents = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseEventObject(obj)?.let { add(it) }
            }
        }.sortedBy { it.effectiveSmsTimestamp }

        for (ev in parsedEvents) {
            val fallbackPattern = SmsParserEngine.computeFallbackPatternSignature(
                rawOrigin = ev.rawOriginatingAddress,
                txType = ev.txType,
                kind = ev.kind,
                reason = ev.reason,
                summaryNoteAr = ev.summaryNoteAr
            )
            if (SmsLocalStore.isDismissedSms(ctx, ev.fingerprint, ev.patternSignature) ||
                (fallbackPattern.isNotEmpty() && SmsLocalStore.isDismissedSms(ctx, "", fallbackPattern))
            ) {
                ackPurgeIds.add(ev.id)
                continue
            }
            val outcome = ingestSingleEvent(working, ev)
            working = outcome.state
            when (outcome.status) {
                IngestStatus.AUTO_APPLIED, IngestStatus.DUPLICATE, IngestStatus.IGNORED_PRE_CREATION -> {
                    if (outcome.status == IngestStatus.AUTO_APPLIED) applied++
                    ackPurgeIds.add(ev.id)
                }
                IngestStatus.QUEUED_FOR_REVIEW -> {
                    queued++
                    ackMetaIds.add(ev.id)
                }
            }
        }

        ackPurgeIds.forEach { SmsLocalStore.ackAndPurgeEvent(ctx, it) }
        ackMetaIds.forEach { SmsLocalStore.ackQueueMetadataOnly(ctx, it) }

        return SmsProcessingSummary(working, applied, queued)
    }

    internal enum class IngestStatus { AUTO_APPLIED, QUEUED_FOR_REVIEW, DUPLICATE, IGNORED_PRE_CREATION }
    internal data class IngestOutcome(val state: NaqdiAppState, val status: IngestStatus)

    internal fun ingestSingleEvent(state: NaqdiAppState, ev: SmsReviewItem): IngestOutcome {
        val mtMatch = matchMoneyTrackerAccountForSms(state, ev)
        if (mtMatch.routeToMt) {
            return ingestIntoMoneyTracker(state, ev, mtMatch.account)
        }

        val targetAcc = matchMainAccountForSms(state, ev)
        val fp = ev.fingerprint.ifEmpty { "fp_${ev.id}" }

        if (targetAcc != null) {
            val isDup = targetAcc.tx.any { it.smsFingerprint == fp } ||
                targetAcc.autoAdjustments.any { it.smsFingerprint == fp } ||
                targetAcc.reconciliationBaseline.sourceFingerprint == fp
            if (isDup) return IngestOutcome(state, IngestStatus.DUPLICATE)

            val explicitReconcileTs = if (
                targetAcc.reconciliationBaseline.isActive &&
                targetAcc.reconciliationBaseline.source in listOf("sms_snapshot", "manual")
            ) {
                targetAcc.reconciliationBaseline.effectiveBaselineTimestamp
            } else 0L
            val creationCutoff = if (targetAcc.createdAt > 0L) (targetAcc.createdAt - CLOCK_SKEW_TOLERANCE_MS).coerceAtLeast(0L) else 0L
            val cutoffTs = maxOf(creationCutoff, explicitReconcileTs)
            val smsTs = if (ev.effectiveSmsTimestamp > 0L) ev.effectiveSmsTimestamp else System.currentTimeMillis()
            if (cutoffTs > 0L && smsTs < cutoffTs) {
                return IngestOutcome(state, IngestStatus.IGNORED_PRE_CREATION)
            }
        }

        val isRefund = ev.reason.contains("refund", true) || ev.summaryNoteAr.contains("استرداد") || ev.summaryNoteAr.contains("مرتجع")
        val validClass = ev.txType in listOf("expense", "income", "transfer")
        val validDir = ev.txType != "transfer" || ev.transferDir in listOf("in", "out")
        val validAmt = (ev.amount ?: 0.0) > 0.0
        val noFlags = !Regex("failed|declined|canceled|reversed|refund|otp|marketing|unknown|ambiguous|last4_candidate|foreign_currency", RegexOption.IGNORE_CASE).containsMatchIn(ev.reason) &&
            ev.candidateBankId == null
        val targetBankCurrency = targetAcc?.bankId?.let { bId ->
            state.banks.firstOrNull { it.id == bId }?.currency
        }?.ifBlank { "EGP" } ?: "EGP"
        val currencyMatches = ev.currency.ifBlank { "EGP" }.equals(targetBankCurrency, ignoreCase = true)

        if (targetAcc != null && ev.senderTrusted && validClass && validDir && validAmt && noFlags &&
            currencyMatches && ev.arithmeticStatus != "MISMATCH" && !isRefund && ev.confidence == "CONFIDENT_AUTO"
        ) {
            val nextState = applyParsedSmsToMainAccount(state, targetAcc.id, ev, learnBank = false)
            return IngestOutcome(nextState, IngestStatus.AUTO_APPLIED)
        }

        val exists = state.smsReviewQueue.any { it.id == ev.id || (it.fingerprint.isNotEmpty() && it.fingerprint == ev.fingerprint) }
        if (exists) {
            return IngestOutcome(state, IngestStatus.DUPLICATE)
        }
        val reasonAr = reviewReasonAr(ev, targetAcc != null, !currencyMatches)
        val nextQueue = listOf(ev.copy(reviewReasonAr = reasonAr)) + state.smsReviewQueue
        return IngestOutcome(state.copy(smsReviewQueue = nextQueue.take(200)), IngestStatus.QUEUED_FOR_REVIEW)
    }

    private data class MtRouteMatch(val routeToMt: Boolean, val account: MtAccount?)

    private fun disambiguateByArithmetic(
        candidates: List<Pair<String, Double>>,
        ev: SmsReviewItem
    ): String? {
        val snap = ev.postBalanceSnapshot ?: return null
        val amt = ev.amount ?: return null
        val txTypeEnum = when (ev.txType) {
            "income" -> SmsParserEngine.TransactionType.INCOME
            "transfer" -> SmsParserEngine.TransactionType.TRANSFER
            else -> SmsParserEngine.TransactionType.EXPENSE
        }
        val dirEnum = when (ev.transferDir) {
            "in" -> SmsParserEngine.TransferDirection.IN
            "out" -> SmsParserEngine.TransferDirection.OUT
            else -> SmsParserEngine.TransferDirection.NONE
        }
        val matching = candidates.filter { (_, bal) ->
            SmsParserEngine.verifyBalanceArithmetic(
                previousBalance = bal,
                txType = txTypeEnum,
                transferDir = dirEnum,
                amount = amt,
                feeAmount = ev.feeAmount,
                postBalanceSnapshot = snap
            ) == SmsParserEngine.ArithmeticStatus.MATCH
        }
        return if (matching.size == 1) matching.first().first else null
    }

    private fun matchMoneyTrackerAccountForSms(state: NaqdiAppState, ev: SmsReviewItem): MtRouteMatch {
        val activeMtAccs = state.mt.accounts.filter { ma ->
            val linked = ma.linkedAccId?.let { id -> state.accounts.firstOrNull { it.id == id } }
            linked == null || (!linked.arch && !linked.deleted)
        }
        val candAccId = ev.candidateAccountId
        if (!candAccId.isNullOrEmpty() && candAccId.startsWith("mt_")) {
            val rawId = candAccId.removePrefix("mt_")
            activeMtAccs.firstOrNull { it.id == rawId }?.let { return MtRouteMatch(true, it) }
        }
        val mask = ev.maskedIdentifier?.trim().orEmpty()
        val targetBankId = ev.institutionId ?: ev.candidateBankId
        if (!targetBankId.isNullOrEmpty()) {
            val bankMatches = activeMtAccs.filter { it.bankId == targetBankId }
            if (bankMatches.isNotEmpty()) {
                if (mask.isNotEmpty()) {
                    val exactMask = bankMatches.filter { it.last4 == mask }
                    if (exactMask.size == 1) return MtRouteMatch(true, exactMask.first())
                    if (exactMask.size > 1) {
                        val arithId = disambiguateByArithmetic(
                            exactMask.map { it.id to FinanceCalculator.calcMoneyTrackerAccountStats(it, state.mt.tx).appBalance },
                            ev
                        )
                        return MtRouteMatch(true, exactMask.firstOrNull { it.id == arithId })
                    }
                    // If bank has accounts with a DIFFERENT explicit last4, only fallback to accounts with empty last4
                    val openLast4 = bankMatches.filter { it.last4.isEmpty() }
                    if (openLast4.size == 1) return MtRouteMatch(true, openLast4.first())
                    if (bankMatches.size > 1 || bankMatches.all { it.last4.isNotEmpty() && it.last4 != mask }) {
                        val arithId = disambiguateByArithmetic(
                            bankMatches.map { it.id to FinanceCalculator.calcMoneyTrackerAccountStats(it, state.mt.tx).appBalance },
                            ev
                        )
                        return MtRouteMatch(true, bankMatches.firstOrNull { it.id == arithId })
                    }
                }
                if (bankMatches.size == 1) return MtRouteMatch(true, bankMatches.first())
                // Multiple MT accounts at same bank & no last4 -> try arithmetic disambiguation before routing to review
                val arithId = disambiguateByArithmetic(
                    bankMatches.map { it.id to FinanceCalculator.calcMoneyTrackerAccountStats(it, state.mt.tx).appBalance },
                    ev
                )
                return MtRouteMatch(true, bankMatches.firstOrNull { it.id == arithId })
            }
        }
        if (mask.isNotEmpty()) {
            val maskMatches = activeMtAccs.filter { it.last4 == mask }
            if (maskMatches.size == 1) return MtRouteMatch(true, maskMatches.first())
        }
        val normRaw = SmsOriginValidator.normalizeSenderKey(ev.rawOriginatingAddress)
        val normCanon = SmsOriginValidator.normalizeSenderKey(ev.canonicalSender)
        val senderMatches = activeMtAccs.filter { ma ->
            val bank = state.banks.firstOrNull { it.id == ma.bankId }
            val senders = buildList {
                if (ma.senderId.isNotBlank()) add(ma.senderId)
                bank?.boundSenders?.let { addAll(it) }
            }
            senders.any {
                val ns = SmsOriginValidator.normalizeSenderKey(it)
                ns.isNotEmpty() && (ns == normRaw || ns == normCanon)
            }
        }
        if (senderMatches.isNotEmpty()) {
            if (mask.isNotEmpty()) {
                senderMatches.singleOrNull { it.last4 == mask }?.let { return MtRouteMatch(true, it) }
            }
            if (senderMatches.size == 1) return MtRouteMatch(true, senderMatches.first())
            val arithId = disambiguateByArithmetic(
                senderMatches.map { it.id to FinanceCalculator.calcMoneyTrackerAccountStats(it, state.mt.tx).appBalance },
                ev
            )
            return MtRouteMatch(true, senderMatches.firstOrNull { it.id == arithId })
        }
        val hasLegacySmsMain = state.accounts.any { !it.arch && !it.deleted && it.accountType == "bank_wallet" && it.smsSyncEnabled }
        if (activeMtAccs.isNotEmpty() && !hasLegacySmsMain) {
            return MtRouteMatch(true, null)
        }
        return MtRouteMatch(false, null)
    }

    private fun ingestIntoMoneyTracker(state: NaqdiAppState, ev: SmsReviewItem, mtAcc: MtAccount?): IngestOutcome {
        val fp = ev.fingerprint.ifEmpty { "fp_${ev.id}" }
        if (state.mt.tx.any { it.fingerprint == fp }) return IngestOutcome(state, IngestStatus.DUPLICATE)

        val smsTs = if (ev.effectiveSmsTimestamp > 0L) ev.effectiveSmsTimestamp else System.currentTimeMillis()
        val rawCutoff = mtAcc?.createdAt ?: state.mt.installedAt
        val cutoff = if (rawCutoff > 0L) (rawCutoff - CLOCK_SKEW_TOLERANCE_MS).coerceAtLeast(0L) else 0L
        if (cutoff > 0L && smsTs < cutoff) return IngestOutcome(state, IngestStatus.IGNORED_PRE_CREATION)

        val isRefund = ev.reason.contains("refund", true) || ev.summaryNoteAr.contains("استرداد") || ev.summaryNoteAr.contains("مرتجع")
        val validClass = ev.txType in listOf("expense", "income", "transfer")
        val validDir = ev.txType != "transfer" || ev.transferDir in listOf("in", "out")
        val amt = ev.amount ?: 0.0
        val noFlags = !Regex("failed|declined|canceled|reversed|refund|otp|marketing|unknown|ambiguous|last4_candidate|foreign_currency", RegexOption.IGNORE_CASE).containsMatchIn(ev.reason) &&
            ev.candidateBankId == null
        val mtCurrency = mtAcc?.currency?.ifBlank { "EGP" } ?: "EGP"
        val currencyMatches = ev.currency.ifBlank { "EGP" }.equals(mtCurrency, ignoreCase = true)

        if (mtAcc != null && ev.senderTrusted && validClass && validDir && amt > 0.0 && noFlags &&
            currencyMatches && ev.arithmeticStatus != "MISMATCH" && !isRefund && ev.confidence == "CONFIDENT_AUTO"
        ) {
            val dir = if (ev.txType == "income" || (ev.txType == "transfer" && ev.transferDir == "in")) "in" else "out"
            val feeVal = if (dir == "out" && !ev.feeAlreadyIncluded && (ev.feeAmount ?: 0.0) > 0.0) FinanceCalculator.round2(ev.feeAmount!!) else 0.0
            val finalAmount = FinanceCalculator.round2(amt + feeVal)
            val dateIso = ev.txDateIso.ifEmpty { FinanceCalculator.dateIsoFromMillis(smsTs) }
            val bb = ev.postBalanceSnapshot?.let { FinanceCalculator.round2(it) }
            var note = ev.summaryNoteAr.ifEmpty { "${if (dir == "in") "دخول" else "خروج"} — ${ev.canonicalSender ?: mtAcc.name}" }
            if (ev.txType == "expense" && ev.kind == "atm_withdrawal" && !note.contains("ATM", true) && !note.contains("سحب نقدي")) {
                note = "سحب ATM — $note"
            }
            if (feeVal > 0.0) note += " (شامل رسوم $feeVal)"
            else if (ev.feeAlreadyIncluded && (ev.feeAmount ?: 0.0) > 0.0) note += " (الرسوم مشمولة)"

            val newMtTx = MtTransaction(
                id = newUid("mtx_"),
                mtAccId = mtAcc.id,
                dir = dir,
                amount = finalAmount,
                feeApplied = if (ev.feeAlreadyIncluded) FinanceCalculator.round2(ev.feeAmount ?: 0.0) else feeVal,
                ts = smsTs,
                dateIso = dateIso,
                note = note.take(140),
                bankBalance = bb,
                fingerprint = fp,
                source = (ev.canonicalSender ?: ev.rawOriginatingAddress).take(60)
            )
            var nextState = state.copy(
                mt = state.mt.copy(tx = (listOf(newMtTx) + state.mt.tx).take(5000))
            )
            nextState = syncMtTxToMainAccount(
                state = nextState,
                mtAccId = mtAcc.id,
                mtTx = newMtTx,
                txTypeHint = ev.txType,
                transferDirHint = ev.transferDir,
                counterpartyHint = ev.counterparty,
                kindHint = ev.kind
            )
            return IngestOutcome(nextState, IngestStatus.AUTO_APPLIED)
        }

        val exists = state.mt.reviewQueue.any { it.id == ev.id || (it.fingerprint.isNotEmpty() && it.fingerprint == ev.fingerprint) }
        if (exists) return IngestOutcome(state, IngestStatus.DUPLICATE)
        val reasonAr = reviewReasonAr(ev, mtAcc != null, !currencyMatches)
        val nextMtQueue = (listOf(ev.copy(reviewReasonAr = reasonAr)) + state.mt.reviewQueue).take(200)
        return IngestOutcome(state.copy(mt = state.mt.copy(reviewQueue = nextMtQueue)), IngestStatus.QUEUED_FOR_REVIEW)
    }

    /**
     * Learns merchant/counterparty -> category mappings from the user's past transactions
     * so recurring bank SMS alerts from the same merchant are categorized automatically.
     */
    internal fun inferCategoryFromHistory(
        state: NaqdiAppState,
        txType: String,
        counterparty: String?,
        summaryNoteAr: String
    ): String? {
        if (txType == "transfer") return null
        val needle = SmsParserEngine.normalizeArabicForMatching(counterparty?.trim().orEmpty())
            .lowercase(java.util.Locale.ROOT)
        if (needle.length < 3) return null
        val validCats = if (txType == "income") {
            state.cats.income.map { it.name }.toSet()
        } else {
            state.cats.expense.map { it.name }.toSet()
        }
        val genericCats = setOf("عام", "إيرادات أخرى", "مدخلات أخرى", "تحويل", "")
        var bestCat: String? = null
        var bestTs = -1L
        for (acc in state.accounts) {
            if (acc.deleted) continue
            for (tx in acc.tx) {
                if (tx.type != txType || tx.cat in genericCats) continue
                if (validCats.isNotEmpty() && tx.cat !in validCats) continue
                val normNote = SmsParserEngine.normalizeArabicForMatching("${tx.note} ${tx.externalParty}")
                    .lowercase(java.util.Locale.ROOT)
                if (normNote.contains(needle) && tx.createdAtMs >= bestTs) {
                    bestTs = tx.createdAtMs
                    bestCat = tx.cat
                }
            }
        }
        return bestCat
    }

    fun applyParsedSmsToMainAccount(
        state: NaqdiAppState,
        accountId: String,
        ev: SmsReviewItem,
        learnBank: Boolean = true,
        overrideType: String? = null,
        overrideAmount: Double? = null,
        overrideCategory: String? = null,
        overrideNote: String? = null,
        overrideDate: String? = null
    ): NaqdiAppState {
        val acc = state.accounts.firstOrNull { it.id == accountId } ?: return state
        val amt = FinanceCalculator.round2(overrideAmount ?: ev.amount ?: 0.0)
        if (amt <= 0.0) return state

        val txType = overrideType ?: when (ev.txType) {
            "income" -> "income"
            "transfer" -> "transfer"
            else -> "expense"
        }
        val dir = if (txType == "transfer") (if (ev.transferDir == "in") "in" else "out") else ""
        val dateIso = overrideDate?.takeIf { it.isNotBlank() } ?: ev.txDateIso.ifEmpty { FinanceCalculator.todayIso() }
        val feeVal = if (txType != "income" && dir != "in" && !ev.feeAlreadyIncluded && (ev.feeAmount ?: 0.0) > 0.0) {
            FinanceCalculator.round2(ev.feeAmount!!)
        } else 0.0
        val finalAmt = FinanceCalculator.round2(amt + feeVal)

        var nextCats = state.cats
        val cat = overrideCategory?.takeIf { it.isNotBlank() } ?: when (txType) {
            "income" -> inferCategoryFromHistory(state, "income", ev.counterparty, ev.summaryNoteAr)
                ?: FinanceCalculator.suggestCategoryForNote("${ev.summaryNoteAr} ${ev.counterparty ?: ""}", "income")
                ?: "إيرادات أخرى"
            "transfer" -> "تحويل"
            else -> {
                val learnedCat = inferCategoryFromHistory(state, "expense", ev.counterparty, ev.summaryNoteAr)
                val suggested = learnedCat ?: when (ev.kind) {
                    "atm_withdrawal" -> {
                        if (state.cats.expense.none { it.name == "سحب نقدي" }) {
                            nextCats = nextCats.copy(expense = nextCats.expense + CategoryItem("سحب نقدي", "#2E86C1"))
                        }
                        "سحب نقدي"
                    }
                    "fee" -> {
                        if (state.cats.expense.none { it.name == "رسوم ومصاريف بنكية" }) {
                            nextCats = nextCats.copy(expense = nextCats.expense + CategoryItem("رسوم ومصاريف بنكية", "#C2467A"))
                        }
                        "رسوم ومصاريف بنكية"
                    }
                    else -> FinanceCalculator.suggestCategoryForNote("${ev.summaryNoteAr} ${ev.counterparty ?: ""}", "expense") ?: "عام"
                }
                suggested
            }
        }

        val note = overrideNote?.takeIf { it.isNotBlank() }
            ?: buildString {
                append(ev.summaryNoteAr.ifEmpty { ev.counterparty ?: acc.name })
                if (feeVal > 0.0) append(" (شامل رسوم $feeVal)")
                else if (ev.feeAlreadyIncluded && (ev.feeAmount ?: 0.0) > 0.0) append(" (الرسوم مشمولة)")
            }

        val txTs = ev.effectiveSmsTimestamp.takeIf { it > 0L } ?: System.currentTimeMillis()
        val newTx = TransactionModel(
            id = newUid(),
            type = txType,
            cat = cat,
            amount = finalAmt,
            date = dateIso,
            note = note.take(240),
            createdAtMs = txTs,
            dir = dir,
            transferScope = if (txType == "transfer") "external" else "",
            externalParty = ev.counterparty ?: "",
            kind = ev.kind,
            feeApplied = if (ev.feeAlreadyIncluded) FinanceCalculator.round2(ev.feeAmount ?: 0.0) else feeVal,
            smsFingerprint = ev.fingerprint.ifEmpty { "fp_${ev.id}" },
            smsSource = (ev.canonicalSender ?: ev.rawOriginatingAddress).take(60)
        )

        var updatedAcc = acc.copy(
            tx = acc.tx + newTx,
            smsBalanceSnapshot = if (!acc.reconciliationBaseline.isActive || txTs >= acc.reconciliationBaseline.effectiveBaselineTimestamp) {
                ev.postBalanceSnapshot ?: acc.smsBalanceSnapshot
            } else {
                acc.smsBalanceSnapshot
            }
        )

        // Auto-reconcile delta if enabled, postBalanceSnapshot available, and SMS is not older than current baseline
        val snap = ev.postBalanceSnapshot
        val isNewerOrEqualBaseline = !updatedAcc.reconciliationBaseline.isActive ||
            txTs >= updatedAcc.reconciliationBaseline.effectiveBaselineTimestamp
        if (updatedAcc.accountType == "bank_wallet" && updatedAcc.autoReconcile && snap != null && isNewerOrEqualBaseline) {
            val ledgerNow = FinanceCalculator.calcAccountStats(updatedAcc, "all").ledgerBal
            val diff = FinanceCalculator.round2(snap - ledgerNow)
            if (abs(diff) >= 0.01) {
                val adj = AutoAdjustment(
                    id = newUid("adj_"),
                    date = dateIso,
                    delta = diff,
                    prevBalance = ledgerNow,
                    newBalance = FinanceCalculator.round2(snap),
                    smsFingerprint = ev.fingerprint,
                    reason = "auto_reconcile",
                    note = "مطابقة رصيد البنك التلقائية (${ev.canonicalSender ?: acc.name})",
                    createdAtMs = txTs
                )
                val nextBaseline = ReconciliationBaseline(
                    isActive = true,
                    baselineAmount = FinanceCalculator.round2(snap),
                    effectiveBaselineTimestamp = txTs,
                    effectiveBaselineDate = dateIso,
                    source = "sms_snapshot",
                    sourceFingerprint = ev.fingerprint
                )
                updatedAcc = updatedAcc.copy(
                    reconciliationBaseline = nextBaseline,
                    autoAdjustments = (listOf(adj) + updatedAcc.autoAdjustments).take(50)
                )
            }
        }

        var nextBanks = state.banks
        if (learnBank) {
            val bankId = ev.institutionId ?: ev.candidateBankId ?: acc.bankId
            if (!bankId.isNullOrEmpty()) {
                val existsInBanks = state.banks.any { it.id == bankId }
                nextBanks = if (existsInBanks) {
                    state.banks.map { b ->
                        if (b.id != bankId) b else {
                            val nextCount = (b.confirmedCount + 1).coerceAtMost(5)
                            val nextSenders = if (ev.rawOriginatingAddress.isNotBlank() &&
                                !SmsOriginValidator.isPersonalSubscriberNumber(ev.rawOriginatingAddress) &&
                                ev.rawOriginatingAddress !in b.boundSenders &&
                                b.boundSenders.size < 20
                            ) {
                                b.boundSenders + ev.rawOriginatingAddress
                            } else b.boundSenders
                            b.copy(
                                confirmedCount = nextCount,
                                trusted = b.builtIn || nextCount >= 5,
                                boundSenders = nextSenders
                            )
                        }
                    }
                } else {
                    val preset = SmsOriginValidator.EGYPTIAN_FINANCIAL_PRESETS.firstOrNull { it.id.equals(bankId, ignoreCase = true) }
                    if (preset != null) {
                        val senders = (preset.suggestedSenders + listOfNotNull(
                            ev.rawOriginatingAddress.takeIf { it.isNotBlank() && !SmsOriginValidator.isPersonalSubscriberNumber(it) }
                        )).distinct().take(20)
                        (state.banks + SmsOriginValidator.BankRecord(
                            id = preset.id,
                            name = if (state.lang == "en") preset.nameEn else preset.nameAr,
                            builtIn = false,
                            boundSenders = senders,
                            trusted = false,
                            confirmedCount = 1,
                            currency = preset.currency,
                            createdAt = System.currentTimeMillis()
                        )).take(100)
                    } else state.banks
                }
            }
        }

        var nextState = state.copy(
            cats = nextCats,
            banks = nextBanks,
            accounts = state.accounts.map { if (it.id == updatedAcc.id) updatedAcc else it },
            smsReviewQueue = state.smsReviewQueue.filterNot { it.id == ev.id }
        )
        nextState = syncMainTxAdded(nextState, updatedAcc.id, newTx)
        return nextState
    }

    fun matchMainAccountForSms(state: NaqdiAppState, ev: SmsReviewItem): AccountModel? {
        val activeSms = state.accounts.filter {
            !it.arch && !it.deleted && it.accountType == "bank_wallet" && it.smsSyncEnabled
        }
        if (activeSms.isEmpty()) return null
        val candAccId = ev.candidateAccountId
        if (!candAccId.isNullOrEmpty()) {
            if (!candAccId.startsWith("mt_")) {
                activeSms.firstOrNull { it.id == candAccId }?.let { return it }
            } else {
                val mtId = candAccId.removePrefix("mt_")
                val linkedId = state.mt.accounts.firstOrNull { it.id == mtId }?.linkedAccId
                if (!linkedId.isNullOrEmpty()) {
                    activeSms.firstOrNull { it.id == linkedId }?.let { return it }
                }
            }
        }
        val mask = ev.maskedIdentifier?.trim().orEmpty()
        val bankId = ev.institutionId ?: ev.candidateBankId
        if (!bankId.isNullOrEmpty()) {
            val bankMatches = activeSms.filter { it.bankId == bankId }
            if (bankMatches.isNotEmpty()) {
                if (mask.isNotEmpty()) {
                    val exactMask = bankMatches.filter { it.last4 == mask }
                    if (exactMask.size == 1) return exactMask.first()
                    if (exactMask.size > 1) {
                        val arithId = disambiguateByArithmetic(
                            exactMask.map { it.id to (it.smsBalanceSnapshot ?: FinanceCalculator.calcAccountStats(it, "all").ledgerBal) },
                            ev
                        )
                        return exactMask.firstOrNull { it.id == arithId }
                    }
                    // If SMS mentions a specific card/account last4 and all accounts for this bank have DIFFERENT last4s, avoid wrong posting
                    val openLast4 = bankMatches.filter { it.last4.isEmpty() }
                    if (openLast4.size == 1) return openLast4.first()
                    if (bankMatches.all { it.last4.isNotEmpty() && it.last4 != mask }) {
                        val arithId = disambiguateByArithmetic(
                            bankMatches.map { it.id to (it.smsBalanceSnapshot ?: FinanceCalculator.calcAccountStats(it, "all").ledgerBal) },
                            ev
                        )
                        return bankMatches.firstOrNull { it.id == arithId }
                    }
                }
                if (bankMatches.size == 1) return bankMatches.first()
                // Multiple accounts at same bank -> disambiguate via arithmetic balance match, else route to review
                val arithId = disambiguateByArithmetic(
                    bankMatches.map { it.id to (it.smsBalanceSnapshot ?: FinanceCalculator.calcAccountStats(it, "all").ledgerBal) },
                    ev
                )
                return bankMatches.firstOrNull { it.id == arithId }
            }
        }
        if (mask.isNotEmpty()) {
            val uniqueMask = activeSms.filter { it.last4 == mask }
            if (uniqueMask.size == 1) return uniqueMask.first()
        }
        return null
    }

    fun syncMainTxAdded(state: NaqdiAppState, mainAccId: String, mainTx: TransactionModel): NaqdiAppState {
        if (mainTx.mtSyncId.isNotEmpty()) return state
        val mtAcc = state.mt.accounts.firstOrNull { it.linkedAccId == mainAccId } ?: return state
        val dir = when {
            mainTx.type == "income" -> "in"
            mainTx.type == "expense" -> "out"
            mainTx.type == "transfer" -> if (mainTx.dir == "in") "in" else "out"
            else -> return state
        }
        val mtTxId = newUid("mtx_")
        val newMtTx = MtTransaction(
            id = mtTxId,
            mtAccId = mtAcc.id,
            dir = dir,
            amount = FinanceCalculator.round2(mainTx.amount),
            feeApplied = 0.0,
            ts = mainTx.createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
            dateIso = mainTx.date,
            note = mainTx.note.ifEmpty { mainTx.cat }.take(140),
            bankBalance = null,
            fingerprint = "",
            source = "تطبيق نقدي",
            mainTxId = mainTx.id
        )
        val updatedMainAccounts = state.accounts.map { a ->
            if (a.id != mainAccId) a else a.copy(
                tx = a.tx.map { t -> if (t.id == mainTx.id) t.copy(mtSyncId = mtTxId) else t }
            )
        }
        return state.copy(
            accounts = updatedMainAccounts,
            mt = state.mt.copy(tx = (listOf(newMtTx) + state.mt.tx).take(5000))
        )
    }

    fun syncMainTxRemoved(state: NaqdiAppState, removedTx: TransactionModel): NaqdiAppState {
        if (removedTx.mtSyncId.isEmpty() && state.mt.tx.none { it.mainTxId == removedTx.id }) return state
        val nextMtTx = state.mt.tx.filterNot { it.id == removedTx.mtSyncId || it.mainTxId == removedTx.id }
        return state.copy(mt = state.mt.copy(tx = nextMtTx))
    }

    fun syncMtTxToMainAccount(
        state: NaqdiAppState,
        mtAccId: String,
        mtTx: MtTransaction,
        txTypeHint: String? = null,
        transferDirHint: String? = null,
        counterpartyHint: String? = null,
        kindHint: String? = null
    ): NaqdiAppState {
        val mtAcc = state.mt.accounts.firstOrNull { it.id == mtAccId } ?: return state
        val mainAccId = mtAcc.linkedAccId ?: return state
        val mainAcc = state.accounts.firstOrNull { it.id == mainAccId } ?: return state
        if (mainAcc.tx.any { it.mtSyncId == mtTx.id }) return state

        val isTransfer = txTypeHint == "transfer"
        val resolvedType = when {
            isTransfer -> "transfer"
            mtTx.dir == "in" -> "income"
            else -> "expense"
        }
        val resolvedDir = if (isTransfer) {
            if (transferDirHint == "in" || mtTx.dir == "in") "in" else "out"
        } else ""
        val cleanParty = counterpartyHint?.trim().orEmpty()

        val mainTxId = newUid()
        val mainTx = TransactionModel(
            id = mainTxId,
            type = resolvedType,
            cat = when (resolvedType) {
                "transfer" -> "تحويل"
                "income" -> inferCategoryFromHistory(state, "income", cleanParty, mtTx.note)
                    ?: FinanceCalculator.suggestCategoryForNote("${mtTx.note} $cleanParty", "income")
                    ?: "إيرادات أخرى"
                else -> inferCategoryFromHistory(state, "expense", cleanParty, mtTx.note)
                    ?: when (kindHint) {
                        "atm_withdrawal" -> "سحب نقدي"
                        "fee" -> "رسوم ومصاريف بنكية"
                        else -> FinanceCalculator.suggestCategoryForNote("${mtTx.note} $cleanParty", "expense") ?: "عام"
                    }
            },
            amount = mtTx.amount,
            date = mtTx.dateIso.ifEmpty { FinanceCalculator.dateIsoFromMillis(mtTx.ts) },
            note = mtTx.note,
            createdAtMs = mtTx.ts,
            dir = resolvedDir,
            transferScope = if (isTransfer) "external" else "",
            externalParty = if (isTransfer) cleanParty else "",
            toAccName = if (isTransfer && resolvedDir == "out") cleanParty else "",
            fromAccName = if (isTransfer && resolvedDir == "in") cleanParty else "",
            kind = kindHint,
            feeApplied = mtTx.feeApplied,
            smsFingerprint = mtTx.fingerprint,
            smsSource = mtTx.source,
            mtSyncId = mtTx.id
        )
        val updatedMainAccounts = state.accounts.map { a ->
            if (a.id != mainAccId) a else a.copy(
                tx = a.tx + mainTx,
                smsBalanceSnapshot = mtTx.bankBalance ?: a.smsBalanceSnapshot
            )
        }
        val updatedMtTxs = state.mt.tx.map { t ->
            if (t.id == mtTx.id) t.copy(mainTxId = mainTxId) else t
        }
        return state.copy(accounts = updatedMainAccounts, mt = state.mt.copy(tx = updatedMtTxs))
    }

    fun mtAdoptBankBalance(state: NaqdiAppState, mtAccId: String): NaqdiAppState {
        val ma = state.mt.accounts.firstOrNull { it.id == mtAccId } ?: return state
        val stats = FinanceCalculator.calcMoneyTrackerAccountStats(ma, state.mt.tx)
        val alert = FinanceCalculator.getMoneyTrackerAlert(ma, stats.appBalance, stats.list)
        val bankBal = alert.bankBalance ?: return state
        val nextOpening = FinanceCalculator.round2(ma.openingBalance + (bankBal - stats.appBalance))
        val updatedMtAccs = state.mt.accounts.map {
            if (it.id == mtAccId) it.copy(openingBalance = nextOpening, ignoredAlertTxId = null) else it
        }
        var nextState = state.copy(mt = state.mt.copy(accounts = updatedMtAccs))
        val linkedId = ma.linkedAccId
        if (!linkedId.isNullOrEmpty()) {
            nextState = setMainLedgerBalanceFromSync(nextState, linkedId, bankBal)
        }
        return nextState
    }

    fun mtMatchBalance(state: NaqdiAppState, mtAccId: String, targetBalance: Double): NaqdiAppState {
        val ma = state.mt.accounts.firstOrNull { it.id == mtAccId } ?: return state
        val stats = FinanceCalculator.calcMoneyTrackerAccountStats(ma, state.mt.tx)
        val rounded = FinanceCalculator.round2(targetBalance)
        val nextOpening = FinanceCalculator.round2(ma.openingBalance + (rounded - stats.appBalance))
        val updatedMtAccs = state.mt.accounts.map {
            if (it.id == mtAccId) it.copy(openingBalance = nextOpening, ignoredAlertTxId = null) else it
        }
        var nextState = state.copy(mt = state.mt.copy(accounts = updatedMtAccs))
        val linkedId = ma.linkedAccId
        if (!linkedId.isNullOrEmpty()) {
            nextState = setMainLedgerBalanceFromSync(nextState, linkedId, rounded)
        }
        return nextState
    }

    private fun setMainLedgerBalanceFromSync(state: NaqdiAppState, mainAccId: String, targetBal: Double): NaqdiAppState {
        val mainAcc = state.accounts.firstOrNull { it.id == mainAccId } ?: return state
        val now = System.currentTimeMillis()
        val updatedAcc = mainAcc.copy(
            reconciliationBaseline = ReconciliationBaseline(
                isActive = true,
                baselineAmount = FinanceCalculator.round2(targetBal),
                effectiveBaselineTimestamp = now,
                effectiveBaselineDate = FinanceCalculator.todayIso(),
                source = "sms_snapshot",
                sourceFingerprint = ""
            )
        )
        return state.copy(accounts = state.accounts.map { if (it.id == mainAccId) updatedAcc else it })
    }

    fun migrateBankWalletsToMoneyTracker(state: NaqdiAppState): Pair<NaqdiAppState, Int> {
        val linkedSet = state.mt.accounts.mapNotNull { it.linkedAccId }.toSet()
        val targets = state.accounts.filter {
            !it.arch && !it.deleted && it.accountType == "bank_wallet" && it.smsSyncEnabled && it.id !in linkedSet
        }
        if (targets.isEmpty()) return state to 0

        val now = System.currentTimeMillis()
        val banks = state.banks.toMutableList()
        val mtAccs = state.mt.accounts.toMutableList()
        val mainAccs = state.accounts.toMutableList()
        var created = 0

        for (a in targets) {
            val bId = SmsOriginValidator.sanitizeBankId(a.bankId ?: a.institutionId ?: "BANK_${a.name.uppercase()}")
            var bObj = banks.firstOrNull { it.id == bId }
            if (bObj == null && banks.size < 100) {
                bObj = SmsOriginValidator.BankRecord(
                    id = bId,
                    name = a.senderId ?: a.name,
                    builtIn = false,
                    boundSenders = a.senderId?.takeIf { !SmsOriginValidator.isPersonalSubscriberNumber(it) }?.let { listOf(it) } ?: emptyList(),
                    trusted = false,
                    confirmedCount = 0,
                    currency = "EGP",
                    createdAt = now
                )
                banks.add(bObj)
            }
            val cleanLast4 = a.last4.filter { it.isDigit() }.takeLast(4).let { if (it.length == 4) it else "" }
            val existingMtIdx = mtAccs.indexOfFirst { it.bankId == bId && it.last4 == cleanLast4 }
            if (existingMtIdx < 0) {
                val ledgerBal = FinanceCalculator.calcAccountStats(a, "all").ledgerBal
                mtAccs.add(
                    MtAccount(
                        id = newUid("mt_"),
                        bankId = bId,
                        linkedAccId = a.id,
                        name = if (cleanLast4.isNotEmpty()) "${bObj?.name ?: a.name} (*$cleanLast4)" else (bObj?.name ?: a.name),
                        senderId = bObj?.boundSenders?.firstOrNull() ?: a.senderId ?: bId,
                        last4 = cleanLast4,
                        currency = bObj?.currency ?: "EGP",
                        openingBalance = FinanceCalculator.round2(ledgerBal),
                        createdAt = now
                    )
                )
                created++
            } else if (mtAccs[existingMtIdx].linkedAccId == null) {
                mtAccs[existingMtIdx] = mtAccs[existingMtIdx].copy(linkedAccId = a.id)
            }
            val mainIdx = mainAccs.indexOfFirst { it.id == a.id }
            if (mainIdx >= 0) {
                mainAccs[mainIdx] = mainAccs[mainIdx].copy(smsSyncEnabled = false)
            }
        }

        val next = state.copy(
            banks = banks.take(100),
            accounts = mainAccs,
            mt = state.mt.copy(migratedV1 = true, accounts = mtAccs)
        )
        return next to created
    }

    private fun reviewReasonAr(ev: SmsReviewItem, hasMatchedAccount: Boolean, currencyMismatch: Boolean = false): String {
        if (!ev.reviewPromptAr.isNullOrBlank()) return ev.reviewPromptAr
        return when {
            currencyMismatch || ev.reason.contains("foreign_currency") ->
                "معاملة بعملة أجنبية (${ev.currency}) — راجع القيمة المعادلة قبل الترصيد"
            ev.reason.contains("last4_sender_confirmation_prompt") -> "تم العثور على آخر 4 أرقام للحساب — يرجى تأكيد البنك"
            ev.reason.contains("refund") -> "عملية استرداد / مرتجع تحتاج تأكيدك"
            ev.reason.contains("learning_mode") -> "البنك في وضع التعلم (يتطلب 5 تأكيدات)"
            ev.reason.contains("arithmetic") -> "اختلاف حسابي بين رصيد الرسالة ورصيد الحساب"
            !ev.senderTrusted -> "مرسل جديد يحتاج تأكيد الربط بالبنك"
            !hasMatchedAccount -> "لم يتم تحديد حساب وحيد لهذا البنك — اختر الحساب الصحيح"
            else -> "رسالة مالية تحتاج مراجعتك"
        }
    }

    private fun parseEventObject(o: JSONObject): SmsReviewItem? {
        val id = o.optString("id", "").trim()
        if (id.isEmpty()) return null
        fun optStr(k: String) = if (o.has(k) && !o.isNull(k)) o.optString(k, "").takeIf { it.isNotBlank() } else null
        fun optDbl(k: String) = if (o.has(k) && !o.isNull(k)) o.optDouble(k, Double.NaN).takeIf { it.isFinite() } else null
        return SmsReviewItem(
            id = id,
            confidence = o.optString("confidence", "NEEDS_USER_REVIEW"),
            institutionId = optStr("institutionId"),
            canonicalSender = optStr("canonicalSender"),
            rawOriginatingAddress = o.optString("rawOriginatingAddress", ""),
            senderTrusted = o.optBoolean("senderTrusted", false),
            txType = o.optString("txType", "expense"),
            transferDir = o.optString("transferDir", ""),
            kind = optStr("kind"),
            amount = optDbl("amount"),
            feeAmount = optDbl("feeAmount"),
            postBalanceSnapshot = optDbl("postBalanceSnapshot"),
            arithmeticStatus = o.optString("arithmeticStatus", "NO_BALANCE"),
            currency = o.optString("currency", "EGP"),
            maskedIdentifier = optStr("maskedIdentifier"),
            referenceNumber = optStr("referenceNumber"),
            counterparty = optStr("counterparty"),
            txDateIso = o.optString("txDateIso", FinanceCalculator.todayIso()),
            effectiveSmsTimestamp = o.optLong("effectiveSmsTimestamp", System.currentTimeMillis()),
            fingerprint = o.optString("fingerprint", ""),
            reason = o.optString("reason", ""),
            summaryNoteAr = o.optString("summaryNoteAr", ""),
            candidateBankId = optStr("candidateBankId"),
            candidateBankName = optStr("candidateBankName"),
            candidateAccountId = optStr("candidateAccountId"),
            reviewPromptAr = optStr("reviewPromptAr"),
            patternSignature = o.optString("patternSignature", ""),
            feeAlreadyIncluded = o.optBoolean("feeAlreadyIncluded", false)
        )
    }
}
