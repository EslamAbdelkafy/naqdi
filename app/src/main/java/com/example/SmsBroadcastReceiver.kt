package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import java.util.concurrent.Executors

/**
 * Listens exclusively for new incoming SMS messages via `Telephony.Sms.Intents.SMS_RECEIVED_ACTION`.
 *
 * Google Play Policy & Privacy Compliance:
 * - Uses `RECEIVE_SMS` only; NEVER requests or uses `READ_SMS` and never queries historical SMS inboxes.
 * - Immediately exits if the user has not explicitly enabled the SMS automation master toggle.
 * - Concatenates multi-part PDUs originating from the same sender in a single broadcast.
 * - Executes parsing and local file persistence off the main thread via `goAsync()`.
 */
class SmsBroadcastReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_INTERNAL_SMS_EVENT = "com.example.ACTION_HESABATY_SMS_EVENT"
        private const val MAX_SMS_BODY_LENGTH = 4096
        private val ioExecutor = Executors.newSingleThreadExecutor()
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: return
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        // Respect user consent & master toggle
        if (!SmsLocalStore.isMasterEnabled(ctx)) return

        val messages = try {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        } catch (_: Exception) {
            null
        }
        if (messages.isNullOrEmpty()) return

        // Group multi-part SMS segments by originatingAddress with a strict length cap
        val groupedBySender = linkedMapOf<String, Pair<StringBuilder, Long>>()
        for (msg in messages) {
            if (msg == null) continue
            val origin = (msg.originatingAddress ?: msg.displayOriginatingAddress ?: "").trim()
            val bodyPart = msg.messageBody ?: msg.displayMessageBody ?: ""
            val ts = if (msg.timestampMillis > 0L) msg.timestampMillis else System.currentTimeMillis()
            val existing = groupedBySender[origin]
            if (existing == null) {
                groupedBySender[origin] = Pair(StringBuilder(bodyPart.take(MAX_SMS_BODY_LENGTH)), ts)
            } else {
                val remaining = MAX_SMS_BODY_LENGTH - existing.first.length
                if (remaining > 0) {
                    existing.first.append(bodyPart.take(remaining))
                }
            }
        }
        if (groupedBySender.isEmpty()) return

        val pendingResult = goAsync()
        ioExecutor.execute {
            try {
                val approvedBindings = SmsLocalStore.getApprovedSenderBindings(ctx)
                val bankRegistry = SmsLocalStore.getBankRegistry(ctx)
                val rejectedBindings = SmsLocalStore.getRejectedSenderBindings(ctx)
                var linkedAccounts = SmsLocalStore.getLinkedAccounts(ctx)
                var anyEnqueued = false

                for ((origin, pair) in groupedBySender) {
                    val fullBody = pair.first.toString()
                    val smsTimestamp = pair.second
                    val parsed = SmsParserEngine.parseSms(
                        rawOrigin = origin,
                        rawBody = fullBody,
                        smsTimestampMillis = smsTimestamp,
                        userApprovedBindings = approvedBindings,
                        isManualPaste = false,
                        bankRegistry = bankRegistry,
                        linkedAccounts = linkedAccounts,
                        rejectedSenderBindings = rejectedBindings
                    )
                    if (parsed.confidence != SmsParserEngine.ParseConfidence.IGNORED_NON_FINANCIAL) {
                        val patternSig = parsed.patternSignature.ifBlank {
                            SmsParserEngine.computePatternSignature(origin, fullBody)
                        }
                        if (SmsLocalStore.isDismissedSms(ctx, parsed.fingerprint, patternSig)) {
                            continue
                        }
                        val eventId = SmsLocalStore.enqueueParsedSmsEvent(
                            ctx = ctx,
                            parsed = parsed.copy(patternSignature = patternSig),
                            rawBodyForReviewOnly = if (parsed.confidence == SmsParserEngine.ParseConfidence.NEEDS_USER_REVIEW) fullBody else null
                        )
                        if (eventId != null) {
                            anyEnqueued = true
                            // Refresh cached lastKnownBalance for subsequent messages in the same broadcast
                            if (parsed.confidence == SmsParserEngine.ParseConfidence.CONFIDENT_AUTO && parsed.postBalanceSnapshot != null) {
                                linkedAccounts = SmsLocalStore.getLinkedAccounts(ctx)
                            }
                        }
                    }
                }

                if (anyEnqueued) {
                    try {
                        ctx.sendBroadcast(Intent(ACTION_INTERNAL_SMS_EVENT).setPackage(ctx.packageName))
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            } finally {
                pendingResult.finish()
            }
        }
    }
}
