import React, { useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import * as Haptics from 'expo-haptics';
import { router } from 'expo-router';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { CaretLeft } from 'phosphor-react-native/src/icons/CaretLeft';
import { CaretRight } from 'phosphor-react-native/src/icons/CaretRight';
import { SafeAreaView } from 'react-native-safe-area-context';
import { PressableScale } from '../src/components/PressableScale';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { formatPaise } from '../src/utils/money';
import { computePeriodReview, type PeriodKind } from '../src/utils/periodReview';

const PERIODS: { key: PeriodKind; label: string }[] = [
  { key: 'week', label: 'Week' },
  { key: 'month', label: 'Month' },
  { key: 'year', label: 'Year' },
];

const MONTH_FMT = new Intl.DateTimeFormat('en-IN', { month: 'long', year: 'numeric' });
const MONTH_NAME_FMT = new Intl.DateTimeFormat('en-IN', { month: 'long' });
const DAY_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });

function shiftedAnchor(period: PeriodKind, baseMs: number, offset: number): number {
  const d = new Date(baseMs);
  if (period === 'month') return new Date(d.getFullYear(), d.getMonth() + offset, 15, 12).getTime();
  if (period === 'year') return new Date(d.getFullYear() + offset, d.getMonth(), Math.min(d.getDate(), 28), 12).getTime();
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() + 7 * offset, 12).getTime();
}

function periodLabel(period: PeriodKind, startMs: number, endMs: number): string {
  const start = new Date(startMs);
  if (period === 'month') return MONTH_FMT.format(start);
  if (period === 'year') return String(start.getFullYear());
  const end = new Date(endMs - 1);
  return `${DAY_FMT.format(start)} – ${DAY_FMT.format(end)} ${end.getFullYear()}`;
}

function previousLabel(period: PeriodKind, startMs: number, prevStartMs: number): string {
  if (period === 'week') return 'last week';
  if (period === 'year') return String(new Date(prevStartMs).getFullYear());
  const prev = new Date(prevStartMs);
  const current = new Date(startMs);
  return prev.getFullYear() === current.getFullYear()
    ? MONTH_NAME_FMT.format(prev)
    : MONTH_FMT.format(prev);
}

export default function ReviewsScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const transactions = useKharchaStore((s) => s.transactions);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];

  const [period, setPeriod] = useState<PeriodKind>('month');
  const [baseMs] = useState(() => Date.now());
  const [offset, setOffset] = useState(0);

  const review = useMemo(
    () => computePeriodReview(transactions, period, shiftedAnchor(period, baseMs, offset)),
    [transactions, period, baseMs, offset],
  );

  const amount = (paise: number) => (stealth ? '••••' : formatPaise(paise));
  const signedAmount = (paise: number) =>
    stealth ? '••••' : paise > 0 ? `+${formatPaise(paise)}` : formatPaise(paise);

  const deltaText = (() => {
    if (review.spentDeltaPct === null) return 'No previous period to compare against';
    const prev = previousLabel(period, review.startMs, review.prevStartMs);
    if (review.spentDeltaPct === 0) return `Same spending as ${prev}`;
    if (review.spentDeltaPct > 0) return `${review.spentDeltaPct}% more than ${prev}`;
    return `${Math.abs(review.spentDeltaPct)}% less than ${prev}`;
  })();
  const deltaColor =
    review.spentDeltaPct !== null && review.spentDeltaPct > 0 ? theme.spendOver : theme.accent;

  const tick = () => {
    if (hapticsEnabled) Haptics.selectionAsync().catch(() => {});
  };

  const changePeriod = (next: PeriodKind) => {
    tick();
    setPeriod(next);
  };

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top', 'bottom']}>
      <ScrollView
        showsVerticalScrollIndicator={false}
        contentContainerStyle={[styles.container, { paddingBottom: Math.max(Space[6], 24) }]}
      >
        <View style={styles.headerRow}>
          <PressableScale
            hitSlop={8}
            onPress={() => router.back()}
            accessibilityRole="button"
            accessibilityLabel="Go back"
            style={[styles.iconBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
          >
            <ArrowLeft size={18} color={theme.ink} weight="regular" />
          </PressableScale>
          <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
            Reviews
          </Text>
        </View>

        <View
          accessibilityRole="tablist"
          style={[styles.segmented, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
        >
          {PERIODS.map((opt) => {
            const active = period === opt.key;
            return (
              <PressableScale
                key={opt.key}
                accessibilityRole="tab"
                accessibilityLabel={`${opt.label} review`}
                accessibilityState={{ selected: active }}
                onPress={() => changePeriod(opt.key)}
                hitSlop={0}
                containerStyle={styles.flex}
                style={[
                  styles.segmentBtn,
                  active && { backgroundColor: theme.surface1, borderColor: theme.hairline },
                ]}
              >
                <Text style={[styles.segmentText, { color: active ? theme.ink : theme.ink3 }]}>
                  {opt.label}
                </Text>
              </PressableScale>
            );
          })}
        </View>

        <View style={styles.navRow}>
          <PressableScale
            hitSlop={8}
            onPress={() => {
              tick();
              setOffset((o) => o - 1);
            }}
            accessibilityRole="button"
            accessibilityLabel="Previous period"
            style={[styles.iconBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
          >
            <CaretLeft size={18} color={theme.ink} weight="regular" />
          </PressableScale>
          <Text style={[Type.rowTitle, { color: theme.ink }]}>
            {periodLabel(period, review.startMs, review.endMs)}
          </Text>
          <PressableScale
            hitSlop={8}
            disabled={offset >= 0}
            onPress={() => {
              tick();
              setOffset((o) => Math.min(0, o + 1));
            }}
            accessibilityRole="button"
            accessibilityLabel="Next period"
            accessibilityState={{ disabled: offset >= 0 }}
            style={[
              styles.iconBtn,
              {
                backgroundColor: offset >= 0 ? theme.surface3 : theme.surface2,
                borderColor: theme.hairline,
              },
            ]}
          >
            <CaretRight size={18} color={offset >= 0 ? theme.ink3 : theme.ink} weight="regular" />
          </PressableScale>
        </View>

        <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
          <Text style={[Type.sectionTitle, { color: theme.ink2 }]}>Spent</Text>
          <Text
            accessibilityLabel={`Spent ${stealth ? 'hidden' : formatPaise(review.spentPaise)}`}
            style={[Type.heroRupees, { color: theme.ink, marginTop: 4 }]}
          >
            {amount(review.spentPaise)}
          </Text>
          <Text style={[styles.deltaText, { color: deltaColor }]} accessibilityLiveRegion="polite">
            {deltaText}
          </Text>

          <View style={[styles.statsRow, { borderTopColor: theme.hairline }]}>
            <View style={styles.stat}>
              <Text style={[styles.statLabel, { color: theme.ink3 }]}>Income recorded</Text>
              <Text style={[Type.amount, { color: theme.income }]}>{amount(review.incomePaise)}</Text>
            </View>
            <View style={styles.stat}>
              <Text style={[styles.statLabel, { color: theme.ink3 }]}>Transactions</Text>
              <Text style={[Type.amount, { color: theme.ink }]}>{review.count}</Text>
            </View>
          </View>
        </View>

        <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
          <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2, marginBottom: 12 }]}>
            What changed most
          </Text>
          {review.entries.length === 0 ? (
            <ExpressiveEmptyState
              theme={theme}
              icon={<CaretLeft size={24} color={theme.ink3} weight="duotone" />}
              title="No spending changes"
              subtitle="Nothing shifted in this period. Try another period."
            />
          ) : (
            review.entries.slice(0, 5).map((entry, idx) => {
              const tileColor = theme.ringColors[idx % theme.ringColors.length];
              const deltaColorForEntry =
                entry.deltaPaise > 0 ? theme.spendOver : entry.deltaPaise < 0 ? theme.accent : theme.ink3;
              return (
                <View key={entry.category} style={styles.entryRow}>
                  <View style={[styles.tile, { backgroundColor: tileColor }]}>
                    <Text style={styles.tileText}>{entry.category.charAt(0).toUpperCase() || '?'}</Text>
                  </View>
                  <View style={styles.flex}>
                    <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                      {entry.category}
                    </Text>
                    <Text numberOfLines={1} style={[Type.rowSub, { color: theme.ink3 }]}>
                      {amount(entry.spentPaise)}
                    </Text>
                  </View>
                  <Text style={[Type.amount, { color: deltaColorForEntry }]}>
                    {entry.deltaPaise === 0 ? '—' : signedAmount(entry.deltaPaise)}
                  </Text>
                </View>
              );
            })
          )}
        </View>

        <Text style={[styles.disclaimer, { color: theme.ink3 }]}>
          Based only on transactions recorded in this app. Figures may miss cash or untracked spending.
        </Text>
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  flex: { flex: 1 },
  container: { padding: Space[5] },
  headerRow: { flexDirection: 'row', alignItems: 'center', gap: 12, marginBottom: 18 },
  title: { fontSize: 22, fontFamily: AlloFont.bold, letterSpacing: -0.4 },
  iconBtn: {
    width: 44,
    height: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  segmented: { flexDirection: 'row', borderRadius: Radius.pill, borderWidth: 1, padding: 3, marginBottom: 16, gap: 4 },
  segmentBtn: {
    minHeight: 44,
    paddingVertical: 10,
    justifyContent: 'center',
    borderRadius: Radius.pill,
    alignItems: 'center',
    borderWidth: StyleSheet.hairlineWidth,
    borderColor: 'transparent',
  },
  segmentText: { fontSize: 13, fontFamily: AlloFont.semiBold },
  navRow: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', marginBottom: 16 },
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 18 },
  deltaText: { fontSize: 13, fontFamily: AlloFont.semiBold, marginTop: 6 },
  statsRow: {
    flexDirection: 'row',
    gap: 16,
    borderTopWidth: StyleSheet.hairlineWidth,
    marginTop: 16,
    paddingTop: 14,
  },
  stat: { flex: 1, gap: 2 },
  statLabel: { fontSize: 11, fontFamily: AlloFont.semiBold },
  entryRow: { flexDirection: 'row', alignItems: 'center', gap: 12, minHeight: 52, paddingVertical: 6 },
  tile: {
    width: 36,
    height: 36,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  tileText: { fontSize: 14, fontFamily: AlloFont.bold, color: '#FFFFFF' },
  disclaimer: { fontSize: 12, lineHeight: 17, textAlign: 'center', paddingHorizontal: 12 },
});
