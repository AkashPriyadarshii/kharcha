import React, { useCallback, useMemo, useState } from 'react';
import { FlatList, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context';
import Svg, { Circle } from 'react-native-svg';
import * as Haptics from 'expo-haptics';
import type { RecurringSubscription } from '../../modules/kharcha-engine';
import { PressableScale } from '../../src/components/PressableScale';
import { useKharchaStore } from '../../src/store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../../src/theme/tokens';
import { formatPaise } from '../../src/utils/money';
import { computeConsistencyScore } from '../../src/utils/consistency';

const SHORT_DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });

export default function InsightsScreen() {
  const insets = useSafeAreaInsets();
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const transactions = useKharchaStore((s) => s.transactions);
  const recurring = useKharchaStore((s) => s.recurring);
  const drainSms = useKharchaStore((s) => s.drainSms);
  const theme = Palette[themeMode];
  const [syncMsg, setSyncMsg] = useState<string | null>(null);
  const [scanning, setScanning] = useState(false);

  const { categories, grandTotal } = useMemo(() => {
    const totals = new Map<string, number>();
    let grand = 0;
    for (const t of transactions) {
      if (t.isIncome || t.category === 'Transfer') continue;
      totals.set(t.category, (totals.get(t.category) ?? 0) + t.amountPaise);
      grand += t.amountPaise;
    }
    const sorted = [...totals.entries()].sort((a, b) => b[1] - a[1]);
    return { categories: sorted, grandTotal: grand };
  }, [transactions]);

  const consistency = useMemo(
    () => computeConsistencyScore(transactions, 14),
    [transactions],
  );

  const header = useMemo(() => {
    const radius = 36;
    const circ = 2 * Math.PI * radius;
    let offset = 0;

    return (
      <>
        <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
          <View style={styles.cardHead}>
            <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Spend Breakdown</Text>
            <Text style={[styles.subLabel, { color: theme.ink3 }]}>
              {stealth ? '••••' : formatPaise(grandTotal)}
            </Text>
          </View>
          <View style={styles.ringRow}>
            <Svg width={92} height={92} viewBox="0 0 100 100" accessibilityLabel="Spend breakdown chart">
              <Circle cx={50} cy={50} r={radius} fill="none" stroke={theme.surface2} strokeWidth={10} />
              {(categories.length > 4
                ? [...categories.slice(0, 4), ['Other', categories.slice(4).reduce((sum, [, amt]) => sum + amt, 0)] as [string, number]]
                : categories
              ).map(([cat, amt], idx) => {
                const frac = grandTotal > 0 ? amt / grandTotal : 0;
                const dash = frac * circ;
                const currentOffset = offset;
                offset += dash;
                return (
                  <Circle
                    key={cat}
                    cx={50}
                    cy={50}
                    r={radius}
                    fill="none"
                    stroke={theme.ringColors[idx % theme.ringColors.length]}
                    strokeWidth={10}
                    strokeDasharray={`${dash} ${circ - dash}`}
                    strokeDashoffset={-currentOffset}
                    rotation={-90}
                    origin="50, 50"
                  />
                );
              })}
            </Svg>
            <View style={styles.legend}>
              {categories.length === 0 ? (
                <Text style={[styles.emptyLegend, { color: theme.ink2 }]}>No expenses logged yet.</Text>
              ) : (
                <>
                  {categories.slice(0, 4).map(([cat, amt], idx) => {
                    const pct = grandTotal > 0 ? Math.round((amt / grandTotal) * 100) : 0;
                    return (
                      <View key={cat} style={styles.legendRow}>
                        <View style={styles.legendLeft}>
                          <View
                            style={[styles.swatch, { backgroundColor: theme.ringColors[idx % theme.ringColors.length] }]}
                          />
                          <Text style={[styles.legendCat, { color: theme.ink }]}>{cat}</Text>
                        </View>
                        <Text style={[styles.legendPct, { color: theme.ink2 }]}>{pct}%</Text>
                      </View>
                    );
                  })}
                  {categories.length > 4 && (() => {
                    const otherAmt = categories.slice(4).reduce((sum, [, amt]) => sum + amt, 0);
                    const otherPct = grandTotal > 0 ? Math.round((otherAmt / grandTotal) * 100) : 0;
                    return (
                      <View key="Other" style={styles.legendRow}>
                        <View style={styles.legendLeft}>
                          <View
                            style={[styles.swatch, { backgroundColor: theme.ringColors[4 % theme.ringColors.length] }]}
                          />
                          <Text style={[styles.legendCat, { color: theme.ink }]}>Other</Text>
                        </View>
                        <Text style={[styles.legendPct, { color: theme.ink2 }]}>{otherPct}%</Text>
                      </View>
                    );
                  })()}
                </>
              )}
            </View>
          </View>
        </View>

        <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
          <View style={[styles.cardHead, { marginBottom: 10 }]}>
            <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Consistency</Text>
            <Text style={[styles.subLabel, { color: theme.accent }]}>
              {consistency.scorePct}% · {consistency.label}
            </Text>
          </View>
          <View style={[styles.progressTrack, { backgroundColor: theme.surface2 }]}>
            <View
              style={[
                styles.progressFill,
                { backgroundColor: theme.accent, width: `${consistency.scorePct}%` },
              ]}
            />
          </View>
          <Text style={[Type.rowSub, { color: theme.ink2, marginTop: 8 }]}>
            {consistency.activeDays} of {consistency.windowDays} days logged
          </Text>
        </View>

        <View style={styles.sectionHead}>
          <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Recurring</Text>
          <Text style={[styles.subLabel, { color: theme.ink3 }]}>{recurring.length} active</Text>
        </View>
      </>
    );
  }, [theme, stealth, grandTotal, categories, consistency, recurring.length]);

  const handleScanSms = useCallback(async () => {
    Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
    setScanning(true);
    try {
      const count = await drainSms();
      setSyncMsg(`Synced ${count} new SMS transaction${count === 1 ? '' : 's'}`);
    } catch {
      setSyncMsg('Failed to scan SMS inbox.');
    } finally {
      setScanning(false);
    }
  }, [drainSms]);

  const footer = useMemo(
    () => (
      <View style={styles.footer}>
        <PressableScale
          disabled={scanning}
          onPress={handleScanSms}
          accessibilityRole="button"
          accessibilityLabel="Scan SMS inbox backlog"
          accessibilityState={{ disabled: scanning }}
          style={[styles.syncBtn, { backgroundColor: theme.accent, opacity: scanning ? 0.6 : 1 }]}
        >
          <Text style={[styles.syncBtnText, { color: theme.accentInk }]}>
            {scanning ? 'Scanning...' : 'Scan Past 30d SMS Inbox'}
          </Text>
        </PressableScale>
        {syncMsg ? (
          <Text accessibilityLiveRegion="polite" style={[styles.syncMsg, { color: theme.ink2 }]}>
            {syncMsg}
          </Text>
        ) : null}
      </View>
    ),
    [scanning, handleScanSms, theme.accent, theme.accentInk, theme.ink2, syncMsg]
  );

  const keyExtractor = useCallback(
    (sub: RecurringSubscription) => `${sub.merchant}-${sub.amountPaise}`,
    []
  );

  const renderItem = useCallback(
    ({ item: sub, index }: { item: RecurringSubscription; index: number }) => (
      <View
        style={[
          styles.rowWrap,
          { backgroundColor: theme.surface1, borderColor: theme.hairline },
          index === 0 && styles.firstRow,
          index === recurring.length - 1 && styles.lastRow,
        ]}
      >
        <View
          style={[
            styles.subRow,
            index < recurring.length - 1 && {
              borderBottomWidth: StyleSheet.hairlineWidth,
              borderBottomColor: theme.hairline,
            },
          ]}
        >
          <View>
            <Text style={[Type.rowTitle, { color: theme.ink }]}>{sub.merchant}</Text>
            <Text style={[Type.rowSub, { color: theme.ink2 }]}>
              {sub.cadence} · {sub.occurrences} charges · Next {SHORT_DATE_FMT.format(new Date(sub.nextExpectedMs))}
            </Text>
          </View>
          <Text style={[Type.amount, { color: theme.ink }]}>
            {stealth ? '••••' : formatPaise(sub.amountPaise)}
          </Text>
        </View>
      </View>
    ),
    [theme, stealth, recurring.length]
  );

  const listBottomPad = Math.max(insets.bottom, 10) + 96;

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top']}>
      <FlatList
        data={recurring}
        keyExtractor={keyExtractor}
        ListHeaderComponent={header}
        ListFooterComponent={footer}
        showsVerticalScrollIndicator={false}
        contentContainerStyle={[styles.container, { paddingBottom: listBottomPad }]}
        ListEmptyComponent={
          <View style={[styles.emptyCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <Text style={[styles.emptyTitle, { color: theme.ink }]}>No recurring subscriptions yet</Text>
            <Text style={[styles.emptySub, { color: theme.ink2 }]}>
              Repeated charges from the same merchant will appear here automatically.
            </Text>
          </View>
        }
        renderItem={renderItem}
      />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  container: { padding: Space[5] },
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 18, overflow: 'hidden' },
  cardHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 14 },
  subLabel: { fontSize: 11, fontWeight: '600', fontVariant: ['tabular-nums'] },
  ringRow: { flexDirection: 'row', alignItems: 'center', gap: 18 },
  legend: { flex: 1, gap: 8 },
  legendRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  legendLeft: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  swatch: { width: 12, height: 4, borderRadius: 2 },
  legendCat: { fontSize: 13, fontWeight: '500' },
  legendPct: { fontSize: 12, fontWeight: '700', fontVariant: ['tabular-nums'] },
  emptyLegend: { fontSize: 12 },
  progressTrack: { height: 6, borderRadius: Radius.pill, overflow: 'hidden' },
  progressFill: { height: '100%', borderRadius: Radius.pill },
  sectionHead: { flexDirection: 'row', justifyContent: 'space-between', marginBottom: 10 },
  rowWrap: { borderLeftWidth: 1, borderRightWidth: 1 },
  firstRow: { borderTopWidth: 1, borderTopLeftRadius: Radius.lg, borderTopRightRadius: Radius.lg, overflow: 'hidden' },
  lastRow: { borderBottomWidth: 1, borderBottomLeftRadius: Radius.lg, borderBottomRightRadius: Radius.lg, overflow: 'hidden' },
  subRow: { padding: 14, flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  emptyCard: { borderRadius: Radius.lg, borderWidth: 1, padding: 18 },
  emptyTitle: { fontSize: 14, fontWeight: '600', marginBottom: 4 },
  emptySub: { fontSize: 12 },
  footer: { marginTop: 18 },
  syncBtn: { minHeight: 48, borderRadius: Radius.pill, alignItems: 'center', justifyContent: 'center', marginTop: 4 },
  syncBtnText: { fontSize: 14, fontWeight: '700' },
  syncMsg: { fontSize: 12, textAlign: 'center', marginTop: 10 },
});
