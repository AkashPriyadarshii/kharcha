package io.kharcha.nativeapp.ui

import io.kharcha.logic.Money
import io.kharcha.logic.PeriodKind
import io.kharcha.logic.PeriodReviewEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure helpers for the period-reviews screen, a clean-room port of the route
 * copy in `kharcha/app/reviews.tsx`. The review math itself is the ported
 * [io.kharcha.logic.PeriodReviews]; this file only shifts the anchor, formats
 * labels/deltas and maps entries to display rows. No Compose imports, so every
 * rule here is JVM-unit-testable.
 */

/** JS stealth mask for money figures (`'••••'`). */
const val REVIEW_STEALTH_MASK = "••••"

/** JS `review.entries.slice(0, 5)`. */
const val REVIEW_MAX_ENTRY_ROWS = 5

private val MONTH_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val MONTH_NAME: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
private val DAY_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** JS `Date` maps years 0..99 to 1900..1999 in the (year, month, day) constructor. */
private fun jsYear(year: Int): Int = if (year in 0..99) year + 1900 else year

private fun noonMs(date: LocalDate, zoneId: ZoneId): Long =
    date.atTime(12, 0).atZone(zoneId).toInstant().toEpochMilli()

/**
 * JS `shiftedAnchor`: shift [baseMs] by [offset] periods, normalized to noon
 * local time (never chained, so the anchor is always recomputed from the base).
 * Month pins day 15, year keeps the month and clamps the day to 28, week moves
 * seven days.
 */
fun reviewShiftedAnchor(
    period: PeriodKind,
    baseMs: Long,
    offset: Int,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Long {
    val base = Instant.ofEpochMilli(baseMs).atZone(zoneId)
    val year = jsYear(base.year)
    val shifted = when (period) {
        PeriodKind.MONTH -> LocalDate.of(year, base.monthValue, 15).plusMonths(offset.toLong())
        PeriodKind.YEAR ->
            LocalDate.of(year, base.monthValue, minOf(base.dayOfMonth, 28)).plusYears(offset.toLong())
        PeriodKind.WEEK -> LocalDate.of(year, base.monthValue, base.dayOfMonth).plusDays(7L * offset)
    }
    return noonMs(shifted, zoneId)
}

/** JS `periodLabel`: month "MMMM yyyy", year "yyyy", week "d MMM – d MMM yyyy" (end year). */
fun reviewPeriodLabel(
    period: PeriodKind,
    startMs: Long,
    endMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val start = Instant.ofEpochMilli(startMs).atZone(zoneId)
    return when (period) {
        PeriodKind.MONTH -> MONTH_LABEL.format(start)
        PeriodKind.YEAR -> start.year.toString()
        PeriodKind.WEEK -> {
            val end = Instant.ofEpochMilli(endMs - 1).atZone(zoneId)
            "${DAY_LABEL.format(start)} – ${DAY_LABEL.format(end)} ${end.year}"
        }
    }
}

/** JS `previousLabel`: "last week", the previous year, or the previous month name. */
fun reviewPreviousLabel(
    period: PeriodKind,
    startMs: Long,
    prevStartMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String = when (period) {
    PeriodKind.WEEK -> "last week"
    PeriodKind.YEAR -> Instant.ofEpochMilli(prevStartMs).atZone(zoneId).year.toString()
    PeriodKind.MONTH -> {
        val prev = Instant.ofEpochMilli(prevStartMs).atZone(zoneId)
        val current = Instant.ofEpochMilli(startMs).atZone(zoneId)
        if (prev.year == current.year) MONTH_NAME.format(prev) else MONTH_LABEL.format(prev)
    }
}

/** Which theme colour a delta uses: overspend vs accent. */
enum class ReviewDeltaTone { OVER, ACCENT, NEUTRAL }

/** JS delta colour: overspend only when there is a positive percentage. */
fun reviewDeltaTone(spentDeltaPct: Long?): ReviewDeltaTone =
    if (spentDeltaPct != null && spentDeltaPct > 0L) ReviewDeltaTone.OVER else ReviewDeltaTone.ACCENT

/**
 * The exact JS delta copy: no comparison, same, % more, or % less than the
 * previous period's label.
 */
fun reviewDeltaText(
    spentDeltaPct: Long?,
    period: PeriodKind,
    startMs: Long,
    prevStartMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    if (spentDeltaPct == null) return "No previous period to compare against"
    val prev = reviewPreviousLabel(period, startMs, prevStartMs, zoneId)
    return when {
        spentDeltaPct == 0L -> "Same spending as $prev"
        spentDeltaPct > 0L -> "$spentDeltaPct% more than $prev"
        else -> "${kotlin.math.abs(spentDeltaPct)}% less than $prev"
    }
}

/** Stealth masks amounts with dots; there is no native stealth setting yet. */
fun reviewAmountLabel(paise: Long, stealth: Boolean = false): String =
    if (stealth) REVIEW_STEALTH_MASK else Money.formatPaise(paise)

/** JS `signedAmount`: positive deltas get an explicit plus. */
fun reviewSignedAmountLabel(paise: Long, stealth: Boolean = false): String = when {
    stealth -> REVIEW_STEALTH_MASK
    paise > 0L -> "+${Money.formatPaise(paise)}"
    else -> Money.formatPaise(paise)
}

/** JS accessibility label for the hero amount. */
fun reviewSpentAccessibilityLabel(paise: Long, stealth: Boolean = false): String =
    "Spent " + if (stealth) "hidden" else Money.formatPaise(paise)

/** One rendered "What changed most" row. */
data class ReviewEntryRow(
    val category: String,
    val spentLabel: String,
    val deltaLabel: String,
    val tileLetter: String,
    val tileColorIndex: Int,
    val tone: ReviewDeltaTone,
)

/**
 * Maps review entries to display rows: top [maxRows] by the logic's sort,
 * first-letter tile, masked amounts under stealth, and "—" for a flat delta.
 */
fun reviewEntryRows(
    entries: List<PeriodReviewEntry>,
    stealth: Boolean = false,
    maxRows: Int = REVIEW_MAX_ENTRY_ROWS,
): List<ReviewEntryRow> = entries.take(maxRows).mapIndexed { index, entry ->
    ReviewEntryRow(
        category = entry.category,
        spentLabel = reviewAmountLabel(entry.spentPaise, stealth),
        deltaLabel = if (entry.deltaPaise == 0L) "—" else reviewSignedAmountLabel(entry.deltaPaise, stealth),
        tileLetter = entry.category.take(1).uppercase().ifEmpty { "?" },
        tileColorIndex = index,
        tone = when {
            entry.deltaPaise > 0L -> ReviewDeltaTone.OVER
            entry.deltaPaise < 0L -> ReviewDeltaTone.ACCENT
            else -> ReviewDeltaTone.NEUTRAL
        },
    )
}
