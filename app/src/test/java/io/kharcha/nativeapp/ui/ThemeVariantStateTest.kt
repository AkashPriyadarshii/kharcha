package io.kharcha.nativeapp.ui

import io.kharcha.nativeapp.theme.KharchaAccent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeVariantStateTest {

    @Test
    fun accentDefaultsToEmeraldWhenMissing() {
        assertEquals(KharchaAccent.Emerald, parseAccent(null))
        assertEquals(KharchaAccent.Emerald, parseAccent(""))
    }

    @Test
    fun unknownAccentFallsBackToEmerald() {
        assertEquals(KharchaAccent.Emerald, parseAccent("ultraviolet"))
        assertEquals(KharchaAccent.Emerald, parseAccent("EMERALD"))
    }

    @Test
    fun everyWireValueRoundTrips() {
        ACCENT_OPTIONS.forEach { accent ->
            assertEquals(accent, parseAccent(accent.wire))
        }
    }

    @Test
    fun optionsKeepEmeraldFirstWithUniqueLabels() {
        assertEquals(KharchaAccent.Emerald, ACCENT_OPTIONS.first())
        assertEquals(ACCENT_OPTIONS.size, ACCENT_OPTIONS.map { it.wire }.toSet().size)
        assertEquals(ACCENT_OPTIONS.map { it.label }, accentLabels())
        assertEquals(ACCENT_OPTIONS.size, accentLabels().toSet().size)
    }

    @Test
    fun amoledOnlyResolvesInDarkTheme() {
        assertTrue(resolveAmoled(darkTheme = true, amoled = true))
        assertFalse(resolveAmoled(darkTheme = true, amoled = false))
        assertFalse(resolveAmoled(darkTheme = false, amoled = true))
        assertFalse(resolveAmoled(darkTheme = false, amoled = false))
    }

    @Test
    fun descriptionAnnouncesSelection() {
        assertEquals("Rose, selected", accentDescription(KharchaAccent.Rose, selected = true))
        assertEquals("Rose", accentDescription(KharchaAccent.Rose, selected = false))
    }
}
