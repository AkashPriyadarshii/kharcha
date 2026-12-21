package io.kharcha.logic

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Port of kharcha `src/utils/paydayTimeline.ts`.
 *
 * Dated 45-day obligation timeline. Pure and derived only: it books nothing
 * and stores nothing. The feed merges two dated sources into one sorted list:
 * bill schedule occurrences inside the window, and monthly card-statement
 * close dates (amount always null).
 *
 * Window is (nowMs, nowMs + horizonDays * 86400000]: occurrences strictly
 * after nowMs, horizon end inclusive.
 */
data class PaydayTimelineBillLike(
    val id: Any? = null,
    val merchant: String? = null,
    val amountPaise: Long? = null,
    val cadence: BillCadence? = null,
    val nextDueMs: Long? = null,
    val lastPaidMs: Long? = null,
    val paymentsMade: Long? = null,
    val totalPayments: Long? = null,
    val active: Boolean? = null,
)

/**
 * Structural card/calendar input. `active` is optional: only an explicit
 * false counts as inactive (null means active, as JS undefined does).
 * `statementDay` accepts any safe integer 1..31 and is clamped per month.
 */
data class PaydayTimelineCardLike(
    val key: Any? = null,
    val label: Any? = null,
    val statementDay: Int? = null,
    val active: Boolean? = null,
)

enum class PaydayTimelineKind(val wire: String) {
    BILL("bill"),
    CARD_STATEMENT("card-statement"),
}

data class PaydayTimelineEvent(
    val dateMs: Long,
    val kind: PaydayTimelineKind,
    val label: String,
    val amountPaise: Long?,
    val sourceId: String,
)

data class PaydayTimelineInput(
    val bills: List<PaydayTimelineBillLike?>? = null,
    val cards: List<PaydayTimelineCardLike?>? = null,
    val nowMs: Long? = null,
    val horizonDays: Long? = null,
)

object PaydayTimeline {
    private const val DAY_MS = 86_400_000L
    private const val DEFAULT_HORIZON_DAYS = 45L
    private const val MAX_HORIZON_DAYS = 92L
    private const val MAX_EVENTS = 100
    private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L

    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun isSafePositivePaise(value: Long?): Boolean =
        value != null && value > 0L && value <= JsCompat.MAX_SAFE_LONG

    /**
     * Horizon resolution (builder choice: clamp, not null/fallback for
     * out-of-range integers): null or a non-safe integer -> 45; below 1
     * clamps to 1; above 92 clamps to 92. JS non-integer/NaN/Infinity
     * fallback cases are unrepresentable with a Long API (listed in the
     * test file), but out-of-safe-range Longs ARE representable and must
     * fall back, not clamp (Number.isSafeInteger bound).
     */
    private fun resolveHorizonDays(value: Long?): Long {
        if (value == null || value > JsCompat.MAX_SAFE_LONG || value < -JsCompat.MAX_SAFE_LONG) {
            return DEFAULT_HORIZON_DAYS
        }
        if (value < 1L) return 1L
        if (value > MAX_HORIZON_DAYS) return MAX_HORIZON_DAYS
        return value
    }

    /** JS `new Date(...)` with local calendar fields; null where JS is Invalid Date. */
    private fun jsDateMs(
        year: Int,
        monthIndex: Int,
        day: Int,
        hour: Int = 0,
        minute: Int = 0,
        second: Int = 0,
        millis: Int = 0,
    ): Long? {
        // JS Date constructor quirk: years 0..99 mean 1900+year.
        val y = if (year in 0..99) year + 1900 else year
        return try {
            val date = LocalDate.of(y, 1, 1)
                .plusMonths(monthIndex.toLong())
                .plusDays((day - 1).toLong())
            val ldt = LocalDateTime.of(date, LocalTime.of(hour, minute, second, millis * 1_000_000))
            val ms = ldt.atZone(zone).toInstant().toEpochMilli()
            if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) null else ms
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun localDateTime(ms: Long): LocalDateTime? {
        if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) return null
        return try {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
        } catch (_: RuntimeException) {
            null
        }
    }

    fun buildPaydayTimeline(input: PaydayTimelineInput?): List<PaydayTimelineEvent> {
        if (input == null) return emptyList()
        val nowMs = input.nowMs ?: return emptyList()

        val horizonDays = resolveHorizonDays(input.horizonDays)
        val endMs = try {
            Math.addExact(nowMs, Math.multiplyExact(horizonDays, DAY_MS))
        } catch (_: ArithmeticException) {
            // JS double math cannot overflow here for real timestamps; Long overflow
            // would wrap past the window, so the window is treated as absent.
            return emptyList()
        }
        if (endMs <= nowMs) return emptyList()

        val bills = input.bills ?: emptyList()
        val cards = input.cards ?: emptyList()

        val events = mutableListOf<PaydayTimelineEvent>()

        for (b in bills) {
            if (b == null) continue
            val id = b.id as? String
            val merchant = b.merchant
            val amount = b.amountPaise
            val cadence = b.cadence
            val due = b.nextDueMs
            val paymentsMade = b.paymentsMade

            val cadenceValid = cadence != null
            val anchorValid = due != null && due > 0L
            val countsValid = paymentsMade != null && paymentsMade >= 0 &&
                (b.totalPayments == null || b.totalPayments >= 0)
            if (id == null ||
                merchant == null ||
                !isSafePositivePaise(amount) ||
                !cadenceValid ||
                !anchorValid ||
                !countsValid ||
                b.active != true
            ) {
                continue
            }

            val bill = TrackedBill(
                id = id,
                merchant = merchant,
                amountPaise = amount!!,
                cadence = cadence!!,
                nextDueMs = due!!,
                anchorMs = null,
                // lastPaidMs never affects the schedule; typed null already
                // stands for JS's non-finite normalisation to null.
                lastPaidMs = b.lastPaidMs,
                paymentsMade = paymentsMade!!,
                totalPayments = b.totalPayments?.toLong(),
                fundingAccountKey = null,
                active = true,
                note = null,
            )

            if (BillSchedule.isBillEnded(bill)) continue

            val occurrences = BillSchedule.occurrencesBetween(bill, nowMs, endMs)
                .filter { it > nowMs && it <= endMs }
            for (dueMs in occurrences) {
                events.add(
                    PaydayTimelineEvent(
                        dateMs = dueMs,
                        kind = PaydayTimelineKind.BILL,
                        label = merchant,
                        amountPaise = amount,
                        sourceId = id,
                    ),
                )
            }
        }

        // Card closes keep nowMs's local time-of-day, clamped to each month's length.
        val nowDate = localDateTime(nowMs)
        if (nowDate != null) {
            val hours = nowDate.hour
            val minutes = nowDate.minute
            val seconds = nowDate.second
            val millis = nowDate.nano / 1_000_000

            for (c in cards) {
                if (c == null) continue
                val key = c.key as? String ?: continue
                val label = c.label as? String ?: continue
                if (c.active == false) continue
                val statementDay = c.statementDay
                if (statementDay == null || statementDay < 1 || statementDay > 31) continue

                for (offset in 0 until 12) {
                    val targetMs = jsDateMs(nowDate.year, nowDate.monthValue - 1 + offset, 1) ?: break
                    val target = LocalDateTime.ofInstant(Instant.ofEpochMilli(targetMs), zone)
                    val lastDayMs = jsDateMs(target.year, target.monthValue, 0) ?: break
                    val lastDay = LocalDateTime.ofInstant(Instant.ofEpochMilli(lastDayMs), zone).dayOfMonth
                    val closeMs = jsDateMs(
                        target.year,
                        target.monthValue - 1,
                        minOf(statementDay, lastDay),
                        hours,
                        minutes,
                        seconds,
                        millis,
                    ) ?: break
                    if (closeMs > endMs) break
                    if (closeMs > nowMs) {
                        events.add(
                            PaydayTimelineEvent(
                                dateMs = closeMs,
                                kind = PaydayTimelineKind.CARD_STATEMENT,
                                label = label,
                                amountPaise = null,
                                sourceId = key,
                            ),
                        )
                    }
                }
            }
        }

        // Sort by date, then bill before card-statement, then label, then sourceId.
        val sorted = events.sortedWith(
            compareBy<PaydayTimelineEvent>(
                { it.dateMs },
                { kindRank(it.kind) },
                { it.label },
                { it.sourceId },
            ),
        )

        // Cap AFTER sorting: the earliest 100 events are kept.
        return sorted.take(MAX_EVENTS)
    }

    private fun kindRank(kind: PaydayTimelineKind): Int =
        if (kind == PaydayTimelineKind.BILL) 0 else 1
}
