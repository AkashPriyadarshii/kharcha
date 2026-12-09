import React, { useCallback, useEffect, useRef } from 'react';
import {
  type AccessibilityActionEvent,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import * as Haptics from 'expo-haptics';
import Swipeable, { type SwipeableMethods } from 'react-native-gesture-handler/ReanimatedSwipeable';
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
import { formatPaise } from '../utils/money';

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

const SHORT_DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });

function relativeTime(ts: number): string {
  const diffMs = Date.now() - ts;
  if (diffMs < 60_000) return 'Just now';
  const mins = Math.floor(diffMs / 60_000);
  if (mins < 60) return `${mins}m ago`;
  const hrs = Math.floor(diffMs / 3_600_000);
  if (hrs < 24) return `${hrs}h ago`;
  const days = Math.floor(diffMs / 86_400_000);
  if (days === 1) return 'Yesterday';
  return SHORT_DATE_FMT.format(new Date(ts));
}

let activeSwipeRef: SwipeableMethods | null = null;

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
  const swipeRef = useRef<SwipeableMethods>(null);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);

  useEffect(() => {
    const current = swipeRef.current;
    if (activeSwipeRef === current) {
      activeSwipeRef = null;
    }
    current?.close();
    return () => {
      if (activeSwipeRef === current) {
        activeSwipeRef = null;
      }
    };
  }, [tx.id]);

  const handleSwipeWillOpen = useCallback(() => {
    if (activeSwipeRef && activeSwipeRef !== swipeRef.current) {
      activeSwipeRef.close();
    }
    activeSwipeRef = swipeRef.current;
    if (hapticsEnabled && Platform.OS !== 'web') {
      Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => {});
    }
  }, [hapticsEnabled]);

  const handleSwipeClose = useCallback(() => {
    if (activeSwipeRef === swipeRef.current) {
      activeSwipeRef = null;
    }
  }, []);

  const handlePress = useCallback(() => {
    onPress?.(tx);
  }, [onPress, tx]);

  const handleLongPress = useCallback(() => {
    onLongPress?.(tx);
  }, [onLongPress, tx]);

  const handleSwipeOpen = useCallback(
    (direction: 'left' | 'right') => {
      if (direction === 'left') {
        onDelete?.(tx.id);
      } else if (direction === 'right') {
        swipeRef.current?.close();
        if (tx.needsReview && onApprove) {
          onApprove(tx.id);
        } else if (onSplit) {
          onSplit(tx);
        }
      }
    },
    [onApprove, onDelete, onSplit, tx]
  );

  const handleAccessibilityAction = useCallback(
    (event: AccessibilityActionEvent) => {
      if (event.nativeEvent.actionName === 'delete') {
        onDelete?.(tx.id);
      }
    },
    [onDelete, tx.id]
  );

  const handleDeletePress = useCallback(() => {
    swipeRef.current?.close();
    onDelete?.(tx.id);
  }, [onDelete, tx.id]);

  const handleApprovePress = useCallback(() => {
    swipeRef.current?.close();
    onApprove?.(tx.id);
  }, [onApprove, tx.id]);

  const handleSplitPress = useCallback(() => {
    swipeRef.current?.close();
    onSplit?.(tx);
  }, [onSplit, tx]);

  const hasLeftAction = Boolean((tx.needsReview && onApprove) || onSplit);

  const renderLeftActions = useCallback(() => {
    if (tx.needsReview && onApprove) {
      return (
        <Pressable
          onPress={handleApprovePress}
          accessibilityRole="button"
          accessibilityLabel="Approve transaction"
          style={[styles.deleteAction, { backgroundColor: theme.income }]}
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
          style={[styles.deleteAction, { backgroundColor: theme.accent }]}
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

  const renderRightActions = useCallback(
    () => (
      <Pressable
        onPress={handleDeletePress}
        accessibilityRole="button"
        accessibilityLabel="Delete transaction"
        style={[styles.deleteAction, { backgroundColor: theme.spendOver }]}
      >
        <Text style={[styles.deleteActionText, { color: theme.spendOverInk }]}>Delete</Text>
      </Pressable>
    ),
    [handleDeletePress, theme.spendOver, theme.spendOverInk]
  );

  const merchantLabel = resolveMerchantLabel(tx);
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
  const sub = [tx.category, relativeTime(tx.timestampMs), tx.bankName || method]
    .filter(Boolean)
    .join(' · ');
  const priceText = stealth
    ? '••••'
    : tx.isIncome
      ? `+${formatPaise(tx.amountPaise)}`
      : formatPaise(tx.amountPaise);

  const rowContent = (
    <PressableScale
      onPress={onPress ? handlePress : undefined}
      onLongPress={onLongPress ? handleLongPress : undefined}
      accessibilityRole="button"
      accessibilityState={{ selected }}
      accessibilityLabel={`${merchantLabel}, ${tx.category}, ${priceText}${tx.needsReview ? ', Needs review' : ''}`}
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
        <Text style={[Type.rowTitle, { color: theme.ink }]} numberOfLines={1}>
          {merchantLabel}
        </Text>
        <Text style={[Type.rowSub, { color: theme.ink2, marginTop: 2 }]} numberOfLines={1}>
          {sub}
        </Text>
      </View>

      <View style={styles.right}>
        <Text
          numberOfLines={1}
          adjustsFontSizeToFit
          minimumFontScale={0.8}
          style={[Type.amount, { color: tx.isIncome ? theme.income : theme.ink }]}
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
    <Swipeable
      ref={swipeRef}
      friction={1}
      overshootFriction={8}
      leftThreshold={48}
      rightThreshold={48}
      // Require deliberate horizontal intent before the swipe activates, so
      // slow vertical scroll drags starting on a row go to the list instead
      // of being captured (and snapped back) by the swipe gesture.
      dragOffsetFromLeft={35}
      dragOffsetFromRight={-35}
      renderLeftActions={hasLeftAction ? renderLeftActions : undefined}
      renderRightActions={onDelete ? renderRightActions : undefined}
      onSwipeableWillOpen={handleSwipeWillOpen}
      onSwipeableClose={handleSwipeClose}
      onSwipeableOpen={handleSwipeOpen}
    >
      {rowContent}
    </Swipeable>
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
    marginTop: 2,
  },
  deleteAction: {
    justifyContent: 'center',
    alignItems: 'center',
    paddingHorizontal: 20,
  },
  deleteActionText: {
    fontSize: 13,
    fontFamily: AlloFont.bold,
  },
});
