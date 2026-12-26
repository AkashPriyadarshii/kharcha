package io.kharcha.nativeapp.ui.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure motion/haptics decisions: token durations, reduced-motion collapse and
 * the preference gate. Composables (Compose easing, haptic handle) are left to
 * the Android runtime; JVM tests cannot drive them.
 */
class KharchaMotionTest {

    @Test
    fun durationTokensAreStableAndOrdered() {
        val values = KharchaMotion.Duration.values().map { it.millis }
        assertEquals(listOf(120, 160, 260, 900, 1400), values)
        assertEquals(values.sorted(), values)
        assertEquals(values.distinct(), values)
    }

    @Test
    fun reducedMotionCollapsesEveryDurationToZero() {
        for (token in KharchaMotion.Duration.values()) {
            assertEquals(0, KharchaMotion.durationMillis(token, reducedMotion = true))
            assertEquals(token.millis, KharchaMotion.durationMillis(token, reducedMotion = false))
        }
    }

    @Test
    fun defaultDurationDoesNotAssumeReducedMotion() {
        assertEquals(
            KharchaMotion.Duration.Short.millis,
            KharchaMotion.durationMillis(KharchaMotion.Duration.Short),
        )
    }

    @Test
    fun reducedMotionOnlyWhenAnimatorScaleIsZero() {
        assertTrue(KharchaMotion.isReducedMotion(0f))
        assertEquals(false, KharchaMotion.isReducedMotion(1f))
        assertEquals(false, KharchaMotion.isReducedMotion(0.5f))
        assertEquals(false, KharchaMotion.isReducedMotion(2f))
    }

    @Test
    fun easingTaxonomyHasThreeDistinctCurves() {
        val easings = KharchaMotion.Easing.values()
        assertEquals(3, easings.size)
        assertEquals(easings.size, easings.distinct().size)
    }

    @Test
    fun hapticWeightsSplitTapsFromConfirms() {
        assertEquals(HapticWeight.Light, hapticWeight(KharchaHaptic.ButtonPress))
        assertEquals(HapticWeight.Light, hapticWeight(KharchaHaptic.TabSwitch))
        assertEquals(HapticWeight.Heavy, hapticWeight(KharchaHaptic.DestructiveConfirm))
        assertEquals(HapticWeight.Heavy, hapticWeight(KharchaHaptic.Success))
    }

    @Test
    fun everyHapticEventHasAWeight() {
        for (event in KharchaHaptic.values()) {
            assertTrue(hapticWeight(event) in HapticWeight.values())
        }
    }

    @Test
    fun hapticDecisionRespectsPreferenceForEveryEvent() {
        for (event in KharchaHaptic.values()) {
            assertEquals(event, hapticDecision(enabled = true, event = event))
            assertNull(hapticDecision(enabled = false, event = event))
        }
    }
}
