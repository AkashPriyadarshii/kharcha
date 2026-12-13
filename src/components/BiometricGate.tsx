import React, { useCallback, useEffect, useRef, useState } from 'react';
import { AppState, Modal, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { Lock } from 'phosphor-react-native/src/icons/Lock';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { resetBiometricWithDeviceAuth, verifyBiometricUnlock } from '../utils/biometric';
import { PressableScale } from './PressableScale';

const BACKGROUND_GRACE_MS = 5_000;
const AUTH_COOLDOWN_MS = 2_000;

export function BiometricGate() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const biometricEnabled = useKharchaStore((s) => s.biometricEnabled);
  const lockTimeoutMs = useKharchaStore((s) => s.lockTimeoutMs);
  const settingsHydrated = useKharchaStore((s) => s.settingsHydrated);
  const setBiometricEnabled = useKharchaStore((s) => s.setBiometricEnabled);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  // Lazy init from the store: the root layout mounts this gate only after
  // settings hydrate, so biometricEnabled is already authoritative here.
  const [locked, setLocked] = useState(() => biometricEnabled);
  const [enrolledChanged, setEnrolledChanged] = useState(false);
  const [verifying, setVerifying] = useState(false);
  const [isBackgrounded, setIsBackgrounded] = useState(
    AppState.currentState === 'inactive' || AppState.currentState === 'background'
  );

  const appStateRef = useRef<string | null | undefined>(AppState.currentState);
  const verifyingRef = useRef(false);
  const didInitRef = useRef(false);
  const mountedRef = useRef(true);
  const lastAuthFinishedAtRef = useRef(0);
  const backgroundedAtRef = useRef<number | null>(null);
  const lockedRef = useRef(locked);
  useEffect(() => {
    lockedRef.current = locked;
  }, [locked]);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const attemptUnlock = useCallback(async () => {
    if (verifyingRef.current) return;
    verifyingRef.current = true;
    if (mountedRef.current) setVerifying(true);
    try {
      const res = await verifyBiometricUnlock();
      if (!mountedRef.current) return;
      if (res.ok) {
        setLocked(false);
        setEnrolledChanged(false);
      } else if (res.enrolledChanged) {
        setEnrolledChanged(true);
      }
    } finally {
      lastAuthFinishedAtRef.current = Date.now();
      verifyingRef.current = false;
      if (mountedRef.current) setVerifying(false);
    }
  }, []);

  // Render adjustment: once settings hydrate with biometrics off, unlock
  // (locked already starts true, which is correct for the enabled path).
  const [prevSettingsHydrated, setPrevSettingsHydrated] = useState(settingsHydrated);
  if (settingsHydrated !== prevSettingsHydrated) {
    setPrevSettingsHydrated(settingsHydrated);
    if (settingsHydrated) {
      setLocked(biometricEnabled);
    }
  }

  useEffect(() => {
    if (!settingsHydrated || didInitRef.current) return;
    didInitRef.current = true;
    if (biometricEnabled) {
      attemptUnlock();
    }
  }, [settingsHydrated, biometricEnabled, attemptUnlock]);

  useEffect(() => {
    const sub = AppState.addEventListener('change', (nextState) => {
      const prevState = appStateRef.current;
      appStateRef.current = nextState;
      if (nextState === 'inactive' || nextState === 'background') {
        setIsBackgrounded(true);
      } else if (nextState === 'active') {
        setIsBackgrounded(false);
      }

      if (!biometricEnabled) {
        backgroundedAtRef.current = null;
        return;
      }

      if (nextState !== 'active') {
        if (
          !verifyingRef.current &&
          Date.now() - lastAuthFinishedAtRef.current >= AUTH_COOLDOWN_MS &&
          backgroundedAtRef.current === null
        ) {
          backgroundedAtRef.current = Date.now();
        }
        return;
      }

      if (prevState === 'background' || prevState === 'inactive') {
        const backgroundedAt = backgroundedAtRef.current;
        backgroundedAtRef.current = null;
        if (verifyingRef.current) return;
        if (Date.now() - lastAuthFinishedAtRef.current < AUTH_COOLDOWN_MS) return;

        // Iron invariant: lockTimeoutMs 0 keeps the existing BACKGROUND_GRACE_MS
        // behaviour exactly; a positive timeout only ever extends that grace.
        // A currently-locked gate (incl. enrolledChanged) always re-prompts.
        const effectiveGraceMs = Math.max(
          BACKGROUND_GRACE_MS,
          lockTimeoutMs > 0 ? lockTimeoutMs : 0,
        );
        const graceExpired =
          backgroundedAt === null || Date.now() - backgroundedAt >= effectiveGraceMs;

        if (lockedRef.current || graceExpired) {
          setLocked(true);
          attemptUnlock();
        }
      }
    });

    return () => {
      sub.remove();
    };
  }, [biometricEnabled, lockTimeoutMs, attemptUnlock]);

  const handleResetLock = async () => {
    if (verifyingRef.current) return;
    verifyingRef.current = true;
    if (mountedRef.current) setVerifying(true);
    try {
      const ok = await resetBiometricWithDeviceAuth();
      if (!mountedRef.current) return;
      if (ok) {
        setBiometricEnabled(false);
        setEnrolledChanged(false);
        setLocked(false);
      }
    } finally {
      lastAuthFinishedAtRef.current = Date.now();
      verifyingRef.current = false;
      if (mountedRef.current) setVerifying(false);
    }
  };

  if (!locked && settingsHydrated) {
    if (isBackgrounded) {
      return (
        <View
          style={[
            StyleSheet.absoluteFill,
            {
              backgroundColor: theme.bg,
              zIndex: 9998,
              alignItems: 'center',
              justifyContent: 'center',
            },
          ]}
          pointerEvents="none"
        >
          <View style={[styles.iconWrap, { backgroundColor: theme.accentTint }]}>
            <Lock size={28} color={theme.accent} weight="bold" />
          </View>
        </View>
      );
    }
    return null;
  }

  return (
    <Modal
      visible={locked || !settingsHydrated}
      transparent={false}
      statusBarTranslucent
      animationType="none"
      onRequestClose={() => {}}
    >
      <View
        style={[
          styles.overlay,
          {
            backgroundColor: theme.bg,
            paddingTop: Space[6] + insets.top,
            paddingBottom: Space[6] + insets.bottom,
            paddingHorizontal: Space[6],
          },
        ]}
        accessibilityViewIsModal
        accessibilityLabel="Kharcha Locked"
      >
        {settingsHydrated && locked ? (
          <View
            style={[
              styles.card,
              {
                backgroundColor: theme.surface1,
                borderColor: theme.hairline,
                borderTopColor: theme.specularTop,
              },
            ]}
          >
            <View style={[styles.iconWrap, { backgroundColor: theme.accentTint }]}>
              <Lock size={28} color={theme.accent} weight="bold" />
            </View>

            <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
              Kharcha Locked
            </Text>
            <Text style={[Type.rowSub, styles.subtitle, { color: theme.ink2 }]}>
              {enrolledChanged
                ? 'Biometric credentials changed or were cleared. Verify your device passcode to reset the lock.'
                : 'Authenticate to view your expenses.'}
            </Text>

            <PressableScale
              onPress={attemptUnlock}
              disabled={verifying}
              accessibilityRole="button"
              accessibilityLabel="Unlock"
              accessibilityState={{ disabled: verifying, busy: verifying }}
              style={[styles.primaryBtn, { backgroundColor: verifying ? theme.surface3 : theme.accent }]}
            >
              <Text style={[styles.primaryBtnText, { color: verifying ? theme.ink3 : theme.accentInk }]}>
                {verifying ? 'Unlocking…' : 'Unlock'}
              </Text>
            </PressableScale>

            {enrolledChanged && (
              <PressableScale
                onPress={handleResetLock}
                disabled={verifying}
                accessibilityRole="button"
                accessibilityLabel="Reset Lock"
                accessibilityState={{ disabled: verifying, busy: verifying }}
                style={[
                  styles.secondaryBtn,
                  { backgroundColor: verifying ? theme.surface3 : theme.surface2, borderColor: theme.hairline },
                ]}
              >
                <Text style={[styles.secondaryBtnText, { color: verifying ? theme.ink3 : theme.spendOver }]}>Reset Lock</Text>
              </PressableScale>
            )}
          </View>
        ) : !settingsHydrated ? (
          // Hydration pending (incl. the 3000ms splash-gate timeout path in
          // _layout): show a loading state, never a blank modal and never
          // controls — the saved lock stays fully in force until hydrated.
          <View style={[styles.card, { alignItems: 'center' }]}>
            <View style={[styles.iconWrap, { backgroundColor: theme.accentTint }]}>
              <Lock size={28} color={theme.accent} weight="bold" />
            </View>
            <Text style={[Type.rowSub, styles.subtitle, { color: theme.ink2 }]}>
              Loading your ledger…
            </Text>
          </View>
        ) : null}
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  overlay: {
    flex: 1,
    justifyContent: 'center',
    alignItems: 'center',
  },
  card: {
    width: '100%',
    maxWidth: 340,
    borderRadius: Radius.xl,
    borderWidth: 1,
    padding: Space[6],
    alignItems: 'center',
  },
  iconWrap: {
    width: 56,
    height: 56,
    borderRadius: Radius.pill,
    justifyContent: 'center',
    alignItems: 'center',
    marginBottom: Space[4],
  },
  title: {
    fontSize: 20,
    fontFamily: AlloFont.bold,
    letterSpacing: -0.4,
    marginBottom: Space[2],
    textAlign: 'center',
  },
  subtitle: {
    fontSize: 13,
    textAlign: 'center',
    marginBottom: Space[6],
    lineHeight: 18,
  },
  primaryBtn: {
    width: '100%',
    borderRadius: Radius.pill,
    paddingVertical: Space[3] + 2,
    alignItems: 'center',
    justifyContent: 'center',
  },
  primaryBtnText: {
    fontSize: 15,
    fontFamily: AlloFont.bold,
    lineHeight: 19,
  },
  secondaryBtn: {
    width: '100%',
    borderRadius: Radius.pill,
    borderWidth: 1,
    paddingVertical: Space[3],
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: Space[3],
  },
  secondaryBtnText: {
    fontSize: 14,
    fontFamily: AlloFont.semiBold,
  },
});
