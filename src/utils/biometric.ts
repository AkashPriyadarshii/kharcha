import * as LocalAuthentication from 'expo-local-authentication';
import * as SecureStore from 'expo-secure-store';

const BIOMETRIC_KEY = 'kharcha_biometric_lock_v1';

export interface BiometricResult {
  ok: boolean;
  enrolledChanged?: boolean;
  error?: string;
}

export async function canUseBiometrics(): Promise<boolean> {
  try {
    const hasHardware = await LocalAuthentication.hasHardwareAsync();
    if (!hasHardware) return false;
    const isEnrolled = await LocalAuthentication.isEnrolledAsync();
    return isEnrolled;
  } catch {
    return false;
  }
}

export async function enableBiometricLock(): Promise<BiometricResult> {
  try {
    const result = await LocalAuthentication.authenticateAsync({
      promptMessage: 'Enable Kharcha App Lock',
      disableDeviceFallback: false,
    });
    if (result.success) {
      try {
        await SecureStore.setItemAsync(BIOMETRIC_KEY, 'enabled', {
          requireAuthentication: true,
          keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
        });
      } catch {
        await SecureStore.setItemAsync(BIOMETRIC_KEY, 'enabled');
      }
      return { ok: true };
    }
    return { ok: false, error: result.error };
  } catch (err) {
    return {
      ok: false,
      error: err instanceof Error ? err.message : 'Biometric authentication failed',
    };
  }
}

export async function disableBiometricLock(): Promise<void> {
  try {
    await SecureStore.deleteItemAsync(BIOMETRIC_KEY);
  } catch {
    // Ignore storage deletion errors on unsupported platforms
  }
}

export async function resetBiometricWithDeviceAuth(): Promise<boolean> {
  try {
    const result = await LocalAuthentication.authenticateAsync({
      promptMessage: 'Confirm device PIN/passcode to reset lock',
      disableDeviceFallback: false,
    });
    if (!result.success) return false;
    await disableBiometricLock();
    return true;
  } catch {
    return false;
  }
}

export async function verifyBiometricUnlock(): Promise<BiometricResult> {
  try {
    const stored = await SecureStore.getItemAsync(BIOMETRIC_KEY);
    if (stored === null) {
      return { ok: false, enrolledChanged: true };
    }
    const result = await LocalAuthentication.authenticateAsync({
      promptMessage: 'Unlock Kharcha',
      disableDeviceFallback: false,
    });
    if (result.success) {
      return { ok: true };
    }
    return { ok: false, error: result.error };
  } catch (err) {
    return {
      ok: false,
      error: err instanceof Error ? err.message : 'Biometric authentication failed',
    };
  }
}
