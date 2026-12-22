package io.kharcha.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Loan & EMI records: principal, annual rate in basis points, tenure in
 * months, a start date, the EMI that is actually charged, and how many
 * installments have been paid.
 *
 * Persistence is one compact string under [LOANS_SETTINGS_KEY]
 * (DataStore-backed through [SettingsStore]). Format: records joined by ';',
 * fields joined by '|', in the order
 * `id|name|lender|principalPaise|annualRateBp|tenureMonths|startMs|emiPaise|createdAtMs|paidMonths|archived`.
 * `lender` and `emiPaise` may be empty; `archived` is `1`/`0`. Free text is
 * percent-escaped ('%', '|', ';'), so separators can never leak into a field.
 * Every read goes through [parseLoans], which drops junk record-by-record and
 * clamps values rather than failing the whole list - the same discipline as
 * [SettingsSanitizers] and [ReimbursementStore].
 *
 * Honest limits: the payload is plain text in app-private DataStore (the same
 * trust boundary as the rest of settings, not encrypted); [Loan.paidMonths]
 * is a count, so there is no per-payment date or amount history; and an
 * archived loan is retained but has no dedicated UI toggle yet.
 */

/** DataStore key holding the serialized loan list (see [serializeLoans]). */
const val LOANS_SETTINGS_KEY: String = "loans.v1"

/** Upper bound on persisted records so one corrupt payload cannot grow unbounded. */
const val LOANS_MAX_ENTRIES: Int = 100

/** Sane ceiling per loan (₹1 billion); larger stored principals clamp here. */
const val MAX_LOAN_PAISE: Long = 100_000_000_000L

/** 1000% per year, far above any real product; stored rates clamp here. */
const val MAX_LOAN_ANNUAL_RATE_BP: Int = 100_000

/** 50 years; stored tenures clamp here. */
const val MAX_LOAN_TENURE_MONTHS: Int = 600

const val LOAN_ID_MAX_LENGTH: Int = 80
const val LOAN_NAME_MAX_LENGTH: Int = 60
const val LOAN_LENDER_MAX_LENGTH: Int = 60

/** Same 2^53-1 bound the rest of the settings layer uses for persisted longs. */
const val MAX_LOAN_TIMESTAMP_MS: Long = 9_007_199_254_740_991L

/**
 * One loan. [annualRateBp] is basis points (1000 = 10% per year), [startMs] is
 * the disbursal date the EMI schedule is anchored to, [emiPaise] is the
 * installment actually charged (null = derive it from principal/rate/tenure),
 * and [paidMonths] counts paid installments from the start of the schedule.
 */
data class Loan(
    val id: String,
    val name: String,
    val lender: String? = null,
    val principalPaise: Long,
    val annualRateBp: Int,
    val tenureMonths: Int,
    val startMs: Long,
    val emiPaise: Long? = null,
    val createdAtMs: Long = 0L,
    val paidMonths: Int = 0,
    val archived: Boolean = false,
)

private const val LOAN_FIELD_COUNT = 11
private const val RECORD_SEPARATOR = ';'
private const val FIELD_SEPARATOR = '|'

private fun hasLoanControlChar(s: String): Boolean =
    s.any { it.code <= 0x1f || it.code in 0x7f..0x9f }

private fun sanitizeLoanText(raw: String?, maxLength: Int, required: Boolean): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return if (required) null else ""
    if (hasLoanControlChar(text)) return if (required) null else ""
    if (text.length > maxLength) return if (required) null else text.take(maxLength)
    return text
}

/**
 * One loan -> its canonical form, or null when the identity is unusable
 * (blank/oversized id or name, non-positive principal). Everything else is
 * repaired: principal/EMI clamp to [MAX_LOAN_PAISE], rate to
 * `0..MAX_LOAN_ANNUAL_RATE_BP`, tenure to `1..MAX_LOAN_TENURE_MONTHS`, paid
 * months to `0..tenure`, timestamps to `0..MAX_LOAN_TIMESTAMP_MS`; a junk
 * lender or non-positive EMI is dropped without losing the loan.
 */
fun sanitizeLoan(raw: Loan?): Loan? {
    if (raw == null) return null
    val id = sanitizeLoanText(raw.id, LOAN_ID_MAX_LENGTH, required = true) ?: return null
    val name = sanitizeLoanText(raw.name, LOAN_NAME_MAX_LENGTH, required = true) ?: return null
    if (raw.principalPaise <= 0L) return null
    val principal = minOf(raw.principalPaise, MAX_LOAN_PAISE)
    val tenure = raw.tenureMonths.coerceIn(1, MAX_LOAN_TENURE_MONTHS)
    val rate = raw.annualRateBp.coerceIn(0, MAX_LOAN_ANNUAL_RATE_BP)
    val start = raw.startMs.coerceIn(0L, MAX_LOAN_TIMESTAMP_MS)
    val created = raw.createdAtMs.coerceIn(0L, MAX_LOAN_TIMESTAMP_MS)
    val lender = sanitizeLoanText(
        raw.lender,
        LOAN_LENDER_MAX_LENGTH,
        required = false,
    )?.ifEmpty { null }
    val emi = raw.emiPaise?.takeIf { it > 0L }?.let { minOf(it, MAX_LOAN_PAISE) }
    return Loan(
        id = id,
        name = name,
        lender = lender,
        principalPaise = principal,
        annualRateBp = rate,
        tenureMonths = tenure,
        startMs = start,
        emiPaise = emi,
        createdAtMs = created,
        paidMonths = raw.paidMonths.coerceIn(0, tenure),
        archived = raw.archived,
    )
}

/**
 * A whole list -> canonical form: per-record sanitize, first id wins, capped
 * at [LOANS_MAX_ENTRIES] in encounter order.
 */
fun sanitizeLoans(raw: List<Loan>?): List<Loan> {
    if (raw == null) return emptyList()
    val seenIds = HashSet<String>()
    val out = ArrayList<Loan>(minOf(raw.size, LOANS_MAX_ENTRIES))
    for (item in raw) {
        if (out.size >= LOANS_MAX_ENTRIES) break
        val clean = sanitizeLoan(item) ?: continue
        if (!seenIds.add(clean.id)) continue
        out.add(clean)
    }
    return out
}

private fun escapeLoanField(value: String): String {
    if (value.none { it == '%' || it == FIELD_SEPARATOR || it == RECORD_SEPARATOR }) return value
    val out = StringBuilder(value.length)
    for (c in value) {
        when (c) {
            '%' -> out.append("%25")
            FIELD_SEPARATOR -> out.append("%7C")
            RECORD_SEPARATOR -> out.append("%3B")
            else -> out.append(c)
        }
    }
    return out.toString()
}

private fun isHexDigit(c: Char): Boolean =
    c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

private fun unescapeLoanField(value: String): String {
    if ('%' !in value) return value
    val out = StringBuilder(value.length)
    var i = 0
    while (i < value.length) {
        val c = value[i]
        if (c == '%' && i + 2 < value.length && isHexDigit(value[i + 1]) && isHexDigit(value[i + 2])) {
            out.append(value.substring(i + 1, i + 3).toInt(16).toChar())
            i += 3
            continue
        }
        out.append(c)
        i++
    }
    return out.toString()
}

/**
 * Parses the serialized list. Per record: a wrong field count or an
 * unparseable principal/rate/tenure drops it; bad text is repaired by
 * [sanitizeLoans]; a missing timestamp or paid count falls back to 0 and a
 * junk EMI becomes null (the EMI is then derived from the loan terms).
 * Blank/missing input yields an empty list.
 */
fun parseLoans(raw: String?): List<Loan> {
    if (raw.isNullOrBlank()) return emptyList()
    val records = ArrayList<Loan>()
    for (token in raw.split(RECORD_SEPARATOR)) {
        if (records.size >= LOANS_MAX_ENTRIES) break
        if (token.isEmpty()) continue
        val parts = token.split(FIELD_SEPARATOR)
        if (parts.size != LOAN_FIELD_COUNT) continue
        val principal = parts[3].toLongOrNull() ?: continue
        val rate = parts[4].toIntOrNull() ?: continue
        val tenure = parts[5].toIntOrNull() ?: continue
        records.add(
            Loan(
                id = unescapeLoanField(parts[0]),
                name = unescapeLoanField(parts[1]),
                lender = unescapeLoanField(parts[2]).ifEmpty { null },
                principalPaise = principal,
                annualRateBp = rate,
                tenureMonths = tenure,
                startMs = parts[6].toLongOrNull() ?: 0L,
                emiPaise = parts[7].takeIf { it.isNotEmpty() }?.toLongOrNull(),
                createdAtMs = parts[8].toLongOrNull() ?: 0L,
                paidMonths = parts[9].toIntOrNull() ?: 0,
                archived = parts[10] == "1",
            ),
        )
    }
    return sanitizeLoans(records)
}

/** Canonical serialization of the sanitized list (format in the file KDoc). */
fun serializeLoans(loans: List<Loan>?): String =
    sanitizeLoans(loans).joinToString(RECORD_SEPARATOR.toString()) { loan ->
        listOf(
            escapeLoanField(loan.id),
            escapeLoanField(loan.name),
            escapeLoanField(loan.lender.orEmpty()),
            loan.principalPaise.toString(),
            loan.annualRateBp.toString(),
            loan.tenureMonths.toString(),
            loan.startMs.toString(),
            loan.emiPaise?.toString().orEmpty(),
            loan.createdAtMs.toString(),
            loan.paidMonths.toString(),
            if (loan.archived) "1" else "0",
        ).joinToString(FIELD_SEPARATOR.toString())
    }

/**
 * Deterministic, collision-free id for a new loan: `loan-<nowMs>-<n>` with
 * the smallest `n >= 0` not already used.
 */
fun nextLoanId(existing: List<Loan>, nowMs: Long): String {
    val used = existing.mapTo(HashSet()) { it.id }
    val stamp = nowMs.coerceAtLeast(0L)
    var n = 0
    while (true) {
        val candidate = "loan-$stamp-$n"
        if (candidate !in used) return candidate
        n++
    }
}

/**
 * Persists the list under [LOANS_SETTINGS_KEY]. Reads are sanitized by
 * [parseLoans]; writes are sanitized before serializing, and an empty list
 * removes the key instead of writing "". With no [SettingsStore] wired (not
 * the app path) an in-memory flow keeps the screen usable in previews/tests.
 */
class LoanStore(private val settingsStore: SettingsStore?) {

    private val memory = MutableStateFlow(emptyList<Loan>())

    fun loansFlow(): Flow<List<Loan>> =
        settingsStore?.stringFlow(LOANS_SETTINGS_KEY)?.map(::parseLoans) ?: memory

    suspend fun setAll(loans: List<Loan>) {
        val clean = sanitizeLoans(loans)
        if (settingsStore != null) {
            settingsStore.setString(
                LOANS_SETTINGS_KEY,
                if (clean.isEmpty()) null else serializeLoans(clean),
            )
        } else {
            memory.value = clean
        }
    }

    suspend fun clear() = setAll(emptyList())
}
