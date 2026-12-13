import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  Keyboard,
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
  FadeIn,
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
import { CheckCircle } from 'phosphor-react-native/src/icons/CheckCircle';
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore } from '../store/useKharchaStore';
import { SPRING, SPRING_DURATION, TIMING } from '../theme/motion';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { visibleCategories } from '../utils/categoryRegistry';
import { formatPaise } from '../utils/money';
import { parseAmountExpression } from '../utils/amountExpr';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
  onOpenFullForm?: () => void;
}

export function QuickAddSheet({ visible, onClose, onOpenFullForm }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const addManual = useKharchaStore((s) => s.addManual);
  const categories = useKharchaStore((s) => s.categories);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();

  const [amountExpr, setAmountExpr] = useState('');
  const [merchant, setMerchant] = useState('');
  const [category, setCategory] = useState<string>('Food');
  const [saving, setSaving] = useState(false);
  const [savedLabel, setSavedLabel] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const translateY = useSharedValue(0);
  const sheetHeight = useSharedValue(440);
  const savedTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  const clearSavedTimer = () => {
    if (savedTimerRef.current) {
      clearTimeout(savedTimerRef.current);
      savedTimerRef.current = null;
    }
  };

  useEffect(() => clearSavedTimer, []);

  const closeSheet = () => {
    if (reduced) {
      onClose();
      return;
    }
    translateY.set(
      withTiming(sheetHeight.get(), { duration: TIMING.exitMs }, (done) => {
        if (done) scheduleOnRN(onClose);
      }),
    );
  };

  const handleClose = () => {
    if (saving || savedLabel) return;
    clearSavedTimer();
    closeSheet();
  };

  // Mirrors the AddExpenseModal "Logged" pill: confirm in-sheet, then close.
  const showSavedAndClose = (label: string) => {
    setSavedLabel(label);
    clearSavedTimer();
    savedTimerRef.current = setTimeout(() => {
      savedTimerRef.current = null;
      closeSheet();
    }, 1100);
  };

  // Render adjustment: reset the form on the rising edge of `visible`.
  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setAmountExpr('');
      setMerchant('');
      setCategory('Food');
      setSaving(false);
      setSavedLabel(null);
      setError(null);
    }
  }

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

  const panGesture = Gesture.Pan()
    .enabled(!saving && !savedLabel)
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
            }),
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

  const pickerCategories = useMemo(() => {
    const base = visibleCategories(categories).map((e) => e.name);
    if (category && !base.includes(category)) base.unshift(category);
    return base;
  }, [categories, category]);

  const triggerSelectionHaptic = () => {
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.selectionAsync().catch(() => {});
    }
  };

  const parsedPaise = parseAmountExpression(amountExpr);
  const amountTyped = amountExpr.trim() !== '';
  const amountInvalid = amountTyped && parsedPaise === null;
  const canSave = parsedPaise !== null && merchant.trim() !== '' && !saving;

  const handleSave = async () => {
    if (parsedPaise === null || merchant.trim() === '' || saving || savedLabel) return;
    setSaving(true);
    setError(null);
    try {
      await addManual(parsedPaise, merchant.trim(), category);
      Keyboard.dismiss();
      if (hapticsEnabled && Platform.OS !== 'web') {
        void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
      }
      showSavedAndClose(`Saved · ${category}`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save expense');
    } finally {
      setSaving(false);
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
                  <Text
                    accessibilityRole="header"
                    style={[Type.sectionTitle, { color: theme.ink, fontSize: 16, lineHeight: 22 }]}
                  >
                    Quick add
                  </Text>
                  <PressableScale
                    onPress={handleClose}
                    disabled={saving}
                    accessibilityRole="button"
                    accessibilityLabel="Close quick add"
                    style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <X size={18} color={theme.ink2} />
                  </PressableScale>
                </View>
              </View>
            </GestureDetector>

            <Text style={[styles.label, { color: theme.ink2 }]}>Amount (₹)</Text>
            <TextInput
              value={amountExpr}
              onChangeText={setAmountExpr}
              placeholder="120+35"
              placeholderTextColor={theme.ink3}
              keyboardType="default"
              autoCapitalize="none"
              autoCorrect={false}
              autoFocus
              returnKeyType="done"
              maxLength={64}
              accessibilityLabel="Amount expression"
              accessibilityHint="Type an amount or expression, for example 120+35"
              style={[
                styles.input,
                styles.amountInput,
                {
                  backgroundColor: theme.surface1,
                  borderColor: amountInvalid ? theme.spendOver : theme.hairlineStrong,
                  color: theme.ink,
                },
              ]}
            />
            <Text
              accessibilityLiveRegion="polite"
              style={[
                styles.previewText,
                { color: parsedPaise !== null ? theme.accent : amountInvalid ? theme.spendOver : theme.ink3 },
              ]}
            >
              {parsedPaise !== null
                ? `= ${formatPaise(parsedPaise)}`
                : amountInvalid
                  ? 'Enter a valid amount'
                  : 'Try 120+35 or 100*3'}
            </Text>

            <Text style={[styles.label, { color: theme.ink2 }]}>Category · default Food</Text>
            <ScrollView
              overScrollMode="never"
              horizontal
              showsHorizontalScrollIndicator={false}
              contentContainerStyle={styles.chips}
            >
              {pickerCategories.map((cat) => {
                const selected = category === cat;
                return (
                  <PressableScale
                    key={cat}
                    onPress={() => {
                      triggerSelectionHaptic();
                      setCategory(cat);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={cat}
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
                      {cat}
                    </Text>
                  </PressableScale>
                );
              })}
            </ScrollView>

            <ScrollView
              overScrollMode="never"
              keyboardShouldPersistTaps="handled"
              bounces={false}
              showsVerticalScrollIndicator={false}
            >
              <Text style={[styles.label, { color: theme.ink2 }]}>Merchant</Text>
              <TextInput
                value={merchant}
                onChangeText={setMerchant}
                placeholder="e.g. Chai Point, Auto"
                placeholderTextColor={theme.ink3}
                returnKeyType="done"
                maxLength={80}
                accessibilityLabel="Expense merchant"
                style={[
                  styles.input,
                  { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
                ]}
              />

            </ScrollView>

            {error ? (
              <Text accessibilityLiveRegion="polite" style={[styles.errorText, { color: theme.spendOver }]}>
                {error}
              </Text>
            ) : null}

            {savedLabel ? (
              <Animated.View
                entering={reduced ? undefined : FadeIn.duration(180)}
                accessibilityLiveRegion="polite"
                style={[
                  styles.savedPill,
                  { backgroundColor: theme.accentTint, borderColor: theme.accentBorder },
                ]}
              >
                <CheckCircle size={18} color={theme.accent} weight="fill" />
                <Text style={[styles.savedPillText, { color: theme.accent }]}>{savedLabel}</Text>
              </Animated.View>
            ) : (
              <PressableScale
                disabled={!canSave}
                onPress={handleSave}
                accessibilityRole="button"
                accessibilityLabel="Save expense"
                accessibilityHint={!canSave && !saving ? 'Enter a valid amount and merchant to save' : undefined}
                accessibilityState={{ disabled: !canSave, busy: saving }}
                style={[
                  styles.saveBtn,
                  { backgroundColor: canSave ? theme.accent : theme.surface3 },
                ]}
              >
                <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink2 }]}>
                  {saving ? 'Adding...' : 'Save expense'}
                </Text>
              </PressableScale>
            )}
            {onOpenFullForm && !savedLabel ? (
              <PressableScale
                disabled={saving}
                onPress={onOpenFullForm}
                accessibilityRole="button"
                accessibilityLabel="Open full add form"
                accessibilityState={{ disabled: saving, busy: saving }}
                hitSlop={6}
                style={{ alignSelf: 'center', marginTop: 10, minHeight: 44, justifyContent: 'center' }}
              >
                <Text style={[Type.rowSub, { color: saving ? theme.ink3 : theme.accent }]}>Full form ›</Text>
              </PressableScale>
            ) : null}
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
    overflow: 'hidden',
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
    width: 48,
    height: 48,
    borderRadius: 24,
    alignItems: 'center',
    justifyContent: 'center',
  },
  label: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginBottom: 6,
  },
  input: {
    minHeight: 48,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 12,
    fontSize: 14,
    marginBottom: 10,
  },
  amountInput: {
    minHeight: 52,
    fontSize: 20,
    fontFamily: AlloFont.bold,
    fontVariant: ['tabular-nums'],
    marginBottom: 6,
  },
  previewText: {
    fontSize: 13,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
    minHeight: 18,
    marginBottom: 12,
  },
  chips: {
    flexDirection: 'row',
    gap: 8,
    paddingBottom: 14,
  },
  chip: {
    minHeight: 48,
    paddingHorizontal: 14,
    borderRadius: Radius.pill,
    borderWidth: 1,
    justifyContent: 'center',
  },
  chipText: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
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
  errorText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginBottom: 10,
  },
  savedPill: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    borderWidth: 1,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
  },
  savedPillText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
