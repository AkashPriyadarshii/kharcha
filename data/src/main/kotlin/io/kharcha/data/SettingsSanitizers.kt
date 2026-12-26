package io.kharcha.data

/**
 * Pure ports of the JS boundary sanitizers in `kharcha/src/utils/storeHelpers.ts`
 * (PORT_PLAN §4). No Android types here so JVM unit tests cover the logic;
 * [SettingsStore] is only the DataStore glue around these.
 */

data class ConsciencePrefs(
    val burst: Boolean = true,
    val lateNight: Boolean = true,
    val weeklySpike: Boolean = false,
)

val DEFAULT_CONSCIENCE_PREFS: ConsciencePrefs = ConsciencePrefs()

/**
 * JS: non-object/array -> defaults wholesale; each field keeps its value only
 * when a real boolean, else that field alone falls back (storeHelpers.ts:246).
 * Kotlin `null` map models the non-object shape; typed values that are not
 * Boolean (String/Number/null) fall back field-by-field.
 */
fun sanitizeConsciencePrefs(raw: Map<String, Any?>?): ConsciencePrefs {
    if (raw == null) return ConsciencePrefs()
    return sanitizeConsciencePrefs(
        burst = raw["burst"] as? Boolean,
        lateNight = raw["lateNight"] as? Boolean,
        weeklySpike = raw["weeklySpike"] as? Boolean,
    )
}

fun sanitizeConsciencePrefs(
    burst: Boolean?,
    lateNight: Boolean?,
    weeklySpike: Boolean?,
): ConsciencePrefs = ConsciencePrefs(
    burst = burst ?: DEFAULT_CONSCIENCE_PREFS.burst,
    lateNight = lateNight ?: DEFAULT_CONSCIENCE_PREFS.lateNight,
    weeklySpike = weeklySpike ?: DEFAULT_CONSCIENCE_PREFS.weeklySpike,
)

data class CorrectionEventCounters(
    val approveAsIs: Long = 0,
    val fixFields: Long = 0,
    val editNeverReviewed: Long = 0,
)

val DEFAULT_CORRECTION_EVENT_COUNTERS: CorrectionEventCounters = CorrectionEventCounters()

enum class CorrectionEventKind { APPROVE_AS_IS, FIX_FIELDS, EDIT_NEVER_REVIEWED }

private const val MAX_JS_SAFE_INTEGER: Long = 9_007_199_254_740_991L // 2^53 - 1

/** JS sanitizeCounterValue (:281): safe non-negative integer, else 0. */
private fun sanitizeCounterValue(raw: Any?): Long = when (raw) {
    // JS Number.isSafeInteger rejects |n| > 2^53-1 regardless of source type.
    is Long -> if (raw in 0L..MAX_JS_SAFE_INTEGER) raw else 0L
    is Int -> if (raw >= 0) raw.toLong() else 0L
    is Short -> if (raw >= 0) raw.toLong() else 0L
    is Byte -> if (raw >= 0) raw.toLong() else 0L
    is Double -> raw.sanitizedCounter()
    is Float -> raw.toDouble().sanitizedCounter()
    else -> 0L
}

private fun Double.sanitizedCounter(): Long {
    if (!isFinite() || this < 0.0 || this % 1.0 != 0.0) return 0L
    // Number.isSafeInteger bound in JS: |n| <= 2^53 - 1. As Double, 2^53-1
    // rounds UP to 2^53, so compare against 2^53 itself and reject >= it:
    // a Double at/above 2^53 cannot be a JS safe integer (9007199254740992.0
    // must fall to 0 — MAX.toDouble() would wrongly admit it).
    if (this >= 9007199254740992.0) return 0L
    return toLong()
}

fun sanitizeCorrectionEventCounters(raw: Map<String, Any?>?): CorrectionEventCounters {
    if (raw == null) return CorrectionEventCounters()
    return CorrectionEventCounters(
        approveAsIs = sanitizeCounterValue(raw["approveAsIs"]),
        fixFields = sanitizeCounterValue(raw["fixFields"]),
        editNeverReviewed = sanitizeCounterValue(raw["editNeverReviewed"]),
    )
}

fun sanitizeCorrectionEventCounters(
    approveAsIs: Long?,
    fixFields: Long?,
    editNeverReviewed: Long?,
): CorrectionEventCounters {
    fun clean(v: Long?): Long = if (v != null && v in 0L..MAX_JS_SAFE_INTEGER) v else 0L
    return CorrectionEventCounters(clean(approveAsIs), clean(fixFields), clean(editNeverReviewed))
}

/**
 * One editor save classification (storeHelpers.ts:308). A no-change save on a
 * never-flagged row is not a correction event (null).
 */
fun classifyCorrectionEvent(wasNeedsReview: Boolean, fieldChanged: Boolean): CorrectionEventKind? =
    when {
        fieldChanged && wasNeedsReview -> CorrectionEventKind.FIX_FIELDS
        fieldChanged -> CorrectionEventKind.EDIT_NEVER_REVIEWED
        wasNeedsReview -> CorrectionEventKind.APPROVE_AS_IS
        else -> null
    }

/**
 * JS applyCorrectionEvent (storeHelpers.ts:432): the base is sanitized
 * first, a null kind returns that sanitized base unchanged, otherwise
 * exactly its one counter increments by 1. Never mutates the input.
 */
fun applyCorrectionEvent(
    counters: CorrectionEventCounters,
    kind: CorrectionEventKind?,
): CorrectionEventCounters {
    val base = sanitizeCorrectionEventCounters(
        counters.approveAsIs, counters.fixFields, counters.editNeverReviewed
    )
    if (kind == null) return base
    return when (kind) {
        CorrectionEventKind.APPROVE_AS_IS ->
            base.copy(approveAsIs = minOf(MAX_JS_SAFE_INTEGER, base.approveAsIs + 1L))
        CorrectionEventKind.FIX_FIELDS ->
            base.copy(fixFields = minOf(MAX_JS_SAFE_INTEGER, base.fixFields + 1L))
        CorrectionEventKind.EDIT_NEVER_REVIEWED ->
            base.copy(editNeverReviewed = minOf(MAX_JS_SAFE_INTEGER, base.editNeverReviewed + 1L))
    }
}

data class CorrectionFixRate(
    /** fixFields / (approveAsIs + fixFields), or null when no reviewed event yet. */
    val rate: Double?,
    /** approveAsIs + fixFields — denominator (reviewed saves only). */
    val reviewedEvents: Long,
)

/**
 * Correction-rate readout (storeHelpers.ts:332). editNeverReviewed stays out
 * of both sides. Counters re-sanitize first so corrupt values can never
 * yield NaN/Infinity.
 */
fun correctionFixRate(counters: CorrectionEventCounters): CorrectionFixRate {
    val clean = sanitizeCorrectionEventCounters(
        counters.approveAsIs, counters.fixFields, counters.editNeverReviewed
    )
    val reviewed = clean.approveAsIs + clean.fixFields
    return CorrectionFixRate(
        rate = if (reviewed > 0L) clean.fixFields.toDouble() / reviewed.toDouble() else null,
        reviewedEvents = reviewed,
    )
}
