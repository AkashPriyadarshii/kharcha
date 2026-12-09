import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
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
import * as Haptics from 'expo-haptics';
import { Gesture, GestureDetector, GestureHandlerRootView } from 'react-native-gesture-handler';
import Animated, {
  cancelAnimation,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { scheduleOnRN } from 'react-native-worklets';
import { Bell, ChatText, ShieldCheck, Wallet, X } from 'phosphor-react-native';
import { KharchaEngine } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { SPRING, TIMING } from '../theme/motion';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
}

const BUDGET_PRESETS = [
  { label: '₹10,000', paise: 1_000_000 },
  { label: '₹20,000', paise: 2_000_000 },
  { label: '₹30,000', paise: 3_000_000 },
  { label: '₹50,000', paise: 5_000_000 },
] as const;

export function OnboardingModal({ visible, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const drainSms = useKharchaStore((s) => s.drainSms);
  const monthlyLimitPaise = useKharchaStore((s) => s.monthlyLimitPaise);
  const setMonthlyLimit = useKharchaStore((s) => s.setMonthlyLimit);
  const setOnboardingDismissed = useKharchaStore((s) => s.setOnboardingDismissed);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();

  const [step, setStep] = useState<1 | 2 | 3 | 4>(1);
  const [scanning, setScanning] = useState(false);
  const [smsCount, setSmsCount] = useState<number | null>(null);
  const [smsError, setSmsError] = useState<string | null>(null);
  const [listenerActive, setListenerActive] = useState(false);
  const [listenerBound, setListenerBound] = useState(false);
  const fallbackTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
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
      setSmsCount(null);
      setSmsError(null);
    }
  }

  useEffect(() => {
    if (visible) {
      scrollRef.current?.scrollTo({ y: 0, animated: false });
    }
  }, [step, visible]);

  useEffect(() => {
    if (!visible) {
      cancelAnimation(translateY);
      if (fallbackTimerRef.current) {
        clearTimeout(fallbackTimerRef.current);
        fallbackTimerRef.current = null;
      }
      return;
    }
    if (reduced) {
      translateY.set(0);
    } else {
      translateY.set(sheetHeight.get());
      translateY.set(withSpring(0, SPRING.snap));
    }
    const boundTimers: ReturnType<typeof setTimeout>[] = [];
    const refreshBoundAndRetry = (enabled: boolean) => {
      setListenerActive(enabled);
      setListenerBound(KharchaEngine.isNotificationListenerBound());
      if (enabled && !KharchaEngine.isNotificationListenerBound()) {
        KharchaEngine.rebindNotificationListener();
        // Binding completes asynchronously; re-read after the native retry window.
        // Keep observing until bound: the native toggle fallback fires at
        // ~1500ms and the bind can land after any finite retry reads.
        boundTimers.forEach(clearTimeout);
        boundTimers.length = 0;
        const pollBound = () => {
          const boundNow = KharchaEngine.isNotificationListenerBound();
          setListenerBound(boundNow);
          if (!boundNow) {
            boundTimers.push(setTimeout(pollBound, 2500));
          }
        };
        boundTimers.push(setTimeout(pollBound, 600));
      }
    };
    const enabledOnOpen = KharchaEngine.isNotificationListenerEnabled();
    refreshBoundAndRetry(enabledOnOpen);
    const sub = AppState.addEventListener('change', (nextState) => {
      if (nextState === 'active') {
        const enabledNow = KharchaEngine.isNotificationListenerEnabled();
        setListenerActive(enabledNow);
        refreshBoundAndRetry(enabledNow);
      }
    });
    return () => {
      sub.remove();
      boundTimers.forEach(clearTimeout);
    };
  }, [visible, reduced, translateY, sheetHeight]);

  const handleDismiss = useCallback(() => {
    setOnboardingDismissed(true);
    onClose();
  }, [setOnboardingDismissed, onClose]);

  const handleClose = useCallback(() => {
    if (reduced) {
      handleDismiss();
      return;
    }
    translateY.set(
      withTiming(sheetHeight.get(), { duration: TIMING.exitMs }, (done) => {
        if (done) scheduleOnRN(handleDismiss);
      })
    );
  }, [reduced, handleDismiss, translateY, sheetHeight]);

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
        translateY.set(withSpring(0, SPRING.snap));
      }
    });

  const sheetAnimStyle = useAnimatedStyle(() => ({
    transform: [{ translateY: translateY.get() }],
  }));

  const triggerSelectionHaptic = () => {
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.selectionAsync().catch(() => {});
    }
  };

  // The delayed settings fallback must not outlive this onboarding session.
  useEffect(() => {
    return () => {
      if (fallbackTimerRef.current) {
        clearTimeout(fallbackTimerRef.current);
        fallbackTimerRef.current = null;
      }
    };
  }, []);

  const handleEnableNotifications = () => {
    triggerSelectionHaptic();
    if (listenerActive && !listenerBound) {
      KharchaEngine.rebindNotificationListener();
      setTimeout(() => setListenerBound(KharchaEngine.isNotificationListenerBound()), 600);
      setTimeout(() => setListenerBound(KharchaEngine.isNotificationListenerBound()), 1600);
      // Recovery failing must not trap the user: after the final retry read,
      // fall back to opening system settings so access can be toggled manually.
      // Tracked + deduped: repeated taps replace, dismissal/unmount cancels.
      if (fallbackTimerRef.current) {
        clearTimeout(fallbackTimerRef.current);
      }
      fallbackTimerRef.current = setTimeout(() => {
        fallbackTimerRef.current = null;
        const boundNow = KharchaEngine.isNotificationListenerBound();
        setListenerBound(boundNow);
        if (!boundNow) {
          KharchaEngine.openNotificationListenerSettings();
        }
      }, 2600);
      return;
    }
    KharchaEngine.openNotificationListenerSettings();
  };

  const handleScanSms = async () => {
    if (scanning) return;
    triggerSelectionHaptic();
    setScanning(true);
    setSmsCount(null);
    setSmsError(null);
    try {
      const count = await drainSms();
      if (count === 0 && Platform.OS === 'android') {
        // Only inbox access gates this scan's result; realtime (RECEIVE_SMS)
        // being off does not make a successful zero-row scan a failure.
        const readGranted = await PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.READ_SMS);
        if (!readGranted) {
          setSmsError(
            "SMS inbox access wasn't granted. You can still track expenses via notifications or manual entry.",
          );
          return;
        }
      }
      setSmsCount(count);
    } catch (err) {
      const msg = err instanceof Error ? err.message : '';
      if (/permission|denied|read_sms/i.test(msg)) {
        setSmsError(
          "SMS access wasn't granted. You can still track expenses via notifications or manual entry.",
        );
      } else {
        setSmsError('Could not read SMS inbox. You can retry or continue without SMS.');
      }
    } finally {
      setScanning(false);
    }
  };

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
          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Dismiss"
            style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
            onPress={handleClose}
          />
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
                      100% on-device · never uploaded · OTPs &amp; personal chats ignored
                    </Text>
                  </View>

                  <PressableScale
                    onPress={() => {
                      triggerSelectionHaptic();
                      setStep(2);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Continue"
                    style={[styles.primaryBtn, { backgroundColor: theme.accent }]}
                  >
                    <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>Continue</Text>
                  </PressableScale>

                  <PressableScale
                    onPress={() => {
                      triggerSelectionHaptic();
                      handleClose();
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Skip onboarding"
                    style={[styles.ghostBtn, { borderColor: theme.hairline }]}
                  >
                    <Text style={[styles.ghostBtnText, { color: theme.ink2 }]}>Skip</Text>
                  </PressableScale>
                </View>
              ) : step === 2 ? (
                <View style={styles.body}>
                  <View style={[styles.iconBadge, { backgroundColor: theme.accentTint }]}>
                    <ChatText size={24} color={theme.accent} weight="duotone" />
                  </View>
                  <Text
                    accessibilityRole="header"
                    style={[Type.sectionTitle, styles.title, { color: theme.ink }]}
                  >
                    Backfill Past 30 Days (SMS)
                  </Text>
                  <Text style={[styles.desc, { color: theme.ink2 }]}>
                    Prominent Disclosure: Kharcha requests SMS access (READ_SMS) to scan your
                    last 30 days of bank &amp; UPI transaction alerts locally on your device,
                    and RECEIVE_SMS so new alerts can be captured automatically as they arrive.
                  </Text>
                  <View
                    style={[
                      styles.disclosureBox,
                      { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    ]}
                  >
                    <ShieldCheck size={18} color={theme.accent} />
                    <Text style={[styles.disclosureText, { color: theme.ink2 }]}>
                      Personal messages and OTPs are ignored, and no SMS data is ever uploaded or
                      shared.
                    </Text>
                  </View>

                  {smsCount !== null ? (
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
                        Imported {smsCount} transaction{smsCount === 1 ? '' : 's'} from the last 30
                        days.
                      </Text>
                    </View>
                  ) : null}

                  {smsError ? (
                    <Text
                      accessibilityLiveRegion="polite"
                      style={[styles.errorText, { color: theme.ink2 }]}
                    >
                      {smsError}
                    </Text>
                  ) : null}

                  <PressableScale
                    onPress={handleScanSms}
                    disabled={scanning}
                    accessibilityRole="button"
                    accessibilityLabel="Allow and Scan 30d SMS"
                    accessibilityState={{ disabled: scanning, busy: scanning }}
                    style={[
                      styles.primaryBtn,
                      { backgroundColor: theme.accent, opacity: scanning ? 0.6 : 1 },
                    ]}
                  >
                    <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>
                      {scanning ? 'Scanning 30d SMS…' : 'Allow & Scan 30d SMS'}
                    </Text>
                  </PressableScale>

                  <PressableScale
                    onPress={() => {
                      triggerSelectionHaptic();
                      setStep(3);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={
                      smsError
                        ? 'Continue without SMS'
                        : smsCount !== null
                          ? 'Continue'
                          : 'Skip for now'
                    }
                    style={[styles.secondaryBtn, styles.doneBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <Text style={[styles.secondaryBtnText, { color: theme.ink }]}>
                      {smsError
                        ? 'Continue without SMS'
                        : smsCount !== null
                          ? 'Continue'
                          : 'Skip for now'}
                    </Text>
                  </PressableScale>
                </View>
              ) : step === 3 ? (
                <View style={styles.body}>
                  <View style={[styles.iconBadge, { backgroundColor: theme.accentTint }]}>
                    <Bell size={24} color={theme.accent} weight="duotone" />
                  </View>
                  <Text
                    accessibilityRole="header"
                    style={[Type.sectionTitle, styles.title, { color: theme.ink }]}
                  >
                    Live UPI Notifications
                  </Text>
                  <Text style={[styles.desc, { color: theme.ink2 }]}>
                    Kharcha listens to payment alerts from UPI and bank apps to log expenses in real
                    time.
                  </Text>

                  <View
                    style={[
                      styles.statusPill,
                      {
                        backgroundColor: listenerActive ? theme.accentTint : theme.surface1,
                        borderColor: listenerActive ? theme.accent : theme.hairline,
                      },
                    ]}
                  >
                    <Text
                      style={[
                        styles.statusText,
                        { color: listenerActive ? theme.accent : theme.ink2 },
                      ]}
                    >
                      Notification Listener:{' '}
                      {!listenerActive
                        ? 'Not enabled yet'
                        : listenerBound
                          ? 'Active'
                          : 'Reconnecting…'}
                    </Text>
                  </View>

                  <PressableScale
                    onPress={handleEnableNotifications}
                    accessibilityRole="button"
                    accessibilityLabel={
                      listenerActive && listenerBound
                        ? 'Notification Access Active'
                        : listenerActive
                          ? 'Notification Access Reconnecting'
                          : 'Enable Notification Access'
                    }
                    style={[styles.primaryBtn, { backgroundColor: theme.accent }]}
                  >
                    <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>
                      {listenerActive && listenerBound
                        ? 'Notification Access Active'
                        : listenerActive
                          ? 'Reconnecting…'
                          : 'Enable Notification Access'}
                    </Text>
                  </PressableScale>

                  <View
                    style={[
                      styles.disclosureBox,
                      { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    ]}
                  >
                    <ShieldCheck size={18} color={theme.ink3} />
                    <Text style={[styles.disclosureText, { color: theme.ink2 }]}>
                      OEM tip (MIUI, Vivo, Oppo, Samsung): allow Autostart / Unrestricted battery so
                      live alerts aren&apos;t paused in the background.
                    </Text>
                  </View>

                  <View
                    style={[
                      styles.disclosureBox,
                      { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    ]}
                  >
                    <ShieldCheck size={18} color={theme.ink3} />
                    <Text style={[styles.disclosureText, { color: theme.ink2 }]}>
                      Toggle greyed out (Android 13+, sideloaded install)? Try enabling it once,
                      then go to App info → ⋮ → Allow restricted settings, and come back here to
                      turn it on.
                    </Text>
                  </View>

                  <PressableScale
                    onPress={() => {
                      triggerSelectionHaptic();
                      setStep(4);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Continue"
                    style={[styles.secondaryBtn, styles.doneBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <Text style={[styles.secondaryBtnText, { color: theme.ink }]}>Continue</Text>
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
                    Quick Monthly Budget
                  </Text>
                  <Text style={[styles.desc, { color: theme.ink2 }]}>
                    Pick a monthly spend target to track your pace. You can change this anytime in
                    Settings.
                  </Text>

                  <View style={styles.chipGrid}>
                    {BUDGET_PRESETS.map((preset) => {
                      const active = monthlyLimitPaise === preset.paise;
                      return (
                        <PressableScale
                          key={preset.paise}
                          onPress={() => {
                            triggerSelectionHaptic();
                            setMonthlyLimit(preset.paise);
                          }}
                          accessibilityRole="button"
                          accessibilityLabel={`Set monthly budget ${preset.label}`}
                          accessibilityState={{ selected: active }}
                          containerStyle={styles.chipWrap}
                          style={[
                            styles.chip,
                            {
                              backgroundColor: active ? theme.accentTint : theme.surface1,
                              borderColor: active ? theme.accent : theme.hairline,
                            },
                          ]}
                        >
                          <Text
                            style={[
                              styles.chipText,
                              { color: active ? theme.accent : theme.ink },
                            ]}
                          >
                            {preset.label}
                          </Text>
                        </PressableScale>
                      );
                    })}
                  </View>

                  <PressableScale
                    onPress={() => {
                      triggerSelectionHaptic();
                      handleClose();
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Start Tracking"
                    style={[styles.primaryBtn, { backgroundColor: theme.accent }]}
                  >
                    <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>
                      Start Tracking
                    </Text>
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
  footerRow: {
    flexDirection: 'row',
    gap: Space[2],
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
  secondaryBtn: {
    height: 44,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  secondaryBtnText: {
    fontSize: 14,
    fontFamily: AlloFont.semiBold,
  },
  doneBtn: {
    width: '100%',
  },
  statusPill: {
    paddingHorizontal: Space[3],
    paddingVertical: Space[2],
    borderRadius: Radius.md,
    borderWidth: 1,
    alignSelf: 'flex-start',
  },
  statusText: {
    fontSize: 13,
    fontFamily: AlloFont.semiBold,
  },
  chipGrid: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: Space[2],
  },
  chipWrap: {
    width: '48%',
  },
  chip: {
    height: 46,
    borderRadius: Radius.md,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  chipText: {
    fontSize: 15,
    fontFamily: AlloFont.bold,
    lineHeight: 19,
  },
});
