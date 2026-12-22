package io.kharcha.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure body-preview rules for inbox rows. The composables are deliberately not
 * tested here: everything they render for the SMS body comes from
 * [unparsedBodyText].
 */
class UnrecognizedScreenTest {

    @Test
    fun normalBodyIsUnchangedSnippet() {
        assertEquals(
            "Rs 250 debited at Zomato",
            unparsedBodyText("Rs 250 debited at Zomato", stealth = false),
        )
        assertEquals("a b c", unparsedBodyText("  a\n\n b\tc  ", stealth = false))
    }

    @Test
    fun stealthMasksTheRawSmsBody() {
        val raw = "Rs 1,250.00 debited from A/c XX1234 to zomato@okaxis UTR 1234567890"
        assertEquals(REVIEW_STEALTH_MASK, unparsedBodyText(raw, stealth = true))
    }

    @Test
    fun blankBodyStaysBlankInBothModes() {
        assertEquals("", unparsedBodyText("", stealth = false))
        assertEquals("", unparsedBodyText("   ", stealth = false))
        assertEquals("", unparsedBodyText("", stealth = true))
        assertEquals("", unparsedBodyText(" \n\t ", stealth = true))
    }

    @Test
    fun veryLongBodyStaysBounded() {
        val raw = "credit ".repeat(1_000) + "A/c 123456789"
        assertTrue(unparsedBodyText(raw, stealth = false).length <= 160)
        assertTrue(unparsedBodyText(raw, stealth = true).length <= 160)
    }

    @Test
    fun customCapAppliesToNormalBody() {
        assertEquals("abcd…", unparsedBodyText("abcdefgh", stealth = false, maxChars = 5))
        assertEquals("", unparsedBodyText("abcdefgh", stealth = false, maxChars = 0))
    }
}
