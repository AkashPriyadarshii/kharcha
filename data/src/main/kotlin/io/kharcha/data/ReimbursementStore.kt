package io.kharcha.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Lightweight reimbursement ledger layered over transactions: a record says
 * "this person owes me X" (or "I owe this person X"), optionally pointing at
 * the transaction that triggered it, and can be settled later.
 *
 * It is deliberately a side ledger, not an engine feature: nothing here edits
 * transactions, and [Reimbursement.txId] is an opaque read-only reference.
 *
 * Persistence is one compact string under [REIMBURSEMENTS_SETTINGS_KEY]
 * (DataStore-backed through [SettingsStore]). Format: records joined by ';',
 * fields joined by '|', in the order
 * `id|direction|amountPaise|person|note|txId|createdAtMs|settledAtMs`.
 * Free text is percent-escaped ('%', '|', ';'), so separators can never leak
 * into a field. Every read goes through [parseReimbursements], which drops
 * junk field-by-field and clamps rather than failing the whole ledger - the
 * same discipline as [SettingsSanitizers] and [ExchangeRateStore].
 */

/** DataStore key holding the serialized ledger (see [serializeReimbursements]). */
const val REIMBURSEMENTS_SETTINGS_KEY: String = "reimbursements.v1"

/** Upper bound on persisted records so one corrupt payload cannot grow unbounded. */
const val REIMBURSEMENTS_MAX_ENTRIES: Int = 500

/** Sane ceiling per record (₹1 billion); larger stored amounts clamp to this. */
const val MAX_REIMBURSEMENT_PAISE: Long = 100_000_000_000L

const val REIMBURSEMENT_ID_MAX_LENGTH: Int = 80
const val REIMBURSEMENT_TX_ID_MAX_LENGTH: Int = 80
const val REIMBURSEMENT_PERSON_MAX_LENGTH: Int = 60
const val REIMBURSEMENT_NOTE_MAX_LENGTH: Int = 200

/** Same 2^53-1 bound the rest of the settings layer uses for persisted longs. */
const val MAX_REIMBURSEMENT_TIMESTAMP_MS: Long = 9_007_199_254_740_991L

/** Which way the money points: they owe me, or I owe them. */
enum class ReimbursementDirection(val wire: String) {
    OWED_TO_ME("owedToMe"),
    I_OWE("iOwe"),
    ;

    companion object {
        fun fromWire(raw: String?): ReimbursementDirection? =
            entries.firstOrNull { it.wire == raw }
    }
}

/**
 * One ledger record. [txId] is an optional pointer to a transaction (read
 * only - the ledger is never edited from here); [amountPaise] is always
 * positive and the direction carries the sign; [settledAtMs] non-null means
 * the money changed hands and the record no longer counts toward balances.
 */
data class Reimbursement(
    val id: String,
    val person: String,
    val direction: ReimbursementDirection,
    val amountPaise: Long,
    val createdAtMs: Long,
    val txId: String? = null,
    val note: String = "",
    val settledAtMs: Long? = null,
) {
    val settled: Boolean get() = settledAtMs != null
}

private const val REIMBURSEMENT_FIELD_COUNT = 8
private const val RECORD_SEPARATOR = ';'
private const val FIELD_SEPARATOR = '|'

private fun hasReimbursementControlChar(s: String): Boolean =
    s.any { it.code <= 0x1f || it.code in 0x7f..0x9f }

private fun sanitizeReimbursementText(
    raw: String?,
    maxLength: Int,
    required: Boolean,
): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return if (required) null else ""
    if (hasReimbursementControlChar(text)) return if (required) null else ""
    if (text.length > maxLength) return if (required) null else text.take(maxLength)
    return text
}

/**
 * One record -> its canonical form, or null when the identity is unusable
 * (blank/oversized id or person, non-positive amount). Everything else is
 * repaired: amounts clamp to [MAX_REIMBURSEMENT_PAISE], timestamps to
 * `0..MAX_REIMBURSEMENT_TIMESTAMP_MS`, a settle time before creation clamps up
 * to creation, junk tx ids/notes are dropped without losing the record.
 */
fun sanitizeReimbursement(raw: Reimbursement?): Reimbursement? {
    if (raw == null) return null
    val id = sanitizeReimbursementText(raw.id, REIMBURSEMENT_ID_MAX_LENGTH, required = true) ?: return null
    val person = sanitizeReimbursementText(
        raw.person,
        REIMBURSEMENT_PERSON_MAX_LENGTH,
        required = true,
    ) ?: return null
    if (raw.amountPaise <= 0L) return null
    val amount = minOf(raw.amountPaise, MAX_REIMBURSEMENT_PAISE)
    val createdAt = raw.createdAtMs.coerceIn(0L, MAX_REIMBURSEMENT_TIMESTAMP_MS)
    val settledAt = raw.settledAtMs?.coerceIn(createdAt, MAX_REIMBURSEMENT_TIMESTAMP_MS)
    val txId = sanitizeReimbursementText(
        raw.txId,
        REIMBURSEMENT_TX_ID_MAX_LENGTH,
        required = false,
    )?.ifEmpty { null }
    val note = sanitizeReimbursementText(
        raw.note,
        REIMBURSEMENT_NOTE_MAX_LENGTH,
        required = false,
    ).orEmpty()
    return Reimbursement(
        id = id,
        person = person,
        direction = raw.direction,
        amountPaise = amount,
        createdAtMs = createdAt,
        txId = txId,
        note = note,
        settledAtMs = settledAt,
    )
}

/**
 * A whole ledger -> canonical form: per-record sanitize, first id wins,
 * capped at [REIMBURSEMENTS_MAX_ENTRIES] in encounter order.
 */
fun sanitizeReimbursements(raw: List<Reimbursement>?): List<Reimbursement> {
    if (raw == null) return emptyList()
    val seenIds = HashSet<String>()
    val out = ArrayList<Reimbursement>(minOf(raw.size, REIMBURSEMENTS_MAX_ENTRIES))
    for (item in raw) {
        if (out.size >= REIMBURSEMENTS_MAX_ENTRIES) break
        val clean = sanitizeReimbursement(item) ?: continue
        if (!seenIds.add(clean.id)) continue
        out.add(clean)
    }
    return out
}

private fun escapeReimbursementField(value: String): String {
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

private fun unescapeReimbursementField(value: String): String {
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
 * Parses the serialized ledger. Junk handling, per record: a wrong field
 * count, unknown direction, non-numeric/non-positive amount drops the record;
 * an unparseable timestamp falls back (creation to 0, settle to open); bad
 * text is repaired by [sanitizeReimbursements]. Blank/missing input yields an
 * empty ledger.
 */
fun parseReimbursements(raw: String?): List<Reimbursement> {
    if (raw.isNullOrBlank()) return emptyList()
    val records = ArrayList<Reimbursement>()
    for (token in raw.split(RECORD_SEPARATOR)) {
        if (records.size >= REIMBURSEMENTS_MAX_ENTRIES) break
        if (token.isEmpty()) continue
        val parts = token.split(FIELD_SEPARATOR)
        if (parts.size != REIMBURSEMENT_FIELD_COUNT) continue
        val direction = ReimbursementDirection.fromWire(parts[1]) ?: continue
        val amount = parts[2].toLongOrNull() ?: continue
        records.add(
            Reimbursement(
                id = unescapeReimbursementField(parts[0]),
                person = unescapeReimbursementField(parts[3]),
                direction = direction,
                amountPaise = amount,
                note = unescapeReimbursementField(parts[4]),
                txId = unescapeReimbursementField(parts[5]).ifEmpty { null },
                createdAtMs = parts[6].toLongOrNull() ?: 0L,
                settledAtMs = parts[7].takeIf { it.isNotEmpty() }?.toLongOrNull(),
            ),
        )
    }
    return sanitizeReimbursements(records)
}

/** Canonical serialization of the sanitized ledger (see the file KDoc for the format). */
fun serializeReimbursements(records: List<Reimbursement>?): String =
    sanitizeReimbursements(records).joinToString(RECORD_SEPARATOR.toString()) { record ->
        listOf(
            escapeReimbursementField(record.id),
            record.direction.wire,
            record.amountPaise.toString(),
            escapeReimbursementField(record.person),
            escapeReimbursementField(record.note),
            escapeReimbursementField(record.txId.orEmpty()),
            record.createdAtMs.toString(),
            record.settledAtMs?.toString().orEmpty(),
        ).joinToString(FIELD_SEPARATOR.toString())
    }

/**
 * Deterministic, collision-free id for a new record: `rmb-<nowMs>-<n>` with
 * the smallest `n >= 0` not already used. No randomness, so a retry after a
 * failed write cannot mint two ids for one entry.
 */
fun nextReimbursementId(existing: List<Reimbursement>, nowMs: Long): String {
    val used = existing.mapTo(HashSet()) { it.id }
    val stamp = nowMs.coerceAtLeast(0L)
    var n = 0
    while (true) {
        val candidate = "rmb-$stamp-$n"
        if (candidate !in used) return candidate
        n++
    }
}

/**
 * Persists the ledger under [REIMBURSEMENTS_SETTINGS_KEY]. Reads are sanitized
 * by [parseReimbursements]; writes are sanitized before serializing, and an
 * empty ledger removes the key instead of writing "". With no [SettingsStore]
 * wired (not the app path) an in-memory flow keeps the screen usable in
 * previews/tests.
 */
class ReimbursementStore(private val settingsStore: SettingsStore?) {

    private val memory = MutableStateFlow(emptyList<Reimbursement>())

    fun reimbursementsFlow(): Flow<List<Reimbursement>> =
        settingsStore?.stringFlow(REIMBURSEMENTS_SETTINGS_KEY)?.map(::parseReimbursements) ?: memory

    suspend fun setAll(records: List<Reimbursement>) {
        val clean = sanitizeReimbursements(records)
        if (settingsStore != null) {
            settingsStore.setString(
                REIMBURSEMENTS_SETTINGS_KEY,
                if (clean.isEmpty()) null else serializeReimbursements(clean),
            )
        } else {
            memory.value = clean
        }
    }

    suspend fun clear() = setAll(emptyList())
}
