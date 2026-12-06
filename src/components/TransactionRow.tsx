import React, { useCallback, useEffect, useRef } from 'react';
import { type AccessibilityActionEvent, StyleSheet, Text, View } from 'react-native';
import Swipeable, { type SwipeableMethods } from 'react-native-gesture-handler/ReanimatedSwipeable';
import type { KharchaTransaction } from '../../modules/kharcha-engine';
import { PressableScale } from './PressableScale';
import { type ThemeTokens, Type } from '../theme/tokens';
import { formatPaise } from '../utils/money';

const METHOD_LABELS: Record<string, string> = {
  UPI: 'UPI',
  RUPAY_CC: 'RuPay CC',
  UPI_LITE: 'UPI Lite',
  UPI_CIRCLE: 'UPI Circle',
  CARD: 'Card',
  INTERNATIONAL_UPI: 'Intl UPI',
  BANK_TRANSFER: 'Bank',
  NEFT: 'NEFT',
  IMPS: 'IMPS',
  RTGS: 'RTGS',
  CASH: 'Cash',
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

interface Props {
  tx: KharchaTransaction;
  theme: ThemeTokens;
  stealth: boolean;
  isLast?: boolean;
  onPress?: (tx: KharchaTransaction) => void;
  onDelete?: (id: number) => void;
}

export const TransactionRow = React.memo(function TransactionRow({
  tx,
  theme,
  stealth,
  isLast = false,
  onPress,
  onDelete,
}: Props) {
  const swipeRef = useRef<SwipeableMethods>(null);

  useEffect(() => {
    swipeRef.current?.close();
  }, [tx.id]);

  const handlePress = useCallback(() => {
    onPress?.(tx);
  }, [onPress, tx]);

  const handleSwipeOpen = useCallback(() => {
    onDelete?.(tx.id);
  }, [onDelete, tx.id]);

  const handleAccessibilityAction = useCallback(
    (event: AccessibilityActionEvent) => {
      if (event.nativeEvent.actionName === 'delete') {
        onDelete?.(tx.id);
      }
    },
    [onDelete, tx.id]
  );

  const deleteTextColor = (theme as { spendOverInk?: string }).spendOverInk ?? '#FFFFFF';

  const renderRightActions = useCallback(
    () => (
      <View style={[styles.deleteAction, { backgroundColor: theme.spendOver }]}>
        <Text style={[styles.deleteActionText, { color: deleteTextColor }]}>Delete</Text>
      </View>
    ),
    [theme.spendOver, deleteTextColor]
  );

  const initial = (tx.merchant || '?').trim().charAt(0).toUpperCase();
  const method =
    (tx.paymentMethod && METHOD_LABELS[tx.paymentMethod]) ||
    tx.paymentMethod ||
    (tx.sender === 'MANUAL' ? 'Manual' : 'SMS');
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
      accessibilityRole="button"
      accessibilityLabel={`${tx.merchant}, ${tx.category}, ${priceText}${tx.needsReview ? ', Needs review' : ''}`}
      accessibilityActions={onDelete ? [{ name: 'delete', label: 'Delete transaction' }] : undefined}
      onAccessibilityAction={onDelete ? handleAccessibilityAction : undefined}
      style={[
        styles.row,
        { backgroundColor: theme.surface1 },
        !isLast && { borderBottomWidth: StyleSheet.hairlineWidth, borderBottomColor: theme.hairline },
      ]}
    >
      <View
        style={[
          styles.avatar,
          {
            backgroundColor: tx.isIncome ? theme.accentTint : theme.surface2,
            borderColor: tx.isIncome ? 'transparent' : theme.hairline,
          },
        ]}
      >
        <Text style={[styles.avatarText, { color: tx.isIncome ? theme.income : theme.ink }]}>
          {initial}
        </Text>
      </View>

      <View style={styles.mid}>
        <Text style={[Type.rowTitle, { color: theme.ink }]} numberOfLines={1}>
          {tx.merchant}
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

  if (!onDelete) return rowContent;

  return (
    <Swipeable
      ref={swipeRef}
      friction={2}
      rightThreshold={48}
      renderRightActions={renderRightActions}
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
  avatar: {
    width: 40,
    height: 40,
    borderRadius: 13,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  avatarText: {
    fontSize: 15,
    fontWeight: '800',
  },
  mid: {
    flex: 1,
    minWidth: 0,
  },
  right: {
    alignItems: 'flex-end',
  },
  reviewLabel: {
    fontSize: 10,
    fontWeight: '700',
    marginTop: 2,
  },
  deleteAction: {
    justifyContent: 'center',
    alignItems: 'center',
    paddingHorizontal: 20,
  },
  deleteActionText: {
    color: '#FFFFFF',
    fontSize: 13,
    fontWeight: '700',
  },
});
