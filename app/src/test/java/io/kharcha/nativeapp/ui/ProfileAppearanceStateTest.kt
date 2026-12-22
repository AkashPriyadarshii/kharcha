package io.kharcha.nativeapp.ui

import io.kharcha.nativeapp.theme.dynamicColorAvailable
import io.kharcha.nativeapp.theme.resolveDynamicColor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileAppearanceStateTest {

    @Test
    fun dynamicColorRequiresAndroid12() {
        assertFalse(dynamicColorAvailable(26))
        assertFalse(dynamicColorAvailable(30))
        assertTrue(dynamicColorAvailable(31))
        assertTrue(dynamicColorAvailable(36))
    }

    @Test
    fun dynamicColorOnlyResolvesWhenEnabledAndSupported() {
        assertTrue(resolveDynamicColor(enabled = true, sdkInt = 31))
        assertFalse(resolveDynamicColor(enabled = false, sdkInt = 31))
        assertFalse(resolveDynamicColor(enabled = true, sdkInt = 30))
        assertFalse(resolveDynamicColor(enabled = false, sdkInt = 30))
    }

    @Test
    fun glyphListHasSixteenUniqueSingleUnitGlyphs() {
        assertEquals(16, PROFILE_GLYPHS.size)
        assertEquals(PROFILE_GLYPHS.size, PROFILE_GLYPHS.map { it.glyph }.toSet().size)
        assertEquals(PROFILE_GLYPHS.size, PROFILE_GLYPHS.map { it.label }.toSet().size)
        // KharchaInitialTile renders take(1): a surrogate pair would be split.
        PROFILE_GLYPHS.forEach { option ->
            assertEquals("${option.label} is not one UTF-16 unit", 1, option.glyph.length)
        }
        assertEquals(DEFAULT_PROFILE_GLYPH, PROFILE_GLYPHS.first().glyph)
    }

    @Test
    fun unknownGlyphFallsBackToDefault() {
        assertEquals(DEFAULT_PROFILE_GLYPH, parseProfileGlyph(null))
        assertEquals(DEFAULT_PROFILE_GLYPH, parseProfileGlyph(""))
        assertEquals(DEFAULT_PROFILE_GLYPH, parseProfileGlyph("🦊"))
        assertEquals(DEFAULT_PROFILE_GLYPH, parseProfileGlyph("k"))
        PROFILE_GLYPHS.forEach { option ->
            assertEquals(option.glyph, parseProfileGlyph(option.glyph))
        }
    }

    @Test
    fun glyphLabelsAndDescriptionsMatchTheDefaultForUnknownValues() {
        assertEquals("Kharcha", profileGlyphLabel(DEFAULT_PROFILE_GLYPH))
        assertEquals("Kharcha", profileGlyphLabel("🦊"))
        assertEquals("Star, selected", profileGlyphDescription("★", selected = true))
        assertEquals("Star", profileGlyphDescription("★", selected = false))
    }

    @Test
    fun storeRoundTripsDynamicColorAndGlyph() = runBlocking {
        val store = ThemeVariantStore(settingsStore = null)
        assertFalse(store.dynamicColorFlow().first())
        assertEquals(DEFAULT_PROFILE_GLYPH, store.profileGlyphFlow().first())

        store.setDynamicColor(true)
        store.setProfileGlyph("★")
        assertTrue(store.dynamicColorFlow().first())
        assertEquals("★", store.profileGlyphFlow().first())

        // Writes are sanitized, so a bad glyph can never replace the avatar.
        store.setProfileGlyph("not-a-glyph")
        assertEquals(DEFAULT_PROFILE_GLYPH, store.profileGlyphFlow().first())

        store.setDynamicColor(false)
        assertFalse(store.dynamicColorFlow().first())
    }
}
