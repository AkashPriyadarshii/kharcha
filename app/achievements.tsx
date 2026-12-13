import React, { useEffect, useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { LockSimple } from 'phosphor-react-native/src/icons/LockSimple';
import { Trophy } from 'phosphor-react-native/src/icons/Trophy';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../src/theme/tokens';
import {
  detectAchievements,
  type AchievementTxLike,
} from '../src/utils/achievements';

const UNLOCK_DATE_FMT = new Intl.DateTimeFormat('en-IN', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
});

const DAY_MS = 86_400_000;
// Mirrors isCounted in src/utils/achievements.ts:46-58 — same guards so
// progress hints count exactly the rows the detector counts.
function isCounted(tx: AchievementTxLike, nowMs: number): boolean {
  return (
    tx !== null &&
    typeof tx === 'object' &&
    !tx.isDeleted &&
    tx.category !== 'Transfer' &&
    tx.paymentMethod !== 'TRANSFER' &&
    Number.isFinite(tx.amountPaise) &&
    tx.amountPaise > 0 &&
    Number.isFinite(tx.timestampMs) &&
    tx.timestampMs <= nowMs
  );
}

// Mirrors the invalid-input guards in detectAchievements (:96-97).
function countedTransactions(
  txs: readonly AchievementTxLike[],
  nowMs: number,
): AchievementTxLike[] {
  if (!Array.isArray(txs)) return [];
  if (!Number.isFinite(nowMs) || Number.isNaN(new Date(nowMs).getTime())) return [];
  return txs.filter((tx) => isCounted(tx, nowMs));
}

// Mirrors distinctDays in src/utils/achievements.ts:66-83: group by local
// calendar date, DST-free consecutiveness via the UTC day number (:77).
function distinctDayNumbers(counted: readonly AchievementTxLike[]): Set<number> {
  const dayNumbers = new Set<number>();
  for (const tx of counted) {
    const d = new Date(tx.timestampMs);
    dayNumbers.add(
      Math.round(Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()) / DAY_MS),
    );
  }
  return dayNumbers;
}

// Current consecutive-day streak ending today, or trailing from yesterday
// when today has no counted row yet (an unlogged today does not break a
// streak that is still alive). Same dayNumber arithmetic as the detector's
// week run (:110-120).
function currentStreakDayCount(
  txs: readonly AchievementTxLike[],
  nowMs: number,
): number {
  const dayNumbers = distinctDayNumbers(countedTransactions(txs, nowMs));
  const now = new Date(nowMs);
  const today = Math.round(
    Date.UTC(now.getFullYear(), now.getMonth(), now.getDate()) / DAY_MS,
  );
  let cursor: number | null = null;
  if (dayNumbers.has(today)) cursor = today;
  else if (dayNumbers.has(today - 1)) cursor = today - 1;
  if (cursor === null) return 0;
  let streak = 0;
  while (dayNumbers.has(cursor)) {
    streak += 1;
    cursor -= 1;
  }
  return streak;
}

interface CatalogueEntry {
  id: string;
  title: string;
  blurb: string;
  progressHint: (txs: readonly AchievementTxLike[], nowMs: number) => string;
}

// Fixed order matches the detector's ids in src/utils/achievements.ts.
// Hints are shown only while locked; unlocked rows show the detector's
// real unlockedAtMs instead. big-saver-month gets no partial percentage:
// a made-up "% saved this month" would pretend a complete month exists,
// so its hint stays the static qualifying condition.
const CATALOGUE: CatalogueEntry[] = [
  {
    id: 'first-transaction',
    title: 'First steps',
    blurb: 'Logged your first transaction',
    progressHint: (txs, nowMs) =>
      countedTransactions(txs, nowMs).length === 0
        ? 'Log your first transaction'
        : 'Logged your first transaction',
  },
  {
    id: 'week-of-logging',
    title: 'Week of logging',
    blurb: 'Logged something 7 days in a row',
    progressHint: (txs, nowMs) => {
      const streak = currentStreakDayCount(txs, nowMs);
      const remaining = Math.max(0, 7 - streak);
      return `${streak} of 7 days · Log ${remaining} more ${remaining === 1 ? 'day' : 'days'} in a row`;
    },
  },
  {
    id: 'month-of-logging',
    title: 'Getting consistent',
    blurb: 'Active on 20 different days',
    progressHint: (txs, nowMs) =>
      `${distinctDayNumbers(countedTransactions(txs, nowMs)).size} of 20 days`,
  },
  {
    id: 'first-hundred-transactions',
    title: 'Fully tracking',
    blurb: 'Logged 100 transactions',
    progressHint: (txs, nowMs) =>
      `${countedTransactions(txs, nowMs).length} of 100 transactions`,
  },
  {
    id: 'big-saver-month',
    title: 'Strong month',
    blurb: 'Saved 20%+ in a month',
    progressHint: () => 'Saved at least 20% of income in a full month',
  },
];

export default function AchievementsScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const transactions = useKharchaStore((s) => s.transactions);
  const theme = Palette[themeMode];

  const [nowMs, setNowMs] = useState(() => Date.now());
  // Advance the cutoff when transaction history changes (hydrate/foreground
  // drain) so newly loaded rows count; the detector still excludes rows
  // dated after this fresh nowMs.
  useEffect(
    () =>
      useKharchaStore.subscribe((state, prevState) => {
        if (state.transactions !== prevState.transactions) setNowMs(Date.now());
      }),
    [],
  );

  const unlockById = useMemo(
    () =>
      new Map(
        detectAchievements(transactions, nowMs).map((u) => [u.id, u.unlockedAtMs]),
      ),
    [transactions, nowMs],
  );
  const unlockedCount = CATALOGUE.filter((entry) =>
    unlockById.has(entry.id),
  ).length;

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top', 'bottom']}>
      <View style={styles.header}>
        <PressableScale
          onPress={() => router.back()}
          accessibilityRole="button"
          accessibilityLabel="Go back"
          hitSlop={12}
          style={[styles.backBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
        >
          <ArrowLeft size={18} color={theme.ink} />
        </PressableScale>
        <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
          Achievements
        </Text>
      </View>

      <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
        <View
          accessible
          accessibilityLabel={`${unlockedCount} of ${CATALOGUE.length} achievements unlocked`}
          style={[styles.summaryCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
        >
          <Text style={[Type.rowTitle, { color: theme.ink }]}>
            {unlockedCount} of {CATALOGUE.length} unlocked
          </Text>
          <Text style={[Type.rowSub, { color: theme.ink2 }]}>
            Earned from your real history. Locked achievements show what is left to do.
          </Text>
        </View>

        <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
          Achievements
        </Text>

        <View>
          {CATALOGUE.map((entry, idx) => {
            const unlockedAtMs = unlockById.get(entry.id);
            const unlocked = unlockedAtMs != null;
            const statusLine = unlocked
              ? `Unlocked ${UNLOCK_DATE_FMT.format(new Date(unlockedAtMs))}`
              : entry.progressHint(transactions, nowMs);
            return (
              <View
                key={entry.id}
                accessible
                accessibilityLabel={`${entry.title}. ${entry.blurb}. ${statusLine}.`}
                style={[
                  styles.row,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline },
                  idx > 0 ? styles.rowSpaced : null,
                  unlocked ? null : styles.rowLocked,
                ]}
              >
                <View
                  style={[
                    styles.tile,
                    {
                      backgroundColor: unlocked ? theme.accentTint : theme.surface2,
                      borderColor: unlocked ? theme.accentBorder : theme.hairline,
                    },
                  ]}
                >
                  {unlocked ? (
                    <Trophy size={20} color={theme.accent} />
                  ) : (
                    <LockSimple size={20} color={theme.ink3} />
                  )}
                </View>
                <View style={styles.flex}>
                  <Text style={[Type.rowTitle, { color: unlocked ? theme.ink : theme.ink2 }]}>
                    {entry.title}
                  </Text>
                  <Text style={[Type.rowSub, { color: theme.ink2 }]}>{entry.blurb}</Text>
                  <Text
                    style={[
                      Type.rowSub,
                      styles.statusLine,
                      { color: unlocked ? theme.accent : theme.ink3 },
                    ]}
                  >
                    {statusLine}
                  </Text>
                </View>
              </View>
            );
          })}
        </View>
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    paddingHorizontal: Space[5],
    paddingTop: Space[3],
    paddingBottom: Space[4],
  },
  backBtn: {
    width: 44,
    height: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { flex: 1, ...Type.screenTitle },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[4] },
  summaryCard: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    gap: Space[2],
  },
  sectionTitle: { marginTop: Space[2], textTransform: 'uppercase' },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
  },
  rowSpaced: { marginTop: Space[3] },
  rowLocked: { opacity: 0.75 },
  tile: {
    width: 44,
    height: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  flex: { flex: 1 },
  statusLine: { marginTop: Space[1] },
});
