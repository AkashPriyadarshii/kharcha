package io.kharcha.nativeapp.ui

import io.kharcha.logic.BillDueDots
import io.kharcha.logic.DailyTotals
import io.kharcha.logic.Money
import io.kharcha.logic.SpendingCalendar
import io.kharcha.logic.SpendingCalendarTx
import io.kharcha.logic.TrackedBill
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure helpers for the spending-calendar screen, a clean-room port of
 * `kharcha/app/calendar.tsx`. No Compose imports, so every rule here is
 * JVM-unit-testable.
 *
 * The month grid and its bucketing are the ported [SpendingCalendar] rules
 * (`computeDailyTotals` + `spendIntensity`); this file only maps repository
 * rows into its input and formats the cells/labels the screen renders.
 *
 * [CalendarMonth.month] is 0-based, matching JS `Date#getMonth()` and the
 * month argument [SpendingCalendar.computeDailyTotals] expects.
 */

/** One ledger row as the calendar sees it (only the fields it reads). */
data class CalendarTx(
    val id: Long,
    val merchant: String,
    val category: String,
    val amountPaise: Long,
    val timestampMs: Long,
    val isIncome: Boolean = false,
    val isDeleted: Boolean = false,
    val paymentMethod: String? = null,
)

/** A displayed month. [month] is 0-based (0 = January). */
data class CalendarMonth(val year: Int, val month: Int)

/** One day cell of the month grid; [level] is [SpendingCalendar.spendIntensity]. */
data class CalendarDayCell(val day: Int, val spentPaise: Long, val level: Int)

val WEEKDAY_LABELS: List<String> = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

private val MONTH_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val WEEKDAY_SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

/** JS `Date` maps years 0..99 to 1900..1999 in the (year, month, day) constructor. */
private fun jsYear(year: Int): Int = if (year in 0..99) year + 1900 else year

/** Calendar step that wraps across year boundaries; matches JS Date month overflow. */
fun shiftMonth(current: CalendarMonth, delta: Int): CalendarMonth {
    val total = current.year.toLong() * 12L + current.month + delta
    return CalendarMonth(
        year = Math.floorDiv(total, 12L).toInt(),
        month = Math.floorMod(total, 12L).toInt(),
    )
}

fun monthLabel(month: CalendarMonth): String = runCatching {
    LocalDate.of(jsYear(month.year), month.month + 1, 1).format(MONTH_LABEL)
}.getOrDefault("")

/**
 * JS `new Date(year, month, 1).getDay()`: leading blank cells before day 1,
 * Sunday = 0. Null where that date is invalid (JS would render no weeks).
 */
fun firstWeekdayIndex(month: CalendarMonth): Int? = runCatching {
    LocalDate.of(jsYear(month.year), month.month + 1, 1).dayOfWeek.value % 7
}.getOrNull()

fun dateOf(month: CalendarMonth, day: Int): LocalDate? = runCatching {
    LocalDate.of(jsYear(month.year), month.month + 1, day)
}.getOrNull()

/** Local `YYYY-MM-DD` key (the Ledger date filter format). */
fun dateKey(date: LocalDate): String =
    "${date.year.toString().padStart(4, '0')}-${pad2(date.monthValue)}-${pad2(date.dayOfMonth)}"

/** Default date-order rendering (DMY), mirroring `formatDateDefault`'s default pref. */
fun numericDate(date: LocalDate): String =
    "${pad2(date.dayOfMonth)}/${pad2(date.monthValue)}/${date.year.toString().padStart(4, '0')}"

fun weekdayShort(date: LocalDate): String = date.format(WEEKDAY_SHORT)

private fun pad2(value: Int): String = value.toString().padStart(2, '0')

/** Repository rows -> the ported logic's input shape. */
fun CalendarTx.toSpendingCalendarTx(): SpendingCalendarTx = SpendingCalendarTx(
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    timestampMs = timestampMs,
    isDeleted = isDeleted,
    paymentMethod = paymentMethod,
)

fun calendarDailyTotals(txs: List<CalendarTx>, month: CalendarMonth): DailyTotals =
    SpendingCalendar.computeDailyTotals(txs.map { it.toSpendingCalendarTx() }, month.year, month.month)

/**
 * Month grid as weeks of 7 slots; null is a leading/trailing blank. Empty when
 * the month is not representable (JS would compute `Array.from({length: NaN})`).
 */
fun calendarWeeks(totals: DailyTotals, month: CalendarMonth): List<List<CalendarDayCell?>> {
    val blanks = firstWeekdayIndex(month) ?: return emptyList()
    val cellCount = blanks + totals.days.size
    if (cellCount <= 0) return emptyList()
    val weekCount = (cellCount + 6) / 7
    return (0 until weekCount).map { week ->
        (0 until 7).map { col ->
            val index = week * 7 + col - blanks
            totals.days.getOrNull(index)?.let { cell ->
                CalendarDayCell(
                    day = cell.day,
                    spentPaise = cell.spentPaise,
                    level = SpendingCalendar.spendIntensity(cell.spentPaise, totals.maxSpentPaise),
                )
            }
        }
    }
}

fun selectedDayCell(totals: DailyTotals, day: Int?): CalendarDayCell? {
    if (day == null) return null
    return totals.days.getOrNull(day - 1)?.let { cell ->
        CalendarDayCell(cell.day, cell.spentPaise, SpendingCalendar.spendIntensity(cell.spentPaise, totals.maxSpentPaise))
    }
}

fun monthHasSpend(totals: DailyTotals): Boolean = totals.maxSpentPaise > 0L

fun isToday(date: LocalDate, today: LocalDate): Boolean = date == today

/** The day's expense rows, same predicate/order as the JS screen. */
fun selectedDayTransactions(txs: List<CalendarTx>, month: CalendarMonth, day: Int): List<CalendarTx> {
    val date = dateOf(month, day) ?: return emptyList()
    val key = dateKey(date)
    return txs.filter { tx ->
        !tx.isDeleted &&
            !tx.isIncome &&
            tx.category != "Transfer" &&
            tx.paymentMethod != "TRANSFER" &&
            BillDueDots.dateKeyLocal(tx.timestampMs) == key
    }.sortedByDescending { it.timestampMs }
}

/** Bill due-day keys for the month; empty when no bills are wired in. */
fun dueKeysForMonth(bills: List<TrackedBill?>, month: CalendarMonth): Set<String> =
    BillDueDots.dueDateKeysForMonth(bills, month.year, month.month)

/** `merchant || category`, keeping the JS falsy-on-empty-string rule. */
fun merchantLabel(tx: CalendarTx): String = if (tx.merchant.isEmpty()) tx.category else tx.merchant

/** Stealth masks amounts with dots; there is no native stealth setting yet. */
fun amountLabel(paise: Long, stealth: Boolean = false): String =
    if (stealth) "••••" else Money.formatPaise(paise)

fun dayDetailLabel(
    date: LocalDate,
    spentPaise: Long,
    stealth: Boolean = false,
    isDue: Boolean = false,
): String {
    val amount = if (stealth) "••••" else Money.formatPaise(spentPaise)
    val due = if (isDue) " · Bill due" else ""
    return "${weekdayShort(date)} · ${numericDate(date)} · $amount spent$due"
}

/** Spoken label for a day cell, mirroring the JS accessibility label. */
fun dayCellDescription(
    date: LocalDate,
    spentPaise: Long,
    stealth: Boolean = false,
    isToday: Boolean = false,
    isDue: Boolean = false,
): String {
    val amount = if (stealth) "hidden amount" else "${Money.formatPaise(spentPaise)} spent"
    return buildString {
        append(weekdayShort(date))
        append(", ")
        append(numericDate(date))
        append(", ")
        append(amount)
        if (isToday) append(", today")
        if (isDue) append(", bill due")
    }
}
