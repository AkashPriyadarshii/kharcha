import React, { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import {
  type AccessibilityActionEvent,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import * as Haptics from 'expo-haptics';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { scheduleOnRN } from 'react-native-worklets';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import { SPRING, SPRING_DURATION, TIMING } from '../theme/motion';
import AsyncStorage from '@react-native-async-storage/async-storage';
import type { IconProps } from 'phosphor-react-native';
import { AirplaneTilt } from 'phosphor-react-native/src/icons/AirplaneTilt';
import { ArrowsLeftRight } from 'phosphor-react-native/src/icons/ArrowsLeftRight';
import { ArrowUUpLeft } from 'phosphor-react-native/src/icons/ArrowUUpLeft';
import { Basket } from 'phosphor-react-native/src/icons/Basket';
import { Car } from 'phosphor-react-native/src/icons/Car';
import { Check } from 'phosphor-react-native/src/icons/Check';
import { Coffee } from 'phosphor-react-native/src/icons/Coffee';
import { CreditCard } from 'phosphor-react-native/src/icons/CreditCard';
import { ForkKnife } from 'phosphor-react-native/src/icons/ForkKnife';
import { HandCoins } from 'phosphor-react-native/src/icons/HandCoins';
import { Heartbeat } from 'phosphor-react-native/src/icons/Heartbeat';
import { Money } from 'phosphor-react-native/src/icons/Money';
import { QrCode } from 'phosphor-react-native/src/icons/QrCode';
import { Receipt } from 'phosphor-react-native/src/icons/Receipt';
import { Repeat } from 'phosphor-react-native/src/icons/Repeat';
import { ShoppingBag } from 'phosphor-react-native/src/icons/ShoppingBag';
import { Tag } from 'phosphor-react-native/src/icons/Tag';
import { TrendUp } from 'phosphor-react-native/src/icons/TrendUp';
import { Warning } from 'phosphor-react-native/src/icons/Warning';
import type { KharchaTransaction } from '../../modules/kharcha-engine';
import { PressableScale } from './PressableScale';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, type ThemeTokens, Type } from '../theme/tokens';
import {
  type CategoryIconKey,
  formatPaymentMethodLabel,
  resolveCategoryIconKey,
  resolveCornerBadgeKind,
  resolveMerchantLabel,
} from '../utils/merchantDisplay';
import { formatDateDefault, type DateFormatPref } from '../utils/dateFormat';
import {
  formatPaise,
  getNumberGroupingConfig,
  subscribeNumberGroupingConfig,
} from '../utils/money';

type CategoryVisual = {
  Icon: React.ComponentType<IconProps>;
  tone: (theme: ThemeTokens) => { fg: string; bg: string };
};

function hexTint(hex: string, alpha: number): string {
  if (!hex.startsWith('#') || hex.length !== 7) return hex;
  const r = parseInt(hex.slice(1, 3), 16);
  const g = parseInt(hex.slice(3, 5), 16);
  const b = parseInt(hex.slice(5, 7), 16);
  return `rgba(${r}, ${g}, ${b}, ${alpha})`;
}

const makeTone =
  (pick: (theme: ThemeTokens) => string) =>
  (theme: ThemeTokens) => {
    const fg = pick(theme);
    return { fg, bg: hexTint(fg, 0.14) };
  };

const CATEGORY_VISUALS: Record<CategoryIconKey, CategoryVisual> = {
  coffee: { Icon: Coffee, tone: makeTone((t) => t.ringColors[2]) },
  food: { Icon: ForkKnife, tone: makeTone((t) => t.ringColors[2]) },
  groceries: { Icon: Basket, tone: makeTone((t) => t.ringColors[0]) },
  transport: { Icon: Car, tone: makeTone((t) => t.ringColors[1]) },
  travel: { Icon: AirplaneTilt, tone: makeTone((t) => t.ringColors[1]) },
  subscriptions: { Icon: Repeat, tone: makeTone((t) => t.ringColors[4]) },
  bills: { Icon: Receipt, tone: makeTone((t) => t.ringColors[2]) },
  health: { Icon: Heartbeat, tone: makeTone((t) => t.ringColors[3]) },
  shopping: { Icon: ShoppingBag, tone: makeTone((t) => t.ringColors[4]) },
  transfer: { Icon: ArrowsLeftRight, tone: makeTone((t) => t.ringColors[1]) },
  refund: { Icon: ArrowUUpLeft, tone: makeTone((t) => t.income) },
  loan: { Icon: HandCoins, tone: makeTone((t) => t.ringColors[3]) },
  income: { Icon: TrendUp, tone: makeTone((t) => t.income) },
  cash: { Icon: Money, tone: makeTone((t) => t.ringColors[0]) },
  other: { Icon: Tag, tone: (t) => ({ fg: t.ink2, bg: t.surface2 }) },
};

function relativeTime(ts: number, dateFormat: DateFormatPref): string {
  const diffMs = Date.now() - ts;
  if (diffMs < 60_000) return 'Just now';
  const mins = Math.floor(diffMs / 60_000);
  if (mins < 60) return `${mins}m ago`;
  const hrs = Math.floor(diffMs / 3_600_000);
  if (hrs < 24) return `${hrs}h ago`;
  const days = Math.floor(diffMs / 86_400_000);
  if (days === 1) return 'Yesterday';
  return formatDateDefault(ts, dateFormat);
}

// Custom swipe row (replaces RNGH Swipeable): Swipeable's pan has
// activeOffsetX but no failOffsetY, so a slow vertical/diagonal drag stays in
// CANDIDATE for the whole gesture and starves the parent scroll. Our pan
// declares failOffsetY: vertical intent wins instantly, horizontal intent
// (>14dp before any vertical drift) wins the swipe. Partial swipe only
// REVEALS the action panel (Apple pattern); execution is always an explicit
// button tap — there is no distance/flick threshold that deletes.
const OPEN_WIDTH = 88;
const OPEN_THRESHOLD = 48;

// One-time swipe hint: shown under the first row to claim it until any row
// is swiped (or the hint itself is tapped), persisted in AsyncStorage.
const SWIPE_HINT_KEY = 'kharcha-swipe-hint-seen-v1';
let swipeHintSeen = false;
let swipeHintReady = false;
let swipeHintClaimedId: number | null = null;
const swipeHintListeners = new Set<() => void>();
function notifySwipeHintListeners() {
  swipeHintListeners.forEach((cb) => cb());
}
function subscribeSwipeHint(cb: () => void) {
  swipeHintListeners.add(cb);
  return () => {
    swipeHintListeners.delete(cb);
  };
}
function getSwipeHintSeen() {
  return swipeHintSeen;
}
function dismissSwipeHint() {
  if (swipeHintSeen) return;
  swipeHintSeen = true;
  swipeHintReady = true;
  notifySwipeHintListeners();
  AsyncStorage.setItem(SWIPE_HINT_KEY, '1').catch(() => {});
}
AsyncStorage.getItem(SWIPE_HINT_KEY)
  .then((v) => {
    swipeHintReady = true;
    if (v === '1') {
      swipeHintSeen = true;
      notifySwipeHintListeners();
    }
  })
  .catch(() => {
    swipeHintReady = true;
  });

let activeCloseSwipe: (() => void) | null = null;

interface Props {
  tx: KharchaTransaction;
  theme: ThemeTokens;
  stealth: boolean;
  isLast?: boolean;
  selected?: boolean;
  onPress?: (tx: KharchaTransaction) => void;
  onLongPress?: (tx: KharchaTransaction) => void;
  onDelete?: (id: number) => void;
  onApprove?: (id: number) => void;
  onSplit?: (tx: KharchaTransaction) => void;
}

// Ref forwards to the row PressableScale (Wave C2 C4-call-sites) so list
// hosts can capture the tapped row as a TransactionEditModal trigger.
export const TransactionRow = React.memo(
  React.forwardRef<React.ElementRef<typeof PressableScale>, Props>(function TransactionRow(
    {
      tx,
      theme,
      stealth,
      isLast = false,
      selected = false,
      onPress,
      onLongPress,
      onDelete,
      onApprove,
      onSplit,
    }: Props,
    ref,
  ) {
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const resolveMerchantAlias = useKharchaStore((s) => s.resolveMerchantAlias);
  // The resolver reads live state, so its stable identity alone would not
  // refresh memoized rows when an alias is learned; subscribe to the map.
  useKharchaStore((s) => s.merchantAliases);
  // Grouping is module state, not a prop/store field on this row; subscribing
  // here makes the memoized row re-render (bypassing memo props) when the
  // preference flips, and the value feeds formatPaise below.
  const numberGrouping = useSyncExternalStore(
    subscribeNumberGroupingConfig,
    getNumberGroupingConfig,
    getNumberGroupingConfig,
  );
  const reduced = useReducedMotion();
  const translateX = useSharedValue(0);
  const startX = useSharedValue(0);
  const isOpenRef = useRef(false);
  const endedRef = useRef(false);
  const [panelOpen, setPanelOpen] = useState(false);
  const closeRef = useRef<() => void>(() => {});

  const closeSwipe = useCallback(() => {
    isOpenRef.current = false;
    setPanelOpen(false);
    translateX.set((reduced ? withTiming(0, { duration: TIMING.pressMs }) : withSpring(0, SPRING.snap)));
    if (activeCloseSwipe === closeRef.current) {
      activeCloseSwipe = null;
    }
  }, [reduced, translateX]);
  closeRef.current = closeSwipe;

  useEffect(() => {
    translateX.set(0);
    isOpenRef.current = false;
    setPanelOpen(false);
    return () => {
      if (activeCloseSwipe === closeRef.current) {
        activeCloseSwipe = null;
      }
    };
  }, [tx.id, selected, translateX]);

  const handlePress = useCallback(() => {
    if (isOpenRef.current) {
      closeSwipe();
      return;
    }
    onPress?.(tx);
  }, [closeSwipe, onPress, tx]);

  const handleLongPress = useCallback(() => {
    onLongPress?.(tx);
  }, [onLongPress, tx]);

  // Swipe-only actions must also be reachable without a gesture: VoiceOver and
  // TalkBack users cannot swipe a row sideways, so expose approve/split/delete
  // through the accessibility actions rotor instead.
  const accessibilityActions = useMemo(() => {
    const actions: { name: string; label: string }[] = [];
    if (tx.needsReview && onApprove) actions.push({ name: 'approve', label: 'Approve transaction' });
    if (onSplit) actions.push({ name: 'split', label: 'Split transaction' });
    if (onDelete) actions.push({ name: 'delete', label: 'Delete transaction' });
    return actions.length > 0 ? actions : undefined;
  }, [onApprove, onDelete, onSplit, tx.needsReview]);

  const handleAccessibilityAction = useCallback(
    (event: AccessibilityActionEvent) => {
      switch (event.nativeEvent.actionName) {
        case 'delete':
          onDelete?.(tx.id);
          break;
        case 'approve':
          onApprove?.(tx.id);
          break;
        case 'split':
          onSplit?.(tx);
          break;
        default:
          break;
      }
    },
    [onDelete, onApprove, onSplit, tx]
  );

  const handleDeletePress = useCallback(() => {
    closeSwipe();
    onDelete?.(tx.id);
  }, [closeSwipe, onDelete, tx.id]);

  const handleApprovePress = useCallback(() => {
    closeSwipe();
    onApprove?.(tx.id);
  }, [closeSwipe, onApprove, tx.id]);

  const handleSplitPress = useCallback(() => {
    closeSwipe();
    onSplit?.(tx);
  }, [closeSwipe, onSplit, tx]);

  const hasLeftAction = Boolean((tx.needsReview && onApprove) || onSplit);

  const renderLeftActions = useCallback(() => {
    if (tx.needsReview && onApprove) {
      return (
        <Pressable
          onPress={handleApprovePress}
          accessibilityRole="button"
          accessibilityLabel="Approve transaction"
          style={[styles.deleteAction, styles.panelFill, { backgroundColor: theme.income }]}
        >
          <Text style={[styles.deleteActionText, { color: theme.accentInk }]}>Approve</Text>
        </Pressable>
      );
    }
    if (onSplit) {
      return (
        <Pressable
          onPress={handleSplitPress}
          accessibilityRole="button"
          accessibilityLabel="Split transaction"
          style={[styles.deleteAction, styles.panelFill, { backgroundColor: theme.accent }]}
        >
          <Text style={[styles.deleteActionText, { color: theme.accentInk }]}>Split</Text>
        </Pressable>
      );
    }
    return null;
  }, [
    handleApprovePress,
    handleSplitPress,
    onApprove,
    onSplit,
    theme.accent,
    theme.accentInk,
    theme.income,
    tx.needsReview,
  ]);

  const rowAnimStyle = useAnimatedStyle(() => ({
    transform: [{ translateX: translateX.get() }],
  }));
  const leftPanelStyle = useAnimatedStyle(() => ({
    opacity: translateX.get() > 0 ? 1 : 0,
  }));
  const rightPanelStyle = useAnimatedStyle(() => ({
    opacity: translateX.get() < 0 ? 1 : 0,
  }));

  const swipeHintSeenNow = useSyncExternalStore(
    subscribeSwipeHint,
    getSwipeHintSeen,
    () => false,
  );
  if (!swipeHintSeenNow && swipeHintReady && swipeHintClaimedId === null) {
    swipeHintClaimedId = tx.id;
  }
  const showSwipeHint =
    !swipeHintSeenNow &&
    swipeHintReady &&
    swipeHintClaimedId === tx.id &&
    Boolean(onDelete || hasLeftAction);

  const handleSwipeOpened = useCallback(() => {
    dismissSwipeHint();
    if (activeCloseSwipe && activeCloseSwipe !== closeRef.current) {
      activeCloseSwipe();
    }
    activeCloseSwipe = closeRef.current;
    isOpenRef.current = true;
    setPanelOpen(true);
    if (hapticsEnabled && Platform.OS !== 'web') {
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => {});
    }
  }, [hapticsEnabled]);

  const swipeGesture = React.useMemo(
    () =>
      Gesture.Pan()
        .activeOffsetX([onDelete ? -14 : -100000, hasLeftAction ? 14 : 100000])
        .failOffsetY([-12, 12])
        .onBegin(() => {
          endedRef.current = false;
          startX.set(translateX.get());
        })
        .onUpdate((e) => {
          const raw = startX.get() + e.translationX;
          let tx = raw;
          if (raw > 0) {
            tx = !hasLeftAction
              ? 0
              : raw <= OPEN_WIDTH
                ? raw
                : Math.min(OPEN_WIDTH + (raw - OPEN_WIDTH) / 8, 150);
          } else if (raw < 0) {
            tx = !onDelete
              ? 0
              : raw >= -OPEN_WIDTH
                ? raw
                : Math.max(-OPEN_WIDTH + (raw + OPEN_WIDTH) / 8, -120);
          }
          translateX.set(tx);
        })
        .onEnd((e) => {
          endedRef.current = true;
          const tx = translateX.get();
          const velocity = Math.max(-2000, Math.min(2000, e.velocityX));
          if (tx < -OPEN_THRESHOLD && onDelete) {
            translateX.set((reduced ? withTiming(-OPEN_WIDTH, { duration: TIMING.pressMs }) : withSpring(-OPEN_WIDTH, { ...SPRING_DURATION.row, velocity })));
            scheduleOnRN(handleSwipeOpened);
          } else if (tx > OPEN_THRESHOLD && hasLeftAction) {
            translateX.set((reduced ? withTiming(OPEN_WIDTH, { duration: TIMING.pressMs }) : withSpring(OPEN_WIDTH, { ...SPRING_DURATION.row, velocity })));
            scheduleOnRN(handleSwipeOpened);
          } else {
            translateX.set((reduced ? withTiming(0, { duration: TIMING.pressMs }) : withSpring(0, { ...SPRING_DURATION.row, velocity })));
            scheduleOnRN(closeSwipe);
          }
        })
        .onFinalize((e) => {
          if (endedRef.current) return;
          const tx = translateX.get();
          const velocity = Math.max(-2000, Math.min(2000, e.velocityX));
          if (tx < -OPEN_THRESHOLD && onDelete) {
            translateX.set((reduced ? withTiming(-OPEN_WIDTH, { duration: TIMING.pressMs }) : withSpring(-OPEN_WIDTH, { ...SPRING_DURATION.row, velocity })));
            scheduleOnRN(handleSwipeOpened);
          } else if (tx > OPEN_THRESHOLD && hasLeftAction) {
            translateX.set((reduced ? withTiming(OPEN_WIDTH, { duration: TIMING.pressMs }) : withSpring(OPEN_WIDTH, { ...SPRING_DURATION.row, velocity })));
            scheduleOnRN(handleSwipeOpened);
          } else {
            translateX.set((reduced ? withTiming(0, { duration: TIMING.pressMs }) : withSpring(0, { ...SPRING_DURATION.row, velocity })));
            scheduleOnRN(closeSwipe);
          }
        }),
    [closeSwipe, handleSwipeOpened, hasLeftAction, onDelete, reduced, startX, translateX]
  );

  const merchantLabel = resolveMerchantLabel(tx);
  const aliasedMerchant = resolveMerchantAlias(tx.merchant);
  const displayMerchant = aliasedMerchant ?? merchantLabel;
  const iconKey = resolveCategoryIconKey(tx.category, tx.merchant);
  const visual = Object.hasOwn(CATEGORY_VISUALS, iconKey)
    ? CATEGORY_VISUALS[iconKey]
    : CATEGORY_VISUALS.other;
  const iconTone = tx.isIncome
    ? { fg: theme.income, bg: theme.accentTint }
    : visual.tone(theme);
  const CategoryIcon = visual.Icon;
  const cornerBadge = resolveCornerBadgeKind(tx);
  const rowBg = selected ? theme.surface2 : theme.surface1;

  const method = formatPaymentMethodLabel(tx.paymentMethod, tx.sender);
  const sub = [tx.category, relativeTime(tx.timestampMs, dateFormat), tx.bankName || method]
    .filter(Boolean)
    .join(' · ');
  const priceText = stealth
    ? '••••'
    : tx.isIncome
      ? `+${formatPaise(tx.amountPaise, false, numberGrouping)}`
      : formatPaise(tx.amountPaise, false, numberGrouping);

  const rowContent = (
    <PressableScale
      ref={ref}
      pressFeedback="tint"
      tintColor={theme.accentTint}
      onPress={onPress ? handlePress : undefined}
      onLongPress={onLongPress ? handleLongPress : undefined}
      accessibilityRole="button"
      accessibilityState={{ selected }}
      accessibilityLabel={`${displayMerchant}${aliasedMerchant && aliasedMerchant !== merchantLabel ? `, ${merchantLabel}` : ''}, ${tx.category}, ${priceText}${tx.needsReview ? ', Needs review' : ''}`}
      accessibilityActions={accessibilityActions}
      onAccessibilityAction={accessibilityActions ? handleAccessibilityAction : undefined}
      style={[
        styles.row,
        { backgroundColor: rowBg },
        !isLast && { borderBottomWidth: StyleSheet.hairlineWidth, borderBottomColor: theme.hairline },
      ]}
    >
      <View style={styles.avatarWrap}>
        <View
          style={[
            styles.avatar,
            {
              backgroundColor: selected ? theme.accent : iconTone.bg,
              borderColor: selected || tx.isIncome ? 'transparent' : theme.hairline,
            },
          ]}
        >
          {selected ? (
            <Check size={18} color={theme.accentInk} weight="bold" />
          ) : (
            <CategoryIcon size={19} color={iconTone.fg} weight="duotone" />
          )}
        </View>
        {!selected && cornerBadge ? (
          <View
            style={[
              styles.cornerBadge,
              {
                backgroundColor: cornerBadge === 'review' ? theme.warn : theme.surface3,
                borderColor: rowBg,
              },
            ]}
          >
            {cornerBadge === 'review' ? (
              <Warning size={9} color={theme.warnInk} weight="bold" />
            ) : cornerBadge === 'upi' ? (
              <QrCode size={9} color={theme.ink} weight="bold" />
            ) : (
              <CreditCard size={9} color={theme.ink} weight="bold" />
            )}
          </View>
        ) : null}
      </View>

      <View style={styles.mid}>
        <Text style={[Type.rowTitle, { color: theme.ink }]} numberOfLines={2} ellipsizeMode="tail">
          {displayMerchant}
        </Text>
        <Text style={[Type.rowSub, { color: theme.ink2, marginTop: 2 }]} numberOfLines={2} ellipsizeMode="tail">
          {sub}
        </Text>
      </View>

      <View style={styles.right}>
        <Text
          numberOfLines={1}
          ellipsizeMode="tail"
          style={[
            Type.amount,
            { color: tx.isIncome ? theme.income : theme.ink, fontVariant: ['tabular-nums'] },
          ]}
        >
          {priceText}
        </Text>
        {cornerBadge ? (
          <View
            style={[
              styles.methodChip,
              {
                backgroundColor: cornerBadge === 'review' ? theme.accentTint : theme.surface3,
                borderColor: cornerBadge === 'review' ? theme.accentBorder : theme.hairline,
              },
            ]}
          >
            <Text
              style={[
                styles.methodChipText,
                { color: cornerBadge === 'review' ? theme.accent : theme.ink2 },
              ]}
            >
              {cornerBadge === 'review' ? 'Review' : cornerBadge === 'upi' ? 'UPI' : 'Card'}
            </Text>
          </View>
        ) : null}
      </View>
    </PressableScale>
  );

  const swipeHintEl = showSwipeHint ? (
    <Pressable
      onPress={dismissSwipeHint}
      accessibilityRole="button"
      accessibilityLabel="Dismiss swipe hint"
      style={[styles.swipeHint, { backgroundColor: theme.surface2 }]}
    >
      <Text style={[styles.swipeHintText, { color: theme.ink3 }]}>
        Swipe a row for actions · tap to edit
      </Text>
    </Pressable>
  ) : null;

  if ((!onDelete && !hasLeftAction) || selected) {
    return swipeHintEl ? (
      <View>
        {rowContent}
        {swipeHintEl}
      </View>
    ) : (
      rowContent
    );
  }

  return (
    <View>
    <View style={styles.swipeContainer}>
      {hasLeftAction ? (
        <Animated.View
          style={[styles.leftPanelWrap, leftPanelStyle]}
          pointerEvents={panelOpen ? 'auto' : 'none'}
          accessibilityElementsHidden={!panelOpen}
          importantForAccessibility={panelOpen ? 'auto' : 'no-hide-descendants'}
        >
          {renderLeftActions()}
        </Animated.View>
      ) : null}
      {onDelete ? (
        <Animated.View
          style={[styles.rightPanelWrap, rightPanelStyle]}
          pointerEvents={panelOpen ? 'auto' : 'none'}
          accessibilityElementsHidden={!panelOpen}
          importantForAccessibility={panelOpen ? 'auto' : 'no-hide-descendants'}
        >
          <Pressable
            onPress={handleDeletePress}
            accessibilityRole="button"
            accessibilityLabel="Delete transaction"
            style={[styles.deleteAction, styles.panelFill, { backgroundColor: theme.spendOver }]}
          >
            <Text style={[styles.deleteActionText, { color: theme.spendOverInk }]}>Delete</Text>
          </Pressable>
        </Animated.View>
      ) : null}
      <GestureDetector gesture={swipeGesture}>
        <Animated.View style={rowAnimStyle}>{rowContent}</Animated.View>
      </GestureDetector>
    </View>
    {swipeHintEl}
    </View>
  );
  }),
);

const styles = StyleSheet.create({
  row: {
    minHeight: 62,
    paddingHorizontal: 14,
    paddingVertical: 12,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
  },
  avatarWrap: {
    position: 'relative',
    width: 40,
    height: 40,
  },
  avatar: {
    width: 40,
    height: 40,
    borderRadius: 13,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  cornerBadge: {
    position: 'absolute',
    right: -3,
    bottom: -3,
    width: 16,
    height: 16,
    borderRadius: 8,
    borderWidth: 1.5,
    alignItems: 'center',
    justifyContent: 'center',
  },
  mid: {
    flex: 1,
    minWidth: 0,
  },
  right: {
    alignItems: 'flex-end',
  },
  methodChip: {
    marginTop: 4,
    paddingHorizontal: 7,
    paddingVertical: 2,
    borderRadius: 999,
    borderWidth: 1,
    alignSelf: 'flex-end',
  },
  methodChipText: {
    fontSize: 10,
    fontFamily: AlloFont.bold,
    lineHeight: 13,
    letterSpacing: 0.4,
  },
  swipeHint: {
    paddingHorizontal: 14,
    paddingVertical: 9,
    alignItems: 'center',
  },
  swipeHintText: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
  },
  swipeContainer: {
    position: 'relative',
  },
  panelFill: {
    flex: 1,
  },
  leftPanelWrap: {
    position: 'absolute',
    left: 0,
    top: 0,
    bottom: 0,
    width: OPEN_WIDTH,
  },
  rightPanelWrap: {
    position: 'absolute',
    right: 0,
    top: 0,
    bottom: 0,
    width: OPEN_WIDTH,
  },
  deleteAction: {
    justifyContent: 'center',
    alignItems: 'center',
    paddingHorizontal: 10,
  },
  deleteActionText: {
    fontSize: 13,
    lineHeight: 18,
    fontFamily: AlloFont.bold,
  },
});
