import React, { useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { ArrowLeft, Flame, Plus, Receipt, Target, Wallet } from 'phosphor-react-native';
import { BillEditSheet } from '../src/components/BillEditSheet';
import { BudgetEditSheet } from '../src/components/BudgetEditSheet';
import { ChallengeEditSheet } from '../src/components/ChallengeEditSheet';
import { GoalEditSheet } from '../src/components/GoalEditSheet';
import { AddToGoalSheet } from '../src/components/AddToGoalSheet';
import { MarkAsPaidSheet } from '../src/components/MarkAsPaidSheet';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore, type BudgetRow, type Challenge, type Goal } from '../src/store/useKharchaStore';
import { effectiveBudgets } from '../src/utils/storeHelpers';
import { budgetUsage, budgetWindowFor } from '../src/utils/budgetWindows';
import { effectiveLimitPaise, rolloverCarryPaise } from '../src/utils/budgetRollover';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import type { TrackedBill } from '../src/utils/billSchedule';
import {
  computeGoalProgress,
  goalMonthlyPace,
  type GoalContributionView,
} from '../src/utils/goalProgress';
import { challengeProgressPct, classifyChallengeDays } from '../src/utils/challenges';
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

/** Local YYYY-MM-DD key, exactly as challenges.ts expects spend keys. */
function dateKeyOfLocal(ms: number): string {
  const d = new Date(ms);
  const y = String(d.getFullYear()).padStart(4, '0');
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

function formatDateKey(dateKey: string, nowMs: number): string {
  const parts = dateKey.split('-');
  const year = Number(parts[0]);
  const month = Number(parts[1]);
  const day = Number(parts[2]);
  if (!Number.isSafeInteger(year) || !Number.isSafeInteger(month) || !Number.isSafeInteger(day)) {
    return dateKey;
  }
  const date = new Date(year, month - 1, day);
  const base = SHORT_DATE_FMT.format(date);
  return date.getFullYear() === new Date(nowMs).getFullYear() ? base : `${base} ${date.getFullYear()}`;
}

/**
 * Daily counted-spend adapter for challenge classification.
 * computeDailyTotals only covers a single local month, while a challenge
 * window can span months, so bucket locally here mirroring its counted-
 * spend rules (expense-only, no Transfer by category or payment method,
 * not deleted, amount > 0) over [startMs, endMs], keyed by local date.
 */
function buildDailySpendPaise(
  txs: readonly {
    amountPaise: number;
    isIncome: boolean;
    category: string;
    paymentMethod?: string | null;
    timestampMs: number;
    isDeleted?: boolean;
  }[],
  startMs: number,
  endMs: number,
): Record<string, number> {
  const totals: Record<string, number> = {};
  for (const tx of txs) {
    if (tx.isIncome || tx.isDeleted || tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER') continue;
    if (!Number.isFinite(tx.amountPaise) || tx.amountPaise <= 0) continue;
    if (!Number.isFinite(tx.timestampMs)) continue;
    if (tx.timestampMs < startMs || tx.timestampMs > endMs) continue;
    const key = dateKeyOfLocal(tx.timestampMs);
    totals[key] = (totals[key] ?? 0) + tx.amountPaise;
  }
  return totals;
}

/**
 * Counted category spend in [startMs, endMsExclusive), mirroring the
 * forecast counted-spend rules: expense only, not deleted, amount > 0,
 * category match, and neither Transfer guard (category or payment
 * method) matched.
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

export default function PlanScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const trackedBills = useKharchaStore((s) => s.trackedBills);
  const goals = useKharchaStore((s) => s.goals);
  const challenges = useKharchaStore((s) => s.challenges);
  const budgets = useKharchaStore((s) => s.budgets);
  const categoryLimitsPaise = useKharchaStore((s) => s.categoryLimitsPaise);
  const transactions = useKharchaStore((s) => s.transactions);
  const markBillPaid = useKharchaStore((s) => s.markBillPaid);
  const skipBillOccurrence = useKharchaStore((s) => s.skipBillOccurrence);
  const theme = Palette[themeMode];

  const [tab, setTab] = useState<PlanTab>('Bills');
  const [sheetVisible, setSheetVisible] = useState(false);
  const [editingBill, setEditingBill] = useState<TrackedBill | null>(null);
  const [goalSheetVisible, setGoalSheetVisible] = useState(false);
  const [editingGoal, setEditingGoal] = useState<Goal | null>(null);
  const [linkGoal, setLinkGoal] = useState<Goal | null>(null);
  const [challengeSheetVisible, setChallengeSheetVisible] = useState(false);
  const [editingChallenge, setEditingChallenge] = useState<Challenge | null>(null);
  const [budgetSheetVisible, setBudgetSheetVisible] = useState(false);
  const [editingBudget, setEditingBudget] = useState<BudgetRow | null>(null);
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

  const sortedGoals = useMemo(
    () => [...goals].sort((a, b) => b.createdAtMs - a.createdAtMs),
    [goals],
  );

  const sortedChallenges = useMemo(
    () =>
      [...challenges].sort(
        (a, b) => b.startMs - a.startMs || b.createdAtMs - a.createdAtMs,
      ),
    [challenges],
  );

  const budgetGroups = useMemo(() => {
    // Migration-on-read: real budget rows when present, otherwise LIMIT
    // rows synthesised from the legacy category limits (old installs keep
    // their budgets here). Only active rows are listed.
    const active = effectiveBudgets(budgets, categoryLimitsPaise).filter((b) => b.active);
    return {
      limits: active.filter((b) => b.kind === 'LIMIT'),
      expected: active.filter((b) => b.kind === 'EXPECTED'),
      target: active.filter((b) => b.kind === 'TARGET'),
      total: active.length,
    };
  }, [budgets, categoryLimitsPaise]);

  const txById = useMemo(() => {
    const map = new Map<string, (typeof transactions)[number]>();
    for (const tx of transactions) map.set(String(tx.id), tx);
    return map;
  }, [transactions]);

  const money = (paise: number) => (stealth ? '•••••' : formatPaise(paise));

  const openCreate = () => {
    if (tab === 'Budgets') {
      setEditingBudget(null);
      setBudgetSheetVisible(true);
      return;
    }
    if (tab === 'Challenges') {
      setEditingChallenge(null);
      setChallengeSheetVisible(true);
      return;
    }
    if (tab === 'Goals') {
      setEditingGoal(null);
      setGoalSheetVisible(true);
      return;
    }
    setEditingBill(null);
    setSheetVisible(true);
  };

  const openEdit = (bill: TrackedBill) => {
    setEditingBill(bill);
    setSheetVisible(true);
  };

  const openEditGoal = (goal: Goal) => {
    setEditingGoal(goal);
    setGoalSheetVisible(true);
  };

  const openEditChallenge = (challenge: Challenge) => {
    setEditingChallenge(challenge);
    setChallengeSheetVisible(true);
  };

  const openEditBudget = (budget: BudgetRow) => {
    setEditingBudget(budget);
    setBudgetSheetVisible(true);
  };

  const renderGoalRow = (goal: Goal) => {
    // Adapter: only linked real transactions count, and only when they are
    // not soft-deleted, not Transfer (by category or payment method), and
    // not income. computeGoalProgress re-guards the rest (duplicates,
    // future dates, invalid amounts, target cap).
    const contributions: GoalContributionView[] = [];
    for (const txId of goal.linkedTxIds) {
      const tx = txById.get(txId);
      if (!tx || tx.isDeleted || tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER' || tx.isIncome) {
        continue;
      }
      contributions.push({ txId, amountPaise: tx.amountPaise, timestampMs: tx.timestampMs });
    }
    const progress = computeGoalProgress(
      { targetPaise: goal.targetPaise, contributions },
      nowMs,
    );
    const savedPaise = progress?.savedPaise ?? 0;
    const remainingPaise = progress?.remainingPaise ?? goal.targetPaise;
    const pctFloored = progress?.pctFloored ?? 0;
    const funded = progress !== null && remainingPaise === 0;

    let paceText: string | null = null;
    if (!funded && goal.targetDateMs !== null && goal.targetDateMs > nowMs) {
      const monthsLeft = Math.max(1, Math.ceil((goal.targetDateMs - nowMs) / (30 * DAY_MS)));
      const pacePaise = goalMonthlyPace({
        savedPaise,
        targetPaise: goal.targetPaise,
        monthsLeft,
      });
      if (pacePaise !== null && pacePaise > 0) {
        paceText = `${money(pacePaise)}/mo by ${SHORT_DATE_FMT.format(new Date(goal.targetDateMs))}`;
      }
    }

    const remainingLabel = funded
      ? 'Funded'
      : stealth
        ? 'remaining amount hidden'
        : `${formatPaise(remainingPaise)} remaining`;
    return (
      <PressableScale
        key={goal.id}
        onPress={() => openEditGoal(goal)}
        accessibilityRole="button"
        accessibilityLabel={`Edit ${goal.name} goal, ${pctFloored} percent funded, ${remainingLabel}`}
        style={[
          styles.billCard,
          styles.goalCard,
          { backgroundColor: theme.surface1, borderColor: theme.hairline },
        ]}
      >
        <View style={styles.billTopRow}>
          <View style={[styles.tile, { backgroundColor: theme.surface2 }]}>
            <Text style={[styles.tileText, { color: theme.accent }]}>{initialOf(goal.name)}</Text>
          </View>
          <View style={styles.flex}>
            <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
              {goal.name}
            </Text>
            <Text style={[Type.rowSub, { color: theme.ink2 }]}>
              {funded ? 'Funded' : `${pctFloored}% · ${money(remainingPaise)} left`}
            </Text>
          </View>
          <Text
            accessibilityLabel={stealth ? 'Target amount hidden' : undefined}
            style={[Type.amount, { color: theme.ink }]}
          >
            {money(goal.targetPaise)}
          </Text>
          <PressableScale
            onPress={(e) => {
              e.stopPropagation();
              setLinkGoal(goal);
            }}
            accessibilityRole="button"
            accessibilityLabel={`Add transactions to ${goal.name}`}
            hitSlop={8}
            style={[styles.linkBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline }]}
          >
            <Plus size={16} color={theme.ink2} />
          </PressableScale>
        </View>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={[styles.progressTrack, { backgroundColor: theme.surface3 }]}
        >
          <View
            style={[
              styles.progressFill,
              { width: `${pctFloored}%`, backgroundColor: theme.accent },
            ]}
          />
        </View>
        {paceText ? (
          <Text style={[Type.rowSub, styles.paceText, { color: theme.ink2 }]}>{paceText}</Text>
        ) : null}
      </PressableScale>
    );
  };

  const renderChallengeRow = (challenge: Challenge) => {
    // Challenge truth is derived on every render from real counted spend
    // in the window; nothing clean/failed is ever stored. Today stays
    // today-open inside the classifier, so it never counts as clean here.
    const dailySpendPaise = buildDailySpendPaise(
      transactions,
      challenge.startMs,
      challenge.endMs,
    );
    const classified = classifyChallengeDays({
      startMs: challenge.startMs,
      endMs: challenge.endMs,
      dailySpendPaise,
      dailyLimitPaise: challenge.dailyLimitPaise,
      graceDaysAllowed: challenge.graceDaysAllowed,
      nowMs,
    });
    const pct = classified
      ? (challengeProgressPct(classified, classified.days.length) ?? 0)
      : 0;
    const ended = challenge.endMs < nowMs;
    let status: string;
    let failed = false;
    if (!classified) {
      status = 'Status unavailable';
    } else if (classified.failed) {
      failed = true;
      const firstSpent = classified.days.find((d) => d.kind === 'spent');
      status = `Failed on ${firstSpent ? formatDateKey(firstSpent.dateKey, nowMs) : '—'}`;
    } else if (ended) {
      status = `Finished · ${classified.cleanDays} clean days · ${classified.graceUsed} grace used`;
    } else {
      status = `${classified.cleanDays} clean days · ${classified.graceUsed} grace used`;
    }
    const streakText = classified
      ? `Longest streak ${classified.longestCleanStreak} day${classified.longestCleanStreak === 1 ? '' : 's'}`
      : null;
    const limitLabel = stealth
      ? 'daily limit hidden'
      : `daily limit ${formatPaise(challenge.dailyLimitPaise)} per day`;
    return (
      <PressableScale
        key={challenge.id}
        onPress={() => openEditChallenge(challenge)}
        accessibilityRole="button"
        accessibilityLabel={`Edit ${challenge.name} challenge, ${status}${streakText ? `, ${streakText}` : ''}, ${limitLabel}`}
        style={[
          styles.billCard,
          styles.challengeCard,
          { backgroundColor: theme.surface1, borderColor: theme.hairline },
        ]}
      >
        <View style={styles.billTopRow}>
          <View style={[styles.tile, { backgroundColor: theme.surface2 }]}>
            <Text style={[styles.tileText, { color: theme.accent }]}>{initialOf(challenge.name)}</Text>
          </View>
          <View style={styles.flex}>
            <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
              {challenge.name}
            </Text>
            <Text style={[Type.rowSub, { color: failed ? theme.warn : theme.ink2 }]}>{status}</Text>
          </View>
          <Text
            accessibilityLabel={stealth ? 'Daily limit hidden' : undefined}
            style={[Type.amount, { color: theme.ink }]}
          >
            {money(challenge.dailyLimitPaise)}
          </Text>
        </View>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={[styles.progressTrack, { backgroundColor: theme.surface3 }]}
        >
          <View
            style={[
              styles.progressFill,
              { width: `${pct}%`, backgroundColor: failed ? theme.warn : theme.accent },
            ]}
          />
        </View>
        {streakText ? (
          <Text style={[Type.rowSub, styles.paceText, { color: theme.ink2 }]}>{streakText}</Text>
        ) : null}
      </PressableScale>
    );
  };

  const renderBudgetRow = (budget: BudgetRow) => {
    const cycleWindow = budgetWindowFor(nowMs, budget.cycleStartDay);
    let spentPaise = 0;
    let carryPaise = 0;
    let effectivePaise = budget.basePaise;
    if (cycleWindow) {
      spentPaise = categorySpendInWindow(
        transactions,
        budget.category,
        cycleWindow.startMs,
        cycleWindow.endMsExclusive,
      );
      if (budget.rolloverEnabled) {
        // Single-period carry: only the immediately previous window feeds
        // this one, and only when the row predates this window (legacy
        // synthesised rows carry createdAtMs 0, so they always qualify).
        // The oracle takes a missing prev as null -> carry 0.
        const prevWindow = budgetWindowFor(cycleWindow.startMs - 1, budget.cycleStartDay);
        const prevSpendPaise = prevWindow
          ? categorySpendInWindow(
              transactions,
              budget.category,
              prevWindow.startMs,
              prevWindow.endMsExclusive,
            )
          : 0;
        const prev =
          budget.createdAtMs < cycleWindow.startMs
            ? { basePaise: budget.basePaise, spentPaise: prevSpendPaise }
            : null;
        carryPaise = rolloverCarryPaise(prev) ?? 0;
        effectivePaise = effectiveLimitPaise(budget.basePaise, carryPaise) ?? budget.basePaise;
      }
    }
    const usage = cycleWindow
      ? budgetUsage(
          spentPaise,
          effectivePaise,
          nowMs - cycleWindow.startMs,
          cycleWindow.endMsExclusive - cycleWindow.startMs,
        )
      : null;
    const pctFloored = usage?.pctFloored ?? 0;
    const barPct = Math.min(100, pctFloored);
    // Only LIMIT rows cap/alert: EXPECTED/TARGET never show warn/over
    // colours or words, whatever their percentage.
    const isLimit = budget.kind === 'LIMIT';
    const statusText = isLimit && usage?.isOver ? 'Over limit' : isLimit && usage?.warn ? 'Near limit' : null;
    const carryNote =
      carryPaise > 0
        ? ` · +${money(carryPaise)} carried`
        : carryPaise < 0
          ? ` · ${money(carryPaise)} carried`
          : '';
    const subText = isLimit
      ? `${money(spentPaise)} of ${money(effectivePaise)}${carryNote}`
      : `${pctFloored}% of ${money(effectivePaise)}${carryNote}`;
    const kindLabel = isLimit ? 'Limit' : budget.kind === 'EXPECTED' ? 'Expected' : 'Target';
    return (
      <PressableScale
        key={budget.id}
        onPress={() => openEditBudget(budget)}
        accessibilityRole="button"
        accessibilityLabel={`Edit ${budget.category} ${kindLabel.toLowerCase()} budget, ${pctFloored} percent used${
          statusText ? `, ${statusText.toLowerCase()}` : ''
        }, ${stealth ? 'amounts hidden' : `${formatPaise(spentPaise)} of ${formatPaise(effectivePaise)}`}`}
        style={[
          styles.billCard,
          styles.budgetCard,
          { backgroundColor: theme.surface1, borderColor: theme.hairline },
        ]}
      >
        <View style={styles.billTopRow}>
          <View style={[styles.tile, { backgroundColor: theme.surface2 }]}>
            <Text style={[styles.tileText, { color: theme.accent }]}>{initialOf(budget.category)}</Text>
          </View>
          <View style={styles.flex}>
            <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
              {budget.category}
            </Text>
            <Text style={[Type.rowSub, { color: theme.ink2 }]}>{subText}</Text>
          </View>
          <Text
            accessibilityLabel={stealth ? 'Budget amount hidden' : undefined}
            style={[Type.amount, { color: theme.ink }]}
          >
            {money(effectivePaise)}
          </Text>
        </View>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={[styles.progressTrack, { backgroundColor: theme.surface3 }]}
        >
          <View
            style={[
              styles.progressFill,
              { width: `${barPct}%`, backgroundColor: statusText ? theme.warn : theme.accent },
            ]}
          />
        </View>
        {statusText ? (
          <Text style={[Type.rowSub, styles.paceText, { color: theme.warn }]}>{statusText}</Text>
        ) : null}
      </PressableScale>
    );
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

  const renderBudgetGroup = (title: string, rows: BudgetRow[]) => {
    if (rows.length === 0) return null;
    return (
      <View key={title}>
        <Text
          accessibilityRole="header"
          style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}
        >
          {title} · {rows.length}
        </Text>
        <View>{rows.map(renderBudgetRow)}</View>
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
          accessibilityLabel={
            tab === 'Budgets'
              ? 'Add budget'
              : tab === 'Challenges'
                ? 'Add challenge'
                : tab === 'Goals'
                  ? 'Add goal'
                  : 'Add bill'
          }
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
      ) : tab === 'Goals' ? (
        sortedGoals.length === 0 ? (
          <ExpressiveEmptyState
            theme={theme}
            icon={<Target size={36} color={theme.ink3} weight="duotone" />}
            title="No goals yet"
            subtitle="Tap + to set a target. Progress comes from linked transactions."
          />
        ) : (
          <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
            <View>{sortedGoals.map(renderGoalRow)}</View>
          </ScrollView>
        )
      ) : tab === 'Challenges' ? (
        sortedChallenges.length === 0 ? (
          <ExpressiveEmptyState
            theme={theme}
            icon={<Flame size={36} color={theme.ink3} weight="duotone" />}
            title="No challenges yet"
            subtitle="Tap + to set a daily spending limit. Clean days are worked out from your real spending."
          />
        ) : (
          <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
            <View>{sortedChallenges.map(renderChallengeRow)}</View>
          </ScrollView>
        )
      ) : tab === 'Budgets' ? (
        budgetGroups.total === 0 ? (
          <ExpressiveEmptyState
            theme={theme}
            icon={<Wallet size={36} color={theme.ink3} weight="duotone" />}
            title="No budgets yet"
            subtitle="Tap + to set a limit, an expected amount, or a target for a category."
          />
        ) : (
          <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
            {renderBudgetGroup('Limits', budgetGroups.limits)}
            {renderBudgetGroup('Expected', budgetGroups.expected)}
            {renderBudgetGroup('Target', budgetGroups.target)}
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

      <GoalEditSheet
        visible={goalSheetVisible}
        goal={editingGoal}
        onClose={() => setGoalSheetVisible(false)}
      />

      <AddToGoalSheet
        visible={linkGoal !== null}
        goal={linkGoal}
        transactions={transactions}
        goals={goals}
        onClose={() => setLinkGoal(null)}
      />

      <ChallengeEditSheet
        visible={challengeSheetVisible}
        challenge={editingChallenge}
        onClose={() => setChallengeSheetVisible(false)}
      />

      <BudgetEditSheet
        visible={budgetSheetVisible}
        row={editingBudget}
        transactions={transactions}
        onClose={() => setBudgetSheetVisible(false)}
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
  goalCard: {
    marginBottom: Space[3],
  },
  challengeCard: {
    marginBottom: Space[3],
  },
  budgetCard: {
    marginBottom: Space[3],
  },
  progressTrack: {
    height: 8,
    borderRadius: Radius.pill,
    overflow: 'hidden',
    marginTop: Space[3],
  },
  progressFill: {
    height: '100%',
    borderRadius: Radius.pill,
  },
  paceText: {
    marginTop: Space[2],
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
  linkBtn: {
    width: 36,
    height: 36,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
});
