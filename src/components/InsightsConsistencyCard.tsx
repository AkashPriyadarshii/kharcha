import React from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { PressableScale } from './PressableScale';
import { WavyMeter } from './WavyMeter';
import { AlloFont, Radius, Type, type ThemeTokens } from '../theme/tokens';

/**
 * Consistency card, extracted from the insights header so the header
 * memo no longer rebuilds this subtree on unrelated state changes.
 * Presentational only: the score arrives precomputed by the caller and
 * the calendar action is a stable callback, so React.memo skips
 * re-renders when nothing here changed. `theme` is the full
 * (stable-identity) ThemeTokens object.
 */
export interface InsightsConsistencyCardProps {
  scorePct: number;
  label: string;
  activeDays: number;
  windowDays: number;
  theme: ThemeTokens;
  onOpenCalendar: () => void;
}

export const InsightsConsistencyCard = React.memo(function InsightsConsistencyCard({
  scorePct,
  label,
  activeDays,
  windowDays,
  theme,
  onOpenCalendar,
}: InsightsConsistencyCardProps) {
  return (
    <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
      <View style={[styles.cardHead, { marginBottom: 10 }]}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Consistency</Text>
        <Text style={[styles.subLabel, { color: theme.accent }]}>
          {scorePct}% · {label}
        </Text>
      </View>
      <WavyMeter
        progress={scorePct / 100}
        theme={theme}
        color={theme.accent}
        trackColor={theme.surface2}
        accessibilityLabel={`Consistency ${scorePct} percent`}
      />
      <Text style={[Type.rowSub, { color: theme.ink2, marginTop: 8 }]}>
        {activeDays} of {windowDays} days logged
      </Text>
      <PressableScale
        onPress={onOpenCalendar}
        accessibilityRole="button"
        accessibilityLabel="Open spending calendar"
        hitSlop={6}
        style={{ marginTop: 10, alignSelf: 'flex-start' }}
      >
        <Text style={[styles.subLabel, { color: theme.accent }]}>Spending calendar ›</Text>
      </PressableScale>
    </View>
  );
});

const styles = StyleSheet.create({
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 18, overflow: 'hidden' },
  cardHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 14 },
  subLabel: { fontSize: 11, fontFamily: AlloFont.semiBold, fontVariant: ['tabular-nums'] },
});
