package io.kharcha.nativeapp.ui

import io.kharcha.data.SettingsStore
import io.kharcha.nativeapp.theme.KharchaAccent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Persisted appearance variants (accent, AMOLED, dynamic color, avatar glyph).
 * Same shape as [PrivacyStore] / [AppLockStore]: DataStore-backed when a
 * SettingsStore is wired, in-memory fallback otherwise (not the app path).
 * Reads sanitize the stored accent through [parseAccent] and the stored glyph
 * through [parseProfileGlyph], so a corrupt value renders Emerald / the
 * default glyph instead of crashing.
 */
const val ACCENT_SETTINGS_KEY = "appearance.accent"
const val AMOLED_SETTINGS_KEY = "appearance.amoled"
const val DYNAMIC_COLOR_SETTINGS_KEY = "appearance.dynamicColor"
const val PROFILE_GLYPH_SETTINGS_KEY = "profile.glyph"

class ThemeVariantStore(private val settingsStore: SettingsStore?) {

    // In-memory fallback only when no SettingsStore is wired (not the app path).
    private val memoryAccent = MutableStateFlow(KharchaAccent.Emerald)
    private val memoryAmoled = MutableStateFlow(false)
    private val memoryDynamicColor = MutableStateFlow(false)
    private val memoryProfileGlyph = MutableStateFlow(DEFAULT_PROFILE_GLYPH)

    fun accentFlow(): Flow<KharchaAccent> =
        settingsStore?.stringFlow(ACCENT_SETTINGS_KEY)?.map(::parseAccent) ?: memoryAccent

    fun amoledFlow(): Flow<Boolean> =
        settingsStore?.booleanFlow(AMOLED_SETTINGS_KEY, false) ?: memoryAmoled

    fun dynamicColorFlow(): Flow<Boolean> =
        settingsStore?.booleanFlow(DYNAMIC_COLOR_SETTINGS_KEY, false) ?: memoryDynamicColor

    fun profileGlyphFlow(): Flow<String> =
        settingsStore?.stringFlow(PROFILE_GLYPH_SETTINGS_KEY)?.map(::parseProfileGlyph) ?: memoryProfileGlyph

    suspend fun setAccent(accent: KharchaAccent) {
        if (settingsStore != null) {
            settingsStore.setString(ACCENT_SETTINGS_KEY, accent.wire)
        } else {
            memoryAccent.value = accent
        }
    }

    suspend fun setAmoled(enabled: Boolean) {
        if (settingsStore != null) {
            settingsStore.setBoolean(AMOLED_SETTINGS_KEY, enabled)
        } else {
            memoryAmoled.value = enabled
        }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        if (settingsStore != null) {
            settingsStore.setBoolean(DYNAMIC_COLOR_SETTINGS_KEY, enabled)
        } else {
            memoryDynamicColor.value = enabled
        }
    }

    /** Stores the sanitized glyph, so only a value the picker can render is persisted. */
    suspend fun setProfileGlyph(glyph: String) {
        val safe = parseProfileGlyph(glyph)
        if (settingsStore != null) {
            settingsStore.setString(PROFILE_GLYPH_SETTINGS_KEY, safe)
        } else {
            memoryProfileGlyph.value = safe
        }
    }
}
