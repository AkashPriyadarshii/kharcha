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
import { Backspace } from 'phosphor-react-native/src/icons/Backspace';
import { CheckCircle } from 'phosphor-react-native/src/icons/CheckCircle';
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore } from '../store/useKharchaStore';
import { SPRING, SPRING_DURATION, TIMING } from '../theme/motion';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import type { TrackedBill } from '../utils/billSchedule';
import { buildCategoryModel, suggestFor } from '../utils/categorySuggestion';
import { visibleCategories } from '../utils/categoryRegistry';
import { learnedCategoryFor } from '../utils/merchantCategory';
import { formatPaise, parseRupeesToPaise } from '../utils/money';
import {
  MANUAL_ENTRY_MODES,
  type ManualEntryMode,
  resolveManualEntryConfig,
} from '../utils/manualEntryMode';
import { PressableScale } from './PressableScale';

const QUICK_AMOUNTS = ['50', '100', '200', '500'] as const;

const NUMPAD_ROWS = [
  ['1', '2', '3'],
  ['4', '5', '6'],
  ['7', '8', '9'],
  ['.', '0', '00', 'backspace'],
] as const;

type NumpadKey = (typeof NUMPAD_ROWS)[number][number];

/** Local superset of the shared manual modes: subscription books no transaction. */
type EntryMode = ManualEntryMode | 'subscription';

const SEGMENT_MODES: readonly { key: EntryMode; label: string }[] = [
  ...MANUAL_ENTRY_MODES,
  { key: 'subscription', label: 'Subscription' },
];

const SUBSCRIPTION_CADENCES: TrackedBill['cadence'][] = ['Weekly', 'Monthly', 'Yearly'];
const DAY_MS = 86_400_000;

/** First due date for a new bill: one clamped cadence step from creation (mirrors BillEditSheet). */
function firstDueMs(cadence: TrackedBill['cadence'], fromMs: number): number {
  const anchor = new Date(fromMs);
  if (cadence === 'Weekly') return fromMs + 7 * DAY_MS;
  if (cadence === 'Yearly') {
    const year = anchor.getFullYear() + 1;
    const lastDay = new Date(year, anchor.getMonth() + 1, 0).getDate();
    return new Date(
      year,
      anchor.getMonth(),
      Math.min(anchor.getDate(), lastDay),
      anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
    ).getTime();
  }
  const target = new Date(anchor.getFullYear(), anchor.getMonth() + 1, 1);
  const lastDay = new Date(target.getFullYear(), target.getMonth() + 1, 0).getDate();
  return new Date(
    target.getFullYear(),
    target.getMonth(),
    Math.min(anchor.getDate(), lastDay),
    anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
  ).getTime();
}

const MERCHANT_CATEGORY_RULES: readonly { category: string; pattern: RegExp }[] = [
  {
    category: 'Food',
    pattern: /\b(zomato|swiggy|chai|cafe|coffee|restaurant|biryani|pizza|burger|kfc|mcdonald|domino|bakery|dhaba|chaayos|starbucks|tea|lunch|dinner|breakfast|snacks)\b/i,
  },
  {
    category: 'Groceries',
    pattern: /\b(blinkit|zepto|instamart|bigbasket|dmart|milk|grocery|groceries|dairy|vegetables|fruits|kirana|supermarket)\b/i,
  },
  {
    category: 'Transport',
    pattern: /\b(uber|ola|rapido|metro|petrol|fuel|diesel|auto|cab|taxi|bus|parking|toll|fastag)\b/i,
  },
  {
    category: 'Travel',
    pattern: /\b(flight|train|irctc|makemytrip|goibibo|indigo|hotel|oyo|airbnb)\b/i,
  },
  {
    category: 'Subscriptions',
    pattern: /\b(netflix|spotify|prime|hotstar|icloud|youtube|chatgpt|openai|notion|jiocinema|sonyliv|zee5|subscription)\b/i,
  },
  {
    category: 'Bills',
    pattern: /\b(electricity|wifi|jio|airtel|bsnl|rent|gas|water|broadband|recharge|bill)\b/i,
  },
  {
    category: 'Health',
    pattern: /\b(pharmacy|apollo|1mg|pharmeasy|medplus|doctor|clinic|hospital|medical|dental|diagnostic)\b/i,
  },
  {
    category: 'Shopping',
    pattern: /\b(amazon|flipkart|myntra|ajio|nykaa|meesho|zara|uniqlo|decathlon|croma|mall)\b/i,
  },
];

export function inferCategoryFromMerchant(merchant: string): string | null {
  const trimmed = merchant.trim();
  if (!trimmed) return null;
  for (const rule of MERCHANT_CATEGORY_RULES) {
    if (rule.pattern.test(trimmed)) {
      return rule.category;
    }
  }
  return null;
}

interface Props {
  visible: boolean;
  onClose: () => void;
}

export function AddExpenseModal({ visible, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const addManual = useKharchaStore((s) => s.addManual);
  const addTrackedBill = useKharchaStore((s) => s.addTrackedBill);
  const transactions = useKharchaStore((s) => s.transactions);
  const categories = useKharchaStore((s) => s.categories);
  const merchantCategories = useKharchaStore((s) => s.merchantCategories);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();

  const [mode, setMode] = useState<EntryMode>('expense');
  const [subCadence, setSubCadence] = useState<TrackedBill['cadence']>('Monthly');
  const [subTotalPayments, setSubTotalPayments] = useState('');
  const [amount, setAmount] = useState('');
  const [merchant, setMerchant] = useState('');
  const [category, setCategory] = useState<string>('Food');
  const [note, setNote] = useState('');
  const [categoryTouched, setCategoryTouched] = useState(false);
  const [saving, setSaving] = useState(false);
  const [loggedLabel, setLoggedLabel] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const closeTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const translateY = useSharedValue(0);
  const sheetHeight = useSharedValue(560);

  const clearCloseTimer = () => {
    if (closeTimerRef.current) {
      clearTimeout(closeTimerRef.current);
      closeTimerRef.current = null;
    }
  };

  const handleClose = () => {
    if (saving) return;
    clearCloseTimer();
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

  // Render adjustment: reset the form on the rising edge of `visible`.
  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setMode('expense');
      setSubCadence('Monthly');
      setSubTotalPayments('');
      setAmount('');
      setMerchant('');
      setCategory('Food');
      setNote('');
      setCategoryTouched(false);
      setSaving(false);
      setLoggedLabel(null);
      setError(null);
    }
  }

  useEffect(() => {
    if (!visible) {
      cancelAnimation(translateY);
      clearCloseTimer();
      return;
    }
    if (reduced) {
      translateY.set(0);
    } else {
      translateY.set(sheetHeight.get());
      translateY.set(withSpring(0, SPRING.snap));
    }
    return () => clearCloseTimer();
  }, [visible, reduced, translateY, sheetHeight]);

  const panGesture = Gesture.Pan()
    .enabled(!saving)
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

  const isSubscription = mode === 'subscription';
  const baseModeConfig = resolveManualEntryConfig(isSubscription ? 'expense' : mode, category);
  const modeConfig = isSubscription
    ? { ...baseModeConfig, title: 'Add Subscription', submitLabel: 'Add Subscription' }
    : baseModeConfig;

  const triggerSelectionHaptic = () => {
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.selectionAsync().catch(() => {});
    }
  };

  const triggerImpactHaptic = (style: Haptics.ImpactFeedbackStyle) => {
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.impactAsync(style).catch(() => {});
    }
  };

  const handleModeChange = (nextMode: EntryMode) => {
    triggerSelectionHaptic();
    setMode(nextMode);
    setError(null);
    if (nextMode === 'subscription') return;
    const next = resolveManualEntryConfig(nextMode, category);
    setCategory(next.category);
    setCategoryTouched(nextMode !== 'expense');
  };

  const visibleCategoryNames = useMemo(
    () => visibleCategories(categories).map((e) => e.name),
    [categories],
  );

  const categoryModel = useMemo(() => buildCategoryModel(transactions), [transactions]);

  const handleMerchantChange = (text: string) => {
    setMerchant(text);
    if (categoryTouched || mode !== 'expense') return;
    const inferred = inferCategoryFromMerchant(text);
    if (inferred && visibleCategoryNames.includes(inferred)) {
      setCategory(inferred);
      return;
    }
    if (inferred) return;
    if (learnedCategoryFor(merchantCategories, text, false)) return;
    const suggestion = suggestFor(
      { merchant: text, amountPaise: parseRupeesToPaise(amount) ?? 0, isIncome: false },
      categoryModel,
      visibleCategoryNames,
    );
    if (suggestion?.tier === 'preselect') {
      setCategory(suggestion.category);
    }
  };

  const pickerCategories = useMemo(() => {
    const base =
      mode === 'income'
        ? ['Income', ...visibleCategoryNames.filter((n) => n !== 'Income')]
        : [...visibleCategoryNames];
    if (category && !base.includes(category)) base.unshift(category);
    return base;
  }, [mode, visibleCategoryNames, category]);

  const recentNotes = useMemo(() => {
    const seen = new Set<string>();
    const out: string[] = [];
    for (const tx of transactions) {
      if (tx.category !== category) continue;
      const n = tx.note?.trim();
      if (!n || seen.has(n)) continue;
      seen.add(n);
      out.push(n);
      if (out.length >= 5) break;
    }
    return out;
  }, [transactions, category]);

  const parsedPaise = parseRupeesToPaise(amount);
  const nbSuggestion = useMemo(() => {
    if (mode !== 'expense') return null;
    if (inferCategoryFromMerchant(merchant)) return null;
    if (learnedCategoryFor(merchantCategories, merchant, false)) return null;
    return suggestFor(
      { merchant, amountPaise: parsedPaise ?? 0, isIncome: false },
      categoryModel,
      visibleCategoryNames,
    );
  }, [mode, merchant, parsedPaise, categoryModel, visibleCategoryNames, merchantCategories]);
  const trimmedMerchant = merchant.trim();
  const subMerchantValid = trimmedMerchant.length >= 1 && trimmedMerchant.length <= 60;
  const trimmedSubTotal = subTotalPayments.trim();
  const parsedSubTotal = /^\d+$/.test(trimmedSubTotal) ? Number(trimmedSubTotal) : null;
  const subTotalValid =
    trimmedSubTotal === '' ||
    (parsedSubTotal !== null && Number.isSafeInteger(parsedSubTotal) && parsedSubTotal > 0);
  const amountSaveable = parsedPaise != null && parsedPaise > 0 && !saving && !loggedLabel;
  const canSave =
    amountSaveable && (!isSubscription || (subMerchantValid && subTotalValid));

  const handleNumpadPress = (key: NumpadKey) => {
    if (saving || loggedLabel) return;
    Keyboard.dismiss();
    triggerImpactHaptic(Haptics.ImpactFeedbackStyle.Light);
    if (key === 'backspace') {
      setAmount((prev) => prev.slice(0, -1));
      return;
    }
    if (key === '.') {
      setAmount((prev) => (prev.includes('.') ? prev : prev === '' ? '0.' : `${prev}.`));
      return;
    }
    setAmount((prev) => {
      if (prev === '' && key === '00') return '0';
      if (prev === '0') return key === '0' || key === '00' ? '0' : key;
      const dotIdx = prev.indexOf('.');
      if (dotIdx !== -1) {
        const decimals = prev.length - 1 - dotIdx;
        if (decimals >= 2) return prev;
        if (key === '00' && decimals === 1) return `${prev}0`;
        return `${prev}${key}`;
      }
      if (prev.length >= 7) return prev;
      if (key === '00' && prev.length === 6) return `${prev}0`;
      return `${prev}${key}`;
    });
  };

  const handleNumpadClear = () => {
    if (saving || loggedLabel) return;
    Keyboard.dismiss();
    triggerImpactHaptic(Haptics.ImpactFeedbackStyle.Medium);
    setAmount('');
  };

  const handleSaveSubscription = () => {
    if (!parsedPaise || parsedPaise <= 0 || saving || loggedLabel) return;
    if (!subMerchantValid) {
      setError('Enter a merchant for this subscription');
      return;
    }
    if (!subTotalValid) {
      setError('Total payments must be a whole number above zero, or blank');
      return;
    }
    setSaving(true);
    setError(null);
    try {
      const trimmedNote = note.trim();
      addTrackedBill({
        merchant: trimmedMerchant,
        amountPaise: parsedPaise,
        cadence: subCadence,
        nextDueMs: firstDueMs(subCadence, Date.now()),
        totalPayments: trimmedSubTotal === '' ? null : parsedSubTotal,
        note: trimmedNote ? trimmedNote : null,
      });
      Keyboard.dismiss();
      if (hapticsEnabled && Platform.OS !== 'web') {
        void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
      }
      setLoggedLabel(`Subscription added · ${formatPaise(parsedPaise)}`);
      clearCloseTimer();
      closeTimerRef.current = setTimeout(() => {
        closeTimerRef.current = null;
        handleClose();
      }, 1100);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to add subscription');
    } finally {
      setSaving(false);
    }
  };

  const handleSave = async () => {
    if (isSubscription) {
      handleSaveSubscription();
      return;
    }
    if (!parsedPaise || parsedPaise <= 0 || saving || loggedLabel) return;
    setSaving(true);
    setError(null);
    try {
      await addManual(
        parsedPaise,
        merchant.trim() || modeConfig.defaultMerchant,
        mode === 'transfer' ? 'Transfer' : category,
        note,
        { isIncome: modeConfig.isIncome },
      );
      Keyboard.dismiss();
      if (hapticsEnabled && Platform.OS !== 'web') {
        void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
      }
      setLoggedLabel(`Logged · ${formatPaise(parsedPaise)}`);
      clearCloseTimer();
      closeTimerRef.current = setTimeout(() => {
        closeTimerRef.current = null;
        handleClose();
      }, 1100);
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
                    style={[Type.sheetTitle, { color: theme.ink, lineHeight: 22 }]}
                  >
                    {modeConfig.title}
                  </Text>
                  <PressableScale
                    onPress={handleClose}
                    disabled={saving}
                    accessibilityRole="button"
                    accessibilityLabel="Close add expense"
                    style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <X size={18} color={theme.ink2} />
                  </PressableScale>
                </View>
              </View>
            </GestureDetector>

            <View
              style={[
                styles.segmentedWrap,
                { backgroundColor: theme.surface1, borderColor: theme.hairline },
              ]}
            >
              {SEGMENT_MODES.map((item) => {
                const selected = mode === item.key;
                return (
                  <PressableScale
                    key={item.key}
                    hitSlop={0}
                    onPress={() => handleModeChange(item.key)}
                    accessibilityRole="button"
                    accessibilityLabel={`${item.label} mode`}
                    accessibilityState={{ selected }}
                    containerStyle={[
                      styles.segmentedBtn,
                      selected && { backgroundColor: theme.accent },
                    ]}
                  >
                    <Text
                      style={[
                        styles.segmentedText,
                        { color: selected ? theme.accentInk : theme.ink2 },
                      ]}
                    >
                      {item.label}
                    </Text>
                  </PressableScale>
                );
              })}
            </View>

            <Text style={[styles.label, { color: theme.ink2 }]}>Amount (₹)</Text>
            <Pressable
              onPress={() => Keyboard.dismiss()}
              accessibilityRole="button"
              accessibilityLabel={amount ? `Amount ${amount} rupees` : 'Amount 0 rupees'}
              accessibilityHint="Tap to dismiss keyboard"
              style={[
                styles.amountDisplay,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong },
              ]}
            >
              <Text
                style={[
                  styles.amountCurrency,
                  { color: amount ? theme.ink2 : theme.ink3 },
                ]}
              >
                ₹
              </Text>
              <Text
                numberOfLines={1}
                ellipsizeMode="tail"
                style={[
                  styles.amountValue,
                  { color: amount ? theme.ink : theme.ink3 },
                ]}
              >
                {amount || '0.00'}
              </Text>
            </Pressable>

            <ScrollView overScrollMode="never"
              style={styles.scrollBody}
              keyboardShouldPersistTaps="handled"
              bounces={false}
              showsVerticalScrollIndicator={false}
            >
              <Text style={[styles.label, { color: theme.ink2 }]}>Merchant</Text>
              <TextInput
                value={merchant}
                onChangeText={handleMerchantChange}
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

              <View style={styles.chips}>
                {QUICK_AMOUNTS.map((val) => {
                  const selected = amount === val;
                  return (
                    <PressableScale
                      key={val}
                      onPress={() => {
                        Keyboard.dismiss();
                        triggerSelectionHaptic();
                        setAmount(val);
                      }}
                      accessibilityRole="button"
                      accessibilityLabel={`Set amount ${val} rupees`}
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
                        ₹{val}
                      </Text>
                    </PressableScale>
                  );
                })}
              </View>

              <View style={styles.numpad}>
                {NUMPAD_ROWS.map((row, rowIdx) => (
                  <View key={rowIdx} style={styles.numpadRow}>
                    {row.map((key) => {
                      const isBackspace = key === 'backspace';
                      const isSecondary = isBackspace || key === '.';
                      return (
                        <PressableScale
                          key={key}
                          hitSlop={4}
                          onPress={() => handleNumpadPress(key)}
                          onLongPress={isBackspace ? handleNumpadClear : undefined}
                          accessibilityRole="button"
                              accessibilityLabel={
                                isBackspace
                                  ? 'Backspace, long press to clear'
                                  : key === '.'
                                    ? 'Decimal point'
                                    : key === '00'
                                      ? 'Double zero'
                                      : `Digit ${key}`
                              }
                          containerStyle={styles.numpadKeyWrap}
                          style={[
                            styles.numpadKey,
                            {
                              backgroundColor: isSecondary ? theme.surface3 : theme.surface1,
                              borderColor: theme.hairline,
                            },
                          ]}
                        >
                          {isBackspace ? (
                            <Backspace size={20} color={theme.ink2} weight="regular" />
                          ) : (
                            <Text style={[styles.numpadKeyText, { color: theme.ink }]}>
                              {key}
                            </Text>
                          )}
                        </PressableScale>
                      );
                    })}
                  </View>
                ))}
              </View>

              {isSubscription ? (
                <>
                  <Text style={[styles.label, { color: theme.ink2 }]}>Repeats</Text>
                  <View style={styles.chips}>
                    {SUBSCRIPTION_CADENCES.map((option) => {
                      const selected = subCadence === option;
                      return (
                        <PressableScale
                          key={option}
                          onPress={() => {
                            triggerSelectionHaptic();
                            setSubCadence(option);
                          }}
                          accessibilityRole="button"
                          accessibilityLabel={`Repeat ${option.toLowerCase()}`}
                          accessibilityState={{ selected }}
                          containerStyle={styles.cadenceChipWrap}
                          style={[
                            styles.chip,
                            styles.cadenceChip,
                            {
                              backgroundColor: selected ? theme.accent : theme.surface3,
                              borderColor: selected ? theme.accent : theme.hairline,
                            },
                          ]}
                        >
                          <Text
                            numberOfLines={1}
                            style={[styles.chipText, { color: selected ? theme.accentInk : theme.ink2 }]}
                          >
                            {option}
                          </Text>
                        </PressableScale>
                      );
                    })}
                  </View>

                  <Text style={[styles.label, { color: theme.ink2 }]}>Total payments (optional)</Text>
                  <TextInput
                    value={subTotalPayments}
                    onChangeText={setSubTotalPayments}
                    placeholder="Leave blank for open-ended"
                    placeholderTextColor={theme.ink3}
                    keyboardType="number-pad"
                    maxLength={6}
                    accessibilityLabel="Total payments, blank for open-ended"
                    style={[
                      styles.input,
                      { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
                    ]}
                  />
                  {!subTotalValid ? (
                    <Text accessibilityLiveRegion="polite" style={[styles.errorText, { color: theme.warn }]}>
                      Enter a whole number above zero, or leave blank
                    </Text>
                  ) : null}
                </>
              ) : null}

              {mode !== 'transfer' && !isSubscription ? (
                <>
                  <Text style={[styles.label, { color: theme.ink2 }]}>Category</Text>
                  {!categoryTouched &&
                  nbSuggestion?.tier === 'hint' &&
                  nbSuggestion.category !== category ? (
                    <View style={styles.chips}>
                      <PressableScale
                        hitSlop={6}
                        onPress={() => {
                          triggerSelectionHaptic();
                          setCategoryTouched(true);
                          setCategory(nbSuggestion.category);
                        }}
                        accessibilityRole="button"
                        accessibilityLabel={`Use suggested category ${nbSuggestion.category}`}
                        style={[
                          styles.chip,
                          {
                            backgroundColor: theme.surface3,
                            borderColor: theme.accent,
                          },
                        ]}
                      >
                        <Text style={[styles.chipText, { color: theme.ink2 }]}>
                          Suggested · {nbSuggestion.category}
                        </Text>
                      </PressableScale>
                    </View>
                  ) : null}
                  <ScrollView overScrollMode="never"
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
                            setCategoryTouched(true);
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
                </>
              ) : null}

              <Text style={[styles.label, { color: theme.ink2 }]}>Note</Text>
              {recentNotes.length > 0 && !isSubscription ? (
                <ScrollView overScrollMode="never"
                  horizontal
                  showsHorizontalScrollIndicator={false}
                  contentContainerStyle={[styles.chips, { marginBottom: Space[2] }]}
                >
                  {recentNotes.map((n) => {
                    const selected = note === n;
                    return (
                      <PressableScale
                        key={n}
                        onPress={() => {
                          triggerSelectionHaptic();
                          setNote(n);
                        }}
                        accessibilityRole="button"
                        accessibilityLabel={`Use note ${n}`}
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
                          {n}
                        </Text>
                      </PressableScale>
                    );
                  })}
                </ScrollView>
              ) : null}
              <TextInput
                value={note}
                onChangeText={setNote}
                placeholder="Optional note"
                placeholderTextColor={theme.ink3}
                returnKeyType="done"
                maxLength={200}
                accessibilityLabel="Expense note"
                style={[
                  styles.input,
                  { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
                ]}
              />

              {error ? (
                <Text
                  accessibilityLiveRegion="polite"
                  style={[styles.errorText, { color: theme.spendOver }]}
                >
                  {error}
                </Text>
              ) : null}

            </ScrollView>

            <View style={[styles.saveFooter, { borderTopColor: theme.hairline }]}>
              {loggedLabel ? (
                <Animated.View
                  entering={reduced ? undefined : FadeIn.duration(TIMING.enterMs)}
                  accessibilityLiveRegion="polite"
                  style={[
                    styles.loggedPill,
                    {
                      backgroundColor: theme.accentTint,
                      borderColor: theme.accentBorder,
                    },
                  ]}
                >
                  <CheckCircle size={18} color={theme.accent} weight="fill" />
                  <Text style={[styles.loggedPillText, { color: theme.accent }]}>
                    {loggedLabel}
                  </Text>
                </Animated.View>
              ) : (
                <PressableScale
                  disabled={!canSave}
                  onPress={handleSave}
                  accessibilityRole="button"
                  accessibilityLabel={isSubscription ? 'Add subscription' : 'Save expense'}
                  accessibilityHint={!canSave && !saving ? 'Enter a valid amount and merchant to save' : undefined}
                  accessibilityState={{ disabled: !canSave, busy: saving }}
                  style={[
                    styles.saveBtn,
                    {
                      backgroundColor: canSave ? theme.accent : theme.surface3,
                    },
                  ]}
                >
                  <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink2 }]}>
                    {saving ? 'Adding...' : modeConfig.submitLabel}
                  </Text>
                </PressableScale>
              )}
            </View>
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
    marginBottom: Space[4],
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
  amountDisplay: {
    minHeight: 56,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    marginBottom: 10,
  },
  amountCurrency: {
    fontSize: 20,
    fontFamily: AlloFont.semiBold,
  },
  amountValue: {
    flex: 1,
    fontSize: 26,
    fontFamily: AlloFont.bold,
    fontVariant: ['tabular-nums'],
  },
  numpad: {
    gap: Space[2],
    marginBottom: Space[4],
  },
  numpadRow: {
    flexDirection: 'row',
    gap: Space[2],
  },
  numpadKeyWrap: {
    flex: 1,
  },
  numpadKey: {
    height: 46,
    borderRadius: Radius.sm,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  numpadKeyText: {
    fontSize: 19,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
  },
  input: {
    minHeight: 44,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: Space[3],
    fontSize: 14,
    marginBottom: 14,
  },
  chips: {
    flexDirection: 'row',
    gap: Space[2],
    paddingBottom: 18,
  },
  cadenceChipWrap: {
    flexGrow: 1,
    flexBasis: 0,
  },
  cadenceChip: {
    alignItems: 'center',
  },
  chip: {
    minHeight: 44,
    paddingHorizontal: 14,
    borderRadius: Radius.pill,
    borderWidth: 1,
    justifyContent: 'center',
  },
  chipText: {
    ...Type.chipLabel,
  },
  scrollBody: {
    flexShrink: 1,
  },
  saveFooter: {
    borderTopWidth: 1,
    paddingTop: Space[3],
    marginTop: Space[2],
  },
  saveBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  saveText: {
    ...Type.buttonLabel,
    lineHeight: 18,
  },
  loggedPill: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    borderWidth: 1,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: Space[2],
  },
  loggedPillText: {
    ...Type.buttonLabel,
    lineHeight: 18,
    fontVariant: ['tabular-nums'],
  },
  errorText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginBottom: 10,
  },
  segmentedWrap: {
    flexDirection: 'row',
    borderRadius: Radius.pill,
    borderWidth: 1,
    padding: 3,
    marginBottom: 14,
  },
  segmentedBtn: {
    flex: 1,
    minHeight: 42,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  segmentedText: {
    ...Type.chipLabel,
  },
});
