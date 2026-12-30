package io.kharcha.nativeapp.notifications

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import io.kharcha.data.KharchaRepositoryImpl
import io.kharcha.data.SettingsStore
import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.BillDueDots
import io.kharcha.logic.BillReminderInput
import io.kharcha.logic.BillReminderIntent
import io.kharcha.logic.BillReminderTxLike
import io.kharcha.logic.BillReminders
import io.kharcha.logic.CardBillRow
import io.kharcha.logic.billReminderOverdueKey
import io.kharcha.logic.sanitizeBillReminderOverdueFiredKeys
import io.kharcha.nativeapp.ui.AppLockStore
import io.kharcha.nativeapp.ui.BILL_REMINDERS_SETTINGS_KEY
import io.kharcha.nativeapp.ui.PlanStore
import io.kharcha.nativeapp.ui.PrivacyStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Daily bill/card reminder pass.
 *
 * The JS adapter schedules one exact DATE trigger per intent; Android here has
 * no exact-alarm permission and the manifest deliberately never declares
 * SCHEDULE_EXACT_ALARM. So one unique periodic WorkManager job runs the pure
 * [BillReminders] builder and posts whatever became due since the last pass.
 *
 * Delivery caveats (documented, not hidden): WorkManager periodic work is
 * inexact, batched and deferred under Doze, its floor is 15 minutes, and this
 * request has no flex window - a 09:00 reminder can arrive hours late. The
 * in-app bill surfaces remain the honest fallback, exactly like the JS slice.
 */
class BillReminderWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {
    override fun doWork(): Result = try {
        runBlocking { BillReminderPass.run(applicationContext, System.currentTimeMillis()) }
        Result.success()
    } catch (e: Exception) {
        Log.w("BillReminderWorker", "Reminder pass failed", e)
        Result.retry()
    }
}

/** Enables/cancels the single periodic reminder job. Idempotent. */
object BillReminderScheduling {
    const val WORK_NAME: String = "kharcha_bill_reminders"

    /** Channel first (Android 13+ prompt needs it), then the unique daily job. */
    fun enable(context: Context) {
        val appContext = context.applicationContext
        BillReminderNotifications.ensureChannel(appContext)
        val request = PeriodicWorkRequestBuilder<BillReminderWorker>(1, TimeUnit.DAYS).build()
        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            // KEEP: re-asserting on every screen open must not reset the
            // next-run time and starve the worker.
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun disable(context: Context) {
        val appContext = context.applicationContext
        WorkManager.getInstance(appContext).cancelUniqueWork(WORK_NAME)
        BillReminderNotifications.cancelPosted(appContext, BillReminderPass.postedReminderIds(appContext))
    }

    /**
     * Runs one pass right now - used when the toggle turns on so a bill due
     * today notifies immediately instead of waiting for the first periodic run.
     */
    suspend fun postDueNow(context: Context, nowMs: Long = System.currentTimeMillis()) {
        withContext(Dispatchers.IO) {
            BillReminderPass.run(context.applicationContext, nowMs, includeDueToday = true)
        }
    }
}

/**
 * One reminder pass: reads the persisted opt-in and Plan rows, builds intents
 * from the live ledger, and posts each not-yet-posted due reminder once.
 *
 * Dedupe state lives in a private SharedPreferences file (device-local, like
 * the opt-in itself): stable reminder ids already posted, plus the JS
 * overdue once-ever keys. Overdue keys are validated by the ported sanitizer
 * on every read; both lists are capped keeping the newest entries.
 */
object BillReminderPass {
    private const val PREFS_NAME = "kharcha_bill_reminders"
    private const val KEY_POSTED_IDS = "posted_ids"
    private const val KEY_OVERDUE_KEYS = "overdue_fired_keys"
    private const val MAX_SAVED = 500
    private const val CARD_BILL_LIMIT = 200
    private const val SEP = "\n"

    suspend fun run(
        context: Context,
        nowMs: Long,
        includeDueToday: Boolean = false,
    ): List<BillReminderIntent> {
        val appContext = context.applicationContext
        if (!BillReminderNotifications.canPost(appContext)) return emptyList()
        val store = SettingsStore(appContext)
        if (!store.booleanFlow(BILL_REMINDERS_SETTINGS_KEY, false).first()) return emptyList()
        val plan = PlanStore(store).dataFlow().first()
        val repository = KharchaRepositoryImpl(appContext)
        val transactions = repository.liveTransactions()
        val cardBills = repository.cardBills(CARD_BILL_LIMIT).map { it.toReminderCardBill() }
        val intents = BillReminders.buildBillReminderIntents(
            BillReminderInput(
                nowMs = nowMs,
                trackedBills = plan.trackedBills,
                cardBills = cardBills,
                transactions = transactions.map { it.toReminderTx() },
            ),
        )
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val posted = readIds(prefs, KEY_POSTED_IDS)
        val overdueFired = LinkedHashSet(
            sanitizeBillReminderOverdueFiredKeys(readIds(prefs, KEY_OVERDUE_KEYS).toList()),
        )
        val todayKey = BillDueDots.dateKeyLocal(nowMs)
        val dueCandidates = intents.filter { intent ->
            if (posted.contains(intent.id)) return@filter false
            val due = BillReminderNotificationState.isDue(intent, nowMs) ||
                (includeDueToday && BillReminderNotificationState.isDueToday(intent, todayKey))
            if (!due) return@filter false
            if (intent.overdue) {
                val key = billReminderOverdueKey(intent.billKey, intent.dueDateKey)
                if (key != null && overdueFired.contains(key)) return@filter false
            }
            true
        }
        val urgent = mostUrgentPerOccurrence(dueCandidates)
        if (urgent.isEmpty()) return emptyList()
        val maskSensitive = try {
            withContext(Dispatchers.IO) {
                val stealth = PrivacyStore(store).stealthFlow().first()
                val appLockEnabled = AppLockStore(store).enabledFlow().first()
                stealth || appLockEnabled
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Fail closed: mask amounts if persisted privacy state cannot be read.
            true
        }
        val delivered = mutableListOf<BillReminderIntent>()
        for (intent in urgent) {
            if (!BillReminderNotifications.post(appContext, intent, maskSensitive = maskSensitive)) continue
            posted.add(intent.id)
            if (intent.overdue) {
                billReminderOverdueKey(intent.billKey, intent.dueDateKey)?.let { overdueFired.add(it) }
            }
            delivered.add(intent)
            // Persist per post: a crash mid-pass can never duplicate on retry.
            saveIds(prefs, KEY_POSTED_IDS, posted)
            saveIds(prefs, KEY_OVERDUE_KEYS, overdueFired)
        }
        return delivered
    }

    fun postedReminderIds(context: Context): Set<String> =
        readIds(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), KEY_POSTED_IDS)

    /**
     * One notification per bill occurrence per pass: when a late pass sees
     * several lead slots due at once (e.g. enabling after the due date), the
     * closest-to-due intent wins instead of posting "tomorrow" and "today"
     * together. Overdue intents sort before scheduled ones.
     */
    private fun mostUrgentPerOccurrence(intents: List<BillReminderIntent>): List<BillReminderIntent> {
        val chosen = LinkedHashMap<String, BillReminderIntent>()
        for (intent in intents) {
            val key = "${intent.billKey}|${intent.dueDateKey}"
            val previous = chosen[key]
            if (previous == null || urgency(intent) < urgency(previous)) chosen[key] = intent
        }
        return chosen.values.toList()
    }

    private fun urgency(intent: BillReminderIntent): Int =
        if (intent.overdue) -1 else (intent.leadDays ?: 0)

    private fun readIds(prefs: SharedPreferences, key: String): LinkedHashSet<String> =
        LinkedHashSet((prefs.getString(key, "") ?: "").split(SEP).filter { it.isNotEmpty() })

    private fun saveIds(prefs: SharedPreferences, key: String, ids: Collection<String>) {
        val capped = if (ids.size <= MAX_SAVED) ids else ids.toList().takeLast(MAX_SAVED)
        prefs.edit().putString(key, capped.joinToString(SEP)).apply()
    }
}

private fun StoredTransaction.toReminderTx(): BillReminderTxLike = BillReminderTxLike(
    id = id,
    merchant = merchant,
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    timestampMs = timestampMs,
    isDeleted = isDeleted,
    paymentMethod = paymentMethod,
    note = note,
    bankName = bankName,
    accountMask = accountMask,
)

private fun StoredCardBill.toReminderCardBill(): CardBillRow = CardBillRow(
    id = id,
    sender = sender,
    bankName = bankName,
    accountMask = accountMask,
    totalDuePaise = totalDuePaise,
    minDuePaise = minDuePaise,
    dueMs = dueMs,
    receivedMs = receivedMs,
)
