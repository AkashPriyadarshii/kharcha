import React, { useCallback, useEffect, useState } from 'react';
import {
  KeyboardAvoidingView,
  Modal,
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
  runOnJS,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { Bell, ChatText, ShieldCheck, X } from 'phosphor-react-native';
import { KharchaEngine } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../theme/tokens';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
}

export function OnboardingModal({ visible, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const drainSms = useKharchaStore((s) => s.drainSms);
  const setOnboardingDismissed = useKharchaStore((s) => s.setOnboardingDismissed);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();

  const [step, setStep] = useState<1 | 2>(1);
  const [scanning, setScanning] = useState(false);
  const [smsCount, setSmsCount] = useState<number | null>(null);
  const [smsError, setSmsError] = useState<string | null>(null);
  const translateY = useSharedValue(0);

  useEffect(() => {
    if (visible) {
      translateY.value = 0;
      setStep(1);
      setScanning(false);
      setSmsCount(null);
      setSmsError(null);
    }
  }, [visible, translateY]);

  const handleDismiss = useCallback(() => {
    setOnboardingDismissed(true);
    onClose();
  }, [setOnboardingDismissed, onClose]);

  const panGesture = Gesture.Pan()
    .onStart(() => {
      cancelAnimation(translateY);
    })
    .onUpdate((e) => {
      translateY.value = Math.max(0, e.translationY);
    })
    .onEnd((e) => {
      if (e.translationY > 90 || e.velocityY > 600) {
        if (reduced) {
          translateY.value = 400;
          runOnJS(handleDismiss)();
        } else {
          translateY.value = withTiming(400, { duration: 160 }, (done) => {
            if (done) runOnJS(handleDismiss)();
          });
        }
      } else if (reduced) {
        translateY.value = 0;
      } else {
        translateY.value = withSpring(0, { damping: 20, stiffness: 260 });
      }
    });

  const sheetAnimStyle = useAnimatedStyle(() => ({
    transform: [{ translateY: translateY.value }],
  }));

  const handleEnableNotifications = () => {
    Haptics.selectionAsync();
    KharchaEngine.openNotificationListenerSettings();
  };

  const handleScanSms = async () => {
    if (scanning) return;
    Haptics.selectionAsync();
    setScanning(true);
    setSmsError(null);
    try {
      const count = await drainSms();
      setSmsCount(count);
    } catch {
      setSmsError('Could not read SMS inbox. You can retry or skip.');
    } finally {
      setScanning(false);
    }
  };

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType={reduced ? 'none' : 'slide'}
      onRequestClose={handleDismiss}
    >
      <GestureHandlerRootView style={styles.flex}>
        <KeyboardAvoidingView
          behavior={Platform.OS === 'ios' ? 'padding' : undefined}
          style={styles.backdropWrap}
        >
          <Pressable
            style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
            onPress={handleDismiss}
          />
          <Animated.View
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
                  <Text style={[styles.stepPill, { color: theme.ink3 }]}>Step {step} of 2</Text>
                  <PressableScale
                    onPress={handleDismiss}
                    accessibilityLabel="Close onboarding"
                    accessibilityRole="button"
                    style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <X size={18} color={theme.ink2} />
                  </PressableScale>
                </View>
              </View>
            </GestureDetector>

            <ScrollView
              keyboardShouldPersistTaps="handled"
              bounces={false}
              showsVerticalScrollIndicator={false}
            >
              {step === 1 ? (
                <View style={styles.body}>
                  <View style={[styles.iconBadge, { backgroundColor: theme.accentTint }]}>
                    <Bell size={24} color={theme.accent} weight="duotone" />
                  </View>
                  <Text accessibilityRole="header" style={[Type.sectionTitle, styles.title, { color: theme.ink }]}>
                    Auto-Capture UPI Notifications
                  </Text>
                  <Text style={[styles.desc, { color: theme.ink2 }]}>
                    Kharcha reads payment alerts from UPI and bank apps to log expenses automatically.
                  </Text>
                  <View
                    style={[
                      styles.disclosureBox,
                      { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    ]}
                  >
                    <ShieldCheck size={18} color={theme.accent} />
                    <Text style={[styles.disclosureText, { color: theme.ink2 }]}>
                      100% on-device processing. Your notifications are never uploaded, and Kharcha
                      never sees bank passwords or UPI PINs.
                    </Text>
                  </View>

                  <PressableScale
                    onPress={handleEnableNotifications}
                    accessibilityRole="button"
                    accessibilityLabel="Enable Notification Access"
                    style={[styles.primaryBtn, { backgroundColor: theme.accent }]}
                  >
                    <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>
                      Enable Notification Access
                    </Text>
                  </PressableScale>

                  <View style={styles.footerRow}>
                    <PressableScale
                      onPress={handleDismiss}
                      accessibilityRole="button"
                      accessibilityLabel="Skip onboarding"
                      containerStyle={styles.flex}
                      style={[styles.ghostBtn, { borderColor: theme.hairline }]}
                    >
                      <Text style={[styles.ghostBtnText, { color: theme.ink2 }]}>Skip</Text>
                    </PressableScale>
                    <PressableScale
                      onPress={() => {
                        Haptics.selectionAsync();
                        setStep(2);
                      }}
                      accessibilityRole="button"
                      accessibilityLabel="Next step"
                      containerStyle={styles.flex}
                      style={[styles.secondaryBtn, { backgroundColor: theme.surface3 }]}
                    >
                      <Text style={[styles.secondaryBtnText, { color: theme.ink }]}>Next</Text>
                    </PressableScale>
                  </View>
                </View>
              ) : (
                <View style={styles.body}>
                  <View style={[styles.iconBadge, { backgroundColor: theme.accentTint }]}>
                    <ChatText size={24} color={theme.accent} weight="duotone" />
                  </View>
                  <Text accessibilityRole="header" style={[Type.sectionTitle, styles.title, { color: theme.ink }]}>
                    Backfill Past 30 Days (SMS)
                  </Text>
                  <Text style={[styles.desc, { color: theme.ink2 }]}>
                    Prominent Disclosure: Kharcha requests READ_SMS permission solely to scan your
                    last 30 days of bank &amp; UPI transaction alerts locally on your device.
                  </Text>
                  <View
                    style={[
                      styles.disclosureBox,
                      { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    ]}
                  >
                    <ShieldCheck size={18} color={theme.accent} />
                    <Text style={[styles.disclosureText, { color: theme.ink2 }]}>
                      Personal messages are ignored and no SMS data ever leaves your phone.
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
                        Imported {smsCount} transaction{smsCount === 1 ? '' : 's'} from the last 30 days.
                      </Text>
                    </View>
                  ) : null}

                  {smsError ? (
                    <Text
                      accessibilityLiveRegion="polite"
                      style={[styles.errorText, { color: theme.spendOver }]}
                    >
                      {smsError}
                    </Text>
                  ) : null}

                  <PressableScale
                    onPress={handleScanSms}
                    disabled={scanning}
                    accessibilityRole="button"
                    accessibilityLabel="Allow and Scan 30d SMS"
                    accessibilityState={{ disabled: scanning }}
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
                      Haptics.selectionAsync();
                      handleDismiss();
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Done"
                    style={[styles.secondaryBtn, styles.doneBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <Text style={[styles.secondaryBtnText, { color: theme.ink }]}>Done</Text>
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
  stepPill: {
    fontSize: 12,
    fontWeight: '600',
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
    fontWeight: '700',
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
    fontWeight: '600',
  },
  errorText: {
    fontSize: 13,
    fontWeight: '500',
  },
  primaryBtn: {
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  primaryBtnText: {
    fontSize: 15,
    fontWeight: '700',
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
    fontWeight: '600',
  },
  secondaryBtn: {
    height: 44,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  secondaryBtnText: {
    fontSize: 14,
    fontWeight: '600',
  },
  doneBtn: {
    width: '100%',
  },
});
