package io.kharcha.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.TrackedBill
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.pressScale
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CalendarUiState(
    val isLoading: Boolean = true,
    val transactions: List<CalendarTx> = emptyList(),
    val error: String? = null,
)

/**
 * Spending-calendar data over the seam. There is no calendar table: the
 * month grid is derived from [KharchaRepository.liveTransactions] with the
 * ported [io.kharcha.logic.SpendingCalendar] rules.
 */
class CalendarViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _uiState = MutableStateFlow(CalendarUiState())
    val uiState: StateFlow<CalendarUiState> = _uiState.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            // Keep the last grid on screen during a retry; only the first load is full-screen.
            _uiState.update { it.copy(isLoading = it.transactions.isEmpty(), error = null) }
            try {
                val rows = withContext(ioDispatcher) {
                    repository.liveTransactions().map(::toCalendarTx)
                }
                _uiState.value = CalendarUiState(isLoading = false, transactions = rows, error = null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, error = "Couldn't load transactions.")
                }
            }
        }
    }
}

private fun toCalendarTx(row: StoredTransaction): CalendarTx = CalendarTx(
    id = row.id,
    merchant = row.merchant,
    category = row.category,
    amountPaise = row.amountPaise,
    timestampMs = row.timestampMs,
    isIncome = row.isIncome,
    isDeleted = row.isDeleted,
    paymentMethod = row.paymentMethod,
)

fun calendarViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { CalendarViewModel(repository) }

/**
 * [stealth] masks every amount. The native app has no stealth setting yet, so
 * it is an explicit parameter (default false); the orchestrator can pass the
 * future setting in without touching this screen.
 *
 * [trackedBills] draws bill-due dots; empty until bills are wired in.
 * [onOpenDay] receives the selected day's local `YYYY-MM-DD` key for the
 * Ledger hand-off (the JS screen pushes `/(tabs)/ledger?date=...`).
 */
@Composable
fun CalendarRoute(
    repository: KharchaRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    trackedBills: List<TrackedBill> = emptyList(),
    onOpenDay: (String) -> Unit = {},
) {
    val viewModel: CalendarViewModel = viewModel(factory = calendarViewModelFactory(repository))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    CalendarScreen(
        uiState = uiState,
        onBack = onBack,
        modifier = modifier,
        stealth = stealth,
        trackedBills = trackedBills,
        onOpenDay = onOpenDay,
        onRetry = viewModel::refresh,
    )
}

@Composable
fun CalendarScreen(
    uiState: CalendarUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    trackedBills: List<TrackedBill> = emptyList(),
    onOpenDay: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    today: LocalDate = LocalDate.now(),
) {
    var cursor by remember { mutableStateOf(CalendarMonth(today.year, today.monthValue - 1)) }
    var selectedDay by remember { mutableStateOf<Int?>(null) }

    val totals = remember(uiState.transactions, cursor) {
        calendarDailyTotals(uiState.transactions, cursor)
    }
    val weeks = remember(totals, cursor) { calendarWeeks(totals, cursor) }
    val dueKeys = remember(trackedBills, cursor) { dueKeysForMonth(trackedBills, cursor) }
    val selectedDate = selectedDay?.let { dateOf(cursor, it) }
    val selectedCell = selectedDayCell(totals, selectedDay)
    val selectedTransactions = remember(uiState.transactions, cursor, selectedDay) {
        selectedDay?.let { selectedDayTransactions(uiState.transactions, cursor, it) } ?: emptyList()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text("Back")
            }
            Text(
                text = "Spending calendar",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CalendarArrowButton(
                glyph = "‹",
                label = "Previous month",
                onClick = {
                    cursor = shiftMonth(cursor, -1)
                    selectedDay = null
                },
            )
            Text(
                text = monthLabel(cursor),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            CalendarArrowButton(
                glyph = "›",
                label = "Next month",
                onClick = {
                    cursor = shiftMonth(cursor, 1)
                    selectedDay = null
                },
            )
        }

        val loadError = uiState.error
        if (loadError != null && uiState.transactions.isNotEmpty()) {
            Text(
                text = loadError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        when {
            uiState.isLoading && uiState.transactions.isEmpty() -> KharchaEmptyState(
                title = "Loading…",
                subtitle = "Your spending calendar will appear here.",
                modifier = Modifier.fillMaxWidth(),
            )

            loadError != null && uiState.transactions.isEmpty() -> KharchaEmptyState(
                title = "Couldn't load the calendar",
                subtitle = loadError,
                actionLabel = "Retry",
                onAction = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )

            else -> {
                KharchaCard(
                    modifier = Modifier.padding(top = 8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        WEEKDAY_LABELS.forEach { label ->
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        weeks.forEach { week ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                week.forEach { cell ->
                                    if (cell == null) {
                                        Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
                                    } else {
                                        val date = dateOf(cursor, cell.day)
                                        if (date == null) {
                                            Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
                                        } else {
                                            val isToday = isToday(date, today)
                                            val isSelected = selectedDay == cell.day
                                            val isDue = dateKey(date) in dueKeys
                                            CalendarDayBox(
                                                modifier = Modifier.weight(1f),
                                                cell = cell,
                                                date = date,
                                                isToday = isToday,
                                                isSelected = isSelected,
                                                isDue = isDue,
                                                stealth = stealth,
                                                onClick = {
                                                    selectedDay = if (selectedDay == cell.day) null else cell.day
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (!monthHasSpend(totals)) {
                    Text(
                        text = "No spend this month yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (selectedDate != null && selectedCell != null) {
                        val selectedIsDue = dateKey(selectedDate) in dueKeys
                        KharchaCard {
                            Text(
                                text = dayDetailLabel(
                                    date = selectedDate,
                                    spentPaise = selectedCell.spentPaise,
                                    stealth = stealth,
                                    isDue = selectedIsDue,
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            KharchaPill(
                                text = "View in Ledger",
                                selected = true,
                                onClick = { onOpenDay(dateKey(selectedDate)) },
                                modifier = Modifier
                                    .padding(top = 8.dp)
                                    .semantics { role = Role.Button },
                            )
                        }
                        if (selectedTransactions.isEmpty()) {
                            Text(
                                text = "No spend entries on this day.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            selectedTransactions.take(8).forEach { tx ->
                                CalendarTransactionRow(
                                    tx = tx,
                                    stealth = stealth,
                                    onClick = { onOpenDay(dateKey(selectedDate)) },
                                )
                            }
                            val hiddenCount = selectedTransactions.size - 8
                            if (hiddenCount > 0) {
                                KharchaPill(
                                    text = "+$hiddenCount more",
                                    onClick = { onOpenDay(dateKey(selectedDate)) },
                                    modifier = Modifier.semantics { role = Role.Button },
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Tap a day to see its spend",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Spent less",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    (1..3).forEach { level ->
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(levelBackgroundColor(level)),
                        )
                    }
                    Text(
                        text = "Spent more",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CalendarDayBox(
    modifier: Modifier,
    cell: CalendarDayCell,
    date: LocalDate,
    isToday: Boolean,
    isSelected: Boolean,
    isDue: Boolean,
    stealth: Boolean,
    onClick: () -> Unit,
) {
    val shape = MaterialTheme.shapes.extraSmall
    val background = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        levelBackgroundColor(cell.level)
    }
    // Today keeps a ring in both states: primary on the intensity ramp,
    // onPrimary once the selected fill takes over.
    val borderColor = when {
        !isToday -> Color.Transparent
        isSelected -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.primary
    }
    val borderWidth = if (isToday) 2.dp else 0.dp
    val textColor = when {
        isSelected -> MaterialTheme.colorScheme.onPrimary
        cell.level == 3 -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val interaction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .sizeIn(minHeight = 48.dp)
            .clip(shape)
            .background(background)
            .border(borderWidth, borderColor, shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .pressScale(interactionSource = interaction)
            .semantics {
                contentDescription = dayCellDescription(date, cell.spentPaise, stealth, isToday, isDue)
                selected = isSelected
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = cell.day.toString(),
            style = MaterialTheme.typography.bodyMedium,
            color = textColor,
        )
        if (isDue) {
            val dotColor = if (isSelected || cell.level == 3) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.primary
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
    }
}

/** 48dp icon target with press feedback; the glyph stays text so it scales with the font. */
@Composable
private fun CalendarArrowButton(
    glyph: String,
    label: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, LocalKharchaExtraColors.current.hairline, MaterialTheme.shapes.extraLarge)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .pressScale(interactionSource = interaction)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun CalendarTransactionRow(
    tx: CalendarTx,
    stealth: Boolean,
    onClick: () -> Unit,
) {
    KharchaCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = merchantLabel(tx),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = tx.category,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = amountLabel(tx.amountPaise, stealth),
                style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
            )
        }
    }
}

/** Same ramp as the JS screen: surface2, then accent at 22%, 50%, 100%. */
@Composable
private fun levelBackgroundColor(level: Int): Color {
    val primary = MaterialTheme.colorScheme.primary
    return when (level) {
        0 -> MaterialTheme.colorScheme.surfaceVariant
        1 -> primary.copy(alpha = 0.22f)
        2 -> primary.copy(alpha = 0.5f)
        else -> primary
    }
}
