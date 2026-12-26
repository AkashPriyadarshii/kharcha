package io.kharcha.nativeapp.ui

import io.kharcha.data.MAX_REIMBURSEMENT_PAISE
import io.kharcha.data.Reimbursement
import io.kharcha.data.ReimbursementDirection
import io.kharcha.data.nextReimbursementId
import io.kharcha.data.sanitizeReimbursements
import io.kharcha.logic.Money
import java.util.Locale

/**
 * Pure math for the reimbursements screen: per-person nets, open/settled
 * splits and the settle/undo/add/delete transitions. No Compose imports, so
 * every rule is JVM-unit-testable; persistence lives in
 * [io.kharcha.data.ReimbursementStore].
 *
 * Sign convention everywhere: money owed TO me is positive, money I owe is
 * negative.
 */

/** Signed paise for one record: owed to me is positive, I owe is negative. */
fun signedReimbursementPaise(record: Reimbursement): Long =
    if (record.direction == ReimbursementDirection.OWED_TO_ME) {
        record.amountPaise
    } else {
        -record.amountPaise
    }

/** One person's open balance, both directions kept so the screen can explain the net. */
data class PersonBalance(
    val person: String,
    val owedToMePaise: Long,
    val iOwePaise: Long,
) {
    /** Positive = they owe me, negative = I owe them, zero = settled up. */
    val netPaise: Long get() = owedToMePaise - iOwePaise
}

/**
 * Groups records by person (case-insensitive; the first seen spelling is
 * displayed) and nets each direction. Settled records are excluded unless
 * [includeSettled]. Sorted by absolute net descending, then name, so the
 * people who matter most surface first.
 */
fun personBalances(
    records: List<Reimbursement>,
    includeSettled: Boolean = false,
): List<PersonBalance> {
    val byPerson = LinkedHashMap<String, PersonBalance>()
    for (record in records) {
        if (!includeSettled && record.settled) continue
        val key = record.person.lowercase(Locale.ROOT)
        val current = byPerson[key] ?: PersonBalance(record.person, 0L, 0L)
        val owed = if (record.direction == ReimbursementDirection.OWED_TO_ME) record.amountPaise else 0L
        val owe = if (record.direction == ReimbursementDirection.I_OWE) record.amountPaise else 0L
        byPerson[key] = current.copy(
            owedToMePaise = current.owedToMePaise + owed,
            iOwePaise = current.iOwePaise + owe,
        )
    }
    return byPerson.values.sortedWith(
        compareByDescending<PersonBalance> { kotlin.math.abs(it.netPaise) }
            .thenBy { it.person.lowercase(Locale.ROOT) },
    )
}

/** Ledger summary over OPEN records only; settled money no longer counts. */
data class ReimbursementsTotals(
    val owedToMePaise: Long,
    val iOwePaise: Long,
    val openCount: Int,
    val settledCount: Int,
) {
    val netPaise: Long get() = owedToMePaise - iOwePaise
    val isEmpty: Boolean get() = openCount == 0 && settledCount == 0
}

fun reimbursementsTotals(records: List<Reimbursement>): ReimbursementsTotals {
    var owed = 0L
    var owe = 0L
    var open = 0
    var settled = 0
    for (record in records) {
        if (record.settled) {
            settled++
            continue
        }
        open++
        if (record.direction == ReimbursementDirection.OWED_TO_ME) {
            owed += record.amountPaise
        } else {
            owe += record.amountPaise
        }
    }
    return ReimbursementsTotals(
        owedToMePaise = owed,
        iOwePaise = owe,
        openCount = open,
        settledCount = settled,
    )
}

private val newOpenFirst: Comparator<Reimbursement> =
    compareByDescending<Reimbursement> { it.createdAtMs }.thenBy { it.id }

private val settledNewestFirst: Comparator<Reimbursement> =
    compareByDescending<Reimbursement> { it.settledAtMs ?: 0L }.thenBy { it.id }

/** Open records, newest first (display order only; persistence keeps insertion order). */
fun openReimbursements(records: List<Reimbursement>): List<Reimbursement> =
    records.filter { !it.settled }.sortedWith(newOpenFirst)

/** Settled records, most recently settled first. */
fun settledReimbursements(records: List<Reimbursement>): List<Reimbursement> =
    records.filter { it.settled }.sortedWith(settledNewestFirst)

/**
 * Marks one open record settled at [nowMs] (never before its creation).
 * Unknown or already-settled ids are no-ops, so a double tap cannot re-date a
 * settlement.
 */
fun settleReimbursement(
    records: List<Reimbursement>,
    id: String,
    nowMs: Long,
): List<Reimbursement> = records.map { record ->
    if (record.id == id && !record.settled) {
        record.copy(settledAtMs = maxOf(nowMs, record.createdAtMs))
    } else {
        record
    }
}

/** Re-opens one settled record; unknown or open ids are no-ops. */
fun undoSettleReimbursement(records: List<Reimbursement>, id: String): List<Reimbursement> =
    records.map { record ->
        if (record.id == id && record.settled) record.copy(settledAtMs = null) else record
    }

/** Removes one record by id; everything else is untouched. */
fun deleteReimbursement(records: List<Reimbursement>, id: String): List<Reimbursement> =
    records.filterNot { it.id == id }

/**
 * Prepends a new record with a deterministic id, then sanitizes: blank person or
 * non-positive amount returns [records] unchanged; an over-cap ledger drops the
 * oldest tail entry (the new record wins). Persistence order is newest first.
 */
fun addReimbursement(
    records: List<Reimbursement>,
    person: String,
    direction: ReimbursementDirection,
    amountPaise: Long,
    nowMs: Long,
    note: String = "",
    txId: String? = null,
): List<Reimbursement> {
    if (amountPaise <= 0L) return records
    val candidate = Reimbursement(
        id = nextReimbursementId(records, nowMs),
        person = person,
        direction = direction,
        amountPaise = amountPaise,
        createdAtMs = nowMs,
        txId = txId,
        note = note,
    )
    val clean = sanitizeReimbursements(listOf(candidate) + records)
    return if (clean.any { it.id == candidate.id }) clean else records
}

/**
 * User-typed amount -> positive paise, or null when malformed, zero or above
 * [MAX_REIMBURSEMENT_PAISE]. Same rupee grammar as the rest of the app
 * (commas allowed, at most two decimals).
 */
fun parseReimbursementAmount(text: String): Long? =
    Money.parseRupeesToPaise(text)?.takeIf { it in 1L..MAX_REIMBURSEMENT_PAISE }

/** Short label for the direction pills and record rows. */
fun reimbursementDirectionLabel(direction: ReimbursementDirection): String = when (direction) {
    ReimbursementDirection.OWED_TO_ME -> "Owes me"
    ReimbursementDirection.I_OWE -> "I owe"
}

/** How to read a person's net: from their side of the ledger. */
fun personBalanceLabel(netPaise: Long): String = when {
    netPaise > 0L -> "Owes you"
    netPaise < 0L -> "You owe"
    else -> "Settled up"
}
