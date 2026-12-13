import React, { useEffect, useMemo, useState } from 'react';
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
import { Trash } from 'phosphor-react-native/src/icons/Trash';
import { X } from 'phosphor-react-native/src/icons/X';
import { router } from 'expo-router';
import type { KharchaTransaction } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { SPRING, SPRING_DURATION, TIMING } from '../theme/motion';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { buildCategoryModel, suggestFor } from '../utils/categorySuggestion';
import { formatEditAmountPaise, parseEditAmountPaise } from '../utils/editAmount';
import { visibleCategories } from '../utils/categoryRegistry';
import { learnedCategoryFor } from '../utils/merchantCategory';
import { applyReclassification, RECLASSIFY_OPTIONS } from '../utils/reclassify';
import { inferCategoryFromMerchant } from './AddExpenseModal';
import { PressableScale } from './PressableScale';
import { useRestoreFocusOnClose } from './Dialog';

const SPECIAL_CATEGORY_NAMES = ['Transfer', 'Income', 'Refund', 'Loan'] as const;

interface Props {
  tx: KharchaTransaction | null;
  onClose: () => void;
  /** C4 return-focus: trigger ref restored on close (see Dialog). */
  restoreFocusTo?: { current: unknown };
}

export function TransactionEditModal({ tx, onClose, restoreFocusTo }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const transactions = useKharchaStore((s) => s.transactions);
  const goals = useKharchaStore((s) => s.goals);
  const categories = useKharchaStore((s) => s.categories);
  const merchantCategories = useKharchaStore((s) => s.merchantCategories);
  const updateTx = useKharchaStore((s) => s.updateTx);
  const softDeleteTx = useKharchaStore((s) => s.softDeleteTx);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();
  useRestoreFocusOnClose(tx !== null, restoreFocusTo);

  // Lazy-init from tx: Pulse mounts this editor with tx already set.
  const [merchant, setMerchant] = useState(() => tx?.merchant ?? '');
  const [amountText, setAmountText] = useState(() => (tx ? formatEditAmountPaise(tx.amountPaise) : ''));
  const [category, setCategory] = useState(() => tx?.category || 'Other');
  const [isIncome, setIsIncome] = useState(() => tx?.isIncome ?? false);
  const [note, setNote] = useState(() => tx?.note ?? '');
  const [categoryTouched, setCategoryTouched] = useState(false);
  const [preselectAppliedFor, setPreselectAppliedFor] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const translateY = useSharedValue(0);
  const sheetHeight = useSharedValue(400);

  const closeSheet = () => {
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

  const handleClose = () => {
    if (saving) return;
    if (confirmDelete) {
      setConfirmDelete(false);
      return;
    }
    closeSheet();
  };

  // Instant close after a successful save (no post-save pill lockout;
  // the undo toast covers mistakes).
  const closeAfterSave = () => {
    setSaving(false);
    closeSheet();
  };

  const recentNotes = useMemo(() => {
    const seen = new Set<string>();
    const out: string[] = [];
    for (const item of transactions) {
      if (item.category !== category) continue;
      const trimmed = item.note?.trim();
      if (!trimmed || seen.has(trimmed)) continue;
      seen.add(trimmed);
      out.push(trimmed);
      if (out.length >= 5) break;
    }
    return out;
  }, [transactions, category]);

  // Render adjustment: re-seed the form whenever the edited transaction changes.
  const [prevTx, setPrevTx] = useState<typeof tx>(null);
  if (tx !== prevTx) {
    setPrevTx(tx);
    if (tx) {
      setMerchant(tx.merchant);
      setAmountText(formatEditAmountPaise(tx.amountPaise));
      setCategory(tx.category || 'Other');
      setIsIncome(tx.isIncome);
      setNote(tx.note ?? '');
      setCategoryTouched(false);
      setPreselectAppliedFor(null);
      setSaving(false);
      setConfirmDelete(false);
      setError(null);
    }
  }

  // On the render where tx changes, form state still holds the previous tx.
  // Derive suggestion inputs from the incoming tx so any queued preselect is
  // computed for, and tagged with, the current tx only.
  const isReseeding = tx !== null && tx !== prevTx;
  const effectiveMerchant = isReseeding ? tx.merchant : merchant;
  const effectiveIsIncome = isReseeding ? tx.isIncome : isIncome;
  const effectiveCategoryTouched = isReseeding ? false : categoryTouched;
  const effectiveCategory = isReseeding ? tx.category || 'Other' : category;

  useEffect(() => {
    if (!tx) {
      cancelAnimation(translateY);
      return;
    }
    if (reduced) {
      translateY.set(0);
    } else {
      translateY.set(sheetHeight.get());
      translateY.set(withSpring(0, SPRING.snap));
    }
  }, [tx, reduced, translateY, sheetHeight]);

  const panGesture = Gesture.Pan()
    .enabled(!saving && !confirmDelete)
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

  const handleSave = async () => {
    if (!tx || saving) return;
    const trimmedMerchant = merchant.trim() || tx.merchant;
    const trimmedNote = note.trim() || null;
    const parsedAmountPaise = parseEditAmountPaise(amountText);
    if (parsedAmountPaise === null) {
      setError('Enter a valid amount above ₹0');
      return;
    }
    setSaving(true);
    setError(null);
    try {
      await updateTx(tx.id, trimmedMerchant, category, trimmedNote, { isIncome, amountPaise: parsedAmountPaise });
      if (hapticsEnabled && Platform.OS !== 'web') {
        void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
      }
      closeAfterSave();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save changes');
    } finally {
      setSaving(false);
    }
  };

  // Distinct from Save: approves the transaction as-is (original fields),
  // discarding in-form edits. updateTx clears the review flag on any edit.
  const handleApprove = async () => {
    if (!tx || saving) return;
    setSaving(true);
    setError(null);
    try {
      await updateTx(tx.id, tx.merchant, tx.category, tx.note ?? null, {
        isIncome: tx.isIncome,
        amountPaise: tx.amountPaise,
      });
      if (hapticsEnabled && Platform.OS !== 'web') {
        void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
      }
      closeAfterSave();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to approve transaction');
    } finally {
      setSaving(false);
    }
  };

  const performDelete = async () => {
    if (!tx || saving) return;
    setConfirmDelete(false);
    setSaving(true);
    setError(null);
    try {
      await softDeleteTx(tx.id);
      if (hapticsEnabled && Platform.OS !== 'web') {
        void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Warning).catch(() => {});
      }
      if (reduced) {
        onClose();
      } else {
        translateY.set(
          withTiming(sheetHeight.get(), { duration: TIMING.exitMs }, (done) => {
            if (done) scheduleOnRN(onClose);
          })
        );
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to delete transaction');
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = () => {
    if (!tx || saving) return;
    setConfirmDelete(true);
  };

  const visibleCategoryNames = useMemo(
    () => visibleCategories(categories).map((e) => e.name),
    [categories],
  );

  const pickerCategories = useMemo(() => {
    const out = [...visibleCategoryNames];
    if (category && !out.includes(category)) out.push(category);
    for (const special of SPECIAL_CATEGORY_NAMES) {
      if (!out.includes(special)) out.push(special);
    }
    return out;
  }, [visibleCategoryNames, category]);

  const categoryModel = useMemo(
    () => buildCategoryModel(transactions, { excludeId: tx?.id }),
    [transactions, tx?.id],
  );
  // Exact learned map and hardcoded merchant infer outrank the NB suggestion
  // (same pattern as AddExpenseModal): NB runs only when neither gives a
  // category. This editor has no preselect flow for those sources, so NB is
  // simply suppressed when either one applies.
  const exactLearnedCategory = tx
    ? learnedCategoryFor(merchantCategories, effectiveMerchant, effectiveIsIncome)
    : null;
  const hardcodedCategory = tx ? inferCategoryFromMerchant(effectiveMerchant) : null;
  const hasHigherPrecedenceCategory =
    exactLearnedCategory !== null ||
    (hardcodedCategory !== null && hardcodedCategory !== 'Other');
  const suggestion = useMemo(
    () =>
      tx && !hasHigherPrecedenceCategory
        ? suggestFor(
            { merchant: effectiveMerchant, amountPaise: tx.amountPaise, isIncome: effectiveIsIncome },
            categoryModel,
            visibleCategoryNames,
          )
        : null,
    [
      tx,
      effectiveMerchant,
      effectiveIsIncome,
      categoryModel,
      visibleCategoryNames,
      hasHigherPrecedenceCategory,
    ],
  );

  // Auto-preselect only for a seeded "Other" the user has not touched yet;
  // every other case surfaces the suggestion as a tappable hint chip.
  // Render adjustment (same pattern as the reseed above): apply each
  // preselect suggestion at most once per tx/merchant/amount key. The key is
  // tagged with the tx id it was computed for and dropped when that id is no
  // longer the current tx.
  const preselectKey =
    tx && !hasHigherPrecedenceCategory && suggestion?.tier === 'preselect'
      ? `${tx.id}:${suggestion.category}:${effectiveMerchant}:${tx.amountPaise}`
      : null;
  if (
    preselectKey !== null &&
    tx !== null &&
    preselectKey.startsWith(`${tx.id}:`) &&
    preselectAppliedFor !== preselectKey &&
    !effectiveCategoryTouched &&
    !hasHigherPrecedenceCategory &&
    tx.category === 'Other' &&
    effectiveCategory === 'Other' &&
    suggestion?.tier === 'preselect'
  ) {
    setPreselectAppliedFor(preselectKey);
    setCategory(suggestion.category);
  }

  const isAmountInvalid = parseEditAmountPaise(amountText) === null;

  return (
    <Modal
      visible={Boolean(tx)}
      transparent
      statusBarTranslucent={true}
      animationType="none"
      onRequestClose={handleClose}
    >
      <GestureHandlerRootView style={styles.flex}>
        {tx ? (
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
              accessibilityViewIsModal={!confirmDelete}
              accessibilityElementsHidden={confirmDelete}
              importantForAccessibility={confirmDelete ? 'no-hide-descendants' : 'auto'}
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
                    <View>
                      <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
                        {tx.needsReview ? 'Review Transaction' : 'Edit Transaction'}
                      </Text>
                      <Text style={[styles.amountCaption, { color: theme.ink3 }]}>Amount (₹)</Text>
                      <TextInput
                        value={amountText}
                        onChangeText={(next) => {
                          setAmountText(next.replace(/[^0-9.,]/g, ''));
                          if (error) setError(null);
                        }}
                        placeholder="0"
                        placeholderTextColor={theme.ink3}
                        keyboardType="decimal-pad"
                        inputMode="decimal"
                        maxLength={12}
                        accessibilityLabel="Amount in rupees"
                        accessibilityHint="Fix a misread amount; must be above zero"
                        style={[
                          styles.amountInput,
                          {
                            color: isIncome ? theme.income : theme.ink,
                            backgroundColor: theme.surface1,
                            borderColor: isAmountInvalid && amountText.trim() !== '' ? theme.spendOver : theme.hairlineStrong,
                          },
                        ]}
                      />
                      {isAmountInvalid && amountText.trim() !== '' ? (
                        <Text style={[styles.amountCaption, { color: theme.spendOver }]}>
                          Enter a valid amount above ₹0
                        </Text>
                      ) : null}
                    </View>
                    <PressableScale
                      onPress={handleClose}
                      disabled={saving}
                      hitSlop={6}
                      accessibilityRole="button"
                      accessibilityLabel="Close editor"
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
                <Text style={[styles.label, { color: theme.ink2 }]}>Merchant</Text>
                <TextInput
                  value={merchant}
                  onChangeText={setMerchant}
                  placeholder="Merchant name"
                  placeholderTextColor={theme.ink3}
                  maxLength={80}
                  accessibilityLabel="Merchant name"
                  style={[
                    styles.input,
                    {
                      backgroundColor: theme.surface1,
                      borderColor: theme.hairlineStrong,
                      color: theme.ink,
                    },
                  ]}
                />

                <Text style={[styles.label, { color: theme.ink2 }]}>
                  What was this? Also moves category &amp; income
                </Text>
                <ScrollView overScrollMode="never"
                  horizontal
                  showsHorizontalScrollIndicator={false}
                  contentContainerStyle={styles.chips}
                >
                  {RECLASSIFY_OPTIONS.map((opt) => {
                    const active = note.includes(`[${opt.label}]`);
                    return (
                      <PressableScale
                        key={opt.id}
                        hitSlop={6}
                        onPress={() => {
                          if (hapticsEnabled && Platform.OS !== 'web') {
                            void Haptics.selectionAsync().catch(() => {});
                          }
                          const next = applyReclassification(
                            { category, isIncome, note },
                            opt.id,
                          );
                          setCategoryTouched(true);
                          setCategory(next.category);
                          setIsIncome(next.isIncome);
                          setNote(next.note);
                        }}
                        accessibilityRole="button"
                        accessibilityLabel={`${opt.label}: ${opt.description}`}
                        accessibilityState={{ selected: active }}
                        style={[
                          styles.chip,
                          {
                            backgroundColor: active ? theme.accentTint : theme.surface3,
                            borderColor: active ? theme.accentBorder : theme.hairline,
                          },
                        ]}
                      >
                        <Text
                          style={[
                            styles.chipText,
                            { color: active ? theme.accent : theme.ink2 },
                          ]}
                        >
                          {opt.label}
                        </Text>
                      </PressableScale>
                    );
                  })}
                </ScrollView>

                <Text style={[styles.label, { color: theme.ink2 }]}>Category</Text>
                {suggestion && suggestion.category !== category ? (
                  <View style={styles.chips}>
                    <PressableScale
                      hitSlop={6}
                      onPress={() => {
                        if (hapticsEnabled) Haptics.selectionAsync();
                        setCategoryTouched(true);
                        setCategory(suggestion.category);
                      }}
                      accessibilityRole="button"
                      accessibilityLabel={`Use suggested category ${suggestion.category}`}
                      style={[
                        styles.chip,
                        {
                          backgroundColor: theme.surface3,
                          borderColor: theme.accent,
                          alignSelf: 'flex-start',
                        },
                      ]}
                    >
                      <Text style={[styles.chipText, { color: theme.ink2 }]}>
                        Suggested · {suggestion.category}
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
                        hitSlop={6}
                        onPress={() => {
                          if (hapticsEnabled) Haptics.selectionAsync();
                          setCategoryTouched(true);
                          setCategory(cat);
                          if (cat === 'Income' || cat === 'Refund') {
                            setIsIncome(true);
                          } else if (cat === 'Transfer' || cat !== 'Loan') {
                            setIsIncome(false);
                          }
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
                {tx &&
                goals.some((g) => g.linkedTxIds.includes(String(tx.id))) &&
                category === 'Transfer' &&
                tx.category !== 'Transfer' ? (
                  <Text style={{ color: theme.warn, fontSize: 12, lineHeight: 16, marginTop: 6 }}>
                    Goal-linked transaction: switching to Transfer removes it from goal progress.
                  </Text>
                ) : null}

                <Text style={[styles.label, { color: theme.ink2 }]}>Note / #tag</Text>
                {recentNotes.length > 0 ? (
                  <ScrollView overScrollMode="never"
                    horizontal
                    showsHorizontalScrollIndicator={false}
                    contentContainerStyle={{ gap: 8, paddingBottom: 8 }}
                  >
                    {recentNotes.map((recentNote) => {
                      const active = note.trim() === recentNote;
                      return (
                        <PressableScale
                          key={recentNote}
                          hitSlop={6}
                          onPress={() => {
                            if (hapticsEnabled && Platform.OS !== 'web') {
                              void Haptics.selectionAsync().catch(() => {});
                            }
                            setNote(recentNote);
                          }}
                          accessibilityRole="button"
                          accessibilityLabel={`Use note ${recentNote}`}
                          accessibilityState={{ selected: active }}
                          style={[
                            styles.chip,
                            {
                              backgroundColor: active ? theme.accentTint : theme.surface3,
                              borderColor: active ? theme.accentBorder : theme.hairline,
                            },
                          ]}
                        >
                          <Text
                            style={[
                              styles.chipText,
                              { color: active ? theme.accent : theme.ink2 },
                            ]}
                          >
                            {recentNote}
                          </Text>
                        </PressableScale>
                      );
                    })}
                  </ScrollView>
                ) : null}
                <TextInput
                  value={note}
                  onChangeText={setNote}
                  placeholder="Optional note or #tag"
                  placeholderTextColor={theme.ink3}
                  maxLength={200}
                  accessibilityLabel="Transaction note"
                  style={[
                    styles.input,
                    {
                      backgroundColor: theme.surface1,
                      borderColor: theme.hairlineStrong,
                      color: theme.ink,
                    },
                  ]}
                />

                {tx.upiRef || tx.bankName ? (
                  <Text style={[styles.meta, { color: theme.ink3 }]} numberOfLines={1} ellipsizeMode="middle">
                    {[tx.bankName, tx.accountMask ? `••${tx.accountMask}` : null, tx.upiRef ? `Ref ${tx.upiRef}` : null]
                      .filter(Boolean)
                      .join(' · ')}
                  </Text>
                ) : null}

                {error ? (
                  <Text
                    accessibilityLiveRegion="polite"
                    style={[styles.errorText, { color: theme.spendOver }]}
                  >
                    {error}
                  </Text>
                ) : null}

                {tx ? (
                  <PressableScale
                    disabled={saving}
                    onPress={() => {
                      handleClose();
                      router.push({
                        pathname: '/(tabs)/split',
                        params: {
                          amount: String(tx.amountPaise / 100),
                          merchant: tx.merchant,
                        },
                      });
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Split this expense"
                    style={{
                      minHeight: 48,
                      justifyContent: 'center',
                      marginTop: Space[3],
                      paddingVertical: Space[2],
                      paddingHorizontal: Space[3],
                      borderRadius: Radius.md,
                      borderWidth: 1,
                      borderColor: theme.hairline,
                      backgroundColor: theme.surface1,
                      alignItems: 'center',
                    }}
                  >
                    <Text style={{ fontSize: 13, fontFamily: AlloFont.semiBold, color: theme.accent }}>
                      Split this expense
                    </Text>
                  </PressableScale>
                ) : null}
              </ScrollView>

              {tx.needsReview ? (
                <Text style={[styles.approveHint, { color: theme.ink3 }]}>
                  Approve keeps this transaction as-is and clears the review flag. Save applies
                  your edits above (and also clears review).
                </Text>
              ) : null}
              <View style={styles.actions}>
                  <PressableScale
                    disabled={saving}
                    onPress={handleDelete}
                    accessibilityRole="button"
                    accessibilityLabel="Delete transaction"
                    accessibilityState={{ disabled: saving, busy: saving }}
                    style={[
                      styles.deleteBtn,
                      {
                        backgroundColor: theme.surface3,
                        borderColor: theme.hairline,
                      },
                    ]}
                  >
                    <Trash size={18} color={theme.spendOver} />
                  </PressableScale>

                  {tx.needsReview ? (
                    <PressableScale
                      disabled={saving}
                      onPress={handleApprove}
                      accessibilityRole="button"
                      accessibilityLabel="Approve transaction as-is"
                      accessibilityHint="Clears the review flag without applying edits above"
                      accessibilityState={{ disabled: saving, busy: saving }}
                      containerStyle={styles.saveWrap}
                      style={[
                        styles.approveBtn,
                        { backgroundColor: theme.surface3, borderColor: theme.accentBorder },
                      ]}
                    >
                      <Text style={[styles.saveText, { color: theme.accent }]}>Approve</Text>
                    </PressableScale>
                  ) : null}

                  <PressableScale
                    disabled={saving}
                    onPress={handleSave}
                    accessibilityRole="button"
                    accessibilityLabel="Save changes"
                    accessibilityState={{ disabled: saving, busy: saving }}
                    containerStyle={styles.saveWrap}
                    style={[
                      styles.saveBtn,
                      { backgroundColor: saving ? theme.surface3 : theme.accent },
                    ]}
                  >
                    <Text style={[styles.saveText, { color: saving ? theme.ink3 : theme.accentInk }]}>
                      {saving ? 'Saving...' : 'Save Changes'}
                    </Text>
                  </PressableScale>
              </View>
            </Animated.View>
            {confirmDelete ? (
              <Animated.View
                entering={reduced ? undefined : FadeIn.duration(180)}
                style={styles.confirmWrap}
                accessibilityViewIsModal
              >
                <Pressable
                  style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
                  onPress={() => setConfirmDelete(false)}
                  accessibilityRole="button"
                  accessibilityLabel="Dismiss delete confirmation"
                />
                <View
                  style={[
                    styles.confirmCard,
                    {
                      backgroundColor: theme.surface2,
                      borderColor: theme.hairlineStrong,
                      borderTopColor: theme.specularTop,
                    },
                  ]}
                >
                  <Text
                    accessibilityRole="header"
                    style={[styles.confirmTitle, { color: theme.ink }]}
                  >
                    Delete Transaction?
                  </Text>
                  <Text style={[styles.confirmBody, { color: theme.ink2 }]}>
                    This removes the transaction from your ledger. You can undo within 4 seconds.
                  </Text>
                  <View style={styles.confirmActions}>
                    <PressableScale
                      onPress={() => setConfirmDelete(false)}
                      disabled={saving}
                      accessibilityRole="button"
                      accessibilityLabel="Cancel delete"
                      style={[styles.confirmBtn, { backgroundColor: theme.surface3 }]}
                    >
                      <Text style={[styles.confirmBtnText, { color: theme.ink }]}>Cancel</Text>
                    </PressableScale>
                    <PressableScale
                      onPress={() => void performDelete()}
                      disabled={saving}
                      accessibilityRole="button"
                      accessibilityLabel="Confirm delete"
                      style={[styles.confirmBtn, { backgroundColor: theme.spendOver }]}
                    >
                      <Text style={[styles.confirmBtnText, { color: theme.spendOverInk }]}>
                        Delete
                      </Text>
                    </PressableScale>
                  </View>
                </View>
              </Animated.View>
            ) : null}
          </KeyboardAvoidingView>
        ) : null}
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
  amountInput: {
    minWidth: 140,
    minHeight: 48,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 12,
    fontSize: 20,
    fontFamily: AlloFont.bold,
    letterSpacing: -0.4,
    marginTop: 4,
    fontVariant: ['tabular-nums'],
  },
  amountCaption: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginTop: 2,
  },
  approveHint: {
    fontSize: 11,
    lineHeight: 15,
    fontFamily: AlloFont.medium,
    marginBottom: 8,
  },
  approveBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 16,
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
    marginBottom: 14,
  },
  chips: {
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
  meta: {
    fontSize: 11,
    marginBottom: 14,
  },
  errorText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginBottom: 10,
  },
  actions: {
    flexDirection: 'row',
    gap: 10,
    marginTop: 4,
  },
  deleteBtn: {
    width: 48,
    height: 48,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  saveWrap: {
    flex: 1,
  },
  saveBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 20,
  },
  saveText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
  confirmWrap: {
    ...StyleSheet.absoluteFill,
    justifyContent: 'center',
    alignItems: 'center',
    padding: Space[5],
  },
  confirmCard: {
    width: '100%',
    maxWidth: 360,
    borderRadius: Radius.xl,
    borderWidth: 1,
    padding: Space[5],
    gap: Space[3],
  },
  confirmTitle: {
    fontSize: 17,
    fontFamily: AlloFont.bold,
  },
  confirmBody: {
    fontSize: 14,
    lineHeight: 20,
  },
  confirmActions: {
    flexDirection: 'row',
    gap: Space[2],
    marginTop: Space[2],
  },
  confirmBtn: {
    flex: 1,
    minHeight: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: Space[4],
  },
  confirmBtnText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
