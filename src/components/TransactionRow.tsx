import React, { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react';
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
  useSharedValue,
  withSpring,
} from 'react-native-reanimated';
import { scheduleOnRN } from 'react-native-worklets';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';
import {
  AirplaneTilt,
  ArrowsLeftRight,
  ArrowUUpLeft,
  Basket,
  Car,
  Check,
  Coffee,
  CreditCard,
  ForkKnife,
  HandCoins,
  Heartbeat,
  Money,
  QrCode,
  Receipt,
  Repeat,
  ShoppingBag,
  Tag,
  TrendUp,
  Warning,
  type IconProps,
} from 'phosphor-react-native';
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
// REVEALS the action panel (Apple pattern); execution is button tap, except
// a deliberate full-flick past ~75% row width, which deletes (Undo toast is
// the safety net).
const OPEN_WIDTH = 88;
const OPEN_THRESHOLD = 48;
const FULL_FLICK_DELETE_OFFSET = -260;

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

export const TransactionRow = React.memo(function TransactionRow({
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
}: Props) {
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
  const translateX = useSharedValue(0);
  const startX = useSharedValue(0);
  const isOpenRef = useRef(false);
  const endedRef = useRef(false);
  const [panelOpen, setPanelOpen] = useState(false);
  const closeRef = useRef<() => void>(() => {});

  const closeSwipe = useCallback(() => {
    isOpenRef.current = false;
    setPanelOpen(false);
    translateX.set(withSpring(0, { damping: 20, stiffness: 300 }));
    if (activeCloseSwipe === closeRef.current) {
      activeCloseSwipe = null;
    }
  }, [translateX]);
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

  const handleAccessibilityAction = useCallback(
    (event: AccessibilityActionEvent) => {
      if (event.nativeEvent.actionName === 'delete') {
        onDelete?.(tx.id);
      }
    },
    [onDelete, tx.id]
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

  const handleSwipeOpened = useCallback(() => {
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

  const handleFullFlickDelete = useCallback(() => {
    onDelete?.(tx.id);
  }, [onDelete, tx.id]);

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
              : raw >= FULL_FLICK_DELETE_OFFSET
                ? raw
                : Math.max(FULL_FLICK_DELETE_OFFSET + (raw - FULL_FLICK_DELETE_OFFSET) / 8, -290);
          }
          translateX.set(tx);
        })
        .onEnd((e) => {
          endedRef.current = true;
          const tx = translateX.get();
          const projected = tx + e.velocityX * 0.12;
          if (onDelete && (tx <= FULL_FLICK_DELETE_OFFSET || (tx <= -160 && projected <= FULL_FLICK_DELETE_OFFSET))) {
            scheduleOnRN(handleFullFlickDelete);
            return;
          }
          if (tx < -OPEN_THRESHOLD && onDelete) {
            translateX.set(withSpring(-OPEN_WIDTH, { damping: 20, stiffness: 300 }));
            scheduleOnRN(handleSwipeOpened);
          } else if (tx > OPEN_THRESHOLD && hasLeftAction) {
            translateX.set(withSpring(OPEN_WIDTH, { damping: 20, stiffness: 300 }));
            scheduleOnRN(handleSwipeOpened);
          } else {
            translateX.set(withSpring(0, { damping: 20, stiffness: 300 }));
            scheduleOnRN(closeSwipe);
          }
        })
        .onFinalize(() => {
          if (endedRef.current) return;
          const tx = translateX.get();
          if (tx < -OPEN_THRESHOLD && onDelete) {
            translateX.set(withSpring(-OPEN_WIDTH, { damping: 20, stiffness: 300 }));
            scheduleOnRN(handleSwipeOpened);
          } else if (tx > OPEN_THRESHOLD && hasLeftAction) {
            translateX.set(withSpring(OPEN_WIDTH, { damping: 20, stiffness: 300 }));
            scheduleOnRN(handleSwipeOpened);
          } else {
            translateX.set(withSpring(0, { damping: 20, stiffness: 300 }));
            scheduleOnRN(closeSwipe);
          }
        }),
    [
      closeSwipe,
      handleFullFlickDelete,
      handleSwipeOpened,
      hasLeftAction,
      onDelete,
      startX,
      translateX,
    ]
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
      onPress={onPress ? handlePress : undefined}
      onLongPress={onLongPress ? handleLongPress : undefined}
      accessibilityRole="button"
      accessibilityState={{ selected }}
      accessibilityLabel={`${displayMerchant}${aliasedMerchant && aliasedMerchant !== merchantLabel ? `, ${merchantLabel}` : ''}, ${tx.category}, ${priceText}${tx.needsReview ? ', Needs review' : ''}`}
      accessibilityActions={onDelete ? [{ name: 'delete', label: 'Delete transaction' }] : undefined}
      onAccessibilityAction={onDelete ? handleAccessibilityAction : undefined}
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
        <Text style={[Type.rowTitle, { color: theme.ink }]} numberOfLines={1} ellipsizeMode="middle">
          {displayMerchant}
        </Text>
        <Text style={[Type.rowSub, { color: theme.ink2, marginTop: 2 }]} numberOfLines={1} ellipsizeMode="middle">
          {sub}
        </Text>
      </View>

      <View style={styles.right}>
        <Text
          numberOfLines={1}
          adjustsFontSizeToFit
          minimumFontScale={0.8}
          style={[
            Type.amount,
            { color: tx.isIncome ? theme.income : theme.ink, fontVariant: ['tabular-nums'] },
          ]}
        >
          {priceText}
        </Text>
        {tx.needsReview ? (
          <Text style={[styles.reviewLabel, { color: theme.warn }]}>Review</Text>
        ) : null}
      </View>
    </PressableScale>
  );

  if ((!onDelete && !hasLeftAction) || selected) return rowContent;

  return (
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
  );
});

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
  reviewLabel: {
    fontSize: 11,
    fontFamily: AlloFont.bold,
    lineHeight: 15,
    marginTop: 2,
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
