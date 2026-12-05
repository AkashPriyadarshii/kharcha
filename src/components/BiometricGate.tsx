import React, { useCallback, useEffect, useRef, useState } from 'react';
import { AppState, Modal, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { Lock } from 'phosphor-react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../theme/tokens';
import { resetBiometricWithDeviceAuth, verifyBiometricUnlock } from '../utils/biometric';
import { PressableScale } from './PressableScale';

export function BiometricGate() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const biometricEnabled = useKharchaStore((s) => s.biometricEnabled);
  const settingsHydrated = useKharchaStore((s) => s.settingsHydrated);
  const setBiometricEnabled = useKharchaStore((s) => s.setBiometricEnabled);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  const [locked, setLocked] = useState(true);
  const [enrolledChanged, setEnrolledChanged] = useState(false);
  const [verifying, setVerifying] = useState(false);

  const appStateRef = useRef<string | null | undefined>(AppState.currentState);
  const verifyingRef = useRef(false);
  const didInitRef = useRef(false);

  const attemptUnlock = useCallback(async () => {
    if (verifyingRef.current) return;
    verifyingRef.current = true;
    setVerifying(true);
    try {
      const res = await verifyBiometricUnlock();
      if (res.ok) {
        setLocked(false);
        setEnrolledChanged(false);
      } else if (res.enrolledChanged) {
        setEnrolledChanged(true);
      }
    } finally {
      verifyingRef.current = false;
      setVerifying(false);
    }
  }, []);

  useEffect(() => {
    if (!settingsHydrated || didInitRef.current) return;
    didInitRef.current = true;
    if (biometricEnabled) {
      setLocked(true);
      attemptUnlock();
    } else {
      setLocked(false);
    }
  }, [settingsHydrated, biometricEnabled, attemptUnlock]);

  useEffect(() => {
    const sub = AppState.addEventListener('change', (nextState) => {
      const prevState = appStateRef.current;
      appStateRef.current = nextState;

      if (!biometricEnabled) return;

      if (nextState !== 'active') {
        if (!verifyingRef.current) {
          setLocked(true);
        }
        return;
      }

      if (prevState === 'background' || prevState === 'inactive') {
        if (!verifyingRef.current) {
          setLocked(true);
          attemptUnlock();
        }
      }
    });

    return () => {
      sub.remove();
    };
  }, [biometricEnabled, attemptUnlock]);

  const handleResetLock = async () => {
    if (verifyingRef.current) return;
    verifyingRef.current = true;
    setVerifying(true);
    try {
      const ok = await resetBiometricWithDeviceAuth();
      if (ok) {
        setBiometricEnabled(false);
        setEnrolledChanged(false);
        setLocked(false);
      }
    } finally {
      verifyingRef.current = false;
      setVerifying(false);
    }
  };

  if (!locked && settingsHydrated) {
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
              accessibilityState={{ disabled: verifying }}
              style={[styles.primaryBtn, { backgroundColor: theme.accent, opacity: verifying ? 0.7 : 1 }]}
            >
              <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>
                {verifying ? 'Unlocking…' : 'Unlock'}
              </Text>
            </PressableScale>

            {enrolledChanged && (
              <PressableScale
                onPress={handleResetLock}
                disabled={verifying}
                accessibilityRole="button"
                accessibilityLabel="Reset Lock"
                accessibilityState={{ disabled: verifying }}
                style={[
                  styles.secondaryBtn,
                  { backgroundColor: theme.surface2, borderColor: theme.hairline, opacity: verifying ? 0.7 : 1 },
                ]}
              >
                <Text style={[styles.secondaryBtnText, { color: theme.spendOver }]}>Reset Lock</Text>
              </PressableScale>
            )}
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
    fontWeight: '700',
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
    fontWeight: '700',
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
    fontWeight: '600',
  },
});
