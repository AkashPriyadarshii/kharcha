package io.kharcha.engine

import android.content.Context
import android.content.res.Resources
import android.database.sqlite.SQLiteConstraintException
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.PackageManagerCompat
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import uniffi.kharcha_core.CaptureDecision
import uniffi.kharcha_core.CaptureChannel
import uniffi.kharcha_core.CaptureInput
import uniffi.kharcha_core.CaptureInputV2
import uniffi.kharcha_core.EvidencePolicy
import uniffi.kharcha_core.ExistingRow
import uniffi.kharcha_core.ParseOutcome
import uniffi.kharcha_core.ParsedTransaction
import uniffi.kharcha_core.RuleTx
import uniffi.kharcha_core.SmartRule
import uniffi.kharcha_core.UserAction
import uniffi.kharcha_core.applySmartRules
import uniffi.kharcha_core.builtinSmartRules
import uniffi.kharcha_core.checkCapture
import uniffi.kharcha_core.evaluateUserRules
import uniffi.kharcha_core.parseCaptureOutcomeV2
import uniffi.kharcha_core.parseCaptureOutcomes
import uniffi.kharcha_core.senderTrustClass

data class IngestOutcome(
    val transaction: StoredTransaction?,
    val matchedRuleId: String?,
    val blocked: Boolean
)

data class UnrecognizedCapture(
    val body: String,
    val sender: String,
    val timestampMs: Long,
    val recordedAtMs: Long,
    val reason: String,
    val kind: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "body" to body,
        "sender" to sender,
        "timestampMs" to timestampMs,
        "recordedAtMs" to recordedAtMs,
        "reason" to reason,
        "kind" to kind
    )
}

/**
 * Read-only capture health snapshot for the settings screens
 * (JS `getCaptureHealth`): listener bound state + battery-optimization
 * exemption. Plain data so the pure UI mapping stays JVM-testable.
 */
data class CaptureHealth(
    val listenerRunning: Boolean,
    val batteryExempt: Boolean
)

object KharchaCapturePipeline {

    internal class CapturedSmsEntry(
        val body: String,
        val atElapsedMs: Long
    )

    private const val CAPTURED_SMS_TTL_MS = 10 * 60_000L
    private const val MAX_CAPTURED_SMS_ENTRIES = 50
    private const val MAX_UNRECOGNIZED_ENTRIES = 50

    /** Maximum clock lead accepted at ingest; larger/future-invalid -> now. */
    internal const val TIMESTAMP_FUTURE_TOLERANCE_MS = 120_000L
    private const val RULES_PREFS_NAME = "kharcha_engine"
    private const val RULES_PREF_KEY = "kharcha_rules_json"
    private const val RULE_USAGE_PREF_PREFIX = "rule_usage:"
    // Builtin gate contract: boolean pref `system_rule_enabled_<id>` in the
    // `kharcha_engine` prefs file, where <id> is the builtin rule id
    // (`b1`..`b10`). Absent pref means enabled (default true), matching the
    // pre-gate unconditional pass. JS writes it via setSystemRuleEnabled.
    internal const val SYSTEM_RULE_ENABLED_PREF_PREFIX = "system_rule_enabled_"

    private val rulePrefsLock = Any()

    // K1: sender trust is a pure function of the sender string and senders
    // repeat heavily in a drain, so cache it (bounded LRU). Failures are
    // never cached: a throw propagates to the caller's fail-closed queue.
    private const val MAX_CACHED_SENDER_TRUST = 256

    private val senderTrustCache = object : LinkedHashMap<String, String>(MAX_CACHED_SENDER_TRUST, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_CACHED_SENDER_TRUST
    }

    private fun trustClassCached(sender: String): String {
        synchronized(senderTrustCache) {
            senderTrustCache[sender]?.let { return it }
        }
        val trust = senderTrustClass(sender)
        synchronized(senderTrustCache) {
            senderTrustCache[sender] = trust
        }
        return trust
    }

    /**
     * Booking-authority gate shared by single + batch ingest: bank/commercial
     * pass; blank sender is absent noise (false, no queue); untrusted/unknown/
     * error are queued as sender_trust and never book. Returns true to parse.
     */
    private fun passesSenderTrust(context: Context, body: String, sender: String, safeTimestampMs: Long): Boolean {
        if (sender.isBlank()) return false
        val trust = try {
            trustClassCached(sender)
        } catch (e: Exception) {
            // Fail closed, but keep the miss reviewable.
            queueUnrecognized(context, body, sender, safeTimestampMs, "sender_trust:error: ${e.message ?: e::class.java.simpleName}", kind = "sender_trust")
            return false
        }
        return when (trust) {
            "bank", "commercial" -> true
            "untrusted" -> {
                queueUnrecognized(context, body, sender, safeTimestampMs, "sender_trust:untrusted", kind = "sender_trust")
                false
            }
            else -> {
                queueUnrecognized(context, body, sender, safeTimestampMs, "sender_trust:unknown:$trust", kind = "sender_trust")
                false
            }
        }
    }

    /** Ingest-side timestamp invariant: zero/negative/too-far-future -> now. */
    internal fun clampIngestTimestampMs(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): Long =
        when {
            timestampMs <= 0L -> nowMs
            timestampMs > nowMs + TIMESTAMP_FUTURE_TOLERANCE_MS -> nowMs
            else -> timestampMs
        }

    private val capturedSmsEntries = ArrayDeque<CapturedSmsEntry>()
    private val unrecognizedBuffer = ArrayDeque<UnrecognizedCapture>()

    @Volatile
    private var onCapturedListener: (() -> Unit)? = null

    internal fun setOnCapturedListener(listener: (() -> Unit)?) {
        onCapturedListener = listener
    }

    // Realtime card-bill persistence bumps this revision and notifies the
    // registered listener (the Expo module re-emits it as an event), so a
    // foregrounded JS store can refresh its cardBills slice instead of
    // serving the stale hydrate copy. Drain persists stay silent: the JS
    // drain path already refreshes bills/hydrates after its scan.
    private val _cardBillRevision = MutableStateFlow(0L)
    val cardBillRevisions: StateFlow<Long> = _cardBillRevision.asStateFlow()

    @Volatile
    private var onCardBillChangedListener: ((Long) -> Unit)? = null

    internal fun setOnCardBillChangedListener(listener: ((Long) -> Unit)?) {
        onCardBillChangedListener = listener
    }

    internal fun currentCardBillRevision(): Long = _cardBillRevision.value

    fun noteCardBillChanged() {
        val revision = _cardBillRevision.updateAndGet { it + 1L }
        val listener = onCardBillChangedListener ?: return
        // A JS-event emitter failure must never break capture.
        runCatching { listener.invoke(revision) }
    }

    // Same contract as the card-bill revision above, for realtime
    // transaction inserts: live capture persists natively with no JS save,
    // so the Expo module re-emits this as an event and the JS store
    // hydrates. Drain persists stay silent (isRealtime = false): the JS
    // drain path already hydrates after its scan.
    private val _transactionRevision = MutableStateFlow(0L)
    val transactionRevisions: StateFlow<Long> = _transactionRevision.asStateFlow()

    @Volatile
    private var onTransactionChangedListener: ((Long) -> Unit)? = null

    @Volatile
    private var onLiveTransactionInsertedListener: ((Context, StoredTransaction) -> Unit)? = null

    fun setOnLiveTransactionInsertedListener(listener: ((Context, StoredTransaction) -> Unit)?) {
        onLiveTransactionInsertedListener = listener
    }

    private fun notifyLiveTransactionInserted(context: Context, row: StoredTransaction) {
        val listener = onLiveTransactionInsertedListener ?: return
        runCatching { listener.invoke(context.applicationContext, row) }
    }

    internal fun setOnTransactionChangedListener(listener: ((Long) -> Unit)?) {
        onTransactionChangedListener = listener
    }

    fun noteTransactionChanged() {
        val revision = _transactionRevision.updateAndGet { it + 1L }
        val listener = onTransactionChangedListener ?: return
        // A JS-event emitter failure must never break capture.
        runCatching { listener.invoke(revision) }
    }

    private val _unrecognizedRevision = MutableStateFlow(0L)
    val unrecognizedRevisions: StateFlow<Long> = _unrecognizedRevision.asStateFlow()

    fun noteUnrecognizedChanged() {
        _unrecognizedRevision.updateAndGet { it + 1L }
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

    /**
     * §1c re-validation only: core already builds the snippet (≤120 scalars,
     * single-line). Kotlin takes codepoint-wise (never String.take, which can
     * split surrogates) and maps blank to null; None stays NULL in DB.
     */
    internal fun sanitizeEvidenceSnippet(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val sb = StringBuilder()
        var codePoints = 0
        var i = 0
        while (i < raw.length && codePoints < 120) {
            val cp = raw.codePointAt(i)
            sb.appendCodePoint(cp)
            i += Character.charCount(cp)
            codePoints++
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    private fun recordUnrecognized(body: String, sender: String, timestampMs: Long, reason: String, kind: String? = null): Boolean {
        if (body.isBlank()) return false
        if (sender.equals("com.whatsapp", ignoreCase = true)) return false
        if (KharchaNotificationListenerService.OTP_REGEX.containsMatchIn(body)) return false
        if (isAndroidRedactedContent(body)) return false
        if (sender.contains('.') && !AMOUNT_HINT_REGEX.containsMatchIn(body)) return false
        synchronized(unrecognizedBuffer) {
            unrecognizedBuffer.addLast(
                UnrecognizedCapture(
                    body = body,
                    sender = sender,
                    timestampMs = clampIngestTimestampMs(timestampMs),
                    recordedAtMs = System.currentTimeMillis(),
                    reason = reason,
                    kind = kind
                )
            )
            while (unrecognizedBuffer.size > MAX_UNRECOGNIZED_ENTRIES) {
                unrecognizedBuffer.removeFirst()
            }
        }
        return true
    }

    // Durable queue boundary: only the two parser-miss seams in ingest call
    // this. Blank/OTP/Android-redacted bodies never reach it (ingest head returns first);
    // WhatsApp and dot-sender notifications without an amount hint are
    // filtered by recordUnrecognized above and are NOT queued. SMS has no
    // sender allowlist, so any other parser miss is queued here (bounded,
    // InboxQueue) instead of vanishing. Booked transactions never carry bodies.
    private fun queueUnrecognized(context: Context, body: String, sender: String, timestampMs: Long, reason: String, kind: String? = null) {
        val safeTimestampMs = clampIngestTimestampMs(timestampMs)
        if (!recordUnrecognized(body, sender, safeTimestampMs, reason, kind)) return
        val db = KharchaDb.getInstance(context.applicationContext)
        val inboxId = InboxQueue.enqueueUnrecognized(
            db.writableDatabase,
            sender,
            body,
            safeTimestampMs
        )
        // v7: persist outcome kind/reason on the queued row (existing dedupe
        // key (sender, body, received_ms) governs re-enqueue; a rescan
        // re-stamps the same kind/reason on the existing row). Persist even
        // when kind is null so reason is never in-memory-only.
        if (inboxId > 0L) {
            db.setInboxOutcome(inboxId, kind, reason)
            noteUnrecognizedChanged()
        }
    }

    /**
     * Log-free error queue for realtime executor boundaries (K5/MEDIUM-1):
     * queue the capture as a parse error without logging its body or any
     * exception text. Swallows its own failures: the executor must not die.
     */
    internal fun queueRealtimeError(context: Context, body: String, sender: String, timestampMs: Long) {
        runCatching {
            queueUnrecognized(
                context.applicationContext, body, sender, timestampMs,
                "parse_error:realtime", kind = "parse_error"
            )
        }
    }

    fun getRecentUnrecognized(): List<UnrecognizedCapture> = synchronized(unrecognizedBuffer) {
        unrecognizedBuffer.toList()
    }

    fun clearUnrecognized() = synchronized(unrecognizedBuffer) {
        unrecognizedBuffer.clear()
    }

    // ---- Read-only settings/status surface (settings-tracking +
    // settings-sms-checkup). Queries and snapshots only: nothing here writes
    // prefs, DB rows or capture state.

    /**
     * Capture health snapshot (JS `getCaptureHealth`): whether the
     * notification listener is actually bound and whether the app is exempt
     * from battery optimization.
     */
    fun captureHealth(appContext: Context): CaptureHealth {
        val powerManager = appContext.applicationContext
            .getSystemService(Context.POWER_SERVICE) as? PowerManager
        return CaptureHealth(
            listenerRunning = KharchaNotificationListenerService.isBound(),
            batteryExempt = powerManager?.isIgnoringBatteryOptimizations(appContext.packageName) ?: false
        )
    }

    /**
     * Unused-app-restrictions status (JS `getUnusedAppRestrictionsStatus`).
     * Values are androidx.core's `UnusedAppRestrictionsConstants`; -1 means
     * unavailable (no context/feature or a failed future), as in JS.
     */
    fun unusedAppRestrictionsStatus(appContext: Context): Int = try {
        PackageManagerCompat.getUnusedAppRestrictionsStatus(appContext).get()
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        -1
    } catch (_: Exception) {
        -1
    }

    /** Newest scan record, or null when no scan has run (JS `getLatestScanRecord`). */
    fun latestScanRecord(appContext: Context): ScanRecord? =
        ScanRecords.latestScanRecord(
            KharchaDb.getInstance(appContext.applicationContext).writableDatabase
        )

    /** Newest-first scan history; [ScanRecords] clamps the limit (JS `getScanHistory`). */
    fun scanHistory(appContext: Context, limit: Int): List<ScanRecord> =
        ScanRecords.scanHistory(
            KharchaDb.getInstance(appContext.applicationContext).writableDatabase,
            limit
        )

    /** Packages the notification listener treats as payment alert sources. */
    fun trackedAppPackages(): List<String> =
        KharchaNotificationListenerService.DEFAULT_UPI_PACKAGES.sorted()

    /** Store validated enabled rules JSON natively; blank resets to `[]`. */
    fun setNativeRulesJson(appContext: Context, json: String) {
        val payload = json.ifBlank { "[]" }
        synchronized(rulePrefsLock) {
            prefs(appContext).edit().putString(RULES_PREF_KEY, payload).apply()
        }
    }

    fun storedRulesJson(appContext: Context): String =
        prefs(appContext).getString(RULES_PREF_KEY, "[]")?.takeIf { it.isNotBlank() } ?: "[]"

    /** Live receiver/listener seam: local rules + native per-rule usage. */
    fun ingestLive(
        appContext: Context,
        body: String,
        sender: String,
        timestampMs: Long,
        isPackageSender: Boolean = false
    ): IngestOutcome {
        val outcome = ingest(
            context = appContext,
            body = body,
            sender = sender,
            timestampMs = timestampMs,
            isRealtime = true,
            rulesJson = storedRulesJson(appContext),
            isPackageSender = isPackageSender
        )
        outcome.matchedRuleId?.takeIf { it.isNotBlank() }?.let { incrementRuleUsage(appContext, it) }
        return outcome
    }

    private fun prefs(appContext: Context) =
        appContext.applicationContext.getSharedPreferences(RULES_PREFS_NAME, Context.MODE_PRIVATE)

    private fun incrementRuleUsage(appContext: Context, ruleId: String) = synchronized(rulePrefsLock) {
        val sharedPrefs = prefs(appContext)
        val key = "$RULE_USAGE_PREF_PREFIX$ruleId"
        val next = sharedPrefs.getLong(key, 0L).let { if (it == Long.MAX_VALUE) it else it + 1L }
        sharedPrefs.edit().putLong(key, next).apply()
    }

    /**
     * Live-only rule-match counts from [incrementRuleUsage], keyed by rule id.
     * Incremented only in [ingestLive]; the SMS drain bumps JS-side usage from
     * its own matchedRuleIds and never writes these prefs, so reading them
     * here cannot double-count drain matches.
     */
    fun getLiveRuleUsage(appContext: Context): Map<String, Long> {
        val out = linkedMapOf<String, Long>()
        for ((key, value) in prefs(appContext).all) {
            if (!key.startsWith(RULE_USAGE_PREF_PREFIX)) continue
            val ruleId = key.removePrefix(RULE_USAGE_PREF_PREFIX)
            if (ruleId.isBlank()) continue
            val count = (value as? Number)?.toLong() ?: continue
            if (count > 0L) out[ruleId] = count
        }
        return out
    }

    /** Canonical builtin suffix (`b1`..`b10`); accepts a full JS system id too. */
    private fun canonicalSystemRuleKey(key: String): String? {
        val suffix = key.trim().removePrefix("system-builtin-")
        return suffix.takeIf { id -> BUILTIN_RULES.any { it.id == id } }
    }

    fun setSystemRuleEnabled(appContext: Context, key: String, enabled: Boolean) {
        val canonical = canonicalSystemRuleKey(key) ?: return
        synchronized(rulePrefsLock) {
            prefs(appContext).edit()
                .putBoolean("$SYSTEM_RULE_ENABLED_PREF_PREFIX$canonical", enabled)
                .apply()
        }
    }

    private const val SYSTEM_RULE_IDS_MIGRATED_KEY = "system_rule_ids_migrated_v04"

    private val LEGACY_BUILTIN_ID_TO_CORE: Map<String, String> = mapOf(
        "b2" to "b5", // zepto
        "b3" to "b4", // blinkit
        "b4" to "b2", // swiggy
        "b5" to "b3", // zomato
        "b6" to "b8", // netflix
        "b7" to "b9", // spotify
        "b8" to "b6", // uber
        "b9" to "b7", // ola
    )

    private fun enabledBuiltinRules(appContext: Context): List<SmartRule> {
        val sharedPrefs = prefs(appContext)
        if (!sharedPrefs.getBoolean(SYSTEM_RULE_IDS_MIGRATED_KEY, false)) {
            val snapshot = LEGACY_BUILTIN_ID_TO_CORE.mapValues { (oldId, _) ->
                if (sharedPrefs.contains("$SYSTEM_RULE_ENABLED_PREF_PREFIX$oldId")) {
                    sharedPrefs.getBoolean("$SYSTEM_RULE_ENABLED_PREF_PREFIX$oldId", true)
                } else {
                    null
                }
            }
            val editor = sharedPrefs.edit()
            snapshot.forEach { (oldId, value) ->
                val newId = LEGACY_BUILTIN_ID_TO_CORE[oldId] ?: return@forEach
                if (value != null) editor.putBoolean("$SYSTEM_RULE_ENABLED_PREF_PREFIX$newId", value)
            }
            editor.putBoolean(SYSTEM_RULE_IDS_MIGRATED_KEY, true).apply()
        }
        return BUILTIN_RULES.filter {
            sharedPrefs.getBoolean("$SYSTEM_RULE_ENABLED_PREF_PREFIX${it.id}", true)
        }
    }

    /**
     * Android 15 can replace OTP-bearing notification content with a
     * localized `redacted_notification_message`. Detect that system marker
     * (plus its English placeholder); redacted bodies are skipped entirely,
     * never sent to inbox. SMS_RECEIVED remains the primary SMS path.
     */
    // K1: the system marker + English fallbacks are process-stable, so
    // resolve once instead of a getIdentifier lookup per message. A failed
    // system-marker resolution is NOT cached (retried next call, as before);
    // only a successfully resolved non-blank system marker populates this.
    @Volatile
    private var cachedRedactedMarkers: List<String>? = null

    private val redactedMarkersLock = Any()

    private fun redactedMarkers(): List<String> {
        cachedRedactedMarkers?.let { return it }
        return synchronized(redactedMarkersLock) {
            cachedRedactedMarkers?.let { return it }
            val markers = mutableListOf("sensitive notification content hidden", "hidden sensitive notification content")
            val systemMarker = runCatching {
                val resources = Resources.getSystem()
                val id = resources.getIdentifier("redacted_notification_message", "string", "android")
                if (id != 0) resources.getString(id) else null
            }.getOrNull()
            if (!systemMarker.isNullOrBlank()) markers.add(systemMarker)
            val normalized = markers.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            if (!systemMarker.isNullOrBlank()) {
                cachedRedactedMarkers = normalized
            }
            normalized
        }
    }

    fun isAndroidRedactedContent(text: String): Boolean {
        if (text.isBlank()) return false
        val normalized = text.lowercase(Locale.ROOT)
        return redactedMarkers().any { normalized.contains(it) }
    }

    private val BUILTIN_RULES: List<SmartRule> by lazy { builtinSmartRules() }

    /**
     * Card-bill persist with fail-closed queueing (K5/MEDIUM-1): an FFI/DB
     * throw queues the body as a parse error instead of propagating out of
     * ingest. Static reason token only — never exception text or bodies.
     */
    private fun insertCardBillGuarded(
        context: Context,
        body: String,
        sender: String,
        safeTimestampMs: Long,
        outcome: ParseOutcome,
        isRealtime: Boolean
    ): IngestOutcome {
        val none = IngestOutcome(null, null, false)
        val cb = outcome.cardBill
        try {
            KharchaDb.getInstance(context.applicationContext).insertCardBill(
                StoredCardBill(
                    id = 0L,
                    sender = sender,
                    bankName = cb?.bankName,
                    accountMask = cb?.accountMask,
                    totalDuePaise = cb?.totalDuePaise,
                    minDuePaise = cb?.minDuePaise,
                    dueMs = cb?.dueMs,
                    receivedMs = safeTimestampMs
                )
            )
        } catch (_: Exception) {
            queueUnrecognized(context, body, sender, safeTimestampMs, "parse_error:card_bill", kind = "parse_error")
            return none
        }
        if (isRealtime) {
            noteCardBillChanged()
            recordCapturedSms(body)
        }
        return none
    }

    // Drain passes JS-validated enabled rules explicitly. Live receiver /
    // listener calls use [ingestLive], which reads locally-stored rules JSON.
    // Both use this same builtin-first + Rust evaluateUserRules pipeline.
    @Synchronized
    fun ingest(
        context: Context,
        body: String,
        sender: String,
        timestampMs: Long,
        isRealtime: Boolean = true,
        rulesJson: String = "[]",
        isPackageSender: Boolean = false
    ): IngestOutcome {
        val none = IngestOutcome(null, null, false)
        if (body.isBlank() || KharchaNotificationListenerService.OTP_REGEX.containsMatchIn(body) || isAndroidRedactedContent(body)) {
            return none
        }
        val safeTimestampMs = clampIngestTimestampMs(timestampMs)
        // Booking-authority gate (K2-trust). SMS/DLT senders (live receiver and
        // provider drain) must be bank/commercial before parse or insert.
        // Notification senders are Android package names from the allowlisted
        // listener (KharchaNotificationListenerService.ingestNotification);
        // they are not DLT sender IDs and pass isPackageSender = true to skip
        // this gate. Core exposes bank/commercial/untrusted only: a blank
        // sender is "untrusted" there, treated here as absent noise (no parse,
        // no queue). Non-blank untrusted senders stay visible in the pending
        // inbox queue with a trust reason, never in the ledger.
        if (!isPackageSender && !passesSenderTrust(context, body, sender, safeTimestampMs)) {
            return none
        }
        val outcome = try {
            val channel = if (isPackageSender) {
                CaptureChannel.Notification(`package` = sender, title = "", bigText = "")
            } else {
                CaptureChannel.Sms
            }
            parseCaptureOutcomeV2(
                CaptureInputV2(
                    body = body,
                    sender = sender,
                    timestampMs = safeTimestampMs,
                    channel = channel,
                    evidencePolicy = EvidencePolicy.REDACTED_ONLY,
                ),
            )
        } catch (e: Exception) {
            queueUnrecognized(context, body, sender, safeTimestampMs, "parse_error: ${e.message ?: e::class.java.simpleName}", kind = "parse_error")
            return none
        }
        // Structured outcome (§1b closed kinds). Core parity: for
        // debit/credit, outcome.payment is the legacy parseCapture result,
        // so booking below reads payment fields verbatim (never re-derived).
        when (outcome.kind) {
            "card_bill" -> {
                return insertCardBillGuarded(context, body, sender, safeTimestampMs, outcome, isRealtime)
            }
            "upcoming", "financial_unparsed" -> {
                val primary = outcome.reviewReasons.firstOrNull()?.takeIf { it.isNotBlank() }
                    ?: outcome.infoReasons.firstOrNull()?.takeIf { it.isNotBlank() }
                    ?: "unknown"
                queueUnrecognized(
                    context, body, sender, safeTimestampMs,
                    "parse_outcome:${outcome.kind}:$primary",
                    kind = outcome.kind
                )
                return none
            }
            "non_financial" -> {
                if (isRealtime) {
                    recordCapturedSms(body)
                }
                return none
            }
            "debit", "credit" -> Unit
            else -> {
                val primary = outcome.reviewReasons.firstOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"
                queueUnrecognized(
                    context, body, sender, safeTimestampMs,
                    "parse_outcome:${outcome.kind}:$primary",
                    kind = outcome.kind
                )
                return none
            }
        }
        val hit = outcome.payment
        if (hit == null) {
            // Defensive: debit/credit without a payment breaks the core
            // invariant; keep the miss reviewable instead of booking.
            val primary = outcome.reviewReasons.firstOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"
            queueUnrecognized(
                context, body, sender, safeTimestampMs,
                "parse_outcome:${outcome.kind}:$primary",
                kind = outcome.kind
            )
            return none
        }
        return processPayment(context, body, sender, outcome, hit, rulesJson, isRealtime).outcome
    }

    private data class PaymentProcessingResult(
        val outcome: IngestOutcome,
        val stagedIndex: Int = -1
    )

    // K4 chunk dedupe pool: prefetched DB rows (stagedIndex -1, real id) plus
    // rows staged by earlier items in the same chunk (stagedIndex >= 0, id 0
    // until the chunk batch insert assigns one). Kept recency-ordered
    // (timestamp_ms DESC) so the first window match decides, as in the
    // per-candidate queryRowsForDedupe ordering.
    private class DedupePoolEntry(
        var id: Long,
        val row: ExistingRow,
        var stagedIndex: Int = -1
    )

    private class ChunkWriteContext(
        val pool: MutableList<DedupePoolEntry>,
        val stagedTxs: MutableList<StoredTransaction> = mutableListOf(),
        val deferredBackfills: MutableList<Pair<DedupePoolEntry, String>> = mutableListOf()
    )

    // Shared payment path for single ingest() and batch ingestBatch():
    // dedupe gate, checkCapture decision exactly as the single path, then
    // builtin-first + user-rule enrichment before insert.
    private fun processPayment(
        context: Context,
        body: String,
        sender: String,
        outcome: ParseOutcome,
        hit: ParsedTransaction,
        rulesJson: String,
        isRealtime: Boolean,
        chunk: ChunkWriteContext? = null
    ): PaymentProcessingResult {
        val none = IngestOutcome(null, null, false)
        val safeHitTimestampMs = clampIngestTimestampMs(hit.timestampMs)
        val db = KharchaDb.getInstance(context.applicationContext)
        // Single path: per-candidate dedupe query as before. Batch path: the
        // chunk-window prefetch filtered per candidate to that same query's
        // semantics (window ±5min OR ref nocase OR hash), pool order kept.
        val dedupePairs: List<Pair<DedupePoolEntry, ExistingRow>> = if (chunk == null) {
            val singlePairs = try {
                db.queryRowsForDedupe(
                    hit.payment.upiRef,
                    safeHitTimestampMs,
                    hit.contentHash.toString()
                )
            } catch (_: Exception) {
                queueUnrecognized(context, body, sender, safeHitTimestampMs, "parse_error:dedupe_query", kind = "parse_error")
                return PaymentProcessingResult(none)
            }
            singlePairs.map { (id, row) -> DedupePoolEntry(id, row) to row }
        } else {
            val candidateRefRaw = hit.payment.upiRef
            val candidateHashStr = hit.contentHash.toString()
            chunk.pool.filter { entry ->
                val row = entry.row
                (row.txnMs in (safeHitTimestampMs - 300_000L)..(safeHitTimestampMs + 300_000L)) ||
                    (!candidateRefRaw.isNullOrBlank() && row.upiRef != null && row.upiRef.equals(candidateRefRaw, ignoreCase = true)) ||
                    (candidateHashStr.isNotBlank() && candidateHashStr != "0" && row.contentHash?.toString() == candidateHashStr)
            }.map { entry -> entry to entry.row }
        }
        val existingRows = dedupePairs.map { it.second }

        val decision = try {
            checkCapture(
                candidateRef = hit.payment.upiRef,
                amountPaise = hit.payment.amountPaise,
                isIncome = hit.payment.isIncome,
                txnMs = safeHitTimestampMs,
                candidateHash = hit.contentHash,
                existing = existingRows
            )
        } catch (_: Exception) {
            queueUnrecognized(context, body, sender, safeHitTimestampMs, "parse_error:check_capture", kind = "parse_error")
            return PaymentProcessingResult(none)
        }

        return when (decision) {
            is CaptureDecision.SkipDeleted -> {
                if (isRealtime) {
                    recordCapturedSms(body)
                }
                PaymentProcessingResult(none)
            }
            is CaptureDecision.Skip -> {
                val ref = hit.payment.upiRef
                if (decision.backfillRef && ref != null) {
                    val targetEntry = dedupePairs.firstOrNull { (_, row) ->
                        !row.isDeleted &&
                        row.amountPaise == hit.payment.amountPaise &&
                            row.isIncome == hit.payment.isIncome &&
                            row.upiRef == null
                    }?.first
                    if (targetEntry != null) {
                        if (chunk == null) {
                            db.backfillUpiRef(targetEntry.id, ref)
                            if (isRealtime) {
                                noteTransactionChanged()
                            }
                        } else {
                            // Staged targets have no DB id until the chunk
                            // batch insert; defer the write but update the
                            // pool row now so later chunk items dedupe
                            // against the backfilled ref.
                            chunk.deferredBackfills.add(targetEntry to ref)
                            targetEntry.row.upiRef = ref
                        }
                    }
                }
                if (isRealtime) {
                    recordCapturedSms(body)
                }
                PaymentProcessingResult(none)
            }
            is CaptureDecision.Insert -> {
                // Builtin order: BUILTIN_RULES run FIRST on the parsed payment
                // (merchant contains-match -> category + normalized merchant).
                // User rules run AFTER that enrichment, before insert, so a
                // user setCategory/renameMerchant wins as the later write and
                // user category conditions see the builtin-derived category.
                // Empty rulesJson short-circuits inside the evaluator, keeping
                // builtin-only behaviour identical to before this slice.
                // Builtins are gated per-rule by the
                // `system_rule_enabled_<id>` prefs (default true).
                val ruleMatch = try {
                    applySmartRules(hit.payment.merchant, enabledBuiltinRules(context))
                } catch (_: Exception) {
                    queueUnrecognized(context, body, sender, safeHitTimestampMs, "parse_error:smart_rules", kind = "parse_error")
                    return PaymentProcessingResult(none)
                }
                val builtinMerchant = ruleMatch?.normalizedMerchant ?: hit.payment.merchant
                // Own-transfer legs must store category "Transfer": JS spend /
                // income filters key on it, so a rule category (or "Other")
                // would count both legs as real money movement. That structural
                // guard also wins over a user setCategory below (rename and
                // blockSave still apply to transfer legs).
                val isTransfer = hit.payment.paymentMethod?.trim()?.equals("TRANSFER", ignoreCase = true) == true
                val builtinCategory = when {
                    isTransfer -> "Transfer"
                    hit.payment.isIncome -> "Income"
                    else -> ruleMatch?.category ?: "Other"
                }
                val userMatch = try {
                    val userRules = UserRuleJson.parse(rulesJson)
                    if (userRules.isEmpty()) {
                        null
                    } else {
                        evaluateUserRules(
                            userRules,
                            RuleTx(
                                merchant = builtinMerchant,
                                amountPaise = hit.payment.amountPaise,
                                isIncome = hit.payment.isIncome,
                                paymentMethod = hit.payment.paymentMethod.orEmpty(),
                                sender = hit.sender,
                                note = hit.payment.note,
                                category = builtinCategory,
                                bank = hit.payment.bankName,
                                mask = hit.payment.accountMask,
                            ),
                        )
                    }
                } catch (e: Exception) {
                    android.util.Log.w("KharchaPipeline", "evaluateUserRules failed open", e)
                    null
                }
                val isBlocked = userMatch?.actions?.any { it is UserAction.BlockSave } == true
                if (isBlocked) {
                    // User-intentional block, not a parser miss: skip insert
                    // AND skip the unrecognized inbox queue.
                    PaymentProcessingResult(IngestOutcome(null, userMatch?.ruleId, blocked = true))
                } else {
                    var merchantOverride: String? = null
                    var categoryOverride: String? = null
                    userMatch?.actions?.forEach { action ->
                        when (action) {
                            is UserAction.SetCategory -> categoryOverride = action.category
                            is UserAction.RenameMerchant -> merchantOverride = action.name
                            UserAction.BlockSave -> Unit
                        }
                    }
                    val merchant = merchantOverride ?: builtinMerchant
                    val category = when {
                        isTransfer -> "Transfer"
                        categoryOverride != null -> categoryOverride
                        else -> builtinCategory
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
                        timestampMs = safeHitTimestampMs,
                        contentHash = hit.contentHash.toString(),
                        isDeleted = false,
                        evidenceSnippet = sanitizeEvidenceSnippet(outcome.evidenceSnippet),
                        outcomeKind = outcome.kind,
                        confidence = outcome.confidence,
                        reviewReason = outcome.reviewReasons.firstOrNull(),
                        groupId = null
                    )
                    if (chunk != null) {
                        // Batch path: stage for the chunk's single
                        // insertTransactionsBatch and expose the row to later
                        // chunk items via the dedupe pool (recency-ordered).
                        val stagedIndex = chunk.stagedTxs.size
                        chunk.stagedTxs.add(row)
                        val poolEntry = DedupePoolEntry(
                            id = 0L,
                            row = ExistingRow(
                                row.upiRef,
                                row.amountPaise,
                                row.isIncome,
                                row.timestampMs,
                                false,
                                row.contentHash.toULongOrNull()
                            ),
                            stagedIndex = stagedIndex
                        )
                        val insertAt = chunk.pool.indexOfFirst { it.row.txnMs < poolEntry.row.txnMs }
                        if (insertAt == -1) {
                            chunk.pool.add(poolEntry)
                        } else {
                            chunk.pool.add(insertAt, poolEntry)
                        }
                        return PaymentProcessingResult(
                            IngestOutcome(null, userMatch?.ruleId, blocked = false),
                            stagedIndex = stagedIndex
                        )
                    }
                    val id = try {
                        db.insertTransaction(row)
                    } catch (_: SQLiteConstraintException) {
                        // Unique content_hash already present (live or deleted).
                        if (isRealtime) {
                            recordCapturedSms(body)
                        }
                        return PaymentProcessingResult(IngestOutcome(null, userMatch?.ruleId, blocked = false))
                    }
                    if (isRealtime) {
                        val saved = row.copy(id = id)
                        noteTransactionChanged()
                        recordCapturedSms(body)
                        notifyLiveTransactionInserted(context, saved)
                    }
                    PaymentProcessingResult(IngestOutcome(row.copy(id = id), userMatch?.ruleId, blocked = false))
                }
            }
        }
    }

    internal const val DRAIN_CHUNK_SIZE = 250

    data class DrainCaptureInput(
        val body: String,
        val sender: String,
        val timestampMs: Long
    )

    /**
     * Batch drain (K3): one parseCaptureOutcomes call per chunk of
     * DRAIN_CHUNK_SIZE trust-passing items, then per-outcome routing exactly
     * as ingest() — payment -> checkCapture decision via processPayment,
     * card_bill -> insertCardBill, upcoming/financial_unparsed ->
     * queueUnrecognized, non_financial -> drop. A chunk
     * failure (throw or size mismatch) falls back per-item to ingest(), the
     * existing single-parse path, which queues its own parse errors.
     */
    @Synchronized
    fun ingestBatch(
        context: Context,
        items: List<DrainCaptureInput>,
        rulesJson: String = "[]",
        isRealtime: Boolean = false,
        isPackageSender: Boolean = false
    ): List<IngestOutcome> {
        val none = IngestOutcome(null, null, false)
        val results = MutableList(items.size) { none }
        val candidates = mutableListOf<Int>()
        items.forEachIndexed { index, item ->
            if (item.body.isBlank() || KharchaNotificationListenerService.OTP_REGEX.containsMatchIn(item.body) || isAndroidRedactedContent(item.body)) {
                return@forEachIndexed
            }
            val safeTs = clampIngestTimestampMs(item.timestampMs)
            if (!isPackageSender && !passesSenderTrust(context, item.body, item.sender, safeTs)) {
                return@forEachIndexed
            }
            candidates.add(index)
        }
        for (chunk in candidates.chunked(DRAIN_CHUNK_SIZE)) {
            val chunkItems = chunk.map { items[it] }
            val chunkOutcomes = try {
                val parsed = parseCaptureOutcomes(chunkItems.map { item ->
                    CaptureInput(item.body, item.sender, clampIngestTimestampMs(item.timestampMs))
                })
                if (parsed.size != chunkItems.size) throw IllegalStateException("parseCaptureOutcomes size mismatch")
                parsed
            } catch (_: Exception) {
                chunk.forEachIndexed { _, itemIndex ->
                    val item = items[itemIndex]
                    results[itemIndex] = ingest(context, item.body, item.sender, item.timestampMs, isRealtime = isRealtime, rulesJson = rulesJson, isPackageSender = isPackageSender)
                }
                continue
            }
            // K4: prefetch dedupe rows once for the whole chunk window
            // (widest candidate ±5min, plus every chunk ref/hash at any time).
            var dedupePrefetchFailed = false
            val chunkContext: ChunkWriteContext? = run {
                val paymentTimestamps = chunkOutcomes.mapNotNull { chunkOutcome ->
                    chunkOutcome.payment?.let { clampIngestTimestampMs(it.timestampMs) }
                }
                if (paymentTimestamps.isEmpty()) {
                    null
                } else {
                    val refs = chunkOutcomes.mapNotNull { chunkOutcome ->
                        chunkOutcome.payment?.payment?.upiRef?.takeIf { ref -> ref.isNotBlank() }
                    }.distinct()
                    val hashes = chunkOutcomes.mapNotNull { chunkOutcome ->
                        chunkOutcome.payment?.contentHash?.toString()?.takeIf { hash -> hash.isNotBlank() && hash != "0" }
                    }.distinct()
                    val prefetched = try {
                        KharchaDb.getInstance(context.applicationContext).queryRowsForDedupeWindow(
                            paymentTimestamps.min() - 300_000L,
                            paymentTimestamps.max() + 300_000L,
                            refs,
                            hashes
                        )
                    } catch (_: Exception) {
                        // Fail closed per payment item (K5): queue, never book
                        // against an unknown dedupe pool.
                        dedupePrefetchFailed = true
                        chunk.forEachIndexed { chunkPos, itemIndex ->
                            if (chunkOutcomes[chunkPos].payment != null) {
                                val paymentItem = items[itemIndex]
                                queueUnrecognized(
                                    context, paymentItem.body, paymentItem.sender,
                                    clampIngestTimestampMs(paymentItem.timestampMs),
                                    "parse_error:dedupe_query", kind = "parse_error"
                                )
                            }
                        }
                        emptyList()
                    }
                    ChunkWriteContext(prefetched.map { (id, row) -> DedupePoolEntry(id, row) }.toMutableList())
                }
            }
            val stagedResults = mutableMapOf<Int, PaymentProcessingResult>()
            chunk.forEachIndexed { chunkPos, itemIndex ->
                val item = items[itemIndex]
                val outcome = chunkOutcomes[chunkPos]
                val safeTs = clampIngestTimestampMs(item.timestampMs)
                results[itemIndex] = when (outcome.kind) {
                    "card_bill" -> {
                        insertCardBillGuarded(context, item.body, item.sender, safeTs, outcome, isRealtime)
                    }
                    "upcoming", "financial_unparsed" -> {
                        val primary = outcome.reviewReasons.firstOrNull()?.takeIf { it.isNotBlank() }
                            ?: outcome.infoReasons.firstOrNull()?.takeIf { it.isNotBlank() }
                            ?: "unknown"
                        queueUnrecognized(
                            context, item.body, item.sender, safeTs,
                            "parse_outcome:${outcome.kind}:$primary",
                            kind = outcome.kind
                        )
                        none
                    }
                    "non_financial" -> {
                        if (isRealtime) {
                            recordCapturedSms(item.body)
                        }
                        none
                    }
                    "debit", "credit" -> {
                        val hit = outcome.payment
                        if (hit == null) {
                            val primary = outcome.reviewReasons.firstOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"
                            queueUnrecognized(
                                context, item.body, item.sender, safeTs,
                                "parse_outcome:${outcome.kind}:$primary",
                                kind = outcome.kind
                            )
                            none
                        } else if (dedupePrefetchFailed) {
                            // Already queued by the prefetch guard above.
                            none
                        } else {
                            val processed = processPayment(context, item.body, item.sender, outcome, hit, rulesJson, isRealtime, chunkContext)
                            if (processed.stagedIndex >= 0) {
                                stagedResults[itemIndex] = processed
                            }
                            processed.outcome
                        }
                    }
                    else -> {
                        val primary = outcome.reviewReasons.firstOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"
                        queueUnrecognized(
                            context, item.body, item.sender, safeTs,
                            "parse_outcome:${outcome.kind}:$primary",
                            kind = outcome.kind
                        )
                        none
                    }
                }
            }
            // K4: one batch insert per chunk. A batch failure rolls the
            // chunk transaction back, so retry per row mirroring the single
            // path: constraint collisions drop only that row (its outcome
            // stays transaction=null with matchedRuleId preserved); any
            // other exception propagates to the drain's per-item fallback.
            if (chunkContext != null && chunkContext.stagedTxs.isNotEmpty()) {
                val stagedDb = KharchaDb.getInstance(context.applicationContext)
                val stagedIds = mutableListOf<Long?>()
                try {
                    stagedIds.addAll(stagedDb.insertTransactionsBatch(chunkContext.stagedTxs).map { it as Long? })
                } catch (_: Exception) {
                    for (tx in chunkContext.stagedTxs) {
                        val assignedId = try {
                            stagedDb.insertTransaction(tx)
                        } catch (_: SQLiteConstraintException) {
                            null
                        }
                        stagedIds.add(assignedId)
                    }
                }
                var insertedAny = false
                stagedResults.forEach { (itemIndex, processed) ->
                    val assignedId = stagedIds.getOrNull(processed.stagedIndex)
                    if (assignedId != null) {
                        insertedAny = true
                        results[itemIndex] = IngestOutcome(
                            chunkContext.stagedTxs[processed.stagedIndex].copy(id = assignedId),
                            processed.outcome.matchedRuleId,
                            blocked = false
                        )
                        if (isRealtime) {
                            recordCapturedSms(items[itemIndex].body)
                            notifyLiveTransactionInserted(context, results[itemIndex].transaction!!)
                        }
                    }
                }
                var backfilledAny = false
                for ((entry, ref) in chunkContext.deferredBackfills) {
                    val targetId = if (entry.stagedIndex >= 0) {
                        stagedIds.getOrNull(entry.stagedIndex)
                    } else {
                        entry.id.takeIf { it > 0L }
                    }
                    if (targetId != null) {
                        stagedDb.backfillUpiRef(targetId, ref)
                        backfilledAny = true
                    }
                }
                if (insertedAny || backfilledAny) {
                    noteTransactionChanged()
                }
            }
        }
        return results
    }
}
