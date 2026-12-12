import React from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { Radius, Type, type ThemeTokens } from '../theme/tokens';
import { formatPaise } from '../utils/money';

/**
 * Month outlook card, extracted from the insights header so the header
 * memo no longer rebuilds this subtree on unrelated state changes.
 * Presentational only: every figure arrives precomputed by the caller
 * as a nullable primitive (forecast/savings/runway already derived),
 * so React.memo skips re-renders when nothing here changed. `theme`
 * is the full (stable-identity) ThemeTokens object. Renders nothing
 * when the caller has no outlook figure to show.
 */
export interface InsightsMonthOutlookProps {
  calendarMonthLabel: string;
  stealth: boolean;
  theme: ThemeTokens;
  projectedPaise: number | null;
  usualPaise: number | null;
  overUsualPaise: number | null;
  dailyToStayAtUsualPaise: number | null;
  savingsRatePct: number | null;
  savingsBand: 'good' | 'negative' | null;
  runwayMonths: number | null;
}

export const InsightsMonthOutlook = React.memo(function InsightsMonthOutlook({
  calendarMonthLabel,
  stealth,
  theme,
  projectedPaise,
  usualPaise,
  overUsualPaise,
  dailyToStayAtUsualPaise,
  savingsRatePct,
  savingsBand,
  runwayMonths,
}: InsightsMonthOutlookProps) {
  if (projectedPaise === null && savingsRatePct === null && runwayMonths === null) {
    return null;
  }
  return (
    <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
      <View style={styles.cardHead}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
          {`Month outlook · ${calendarMonthLabel}`}
        </Text>
      </View>
      <Text style={[Type.meta, { color: theme.ink3, marginBottom: 12 }]}>Calendar month</Text>
      {projectedPaise !== null ? (
        <>
          <View style={styles.cardHead}>
            <Text style={[Type.rowSub, { color: theme.ink2 }]}>Projection</Text>
            <Text style={[Type.amount, { color: theme.ink }]}>
              {stealth ? '••••' : formatPaise(projectedPaise)}
            </Text>
          </View>
          <Text style={[Type.rowSub, { color: theme.ink3, marginTop: -10, marginBottom: 12 }]}>
            {usualPaise !== null
              ? overUsualPaise !== null
                ? `${stealth ? '••••' : formatPaise(overUsualPaise)} over your usual${dailyToStayAtUsualPaise !== null ? ` · ${stealth ? '••••' : formatPaise(dailyToStayAtUsualPaise)}/day lands on usual` : ''}`
                : `Usual ${stealth ? '••••' : formatPaise(usualPaise)}`
              : "at this month's pace"}
          </Text>
        </>
      ) : null}
      {savingsRatePct !== null ? (
        <>
          <View style={styles.cardHead}>
            <Text style={[Type.rowSub, { color: theme.ink2 }]}>Savings</Text>
            <Text style={[Type.amount, { color: theme.ink }]}>
              {savingsRatePct < 0
                ? `${savingsRatePct}% · over income`
                : `${savingsRatePct}% saved`}
            </Text>
          </View>
          {savingsBand !== null ? (
            <Text style={[Type.rowSub, { color: theme.ink3, marginTop: -10, marginBottom: 12 }]}>
              {savingsBand === 'good'
                ? 'Above 20% — nice'
                : 'Spent more than income this month'}
            </Text>
          ) : null}
        </>
      ) : null}
      {runwayMonths !== null && usualPaise !== null ? (
        <>
          <View style={styles.cardHead}>
            <Text style={[Type.rowSub, { color: theme.ink2 }]}>Runway</Text>
            <Text style={[Type.amount, { color: theme.ink }]}>{`${runwayMonths.toFixed(1)} months`}</Text>
          </View>
          <Text style={[Type.rowSub, { color: theme.ink3, marginTop: -10, marginBottom: 12 }]}>
            {`at your usual ${stealth ? '••••' : formatPaise(usualPaise)}/mo${runwayMonths >= 6 ? ' · 6+ months covered' : ''}`}
          </Text>
        </>
      ) : null}
    </View>
  );
});

const styles = StyleSheet.create({
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 18, overflow: 'hidden' },
  cardHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 14 },
});
