package expo.modules.kharchaengine

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.provider.Telephony
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.PackageManagerCompat
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import uniffi.kharcha_core.BalanceInput
import uniffi.kharcha_core.Cadence
import uniffi.kharcha_core.RecurringInput
import uniffi.kharcha_core.detectRecurringSubscriptions
import uniffi.kharcha_core.parseCaptureOutcome
import uniffi.kharcha_core.simplifyDebts
import uniffi.kharcha_core.splitBill

/** Mirrors core MAX_INPUT_BYTES (16 * 1024): over-cap share text resolves null, never parsed. */
private const val MAX_SHARE_TEXT_BYTES = 16 * 1024

private const val EVENT_CARD_BILL_CHANGED = "onCardBillChanged"
private const val EVENT_TRANSACTION_CHANGED = "onTransactionChanged"
private const val EVENT_SMS_SCAN_PROGRESS = "onSmsScanProgress"

/** Validates one JS transaction map into a StoredTransaction (shared by replaceTransactions/applyLedgerPatch). Unknown keys (e.g. TS-only userEdited) are ignored. */
private fun storedTransactionFromMap(raw: Map<String, Any?>): StoredTransaction {
    val amountPaise = (raw["amountPaise"] as? Number)?.toLong()
        ?: throw IllegalArgumentException("Missing or invalid amountPaise")
    val merchant = (raw["merchant"] as? String)?.takeIf { it.isNotBlank() }
        ?: throw IllegalArgumentException("Missing or invalid merchant")
    val category = (raw["category"] as? String)?.takeIf { it.isNotBlank() }
        ?: throw IllegalArgumentException("Missing or invalid category")
    val isIncome = raw["isIncome"] as? Boolean ?: false
    val timestampMs = (raw["timestampMs"] as? Number)?.toLong()
        ?: throw IllegalArgumentException("Missing or invalid timestampMs")
    val sender = (raw["sender"] as? String) ?: "IMPORT"
    val contentHash = (raw["contentHash"] as? String) ?: "0"
    val explicitId = (raw["id"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 0L
    return StoredTransaction(
        id = explicitId,
        amountPaise = amountPaise,
        merchant = merchant,
        category = category,
        isIncome = isIncome,
        upiRef = raw["upiRef"] as? String,
        balancePaise = (raw["balancePaise"] as? Number)?.toLong(),
        accountMask = raw["accountMask"] as? String,
        bankName = raw["bankName"] as? String,
        needsReview = raw["needsReview"] as? Boolean ?: false,
        paymentMethod = raw["paymentMethod"] as? String,
        note = raw["note"] as? String,
        sender = sender,
        timestampMs = timestampMs,
        contentHash = contentHash,
        isDeleted = raw["isDeleted"] as? Boolean ?: false,
        evidenceSnippet = (raw["evidenceSnippet"] as? String)?.takeIf { it.isNotBlank() },
        outcomeKind = raw["outcomeKind"] as? String,
        confidence = (raw["confidence"] as? Number)?.toDouble(),
        reviewReason = raw["reviewReason"] as? String,
        groupId = raw["groupId"] as? String
    )
}

private fun smsRuleMatchKey(sender: String, body: String, receivedMs: Long, ruleId: String): String {
    val raw = listOf(sender, body, receivedMs.toString(), ruleId).joinToString("\u001F")
    val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
}

class KharchaEngineModule : Module() {
    /** SMS+rule matches already counted in this app session; blocked rows have no ledger dedupe. */
    private val countedSmsRuleMatches = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile private var smsScanCancelRequested = false

    override fun definition() = ModuleDefinition {
        Name("KharchaEngine")

        Events(EVENT_CARD_BILL_CHANGED, EVENT_TRANSACTION_CHANGED, EVENT_SMS_SCAN_PROGRESS)

        // Capture runs in receiver/listener services with no module handle,
        // so the pipeline notifies this listener and the module (the only
        // sendEvent-capable surface) re-emits it for the JS store to
        // refresh its cardBills slice after a realtime bill capture.
        OnCreate {
            KharchaCapturePipeline.setOnCardBillChangedListener { revision ->
                sendEvent(EVENT_CARD_BILL_CHANGED, mapOf("revision" to revision))
            }
            KharchaCapturePipeline.setOnTransactionChangedListener { revision ->
                sendEvent(EVENT_TRANSACTION_CHANGED, mapOf("revision" to revision))
            }
        }

        Function("isAvailable") { true }

        // Frame-rate vote (v1.0.7 M1, scout-stack120 sect.3): one idempotent
        // call after mount + on AppState active. Target is the max refresh
        // rate among supportedModes at the current physical resolution
        // (never hardcoded); under 90Hz is a legit no-op. "auto" adds the
        // API35+ HIGH category vote (ARR-native: votes only on redraw, idle
        // drops toward 60 on ARR devices); "sticky" is the preferred-rate
        // arm alone; "off" touches nothing. Runs on the UI thread via
        // activityProvider; AsyncFunction blocks briefly on a latch.
        AsyncFunction("setHighFrameRate") { mode: String ->
            val api35 = Build.VERSION.SDK_INT >= 35
            fun frResult(target: Float, applied: Boolean, arrSupport: Boolean?): Map<String, Any> =
                mapOf(
                    "target" to target.toDouble(),
                    "applied" to applied,
                    "api35" to api35,
                    "arrSupport" to (arrSupport ?: false)
                )
            if (mode == "off") return@AsyncFunction frResult(0f, false, null)
            val activity = appContext.activityProvider?.currentActivity
                ?: return@AsyncFunction frResult(0f, false, null)
            val latch = CountDownLatch(1)
            val resultRef = arrayOfNulls<Map<String, Any>>(1)
            activity.runOnUiThread {
                try {
                    // decorView.display and LayoutParams.preferredRefreshRate
                    // are API30+; on API<30 (minSdk 24) those accesses throw
                    // Errors the Exception catch below cannot catch. Bail
                    // before either call site on API<30.
                    val api30 = Build.VERSION.SDK_INT >= 30
                    if (!api30) {
                        resultRef[0] = frResult(0f, false, null) + mapOf("reason" to "api_lt_30")
                        return@runOnUiThread
                    }
                    @Suppress("DEPRECATION")
                    val display = activity.window.decorView.display ?: activity.windowManager.defaultDisplay
                    val current = display.mode
                    val modes = display.supportedModes.filter { supported ->
                        current == null ||
                            (supported.physicalWidth == current.physicalWidth &&
                                supported.physicalHeight == current.physicalHeight)
                    }
                    val target = modes.maxByOrNull { it.refreshRate }?.refreshRate
                        ?: current?.refreshRate ?: 0f
                    // hasArrSupport is API36+; never call it unguarded.
                    val arrSupport: Boolean? = if (Build.VERSION.SDK_INT >= 36) {
                        runCatching { display.hasArrSupport() }.getOrNull()
                    } else {
                        null
                    }
                    if (target < 90f) {
                        resultRef[0] = frResult(target, false, arrSupport)
                        return@runOnUiThread
                    }
                    val attrs = activity.window.attributes
                    attrs.preferredRefreshRate = target
                    activity.window.setAttributes(attrs)
                    if (mode == "auto" && Build.VERSION.SDK_INT >= 35) {
                        activity.window.decorView.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH)
                        // ViewGroup votes do not auto-propagate (scout risk i):
                        // also vote on the RN root child when reachable.
                        runCatching {
                            val rootChild = activity.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0)
                            rootChild?.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH)
                        }
                    }
                    if (Build.VERSION.SDK_INT >= 35) {
                        activity.window.setFrameRateBoostOnTouchEnabled(true)
                    }
                    resultRef[0] = frResult(target, true, arrSupport)
                } catch (_: Exception) {
                    resultRef[0] = frResult(0f, false, null)
                } finally {
                    latch.countDown()
                }
            }
            latch.await(2, TimeUnit.SECONDS)
            resultRef[0] ?: frResult(0f, false, null)
        }

        Function("cancelSmsScan") {
            smsScanCancelRequested = true
            null
        }

        Function("isNotificationListenerEnabled") {
            val ctx = appContext.reactContext ?: return@Function false
            NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        }

        Function("isNotificationListenerBound") {
            KharchaNotificationListenerService.isBound()
        }

        Function("rebindNotificationListener") {
            val ctx = appContext.reactContext ?: return@Function null
            KharchaNotificationListenerService.recoverListener(ctx)
            null
        }

        Function("openNotificationListenerSettings") {
            val ctx = appContext.reactContext ?: return@Function null
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(ctx.packageManager) != null) {
                try {
                    ctx.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    // Ignore if no settings activity handles this intent
                }
            }
            null
        }

        Function("openBatteryOptimizationSettings") {
            val ctx = appContext.reactContext ?: return@Function null
            val packageUri = Uri.parse("package:${ctx.packageName}")
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = packageUri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val primary = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                data = packageUri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val intent = if (primary.resolveActivity(ctx.packageManager) != null) primary else fallback
            if (intent.resolveActivity(ctx.packageManager) != null) {
                try {
                    ctx.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    if (intent === primary && fallback.resolveActivity(ctx.packageManager) != null) {
                        try {
                            ctx.startActivity(fallback)
                        } catch (_: ActivityNotFoundException) {
                            // Ignore if no settings activity handles this intent
                        }
                    }
                }
            }
            null
        }

        Function("openUnusedAppRestrictionsSettings") {
            val ctx = appContext.reactContext ?: return@Function null
            // Official docs prefer startActivityForResult for this intent;
            // this module has no result plumbing, and the intent targets
            // the same App info screen the docs example opens.
            val intent = IntentCompat.createManageUnusedAppRestrictionsIntent(ctx, ctx.packageName).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(ctx.packageManager) != null) {
                try {
                    ctx.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    // Ignore if no settings activity handles this intent
                }
            }
            null
        }

        AsyncFunction("getUnusedAppRestrictionsStatus") {
            val ctx = appContext.reactContext ?: return@AsyncFunction -1
            try {
                PackageManagerCompat.getUnusedAppRestrictionsStatus(ctx).get()
            } catch (_: Exception) {
                -1
            }
        }

        AsyncFunction("ingestText") { body: String, sender: String, timestampMs: Long ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            KharchaCapturePipeline.ingest(ctx, body, sender, timestampMs).transaction?.toMap()
        }

        // Share-intent live parse (Wave C2 C3-live): parse-only via the
        // uniffi parseCaptureOutcome — NEVER books (no pipeline ingest).
        // Returns a flat map flattened from outcome.payment; a null
        // payment (non-debit/credit parse) resolves a null result, not
        // an error, so JS degrades to manual entry. Input is byte-capped
        // at the core cap before parsing. The shared text is never logged.
        AsyncFunction("parseOutcomeText") { text: String ->
            if (text.toByteArray(Charsets.UTF_8).size > MAX_SHARE_TEXT_BYTES) return@AsyncFunction null
            val outcome = try {
                parseCaptureOutcome(text, "SHARE", System.currentTimeMillis())
            } catch (_: Exception) {
                return@AsyncFunction null
            }
            val payment = outcome.payment?.payment ?: return@AsyncFunction null
            mapOf(
                "kind" to outcome.kind,
                "amountPaise" to payment.amountPaise,
                "merchant" to payment.merchant,
                "isIncome" to payment.isIncome,
                "upiRef" to payment.upiRef,
                "accountMask" to payment.accountMask,
                "confidence" to outcome.confidence,
                "reviewReasons" to outcome.reviewReasons,
                "infoReasons" to outcome.infoReasons,
                "secretContext" to outcome.infoReasons.contains("secret_context"),
                "evidenceSnippet" to outcome.evidenceSnippet
            )
        }

        Function("getRecentUnrecognized") {
            KharchaCapturePipeline.getRecentUnrecognized().map { it.toMap() }
        }

        Function("clearUnrecognized") {
            KharchaCapturePipeline.clearUnrecognized()
        }

        Function("setNativeRulesJson") { json: String ->
            val ctx = appContext.reactContext ?: return@Function null
            KharchaCapturePipeline.setNativeRulesJson(ctx, json)
            null
        }

        Function("setSystemRuleEnabled") { key: String, enabled: Boolean ->
            val ctx = appContext.reactContext ?: return@Function null
            KharchaCapturePipeline.setSystemRuleEnabled(ctx, key, enabled)
            null
        }

        Function("getLiveRuleUsage") {
            val ctx = appContext.reactContext ?: return@Function emptyMap<String, Long>()
            KharchaCapturePipeline.getLiveRuleUsage(ctx)
        }

        // Scheduled-backup surface: schedule/cancel + due-flag query/clear.
        // The worker only stamps the due flag; JS runs the existing export.
        Function("setBackupSchedule") { intervalHours: Long ->
            val ctx = appContext.reactContext ?: return@Function null
            BackupSchedule.schedule(ctx, intervalHours)
            null
        }

        Function("getBackupDue") {
            val ctx = appContext.reactContext ?: return@Function false
            BackupSchedule.isDue(ctx)
        }

        Function("clearBackupDue") {
            val ctx = appContext.reactContext ?: return@Function null
            BackupSchedule.clearDue(ctx)
            null
        }

        AsyncFunction("getUnrecognizedInbox") { limit: Long ->
            val ctx = appContext.reactContext ?: return@AsyncFunction emptyList<Map<String, Any?>>()
            val db = KharchaDb.getInstance(ctx).writableDatabase
            val items = InboxQueue.listUnrecognized(db, limit.coerceIn(1L, 200L).toInt())
            // v7 kind/reason live on the row; merge here so InboxItem's map
            // shape stays unchanged for pre-v7 rows (null kind/reason).
            val outcomes = mutableMapOf<Long, Pair<String?, String?>>()
            runCatching {
                db.rawQuery("SELECT id, kind, reason FROM unrecognized_inbox", null).use { c ->
                    while (c.moveToNext()) {
                        outcomes[c.getLong(0)] = (if (c.isNull(1)) null else c.getString(1)) to
                            (if (c.isNull(2)) null else c.getString(2))
                    }
                }
            }
            items.map { item ->
                val (kind, reason) = outcomes[item.id] ?: (null to null)
                item.toMap() + mapOf("kind" to kind, "reason" to reason)
            }
        }

        AsyncFunction("getCardBills") { limit: Long ->
            val ctx = appContext.reactContext ?: return@AsyncFunction emptyList<Map<String, Any?>>()
            KharchaDb.getInstance(ctx).getCardBills(limit.coerceIn(1L, 200L).toInt()).map { it.toMap() }
        }

        AsyncFunction("setUnrecognizedStatus") { id: Long, status: String ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            InboxQueue.setInboxStatus(KharchaDb.getInstance(ctx).writableDatabase, id, status)
            null
        }

        AsyncFunction("clearUnrecognizedInbox") {
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            InboxQueue.clearInbox(KharchaDb.getInstance(ctx).writableDatabase)
            null
        }

        AsyncFunction("getUnrecognizedCount") {
            val ctx = appContext.reactContext ?: return@AsyncFunction 0L
            // Badge semantic: rows still awaiting triage, not teach/dismiss history.
            InboxQueue.inboxCount(KharchaDb.getInstance(ctx).writableDatabase)
        }

        AsyncFunction("drainSmsInbox") { sinceMs: Long, rulesJson: String ->
            fun drainResult(saved: Long, blocked: Long, matchedRuleIds: List<String>, ran: Boolean): Map<String, Any> =
                mapOf("saved" to saved, "blocked" to blocked, "matchedRuleIds" to matchedRuleIds, "ran" to ran)
            val ctx = appContext.reactContext ?: return@AsyncFunction drainResult(0L, 0L, emptyList(), false)
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
                return@AsyncFunction drainResult(0L, 0L, emptyList(), false)
            }
            // Native scan record: written at start, completed at end. If a
            // "running" scan started < 10 min ago owns the gate, skip here.
            val scanDb = KharchaDb.getInstance(ctx).writableDatabase
            val scanId = ScanRecords.tryRecordScanStart(scanDb, sinceMs, System.currentTimeMillis())
                ?: return@AsyncFunction drainResult(0L, 0L, emptyList(), false)
            smsScanCancelRequested = false
            var inserted = 0L
            var blocked = 0L
            val matchedRuleIds = mutableListOf<String>()
            var examined = 0L
            var failed = 0L
            var lastProgressEmitMs = 0L
            // KharchaCapturePipeline.ingest cannot separate parsed vs duplicate
            // vs unrecognized for the scan record; those counts stay recorded 0
            // (never inferred here). User-rule matches/blocked are tracked via
            // IngestOutcome because the store bumps usage from them.
            try {
                val queryCursor = ctx.contentResolver.query(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                    "${Telephony.Sms.DATE} >= ?",
                    arrayOf(sinceMs.toString()),
                    "${Telephony.Sms.DATE} DESC"
                )
                if (queryCursor == null) {
                    ScanRecords.recordScanEnd(scanDb, scanId, "failed", examined, 0L, inserted, 0L, failed)
                    return@AsyncFunction drainResult(inserted, blocked, matchedRuleIds.toList(), false)
                }
                queryCursor.use { c ->
                    // K3: accumulate cursor rows into chunks and drain each via
                    // the batch parse path; a batch-level failure falls back
                    // per-item to ingest(), counting failures per row exactly
                    // as the old per-row loop did.
                    val chunk = mutableListOf<KharchaCapturePipeline.DrainCaptureInput>()
                    fun flushChunk() {
                        if (chunk.isEmpty()) return
                        val outcomes: List<IngestOutcome?> = try {
                            KharchaCapturePipeline.ingestBatch(ctx, chunk.toList(), rulesJson)
                        } catch (e: SecurityException) {
                            throw e
                        } catch (_: Exception) {
                            chunk.map { item ->
                                try {
                                    KharchaCapturePipeline.ingest(
                                        ctx, item.body, item.sender, item.timestampMs, isRealtime = false, rulesJson = rulesJson
                                    )
                                } catch (e: SecurityException) {
                                    throw e
                                } catch (_: Exception) {
                                    failed += 1
                                    null
                                }
                            }
                        }
                        chunk.forEachIndexed { chunkPos, item ->
                            val outcome = outcomes.getOrNull(chunkPos) ?: return@forEachIndexed
                            if (outcome.transaction != null) {
                                inserted += 1
                            }
                            if (outcome.blocked) {
                                blocked += 1
                            }
                            outcome.matchedRuleId?.let { ruleId ->
                                val matchKey = smsRuleMatchKey(item.sender, item.body, item.timestampMs, ruleId)
                                if (countedSmsRuleMatches.add(matchKey)) matchedRuleIds.add(ruleId)
                            }
                        }
                        chunk.clear()
                        val nowMs = System.nanoTime() / 1_000_000L
                        if (nowMs - lastProgressEmitMs >= 250L) {
                            lastProgressEmitMs = nowMs
                            // Progress is fire-and-forget UI state: an emitter
                            // failure must never break the drain.
                            runCatching {
                                sendEvent(EVENT_SMS_SCAN_PROGRESS, mapOf("examined" to examined, "saved" to inserted))
                            }
                        }
                    }
                    while (c.moveToNext()) {
                        if (smsScanCancelRequested) {
                            ScanRecords.recordScanEnd(scanDb, scanId, "cancelled", examined, 0L, inserted, 0L, failed)
                            return@AsyncFunction drainResult(inserted, blocked, matchedRuleIds.toList(), false)
                        }
                        examined += 1
                        val sender = c.getString(0) ?: ""
                        val body = c.getString(1) ?: ""
                        // SMS provider DATE is used when sane; the shared
                        // ingest clamp replaces absent/invalid, zero,
                        // negative, or too-far-future values with now.
                        val dateMs = runCatching { c.getLong(2) }.getOrDefault(0L)
                        chunk.add(KharchaCapturePipeline.DrainCaptureInput(body, sender, dateMs))
                        if (chunk.size >= KharchaCapturePipeline.DRAIN_CHUNK_SIZE) {
                            flushChunk()
                        }
                    }
                    flushChunk()
                }
            } catch (_: SecurityException) {
                ScanRecords.recordScanEnd(scanDb, scanId, "failed", examined, 0L, inserted, 0L, failed)
                return@AsyncFunction drainResult(inserted, blocked, matchedRuleIds.toList(), false)
            }
            // Per-row failures stay in the retry window: ran=false keeps the
            // JS watermark unadvanced, so the next drain re-examines them.
            val complete = failed == 0L
            ScanRecords.recordScanEnd(scanDb, scanId, if (complete) "done" else "failed", examined, 0L, inserted, 0L, failed)
            drainResult(inserted, blocked, matchedRuleIds.toList(), complete)
        }

        AsyncFunction("getLatestScanRecord") {
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            ScanRecords.latestScanRecord(KharchaDb.getInstance(ctx).writableDatabase)?.toMap()
        }

        AsyncFunction("getScanHistory") { limit: Long ->
            val ctx = appContext.reactContext ?: return@AsyncFunction emptyList<Map<String, Any?>>()
            ScanRecords.scanHistory(
                KharchaDb.getInstance(ctx).writableDatabase,
                limit.coerceIn(1L, 50L).toInt()
            ).map { it.toMap() }
        }

        AsyncFunction("getCaptureHealth") {
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            val powerManager = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            mapOf(
                "listenerRunning" to KharchaNotificationListenerService.isBound(),
                "batteryExempt" to (powerManager?.isIgnoringBatteryOptimizations(ctx.packageName) ?: false)
            )
        }

        AsyncFunction("getTransactions") {
            val ctx = appContext.reactContext ?: return@AsyncFunction emptyList<Map<String, Any?>>()
            KharchaDb.getInstance(ctx).getAllLive().map { it.toMap() }
        }

        AsyncFunction("updateTransaction") { id: Long, merchant: String, category: String, note: String?, isIncome: Boolean? ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            KharchaDb.getInstance(ctx).updateTransaction(id, merchant, category, note, isIncome)
            null
        }

        AsyncFunction("updateTransactionPreservingReview") { id: Long, merchant: String, category: String, note: String?, isIncome: Boolean? ->
            val ctx = appContext.reactContext ?: return@AsyncFunction false
            KharchaDb.getInstance(ctx).updateTransactionPreservingReview(id, merchant, category, note, isIncome)
        }

        AsyncFunction("wipeAllTransactions") {
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            KharchaDb.getInstance(ctx).wipeAllTransactions()
            null
        }

        AsyncFunction("softDeleteTransaction") { id: Long ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            KharchaDb.getInstance(ctx).softDelete(id)
            null
        }

        AsyncFunction("restoreTransaction") { id: Long ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            KharchaDb.getInstance(ctx).restoreTransaction(id)
            null
        }

        AsyncFunction("replaceTransactions") { txs: List<Map<String, Any?>> ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            val validated = txs.map { storedTransactionFromMap(it) }
            KharchaDb.getInstance(ctx).replaceTransactions(validated)
            null
        }

        AsyncFunction("applyRuleFieldsPatch") { patches: List<Map<String, Any?>> ->
            val ctx = appContext.reactContext ?: return@AsyncFunction 0
            val scoped = patches.map { p ->
                StoredRuleFieldPatch(
                    id = (p["id"] as? Number)?.toLong() ?: 0L,
                    merchant = p["merchant"] as? String,
                    category = p["category"] as? String,
                    needsReview = p["needsReview"] as? Boolean
                )
            }
            KharchaDb.getInstance(ctx).applyRuleFieldsPatch(scoped)
        }

        AsyncFunction("applyLedgerPatch") { txs: List<Map<String, Any?>>, deleteIds: List<Long> ->
            val ctx = appContext.reactContext ?: return@AsyncFunction 0
            val validated = txs.map { storedTransactionFromMap(it) }
            KharchaDb.getInstance(ctx).applyLedgerPatch(validated, deleteIds)
        }

        AsyncFunction("addManualTransaction") { amountPaise: Long, merchant: String, category: String, isIncome: Boolean, note: String? ->
            val ctx = appContext.reactContext ?: throw IllegalStateException("No context")
            val trimmedNote = note?.trim()?.takeIf { it.isNotEmpty() }
            val row = StoredTransaction(
                id = 0L,
                amountPaise = amountPaise,
                merchant = merchant,
                category = category,
                isIncome = isIncome,
                upiRef = null,
                balancePaise = null,
                accountMask = null,
                bankName = null,
                needsReview = false,
                paymentMethod = "CASH",
                note = trimmedNote,
                sender = "MANUAL",
                timestampMs = System.currentTimeMillis(),
                contentHash = "0",
                isDeleted = false,
                evidenceSnippet = null,
                outcomeKind = null,
                confidence = null,
                reviewReason = null,
                groupId = null
            )
            val id = KharchaDb.getInstance(ctx).insertTransaction(row)
            row.copy(id = id).toMap()
        }

        AsyncFunction("addManualBatch") { items: List<Map<String, Any?>> ->
            val ctx = appContext.reactContext ?: throw IllegalStateException("No context")
            if (items.isEmpty()) return@AsyncFunction emptyList<Map<String, Any?>>()
            val baseNow = System.currentTimeMillis()
            val rows = items.mapIndexed { idx, raw ->
                val amountPaise = (raw["amountPaise"] as? Number)?.toLong() ?: 0L
                val merchant = raw["merchant"] as? String ?: ""
                val category = raw["category"] as? String ?: "Other"
                val isIncome = raw["isIncome"] as? Boolean ?: false
                val trimmedNote = (raw["note"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                val timestampMs = (raw["timestampMs"] as? Number)?.toLong()?.takeIf { it > 0L } ?: (baseNow + idx)
                val paymentMethod = (raw["paymentMethod"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: "CASH"
                val upiRef = (raw["upiRef"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                val sender = (raw["sender"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: "MANUAL"
                val bankName = (raw["bankName"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                val accountMask = (raw["accountMask"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                StoredTransaction(
                    id = 0L,
                    amountPaise = amountPaise,
                    merchant = merchant,
                    category = category,
                    isIncome = isIncome,
                    upiRef = upiRef,
                    balancePaise = null,
                    accountMask = accountMask,
                    bankName = bankName,
                    needsReview = false,
                    paymentMethod = paymentMethod,
                    note = trimmedNote,
                    sender = sender,
                    timestampMs = timestampMs,
                    contentHash = "0",
                    isDeleted = false,
                    evidenceSnippet = null,
                    outcomeKind = null,
                    confidence = null,
                    reviewReason = null,
                    groupId = null
                )
            }
            val ids = KharchaDb.getInstance(ctx).insertTransactionsBatch(rows)
            rows.mapIndexed { idx, row -> row.copy(id = ids[idx]).toMap() }
        }

        Function("splitBill") { totalPaise: Long, count: Long ->
            require(count in 1..10_000) { "Invalid split count: $count" }
            splitBill(totalPaise, count.toULong())
        }

        Function("simplifyDebts") { balances: List<Map<String, Any>> ->
            val input = balances.map {
                val name = it["name"] as? String
                    ?: throw IllegalArgumentException("Missing or invalid 'name' in balance entry")
                val netBalancePaise = (it["netBalancePaise"] as? Number)?.toLong()
                    ?: throw IllegalArgumentException("Missing or invalid 'netBalancePaise' in balance entry")
                BalanceInput(
                    name = name,
                    netBalancePaise = netBalancePaise
                )
            }
            simplifyDebts(input).map {
                mapOf(
                    "debtor" to it.debtor,
                    "creditor" to it.creditor,
                    "amountPaise" to it.amountPaise
                )
            }
        }

        AsyncFunction("detectRecurring") {
            val ctx = appContext.reactContext ?: return@AsyncFunction emptyList<Map<String, Any?>>()
            val inputs = KharchaDb.getInstance(ctx).getAllLive()
                .filter { !it.isIncome }
                .map { RecurringInput(it.merchant, it.amountPaise, it.timestampMs) }
            detectRecurringSubscriptions(inputs).map {
                val cadenceLabel = when (it.cadence) {
                    Cadence.WEEKLY -> "Weekly"
                    Cadence.MONTHLY -> "Monthly"
                    Cadence.YEARLY -> "Yearly"
                }
                mapOf(
                    "merchant" to it.merchant,
                    "amountPaise" to it.amountPaise,
                    "cadence" to cadenceLabel,
                    "occurrences" to it.occurrences.toInt(),
                    "lastTimestampMs" to it.lastTimestampMs,
                    "nextExpectedMs" to it.nextExpectedMs
                )
            }
        }
    }
}
