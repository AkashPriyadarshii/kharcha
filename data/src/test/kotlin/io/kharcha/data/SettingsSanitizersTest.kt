package io.kharcha.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSanitizersTest {

    // ---- sanitizeConsciencePrefs (storeHelpers.ts:246-257) ----

    @Test
    fun consciencePrefs_nullYieldsDefaults() {
        assertEquals(ConsciencePrefs(burst = true, lateNight = true, weeklySpike = false),
            sanitizeConsciencePrefs(null as Map<String, Any?>?))
    }

    @Test
    fun consciencePrefs_emptyMapYieldsDefaults() {
        assertEquals(DEFAULT_CONSCIENCE_PREFS, sanitizeConsciencePrefs(emptyMap()))
    }

    @Test
    fun consciencePrefs_realBooleansSurvive() {
        val clean = sanitizeConsciencePrefs(
            mapOf<String, Any?>("burst" to false, "lateNight" to false, "weeklySpike" to true)
        )
        assertEquals(ConsciencePrefs(burst = false, lateNight = false, weeklySpike = true), clean)
    }

    @Test
    fun consciencePrefs_nonBooleanFallsBackFieldByField() {
        // One bad key must not nuke surviving prefs (JS comment at :239-244).
        val clean = sanitizeConsciencePrefs(
            mapOf<String, Any?>("burst" to "false", "lateNight" to 0, "weeklySpike" to true)
        )
        assertEquals(ConsciencePrefs(burst = true, lateNight = true, weeklySpike = true), clean)
    }

    @Test
    fun consciencePrefs_unknownKeysDroppedAndTypedOverloadMatches() {
        val clean = sanitizeConsciencePrefs(
            mapOf<String, Any?>("burst" to false, "unknown" to true)
        )
        assertEquals(ConsciencePrefs(burst = false, lateNight = true, weeklySpike = false), clean)
        assertEquals(clean, sanitizeConsciencePrefs(false, null, null))
    }

    // ---- sanitizeCorrectionEventCounters (storeHelpers.ts:281-302) ----

    @Test
    fun counters_nullAndEmptyYieldZeroDefaults() {
        assertEquals(DEFAULT_CORRECTION_EVENT_COUNTERS,
            sanitizeCorrectionEventCounters(null as Map<String, Any?>?))
        assertEquals(DEFAULT_CORRECTION_EVENT_COUNTERS, sanitizeCorrectionEventCounters(emptyMap()))
    }

    @Test
    fun counters_safeNonNegativeIntegersSurvive() {
        val clean = sanitizeCorrectionEventCounters(
            mapOf<String, Any?>(
                "approveAsIs" to 3, "fixFields" to 2L, "editNeverReviewed" to 7.0
            )
        )
        assertEquals(CorrectionEventCounters(approveAsIs = 3, fixFields = 2, editNeverReviewed = 7), clean)
    }

    @Test
    fun counters_badValuesBecomeZeroFieldByField() {
        val clean = sanitizeCorrectionEventCounters(
            mapOf<String, Any?>(
                "approveAsIs" to -1,          // negative -> 0
                "fixFields" to 1.5,           // non-integer -> 0
                "editNeverReviewed" to "9"    // string, JS typeof!=='number' -> 0
            )
        )
        assertEquals(CorrectionEventCounters(0, 0, 0), clean)
    }

    @Test
    fun counters_nanAndInfinityBecomeZero() {
        val clean = sanitizeCorrectionEventCounters(
            mapOf<String, Any?>(
                "approveAsIs" to Double.NaN,
                "fixFields" to Double.POSITIVE_INFINITY,
                "editNeverReviewed" to null
            )
        )
        assertEquals(CorrectionEventCounters(0, 0, 0), clean)
    }

    @Test
    fun counters_typedOverloadClampsNegatives() {
        assertEquals(CorrectionEventCounters(4, 0, 1),
            sanitizeCorrectionEventCounters(4L, -5L, 1L))
        assertEquals(CorrectionEventCounters(0, 0, 0),
            sanitizeCorrectionEventCounters(null, null, null))
    }

    // ---- classifyCorrectionEvent (storeHelpers.ts:308-314) ----

    @Test
    fun classifyCorrectionEvent_allFourCombinations() {
        assertEquals(CorrectionEventKind.FIX_FIELDS, classifyCorrectionEvent(true, true))
        assertEquals(CorrectionEventKind.EDIT_NEVER_REVIEWED, classifyCorrectionEvent(false, true))
        assertEquals(CorrectionEventKind.APPROVE_AS_IS, classifyCorrectionEvent(true, false))
        assertNull(classifyCorrectionEvent(false, false))
    }

    // ---- correctionFixRate (storeHelpers.ts:332-341) ----

    @Test
    fun correctionFixRate_nullWhenNoReviewedEvents() {
        val result = correctionFixRate(CorrectionEventCounters(0, 0, 9))
        assertNull(result.rate)
        assertEquals(0L, result.reviewedEvents)
    }

    @Test
    fun correctionFixRate_excludesEditNeverReviewedFromBothSides() {
        val result = correctionFixRate(CorrectionEventCounters(approveAsIs = 3, fixFields = 1, editNeverReviewed = 100))
        assertEquals(4L, result.reviewedEvents)
        assertEquals(0.25, result.rate!!, 1e-12)
    }

    @Test
    fun sanitizeCounter_doubleAt2Pow53Rejected() {
        // Doubt-review boundary: MAX.toDouble() rounds 2^53-1 up to 2^53, so
        // 9007199254740992.0 must NOT pass as a safe integer.
        val out = sanitizeCorrectionEventCounters(
            mapOf("approveAsIs" to 9007199254740992.0, "fixFields" to 5.0, "editNeverReviewed" to 3L)
        )
        assertEquals(0L, out.approveAsIs)
        assertEquals(5L, out.fixFields)
        assertEquals(3L, out.editNeverReviewed)
    }

    @Test
    fun correctionFixRate_sanitizesCorruptCounters_neverNaN() {
        val result = correctionFixRate(CorrectionEventCounters(approveAsIs = -3, fixFields = 2, editNeverReviewed = -1))
        assertEquals(2L, result.reviewedEvents)
        assertEquals(1.0, result.rate!!, 1e-12)
        assertTrue(result.rate!!.isFinite())
    }
}
