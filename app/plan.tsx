import React, { useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { ArrowLeft, Plus, Receipt } from 'phosphor-react-native';
import { BillEditSheet } from '../src/components/BillEditSheet';
import { MarkAsPaidSheet } from '../src/components/MarkAsPaidSheet';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import type { TrackedBill } from '../src/utils/billSchedule';
import { formatPaise } from '../src/utils/money';

const TABS = ['Bills', 'Budgets', 'Goals', 'Challenges'] as const;
type PlanTab = (typeof TABS)[number];

const DAY_MS = 86_400_000;
const SHORT_DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });

function startOfDayMs(ms: number): number {
  const d = new Date(ms);
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}

function dayDiffFromToday(nextDueMs: number, todayStartMs: number): number {
  return Math.round((startOfDayMs(nextDueMs) - todayStartMs) / DAY_MS);
}

function dueLabel(bill: TrackedBill, todayStartMs: number): string {
  const diff = dayDiffFromToday(bill.nextDueMs, todayStartMs);
  if (diff < 0) return `Overdue ${-diff}d`;
  if (diff === 0) return 'Due today';
  if (diff <= 7) return `Due in ${diff}d`;
  const due = new Date(bill.nextDueMs);
  const base = SHORT_DATE_FMT.format(due);
  return due.getFullYear() === new Date(todayStartMs).getFullYear() ? base : `${base} ${due.getFullYear()}`;
}

function initialOf(merchant: string): string {
  return merchant.trim().charAt(0).toUpperCase() || '?';
}

export default function PlanScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const trackedBills = useKharchaStore((s) => s.trackedBills);
  const transactions = useKharchaStore((s) => s.transactions);
  const markBillPaid = useKharchaStore((s) => s.markBillPaid);
  const skipBillOccurrence = useKharchaStore((s) => s.skipBillOccurrence);
  const theme = Palette[themeMode];

  const [tab, setTab] = useState<PlanTab>('Bills');
  const [sheetVisible, setSheetVisible] = useState(false);
  const [editingBill, setEditingBill] = useState<TrackedBill | null>(null);
  const [selectedBillForPaid, setSelectedBillForPaid] = useState<TrackedBill | null>(null);
  const [nowMs] = useState(() => Date.now());

  const groups = useMemo(() => {
    const todayStartMs = startOfDayMs(nowMs);
    const active = trackedBills
      .filter((b) => b.active)
      .sort((a, b) => a.nextDueMs - b.nextDueMs);
    const overdue: TrackedBill[] = [];
    const dueSoon: TrackedBill[] = [];
    const later: TrackedBill[] = [];
    for (const bill of active) {
      const diff = dayDiffFromToday(bill.nextDueMs, todayStartMs);
      if (diff < 0) overdue.push(bill);
      else if (diff <= 7) dueSoon.push(bill);
      else later.push(bill);
    }
    return { todayStartMs, overdue, dueSoon, later, activeCount: active.length };
  }, [trackedBills, nowMs]);

  const money = (paise: number) => (stealth ? '•••••' : formatPaise(paise));

  const openCreate = () => {
    setEditingBill(null);
    setSheetVisible(true);
  };

  const openEdit = (bill: TrackedBill) => {
    setEditingBill(bill);
    setSheetVisible(true);
  };

  const renderBillRow = (bill: TrackedBill) => {
    const label = dueLabel(bill, groups.todayStartMs);
    const overdue = dayDiffFromToday(bill.nextDueMs, groups.todayStartMs) < 0;
    return (
      <View
        key={bill.id}
        accessible
        accessibilityLabel={`${bill.merchant}, ${stealth ? 'amount hidden' : formatPaise(bill.amountPaise)}, ${label}, repeats ${bill.cadence}`}
        style={[
          styles.billCard,
          { backgroundColor: theme.surface1, borderColor: theme.hairline },
        ]}
      >
        <View style={styles.billTopRow}>
          <View style={[styles.tile, { backgroundColor: theme.surface2 }]}>
            <Text style={[styles.tileText, { color: theme.accent }]}>{initialOf(bill.merchant)}</Text>
          </View>
          <View style={styles.flex}>
            <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
              {bill.merchant}
            </Text>
            <Text
              style={[
                Type.rowSub,
                { color: overdue ? theme.warn : theme.ink2 },
              ]}
            >
              {label} · {bill.cadence}
            </Text>
          </View>
          <Text
            accessibilityLabel={stealth ? 'Amount hidden' : undefined}
            style={[Type.amount, { color: theme.ink }]}
          >
            {money(bill.amountPaise)}
          </Text>
        </View>
        <View style={styles.billActions}>
          <PressableScale
            onPress={() => setSelectedBillForPaid(bill)}
            accessibilityRole="button"
            accessibilityLabel={`Mark ${bill.merchant} paid`}
            hitSlop={8}
            style={[styles.smallBtn, { backgroundColor: theme.accent, borderColor: theme.accent }]}
          >
            <Text style={[styles.smallBtnText, { color: theme.accentInk }]}>Mark paid</Text>
          </PressableScale>
          <PressableScale
            onPress={() => openEdit(bill)}
            accessibilityRole="button"
            accessibilityLabel={`Edit ${bill.merchant} bill`}
            hitSlop={8}
            style={[styles.smallBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline }]}
          >
            <Text style={[styles.smallBtnText, { color: theme.ink2 }]}>Edit</Text>
          </PressableScale>
        </View>
      </View>
    );
  };

  const renderGroup = (title: string, bills: TrackedBill[]) => {
    if (bills.length === 0) return null;
    return (
      <View key={title}>
        <Text
          accessibilityRole="header"
          style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}
        >
          {title} · {bills.length}
        </Text>
        <View>{bills.map(renderBillRow)}</View>
      </View>
    );
  };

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
          Plan
        </Text>
        <PressableScale
          onPress={openCreate}
          accessibilityRole="button"
          accessibilityLabel="Add bill"
          hitSlop={12}
          style={[styles.backBtn, { backgroundColor: theme.accent, borderColor: theme.accent }]}
        >
          <Plus size={18} color={theme.accentInk} />
        </PressableScale>
      </View>

      <View style={styles.segmentedWrap}>
        <View
          accessibilityRole="tablist"
          style={[styles.segmented, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
        >
          {TABS.map((label) => {
            const active = tab === label;
            return (
              <PressableScale
                key={label}
                accessibilityRole="tab"
                accessibilityLabel={`${label} tab`}
                accessibilityState={{ selected: active }}
                onPress={() => setTab(label)}
                hitSlop={0}
                containerStyle={styles.flex}
                style={[
                  styles.segmentBtn,
                  active ? { backgroundColor: theme.surface1, borderColor: theme.hairline } : null,
                ]}
              >
                <Text style={[styles.segmentText, { color: active ? theme.ink : theme.ink3 }]}>
                  {label}
                </Text>
              </PressableScale>
            );
          })}
        </View>
      </View>

      {tab === 'Bills' ? (
        groups.activeCount === 0 ? (
          <ExpressiveEmptyState
            theme={theme}
            icon={<Receipt size={36} color={theme.ink3} weight="duotone" />}
            title="No bills tracked yet"
            subtitle="Tap + to track a bill and mark it paid when it lands."
          />
        ) : (
          <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
            {renderGroup('Overdue', groups.overdue)}
            {renderGroup('Due soon', groups.dueSoon)}
            {renderGroup('Later', groups.later)}
          </ScrollView>
        )
      ) : (
        <View style={styles.centered}>
          <ExpressiveEmptyState theme={theme} title="Coming in a later update" />
        </View>
      )}

      <BillEditSheet
        visible={sheetVisible}
        bill={editingBill}
        onClose={() => setSheetVisible(false)}
      />

      <MarkAsPaidSheet
        visible={selectedBillForPaid !== null}
        bill={selectedBillForPaid}
        txs={transactions}
        nowMs={nowMs}
        onClose={() => setSelectedBillForPaid(null)}
        onConfirmPaid={(paidMs) => {
          if (selectedBillForPaid) markBillPaid(selectedBillForPaid.id, paidMs);
          setSelectedBillForPaid(null);
        }}
        onSkip={() => {
          if (selectedBillForPaid) skipBillOccurrence(selectedBillForPaid.id);
          setSelectedBillForPaid(null);
        }}
      />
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
    width: 38,
    height: 38,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { flex: 1, fontSize: 28, fontFamily: AlloFont.bold, letterSpacing: -0.6 },
  segmentedWrap: { paddingHorizontal: Space[5] },
  segmented: {
    flexDirection: 'row',
    borderRadius: Radius.pill,
    borderWidth: 1,
    padding: 3,
    marginBottom: Space[4],
    gap: 4,
  },
  segmentBtn: {
    minHeight: 40,
    borderRadius: Radius.pill,
    borderWidth: 1,
    borderColor: 'transparent',
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: Space[2],
  },
  segmentText: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
  },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[5] },
  centered: { flex: 1, justifyContent: 'center' },
  sectionTitle: { marginBottom: Space[3], textTransform: 'uppercase' },
  billCard: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    marginBottom: Space[3],
  },
  billTopRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
  },
  tile: {
    width: 44,
    height: 44,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  tileText: { fontSize: 18, fontFamily: AlloFont.bold },
  flex: { flex: 1 },
  billActions: {
    flexDirection: 'row',
    justifyContent: 'flex-end',
    gap: Space[2],
    marginTop: Space[3],
  },
  smallBtn: {
    minHeight: 36,
    paddingHorizontal: Space[4],
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  smallBtnText: {
    fontSize: 13,
    fontFamily: AlloFont.bold,
  },
});
