import React, { useMemo, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { router } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { CaretLeft } from 'phosphor-react-native/src/icons/CaretLeft';
import { CaretRight } from 'phosphor-react-native/src/icons/CaretRight';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { dateKeyLocal, dueDateKeysForMonth } from '../src/utils/billDueDots';
import { formatPaise } from '../src/utils/money';
import { formatDateDefault } from '../src/utils/dateFormat';
import { computeDailyTotals, spendIntensity } from '../src/utils/spendingCalendar';

const WEEKDAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'] as const;
const MONTH_FMT = new Intl.DateTimeFormat('en-IN', { month: 'long', year: 'numeric' });
const WEEKDAY_FMT = new Intl.DateTimeFormat('en-IN', { weekday: 'short' });

export default function SpendingCalendarScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const transactions = useKharchaStore((s) => s.transactions);
  const trackedBills = useKharchaStore((s) => s.trackedBills);
  const theme = Palette[themeMode];

  const today = useMemo(() => new Date(), []);
  const [cursor, setCursor] = useState(() => ({ year: today.getFullYear(), month: today.getMonth() }));
  const [selectedDay, setSelectedDay] = useState<number | null>(null);

  const totals = useMemo(
    () => computeDailyTotals(transactions, cursor.year, cursor.month),
    [transactions, cursor.year, cursor.month],
  );

  const dueKeys = useMemo(
    () => dueDateKeysForMonth(trackedBills, cursor.year, cursor.month),
    [trackedBills, cursor.year, cursor.month],
  );

  const isCurrentMonth = cursor.year === today.getFullYear() && cursor.month === today.getMonth();
  const leadingBlanks = new Date(cursor.year, cursor.month, 1).getDay();

  const shiftMonth = (delta: number) => {
    if (hapticsEnabled) Haptics.selectionAsync().catch(() => {});
    const next = new Date(cursor.year, cursor.month + delta, 1);
    setCursor({ year: next.getFullYear(), month: next.getMonth() });
    setSelectedDay(null);
  };

  const levelColor = (level: 0 | 1 | 2 | 3): string => {
    if (level === 0) return theme.surface2;
    const base = theme.ringColors[0];
    if (level === 1) return `${base}38`;
    if (level === 2) return `${base}80`;
    return base;
  };

  const selected = selectedDay !== null ? totals.days[selectedDay - 1] : undefined;
  const selectedDate = selectedDay !== null ? new Date(cursor.year, cursor.month, selectedDay) : null;
  const selectedIsDue = selectedDate !== null && dueKeys.has(dateKeyLocal(selectedDate.getTime()));

  // Wave C C2: day detail links into Ledger filtered to this local date.
  const openLedgerForDay = () => {
    if (!selectedDate) return;
    if (hapticsEnabled) Haptics.selectionAsync().catch(() => {});
    router.push({
      pathname: '/(tabs)/ledger',
      params: { date: dateKeyLocal(selectedDate.getTime()) },
    });
  };

  const selectedTransactions = useMemo(() => {
    if (selectedDay === null) return [];
    return transactions
      .filter((tx) => {
        if (tx.isDeleted || tx.isIncome) return false;
        if (tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER') return false;
        const d = new Date(tx.timestampMs);
        return d.getFullYear() === cursor.year && d.getMonth() === cursor.month && d.getDate() === selectedDay;
      })
      .sort((a, b) => b.timestampMs - a.timestampMs);
  }, [transactions, cursor.year, cursor.month, selectedDay]);

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top', 'bottom']}>
      <View style={styles.container}>
        <View style={styles.header}>
          <Pressable
            onPress={() => router.back()}
            accessibilityRole="button"
            accessibilityLabel="Go back"
            hitSlop={8}
            style={styles.iconBtn}
          >
            <ArrowLeft size={22} weight="bold" color={theme.ink} />
          </Pressable>
          <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
            Spending calendar
          </Text>
        </View>

        <View style={styles.monthNav}>
          <Pressable
            onPress={() => shiftMonth(-1)}
            accessibilityRole="button"
            accessibilityLabel="Previous month"
            hitSlop={8}
            style={styles.iconBtn}
          >
            <CaretLeft size={20} weight="bold" color={theme.ink} />
          </Pressable>
          <Text accessibilityRole="header" style={[styles.monthLabel, { color: theme.ink }]}>
            {MONTH_FMT.format(new Date(cursor.year, cursor.month, 1))}
          </Text>
          <Pressable
            onPress={() => shiftMonth(1)}
            accessibilityRole="button"
            accessibilityLabel="Next month"
            hitSlop={8}
            style={styles.iconBtn}
          >
            <CaretRight size={20} weight="bold" color={theme.ink} />
          </Pressable>
        </View>

        <View style={styles.grid}>
          <View style={styles.row}>
            {WEEKDAYS.map((d) => (
              <Text key={d} style={[styles.weekday, { color: theme.ink3 }]}>
                {d}
              </Text>
            ))}
          </View>
          {Array.from({ length: Math.ceil((leadingBlanks + totals.days.length) / 7) }, (_, week) => (
            <View key={week} style={styles.row}>
              {Array.from({ length: 7 }, (_, col) => {
                const idx = week * 7 + col - leadingBlanks;
                const cell = totals.days[idx];
                if (!cell) return <View key={`blank-${week}-${col}`} style={styles.cellSpacer} />;
                const level = spendIntensity(cell.spentPaise, totals.maxSpentPaise);
                const isToday = isCurrentMonth && cell.day === today.getDate();
                const isSelected = selectedDay === cell.day;
                const cellDateKey = dateKeyLocal(new Date(cursor.year, cursor.month, cell.day).getTime());
                const isDue = dueKeys.has(cellDateKey);
                return (
                  <Pressable
                    key={`day-${cell.day}`}
                    onPress={() => {
                      if (hapticsEnabled) Haptics.selectionAsync().catch(() => {});
                      setSelectedDay((prev) => (prev === cell.day ? null : cell.day));
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={`${WEEKDAY_FMT.format(new Date(cursor.year, cursor.month, cell.day))}, ${formatDateDefault(new Date(cursor.year, cursor.month, cell.day).getTime(), dateFormat)}, ${stealth ? 'hidden amount' : `${formatPaise(cell.spentPaise)} spent`}${isToday ? ', today' : ''}${isDue ? ', bill due' : ''}`}
                    accessibilityState={{ selected: isSelected }}
                    hitSlop={6}
                    style={[
                      styles.cell,
                      {
                        backgroundColor: levelColor(level),
                        borderColor: isToday ? theme.accent : isSelected ? theme.ink : 'transparent',
                        borderWidth: isToday || isSelected ? 2 : 0,
                      },
                    ]}
                  >
                    <Text
                      style={[
                        styles.dayText,
                        { color: level === 3 ? theme.accentInk : theme.ink },
                      ]}
                    >
                      {cell.day}
                    </Text>
                    {isDue ? (
                      <View
                        style={[styles.dueDot, { backgroundColor: theme.accent }]}
                        accessibilityElementsHidden
                        importantForAccessibility="no-hide-descendants"
                      />
                    ) : null}
                  </Pressable>
                );
              })}
            </View>
          ))}
        </View>

        <View style={styles.detail} accessibilityLiveRegion="polite">
          {selected && selectedDate ? (
            <>
              <Text style={[Type.body, { color: theme.ink }]}>
                {WEEKDAY_FMT.format(selectedDate)}
                {' · '}
                {formatDateDefault(selectedDate.getTime(), dateFormat)}
                {' · '}
                {stealth ? '••••' : formatPaise(selected.spentPaise)} spent
                {selectedIsDue ? ' · Bill due' : ''}
              </Text>
              <Pressable
                onPress={openLedgerForDay}
                accessibilityRole="button"
                accessibilityLabel="View this day in Ledger"
                style={styles.moreRow}
              >
                <Text style={[Type.rowSub, { color: theme.accent }]}>View in Ledger</Text>
              </Pressable>
              {selectedTransactions.length > 0 ? (
                <ScrollView showsVerticalScrollIndicator={false} style={styles.dayList}>
                  {selectedTransactions.slice(0, 8).map((tx, idx) => (
                    <Pressable
                      key={`tx-${tx.id}-${idx}`}
                      onPress={openLedgerForDay}
                      accessibilityRole="button"
                      accessibilityLabel={`${tx.merchant || tx.category}, ${
                        stealth ? 'hidden amount' : formatPaise(tx.amountPaise)
                      }, view in Ledger`}
                      style={styles.dayRow}
                    >
                      <Text numberOfLines={1} style={[Type.rowSub, styles.dayMerchant, { color: theme.ink2 }]}>
                        {tx.merchant || tx.category}
                      </Text>
                      <Text style={[Type.amount, { color: theme.ink }]}>
                        {stealth ? '••••' : formatPaise(tx.amountPaise)}
                      </Text>
                    </Pressable>
                  ))}
                  {selectedTransactions.length > 8 ? (
                    <Pressable
                      onPress={openLedgerForDay}
                      accessibilityRole="button"
                      accessibilityLabel={`View ${selectedTransactions.length - 8} more in Ledger`}
                      style={styles.moreRow}
                    >
                      <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                        +{selectedTransactions.length - 8} more
                      </Text>
                    </Pressable>
                  ) : null}
                </ScrollView>
              ) : null}
            </>
          ) : (
            <Text style={[Type.body, { color: theme.ink3 }]}>Tap a day to see its spend</Text>
          )}
        </View>

        <View
          style={styles.legend}
          accessibilityLabel="Spent less to spent more"
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
        >
          <Text style={[styles.legendText, { color: theme.ink2 }]}>Spent less</Text>
          {([1, 2, 3] as const).map((level) => (
            <View key={level} style={[styles.legendDot, { backgroundColor: levelColor(level) }]} />
          ))}
          <Text style={[styles.legendText, { color: theme.ink2 }]}>Spent more</Text>
        </View>
      </View>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  container: { flex: 1, paddingHorizontal: Space[5], paddingTop: Space[4] },
  header: { flexDirection: 'row', alignItems: 'center', gap: 6, marginBottom: Space[5] },
  title: { fontSize: 24, fontFamily: AlloFont.bold, letterSpacing: -0.4 },
  iconBtn: { width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },
  monthNav: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: Space[4],
  },
  monthLabel: { fontSize: 18, fontFamily: AlloFont.bold },
  grid: { gap: 6 },
  row: { flexDirection: 'row', gap: 6 },
  weekday: {
    flex: 1,
    textAlign: 'center',
    fontSize: 13,
    fontFamily: AlloFont.medium,
    paddingVertical: 4,
  },
  cell: {
    flex: 1,
    minHeight: 44,
    minWidth: 40,
    aspectRatio: 1,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  cellSpacer: { flex: 1, aspectRatio: 1 },
  dayText: { fontSize: 16, fontFamily: AlloFont.semiBold, fontVariant: ['tabular-nums'] },
  dueDot: { position: 'absolute', bottom: 5, width: 5, height: 5, borderRadius: Radius.pill },
  detail: { minHeight: 24, marginTop: Space[4], justifyContent: 'center' },
  dayList: { marginTop: Space[2], maxHeight: 248 },
  dayRow: { flexDirection: 'row', alignItems: 'center', gap: Space[3], paddingVertical: 2, minHeight: 44 },
  moreRow: { minHeight: 44, justifyContent: 'center' },
  dayMerchant: { flex: 1 },
  legend: { flexDirection: 'row', alignItems: 'center', gap: 6, marginTop: Space[3] },
  legendText: { fontSize: 13, fontFamily: AlloFont.medium },
  legendDot: { width: 12, height: 12, borderRadius: Radius.pill },
});
