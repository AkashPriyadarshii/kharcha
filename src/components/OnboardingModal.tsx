import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  AppState,
  KeyboardAvoidingView,
  Modal,
  PermissionsAndroid,
  Platform,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useFocusEffect } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { Gesture, GestureDetector, GestureHandlerRootView } from 'react-native-gesture-handler';
import Animated, {
  cancelAnimation,
  Extrapolation,
  interpolate,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { scheduleOnRN } from 'react-native-worklets';
import { Bell } from 'phosphor-react-native/src/icons/Bell';
import { ChatText } from 'phosphor-react-native/src/icons/ChatText';
import { CheckCircle } from 'phosphor-react-native/src/icons/CheckCircle';
import { ShieldCheck } from 'phosphor-react-native/src/icons/ShieldCheck';
import { Wallet } from 'phosphor-react-native/src/icons/Wallet';
import { Warning } from 'phosphor-react-native/src/icons/Warning';
import { X } from 'phosphor-react-native/src/icons/X';
import { KharchaEngine, type CaptureHealth, type ScanRecord } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { SPRING, SPRING_DURATION, TIMING } from '../theme/motion';
import { AlloFont, Palette, Radius, Space, Type, type ThemeTokens } from '../theme/tokens';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
}

const RUNNING_WINDOW_MS = 10 * 60_000;

function PermissionRow({
  theme,
  label,
  status,
  tone,
  children,
}: {
  theme: ThemeTokens;
  label: string;
  status: string;
  tone: 'ok' | 'warn' | 'unknown';
  children?: React.ReactNode;
}) {
  const color = tone === 'ok' ? theme.accent : tone === 'warn' ? theme.warn : theme.ink3;
  return (
    <View style={styles.permRow}>
      <View style={styles.permRowMain}>
        <Text style={[Type.rowSub, styles.permLabel, { color: theme.ink2 }]}>{label}</Text>
        {tone === 'ok' ? (
          <CheckCircle size={16} color={color} weight="fill" />
        ) : (
          <Warning size={16} color={color} weight="bold" />
        )}
        <Text style={[Type.rowTitle, { color }]}>{status}</Text>
      </View>
      {children}
    </View>
  );
}

export function OnboardingModal({ visible, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const drainSms = useKharchaStore((s) => s.drainSms);
  const setOnboardingDismissed = useKharchaStore((s) => s.setOnboardingDismissed);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();

  const [step, setStep] = useState<1 | 2 | 3 | 4>(1);
  const [scanning, setScanning] = useState(false);
  const [scanProgressExamined, setScanProgressExamined] = useState(0);
  const [scanSummary, setScanSummary] = useState<string | null>(null);
  const [scanError, setScanError] = useState<string | null>(null);
  const [health, setHealth] = useState<CaptureHealth | null>(null);
  const [smsReadGranted, setSmsReadGranted] = useState<boolean | null>(null);
  const [smsReceiveGranted, setSmsReceiveGranted] = useState<boolean | null>(null);
  const [latestRecord, setLatestRecord] = useState<ScanRecord | null>(null);
  const [recordNowMs, setRecordNowMs] = useState(() => Date.now());
  const scrollRef = useRef<React.ComponentRef<typeof ScrollView>>(null);
  const translateY = useSharedValue(0);
  const sheetHeight = useSharedValue(400);

  // Render adjustment: reset the flow on the rising edge of `visible`.
  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setStep(1);
      setScanning(false);
      setScanSummary(null);
      setScanError(null);
      setHealth(null);
      setSmsReadGranted(null);
      setSmsReceiveGranted(null);
      setLatestRecord(null);
    }
  }

  useEffect(() => {
    if (!scanning) return;
    const subscription = KharchaEngine.addSmsScanProgressListener((event) => {
      setScanProgressExamined(event.examined);
    });
    return () => subscription.remove();
  }, [scanning]);

  useEffect(() => {
    if (visible) {
      scrollRef.current?.scrollTo({ y: 0, animated: false });
    }
  }, [step, visible]);

  useEffect(() => {
    if (!visible) {
      cancelAnimation(translateY);
      return;
    }
    if (reduced) {
      translateY.set(0);
    } else {
      translateY.set(sheetHeight.get());
      translateY.set(withSpring(0, SPRING.snap));
    }
  }, [visible, reduced, translateY, sheetHeight]);

  const refreshHealth = useCallback(async () => {
    try {
      setHealth(await KharchaEngine.getCaptureHealth());
    } catch {
      setHealth(null);
    }
  }, []);

  const refreshLatestRecord = useCallback(async () => {
    try {
      const record = await KharchaEngine.getLatestScanRecord();
      setLatestRecord(record);
      setRecordNowMs(Date.now());
      return record;
    } catch {
      setLatestRecord(null);
      setRecordNowMs(Date.now());
      return null;
    }
  }, []);

  const refreshSmsPermissions = useCallback(async () => {
    if (Platform.OS !== 'android') {
      setSmsReadGranted(null);
      setSmsReceiveGranted(null);
      return;
    }
    try {
      const [readGranted, receiveGranted] = await Promise.all([
        PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.READ_SMS),
        PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.RECEIVE_SMS),
      ]);
      setSmsReadGranted(readGranted);
      setSmsReceiveGranted(receiveGranted);
    } catch {
      setSmsReadGranted(null);
      setSmsReceiveGranted(null);
    }
  }, []);

  // Live bridge reads on open/focus and whenever the app returns to the
  // foreground (e.g. after toggling access in OS settings) — permission
  // state is never cached across a trip away from the app. Mirrors the
  // SMS check-up screen's focus-refetch pattern.
  useFocusEffect(
    useCallback(() => {
      if (!visible) return;
      void refreshHealth();
      void refreshLatestRecord();
      void refreshSmsPermissions();
      const sub = AppState.addEventListener('change', (nextState) => {
        if (nextState === 'active') {
          void refreshHealth();
          void refreshLatestRecord();
          void refreshSmsPermissions();
        }
      });
      return () => {
        sub.remove();
      };
    }, [visible, refreshHealth, refreshLatestRecord, refreshSmsPermissions])
  );

  // Re-read on entering the checklist / scan steps so a stale running record
  // left by an interrupted scan shows its gate state instead of a fresh scan.
  useFocusEffect(
    useCallback(() => {
      if (!visible || (step !== 2 && step !== 3)) return;
      void refreshHealth();
      void refreshLatestRecord();
      void refreshSmsPermissions();
    }, [visible, step, refreshHealth, refreshLatestRecord, refreshSmsPermissions])
  );

  // Accidental dismiss (X, backdrop, swipe, system back) must not
  // permanently retire onboarding: the host marks dismissed=true on any
  // close, so undo that here — only an explicit Skip/Finish (below)
  // sets it for good.
  const handleDismiss = useCallback(() => {
    onClose();
    setOnboardingDismissed(false);
  }, [setOnboardingDismissed, onClose]);

  const handleExplicitDismiss = useCallback(() => {
    setOnboardingDismissed(true);
    onClose();
  }, [setOnboardingDismissed, onClose]);

  const closeWithAnimation = useCallback(
    (after: () => void) => {
      if (reduced) {
        after();
        return;
      }
      translateY.set(
        withTiming(sheetHeight.get(), { duration: TIMING.exitMs }, (done) => {
          if (done) scheduleOnRN(after);
        })
      );
    },
    [reduced, translateY, sheetHeight]
  );

  const handleClose = useCallback(() => {
    closeWithAnimation(handleDismiss);
  }, [closeWithAnimation, handleDismiss]);

  const handleFinish = useCallback(() => {
    closeWithAnimation(handleExplicitDismiss);
  }, [closeWithAnimation, handleExplicitDismiss]);

  const panGesture = Gesture.Pan()
    .onStart(() => {
      cancelAnimation(translateY);
    })
    .onUpdate((e) => {
      translateY.set(Math.max(0, e.translationY));
    })
    .onEnd((e) => {
      if (e.translationY > 90 || e.velocityY > 600) {
        if (reduced) {
          translateY.set(sheetHeight.get());
          scheduleOnRN(handleDismiss);
        } else {
          translateY.set(
            withTiming(sheetHeight.get(), { duration: TIMING.exitMs }, (done) => {
              if (done) scheduleOnRN(handleDismiss);
            })
          );
        }
      } else if (reduced) {
        translateY.set(0);
      } else {
        translateY.set(
          withSpring(0, {
            ...SPRING_DURATION.sheet,
            velocity: Math.max(-2000, Math.min(2000, e.velocityY)),
          }),
        );
      }
    });

  const sheetAnimStyle = useAnimatedStyle(() => ({
    transform: [{ translateY: translateY.get() }],
  }));
  // Backdrop drag-coupling: fades as the sheet drags down (reduced: static).
  const backdropAnimStyle = useAnimatedStyle(() => ({
    opacity: reduced
      ? 1
      : interpolate(translateY.get(), [0, sheetHeight.get()], [1, 0.35], Extrapolation.CLAMP),
  }));

  const triggerSelectionHaptic = () => {
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.selectionAsync().catch(() => {});
    }
  };

  const goToStep = (next: 1 | 2 | 3 | 4) => {
    triggerSelectionHaptic();
    setStep(next);
  };

  const handleAllowSmsPermissions = async () => {
    if (Platform.OS !== 'android') return;
    triggerSelectionHaptic();
    try {
      await PermissionsAndroid.requestMultiple([PermissionsAndroid.PERMISSIONS.READ_SMS, PermissionsAndroid.PERMISSIONS.RECEIVE_SMS]);
    } catch {
      // Fall through to the status re-read below so the rows stay honest.
    }
    await refreshSmsPermissions();
  };

  const runningFresh =
    latestRecord !== null &&
    latestRecord.status === 'running' &&
    recordNowMs - latestRecord.startedMs < RUNNING_WINDOW_MS;
  const scanDisabled = scanning || runningFresh;

  const handleScan = async () => {
    if (scanning || runningFresh) return;
    triggerSelectionHaptic();
    setScanning(true);
    setScanProgressExamined(0);
    setScanError(null);
    const scanStartedAt = Date.now();
    try {
      await drainSms();
      const record = await KharchaEngine.getLatestScanRecord().catch(() => null);
      setLatestRecord(record);
      setRecordNowMs(Date.now());
      // Only a record this scan actually started counts as finished. A
      // skipped drain (gated/denied/unavailable) leaves an older record
      // (or none), which must not be presented as this scan's result.
      const ranThisScan =
        record !== null &&
        record.startedMs >= scanStartedAt &&
        record.status !== 'running' &&
        record.status !== 'failed';
      if (ranThisScan && record) {
        let summary = `Found ${record.saved} new transaction${record.saved === 1 ? '' : 's'} (${record.examined} messages checked)`;
        if (Platform.OS === 'android') {
          try {
            const readGranted = await PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.READ_SMS);
            const receiveGranted = await PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.RECEIVE_SMS);
            if (readGranted && !receiveGranted) {
              summary += ' Live capture is off — allow the Messages permission for automatic capture.';
            }
          } catch {
            // Permission re-read failure must not turn a finished scan into an error.
          }
        }
        setScanSummary(summary);
      } else {
        setScanSummary(null);
        setScanError('Scan did not run. You can retry or continue without scanning.');
      }
    } catch {
      setScanSummary(null);
      setScanError('Could not scan recent messages. You can retry or continue without scanning.');
    } finally {
      setScanning(false);
    }
  };

  const listenerOn = health?.listenerRunning === true;
  const batteryUnrestricted = health?.batteryExempt === true;

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType="none"
      onRequestClose={handleClose}
    >
      <GestureHandlerRootView style={styles.flex}>
        <KeyboardAvoidingView
          behavior={Platform.OS === 'ios' ? 'padding' : 'height'}
          style={styles.backdropWrap}
        >
          <Animated.View style={[styles.backdrop, { backgroundColor: theme.backdrop }, backdropAnimStyle]}>
            <Pressable
              style={styles.backdrop}
            accessibilityRole="button"
            accessibilityLabel="Dismiss"
            onPress={handleClose}
            
            />
          </Animated.View>
          <Animated.View
            accessibilityViewIsModal
            onLayout={(e) => {
              sheetHeight.set(e.nativeEvent.layout.height);
            }}
            style={[
              styles.sheet,
              {
                backgroundColor: theme.surface2,
                borderColor: theme.hairlineStrong,
                borderTopColor: theme.specularTop,
                paddingBottom: Math.max(insets.bottom, 16) + Space[4],
              },
              sheetAnimStyle,
            ]}
          >
            <GestureDetector gesture={panGesture}>
              <View>
                <View style={[styles.grabber, { backgroundColor: theme.hairlineStrong }]} />
                <View style={styles.header}>
                  <View style={styles.stepMeta}>
                    <Text style={[styles.stepPill, { color: theme.ink3 }]}>Step {step} of 4</Text>
                    <View style={styles.dotsRow} accessibilityElementsHidden>
                      {([1, 2, 3, 4] as const).map((dot) => (
                        <View
                          key={dot}
                          style={[
                            styles.dot,
                            {
                              backgroundColor:
                                dot === step ? theme.accent : theme.hairlineStrong,
                              width: dot === step ? 16 : 6,
                            },
                          ]}
                        />
                      ))}
                    </View>
                  </View>
                  <PressableScale
                    onPress={handleClose}
                    hitSlop={8}
                    accessibilityLabel="Close onboarding"
                    accessibilityRole="button"
                    style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <X size={18} color={theme.ink2} />
                  </PressableScale>
                </View>
              </View>
            </GestureDetector>

            <ScrollView ref={scrollRef} overScrollMode="never"
              keyboardShouldPersistTaps="handled"
              bounces={false}
              showsVerticalScrollIndicator={false}
            >
              {step === 1 ? (
                <View style={styles.body}>
                  <View style={[styles.iconBadge, { backgroundColor: theme.accentTint }]}>
                    <ShieldCheck size={24} color={theme.accent} weight="duotone" />
                  </View>
                  <Text
                    accessibilityRole="header"
                    style={[Type.sectionTitle, styles.title, { color: theme.ink }]}
                  >
                    Welcome to Kharcha
                  </Text>
                  <Text style={[styles.desc, { color: theme.ink2 }]}>
                    Track UPI, card, and bank spends automatically without manual spreadsheets.
                  </Text>
                  <View
                    style={[
                      styles.disclosureBox,
                      { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    ]}
                  >
                    <ShieldCheck size={18} color={theme.accent} />
                    <Text style={[styles.disclosureText, { color: theme.ink2 }]}>
                      Messages are read on this device only. Unrecognised ones wait in your inbox —
                      nothing is uploaded.
                    </Text>
                  </View>

                  <PressableScale
                    onPress={() => goToStep(2)}
                    accessibilityRole="button"
                    accessibilityLabel="Continue"
                    style={[styles.primaryBtn, { backgroundColor: theme.accent }]}
                  >
                    <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>Continue</Text>
                  </PressableScale>

                  <PressableScale
                    onPress={() => {
                      triggerSelectionHaptic();
                      handleFinish();
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Skip onboarding setup"
                    style={[styles.ghostBtn, { borderColor: theme.hairline }]}
                  >
                    <Text style={[styles.ghostBtnText, { color: theme.ink2 }]}>Skip setup</Text>
                  </PressableScale>
                </View>
              ) : step === 2 ? (
                <View style={styles.body}>
                  <View style={[styles.iconBadge, { backgroundColor: theme.accentTint }]}>
                    <Bell size={24} color={theme.accent} weight="duotone" />
                  </View>
                  <Text
                    accessibilityRole="header"
                    style={[Type.sectionTitle, styles.title, { color: theme.ink }]}
                  >
                    Check capture access
                  </Text>
                  <Text style={[styles.desc, { color: theme.ink2 }]}>
                    Live alerts are captured on this device. Check these settings so new spends
                    are not missed.
                  </Text>
                  {Platform.OS === 'android' ? (
                    <Text style={[styles.desc, { color: theme.ink2 }]}>
                      Kharcha reads bank and UPI transaction messages on this device to build your ledger. Nothing is uploaded. Personal messages and OTPs are ignored.
                    </Text>
                  ) : null}

                  <View
                    style={[styles.permCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
                  >
                    <PermissionRow
                      theme={theme}
                      label="Notification access"
                      status={health === null ? 'Unavailable' : listenerOn ? 'On' : 'Off'}
                      tone={health === null ? 'unknown' : listenerOn ? 'ok' : 'warn'}
                    >
                      {health !== null && !listenerOn ? (
                        <>
                          <Text style={[styles.guidanceText, { color: theme.ink2 }]}>
                            Toggle greyed out? App info → menu → &quot;Allow restricted settings&quot;, then come back here.
                          </Text>
                          <PressableScale
                            onPress={() => {
                              triggerSelectionHaptic();
                              KharchaEngine.openNotificationListenerSettings();
                            }}
                            accessibilityRole="button"
                            accessibilityLabel="Open notification access settings"
                            hitSlop={8}
                            style={[styles.openSettingsBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline }]}
                          >
                            <Text style={[styles.openSettingsText, { color: theme.ink }]}>Open settings</Text>
                          </PressableScale>
                        </>
                      ) : null}
                    </PermissionRow>
                    {Platform.OS === 'android' ? (
                      <>
                    <PermissionRow
                      theme={theme}
                      label="Read messages"
                      status={smsReadGranted === null ? 'Unavailable' : smsReadGranted ? 'On' : 'Off'}
                      tone={smsReadGranted === null ? 'unknown' : smsReadGranted ? 'ok' : 'warn'}
                    >
                      {Platform.OS === 'android' && smsReadGranted === false ? (
                        <PressableScale
                          onPress={() => {
                            void handleAllowSmsPermissions();
                          }}
                          accessibilityRole="button"
                          accessibilityLabel="Allow messages permission"
                          hitSlop={8}
                          style={[styles.openSettingsBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline }]}
                        >
                          <Text style={[styles.openSettingsText, { color: theme.ink }]}>Allow</Text>
                        </PressableScale>
                      ) : null}
                    </PermissionRow>
                    <PermissionRow
                      theme={theme}
                      label="Live messages"
                      status={smsReceiveGranted === null ? 'Unavailable' : smsReceiveGranted ? 'On' : 'Off'}
                      tone={smsReceiveGranted === null ? 'unknown' : smsReceiveGranted ? 'ok' : 'warn'}
                    >
                      {Platform.OS === 'android' && smsReceiveGranted === false ? (
                        <PressableScale
                          onPress={() => {
                            void handleAllowSmsPermissions();
                          }}
                          accessibilityRole="button"
                          accessibilityLabel="Allow live messages permission"
                          hitSlop={8}
                          style={[styles.openSettingsBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline }]}
                        >
                          <Text style={[styles.openSettingsText, { color: theme.ink }]}>Allow</Text>
                        </PressableScale>
                      ) : null}
                    </PermissionRow>
                      </>
                    ) : null}
                    <PermissionRow
                      theme={theme}
                      label="Battery"
                      status={health === null ? 'Unavailable' : batteryUnrestricted ? 'Unrestricted' : 'Restricted'}
                      tone={health === null ? 'unknown' : batteryUnrestricted ? 'ok' : 'warn'}
                    >
                      {health !== null && !batteryUnrestricted ? (
                        <>
                          <Text style={[styles.guidanceText, { color: theme.ink2 }]}>
                            Then set Battery to Unrestricted. On Xiaomi, Oppo, Vivo or Realme, also enable Autostart.
                          </Text>
                          <PressableScale
                            onPress={() => {
                              triggerSelectionHaptic();
                              KharchaEngine.openBatteryOptimizationSettings();
                            }}
                            accessibilityRole="button"
                            accessibilityLabel="Open battery settings"
                            hitSlop={8}
                            style={[styles.openSettingsBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline }]}
                          >
                            <Text style={[styles.openSettingsText, { color: theme.ink }]}>Open battery settings</Text>
                          </PressableScale>
                        </>
                      ) : null}
                    </PermissionRow>
                  </View>

                  <Text style={[styles.desc, { color: theme.ink2 }]}>
                    {health !== null && !listenerOn
                      ? "Notification access is off: new alerts won't be captured as they arrive. You can scan anyway; some messages may be missed."
                      : 'You can scan anyway; some messages may be missed.'}
                  </Text>

                  <PressableScale
                    onPress={() => goToStep(3)}
                    accessibilityRole="button"
                    accessibilityLabel="Continue to scan"
                    style={[styles.primaryBtn, { backgroundColor: theme.accent }]}
                  >
                    <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>Continue</Text>
                  </PressableScale>

                  <PressableScale
                    onPress={() => goToStep(1)}
                    accessibilityRole="button"
                    accessibilityLabel="Back to welcome"
                    style={[styles.ghostBtn, { borderColor: theme.hairline }]}
                  >
                    <Text style={[styles.ghostBtnText, { color: theme.ink2 }]}>Back</Text>
                  </PressableScale>
                </View>
              ) : step === 3 ? (
                <View style={styles.body}>
                  <View style={[styles.iconBadge, { backgroundColor: theme.accentTint }]}>
                    <ChatText size={24} color={theme.accent} weight="duotone" />
                  </View>
                  <Text
                    accessibilityRole="header"
                    style={[Type.sectionTitle, styles.title, { color: theme.ink }]}
                  >
                    Scan recent messages
                  </Text>
                  <Text style={[styles.desc, { color: theme.ink2 }]}>
                    Read recent bank and UPI messages on this device and pull out transactions.
                  </Text>

                  {scanSummary !== null ? (
                    <View
                      style={[
                        styles.resultBox,
                        { backgroundColor: theme.accentTint, borderColor: theme.accent },
                      ]}
                    >
                      <Text
                        accessibilityLiveRegion="polite"
                        style={[styles.resultText, { color: theme.accent }]}
                      >
                        {scanSummary}
                      </Text>
                    </View>
                  ) : null}

                  {scanning ? (
                    <>
                      <View
                        accessible
                        accessibilityLabel="Reading messages on your device"
                        style={styles.scanningRow}
                      >
                        <ActivityIndicator size="small" color={theme.accent} />
                        <Text style={[styles.desc, { color: theme.ink2 }]}>
                          Reading messages on your device…
                        </Text>
                      </View>
                      <Text style={[styles.desc, { color: theme.ink3 }]}>
                        This can take a few seconds on a large inbox.
                      </Text>
                      {scanProgressExamined > 0 ? (
                        <Text style={[Type.meta, { color: theme.ink3 }]}>{`Checked ${scanProgressExamined} messages…`}</Text>
                      ) : null}
                      <PressableScale
                        onPress={() => KharchaEngine.cancelSmsScan()}
                        accessibilityRole="button"
                        accessibilityLabel="Cancel SMS scan"
                        hitSlop={6}
                        style={[styles.ghostBtn, { borderColor: theme.hairline }]}
                      >
                        <Text style={[styles.ghostBtnText, { color: theme.ink2 }]}>Cancel scan</Text>
                      </PressableScale>
                    </>
                  ) : null}

                  {scanError ? (
                    <Text
                      accessibilityLiveRegion="polite"
                      style={[styles.errorText, { color: theme.ink2 }]}
                    >
                      {scanError}
                    </Text>
                  ) : null}

                  {scanSummary !== null ? (
                    <PressableScale
                      onPress={() => goToStep(4)}
                      accessibilityRole="button"
                      accessibilityLabel="Continue"
                      style={[styles.primaryBtn, { backgroundColor: theme.accent }]}
                    >
                      <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>Continue</Text>
                    </PressableScale>
                  ) : (
                    <>
                      <PressableScale
                        onPress={() => void handleScan()}
                        disabled={scanDisabled}
                        accessibilityRole="button"
                        accessibilityLabel={
                          runningFresh ? 'Scan already in progress' : scanning ? 'Scanning' : 'Scan recent messages'
                        }
                        accessibilityState={{ disabled: scanDisabled, busy: scanning }}
                        style={[
                          styles.primaryBtn,
                          { backgroundColor: scanDisabled ? theme.surface3 : theme.accent },
                        ]}
                      >
                        <Text style={[styles.primaryBtnText, { color: scanDisabled ? theme.ink3 : theme.accentInk }]}>
                          {runningFresh
                            ? 'Scan already in progress…'
                            : scanning
                              ? 'Scanning…'
                              : 'Scan recent messages'}
                        </Text>
                      </PressableScale>

                      {runningFresh ? (
                        <PressableScale
                          onPress={() => goToStep(4)}
                          accessibilityRole="button"
                          accessibilityLabel="Continue without waiting for scan"
                          style={[styles.ghostBtn, { borderColor: theme.hairline }]}
                        >
                          <Text style={[styles.ghostBtnText, { color: theme.ink2 }]}>Continue</Text>
                        </PressableScale>
                      ) : scanning ? null : (
                        <PressableScale
                          onPress={() => goToStep(4)}
                          accessibilityRole="button"
                          accessibilityLabel="Skip scan for now"
                          style={[styles.ghostBtn, { borderColor: theme.hairline }]}
                        >
                          <Text style={[styles.ghostBtnText, { color: theme.ink2 }]}>Skip for now</Text>
                        </PressableScale>
                      )}
                    </>
                  )}

                  <PressableScale
                    onPress={() => goToStep(2)}
                    disabled={scanning}
                    accessibilityRole="button"
                    accessibilityLabel="Back to capture access"
                    accessibilityState={{ disabled: scanning }}
                    style={[styles.ghostBtn, { borderColor: theme.hairline, backgroundColor: scanning ? theme.surface3 : 'transparent' }]}
                  >
                    <Text style={[styles.ghostBtnText, { color: scanning ? theme.ink3 : theme.ink2 }]}>Back</Text>
                  </PressableScale>
                </View>
              ) : (
                <View style={styles.body}>
                  <View style={[styles.iconBadge, { backgroundColor: theme.accentTint }]}>
                    <Wallet size={24} color={theme.accent} weight="duotone" />
                  </View>
                  <Text
                    accessibilityRole="header"
                    style={[Type.sectionTitle, styles.title, { color: theme.ink }]}
                  >
                    Ready to go
                  </Text>

                  {scanSummary !== null ? (
                    <View
                      style={[
                        styles.resultBox,
                        { backgroundColor: theme.accentTint, borderColor: theme.accent },
                      ]}
                    >
                      <Text
                        accessibilityLiveRegion="polite"
                        style={[styles.resultText, { color: theme.accent }]}
                      >
                        {scanSummary}
                      </Text>
                    </View>
                  ) : (
                    <View
                      style={[
                        styles.disclosureBox,
                        { backgroundColor: theme.surface1, borderColor: theme.hairline },
                      ]}
                    >
                      <ShieldCheck size={18} color={theme.accent} />
                      <Text style={[styles.disclosureText, { color: theme.ink2 }]}>
                        No scan run yet. You can scan recent messages anytime from the SMS check-up
                        in Settings.
                      </Text>
                    </View>
                  )}

                  <PressableScale
                    onPress={() => {
                      triggerSelectionHaptic();
                      handleFinish();
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Start using Kharcha"
                    style={[styles.primaryBtn, { backgroundColor: theme.accent }]}
                  >
                    <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>
                      Start using Kharcha
                    </Text>
                  </PressableScale>

                  <PressableScale
                    onPress={() => goToStep(3)}
                    accessibilityRole="button"
                    accessibilityLabel="Back to scan"
                    style={[styles.ghostBtn, { borderColor: theme.hairline }]}
                  >
                    <Text style={[styles.ghostBtnText, { color: theme.ink2 }]}>Back</Text>
                  </PressableScale>
                </View>
              )}
            </ScrollView>
          </Animated.View>
        </KeyboardAvoidingView>
      </GestureHandlerRootView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  backdropWrap: {
    flex: 1,
    justifyContent: 'flex-end',
  },
  backdrop: {
    ...StyleSheet.absoluteFill,
  },
  sheet: {
    maxHeight: '90%',
    borderTopLeftRadius: Radius.xl,
    borderTopRightRadius: Radius.xl,
    borderWidth: 1,
    borderBottomWidth: 0,
    paddingHorizontal: Space[5],
    paddingTop: 10,
  },
  grabber: {
    alignSelf: 'center',
    width: 36,
    height: 4,
    borderRadius: 2,
    marginBottom: 14,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: Space[3],
  },
  stepMeta: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[2],
  },
  dotsRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
  },
  dot: {
    height: 6,
    borderRadius: 3,
  },
  stepPill: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
    letterSpacing: 0.4,
    textTransform: 'uppercase',
  },
  closeBtn: {
    width: 40,
    height: 40,
    borderRadius: 20,
    alignItems: 'center',
    justifyContent: 'center',
  },
  body: {
    gap: Space[3],
  },
  iconBadge: {
    width: 48,
    height: 48,
    borderRadius: Radius.lg,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: {
    fontSize: 20,
    fontFamily: AlloFont.bold,
  },
  desc: {
    fontSize: 14,
    lineHeight: 20,
  },
  disclosureBox: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    gap: Space[2],
    padding: Space[3],
    borderRadius: Radius.md,
    borderWidth: 1,
  },
  disclosureText: {
    flex: 1,
    fontSize: 13,
    lineHeight: 18,
  },
  resultBox: {
    padding: Space[3],
    borderRadius: Radius.md,
    borderWidth: 1,
  },
  resultText: {
    fontSize: 13,
    fontFamily: AlloFont.semiBold,
  },
  errorText: {
    fontSize: 13,
    fontFamily: AlloFont.medium,
  },
  primaryBtn: {
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  primaryBtnText: {
    fontSize: 15,
    fontFamily: AlloFont.bold,
    lineHeight: 19,
  },
  ghostBtn: {
    height: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  ghostBtnText: {
    fontSize: 14,
    fontFamily: AlloFont.semiBold,
  },
  permCard: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    gap: Space[3],
  },
  permRow: {
    gap: Space[2],
  },
  permRowMain: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[2],
  },
  permLabel: {
    width: 132,
  },
  openSettingsBtn: {
    alignSelf: 'flex-start',
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[3],
    paddingVertical: Space[2],
    marginLeft: 132 + Space[2],
  },
  openSettingsText: {
    fontSize: 13,
    fontFamily: AlloFont.semiBold,
  },
  guidanceText: {
    fontSize: 13,
    lineHeight: 18,
    marginLeft: 132 + Space[2],
  },
  scanningRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[2],
  },
});
