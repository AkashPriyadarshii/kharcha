package io.kharcha.nativeapp.ui

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockStoreTest {

    // ---- in-memory fallback (no Android Context) ----

    @Test
    fun inMemoryFallbackRoundTripsWhenNoSettingsStore() = runBlocking {
        val store = AppLockStore(null)
        assertFalse(store.enabledFlow().first())
        store.setEnabled(true)
        assertTrue(store.enabledFlow().first())

        assertEquals(DEFAULT_LOCK_TIMEOUT_MS, store.timeoutFlow().first())
        store.setTimeout(-5L)
        assertEquals(0L, store.timeoutFlow().first())
        store.setTimeout(300_000L)
        assertEquals(300_000L, store.timeoutFlow().first())
    }

    // ---- shouldUseBiometric ----

    @Test
    fun belowApi28NeverUsesBiometrics() {
        assertFalse(shouldUseBiometric(BiometricManager.BIOMETRIC_SUCCESS, sdk = 26))
        assertFalse(shouldUseBiometric(BiometricManager.BIOMETRIC_SUCCESS, sdk = 27))
    }

    @Test
    fun api28AttemptsThePromptWithoutAManager() {
        // API 28 has BiometricPrompt but no BiometricManager: the unknown
        // sentinel still attempts the prompt; its errors fall back to credentials.
        assertEquals(-1, BIOMETRIC_CAN_AUTHENTICATE_UNKNOWN)
        assertTrue(shouldUseBiometric(BIOMETRIC_CAN_AUTHENTICATE_UNKNOWN, sdk = 28))
        // The manager answer is ignored where there is no manager.
        assertTrue(shouldUseBiometric(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, sdk = 28))
    }

    @Test
    fun api29PlusTrustsTheManager() {
        assertTrue(shouldUseBiometric(BiometricManager.BIOMETRIC_SUCCESS, sdk = 29))
        assertTrue(shouldUseBiometric(BiometricManager.BIOMETRIC_SUCCESS, sdk = 36))
        assertFalse(shouldUseBiometric(BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE, sdk = 29))
        assertFalse(shouldUseBiometric(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, sdk = 36))
        assertFalse(shouldUseBiometric(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE, sdk = 30))
    }

    // ---- biometricFallbackMessage ----

    @Test
    fun lockoutExplainsTheCredentialFallback() {
        assertNotNull(biometricFallbackMessage(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT))
        assertNotNull(biometricFallbackMessage(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT))
    }

    @Test
    fun missingBiometricsOrHardwareExplainsTheFallback() {
        assertNotNull(biometricFallbackMessage(BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS))
        assertNotNull(biometricFallbackMessage(BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE))
        assertNotNull(biometricFallbackMessage(BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT))
    }

    @Test
    fun cancelsAndUnknownCodesNeedNoNotice() {
        assertNull(biometricFallbackMessage(BiometricPrompt.BIOMETRIC_ERROR_CANCELED))
        assertNull(biometricFallbackMessage(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED))
        assertNull(biometricFallbackMessage(0))
    }
}
