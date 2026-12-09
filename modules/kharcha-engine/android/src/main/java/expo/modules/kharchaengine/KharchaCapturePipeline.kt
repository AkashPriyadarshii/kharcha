package expo.modules.kharchaengine

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.os.SystemClock
import uniffi.kharcha_core.CaptureDecision
import uniffi.kharcha_core.RuleCondition
import uniffi.kharcha_core.SmartRule
import uniffi.kharcha_core.applySmartRules
import uniffi.kharcha_core.checkCapture
import uniffi.kharcha_core.parseCapture

data class UnrecognizedCapture(
    val body: String,
    val sender: String,
    val timestampMs: Long,
    val recordedAtMs: Long,
    val reason: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "body" to body,
        "sender" to sender,
        "timestampMs" to timestampMs,
        "recordedAtMs" to recordedAtMs,
        "reason" to reason
    )
}

object KharchaCapturePipeline {

    internal class CapturedSmsEntry(
        val body: String,
        val atElapsedMs: Long
    )

    private const val CAPTURED_SMS_TTL_MS = 10 * 60_000L
    private const val MAX_CAPTURED_SMS_ENTRIES = 50
    private const val MAX_UNRECOGNIZED_ENTRIES = 50

    private val capturedSmsEntries = ArrayDeque<CapturedSmsEntry>()
    private val unrecognizedBuffer = ArrayDeque<UnrecognizedCapture>()

    @Volatile
    private var onCapturedListener: (() -> Unit)? = null

    internal fun setOnCapturedListener(listener: (() -> Unit)?) {
        onCapturedListener = listener
    }

    internal fun isCapturedSmsEmpty(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Boolean =
        synchronized(capturedSmsEntries) {
            pruneCapturedSms(nowElapsedMs)
            capturedSmsEntries.isEmpty()
        }

    internal fun matchCapturedSms(
        messages: List<CharSequence?>,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): List<CapturedSmsEntry>? = synchronized(capturedSmsEntries) {
        pruneCapturedSms(nowElapsedMs)
        if (messages.isEmpty()) return null
        val available = capturedSmsEntries.toMutableList()
        messages.map { text ->
            val normalized = text?.toString()?.let(::normalizeBody) ?: return null
            if (normalized.isEmpty()) return null
            available.firstOrNull { it.body == normalized }?.also { available.remove(it) } ?: return null
        }
    }

    internal fun consumeCapturedSms(used: List<CapturedSmsEntry>) = synchronized(capturedSmsEntries) {
        used.forEach { entry -> capturedSmsEntries.removeAll { it === entry } }
    }

    private fun recordCapturedSms(body: String, nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        val normalized = normalizeBody(body)
        if (normalized.isEmpty()) return
        synchronized(capturedSmsEntries) {
            pruneCapturedSms(nowElapsedMs)
            capturedSmsEntries.addLast(CapturedSmsEntry(normalized, nowElapsedMs))
            while (capturedSmsEntries.size > MAX_CAPTURED_SMS_ENTRIES) {
                capturedSmsEntries.removeFirst()
            }
        }
        onCapturedListener?.invoke()
    }

    private fun pruneCapturedSms(nowElapsedMs: Long) {
        capturedSmsEntries.removeAll { nowElapsedMs - it.atElapsedMs > CAPTURED_SMS_TTL_MS || nowElapsedMs < it.atElapsedMs }
    }

    private fun normalizeBody(body: String): String = body.replace("\r\n", "\n").trim()

    // Notification captures arrive with package-name senders (contain '.');
    // SMS captures carry sender IDs (e.g. HDFCBK-S) or phone numbers.
    // Buffer only transaction-like notification text, so promos/tips from the
    // expanded UPI package list don't accumulate verbatim in diagnostics.
    private val AMOUNT_HINT_REGEX = Regex(
        """(₹|rs\.?|inr)\s*[\d,]+(\.\d{1,2})?""",
        RegexOption.IGNORE_CASE
    )

    private fun recordUnrecognized(body: String, sender: String, timestampMs: Long, reason: String): Boolean {
        if (body.isBlank()) return false
        if (sender.equals("com.whatsapp", ignoreCase = true)) return false
        if (KharchaNotificationListenerService.OTP_REGEX.containsMatchIn(body)) return false
        if (sender.contains('.') && !AMOUNT_HINT_REGEX.containsMatchIn(body)) return false
        synchronized(unrecognizedBuffer) {
            unrecognizedBuffer.addLast(
                UnrecognizedCapture(
                    body = body,
                    sender = sender,
                    timestampMs = timestampMs,
                    recordedAtMs = System.currentTimeMillis(),
                    reason = reason
                )
            )
            while (unrecognizedBuffer.size > MAX_UNRECOGNIZED_ENTRIES) {
                unrecognizedBuffer.removeFirst()
            }
        }
        return true
    }

    // Durable queue boundary: only the two parser-miss seams in ingest call
    // this. Blank/OTP bodies never reach it (ingest head returns first);
    // WhatsApp and dot-sender notifications without an amount hint are
    // filtered by recordUnrecognized above and are NOT queued. SMS has no
    // sender allowlist, so any other parser miss is queued here (bounded,
    // InboxQueue) instead of vanishing. Booked transactions never carry bodies.
    private fun queueUnrecognized(context: Context, body: String, sender: String, timestampMs: Long, reason: String) {
        if (!recordUnrecognized(body, sender, timestampMs, reason)) return
        InboxQueue.enqueueUnrecognized(
            KharchaDb.getInstance(context.applicationContext).writableDatabase,
            sender,
            body,
            timestampMs
        )
    }

    fun getRecentUnrecognized(): List<UnrecognizedCapture> = synchronized(unrecognizedBuffer) {
        unrecognizedBuffer.toList()
    }

    fun clearUnrecognized() = synchronized(unrecognizedBuffer) {
        unrecognizedBuffer.clear()
    }

    private val BUILTIN_RULES = listOf(
        SmartRule("b1", RuleCondition.Contains("swiggy instamart"), "Groceries", "Swiggy Instamart", 10),
        SmartRule("b2", RuleCondition.Contains("zepto"), "Groceries", "Zepto", 10),
        SmartRule("b3", RuleCondition.Contains("blinkit"), "Groceries", "Blinkit", 10),
        SmartRule("b4", RuleCondition.Contains("swiggy"), "Food", "Swiggy", 5),
        SmartRule("b5", RuleCondition.Contains("zomato"), "Food", "Zomato", 5),
        SmartRule("b6", RuleCondition.Contains("netflix"), "Subscriptions", "Netflix", 8),
        SmartRule("b7", RuleCondition.Contains("spotify"), "Subscriptions", "Spotify", 8),
        SmartRule("b8", RuleCondition.Contains("uber"), "Travel", "Uber", 5),
        SmartRule("b9", RuleCondition.Contains("ola"), "Travel", "Ola", 5),
        SmartRule("b10", RuleCondition.Contains("amazon"), "Shopping", "Amazon", 4)
    )

    @Synchronized
    fun ingest(
        context: Context,
        body: String,
        sender: String,
        timestampMs: Long,
        isRealtime: Boolean = true
    ): StoredTransaction? {
        if (body.isBlank() || KharchaNotificationListenerService.OTP_REGEX.containsMatchIn(body)) {
            return null
        }
        val hit = try {
            parseCapture(body, sender, timestampMs)
        } catch (e: Exception) {
            queueUnrecognized(context, body, sender, timestampMs, "parse_error: ${e.message ?: e::class.java.simpleName}")
            return null
        }
        if (hit == null) {
            queueUnrecognized(context, body, sender, timestampMs, "unrecognized")
            return null
        }
        val db = KharchaDb.getInstance(context.applicationContext)
        val dedupePairs = db.queryRowsForDedupe(
            hit.payment.upiRef,
            hit.timestampMs,
            hit.contentHash.toString()
        )
        // checkCapture only dedupes LIVE rows (a deleted row re-captures there),
        // so enforce the deleted-row gate here: same ref or same content_hash
        // on a soft-deleted row must not resurrect on SMS rescan.
        val candidateRef = hit.payment.upiRef?.trim()?.takeIf { it.isNotEmpty() }
        val deletedMatch = dedupePairs.any { (_, row) ->
            row.isDeleted && (
                (candidateRef != null &&
                    row.upiRef?.trim()?.equals(candidateRef, ignoreCase = true) == true) ||
                    row.contentHash == hit.contentHash
                )
        }
        if (deletedMatch) {
            if (isRealtime) {
                recordCapturedSms(body)
            }
            return null
        }
        val existingRows = dedupePairs.map { it.second }

        val decision = checkCapture(
            candidateRef = hit.payment.upiRef,
            amountPaise = hit.payment.amountPaise,
            isIncome = hit.payment.isIncome,
            txnMs = hit.timestampMs,
            candidateHash = hit.contentHash,
            existing = existingRows
        )

        return when (decision) {
            is CaptureDecision.Skip -> {
                val ref = hit.payment.upiRef
                if (decision.backfillRef && ref != null) {
                    val targetId = dedupePairs.firstOrNull { (_, row) ->
                        !row.isDeleted &&
                        row.amountPaise == hit.payment.amountPaise &&
                            row.isIncome == hit.payment.isIncome &&
                            row.upiRef == null
                    }?.first
                    if (targetId != null) {
                        db.backfillUpiRef(targetId, ref)
                    }
                }
                if (isRealtime) {
                    recordCapturedSms(body)
                }
                null
            }
            is CaptureDecision.Insert -> {
                val ruleMatch = applySmartRules(hit.payment.merchant, BUILTIN_RULES)
                val merchant = ruleMatch?.normalizedMerchant ?: hit.payment.merchant
                // Own-transfer legs must store category "Transfer": JS spend /
                // income filters key on it, so a rule category (or "Other")
                // would count both legs as real money movement.
                val isTransfer = hit.payment.paymentMethod?.trim()?.equals("TRANSFER", ignoreCase = true) == true
                val category = when {
                    isTransfer -> "Transfer"
                    hit.payment.isIncome -> "Income"
                    else -> ruleMatch?.category ?: "Other"
                }
                val row = StoredTransaction(
                    id = 0L,
                    amountPaise = hit.payment.amountPaise,
                    merchant = merchant,
                    category = category,
                    isIncome = hit.payment.isIncome,
                    upiRef = hit.payment.upiRef,
                    balancePaise = hit.payment.balancePaise,
                    accountMask = hit.payment.accountMask,
                    bankName = hit.payment.bankName,
                    needsReview = hit.payment.needsReview,
                    paymentMethod = hit.payment.paymentMethod,
                    note = hit.payment.note,
                    sender = hit.sender,
                    timestampMs = hit.timestampMs,
                    contentHash = hit.contentHash.toString(),
                    isDeleted = false
                )
                val id = try {
                    db.insertTransaction(row)
                } catch (_: SQLiteConstraintException) {
                    // Unique content_hash already present (live or deleted).
                    if (isRealtime) {
                        recordCapturedSms(body)
                    }
                    return null
                }
                if (isRealtime) {
                    recordCapturedSms(body)
                }
                row.copy(id = id)
            }
        }
    }
}
