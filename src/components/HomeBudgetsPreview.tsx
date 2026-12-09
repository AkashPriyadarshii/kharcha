import React, { useMemo } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { router } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { budgetUsage, budgetWindowFor } from '../utils/budgetWindows';
import { formatPaise } from '../utils/money';
import { effectiveBudgets } from '../utils/storeHelpers';
import { PressableScale } from './PressableScale';

/**
 * Counted category spend in [startMs, endMsExclusive), mirroring Plan's
 * helper and the forecast rules: expense only, not deleted, amount > 0,
 * category match, neither Transfer guard (category or payment method).
 */
function categorySpendInWindow(
  txs: readonly {
    amountPaise: number;
    isIncome: boolean;
    category: string;
    paymentMethod?: string | null;
    timestampMs: number;
    isDeleted?: boolean;
  }[],
  category: string,
  startMs: number,
  endMsExclusive: number,
): number {
  let sum = 0;
  for (const tx of txs) {
    if (tx.isIncome || tx.isDeleted || tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER') continue;
    if (tx.category !== category) continue;
    if (!Number.isFinite(tx.amountPaise) || tx.amountPaise <= 0) continue;
    if (tx.timestampMs < startMs || tx.timestampMs >= endMsExclusive) continue;
    sum += tx.amountPaise;
  }
  return sum;
}

function initialOf(category: string): string {
  return category.trim().charAt(0).toUpperCase() || '?';
}

/**
 * Home budgets preview: up to 3 active LIMIT budgets from
 * effectiveBudgets (migration-on-read truth: real budget rows when
 * present, legacy categoryLimitsPaise synthesised otherwise), each with
 * spent vs its base limit and a mini bar from budgetUsage.
 *
 * Documented simplification: the preview uses basePaise only. Rollover
 * carry (which can raise the effective limit) is computed in Plan; the
 * preview deliberately does not reproduce it, so a rolled-over budget
 * can read slightly higher % here than in Plan. EXPECTED/TARGET rows
 * are excluded (only LIMIT caps/paces).
 */
export function HomeBudgetsPreview({ nowMs }: { nowMs: number }) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const budgets = useKharchaStore((s) => s.budgets);
  const categoryLimitsPaise = useKharchaStore((s) => s.categoryLimitsPaise);
  const transactions = useKharchaStore((s) => s.transactions);
  const theme = Palette[themeMode];

  const rows = useMemo(() => {
    const activeLimits = effectiveBudgets(budgets, categoryLimitsPaise).filter(
      (b) => b.active && b.kind === 'LIMIT',
    );
    return activeLimits.slice(0, 3).map((budget) => {
      const cycleWindow = budgetWindowFor(nowMs, budget.cycleStartDay);
      const spentPaise = cycleWindow
        ? categorySpendInWindow(
            transactions,
            budget.category,
            cycleWindow.startMs,
            cycleWindow.endMsExclusive,
          )
        : 0;
      const usage = cycleWindow
        ? budgetUsage(
            spentPaise,
            budget.basePaise,
            nowMs - cycleWindow.startMs,
            cycleWindow.endMsExclusive - cycleWindow.startMs,
          )
        : null;
      return { budget, spentPaise, usage };
    });
  }, [budgets, categoryLimitsPaise, transactions, nowMs]);

  const money = (paise: number) => (stealth ? '••••' : formatPaise(paise));
  const goToPlan = () => {
    Haptics.selectionAsync().catch(() => {});
    router.push('/plan');
  };

  if (rows.length === 0) {
    return (
      <PressableScale
        onPress={goToPlan}
        accessibilityRole="button"
        accessibilityLabel="Create a budget"
        style={[
          styles.emptyCard,
          { backgroundColor: theme.surface1, borderColor: theme.hairline },
        ]}
      >
        <Text style={[styles.emptyTitle, { color: theme.ink }]}>
          Set a budget to track your spending
        </Text>
        <Text style={[styles.emptyAction, { color: theme.accent }]}>Create a budget ›</Text>
      </PressableScale>
    );
  }

  return (
    <View style={styles.wrap}>
      <View style={styles.head}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
          Budgets
        </Text>
        <PressableScale
          onPress={goToPlan}
          accessibilityRole="button"
          accessibilityLabel="See all budgets"
          hitSlop={14}
        >
          <Text style={[styles.seeAll, { color: theme.accent }]}>See all ›</Text>
        </PressableScale>
      </View>
      <View>
        {rows.map(({ budget, spentPaise, usage }) => {
          const pctFloored = usage?.pctFloored ?? 0;
          const barPct = Math.min(100, pctFloored);
          const statusText = usage?.isOver ? 'Over limit' : usage?.warn ? 'Near limit' : null;
          return (
            <PressableScale
              key={budget.id}
              onPress={goToPlan}
              accessibilityRole="button"
              accessibilityLabel={
                stealth
                  ? `${budget.category} budget, amounts hidden`
                  : `${budget.category} budget, ${pctFloored} percent used, ${formatPaise(spentPaise)} of ${formatPaise(budget.basePaise)}${statusText ? `, ${statusText.toLowerCase()}` : ''}`
              }
              style={[
                styles.rowCard,
                { backgroundColor: theme.surface1, borderColor: theme.hairline },
              ]}
            >
              <View style={styles.rowTop}>
                <View style={[styles.tile, { backgroundColor: theme.surface2 }]}>
                  <Text style={[styles.tileText, { color: theme.accent }]}>
                    {initialOf(budget.category)}
                  </Text>
                </View>
                <View style={styles.flex}>
                  <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                    {budget.category}
                  </Text>
                  <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                    {money(spentPaise)} of {money(budget.basePaise)}
                    {statusText ? (
                      <Text style={{ color: theme.warn }}>{` · ${statusText}`}</Text>
                    ) : null}
                  </Text>
                </View>
                {!stealth ? (
                  <Text style={[Type.amount, { color: theme.ink }]}>{pctFloored}%</Text>
                ) : null}
              </View>
              <View
                accessibilityElementsHidden
                importantForAccessibility="no-hide-descendants"
                style={[styles.progressTrack, { backgroundColor: theme.surface3 }]}
              >
                <View
                  style={[
                    styles.progressFill,
                    {
                      width: `${barPct}%`,
                      backgroundColor: statusText ? theme.warn : theme.accent,
                    },
                  ]}
                />
              </View>
            </PressableScale>
          );
        })}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  wrap: { marginBottom: Space[5] },
  head: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 },
  seeAll: { fontSize: 12, fontFamily: AlloFont.semiBold },
  emptyCard: {
    padding: 14,
    borderRadius: Radius.md,
    borderWidth: 1,
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 20,
    minHeight: 48,
  },
  emptyTitle: { fontSize: 13, fontFamily: AlloFont.semiBold, flexShrink: 1, marginRight: 12 },
  emptyAction: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16 },
  rowCard: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    marginBottom: Space[3],
  },
  rowTop: { flexDirection: 'row', alignItems: 'center', gap: Space[4] },
  tile: {
    width: 44,
    height: 44,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  tileText: { fontSize: 18, fontFamily: AlloFont.bold },
  flex: { flex: 1 },
  progressTrack: { height: 8, borderRadius: Radius.pill, overflow: 'hidden', marginTop: Space[3] },
  progressFill: { height: '100%', borderRadius: Radius.pill },
});
