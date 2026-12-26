package io.kharcha.logic

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object BillDueDots {
    private const val MAX_BILLS = 200
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun pad2(value: Int): String = value.toString().padStart(2, '0')

    /** Local YYYY-MM-DD key for a timestamp, or '' for an invalid timestamp. */
    fun dateKeyLocal(ms: Long): String {
        if (ms > 8_640_000_000_000_000L || ms < -8_640_000_000_000_000L) return ""
        val d = try {
            LocalDateTimeOf(ms)
        } catch (_: Exception) {
            return ""
        }
        val year = d.year.toString().padStart(4, '0')
        return "$year-${pad2(d.monthValue)}-${pad2(d.dayOfMonth)}"
    }

    private fun LocalDateTimeOf(ms: Long) =
        java.time.LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)

    fun dueDateKeysForMonth(
        bills: List<TrackedBill?>,
        year: Int,
        month: Int,
    ): Set<String> {
        val keys = LinkedHashSet<String>()
        if (month < 0 || month > 11) return keys
        val monthStartMs = try {
            LocalDate.of(year, month + 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        } catch (_: Exception) {
            return keys
        }
        val monthEndExclusiveMs = LocalDate.of(year, month + 1, 1).plusMonths(1)
            .atStartOfDay(zone).toInstant().toEpochMilli()
        for (bill in bills.take(MAX_BILLS)) {
            if (bill == null || !bill.active || BillSchedule.isBillEnded(bill)) continue
            val occurrences = BillSchedule.occurrencesBetween(bill, monthStartMs, monthEndExclusiveMs - 1)
            for (dueMs in occurrences) {
                val key = dateKeyLocal(dueMs)
                if (key.isNotEmpty()) keys.add(key)
            }
        }
        return keys
    }
}
