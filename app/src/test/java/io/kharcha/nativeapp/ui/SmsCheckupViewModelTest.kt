package io.kharcha.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * State contract for the SMS check-up route.
 *
 * [SmsCheckupViewModel] is not unit-testable in this module: its init launches
 * on `viewModelScope` (`Dispatchers.Main`), which has no implementation in JVM
 * unit tests, and `kotlinx-coroutines-test` is not a test dependency, so there
 * is no `Dispatchers.setMain`. [SmsCheckupSource] is an interface and could be
 * faked, but nothing can drive it without the Main dispatcher. The pure screen
 * helpers (status lines, counts, health rows, window labels) are already
 * covered by [SettingsCaptureStateTest]; this file pins the state the
 * ViewModel hands to the screen.
 */
class SmsCheckupViewModelTest {

    @Test
    fun initialStateIsLoadingWithAnHonestUnavailableHibernationStatus() {
        val state = SmsCheckupUiState()
        assertTrue(state.isLoading)
        assertNull(state.latest)
        assertTrue(state.history.isEmpty())
        assertNull(state.health)
        assertEquals(UNUSED_RESTRICTIONS_UNAVAILABLE, state.unusedRestrictionsStatus)
        assertEquals(0L, state.nowMs) // 0 lets the screen fall back to its own clock
        assertNull(state.error)
    }

    @Test
    fun historyIsCappedAtFiveRecordsLikeTheJsScreen() {
        // The ViewModel always queries scanHistory(SMS_CHECKUP_HISTORY_LIMIT).
        assertEquals(5, SMS_CHECKUP_HISTORY_LIMIT)
    }
}
