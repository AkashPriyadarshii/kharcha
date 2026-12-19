package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SavingsRateTest {

    @Test fun goodBandAt20PctOrAbove() {
        val r = SavingsRates.computeSavingsRate(100000L, 75000L, 15L)
        assertEquals(25000L, r.savedPaise)
        assertEquals(25L, r.ratePct)
        assertEquals(SavingsBand.GOOD, r.band)
        assertEquals("good", r.band!!.wire)
    }

    @Test fun negativeBandBelowZero() {
        val r = SavingsRates.computeSavingsRate(50000L, 60000L, 20L)
        assertEquals(-20L, r.ratePct)
        assertEquals(SavingsBand.NEGATIVE, r.band)
    }

    @Test fun nullBeforeDay7OrWithZeroIncome() {
        assertNull(SavingsRates.computeSavingsRate(100000L, 10000L, 3L).ratePct)
        assertNull(SavingsRates.computeSavingsRate(0L, 10000L, 20L).ratePct)
        assertNull(SavingsRates.computeSavingsRate(0L, 10000L, 20L).band)
    }

    @Test fun middleBandSilentHalfRoundsAwayFromZero() {
        val mid = SavingsRates.computeSavingsRate(100000L, 90000L, 20L)
        assertEquals(10L, mid.ratePct)
        assertNull(mid.band)
        val halfNeg = SavingsRates.computeSavingsRate(20000L, 21000L, 20L) // -5.0 exactly
        assertEquals(-5L, halfNeg.ratePct)
    }
}
