package io.kharcha.logic

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

data class PeriodSeriesTx(
    val amountPaise: Long, val isIncome: Boolean, val category: String,
    val paymentMethod: String? = null, val isDeleted: Boolean? = null, val timestampMs: Long,
)
data class PeriodSeriesEntry(
    val key: String, val label: String, val spendPaise: Long, val incomePaise: Long,
    val countedRows: Int, val complete: Boolean,
)

object Stats {
    /** roundHalfUp for non-negative integers: floor((2n + d) / (2d)); BigInteger avoids Long overflow. */
    fun roundHalfUpDiv(numerator: Long, denominator: Long): Long {
        val n = BigInteger.valueOf(numerator); val d = BigInteger.valueOf(denominator)
        return n.multiply(BigInteger.valueOf(2)).add(d).divide(d.multiply(BigInteger.valueOf(2))).toLong()
    }
}

object PeriodSeries {
    private val monthNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun isCounted(tx: PeriodSeriesTx, nowMs: Long): Boolean =
        tx.isDeleted != true && tx.category != "Transfer" && tx.paymentMethod != "TRANSFER" &&
            tx.amountPaise > 0 && tx.timestampMs <= nowMs

    fun buildMonthlySeries(txs: List<PeriodSeriesTx>, nowMs: Long, monthCount: Int): List<PeriodSeriesEntry> {
        if (monthCount < 1 || monthCount > 24) return emptyList()
        val now = try { LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone) } catch (_: Exception) { return emptyList() }
        val nowAbsMonth = now.year * 12 + (now.monthValue - 1)
        val startAbsMonth = nowAbsMonth - (monthCount - 1)

        class Bucket(var year: Int, var month: Int) {
            var spend = 0L; var income = 0L; var counted = 0
        }
        val buckets = (0 until monthCount).map { i ->
            val absMonth = startAbsMonth + i
            Bucket(Math.floorDiv(absMonth, 12), Math.floorMod(absMonth, 12))
        }
        for (tx in txs) {
            if (!isCounted(tx, nowMs)) continue
            val txDate = try { LocalDateTime.ofInstant(Instant.ofEpochMilli(tx.timestampMs), zone) } catch (_: Exception) { continue }
            val absMonth = txDate.year * 12 + (txDate.monthValue - 1)
            val index = absMonth - startAbsMonth
            if (index < 0 || index >= monthCount) continue
            val bucket = buckets[index]
            if (tx.isIncome) bucket.income += tx.amountPaise else bucket.spend += tx.amountPaise
            bucket.counted += 1
        }
        val firstIndex = buckets.indexOfFirst { it.counted > 0 }
        if (firstIndex == -1) return emptyList()
        return buckets.drop(firstIndex).mapIndexed { offset, bucket ->
            val absMonth = startAbsMonth + firstIndex + offset
            val yy = (((bucket.year % 100) + 100) % 100).toString().padStart(2, '0')
            PeriodSeriesEntry(
                key = "${bucket.year.toString().padStart(4, '0')}-${(bucket.month + 1).toString().padStart(2, '0')}",
                label = "${monthNames.getOrElse(bucket.month) { "" }} $yy",
                spendPaise = bucket.spend, incomePaise = bucket.income,
                countedRows = bucket.counted, complete = absMonth != nowAbsMonth,
            )
        }
    }

    fun isChartableSeries(series: List<PeriodSeriesEntry>): Boolean {
        if (series.size < 2) return false
        var completeWithRows = 0
        for (entry in series) if (entry.complete && entry.countedRows > 0) completeWithRows += 1
        return completeWithRows >= 2
    }

    fun seriesDeltaPct(currentPaise: Long, previousPaise: Long): Long? {
        if (previousPaise <= 0) return null
        val diffPaise = currentPaise - previousPaise
        val rounded = Stats.roundHalfUpDiv(kotlin.math.abs(diffPaise) * 100, previousPaise)
        if (rounded == 0L) return 0L
        return if (diffPaise < 0) -rounded else rounded
    }
}

object DateFormat {
    fun formatDateDefault(ms: Long, pref: String?): String {
        val dt = try { LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()) } catch (_: Exception) { return "" }
        return format(dt, pref)
    }

    fun formatDateDefault(ms: Double, pref: String?): String {
        if (!ms.isFinite()) return ""
        // JS: finite but outside representable Date range -> Invalid Date -> ""
        if (ms > 8.64e15 || ms < -8.64e15) return ""
        return formatDateDefault(ms.toLong(), pref)
    }

    private fun format(dt: LocalDateTime, pref: String?): String {
        val day = dt.dayOfMonth.toString().padStart(2, '0')
        val month = dt.monthValue.toString().padStart(2, '0')
        val year = dt.year.toString().padStart(4, '0')
        return when (pref) {
            "MDY" -> "$month/$day/$year"
            "ISO" -> "$year-$month-$day"
            else -> "$day/$month/$year"
        }
    }
}
