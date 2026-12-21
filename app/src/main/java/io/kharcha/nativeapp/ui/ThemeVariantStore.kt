package io.kharcha.nativeapp.ui

import io.kharcha.data.SettingsStore
import io.kharcha.nativeapp.theme.KharchaAccent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Persisted appearance variants (accent + AMOLED). Same shape as
 * [PrivacyStore] / [AppLockStore]: DataStore-backed when a SettingsStore is
 * wired, in-memory fallback otherwise (not the app path). Reads sanitize the
 * stored accent through [parseAccent], so a corrupt value renders Emerald.
 */
const val ACCENT_SETTINGS_KEY = "appearance.accent"
const val AMOLED_SETTINGS_KEY = "appearance.amoled"

class ThemeVariantStore(private val settingsStore: SettingsStore?) {

    // In-memory fallback only when no SettingsStore is wired (not the app path).
    private val memoryAccent = MutableStateFlow(KharchaAccent.Emerald)
    private val memoryAmoled = MutableStateFlow(false)

    fun accentFlow(): Flow<KharchaAccent> =
        settingsStore?.stringFlow(ACCENT_SETTINGS_KEY)?.map(::parseAccent) ?: memoryAccent

    fun amoledFlow(): Flow<Boolean> =
        settingsStore?.booleanFlow(AMOLED_SETTINGS_KEY, false) ?: memoryAmoled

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
}
