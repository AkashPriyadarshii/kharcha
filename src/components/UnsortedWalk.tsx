import React, { useEffect, useMemo, useState } from 'react';
import { Modal, Platform, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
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
import type { IconProps } from 'phosphor-react-native';
import { AirplaneTilt } from 'phosphor-react-native/src/icons/AirplaneTilt';
import { Basket } from 'phosphor-react-native/src/icons/Basket';
import { Car } from 'phosphor-react-native/src/icons/Car';
import { Coffee } from 'phosphor-react-native/src/icons/Coffee';
import { ForkKnife } from 'phosphor-react-native/src/icons/ForkKnife';
import { Heartbeat } from 'phosphor-react-native/src/icons/Heartbeat';
import { Receipt } from 'phosphor-react-native/src/icons/Receipt';
import { Repeat } from 'phosphor-react-native/src/icons/Repeat';
import { ShoppingBag } from 'phosphor-react-native/src/icons/ShoppingBag';
import { Tag } from 'phosphor-react-native/src/icons/Tag';
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore } from '../store/useKharchaStore';
import { SPRING, SPRING_DURATION, TIMING } from '../theme/motion';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { buildCategoryModel, suggestFor } from '../utils/categorySuggestion';
import { visibleCategories } from '../utils/categoryRegistry';
import { formatDateDefault } from '../utils/dateFormat';
import { formatPaise } from '../utils/money';
import {
  resolveCategoryIconKey,
  resolveMerchantLabel,
  type CategoryIconKey,
} from '../utils/merchantDisplay';
import { selectUnsortedQueue } from '../utils/unsorted';
import { PressableScale } from './PressableScale';

const CATEGORY_ICONS: Partial<Record<CategoryIconKey, React.ComponentType<IconProps>>> = {
  coffee: Coffee,
  food: ForkKnife,
  groceries: Basket,
  transport: Car,
  travel: AirplaneTilt,
  subscriptions: Repeat,
  bills: Receipt,
  health: Heartbeat,
  shopping: ShoppingBag,
  other: Tag,
};

interface Props {
  visible: boolean;
  onClose: () => void;
}

export function UnsortedWalk({ visible, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const transactions = useKharchaStore((s) => s.transactions);
  const categories = useKharchaStore((s) => s.categories);
  const updateTx = useKharchaStore((s) => s.updateTx);
  const softDeleteTx = useKharchaStore((s) => s.softDeleteTx);
  const resolveMerchantAlias = useKharchaStore((s) => s.resolveMerchantAlias);
  // Resolver reads live state; subscribe to the map so a learned alias
  // refreshes the card on the next render.
  useKharchaStore((s) => s.merchantAliases);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();

  const [doneIds, setDoneIds] = useState<ReadonlySet<number>>(new Set());
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const translateY = useSharedValue(0);
  const sheetHeight = useSharedValue(400);

  // Fresh walk each open: handled/skipped rows from a prior session re-queue.
  const [prevVisible, setPrevVisible] = useState(false);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setDoneIds(new Set());
      setBusy(false);
      setError(null);
    }
  }

  const queue = useMemo(() => selectUnsortedQueue(transactions), [transactions]);
  const remaining = useMemo(
    () => queue.filter((tx) => !doneIds.has(tx.id)),
    [queue, doneIds],
  );
  const current = remaining[0] ?? null;
  const processedOutside = useMemo(() => {
    const queuedIds = new Set(queue.map((tx) => tx.id));
    let count = 0;
    for (const id of doneIds) {
      if (!queuedIds.has(id)) count += 1;
    }
    return count;
  }, [queue, doneIds]);
  const total = queue.length + processedOutside;
  const progress = current ? `${total - remaining.length + 1} of ${total}` : null;

  const handleClose = () => {
    if (busy) return;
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
    .enabled(!busy)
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

  const markDone = (id: number) => {
    setDoneIds((prev) => {
      if (prev.has(id)) return prev;
      const next = new Set(prev);
      next.add(id);
      return next;
    });
  };

  const pickCategory = async (category: string) => {
    if (!current || busy) return;
    const tx = current;
    setBusy(true);
    setError(null);
    try {
      await updateTx(tx.id, tx.merchant, category, tx.note);
      if (hapticsEnabled && Platform.OS !== 'web') {
        void Haptics.selectionAsync().catch(() => {});
      }
      markDone(tx.id);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save category');
    } finally {
      setBusy(false);
    }
  };

  const notAnExpense = async () => {
    if (!current || busy) return;
    const tx = current;
    setBusy(true);
    setError(null);
    try {
      await softDeleteTx(tx.id);
      if (hapticsEnabled && Platform.OS !== 'web') {
        void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Warning).catch(() => {});
      }
      markDone(tx.id);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to remove transaction');
    } finally {
      setBusy(false);
    }
  };

  const skip = () => {
    if (!current || busy) return;
    setError(null);
    markDone(current.id);
  };

  const visibleNames = useMemo(
    () => visibleCategories(categories).map((e) => e.name),
    [categories],
  );
  const pickerCategories = useMemo(() => {
    const picker = [...visibleNames];
    if (current && !picker.includes(current.category)) picker.push(current.category);
    return picker;
  }, [visibleNames, current]);

  // Hint only in this explicit-tap walk: highlight the suggested chip, never auto-apply.
  // The suggester only sees picker-visible names: a hidden current.category
  // appended above for display must not become a suggestable category.
  const categoryModel = useMemo(() => buildCategoryModel(transactions), [transactions]);
  const suggestion = useMemo(
    () =>
      current
        ? suggestFor(
            {
              merchant: current.merchant,
              amountPaise: current.amountPaise,
              isIncome: current.isIncome,
            },
            categoryModel,
            visibleNames,
          )
        : null,
    [current, categoryModel, visibleNames],
  );

  const currentMerchantLabel = current ? resolveMerchantLabel(current) : '';
  const aliasedMerchant = current ? resolveMerchantAlias(current.merchant) : null;
  const displayMerchant = aliasedMerchant ?? currentMerchantLabel;
  const currentIconKey = current ? resolveCategoryIconKey(current.category, current.merchant) : 'other';
  const CurrentIcon = CATEGORY_ICONS[currentIconKey] ?? Tag;
  const amountLabel = current
    ? stealth
      ? '••••'
      : formatPaise(current.amountPaise)
    : '';

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType="none"
      onRequestClose={handleClose}
    >
      <GestureHandlerRootView style={styles.flex}>
        <View style={styles.backdropWrap}>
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
                  <View>
                    <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
                      Unsorted expenses
                    </Text>
                    {progress ? (
                      <Text style={[styles.progress, { color: theme.ink3 }]}>{progress}</Text>
                    ) : null}
                  </View>
                  <PressableScale
                    onPress={handleClose}
                    disabled={busy}
                    hitSlop={6}
                    accessibilityRole="button"
                    accessibilityLabel="Close unsorted walk"
                    style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <X size={18} color={theme.ink2} />
                  </PressableScale>
                </View>
              </View>
            </GestureDetector>

            {!current ? (
              <View style={styles.empty}>
                <Text accessibilityRole="header" style={[styles.emptyTitle, { color: theme.ink }]}>
                  All caught up
                </Text>
                <Text style={[styles.emptyBody, { color: theme.ink2 }]}>
                  No expenses need a category.
                </Text>
                <PressableScale
                  onPress={handleClose}
                  disabled={busy}
                  hitSlop={6}
                  accessibilityRole="button"
                  accessibilityLabel="Done"
                  style={[styles.doneBtn, { backgroundColor: theme.accent }]}
                >
                  <Text style={[styles.doneText, { color: theme.accentInk }]}>Done</Text>
                </PressableScale>
              </View>
            ) : (
              <>
                <View
                  style={[
                    styles.card,
                    { backgroundColor: theme.surface1, borderColor: theme.hairline },
                  ]}
                >
                  <View style={[styles.cardIcon, { backgroundColor: theme.surface3 }]}>
                    <CurrentIcon size={20} color={theme.ink2} weight="duotone" />
                  </View>
                  <View style={styles.cardMain}>
                    <Text
                      style={[styles.merchant, { color: theme.ink }]}
                      numberOfLines={2}
                      accessibilityLabel={
                        aliasedMerchant && aliasedMerchant !== currentMerchantLabel
                          ? `${displayMerchant}, ${currentMerchantLabel}`
                          : undefined
                      }
                    >
                      {displayMerchant}
                    </Text>
                    <Text style={[styles.meta, { color: theme.ink3 }]} numberOfLines={1}>
                      {formatDateDefault(current.timestampMs, dateFormat)} · {current.category}
                    </Text>
                  </View>
                  <Text
                    style={[styles.amount, { color: theme.ink }]}
                    accessibilityLabel={stealth ? 'Amount hidden' : `Amount ${amountLabel}`}
                  >
                    {amountLabel}
                  </Text>
                </View>
                {current.needsReview ? (
                  <Text style={[styles.reviewHint, { color: theme.warn }]}>Needs review</Text>
                ) : null}

                <Text style={[styles.label, { color: theme.ink2 }]}>What was this?</Text>
                <ScrollView
                  style={styles.gridScroll}
                  overScrollMode="never"
                  bounces={false}
                  showsVerticalScrollIndicator={false}
                  accessibilityLabel="Categories"
                >
                <View style={styles.grid}>
                  {pickerCategories.map((cat) => {
                    const Icon = CATEGORY_ICONS[resolveCategoryIconKey(cat)] ?? Tag;
                    const isSuggested = suggestion?.category === cat;
                    return (
                      <PressableScale
                        key={cat}
                        disabled={busy}
                        hitSlop={4}
                        onPress={() => void pickCategory(cat)}
                        accessibilityRole="button"
                        accessibilityLabel={`Categorize as ${cat}${isSuggested ? ', suggested' : ''}`}
                        accessibilityState={{ disabled: busy, busy }}
                        style={[
                          styles.chip,
                          {
                            backgroundColor: theme.surface3,
                            borderColor: isSuggested ? theme.accent : theme.hairline,
                          },
                        ]}
                      >
                        <Icon size={16} color={theme.ink2} weight="duotone" />
                        <Text style={[styles.chipText, { color: theme.ink2 }]}>{cat}</Text>
                      </PressableScale>
                    );
                  })}
                </View>
                </ScrollView>

                {error ? (
                  <Text
                    accessibilityLiveRegion="polite"
                    style={[styles.errorText, { color: theme.spendOver }]}
                  >
                    {error}
                  </Text>
                ) : null}

                <View style={styles.actions}>
                  <PressableScale
                    disabled={busy}
                    hitSlop={6}
                    onPress={() => void notAnExpense()}
                    accessibilityRole="button"
                    accessibilityLabel="Not an expense"
                    accessibilityState={{ disabled: busy, busy }}
                    style={[
                      styles.actionBtn,
                      { backgroundColor: theme.surface3, borderColor: theme.hairline },
                    ]}
                  >
                    <Text style={[styles.actionText, { color: theme.spendOver }]}>Not an expense</Text>
                  </PressableScale>
                  <PressableScale
                    disabled={busy}
                    hitSlop={6}
                    onPress={skip}
                    accessibilityRole="button"
                    accessibilityLabel="Skip this expense"
                    accessibilityState={{ disabled: busy }}
                    style={[
                      styles.actionBtn,
                      { backgroundColor: theme.surface3, borderColor: theme.hairline },
                    ]}
                  >
                    <Text style={[styles.actionText, { color: theme.ink2 }]}>Skip</Text>
                  </PressableScale>
                </View>
              </>
            )}
          </Animated.View>
        </View>
      </GestureHandlerRootView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  backdropWrap: { flex: 1, justifyContent: 'flex-end' },
  backdrop: { ...StyleSheet.absoluteFill },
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
  progress: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginTop: 2,
    fontVariant: ['tabular-nums'],
  },
  closeBtn: {
    width: 40,
    height: 40,
    borderRadius: 20,
    alignItems: 'center',
    justifyContent: 'center',
  },
  card: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    borderWidth: 1,
    borderRadius: Radius.md,
    padding: Space[4],
  },
  cardIcon: {
    width: 44,
    height: 44,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  cardMain: { flex: 1, minWidth: 0 },
  merchant: {
    fontSize: 16,
    fontFamily: AlloFont.semiBold,
    letterSpacing: -0.2,
  },
  meta: { fontSize: 12, fontFamily: AlloFont.medium, marginTop: 2 },
  amount: {
    fontSize: 17,
    fontFamily: AlloFont.bold,
    letterSpacing: -0.3,
    fontVariant: ['tabular-nums'],
  },
  reviewHint: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
    marginTop: Space[2],
  },
  label: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginTop: Space[4],
    marginBottom: Space[2],
  },
  gridScroll: {
    flexShrink: 1,
    minHeight: 0,
    maxHeight: 320,
  },
  grid: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: Space[2],
  },
  chip: {
    minHeight: 44,
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[2],
    paddingHorizontal: 14,
    borderRadius: Radius.pill,
    borderWidth: 1,
  },
  chipText: { fontSize: 13, fontFamily: AlloFont.semiBold },
  errorText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginTop: Space[3],
  },
  actions: {
    flexDirection: 'row',
    gap: Space[2],
    marginTop: Space[4],
  },
  actionBtn: {
    flex: 1,
    minHeight: 48,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: Space[3],
  },
  actionText: { fontSize: 14, fontFamily: AlloFont.semiBold },
  empty: { alignItems: 'center', paddingVertical: Space[5], gap: Space[2] },
  emptyTitle: { fontSize: 18, fontFamily: AlloFont.bold },
  emptyBody: { fontSize: 14, fontFamily: AlloFont.regular, textAlign: 'center' },
  doneBtn: {
    minHeight: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: Space[6],
    marginTop: Space[3],
  },
  doneText: { fontSize: 14, fontFamily: AlloFont.bold },
});
