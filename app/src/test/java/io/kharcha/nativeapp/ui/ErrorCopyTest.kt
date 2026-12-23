package io.kharcha.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorCopyTest {

    @Test
    fun `null error falls back to the hint`() {
        assertEquals("Pull to refresh to try again.", errorSubtitle("Couldn't load insights", null))
    }

    @Test
    fun `blank error falls back to the hint`() {
        assertEquals("Pull to refresh to try again.", errorSubtitle("Couldn't load insights", "   "))
    }

    @Test
    fun `duplicate of the title becomes an actionable hint`() {
        assertEquals(
            "Pull to refresh to try again.",
            errorSubtitle("Couldn't load insights", "Couldn't load insights."),
        )
    }

    @Test
    fun `duplicate ignoring case and trailing punctuation`() {
        assertEquals(
            "Pull to refresh to try again.",
            errorSubtitle("Couldn't load accounts", "couldn't load accounts"),
        )
    }

    @Test
    fun `distinct detail is kept verbatim`() {
        assertEquals(
            "Disk is full.",
            errorSubtitle("Couldn't load insights", "Disk is full."),
        )
    }
}
