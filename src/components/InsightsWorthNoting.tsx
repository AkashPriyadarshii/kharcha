import React from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { X } from 'phosphor-react-native/src/icons/X';
import { PressableScale } from './PressableScale';
import { Radius, Type, type ThemeTokens } from '../theme/tokens';

/** One worth-noting fact, precomputed by the caller (detectors + dismissal keys resolved there). */
export interface InsightsWorthNotingRow {
  reactKey: string;
  label: string;
  dismissKey: string;
}

/**
 * Worth-noting facts card, extracted from the insights header so the
 * header memo no longer rebuilds this subtree on unrelated state
 * changes. Presentational only: rows arrive precomputed and dismissal
 * is a stable callback (haptics stay in the parent), so React.memo
 * skips re-renders when nothing here changed. `theme` is the full
 * (stable-identity) ThemeTokens object. Renders nothing when the
 * caller has no facts to show.
 */
export interface InsightsWorthNotingProps {
  rows: readonly InsightsWorthNotingRow[];
  theme: ThemeTokens;
  onDismiss: (dismissKey: string) => void;
}

export const InsightsWorthNoting = React.memo(function InsightsWorthNoting({
  rows,
  theme,
  onDismiss,
}: InsightsWorthNotingProps) {
  if (rows.length === 0) {
    return null;
  }
  return (
    <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
      <View style={styles.cardHead}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Worth noting</Text>
      </View>
      <View style={{ gap: 10 }}>
        {rows.map((row) => (
          <View key={row.reactKey} style={styles.factRow}>
            <View accessible accessibilityLabel={row.label} style={styles.factTextWrap}>
              <Text numberOfLines={2} style={[Type.rowSub, { color: theme.ink }]}>{row.label}</Text>
            </View>
            <PressableScale
              hitSlop={6}
              onPress={() => onDismiss(row.dismissKey)}
              accessibilityRole="button"
              accessibilityLabel="Dismiss"
              style={styles.dismissBtn}
            >
              <X size={14} weight="bold" color={theme.ink3} />
            </PressableScale>
          </View>
        ))}
      </View>
    </View>
  );
});

const styles = StyleSheet.create({
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 18, overflow: 'hidden' },
  cardHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 14 },
  dismissBtn: { width: 40, height: 40, alignItems: 'center', justifyContent: 'center' },
  factRow: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  factTextWrap: { flex: 1 },
});
