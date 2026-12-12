import React from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { PressableScale } from './PressableScale';
import { AlloFont, Radius, Type, type ThemeTokens } from '../theme/tokens';
import { formatPaise } from '../utils/money';
import type { BudgetTrafficStatus } from '../utils/categoryBudgets';

/** One category-budget row, precomputed by the caller (bar colour resolved). */
export interface InsightsCategoryBudgetRow {
  category: string;
  spendPaise: number;
  limitPaise: number;
  pct: number;
  barPct: number;
  status: BudgetTrafficStatus;
  daysOverPace: number;
  color: string;
}

/**
 * Category Budgets card, extracted from the insights header so the header
 * memo no longer rebuilds this subtree on unrelated state changes.
 * Presentational only: rows arrive precomputed (bar colour resolved by
 * the caller) and every action is a stable callback, so React.memo skips
 * re-renders when nothing here changed. The budget edit Dialog stays in
 * the parent screen. `theme` is the full (stable-identity) ThemeTokens.
 */
export interface InsightsCategoryBudgetsProps {
  rows: readonly InsightsCategoryBudgetRow[];
  unbudgetedCategories: readonly string[];
  stealth: boolean;
  theme: ThemeTokens;
  onOpenBudget: (category: string) => void;
  onApplyTemplate: (category: string, limitPaise: number) => void;
}

const QUICK_TEMPLATES = [
  { category: 'Food', limitPaise: 500000, label: 'Food ₹5,000' },
  { category: 'Transport', limitPaise: 200000, label: 'Transport ₹2,000' },
  { category: 'Shopping', limitPaise: 300000, label: 'Shopping ₹3,000' },
];

export const InsightsCategoryBudgets = React.memo(function InsightsCategoryBudgets({
  rows,
  unbudgetedCategories,
  stealth,
  theme,
  onOpenBudget,
  onApplyTemplate,
}: InsightsCategoryBudgetsProps) {
  return (
    <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
      <View style={styles.cardHead}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
          Category Budgets
        </Text>
        <Text style={[styles.subLabel, { color: theme.ink3 }]}>Tap to set</Text>
      </View>
      {rows.length === 0 ? (
        <View>
          <Text style={[styles.emptyLegend, { color: theme.ink2, marginBottom: 10 }]}>
            Set a monthly limit per category to track traffic-light alerts.
          </Text>
          <Text style={[styles.subLabel, { color: theme.ink3, marginBottom: 6 }]}>Quick templates</Text>
          <View style={[styles.budgetChipsWrap, { marginBottom: 10 }]}>
            {QUICK_TEMPLATES.map((tpl) => (
              <PressableScale
                key={tpl.category}
                hitSlop={4}
                onPress={() => onApplyTemplate(tpl.category, tpl.limitPaise)}
                accessibilityRole="button"
                accessibilityLabel={`Set ${tpl.label} budget`}
                style={[styles.budgetChip, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
              >
                <Text style={[styles.budgetChipText, { color: theme.ink }]}>{tpl.label}</Text>
              </PressableScale>
            ))}
          </View>
        </View>
      ) : (
        <View style={styles.budgetList}>
          {rows.map((b) => {
            const barColor = b.color;
            const daysOver = b.daysOverPace;
            return (
              <PressableScale
                key={b.category}
                hitSlop={0}
                onPress={() => onOpenBudget(b.category)}
                accessibilityRole="button"
                accessibilityLabel={`${b.category} budget ${b.pct} percent`}
                style={styles.budgetRow}
              >
                <View style={styles.budgetRowHead}>
                  <Text numberOfLines={1} ellipsizeMode="middle" style={[styles.legendCat, { color: theme.ink, flexShrink: 1 }]}>{b.category}</Text>
                  <Text style={[styles.subLabel, { color: barColor }]}>
                    {stealth ? '••••' : `${formatPaise(b.spendPaise)} / ${formatPaise(b.limitPaise)}`} ({b.pct}%)
                    {daysOver >= 1 ? ` · ${daysOver}d over pace` : ''}
                  </Text>
                </View>
                <View style={[styles.progressTrack, { backgroundColor: theme.surface2 }]}>
                  <View
                    style={[
                      styles.progressFill,
                      { backgroundColor: barColor, width: `${b.barPct}%` },
                    ]}
                  />
                </View>
              </PressableScale>
            );
          })}
        </View>
      )}
      {unbudgetedCategories.length > 0 && (
        <View style={styles.budgetChipsWrap}>
          {unbudgetedCategories.map((cat) => (
            <PressableScale
              key={cat}
              hitSlop={6}
              onPress={() => onOpenBudget(cat)}
              accessibilityRole="button"
              accessibilityLabel={`Set budget for ${cat}`}
              style={[styles.budgetChip, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
            >
              <Text style={[styles.budgetChipText, { color: theme.ink2 }]}>+ {cat}</Text>
            </PressableScale>
          ))}
        </View>
      )}
    </View>
  );
});

const styles = StyleSheet.create({
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 18, overflow: 'hidden' },
  cardHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 14 },
  subLabel: { fontSize: 11, fontFamily: AlloFont.semiBold, fontVariant: ['tabular-nums'] },
  legendCat: { fontSize: 13, fontFamily: AlloFont.medium },
  emptyLegend: { fontSize: 12 },
  progressTrack: { height: 6, borderRadius: Radius.pill, overflow: 'hidden' },
  progressFill: { height: '100%', borderRadius: Radius.pill },
  budgetList: { gap: 12, marginBottom: 12 },
  budgetRow: { minHeight: 48, justifyContent: 'center', gap: 6 },
  budgetRowHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: 8 },
  budgetChipsWrap: { flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginTop: 4 },
  budgetChip: { minHeight: 36, paddingHorizontal: 10, paddingVertical: 8, justifyContent: 'center', borderRadius: Radius.pill, borderWidth: 1 },
  budgetChipText: { fontSize: 12, fontFamily: AlloFont.semiBold },
});
