import React, { useMemo } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Type } from '../theme/tokens';
import { formatPaise } from '../utils/money';
import { projectMonthEndBalance, type PaydayCommitmentLike } from '../utils/paydayProjection';

export interface PaydayCardProps {
  derivedTotalPaise: number | null;
  commitments: PaydayCommitmentLike[];
  nowMs: number;
}

const STEALTH_MASK = '••••';

/**
 * Month-end projection (lite): derived balance minus dated commitment
 * dues strictly after now inside the current month. The store holds no
 * dated income events yet, so none are booked. A null projection (no
 * balance truth) renders nothing — never a guessed ₹0.
 */
export function PaydayCard({ derivedTotalPaise, commitments, nowMs }: PaydayCardProps) {
  const stealth = useKharchaStore((s) => s.stealth);
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];

  const projection = useMemo(
    () => projectMonthEndBalance({ derivedTotalPaise, commitments, nowMs }),
    [derivedTotalPaise, commitments, nowMs],
  );

  if (projection === null) return null;

  const masked = (paise: number) => (stealth ? STEALTH_MASK : formatPaise(paise));
  const { projectedPaise, duesPaise, partial, occurrenceCount } = projection;
  const estSuffix = partial ? ' · est.' : '';
  const paymentLabel = occurrenceCount === 1 ? 'payment' : 'payments';
  const subline =
    duesPaise > 0
      ? `after ${masked(duesPaise)} bills due (${occurrenceCount} ${paymentLabel})${estSuffix}`
      : `No bills due before month-end${estSuffix}`;
  const accessibilityLabel =
    `Month-end projection ${stealth ? 'hidden amount' : formatPaise(projectedPaise)}` +
    (duesPaise > 0
      ? `, after ${stealth ? 'hidden amount' : formatPaise(duesPaise)} bills due, ${occurrenceCount} ${paymentLabel}`
      : ', no bills due before month-end') +
    (partial ? ', estimate' : '');

  return (
    <View
      accessible
      accessibilityLabel={accessibilityLabel}
      style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
    >
      <View style={styles.cardHead}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
          Month-end projection
        </Text>
      </View>
      <Text
        numberOfLines={1}
        adjustsFontSizeToFit
        minimumFontScale={0.7}
        style={[styles.projectedAmount, { color: theme.ink }]}
      >
        {masked(projectedPaise)}
      </Text>
      <Text style={[Type.rowSub, { color: theme.ink3 }]}>{subline}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    borderRadius: Radius.lg,
    borderWidth: 1,
    padding: 16,
    marginBottom: 18,
    overflow: 'hidden',
  },
  cardHead: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'baseline',
    marginBottom: 8,
  },
  projectedAmount: {
    fontSize: 28,
    fontFamily: AlloFont.bold,
    letterSpacing: -0.5,
    fontVariant: ['tabular-nums'],
    marginBottom: 4,
  },
});
