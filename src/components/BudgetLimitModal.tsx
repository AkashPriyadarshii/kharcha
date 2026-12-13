import React, { useEffect, useRef, useState } from 'react';
import {
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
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
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore } from '../store/useKharchaStore';
import { SPRING, SPRING_DURATION, TIMING } from '../theme/motion';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { parseRupeesToPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

const PRESETS = [20_000, 30_000, 50_000, 100_000] as const;

interface Props {
  visible: boolean;
  onClose: () => void;
}

export function BudgetLimitModal({ visible, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const monthlyLimitPaise = useKharchaStore((s) => s.monthlyLimitPaise);
  const setMonthlyLimit = useKharchaStore((s) => s.setMonthlyLimit);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();

  const [value, setValue] = useState(() => String(Math.round(monthlyLimitPaise / 100)));
  const amountInputRef = useRef<React.ComponentRef<typeof TextInput>>(null);
  const focusTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const translateY = useSharedValue(0);
  const sheetHeight = useSharedValue(400);

  const clearFocusTimer = () => {
    if (focusTimerRef.current) {
      clearTimeout(focusTimerRef.current);
      focusTimerRef.current = null;
    }
  };

  const handleClose = () => {
    if (reduced) {
      onClose();
      return;
    }
    translateY.set(
      withTiming(sheetHeight.get(), { duration: TIMING.exitMs }, (done) => {
        if (done) scheduleOnRN(onClose);
      })
    );
  };

  // Render adjustment: seed the input when the sheet opens or the saved
  // limit changes underneath it.
  const [prevVisible, setPrevVisible] = useState(visible);
  const [prevLimit, setPrevLimit] = useState(monthlyLimitPaise);
  if (visible !== prevVisible || (visible && monthlyLimitPaise !== prevLimit)) {
    setPrevVisible(visible);
    setPrevLimit(monthlyLimitPaise);
    if (visible) {
      setValue(String(Math.round(monthlyLimitPaise / 100)));
    }
  }

  useEffect(() => {
    if (!visible) {
      cancelAnimation(translateY);
      clearFocusTimer();
      return;
    }
    if (reduced) {
      translateY.set(0);
    } else {
      translateY.set(sheetHeight.get());
      translateY.set(withSpring(0, SPRING.snap));
    }
    clearFocusTimer();
    focusTimerRef.current = setTimeout(() => {
      focusTimerRef.current = null;
      amountInputRef.current?.focus();
    }, 180);
    return () => clearFocusTimer();
  }, [visible, reduced, translateY, sheetHeight]);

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
          scheduleOnRN(onClose);
        } else {
          translateY.set(
            withTiming(sheetHeight.get(), { duration: TIMING.exitMs }, (done) => {
              if (done) scheduleOnRN(onClose);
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

  const parsedPaise = parseRupeesToPaise(value);
  const canSave = parsedPaise != null && parsedPaise >= 10_000;

  const handleSave = () => {
    if (!canSave || !parsedPaise) return;
    setMonthlyLimit(parsedPaise);
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
    handleClose();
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
          <Animated.View style={[styles.backdrop, { backgroundColor: theme.backdrop }, backdropAnimStyle]}>
            <Pressable
              style={styles.backdrop}
            onPress={handleClose}
            accessibilityRole="button"
            accessibilityLabel="Dismiss"
            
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
                  <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink, fontSize: 16, lineHeight: 22 }]}>
                    Monthly Budget
                  </Text>
                  <PressableScale
                    onPress={handleClose}
                    accessibilityRole="button"
                    accessibilityLabel="Close budget editor"
                    style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <X size={18} color={theme.ink2} />
                  </PressableScale>
                </View>
              </View>
            </GestureDetector>
            <ScrollView overScrollMode="never"
              keyboardShouldPersistTaps="handled"
              bounces={false}
              showsVerticalScrollIndicator={false}
            >
              <Text style={[styles.label, { color: theme.ink2 }]}>Monthly limit (₹)</Text>
              <TextInput
                ref={amountInputRef}
                value={value}
                onChangeText={setValue}
                placeholder="30000"
                placeholderTextColor={theme.ink3}
                keyboardType="decimal-pad"
                maxLength={10}
                accessibilityLabel="Monthly budget limit"
                style={[
                  styles.amountInput,
                  { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
                ]}
              />
              {value.trim().length > 0 && !canSave ? (
                <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
                  {parsedPaise === null ? 'Enter a valid amount' : 'Minimum monthly budget is ₹100'}
                </Text>
              ) : null}

              <View style={styles.presets}>
                {PRESETS.map((rupees) => {
                  const selected = parsedPaise === rupees * 100;
                  const label = `₹${rupees.toLocaleString('en-IN')}`;
                  return (
                    <PressableScale
                      key={rupees}
                      onPress={() => {
                        if (hapticsEnabled && Platform.OS !== 'web') {
                          void Haptics.selectionAsync().catch(() => {});
                        }
                        setValue(String(rupees));
                      }}
                      accessibilityRole="button"
                      accessibilityLabel={`Set budget ${label}`}
                      accessibilityState={{ selected }}
                      style={[
                        styles.chip,
                        {
                          backgroundColor: selected ? theme.accent : theme.surface3,
                          borderColor: selected ? theme.accent : theme.hairline,
                        },
                      ]}
                    >
                      <Text style={[styles.chipText, { color: selected ? theme.accentInk : theme.ink2 }]}>
                        {label}
                      </Text>
                    </PressableScale>
                  );
                })}
              </View>

              <PressableScale
                disabled={!canSave}
                onPress={handleSave}
                accessibilityRole="button"
                accessibilityLabel="Save monthly budget"
                accessibilityHint={!canSave ? 'Enter at least 100 rupees to save' : undefined}
                accessibilityState={{ disabled: !canSave }}
                style={[
                  styles.saveBtn,
                  { backgroundColor: canSave ? theme.accent : theme.surface3 },
                ]}
              >
                <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink2 }]}>
                  Save budget
                </Text>
              </PressableScale>
            </ScrollView>
          </Animated.View>
        </KeyboardAvoidingView>
      </GestureHandlerRootView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  backdropWrap: { flex: 1, justifyContent: 'flex-end' },
  backdrop: {
    ...StyleSheet.absoluteFill,
  },
  sheet: {
    maxHeight: '90%',
    borderTopLeftRadius: Radius.xl,
    borderTopRightRadius: Radius.xl,
    borderTopWidth: 1,
    borderLeftWidth: 1,
    borderRightWidth: 1,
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
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 16,
  },
  closeBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  label: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginBottom: 6,
  },
  amountInput: {
    minHeight: 54,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    fontSize: 22,
    fontFamily: AlloFont.bold,
    fontVariant: ['tabular-nums'],
    marginBottom: 14,
  },
  hintText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginTop: -8,
    marginBottom: 12,
  },
  presets: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginBottom: 18,
  },
  chip: {
    minHeight: 44,
    paddingHorizontal: 12,
    borderRadius: Radius.pill,
    borderWidth: 1,
    justifyContent: 'center',
  },
  chipText: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
  },
  saveBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  saveText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
