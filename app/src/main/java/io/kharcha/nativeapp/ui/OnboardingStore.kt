package io.kharcha.nativeapp.ui

import io.kharcha.data.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** SettingsStore key for "onboarding finished or skipped". */
const val ONBOARDING_SEEN_KEY = "onboarding.seen.v1"

/**
 * Persisted first-run flag, the native counterpart of the JS store's
 * `onboardingDismissed`. Reads default to `false` (not seen); only an
 * explicit Skip/Finish writes `true`.
 */
class OnboardingStore(private val settingsStore: SettingsStore?) {

    // In-memory fallback only when no SettingsStore is wired (not the app path).
    private val memory = MutableStateFlow(false)

    fun seenFlow(): Flow<Boolean> =
        settingsStore?.booleanFlow(ONBOARDING_SEEN_KEY, false) ?: memory

    suspend fun setSeen(seen: Boolean) {
        if (settingsStore != null) {
            settingsStore.setBoolean(ONBOARDING_SEEN_KEY, seen)
        } else {
            memory.value = seen
        }
    }
}
