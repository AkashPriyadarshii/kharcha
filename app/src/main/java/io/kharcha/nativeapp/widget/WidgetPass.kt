package io.kharcha.nativeapp.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import android.widget.RemoteViews
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
import io.kharcha.data.KharchaRepositoryImpl
import io.kharcha.data.SettingsStore
import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.BudgetRollover
import io.kharcha.logic.EffectiveBudgetRowLike
import io.kharcha.logic.EffectiveBudgetTxLike
import io.kharcha.nativeapp.ui.AppLockStore
import io.kharcha.nativeapp.ui.PlanStore
import io.kharcha.nativeapp.ui.PrivacyStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * The one update pass behind every widget.
 *
 * Loads the same stores/repository the app uses (applicationContext only),
 * derives the pure [SummaryWidgetState] and recent rows, and pushes RemoteViews
 * to every instance. Runs off the main thread via [WidgetUpdateWorker].
 */
object WidgetPass {

    private val PROVIDERS = listOf(
        SpendingSummaryWidgetProvider::class.java,
        RecentTransactionsWidgetProvider::class.java,
        QuickAddWidgetProvider::class.java,
        BudgetRingWidgetProvider::class.java,
        NextBillsWidgetProvider::class.java,
    )

    suspend fun refresh(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext)
        // No widget on any host: skip the DB/DataStore reads entirely.
        if (!hasAnyWidget(appContext, manager)) return

        val settings = SettingsStore(appContext)
        val stealth = PrivacyStore(settings).stealthFlow().first()
        val appLockEnabled = AppLockStore(settings).enabledFlow().first()
        val maskAmounts = stealth || appLockEnabled
        val plan = PlanStore(settings).dataFlow().first()
        val txs = KharchaRepositoryImpl(appContext).liveTransactions().map { it.toWidgetTx() }
        val nowMs = System.currentTimeMillis()
        val summary = SummaryWidgetState(
            todaySpendPaise = todaySpendPaise(txs, nowMs),
            budget = aggregateBudgets(budgetSlices(plan.budgets, txs, nowMs)),
        )

        updateAll(
            appContext,
            manager,
            SpendingSummaryWidgetProvider::class.java,
            WidgetViews.summary(appContext, summary, maskAmounts),
        )
        updateAll(
            appContext,
            manager,
            RecentTransactionsWidgetProvider::class.java,
            WidgetViews.recent(appContext, recentTransactions(txs), maskAmounts),
        )
        updateAll(
            appContext,
            manager,
            QuickAddWidgetProvider::class.java,
            WidgetViews.quickAdd(appContext),
        )
        updateAll(
            appContext,
            manager,
            BudgetRingWidgetProvider::class.java,
            WidgetViews.budgetRing(appContext, summary, maskAmounts),
        )
        updateAll(
            appContext,
            manager,
            NextBillsWidgetProvider::class.java,
            WidgetViews.nextBills(appContext, nextBills(plan.trackedBills, nowMs), maskAmounts),
        )
    }

    fun hasAnyWidget(
        context: Context,
        manager: AppWidgetManager = AppWidgetManager.getInstance(context.applicationContext),
    ): Boolean = PROVIDERS.any {
        widgetIds(manager.getAppWidgetIds(ComponentName(context.applicationContext, it))).isNotEmpty()
    }

    private fun updateAll(
        context: Context,
        manager: AppWidgetManager,
        provider: Class<*>,
        views: RemoteViews,
    ) {
        for (id in widgetIds(manager.getAppWidgetIds(ComponentName(context, provider)))) {
            manager.updateAppWidget(id, views)
        }
    }

    /**
     * Current-cycle reading for every active LIMIT budget, via the same
     * BudgetRollover oracle the Plan screen uses (rollover carry + window).
     * Non-limit kinds (EXPECTED/TARGET) are not a spending ceiling, so they do
     * not feed the ring. Invalid rows are dropped, never fabricated as 0.
     */
    private fun budgetSlices(budgets: List<BudgetRow>, txs: List<WidgetTx>, nowMs: Long): List<WidgetBudgetSlice> {
        val txLikes = txs.map {
            EffectiveBudgetTxLike(
                amountPaise = it.amountPaise,
                isIncome = it.isIncome,
                category = it.category,
                paymentMethod = it.paymentMethod,
                isDeleted = it.isDeleted,
                timestampMs = it.timestampMs,
            )
        }
        return budgets.filter { it.active && it.kind == BudgetKind.LIMIT }.mapNotNull { budget ->
            val effective = BudgetRollover.computeEffectiveBudget(
                EffectiveBudgetRowLike(
                    category = budget.category,
                    basePaise = budget.basePaise,
                    rolloverEnabled = budget.rolloverEnabled,
                    cycleStartDay = budget.cycleStartDay.toInt(),
                    createdAtMs = budget.createdAtMs,
                ),
                txLikes,
                nowMs,
            ) ?: return@mapNotNull null
            WidgetBudgetSlice(effective.spentPaise, effective.effectiveLimitPaise)
        }
    }
}

/** Background update pass; same Worker shape as the bill-reminder job in :app. */
class WidgetUpdateWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {
    override fun doWork(): Result = try {
        runBlocking { WidgetPass.refresh(applicationContext) }
        Result.success()
    } catch (e: Exception) {
        Log.w("WidgetUpdateWorker", "Widget refresh failed", e)
        Result.retry()
    }
}

/** Schedules refreshes. Idempotent, like BillReminderScheduling. */
object WidgetScheduling {
    private const val WORK_REFRESH = "kharcha_widget_refresh"
    private const val WORK_PERIODIC = "kharcha_widget_refresh_periodic"

    // WorkManager's floor is 15 minutes; 30 keeps "today" and the ring fresh
    // without waking the device more than a widget needs.
    private const val PERIOD_MINUTES = 30L

    /**
     * A settings write can touch several DataStore keys (one budget save
     * rewrites the whole plan array); this quiet window collapses the burst
     * into one refresh pass.
     */
    internal const val CHANGE_DEBOUNCE_MS = 1_500L

    private var changeJob: Job? = null

    /** One immediate pass (widget added/resized/app event). REPLACE: newest data wins. */
    fun refreshNow(context: Context) {
        val appContext = context.applicationContext
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            WORK_REFRESH,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<WidgetUpdateWorker>().build(),
        )
    }

    /** Refresh only when a widget is actually placed (skips a pointless worker). */
    fun refreshNowIfAny(context: Context) {
        if (WidgetPass.hasAnyWidget(context)) refreshNow(context)
    }

    /**
     * Watches the same DataStore-backed flows the widgets render (plan rows,
     * stealth) and enqueues one debounced refresh per burst. The ledger has no
     * change Flow - the repository is plain synchronous reads - so transaction
     * writes are covered by the caller's onStop pass instead.
     *
     * Idempotent: re-subscribing cancels the previous collector. The initial
     * DataStore emissions are dropped, since they are not changes.
     */
    fun observeChanges(context: Context, scope: CoroutineScope) {
        val appContext = context.applicationContext
        changeJob?.cancel()
        if (!WidgetPass.hasAnyWidget(appContext)) {
            changeJob = null
            return
        }
        changeJob = scope.launch {
            val settings = SettingsStore(appContext)
            combine(
                PlanStore(settings).dataFlow(),
                PrivacyStore(settings).stealthFlow(),
                AppLockStore(settings).enabledFlow(),
            ) { _, _, _ -> Unit }
                .drop(1)
                // collectLatest cancels the pending delay on the next change,
                // i.e. a trailing debounce without an experimental operator.
                .collectLatest {
                    delay(CHANGE_DEBOUNCE_MS)
                    if (WidgetPass.hasAnyWidget(appContext)) refreshNow(appContext)
                }
        }
    }

    /** Drop the change collector (last widget removed, or app stopping). */
    fun stopObservingChanges() {
        changeJob?.cancel()
        changeJob = null
    }

    /** KEEP: re-asserting on every add must not reset the next-run time. */
    fun ensurePeriodic(context: Context) {
        val appContext = context.applicationContext
        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
            WORK_PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WidgetUpdateWorker>(PERIOD_MINUTES, TimeUnit.MINUTES).build(),
        )
    }

    /** Called from onDisabled: only stop the periodic pass when nothing is left. */
    fun cancelPeriodicIfNone(context: Context) {
        if (WidgetPass.hasAnyWidget(context)) return
        stopObservingChanges()
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_PERIODIC)
    }
}

private fun StoredTransaction.toWidgetTx(): WidgetTx = WidgetTx(
    id = id,
    merchant = merchant,
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    paymentMethod = paymentMethod,
    isDeleted = isDeleted,
    timestampMs = timestampMs,
)
