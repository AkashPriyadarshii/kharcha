package io.kharcha.logic

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Port of kharcha `HomeDeltaTx` (`src/utils/homeDelta.ts`). */
data class HomeDeltaTx(
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val paymentMethod: String? = null,
    val isDeleted: Boolean? = null,
    val timestampMs: Long,
)

/** Port of kharcha `HomeDeltaResult`. */
data class HomeDeltaResult(
    val currentPaise: Long,
    val lastMonthPaise: Long,
    val deltaPaise: Long,
    val hasLastMonth: Boolean,
)

/**
 * Same-point last-month spend delta for the home hero.
 *
 * Parity notes vs the JS oracle:
 *  - Calendar months are LOCAL ([ZoneId.systemDefault]). `new Date(y, m, 1)` is
 *    reproduced by [jsMonthStartMs]: month normalization, the JS year 0..99 ->
 *    1900+year constructor quirk, DST gap/overlap resolution via `atStartOfDay`,
 *    and the +/-8.64e15 ms representable Date range (outside it JS is Invalid
 *    Date -> NaN -> null).
 *  - `new Date(nowMs)` is Invalid outside +/-8.64e15 ms, and `Number.isSafeInteger`
 *    caps nowMs at 2^53-1: both guards return null, exactly like JS.
 *  - The same-point-last-month clamp is `min(lastMonthStart + elapsed, lastMonthEnd)`;
 *    `elapsedMs` is raw ms, so a DST transition inside the span shifts the point
 *    by the DST offset and the clamp still holds.
 *  - `amountPaise`/`timestampMs` are Long, so JS `Number.isFinite` checks always
 *    hold (NaN/Infinity rows are unrepresentable; listed in HomeDeltaTest).
 *  - Sums use exact BigInteger math and saturate to Long on output (JS doubles
 *    never wrap; a Long sum past 2^63 clamps instead of flipping sign). JS sums
 *    are IEEE doubles, so values in [2^53, 2^63) are rounded there but exact
 *    here; and because each field saturates independently, once a value clamps
 *    `deltaPaise == currentPaise - lastMonthPaise` may no longer hold (JS keeps
 *    the relation modulo rounding). Unreachable for real paise data.
 *  - `deltaPaise = currentPaise - lastMonthPaise`: negative means less spend.
 */
object HomeDelta {
    private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L

    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun BigInteger.toLongSaturated(): Long = when {
        this > BigInteger.valueOf(Long.MAX_VALUE) -> Long.MAX_VALUE
        this < BigInteger.valueOf(Long.MIN_VALUE) -> Long.MIN_VALUE
        else -> toLong()
    }

    private fun isCountedSpend(tx: HomeDeltaTx): Boolean {
        if (tx.isIncome || tx.isDeleted == true) return false
        if (tx.category == "Transfer" || tx.paymentMethod == "TRANSFER") return false
        // Long is always finite: JS !Number.isFinite(amountPaise) cannot trigger.
        if (tx.amountPaise <= 0L) return false
        // timestampMs is a Long: JS !Number.isFinite(timestampMs) cannot trigger.
        return true
    }

    /** JS `new Date(year, monthIndex, 1).getTime()`; null for Invalid Date. */
    private fun jsMonthStartMs(year: Int, monthIndex: Int): Long? {
        val y = if (year in 0..99) year + 1900 else year // JS Date constructor quirk
        return try {
            val date = LocalDate.of(y, 1, 1).plusMonths(monthIndex.toLong())
            val ms = date.atStartOfDay(zone).toInstant().toEpochMilli()
            if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) null else ms
        } catch (_: RuntimeException) {
            null
        }
    }

    fun samePointLastMonthDelta(txs: List<HomeDeltaTx>, nowMs: Long): HomeDeltaResult? {
        if (nowMs < -JsCompat.MAX_SAFE_LONG || nowMs > JsCompat.MAX_SAFE_LONG) return null
        // JS `new Date(nowMs)` is Invalid outside the representable Date range.
        if (nowMs < -MAX_JS_DATE_MS || nowMs > MAX_JS_DATE_MS) return null

        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val year = now.year
        val monthIndex = now.monthValue - 1

        val monthStartMs = jsMonthStartMs(year, monthIndex) ?: return null
        val elapsedMs = nowMs - monthStartMs
        val lastMonthStartMs = jsMonthStartMs(year, monthIndex - 1) ?: return null
        val lastMonthEndMs = monthStartMs - 1L
        val lastWindowEndMs = minOf(lastMonthStartMs + elapsedMs, lastMonthEndMs)

        var currentPaise = BigInteger.ZERO
        var lastMonthPaise = BigInteger.ZERO
        var lastMonthRows = 0
        for (tx in txs) {
            if (!isCountedSpend(tx)) continue
            if (tx.timestampMs >= monthStartMs && tx.timestampMs <= nowMs) {
                currentPaise = currentPaise.add(BigInteger.valueOf(tx.amountPaise))
            } else if (tx.timestampMs >= lastMonthStartMs && tx.timestampMs <= lastWindowEndMs) {
                lastMonthPaise = lastMonthPaise.add(BigInteger.valueOf(tx.amountPaise))
                lastMonthRows += 1
            }
        }

        return HomeDeltaResult(
            currentPaise = currentPaise.toLongSaturated(),
            lastMonthPaise = lastMonthPaise.toLongSaturated(),
            deltaPaise = currentPaise.subtract(lastMonthPaise).toLongSaturated(),
            hasLastMonth = lastMonthRows > 0,
        )
    }
}
