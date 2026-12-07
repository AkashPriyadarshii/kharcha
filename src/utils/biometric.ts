import * as LocalAuthentication from 'expo-local-authentication';
import * as SecureStore from 'expo-secure-store';

const BIOMETRIC_KEY = 'kharcha_biometric_lock_v1';

const KEYSTORE_INVALIDATED_RE =
  /invalidat|keystore|decrypt|not\s*enrolled|biometric.*changed|user\s*not\s*authenticated/i;

function isKeystoreInvalidatedError(err: unknown): boolean {
  const message = err instanceof Error ? err.message : String(err ?? '');
  return KEYSTORE_INVALIDATED_RE.test(message);
}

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

function generateBiometricToken(): string {
  const randomUuid = globalThis.crypto?.randomUUID?.();
  if (randomUuid) return randomUuid;
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`;
}

export async function enableBiometricLock(): Promise<BiometricResult> {
  try {
    const token = generateBiometricToken();
    await SecureStore.setItemAsync(BIOMETRIC_KEY, token, {
      requireAuthentication: true,
      authenticationPrompt: 'Enable Kharcha App Lock',
      keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
    });
    return { ok: true };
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
    const stored = await SecureStore.getItemAsync(BIOMETRIC_KEY, {
      requireAuthentication: true,
      authenticationPrompt: 'Unlock Kharcha',
    });
    if (stored === null) {
      return { ok: false, enrolledChanged: true };
    }
    return { ok: true };
  } catch (err) {
    const message = err instanceof Error ? err.message : 'Biometric authentication failed';
    if (isKeystoreInvalidatedError(err)) {
      await disableBiometricLock();
      return { ok: false, enrolledChanged: true, error: message };
    }
    return {
      ok: false,
      error: message,
    };
  }
}
