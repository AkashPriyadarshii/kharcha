import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';

const authCalls = [];
const setItemCalls = [];
const getItemCalls = [];
let mockStoredValue = 'random-token-123';
let mockGetItemError = null;
let mockSetItemError = null;
let mockAuthResult = { success: true };

registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier === 'expo-local-authentication' || specifier === 'expo-secure-store') {
      return { shortCircuit: true, url: `mock://${specifier}` };
    }
    return nextResolve(specifier, context);
  },
  load(url, context, nextLoad) {
    if (url === 'mock://expo-local-authentication') {
      return {
        shortCircuit: true,
        format: 'module',
        source: `
          export async function hasHardwareAsync() { return true; }
          export async function isEnrolledAsync() { return true; }
          export async function authenticateAsync(opts) {
            globalThis.__bioTest.authCalls.push(opts);
            return globalThis.__bioTest.mockAuthResult;
          }
        `,
      };
    }
    if (url === 'mock://expo-secure-store') {
      return {
        shortCircuit: true,
        format: 'module',
        source: `
          export const WHEN_UNLOCKED_THIS_DEVICE_ONLY = 1;
          export async function setItemAsync(key, value, opts) {
            if (globalThis.__bioTest.mockSetItemError) {
              throw globalThis.__bioTest.mockSetItemError;
            }
            globalThis.__bioTest.setItemCalls.push({ key, value, opts });
          }
          export async function getItemAsync(key, opts) {
            globalThis.__bioTest.getItemCalls.push({ key, opts });
            if (globalThis.__bioTest.mockGetItemError) {
              throw globalThis.__bioTest.mockGetItemError;
            }
            return globalThis.__bioTest.mockStoredValue;
          }
          export async function deleteItemAsync() {
            globalThis.__bioTest.mockStoredValue = null;
          }
        `,
      };
    }
    return nextLoad(url, context);
  },
});

globalThis.__bioTest = {
  authCalls,
  setItemCalls,
  getItemCalls,
  get mockStoredValue() {
    return mockStoredValue;
  },
  set mockStoredValue(v) {
    mockStoredValue = v;
  },
  get mockGetItemError() {
    return mockGetItemError;
  },
  get mockSetItemError() {
    return mockSetItemError;
  },
  get mockAuthResult() {
    return mockAuthResult;
  },
};

const { enableBiometricLock, verifyBiometricUnlock } = await import('./biometric.ts');

test('enableBiometricLock: stores a random token with requireAuthentication: true', async () => {
  authCalls.length = 0;
  setItemCalls.length = 0;
  mockSetItemError = null;
  mockAuthResult = { success: true };

  const res1 = await enableBiometricLock();
  const res2 = await enableBiometricLock();
  assert.equal(res1.ok, true);
  assert.equal(res2.ok, true);
  assert.equal(setItemCalls.length, 2);
  assert.equal(setItemCalls[0].opts?.requireAuthentication, true);
  assert.equal(setItemCalls[1].opts?.requireAuthentication, true);
  assert.equal(typeof setItemCalls[0].value, 'string');
  assert.ok(setItemCalls[0].value.length >= 16);
  assert.notEqual(setItemCalls[0].value, 'enabled');
  assert.notEqual(setItemCalls[0].value, setItemCalls[1].value);
});

test('verifyBiometricUnlock: passes requireAuthentication: true and succeeds when token is present', async () => {
  getItemCalls.length = 0;
  mockStoredValue = 'random-token-123';
  mockGetItemError = null;

  const res = await verifyBiometricUnlock();
  assert.equal(res.ok, true);
  assert.equal(getItemCalls.length, 1);
  assert.equal(getItemCalls[0].opts?.requireAuthentication, true);
});

test('verifyBiometricUnlock: treats missing token as enrolledChanged: true', async () => {
  getItemCalls.length = 0;
  mockStoredValue = null;
  mockGetItemError = null;

  const res = await verifyBiometricUnlock();
  assert.equal(res.ok, false);
  assert.equal(res.enrolledChanged, true);
});

test('verifyBiometricUnlock: handles Keystore invalidation cleanly as enrolledChanged: true', async () => {
  getItemCalls.length = 0;
  mockStoredValue = 'random-token-123';
  mockGetItemError = new Error('android.security.keystore.KeyPermanentlyInvalidatedException: Key permanently invalidated');

  const res = await verifyBiometricUnlock();
  assert.equal(res.ok, false);
  assert.equal(res.enrolledChanged, true);
  assert.equal(mockStoredValue, null);
  mockGetItemError = null;
});

test('verifyBiometricUnlock: non-invalidation error does not set enrolledChanged', async () => {
  getItemCalls.length = 0;
  mockStoredValue = 'random-token-123';
  mockGetItemError = new Error('User canceled authentication');

  const res = await verifyBiometricUnlock();
  assert.equal(res.ok, false);
  assert.equal(res.enrolledChanged, undefined);
  assert.equal(mockStoredValue, 'random-token-123');
  mockGetItemError = null;
});
