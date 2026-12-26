package io.kharcha.logic

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class EditAmountTest {
    @Test
    fun `valid amounts parse to paise`() {
        assertEquals(42000L, parseEditAmountPaise("420"))
        assertEquals(42050L, parseEditAmountPaise("420.5"))
        assertEquals(42050L, parseEditAmountPaise("420.50"))
        assertEquals(120075L, parseEditAmountPaise(" 1,200.75 "))
        assertEquals(1L, parseEditAmountPaise("0.01"))
    }

    @Test
    fun `zero negative garbage unsafe rejected inline`() {
        for (bad in listOf("", " ", "0", "0.00", "-5", "abc", "12.345", "1e3", ".5", "999999999999999999")) {
            assertNull("input=$bad", parseEditAmountPaise(bad))
        }
        assertNull(parseEditAmountPaise(null))
        assertNull(parseEditAmountPaise(420))
    }

    @Test
    fun `formatEditAmountPaise seeds editor and round-trips through parser`() {
        assertEquals("420", formatEditAmountPaise(42000L))
        assertEquals("420.5", formatEditAmountPaise(42050L))
        assertEquals("420.05", formatEditAmountPaise(42005L))
        assertEquals("0.01", formatEditAmountPaise(1L))
        for (paise in listOf(1L, 99L, 100L, 101L, 42000L, 42050L, 99999999L)) {
            assertEquals("paise=$paise", paise, parseEditAmountPaise(formatEditAmountPaise(paise)))
        }
        assertEquals("", formatEditAmountPaise(0L))
        assertEquals("", formatEditAmountPaise(-5L))
        // Excluded JS case: formatEditAmountPaise(Number.NaN) is unrepresentable as Kotlin Long.
    }
}
