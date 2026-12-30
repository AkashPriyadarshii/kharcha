package io.kharcha.nativeapp.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
import io.kharcha.data.ConsciencePrefs
import io.kharcha.data.DEFAULT_CONSCIENCE_PREFS
import io.kharcha.data.SettingsStore
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.BalanceTxLike
import io.kharcha.logic.BillCadence
import io.kharcha.logic.CardBillRow
import io.kharcha.logic.Money
import io.kharcha.logic.PeriodSeries
import io.kharcha.logic.PeriodSeriesEntry
import io.kharcha.logic.PeriodSeriesTx
import io.kharcha.logic.PriceChangeTxLike
import io.kharcha.logic.RhythmTx
import io.kharcha.logic.TrackedBill
import io.kharcha.nativeapp.notifications.BillReminderNotificationState
import io.kharcha.nativeapp.notifications.BillReminderScheduling
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.MoneyText
import io.kharcha.nativeapp.ui.icons.CategoryRingPalette
import io.kharcha.nativeapp.ui.icons.IconMath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.kharcha_core.Cadence
import uniffi.kharcha_core.RecurringInput
import uniffi.kharcha_core.detectRecurringSubscriptions

/** Everything the first analytics slice renders, rebuilt whenever data or the period tab changes. */
data class InsightsAnalytics(
    val period: InsightsPeriod = InsightsPeriod.MONTH,
    val monthLabel: String = "",
    /** Trailing-window range label under the donut title, e.g. `Last 30 days · 10 Nov – 10 Dec 2026`. */
    val windowLabel: String = "",
    /** Footnote under the donut title, e.g. `Trailing Month · last 30 days`. */
    val trailingLabel: String = "",
    val donut: InsightsDonut = InsightsDonut(),
    val whereItWent: InsightsWhereItWent = InsightsWhereItWent(),
    /** Calendar-month transactions per category, feeding the drill-down sheet. */
    val txsByCategory: Map<String, List<InsightsDetailTx>> = emptyMap(),
    /** Ranked breakdown per group-by dimension, precomputed once per period. */
    val groupings: Map<InsightsGroupBy, InsightsGrouped> = emptyMap(),
    /** Merchant spotlight over the trailing period. */
    val topMerchants: List<InsightsGroupRow> = emptyList(),
    /** Daily spend for the trailing period, feeding the trend line. */
    val trend: List<InsightsTrendPoint> = emptyList(),
)

data class InsightsUiState(
    val isLoading: Boolean = true,
    val series: List<PeriodSeriesEntry> = emptyList(),
    val spendDeltaPct: Long? = null,
    val analytics: InsightsAnalytics? = null,
    /** Same live rows with account/balance fields kept for the parity cards. */
    val cardTxs: List<InsightsCardTx> = emptyList(),
    /** Detected recurring subscriptions over live non-income rows. */
    val recurring: List<InsightsRecurring> = emptyList(),
    /** Latest card-statement rows for the payday timeline. */
    val cardBills: List<CardBillRow> = emptyList(),
    val error: String? = null,
)

/**
 * Insights data over the seam: reads [KharchaRepository.liveTransactions] once
 * on [Dispatchers.IO] and rebuilds the pure analytics models when the period tab
 * changes. The anchor is fixed when the screen opens, mirroring the JS `nowMs`
 * state snapshot.
 */
class InsightsViewModel(
    private val repository: KharchaRepository,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    val anchorMs: Long = nowMsProvider()
    private val _uiState = MutableStateFlow(InsightsUiState())
    val uiState: StateFlow<InsightsUiState> = _uiState.asStateFlow()

    private var txs: List<InsightsTx> = emptyList()
    private var cardTxs: List<InsightsCardTx> = emptyList()
    private var loadJob: Job? = null

    init {
        refresh()
        viewModelScope.launch {
            repository.transactionRevisions.drop(1).collect { refresh() }
        }
        viewModelScope.launch {
            repository.cardBillRevisions.drop(1).collect { refresh() }
        }
    }

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = txs.isEmpty(), error = null) }
            try {
                val loaded = withContext(ioDispatcher) { repository.liveTransactions() }
                txs = loaded.map { it.toInsightsTx() }
                cardTxs = loaded.map { it.toInsightsCardTx() }
                val (recurring, cardBills) = withContext(ioDispatcher) {
                    val subs = detectRecurringSubscriptions(
                        loaded
                            .filter { !it.isIncome }
                            .map { RecurringInput(it.merchant, it.amountPaise, it.timestampMs) },
                    ).map { sub ->
                        InsightsRecurring(
                            merchant = sub.merchant,
                            amountPaise = sub.amountPaise,
                            cadence = when (sub.cadence) {
                                Cadence.WEEKLY -> BillCadence.WEEKLY
                                Cadence.MONTHLY -> BillCadence.MONTHLY
                                Cadence.YEARLY -> BillCadence.YEARLY
                            },
                            occurrences = sub.occurrences.toLong(),
                            lastTimestampMs = sub.lastTimestampMs,
                            nextExpectedMs = sub.nextExpectedMs,
                        )
                    }
                    val bills = repository.cardBills().map { bill ->
                        CardBillRow(
                            id = bill.id,
                            sender = bill.sender,
                            bankName = bill.bankName,
                            accountMask = bill.accountMask,
                            totalDuePaise = bill.totalDuePaise,
                            minDuePaise = bill.minDuePaise,
                            dueMs = bill.dueMs,
                            receivedMs = bill.receivedMs,
                        )
                    }
                    subs to bills
                }
                rebuild(
                    _uiState.value.analytics?.period ?: InsightsPeriod.MONTH,
                    recurring = recurring,
                    cardBills = cardBills,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, error = "Couldn't load insights.")
                }
            }
        }
    }

    fun selectPeriod(period: InsightsPeriod) {
        val state = _uiState.value
        if (state.analytics?.period == period) return
        if (state.isLoading || state.analytics == null) {
            _uiState.update { it.copy(analytics = it.analytics?.copy(period = period)) }
            return
        }
        rebuild(period)
    }

    private fun rebuild(
        period: InsightsPeriod,
        recurring: List<InsightsRecurring> = _uiState.value.recurring,
        cardBills: List<CardBillRow> = _uiState.value.cardBills,
    ) {
        val now = anchorMs
        val series = PeriodSeries.buildMonthlySeries(
            txs = txs.map { tx ->
                PeriodSeriesTx(
                    amountPaise = tx.amountPaise,
                    isIncome = tx.isIncome,
                    category = tx.category,
                    paymentMethod = tx.paymentMethod,
                    isDeleted = tx.isDeleted,
                    timestampMs = tx.timestampMs,
                )
            },
            nowMs = now,
            monthCount = 12,
        )
        val delta = if (series.size >= 2) {
            PeriodSeries.seriesDeltaPct(series.last().spendPaise, series[series.size - 2].spendPaise)
        } else {
            null
        }
        val monthWindow = monthToDateInsightsWindow(now)
        val monthBreakdown = insightsBreakdown(txs, monthWindow)
        val trailingWindow = trailingInsightsWindow(now, period.days)
        val trailingBreakdown = insightsBreakdown(txs, trailingWindow)
        val groupings = InsightsGroupBy.entries.associateWith { groupBy ->
            buildGroupedSpend(txs, trailingWindow, groupBy)
        }
        val trendEnd = if (now == Long.MAX_VALUE) now else now + 1
        val trend = buildSpendTrend(txs, now - period.days.toLong() * 86_400_000L, trendEnd)

        _uiState.value = InsightsUiState(
            isLoading = false,
            series = series,
            spendDeltaPct = delta,
            analytics = InsightsAnalytics(
                period = period,
                monthLabel = insightsMonthLabel(now),
                windowLabel = insightsTrailingLabel(period, now),
                trailingLabel = "Trailing ${period.label} · last ${period.days} days",
                donut = buildInsightsDonut(
                    rows = trailingBreakdown.rows,
                    grandTotalPaise = trailingBreakdown.totalPaise,
                    ringColors = CategoryRingPalette,
                ),
                whereItWent = buildWhereItWent(monthBreakdown),
                txsByCategory = insightsDetailMap(txs, monthWindow),
                groupings = groupings,
                topMerchants = buildTopMerchants(txs, trailingWindow),
                trend = trend,
            ),
            cardTxs = cardTxs,
            recurring = recurring,
            cardBills = cardBills,
        )
    }
}

private fun StoredTransaction.toInsightsTx(): InsightsTx = InsightsTx(
    id = id,
    merchant = merchant,
    category = category,
    amountPaise = amountPaise,
    isIncome = isIncome,
    paymentMethod = paymentMethod,
    isDeleted = isDeleted,
    timestampMs = timestampMs,
)

private fun StoredTransaction.toInsightsCardTx(): InsightsCardTx = InsightsCardTx(
    id = id,
    merchant = merchant,
    category = category,
    amountPaise = amountPaise,
    isIncome = isIncome,
    paymentMethod = paymentMethod,
    isDeleted = isDeleted,
    timestampMs = timestampMs,
    bankName = bankName,
    accountMask = accountMask,
    balancePaise = balancePaise,
)

fun insightsViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { InsightsViewModel(repository) }

@Composable
fun InsightsRoute(
    repository: KharchaRepository,
    stealth: Boolean = false,
    modifier: Modifier = Modifier,
    settingsStore: SettingsStore? = null,
    onOpenShareCard: (ShareCardPeriod) -> Unit = {},
    onOpenLedger: () -> Unit = {},
    onOpenLedgerFilter: (InsightsLedgerFilter) -> Unit = { onOpenLedger() },
) {
    val context = LocalContext.current
    // The shell does not hand this route a SettingsStore yet. The
    // preferencesDataStore delegate is process-wide, so a store built from the
    // context reads exactly the same preferences; pass `settingsStore`
    // explicitly once the route is wired like Plan/Profile.
    val store = settingsStore ?: remember(context) { SettingsStore(context) }
    val viewModel: InsightsViewModel = viewModel(factory = insightsViewModelFactory(repository))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val planStore = remember(store) { PlanStore(store) }
    val planData by remember(planStore) { planStore.dataFlow() }
        .collectAsStateWithLifecycle(initialValue = PlanData())
    val categoryStore = remember(store) { CategoriesStore(store) }
    val registry by remember(categoryStore) { categoryStore.registryFlow() }
        .collectAsStateWithLifecycle(initialValue = CategoryRegistryState())
    val dismissalsRaw by remember(store) { store.stringFlow(INSIGHT_DISMISSALS_SETTINGS_KEY) }
        .collectAsStateWithLifecycle(initialValue = null)
    val dismissals = remember(dismissalsRaw) { decodeInsightDismissals(dismissalsRaw) }
    // Optimistic overlay: a fast second tap must not be computed from the
    // stale persisted record before the first write round-trips.
    var pendingDismissals by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val mergedDismissals = remember(dismissals, pendingDismissals) { dismissals + pendingDismissals }
    val billRemindersOptIn by remember(store) {
        store.booleanFlow(BILL_REMINDERS_SETTINGS_KEY, false)
    }.collectAsStateWithLifecycle(initialValue = false)
    val dismissedRecurringRaw by remember(store) {
        store.stringFlow(RECURRING_DISMISSALS_SETTINGS_KEY)
    }.collectAsStateWithLifecycle(initialValue = null)
    val dismissedRecurring = remember(dismissedRecurringRaw) {
        decodeRecurringDismissals(dismissedRecurringRaw)
    }
    val consciencePrefs by store.consciencePrefs
        .collectAsStateWithLifecycle(initialValue = DEFAULT_CONSCIENCE_PREFS)
    val scope = rememberCoroutineScope()
    var billReminderDenied by remember { mutableStateOf(false) }
    // The ONLY permission prompt path: an explicit tap on the Reminders switch.
    val billReminderPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            billReminderDenied = false
            scope.launch {
                store.setBoolean(BILL_REMINDERS_SETTINGS_KEY, true)
                BillReminderScheduling.enable(context)
                BillReminderScheduling.postDueNow(context)
            }
        } else {
            billReminderDenied = true
        }
    }
    // Re-assert a persisted opt-in (work survives reboot but not a cleared
    // queue); never prompts from here.
    LaunchedEffect(billRemindersOptIn) {
        if (billRemindersOptIn) BillReminderScheduling.enable(context)
    }

    InsightsScreen(
        uiState = uiState,
        onRefresh = viewModel::refresh,
        onPeriodSelected = viewModel::selectPeriod,
        onOpenShareCard = onOpenShareCard,
        onOpenLedger = onOpenLedger,
        onOpenLedgerFilter = onOpenLedgerFilter,
        onSaveBudget = { row -> scope.launch { planStore.saveBudget(row) } },
        onDeleteBudget = { id -> scope.launch { planStore.deleteBudget(id) } },
        stealth = stealth,
        modifier = modifier,
        nowMs = viewModel.anchorMs,
        budgets = planData.budgets,
        categoryLimitsPaise = registry.limitsPaise,
        dismissals = mergedDismissals,
        consciencePrefs = consciencePrefs,
        trackedBills = planData.trackedBills,
        billRemindersOptIn = billRemindersOptIn,
        billReminderDenied = billReminderDenied,
        dismissedRecurring = dismissedRecurring,
        onToggleBillReminders = { enabled ->
            if (!enabled) {
                billReminderDenied = false
                scope.launch {
                    store.setBoolean(BILL_REMINDERS_SETTINGS_KEY, false)
                    BillReminderScheduling.disable(context)
                }
            } else if (
                BillReminderNotificationState.needsPostNotificationsPermission(Build.VERSION.SDK_INT) &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                billReminderPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                billReminderDenied = false
                scope.launch {
                    store.setBoolean(BILL_REMINDERS_SETTINGS_KEY, true)
                    BillReminderScheduling.enable(context)
                    BillReminderScheduling.postDueNow(context)
                }
            }
        },
        onDismissRecurring = { key ->
            scope.launch {
                store.setString(
                    RECURRING_DISMISSALS_SETTINGS_KEY,
                    encodeRecurringDismissals(dismissedRecurring + key),
                )
            }
        },
        onRestoreRecurring = { sub ->
            scope.launch {
                store.setString(
                    RECURRING_DISMISSALS_SETTINGS_KEY,
                    encodeRecurringDismissals(withoutRecurringDismissal(dismissedRecurring, sub)),
                )
            }
        },
        onDismissFact = { dismissKey ->
            val now = System.currentTimeMillis()
            val next = dismissInsight(mergedDismissals, dismissKey, now)
            pendingDismissals = pendingDismissals + (dismissKey to now)
            scope.launch {
                store.setString(INSIGHT_DISMISSALS_SETTINGS_KEY, encodeInsightDismissals(next))
            }
        },
        onApplyBudgetTemplate = { category, limitPaise ->
            scope.launch {
                val now = System.currentTimeMillis()
                planStore.saveBudget(
                    BudgetRow(
                        id = "insights-$category-$now",
                        category = category,
                        kind = BudgetKind.LIMIT,
                        basePaise = limitPaise,
                        rolloverEnabled = false,
                        cycleStartDay = 1L,
                        createdAtMs = now,
                        active = true,
                    ),
                )
            }
        },
    )
}

/**
 * Insights screen. This slice ports the JS analytics breakdown plus the parity
 * cards (month outlook, consistency, worth noting, category budgets): the donut
 * card (trailing week/month/year), the "Where it went" list (calendar month to
 * date) and the category drill-down sheet. Monthly history below keeps the
 * earlier port. [stealth] masks every money figure; no native stealth setting
 * exists yet.
 */
@Composable
fun InsightsScreen(
    uiState: InsightsUiState,
    onRefresh: () -> Unit = {},
    onPeriodSelected: (InsightsPeriod) -> Unit = {},
    stealth: Boolean = false,
    modifier: Modifier = Modifier,
    nowMs: Long = System.currentTimeMillis(),
    budgets: List<BudgetRow> = emptyList(),
    categoryLimitsPaise: Map<String, Long> = emptyMap(),
    dismissals: Map<String, Long> = emptyMap(),
    consciencePrefs: ConsciencePrefs = DEFAULT_CONSCIENCE_PREFS,
    trackedBills: List<TrackedBill> = emptyList(),
    billRemindersOptIn: Boolean = false,
    billReminderDenied: Boolean = false,
    dismissedRecurring: Set<String> = emptySet(),
    onDismissFact: (String) -> Unit = {},
    onApplyBudgetTemplate: ((String, Long) -> Unit)? = null,
    onToggleBillReminders: (Boolean) -> Unit = {},
    onDismissRecurring: (String) -> Unit = {},
    onRestoreRecurring: (InsightsRecurring) -> Unit = {},
    onOpenShareCard: (ShareCardPeriod) -> Unit = {},
    onOpenLedger: () -> Unit = {},
    onOpenLedgerForMerchant: (String) -> Unit = { onOpenLedger() },
    /** Ranked-row drill: opens the ledger through the nearest expressible filter. */
    onOpenLedgerFilter: (InsightsLedgerFilter) -> Unit = { onOpenLedger() },
    onSaveBudget: (BudgetRow) -> Unit = {},
    onDeleteBudget: (String) -> Unit = {},
) {
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var groupBy by rememberSaveable { mutableStateOf(InsightsGroupBy.CATEGORY) }
    var detail by remember { mutableStateOf<InsightsCategoryDetail?>(null) }
    var editingBudgetCategory by remember { mutableStateOf<String?>(null) }
    var managingRecurring by rememberSaveable { mutableStateOf(false) }
    val analytics = uiState.analytics
    val cardTxs = uiState.cardTxs
    val priceTxs = remember(cardTxs) {
        cardTxs.map {
            PriceChangeTxLike(it.merchant, it.amountPaise, it.isIncome, it.timestampMs, it.isDeleted)
        }
    }
    val budgetCard = remember(cardTxs, budgets, categoryLimitsPaise, nowMs) {
        buildCategoryBudgetsCard(budgets, categoryLimitsPaise, cardTxs, nowMs)
    }
    val alertStrips = remember(budgetCard, stealth) {
        buildBudgetAlertStrips(budgetCard, stealth)
    }
    val outlook = remember(cardTxs, nowMs, analytics?.monthLabel, stealth) {
        buildMonthOutlook(cardTxs, nowMs, analytics?.monthLabel.orEmpty(), stealth)
    }
    val worthNotingRows = remember(cardTxs, nowMs, dismissals, consciencePrefs, trackedBills, stealth) {
        buildWorthNotingRows(
            txs = cardTxs,
            nowMs = nowMs,
            inputs = WorthNotingInputs(
                consciencePrefs = consciencePrefs,
                trackedBills = trackedBills,
                dismissals = dismissals,
                stealth = stealth,
            ),
        )
    }
    val consistencyCard = remember(cardTxs, nowMs) { buildConsistencyCard(cardTxs, nowMs) }

    val paydayFeeds = remember(uiState.recurring, trackedBills) {
        paydayObligations(uiState.recurring, trackedBills)
    }
    val paydayDerived = remember(cardTxs, nowMs) {
        paydayDerivedTotal(cardTxs.map { it.toBalanceTxLike() }, nowMs)
    }
    val paydayCard = remember(paydayDerived, paydayFeeds, uiState.cardBills, nowMs, stealth) {
        buildPaydayCard(
            derivedTotalPaise = paydayDerived,
            obligations = paydayFeeds,
            cardBills = uiState.cardBills,
            nowMs = nowMs,
            stealth = stealth,
        )
    }
    val heatmapCard = remember(cardTxs, nowMs) {
        buildHeatmapCard(
            cardTxs.map { RhythmTx(it.timestampMs, it.amountPaise, it.isIncome) },
            nowMs,
        )
    }
    val recurringSection = remember(uiState.recurring, priceTxs, nowMs, dismissedRecurring, stealth) {
        buildRecurringSection(
            subs = uiState.recurring,
            nowMs = nowMs,
            txs = priceTxs,
            dismissedKeys = dismissedRecurring,
            stealth = stealth,
        )
    }

    if (managingRecurring) {
        BackHandler { managingRecurring = false }
        RecurringScreen(
            subs = uiState.recurring,
            dismissedKeys = dismissedRecurring,
            txs = priceTxs,
            nowMs = nowMs,
            stealth = stealth,
            onBack = { managingRecurring = false },
            onDismiss = onDismissRecurring,
            onRestore = onRestoreRecurring,
            onOpenLedger = onOpenLedgerForMerchant,
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        val extra = LocalKharchaExtraColors.current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "Insights", style = MaterialTheme.typography.headlineMedium)
            if (analytics != null && uiState.error == null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, extra.hairline),
                    modifier = Modifier.size(48.dp),
                ) {
                    IconButton(
                        onClick = { onOpenShareCard(shareCardPeriodFor(analytics.period)) },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Icon(
                            imageVector = InsightsShareIcon,
                            contentDescription = "Share summary",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        when {
            uiState.error != null -> Column(modifier = Modifier.fillMaxWidth()) {
                ExpressiveEmptyState(
                    title = "Couldn't load insights",
                    message = errorSubtitle("Couldn't load insights", uiState.error),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Retry")
                }
            }
            analytics == null -> MonthBarsLoadingReserve(modifier = Modifier.fillMaxWidth())
            else -> {
                if (alertStrips.isNotEmpty()) {
                    BudgetAlertStripsView(
                        strips = alertStrips,
                        onOpenBudget = { category -> editingBudgetCategory = category },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                DonutCard(
                    analytics = analytics,
                    selectedCategory = selectedCategory,
                    onSelectCategory = { category ->
                        selectedCategory = if (selectedCategory == category) null else category
                    },
                    onPeriodSelected = onPeriodSelected,
                    stealth = stealth,
                    modifier = Modifier.fillMaxWidth(),
                )

                CategoryBudgetsCardView(
                    card = budgetCard,
                    stealth = stealth,
                    onApplyTemplate = onApplyBudgetTemplate,
                    onOpenBudget = { category -> editingBudgetCategory = category },
                    modifier = Modifier.fillMaxWidth(),
                )

                MonthOutlookCardView(card = outlook, modifier = Modifier.fillMaxWidth())

                WhereItWentCard(
                    where = analytics.whereItWent,
                    monthLabel = analytics.monthLabel,
                    stealth = stealth,
                    onSelectRow = { row ->
                        detail = buildCategoryDetail(
                            title = row.label,
                            categories = row.categories,
                            txsByCategory = analytics.txsByCategory,
                            periodTotalPaise = analytics.whereItWent.totalPaise,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                AnalyticsBreakdownCard(
                    grouped = analytics.groupings[groupBy]
                        ?: InsightsGrouped(groupBy, emptyList(), 0L),
                    selected = groupBy,
                    onSelectGroupBy = { groupBy = it },
                    topMerchants = analytics.topMerchants,
                    trend = analytics.trend,
                    stealth = stealth,
                    onOpenFilter = onOpenLedgerFilter,
                    modifier = Modifier.fillMaxWidth(),
                )

                WorthNotingCardView(
                    rows = worthNotingRows,
                    onDismiss = onDismissFact,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = "Monthly history",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                )
                if (uiState.series.isEmpty()) {
                    ExpressiveEmptyState(
                        title = "No monthly history yet",
                        message = "Once counted transactions span a month, your monthly spending will appear here.",
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    MonthBars(
                        series = uiState.series,
                        stealth = stealth,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    uiState.spendDeltaPct?.let { delta ->
                        Text(
                            text = buildString {
                                val latest = uiState.series.last()
                                val qualifier = if (!latest.complete) " (this month is still in progress)" else ""
                                when {
                                    delta == 0L -> append("Latest month spending is about the same as the month before$qualifier.")
                                    delta > 0 -> append("Latest month spending is up $delta% from the month before$qualifier.")
                                    else -> append("Latest month spending is down ${-delta}% from the month before$qualifier.")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    if (uiState.series.size == 1) {
                        Text(
                            text = "Only one month of history so far.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    uiState.series.forEach { entry ->
                        MonthRow(
                            entry = entry,
                            stealth = stealth,
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        )
                    }
                }

                RemindersCardView(
                    optIn = billRemindersOptIn,
                    denied = billReminderDenied,
                    onToggle = onToggleBillReminders,
                    modifier = Modifier.fillMaxWidth(),
                )

                paydayCard?.let { card ->
                    PaydayCardView(card = card, modifier = Modifier.fillMaxWidth())
                }

                HeatmapCardView(
                    card = heatmapCard,
                    stealth = stealth,
                    modifier = Modifier.fillMaxWidth(),
                )

                ConsistencyCardView(
                    card = consistencyCard,
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                )

                RecurringSectionView(
                    section = recurringSection,
                    onDismiss = onDismissRecurring,
                    onOpen = { onOpenLedgerForMerchant(it.merchant) },
                    onManage = { managingRecurring = true },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    detail?.let { shown ->
        CategoryDetailSheet(
            detail = shown,
            stealth = stealth,
            onDismiss = { detail = null },
        )
    }

    editingBudgetCategory?.let { category ->
        val existing = budgets.firstOrNull { it.category == category }
        InsightsBudgetEditDialog(
            category = category,
            existing = existing,
            seedPaise = budgetCard.rows.firstOrNull { it.category == category }?.limitPaise,
            stealth = stealth,
            nowMs = nowMs,
            onDismiss = { editingBudgetCategory = null },
            onSave = { row ->
                onSaveBudget(row)
                editingBudgetCategory = null
            },
            onDelete = existing?.let { row ->
                fun() {
                    onDeleteBudget(row.id)
                    editingBudgetCategory = null
                }
            },
        )
    }
}

/**
 * Budget editor opened from a category-budget row: the category is fixed by
 * the tapped row, the rest mirrors the JS BudgetEditSheet fields (kind, base
 * amount, cycle day, rollover for LIMIT). Saving goes through PlanStore in the
 * caller, so the insights list refreshes from the same data flow.
 */
@Composable
private fun InsightsBudgetEditDialog(
    category: String,
    existing: BudgetRow?,
    seedPaise: Long?,
    stealth: Boolean,
    nowMs: Long,
    onDismiss: () -> Unit,
    onSave: (BudgetRow) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val seed = remember(category, existing, seedPaise) { budgetEditDraft(category, existing, seedPaise) }
    var kind by remember(seed) { mutableStateOf(seed.kind) }
    var amount by remember(seed) { mutableStateOf(seed.amountText) }
    var cycleText by remember(seed) { mutableStateOf(seed.cycleStartDayText) }
    var rollover by remember(seed) { mutableStateOf(seed.rolloverEnabled) }

    val draft = BudgetEditDraft(
        category = category,
        kind = kind,
        amountText = amount,
        cycleStartDayText = cycleText,
        rolloverEnabled = rollover,
    )
    val row = budgetDraftToRow(draft, existing, nowMs)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "New budget" else "Edit budget") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = "Category: $category", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "Kind",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BudgetKind.entries.forEach { option ->
                        FilterChip(
                            selected = kind == option,
                            onClick = { kind = option },
                            label = { Text(budgetKindLabel(option)) },
                        )
                    }
                }
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = sanitizePlanRupeeInput(it) },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = amount.isNotEmpty() && row == null,
                )
                if (row != null) {
                    Text(
                        text = formatInsightsMoney(row.basePaise, stealth),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = cycleText,
                    onValueChange = { cycleText = it.filter(Char::isDigit) },
                    label = { Text("Cycle start day (1-28)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Roll unused amount", modifier = Modifier.weight(1f))
                    Switch(
                        checked = kind == BudgetKind.LIMIT && rollover,
                        onCheckedChange = { rollover = it },
                        enabled = kind == BudgetKind.LIMIT,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = row != null, onClick = { row?.let(onSave) }) {
                Text("Save")
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("Delete") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun DonutCard(
    analytics: InsightsAnalytics,
    selectedCategory: String?,
    onSelectCategory: (String) -> Unit,
    onPeriodSelected: (InsightsPeriod) -> Unit,
    stealth: Boolean,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    val donut = analytics.donut
    // Set while a drag is over the ring; the callout under the ring reads it.
    var scrubRow by remember(donut.rows) { mutableStateOf<InsightsDonutRow?>(null) }
    Surface(
        modifier = modifier.padding(bottom = 18.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extra.hairline),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(text = "Spend Breakdown", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = formatInsightsMoney(donut.grandTotalPaise, stealth),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = analytics.trailingLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = Color.Transparent,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    InsightsPeriod.entries.forEach { option ->
                        val isSelected = analytics.period == option
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .sizeIn(minHeight = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .semantics { selected = isSelected }
                                .clickable(role = Role.Tab) { onPeriodSelected(option) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .width(18.dp)
                                    .height(2.dp)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    ),
                            )
                        }
                    }
                }
            }
            if (donut.rows.isEmpty()) {
                ExpressiveEmptyState(
                    title = "No expenses logged yet",
                    message = "Add an expense to see your category breakdown.",
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                )
            } else {
                val hasSelection = selectedCategory != null &&
                    donut.rows.any { it.category == selectedCategory }
                BoxWithConstraints(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    val stackVertically = maxWidth < 400.dp
                    val ring: @Composable () -> Unit = {
                        DonutRing(
                            rows = donut.rows,
                            grandTotalPaise = donut.grandTotalPaise,
                            selectedCategory = selectedCategory,
                            onSelectCategory = onSelectCategory,
                            onScrub = { scrubRow = it },
                            stealth = stealth,
                            periodLabel = analytics.windowLabel,
                        )
                    }
                    val legend: @Composable (Modifier) -> Unit = { legendModifier ->
                        Column(
                            modifier = legendModifier,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            donut.rows.forEach { row ->
                                DonutLegendRow(
                                    row = row,
                                    selected = row.category == selectedCategory,
                                    dimmed = hasSelection && row.category != selectedCategory,
                                    stealth = stealth,
                                    onSelect = { onSelectCategory(row.category) },
                                )
                            }
                        }
                    }
                    if (stackVertically) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ring()
                            legend(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            ring()
                            legend(Modifier.weight(1f))
                        }
                    }
                }
                scrubRow?.let { row ->
                    KharchaPill(
                        text = donutScrubLabel(row, stealth),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

private val InsightsShareIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "InsightsShare",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(15f, 8f)
            lineTo(9f, 11.2f)
            moveTo(9f, 12.8f)
            lineTo(15f, 16f)
        }
        listOf(18f to 6f, 6f to 12f, 18f to 18f).forEach { (cx, cy) ->
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
            ) {
                moveTo(cx + 2.5f, cy)
                arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, cx - 2.5f, cy)
                arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, cx + 2.5f, cy)
                close()
            }
        }
    }.build()
}

private fun categoryColor(hex: String, fallback: Color): Color =
    IconMath.parseHex(hex)?.let { Color(it) } ?: fallback

@Composable
private fun DonutRing(
    rows: List<InsightsDonutRow>,
    grandTotalPaise: Long,
    selectedCategory: String?,
    onSelectCategory: (String) -> Unit,
    onScrub: (InsightsDonutRow?) -> Unit,
    stealth: Boolean,
    periodLabel: String,
) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val fallbackCategoryColor = MaterialTheme.colorScheme.onSurfaceVariant
    val hasSelection = selectedCategory != null && rows.any { it.category == selectedCategory }
    val selectedRow = rows.firstOrNull { it.category == selectedCategory }
    val centerAmount = selectedRow?.amountPaise ?: grandTotalPaise

    // Pointer handlers keep running across recompositions (the gesture must not
    // restart mid-drag), so they read the latest callbacks/selection through
    // these holders instead of capturing a stale composition.
    val currentSelected by rememberUpdatedState(selectedCategory)
    val currentOnSelect by rememberUpdatedState(onSelectCategory)
    val currentOnScrub by rememberUpdatedState(onScrub)

    Box(modifier = Modifier.size(132.dp), contentAlignment = Alignment.Center) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                // The legend below exposes every slice as a labeled, selectable row,
                // so the painted ring stays a sighted-only shortcut for TalkBack.
                .clearAndSetSemantics {}
                .pointerInput(rows, grandTotalPaise) {
                    detectTapGestures { offset ->
                        donutRowAt(
                            offset = offset,
                            width = size.width.toFloat(),
                            height = size.height.toFloat(),
                            rows = rows,
                            grandTotalPaise = grandTotalPaise,
                        )?.let { currentOnSelect(it.category) }
                    }
                }
                .pointerInput(rows, grandTotalPaise) {
                    fun rowAt(offset: Offset): InsightsDonutRow? = donutRowAt(
                        offset = offset,
                        width = size.width.toFloat(),
                        height = size.height.toFloat(),
                        rows = rows,
                        grandTotalPaise = grandTotalPaise,
                    )
                    fun scrubAt(offset: Offset) {
                        val row = rowAt(offset) ?: return
                        currentOnScrub(row)
                        // Select without toggling: a scrub landing on the
                        // already-selected slice must keep it, not clear it.
                        if (row.category != currentSelected) currentOnSelect(row.category)
                    }
                    detectDragGesturesAfterLongPress(
                        // Show the callout on long press; selection changes on
                        // movement so a long press + release still reads as a tap.
                        onDragStart = { offset -> rowAt(offset)?.let(currentOnScrub) },
                        onDrag = { change, _ ->
                            change.consume()
                            scrubAt(change.position)
                        },
                        onDragEnd = { currentOnScrub(null) },
                        onDragCancel = { currentOnScrub(null) },
                    )
                },
        ) {
            val stroke = 11.dp.toPx()
            val selectedStroke = 13.dp.toPx()
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = stroke),
            )
            var start = -90f
            rows.forEach { row ->
                val sweep = if (grandTotalPaise > 0L) {
                    (row.amountPaise.toDouble() / grandTotalPaise.toDouble() * 360.0).toFloat()
                } else {
                    0f
                }
                if (sweep > 0f) {
                    val isSelected = row.category == selectedCategory
                    drawArc(
                        color = categoryColor(row.color, fallbackCategoryColor).copy(
                            alpha = if (hasSelection && !isSelected) 0.35f else 1f,
                        ),
                        startAngle = start,
                        sweepAngle = sweep,
                        useCenter = false,
                        style = Stroke(
                            width = if (isSelected) selectedStroke else stroke,
                            cap = StrokeCap.Butt,
                        ),
                    )
                }
                start += sweep
            }
        }
        val amountText = formatInsightsMoney(centerAmount, stealth)
        val baseAmountStyle = MaterialTheme.typography.titleSmall.copy(
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum",
        )
        var amountFontSize by remember(amountText) { mutableStateOf(baseAmountStyle.fontSize) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = amountText,
                style = baseAmountStyle.copy(fontSize = amountFontSize),
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                onTextLayout = { result ->
                    if (result.didOverflowWidth && amountFontSize.value > 8.5f) {
                        amountFontSize = (amountFontSize.value - 0.5f).sp
                    }
                },
            )
            Text(
                // The donut hole shows the date range only: "Last N days" is
                // already the trailing label above, and the full string does
                // not fit the hole at any font size.
                text = selectedRow?.let {
                    "${it.category} · ${insightsSharePctLabel(it.pct, it.amountPaise)}"
                }
                    ?: periodLabel.substringAfter("· ", periodLabel),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = if (selectedRow != null) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Slice under a touch point on the ring: the angle helper plus the same
 * cumulative sweeps the arcs are drawn with.
 */
private fun donutRowAt(
    offset: Offset,
    width: Float,
    height: Float,
    rows: List<InsightsDonutRow>,
    grandTotalPaise: Long,
): InsightsDonutRow? {
    if (rows.isEmpty() || grandTotalPaise <= 0L) return null
    val degrees = donutAngleDegrees(offset.x, offset.y, width / 2f, height / 2f)
    return rows.getOrNull(donutSliceIndex(degrees, rows, grandTotalPaise))
}

@Composable
private fun DonutLegendRow(
    row: InsightsDonutRow,
    selected: Boolean,
    dimmed: Boolean,
    stealth: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 48.dp)
            .alpha(if (dimmed) 0.5f else 1f)
            .clickable(role = Role.Button, onClick = onSelect)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .width(12.dp)
                .height(4.dp)
                .background(
                    categoryColor(row.color, MaterialTheme.colorScheme.onSurfaceVariant),
                    CircleShape,
                ),
        )
        Text(
            text = row.category,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (stealth) {
                INSIGHTS_STEALTH_MASK
            } else {
                "${Money.formatPaise(row.amountPaise)} · ${insightsSharePctLabel(row.pct, row.amountPaise)}"
            },
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun WhereItWentCard(
    where: InsightsWhereItWent,
    monthLabel: String,
    stealth: Boolean,
    onSelectRow: (InsightsWhereRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (where.rows.isEmpty()) return
    val extra = LocalKharchaExtraColors.current
    Surface(
        modifier = modifier.padding(bottom = 18.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extra.hairline),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = "Where it went",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = formatInsightsMoney(where.totalPaise, stealth),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            where.rows.forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider(color = extra.hairline)
                WhereItWentRow(row = row, stealth = stealth, onSelect = { onSelectRow(row) })
            }
            Text(
                text = "$monthLabel · Calendar month so far",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun WhereItWentRow(
    row: InsightsWhereRow,
    stealth: Boolean,
    onSelect: () -> Unit,
) {
    val extra = LocalKharchaExtraColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 48.dp)
            .clickable(role = Role.Button, onClick = onSelect)
            .padding(vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = row.label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = formatInsightsMoney(row.spendPaise, stealth),
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(extra.hairline, CircleShape),
            ) {
                val fill = if (row.sharePct == 0L && row.spendPaise > 0L) {
                    Modifier.width(4.dp)
                } else {
                    Modifier.fillMaxWidth((row.sharePct / 100f).coerceIn(0f, 1f))
                }
                Box(
                    modifier = fill
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
            }
            Text(
                text = insightsSharePctLabel(row.sharePct, row.spendPaise),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 36.dp),
            )
        }
    }
}

@Composable
private fun AnalyticsBreakdownCard(
    grouped: InsightsGrouped,
    selected: InsightsGroupBy,
    onSelectGroupBy: (InsightsGroupBy) -> Unit,
    topMerchants: List<InsightsGroupRow>,
    trend: List<InsightsTrendPoint>,
    stealth: Boolean,
    onOpenFilter: (InsightsLedgerFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    KharchaCard(modifier = modifier.padding(bottom = 18.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = "Breakdown",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            MoneyText(
                paise = grouped.totalPaise,
                stealth = stealth,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier
                .padding(top = 10.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            InsightsGroupBy.entries.forEach { option ->
                KharchaPill(
                    text = option.label,
                    selected = selected == option,
                    selectable = true,
                    onClick = { onSelectGroupBy(option) },
                )
            }
        }
        if (grouped.rows.isEmpty()) {
            Text(
                text = "No spend in this period.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        } else {
            Column(modifier = Modifier.padding(top = 6.dp)) {
                grouped.rows.forEachIndexed { index, row ->
                    if (index > 0) HorizontalDivider(color = extra.hairline)
                    GroupedSpendRow(
                        row = row,
                        stealth = stealth,
                        onClick = if (row.isAggregate) {
                            null
                        } else {
                            { onOpenFilter(InsightsLedgerFilter(selected, row.key, row.label)) }
                        },
                    )
                }
            }
        }

        if (topMerchants.isNotEmpty()) {
            Text(
                text = "Top merchants",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp),
            )
            Column(modifier = Modifier.padding(top = 4.dp)) {
                topMerchants.forEachIndexed { index, row ->
                    if (index > 0) HorizontalDivider(color = extra.hairline)
                    GroupedSpendRow(
                        row = row,
                        stealth = stealth,
                        onClick = {
                            onOpenFilter(InsightsLedgerFilter(InsightsGroupBy.MERCHANT, row.key, row.label))
                        },
                    )
                }
            }
        }

        Text(
            text = "Daily spend",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 16.dp),
        )
        if (trend.isEmpty()) {
            Text(
                text = "No spend in this period.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        } else {
            SpendTrendChart(points = trend, stealth = stealth, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** Ranked row: label + stealth-aware amount over a share bar. Tappable unless an aggregate. */
@Composable
private fun GroupedSpendRow(
    row: InsightsGroupRow,
    stealth: Boolean,
    onClick: (() -> Unit)?,
) {
    val clickModifier = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(clickModifier)
            .padding(vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = row.label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            MoneyText(
                paise = row.spendPaise,
                stealth = stealth,
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            KharchaProgressBar(
                fraction = row.sharePctFloored / 100f,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = insightsSharePctLabel(row.sharePctFloored, row.spendPaise),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 36.dp),
            )
        }
    }
}

/** Simple polyline of daily spend normalised to the window's peak, with a baseline. */
@Composable
private fun SpendTrendChart(
    points: List<InsightsTrendPoint>,
    stealth: Boolean,
    modifier: Modifier = Modifier,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val peak = points.maxOf { it.spendPaise }
    val maxSpend = peak.coerceAtLeast(1L)
    Canvas(modifier = modifier.fillMaxWidth().height(88.dp)) {
        val w = size.width
        val h = size.height
        drawLine(
            color = trackColor,
            start = Offset(0f, h),
            end = Offset(w, h),
            strokeWidth = 1.dp.toPx(),
        )
        if (points.size == 1) {
            val y = h - (points[0].spendPaise.toFloat() / maxSpend.toFloat()) * h
            drawCircle(color = lineColor, radius = 3.dp.toPx(), center = Offset(w / 2f, y))
        } else {
            for (index in 1 until points.size) {
                val x0 = (index - 1).toFloat() / (points.size - 1).toFloat() * w
                val x1 = index.toFloat() / (points.size - 1).toFloat() * w
                val y0 = h - (points[index - 1].spendPaise.toFloat() / maxSpend.toFloat()) * h
                val y1 = h - (points[index].spendPaise.toFloat() / maxSpend.toFloat()) * h
                drawLine(
                    color = lineColor,
                    start = Offset(x0, y0),
                    end = Offset(x1, y1),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = points.first().label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Peak",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MoneyText(
                paise = peak,
                stealth = stealth,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Text(
            text = points.last().label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryDetailSheet(
    detail: InsightsCategoryDetail,
    stealth: Boolean,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = detail.title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(formatInsightsMoney(detail.totalPaise, stealth))
                            append(" · ${detail.totalCount} transaction")
                            if (detail.totalCount != 1) append('s')
                            append(" · ${detail.sharePctFloored}% of month so far")
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onDismiss, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text(text = "Close")
                }
            }
            HorizontalDivider(color = LocalKharchaExtraColors.current.hairline)
            if (detail.rows.isEmpty()) {
                Text(
                    text = "No transactions",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                )
            } else {
                Column(
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    detail.rows.forEachIndexed { index, tx ->
                        if (index > 0) {
                            HorizontalDivider(color = LocalKharchaExtraColors.current.hairline)
                        }
                        CategoryDetailRow(tx = tx, stealth = stealth)
                    }
                    if (detail.hasMore) {
                        Text(
                            text = "Showing ${detail.rows.size} of ${detail.totalCount}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryDetailRow(tx: InsightsDetailTx, stealth: Boolean) {
    val primary = insightsDetailPrimaryLabel(tx.merchant, tx.category)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = primary,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = insightsDetailDate(tx.timestampMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = formatInsightsMoney(tx.amountPaise, stealth),
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun MonthBarsLoadingReserve(modifier: Modifier = Modifier) {
    // Same chart footprint as loaded bars: no layout shift when data lands.
    Box(
        modifier = modifier
            .height(168.dp)
            .sizeIn(minHeight = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Loading insights…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatCompactBarValue(paise: Long, stealth: Boolean): String {
    if (stealth) return INSIGHTS_STEALTH_MASK
    val rupees = paise / 100L
    return when {
        rupees >= 100_000L -> {
            val tenths = (rupees + 5_000L) / 10_000L
            if (tenths >= 100L || tenths % 10L == 0L) "₹${tenths / 10L}L" else "₹${tenths / 10L}.${tenths % 10L}L"
        }
        rupees >= 1_000L -> {
            val tenths = (rupees + 50L) / 100L
            if (tenths >= 100L || tenths % 10L == 0L) "₹${tenths / 10L}k" else "₹${tenths / 10L}.${tenths % 10L}k"
        }
        else -> "₹$rupees"
    }
}

@Composable
private fun MonthBars(
    series: List<PeriodSeriesEntry>,
    stealth: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val maxSpend = series.maxOf { it.spendPaise }.coerceAtLeast(1L)
    var selectedIndex by remember(series) { mutableStateOf(series.lastIndex) }
    val activeIndex = selectedIndex.coerceIn(0, series.lastIndex)
    val barShape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
    BoxWithConstraints(modifier = modifier.height(168.dp)) {
        val barMaxHeight = (maxHeight - 22.dp).coerceAtLeast(0.dp)
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            series.forEachIndexed { index, entry ->
                val isActive = index == activeIndex
                val fraction = entry.spendPaise.toFloat() / maxSpend.toFloat()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(role = Role.Button) { selectedIndex = index },
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (isActive && entry.spendPaise > 0L) {
                        Text(
                            text = formatCompactBarValue(entry.spendPaise, stealth),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum",
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (entry.spendPaise == 0L) 0.dp else (barMaxHeight * fraction).coerceAtLeast(4.dp))
                            .background(
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                                },
                                shape = barShape,
                            ),
                    )
                }
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        series.forEachIndexed { index, entry ->
            val isActive = index == activeIndex
            Text(
                text = entry.label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = if (isActive) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MonthRow(entry: PeriodSeriesEntry, stealth: Boolean = false, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = entry.label, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = buildString {
                        append("${entry.countedRows} counted")
                        if (!entry.complete) append(" · month in progress")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (entry.incomePaise > 0) {
                    Text(
                        text = "Income ${formatInsightsMoney(entry.incomePaise, stealth)}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = formatInsightsMoney(entry.spendPaise, stealth),
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            )
        }
    }
}

@Composable
private fun MonthOutlookCardView(card: MonthOutlookCard, modifier: Modifier = Modifier) {
    if (!card.visible) return
    KharchaCard(modifier = modifier.padding(bottom = 18.dp)) {
        Text(text = card.title, style = MaterialTheme.typography.titleMedium)
        Text(
            text = card.caption,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        card.projection?.let { OutlookRowView(it) }
        card.savings?.let { OutlookRowView(it) }
        card.runway?.let { OutlookRowView(it) }
    }
}

@Composable
private fun OutlookRowView(row: OutlookRow) {
    Column(modifier = Modifier.padding(bottom = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(text = row.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                text = row.value,
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                textAlign = TextAlign.End,
            )
        }
        row.detail?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ConsistencyCardView(card: ConsistencyCard, modifier: Modifier = Modifier) {
    KharchaCard(modifier = modifier.padding(bottom = 18.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = "Consistency",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${card.scorePct}% · ${card.label}",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        WavyConsistencyBar(
            fraction = card.fraction,
            activeColor = MaterialTheme.colorScheme.primary,
            trackColor = LocalKharchaExtraColors.current.hairline,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .height(28.dp),
        )
        Text(
            text = card.daySummary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun WavyConsistencyBar(
    fraction: Float,
    activeColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
) {
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier.drawWithCache {
            val strokeWidthPx = 4.dp.toPx()
            val startX = strokeWidthPx / 2f
            val usableWidth = (size.width - strokeWidthPx).coerceAtLeast(0f)
            if (usableWidth <= 0f) {
                return@drawWithCache onDrawBehind { }
            }
            val endX = startX + usableWidth
            val centerY = size.height / 2f
            val amplitude = ((size.height - strokeWidthPx) * 0.32f).coerceAtMost(6.dp.toPx())
            val stepPx = 2.dp.toPx().coerceAtLeast(1f)
            val omega = (4.5 * 2.0 * PI) / usableWidth.toDouble()

            fun buildWavePath(toX: Float): Path {
                val path = Path()
                var x = startX
                val firstY = centerY + (sin(0.0) * amplitude).toFloat()
                path.moveTo(startX, firstY)
                while (x < toX) {
                    x = (x + stepPx).coerceAtMost(toX)
                    val y = centerY + (sin((x - startX).toDouble() * omega) * amplitude).toFloat()
                    path.lineTo(x, y)
                }
                return path
            }

            val strokeStyle = Stroke(
                width = strokeWidthPx,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            )
            val activeEndX = startX + usableWidth * clamped
            val trackPath = if (clamped < 1f) buildWavePath(endX) else null
            val activePath = if (clamped > 0f) buildWavePath(activeEndX) else null

            onDrawBehind {
                if (trackPath != null) {
                    drawPath(path = trackPath, color = trackColor, style = strokeStyle)
                }
                if (activePath != null) {
                    drawPath(path = activePath, color = activeColor, style = strokeStyle)
                }
            }
        },
    )
}

@Composable
private fun WorthNotingCardView(
    rows: List<WorthNotingRow>,
    onDismiss: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) return
    KharchaCard(modifier = modifier.padding(bottom = 18.dp)) {
        Text(
            text = "Worth noting",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = row.label,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = "Dismiss ${row.label}" }
                        .clickable(
                            role = Role.Button,
                            onClickLabel = "Dismiss ${row.label}",
                        ) { onDismiss(row.dismissKey) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "✕",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
            }
        }
    }
}

@Composable
private fun BudgetAlertStripsView(
    strips: List<BudgetAlertStrip>,
    onOpenBudget: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    Column(
        modifier = modifier.padding(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        strips.forEach { strip ->
            val tint = if (strip.status == io.kharcha.logic.BudgetTrafficStatus.OVER) {
                extra.spendOver
            } else {
                extra.warn
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = tint.copy(alpha = 0.1f),
                border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = 48.dp)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = "Edit ${strip.category} budget",
                        ) { onOpenBudget(strip.category) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .height(32.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(tint),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = strip.category,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
                            ) {
                                Text(
                                    text = strip.verdict,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Text(
                            text = strip.detail,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryBudgetsCardView(
    card: CategoryBudgetsCard,
    stealth: Boolean,
    onApplyTemplate: ((String, Long) -> Unit)?,
    onOpenBudget: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    KharchaCard(modifier = modifier.padding(bottom = 18.dp)) {
        Text(
            text = "Category Budgets",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        if (card.rows.isEmpty()) {
            Text(
                text = "Set a monthly limit per category to track traffic-light alerts.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "Quick templates",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CATEGORY_BUDGET_TEMPLATES.forEach { (category, limitPaise) ->
                    KharchaPill(
                        text = categoryBudgetTemplateLabel(category, limitPaise),
                        onClick = onApplyTemplate?.let { apply -> { apply(category, limitPaise) } },
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                card.rows.forEach { row ->
                    val barColor = when (row.status) {
                        io.kharcha.logic.BudgetTrafficStatus.OVER -> extra.spendOver
                        io.kharcha.logic.BudgetTrafficStatus.WARN -> extra.warn
                        io.kharcha.logic.BudgetTrafficStatus.OK -> MaterialTheme.colorScheme.primary
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sizeIn(minHeight = 48.dp)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = "Edit ${row.category} budget",
                            ) { onOpenBudget(row.category) },
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = row.category,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = categoryBudgetLegend(row, stealth),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = barColor,
                                textAlign = TextAlign.End,
                            )
                        }
                        KharchaProgressBar(fraction = row.barPct / 100f, color = barColor)
                    }
                }
            }
        }
        val templateCategories = if (card.rows.isEmpty()) {
            CATEGORY_BUDGET_TEMPLATES.map { it.first }.toSet()
        } else {
            emptySet()
        }
        val extraCategories = remember(card.unbudgetedCategories, templateCategories) {
            card.unbudgetedCategories
                .distinct()
                .filterNot { it in templateCategories }
                .take(6)
        }
        if (extraCategories.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                extraCategories.forEach { category ->
                    KharchaPill(text = "+ $category", onClick = { onOpenBudget(category) })
                }
            }
        }
    }
}

private fun InsightsCardTx.toBalanceTxLike(): BalanceTxLike = BalanceTxLike(
    id = id,
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    timestampMs = timestampMs,
    isDeleted = isDeleted,
    bankName = bankName,
    accountMask = accountMask,
    balancePaise = balancePaise,
    paymentMethod = paymentMethod,
)

/** Heatmap opacities by intensity level, matching the JS `INTENSITY_OPACITY`. */
private val HEATMAP_OPACITY: List<Float> = listOf(0.08f, 0.25f, 0.48f, 0.72f, 1f)

@Composable
private fun RemindersCardView(
    optIn: Boolean,
    denied: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    KharchaCard(modifier = modifier.padding(bottom = 18.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Reminders", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = billReminderStatusLabel(optIn = optIn, denied = denied),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = optIn, onCheckedChange = onToggle)
        }
    }
}

@Composable
private fun PaydayCardView(card: PaydayCardState, modifier: Modifier = Modifier) {
    val extra = LocalKharchaExtraColors.current
    KharchaCard(modifier = modifier.padding(bottom = 18.dp)) {
        Text(text = card.title, style = MaterialTheme.typography.titleMedium)
        card.projectedLabel?.let { projected ->
            Text(
                text = projected,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                ),
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        card.subline?.let { subline ->
            Text(
                text = subline,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (card.rows.isNotEmpty()) {
            HorizontalDivider(
                color = extra.hairline,
                modifier = Modifier.padding(vertical = 10.dp),
            )
            card.rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = row.dateLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.widthIn(min = 48.dp),
                    )
                    Text(
                        text = row.label,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    val amountLabel = row.amountLabel
                    if (amountLabel != null) {
                        Text(
                            text = amountLabel,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            textAlign = TextAlign.End,
                        )
                    } else {
                        Text(
                            text = "Statement closes",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (card.overflow > 0) {
                Text(
                    text = "+${card.overflow} more in next 45 days",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun HeatmapCardView(
    card: HeatmapCard,
    stealth: Boolean,
    modifier: Modifier = Modifier,
) {
    var selectedDateKey by remember { mutableStateOf<String?>(null) }
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    val days = remember(card) {
        card.rows.flatMap { it.cells }.filterNotNull().sortedBy { it.dateKey }.takeLast(30)
    }
    val selectedDay = remember(days, selectedDateKey) {
        days.firstOrNull { it.dateKey == selectedDateKey }
    }
    val trendColor = when (card.trend) {
        io.kharcha.logic.RhythmTrend.UP -> LocalKharchaExtraColors.current.warn
        io.kharcha.logic.RhythmTrend.DOWN -> accent
        io.kharcha.logic.RhythmTrend.STABLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val trendBg = when (card.trend) {
        io.kharcha.logic.RhythmTrend.UP -> LocalKharchaExtraColors.current.warn.copy(alpha = 0.12f)
        io.kharcha.logic.RhythmTrend.DOWN -> accent.copy(alpha = 0.12f)
        io.kharcha.logic.RhythmTrend.STABLE -> track
    }
    KharchaCard(modifier = modifier.padding(bottom = 18.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = card.title, style = MaterialTheme.typography.titleMedium)
            Surface(
                color = trendBg,
                shape = CircleShape,
            ) {
                Text(
                    text = card.trendLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = trendColor,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        if (card.weekCount == 0 || days.isEmpty()) {
            Text(
                text = "No rhythm data yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp),
            )
        } else {
            val columns = 10
            val gridRows = remember(days) { days.chunked(columns) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                gridRows.forEach { rowDays ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        rowDays.forEach { day ->
                            val isSelected = day.dateKey == selectedDateKey
                            val cellShape = RoundedCornerShape(6.dp)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(cellShape)
                                    .background(
                                        if (day.level == 0) {
                                            track
                                        } else {
                                            accent.copy(alpha = HEATMAP_OPACITY[day.level])
                                        },
                                    )
                                    .then(
                                        if (isSelected) {
                                            Modifier.border(1.5.dp, accent, cellShape)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .clickable(role = Role.Button) {
                                        selectedDateKey =
                                            if (selectedDateKey == day.dateKey) null else day.dateKey
                                    }
                                    .semantics {
                                        contentDescription = "${day.dateKey}, spent " +
                                            formatInsightsAmountLabel(day.totalPaise, stealth)
                                        selected = isSelected
                                    },
                            )
                        }
                        repeat(columns - rowDays.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        selectedDay?.let { day ->
            Box(
                modifier = Modifier
                    .padding(top = 10.dp)
                    .sizeIn(minHeight = 48.dp)
                    .clickable(role = Role.Button) { selectedDateKey = null },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = "${day.dateKey} · ${formatInsightsMoney(day.totalPaise, stealth)} spent",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = card.footerLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Less",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HEATMAP_LEVELS.forEach { level ->
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (level == 0) track else accent.copy(alpha = HEATMAP_OPACITY[level])),
                    )
                }
                Text(
                    text = "More",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RecurringSectionView(
    section: RecurringSection,
    onDismiss: (String) -> Unit,
    onOpen: (RecurringRow) -> Unit = {},
    onManage: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(top = 8.dp)) {
        KharchaSectionHeader(
            title = "Recurring",
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = section.countLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (onManage != null) {
                        TextButton(
                            onClick = onManage,
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) {
                            Text("Manage")
                        }
                    }
                }
            },
        )
        if (section.rows.isEmpty()) {
            KharchaCard {
                Text(text = "No recurring subscriptions yet", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "Repeated charges from the same merchant will appear here automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        } else {
            section.rows.forEach { row ->
                KharchaCard(modifier = Modifier.padding(bottom = 10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sizeIn(minHeight = 48.dp)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = "Search ledger for ${row.merchant}",
                            ) { onOpen(row) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = row.merchant,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = row.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            row.priceChangeLabel?.let { priceChange ->
                                Text(
                                    text = priceChange,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalKharchaExtraColors.current.warn,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            text = row.amountLabel,
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        )
                        Box(
                            modifier = Modifier
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = "Dismiss ${row.merchant}" }
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = "Dismiss ${row.merchant}",
                                ) { onDismiss(row.dismissKey) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "✕",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                    }
                }
            }
        }
    }
}
