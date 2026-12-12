import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { AppState, ActivityIndicator, FlatList, Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import AsyncStorage from '@react-native-async-storage/async-storage';
import { router, useFocusEffect } from 'expo-router';
import { SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context';
import Svg, { Circle } from 'react-native-svg';
import * as Haptics from 'expo-haptics';
import { Repeat, ShareNetwork, X } from 'phosphor-react-native';
import { KharchaEngine, type KharchaTransaction, type RecurringSubscription } from '../../modules/kharcha-engine';
import { CategoryDetailSheet } from '../../src/components/CategoryDetailSheet';
import { Dialog } from '../../src/components/Dialog';
import { ExpressiveEmptyState } from '../../src/components/ExpressiveEmptyState';
import { PressableScale } from '../../src/components/PressableScale';
import { SpendingHeatmap } from '../../src/components/SpendingHeatmap';
import { MonthBars } from '../../src/components/MonthBars';
import { PaydayCard } from '../../src/components/PaydayCard';
import { TransactionEditModal } from '../../src/components/TransactionEditModal';
import { WhereItWentList } from '../../src/components/WhereItWentList';
import { WavyMeter } from '../../src/components/WavyMeter';
import { useKharchaStore } from '../../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../../src/theme/tokens';
import { CATEGORIES, formatPaise, formatPaiseWhole, parseRupeesToPaise } from '../../src/utils/money';
import { computeCategoryBudgetStatus, type BudgetTrafficStatus, type CategoryBudgetStatus } from '../../src/utils/categoryBudgets';
import { budgetUsage } from '../../src/utils/budgetWindows';
import { computeEffectiveBudget } from '../../src/utils/budgetRollover';
import { computeConsistencyScore } from '../../src/utils/consistency';
import { computeMonthForecast } from '../../src/utils/forecast';
import { computeRecurringCommitments, detectPriceChanges } from '../../src/utils/recurringCommitments';
import { computeSavingsRate } from '../../src/utils/savingsRate';
import { buildMonthlySeries } from '../../src/utils/periodSeries';
import { buildCategoryBreakdown } from '../../src/utils/breakdown';
import { getCategoryColor } from '../../src/utils/categoryColors';
import { deriveBalanceAsOf, derivedBalancesByAccount } from '../../src/utils/accountBalance';
import { accountKeyFor } from '../../src/utils/accountKey';
import type { PaydayCommitmentLike } from '../../src/utils/paydayProjection';
import { buildPaydayTimeline, type PaydayTimelineBillLike, type PaydayTimelineCardLike } from '../../src/utils/paydayTimeline';
import { detectBillsDueFacts, detectCardUseFacts, detectCategorySpikes, detectLargeTransactions } from '../../src/utils/insightFacts';
import { detectLateNightSpend, detectSpendingBurst, detectWeeklySpike } from '../../src/utils/conscience';
import { effectiveBudgets, insightDismissalKey, isInsightDismissed } from '../../src/utils/storeHelpers';
import { shareCard, type ShareCardPeriod } from '../../src/utils/shareCard';

const SHORT_DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });
const MONTH_YEAR_FMT = new Intl.DateTimeFormat('en-IN', { month: 'long', year: 'numeric' });

/** Trailing-window range label, e.g. '10 Nov – 10 Dec 2026' (start year only when it differs). */
function formatWindowRange(startMsValue: number, endMsValue: number): string {
  const start = new Date(startMsValue);
  const end = new Date(endMsValue);
  const startYear = start.getFullYear() === end.getFullYear() ? '' : ` ${start.getFullYear()}`;
  return `${SHORT_DATE_FMT.format(start)}${startYear} – ${SHORT_DATE_FMT.format(end)} ${end.getFullYear()}`;
}
const DISMISSED_RECURRING_STORAGE_KEY = 'kharcha.dismissedRecurringKeys.v1';

type PeriodFilter = '7d' | '30d' | '1y';
const PERIOD_OPTIONS: { key: PeriodFilter; label: string; days: number }[] = [
  { key: '7d', label: 'Week', days: 7 },
  { key: '30d', label: 'Month', days: 30 },
  { key: '1y', label: 'Year', days: 365 },
];

// Product choice: a burst is >= 4 counted purchases inside one hour
// (detector minimum is 2; 4/hour reads as a burst, not normal shopping).
const BURST_DETECTOR_OPTS: { minCount: number; windowMs: number } = { minCount: 4, windowMs: 60 * 60 * 1000 };

interface InsightFactRow {
  reactKey: string;
  label: string;
  dismissKey: string;
}

/** Category-budget row plus its pace excess in days (cycle-based when an
 * effective budget exists, calendar-month otherwise) and the cycle end. */
interface InsightCategoryBudgetStatus extends CategoryBudgetStatus {
  daysOverPace: number;
  cycleEndMs: number;
}

// Local YYYY-MM-DD of ms — the late-night dismissal id, so dismissing
// tonight's nag never hides tomorrow's (a new day is a new key).
function localDateKey(ms: number): string {
  const d = new Date(ms);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

// Merchant identity for payday dedupe: trim, lowercase, collapse
// internal whitespace (mirrors insightFacts' internal normaliser).
function normalizeMerchantName(merchant: string): string {
  return merchant.trim().toLowerCase().replace(/\s+/g, ' ');
}

/** Title-case each word's first letter, leaving the rest untouched (mirrors prettifyBankName in accounts.tsx). */
function prettifyBankName(name: string): string {
  return name
    .trim()
    .split(/\s+/)
    .filter(Boolean)
    .map((word) => word.charAt(0).toUpperCase() + word.slice(1))
    .join(' ');
}

// Local Monday 00:00 of the week containing ms. Mirrors mondayStartMs in
// conscience.ts (the weekly-spike detector's own current-week start), so
// the dismissal id tracks the detector's week exactly.
function mondayStartMs(ms: number): number {
  const d = new Date(ms);
  const backToMonday = (d.getDay() + 6) % 7;
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() - backToMonday).getTime();
}

function suggestedBudgetRupees(
  txs: {
    amountPaise: number;
    isIncome: boolean;
    category: string;
    paymentMethod?: string | null;
    timestampMs: number;
    isDeleted?: boolean;
  }[],
  category: string,
  nowMs: number,
): number | null {
  const now = new Date(nowMs);
  let totalPaise = 0;
  for (let back = 1; back <= 3; back += 1) {
    const monthStart = new Date(now.getFullYear(), now.getMonth() - back, 1);
    const monthEnd = new Date(now.getFullYear(), now.getMonth() - back + 1, 1);
    let sum = 0;
    let rows = 0;
    for (const t of txs) {
      if (
        t.isDeleted ||
        t.isIncome ||
        t.category !== category ||
        t.category === 'Transfer' ||
        t.paymentMethod === 'TRANSFER'
      ) {
        continue;
      }
      if (t.timestampMs >= monthStart.getTime() && t.timestampMs < monthEnd.getTime()) {
        sum += t.amountPaise;
        rows += 1;
      }
    }
    if (rows === 0) return null;
    totalPaise += sum;
  }
  return Math.round(totalPaise / 3 / 100);
}

export default function InsightsScreen() {
  const insets = useSafeAreaInsets();
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const stealth = useKharchaStore((s) => s.stealth);
  const transactions = useKharchaStore((s) => s.transactions);
  const recurring = useKharchaStore((s) => s.recurring);
  const trackedBills = useKharchaStore((s) => s.trackedBills);
  const accounts = useKharchaStore((s) => s.accounts);
  const categoryLimitsPaise = useKharchaStore((s) => s.categoryLimitsPaise);
  const budgets = useKharchaStore((s) => s.budgets);
  const consciencePrefs = useKharchaStore((s) => s.consciencePrefs);
  const insightDismissals = useKharchaStore((s) => s.insightDismissals);
  const dismissInsight = useKharchaStore((s) => s.dismissInsight);
  const setCategoryLimit = useKharchaStore((s) => s.setCategoryLimit);
  const drainSms = useKharchaStore((s) => s.drainSms);
  const theme = Palette[themeMode];
  const hydrated = useKharchaStore((s) => s.hydrated);
  const errorMsg = useKharchaStore((s) => s.errorMsg);
  const hydrate = useKharchaStore((s) => s.hydrate);
  const [syncMsg, setSyncMsg] = useState<string | null>(null);
  const [scanning, setScanning] = useState(false);
  const [period, setPeriod] = useState<PeriodFilter>('30d');
  const [selectedCategory, setSelectedCategory] = useState<string | null>(null);
  const [editingCategory, setEditingCategory] = useState<string | null>(null);
  const [limitInput, setLimitInput] = useState('');
  const [limitError, setLimitError] = useState<string | null>(null);
  const [dismissedRecurringKeys, setDismissedRecurringKeys] = useState<Set<string>>(() => new Set());
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [detailSelection, setDetailSelection] = useState<{ title: string; categories: string[] } | null>(null);
  const [editingTx, setEditingTx] = useState<KharchaTransaction | null>(null);

  useEffect(() => {
    let cancelled = false;
    AsyncStorage.getItem(DISMISSED_RECURRING_STORAGE_KEY)
      .then((raw) => {
        if (cancelled || !raw) return;
        const parsed = JSON.parse(raw);
        if (!Array.isArray(parsed)) return;
        const loaded = parsed.filter((k): k is string => typeof k === 'string');
        if (loaded.length === 0) return;
        setDismissedRecurringKeys((prev) => new Set([...prev, ...loaded]));
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, []);

  const visibleRecurring = useMemo(
    () =>
      recurring.filter(
        (sub) =>
          // Current key merchant-cadence; pre-upgrade saved keys were
          // merchant-amount-cadence under the same storage key, so both
          // formats must keep hiding the dismissed subscription.
          !dismissedRecurringKeys.has(`${sub.merchant}-${sub.cadence}`) &&
          !dismissedRecurringKeys.has(`${sub.merchant}-${sub.amountPaise}-${sub.cadence}`),
      ),
    [recurring, dismissedRecurringKeys]
  );

  const monthOutlook = useMemo(() => {
    const forecast = computeMonthForecast(transactions, nowMs);
    const nowDate = new Date(nowMs);
    const monthStartMs = new Date(nowDate.getFullYear(), nowDate.getMonth(), 1).getTime();
    let monthIncomePaise = 0;
    const latestByAccount = new Map<string, { bal: number; ts: number }>();
    for (const t of transactions) {
      // Incoming own-account transfers are not income (same guards the
      // effective-spend forecast applies), even when restored rows keep
      // isIncome on the transfer leg.
      if (
        t.isIncome &&
        !t.isDeleted &&
        t.category !== 'Transfer' &&
        t.paymentMethod !== 'TRANSFER' &&
        t.timestampMs >= monthStartMs &&
        t.timestampMs <= nowMs
      ) {
        monthIncomePaise += t.amountPaise;
      }
      if (!t.isDeleted && t.timestampMs <= nowMs && t.balancePaise != null) {
        // Canonical identity: casing variants of one bank+mask are one
        // account, and only its newest snapshot counts toward runway.
        const key = accountKeyFor({ bank: t.bankName, mask: t.accountMask });
        if (key) {
          const prev = latestByAccount.get(key);
          if (!prev || t.timestampMs >= prev.ts) {
            latestByAccount.set(key, { bal: t.balancePaise, ts: t.timestampMs });
          }
        }
      }
    }
    let liquidPaise = 0;
    for (const entry of latestByAccount.values()) liquidPaise += entry.bal;
    liquidPaise = Math.max(0, liquidPaise);
    const savings = computeSavingsRate(monthIncomePaise, forecast.spentPaise, forecast.elapsedDays);
    const usual = forecast.usualPaise;
    const runwayMonths =
      usual !== null && usual > 0 && liquidPaise > 0 ? Math.floor((liquidPaise / usual) * 10) / 10 : null;
    return { forecast, savings, liquidPaise, runwayMonths, monthIncomePaise };
  }, [transactions, nowMs]);

  const monthlySeries = useMemo(
    () => buildMonthlySeries(transactions, nowMs, 6),
    [transactions, nowMs],
  );

  // Where-it-went, this month so far: half-open [monthStartMs, nowMs + 1).
  // buildCategoryBreakdown has no nowMs param, so toMs = nowMs + 1 is what
  // cuts future-dated rows (timestampMs >= toMs excluded). The per-category
  // tx map below mirrors breakdown's counting rules exactly, so the sheet
  // always reconciles with the row totals it was opened from.
  const whereItWent = useMemo(() => {
    const nowDate = new Date(nowMs);
    const monthStartMs = new Date(nowDate.getFullYear(), nowDate.getMonth(), 1).getTime();
    const toMs = nowMs + 1;
    const breakdown = buildCategoryBreakdown(transactions, monthStartMs, toMs);
    const txsByCategory = new Map<string, KharchaTransaction[]>();
    for (const t of transactions) {
      if (!t || t.isIncome || t.isDeleted) continue;
      const trimmed = typeof t.category === 'string' ? t.category.trim() : '';
      if (trimmed === 'Transfer' || t.paymentMethod === 'TRANSFER') continue;
      if (!Number.isSafeInteger(t.amountPaise) || t.amountPaise <= 0) continue;
      if (!Number.isFinite(t.timestampMs) || t.timestampMs < monthStartMs || t.timestampMs >= toMs) continue;
      const key = trimmed === '' || trimmed === 'Other' ? 'Other' : trimmed;
      const list = txsByCategory.get(key);
      if (list) list.push(t);
      else txsByCategory.set(key, [t]);
    }
    return { rows: breakdown.rows, totalPaise: breakdown.totalPaise, txsByCategory };
  }, [transactions, nowMs]);

  // Worth-noting facts, in severity order: bills-due (dated obligation) >
  // card-use > burst > late-night > weekly-spike > spike > large-tx.
  // Conscience detectors sit below the money-obligation facts. A detector
  // whose pref is off never runs at all (no wasted work, no fact).
  //
  // Dismissal is severity-bucketed via insightDismissalKey(kind, id, bucket)
  // so dismissing a warning never hides a bigger later one:
  // - spike / weekly-spike: bucket = floor(pctOver / 25) — dismissing a
  //   spike at pctOver 62 (bucket 2) re-alerts at 75+ (bucket 3).
  // - card-use: bucket = floor(utilizationPct / 10).
  // - large-tx: bucket = multiple (already floored by the detector).
  // - bills-due: bucket 0, id carries dueMs so the next occurrence is a
  //   fresh key.
  // - burst: bucket 0, id = window start; late-night: bucket 0, id = the
  //   local day of the latest spend — each occurrence dismisses separately.
  // The card-usage detector is arithmetic-only; this caller filters rows
  // to type === 'card', joining each card row to its derived balance
  // (null when the key is absent from the map).
  const insightFactRows = useMemo<InsightFactRow[]>(() => {
    const derivedByAccount = derivedBalancesByAccount(transactions, nowMs);
    // Boundary adaptation: store ids are numeric, InsightTxLike ids are strings.
    const insightTxs = transactions.map((t) => ({
      id: String(t.id),
      merchant: t.merchant,
      amountPaise: t.amountPaise,
      isIncome: t.isIncome,
      category: t.category,
      paymentMethod: t.paymentMethod,
      timestampMs: t.timestampMs,
      isDeleted: t.isDeleted,
    }));
    // ConscienceTxLike additionally reads paymentMethod (TRANSFER rows are
    // not counted spend); every other field mirrors the mapping above.
    const conscienceTxs = transactions.map((t) => ({
      merchant: t.merchant,
      amountPaise: t.amountPaise,
      isIncome: t.isIncome,
      category: t.category,
      paymentMethod: t.paymentMethod,
      timestampMs: t.timestampMs,
      isDeleted: t.isDeleted,
    }));

    // Exclude dismissed burst windows during selection: the detector
    // returns one winning window, so re-running it without the dismissed
    // window's rows lets a later qualifying burst surface instead of
    // the caller simply swallowing the (already dismissed) first burst.
    let eligibleTxs = conscienceTxs;
    let burst = consciencePrefs.burst
      ? detectSpendingBurst(eligibleTxs, nowMs, BURST_DETECTOR_OPTS)
      : null;
    while (
      burst &&
      isInsightDismissed(
        insightDismissals,
        insightDismissalKey('burst', String(burst.windowStartMs), 0),
      )
    ) {
      const dismissedStart = burst.windowStartMs;
      const dismissedEnd = dismissedStart + BURST_DETECTOR_OPTS.windowMs;
      // Remove cumulatively from the shrinking eligible set: filtering the
      // original rows each pass would resurrect the previous burst and
      // alternate between two dismissed windows forever.
      eligibleTxs = eligibleTxs.filter(
        (t) => !(t.timestampMs >= dismissedStart && t.timestampMs <= dismissedEnd),
      );
      const nextBurst = detectSpendingBurst(eligibleTxs, nowMs, BURST_DETECTOR_OPTS);
      if (!nextBurst || nextBurst.windowStartMs === dismissedStart) break;
      burst = nextBurst;
    }
    const lateNight = consciencePrefs.lateNight
      ? detectLateNightSpend(conscienceTxs, nowMs)
      : null;
    const weeklySpike = consciencePrefs.weeklySpike
      ? detectWeeklySpike(conscienceTxs, nowMs)
      : null;

    const amt = (paise: number) => (stealth ? '••••' : formatPaise(paise));
    const rows: InsightFactRow[] = [];
    const pushRow = (dismissKey: string, label: string, reactKey: string) => {
      if (!isInsightDismissed(insightDismissals, dismissKey)) {
        rows.push({ reactKey, label, dismissKey });
      }
    };

    for (const f of detectBillsDueFacts(trackedBills, nowMs)) {
      const label = `${f.merchant} bill ${amt(f.amountPaise)} due ${SHORT_DATE_FMT.format(new Date(f.dueMs))}`;
      pushRow(
        insightDismissalKey('bills-due', `${f.billId}:${f.dueMs}`, 0),
        label,
        `bill-${f.billId}-${f.dueMs}`,
      );
    }
    for (const f of detectCardUseFacts(
      accounts
        .filter((a) => a.type === 'card')
        .map((a) => ({
          key: a.key,
          bankName: a.bankName,
          mask: a.accountMask,
          creditLimitPaise: a.creditLimitPaise,
          derivedBalancePaise: derivedByAccount.get(a.key) ?? null,
        })),
    )) {
      // Stealth: the utilization % is a figure too — mask it with words.
      // The detector only flags >=80% utilization, so "near its credit
      // limit" stays accurate; the severity bucket above still uses the
      // real percentage either way. The row label doubles as the a11y
      // label at render, so both surfaces stay masked together.
      const cardLabel = stealth
        ? `${f.label} is near its credit limit`
        : `${f.label} is at ${f.utilizationPctFloored}% of its credit limit`;
      pushRow(
        insightDismissalKey('card-use', f.key, Math.floor(f.utilizationPctFloored / 10)),
        cardLabel,
        `card-${f.key}`,
      );
    }
    if (burst) {
      pushRow(
        insightDismissalKey('burst', String(burst.windowStartMs), 0),
        `Several purchases in a short burst · ${burst.count} purchases · ${amt(burst.totalPaise)}`,
        `burst-${burst.windowStartMs}`,
      );
    }
    if (lateNight) {
      pushRow(
        insightDismissalKey('late-night', localDateKey(lateNight.latestMs), 0),
        `Late-night spending · ${lateNight.count} purchases · ${amt(lateNight.totalPaise)}`,
        `late-night-${localDateKey(lateNight.latestMs)}`,
      );
    }
    // Small-sample guard: a spike % over a thin prior window reads as
    // false precision, so prior windows with <7 distinct spend days (or a
    // ₹0 usual, unreachable via the detectors but kept explicit) swap the
    // % for a 'based on N days' note. Day counts are not money, so they
    // stay visible in stealth; the % itself is masked there either way.
    const countedForDays = (tx: (typeof conscienceTxs)[number]) =>
      !tx.isIncome &&
      !tx.isDeleted &&
      tx.category !== 'Transfer' &&
      tx.paymentMethod !== 'TRANSFER' &&
      tx.timestampMs <= nowMs &&
      tx.amountPaise > 0;
    if (weeklySpike) {
      const currentWeekStart = mondayStartMs(nowMs);
      const priorWeekDays = new Set<string>();
      for (const tx of conscienceTxs) {
        if (!countedForDays(tx)) continue;
        if (tx.timestampMs >= currentWeekStart - 28 * 86_400_000 && tx.timestampMs < currentWeekStart) {
          priorWeekDays.add(localDateKey(tx.timestampMs));
        }
      }
      const smallSample = priorWeekDays.size < 7 || weeklySpike.usualWeekPaise <= 0;
      const weeklyLabel = smallSample
        ? `Spending this week is higher than usual · based on ${priorWeekDays.size} days · ${amt(weeklySpike.excessPaise)} more`
        : stealth
          ? `Spending this week is higher than usual · ${amt(weeklySpike.excessPaise)} more`
          : `Spending this week is ${weeklySpike.pctOver}% higher than usual · ${amt(weeklySpike.excessPaise)} more`;
      pushRow(
        insightDismissalKey(
          'weekly-spike',
          String(mondayStartMs(nowMs)),
          Math.floor(weeklySpike.pctOver / 25),
        ),
        weeklyLabel,
        `weekly-spike-${mondayStartMs(nowMs)}`,
      );
    }
    for (const f of detectCategorySpikes(insightTxs, nowMs)) {
      // Month-scoped id (severity bucket kept): a spike dismissed in one
      // month must not hide a separate spike in a later month.
      const spikeMonthKey = localDateKey(nowMs).slice(0, 7);
      const nowDateForSpike = new Date(nowMs);
      const priorMonthStart = new Date(nowDateForSpike.getFullYear(), nowDateForSpike.getMonth() - 3, 1).getTime();
      const currentMonthStart = new Date(nowDateForSpike.getFullYear(), nowDateForSpike.getMonth(), 1).getTime();
      const priorCatDays = new Set<string>();
      for (const tx of insightTxs) {
        if (tx.isIncome || tx.isDeleted || tx.category !== f.category || tx.category === 'Transfer') continue;
        if (tx.paymentMethod === 'TRANSFER' || tx.amountPaise <= 0 || tx.timestampMs > nowMs) continue;
        if (tx.timestampMs >= priorMonthStart && tx.timestampMs < currentMonthStart) {
          priorCatDays.add(localDateKey(tx.timestampMs));
        }
      }
      const smallSampleCat = priorCatDays.size < 7 || f.usualPaise <= 0;
      const spikeLabel = smallSampleCat
        ? `${f.category} spending is higher than usual · based on ${priorCatDays.size} days · ${amt(f.excessPaise)} more`
        : stealth
          ? `${f.category} spending is higher than usual · ${amt(f.excessPaise)} more`
          : `${f.category} spending is ${f.pctOver}% higher than usual · ${amt(f.excessPaise)} more`;
      pushRow(
        insightDismissalKey(
          'spike',
          `${spikeMonthKey}:${f.category}`,
          Math.floor(f.pctOver / 25),
        ),
        spikeLabel,
        `spike-${spikeMonthKey}-${f.category}`,
      );
    }
    detectLargeTransactions(insightTxs, nowMs)
      .slice(0, 3)
      .forEach((f, idx) => {
        const merchant = f.merchant.trim();
        const label = merchant
          ? `Unusually large ${amt(f.amountPaise)} at ${merchant}`
          : `Unusually large ${amt(f.amountPaise)}`;
        const largeId = f.txId ?? (merchant ? `${merchant}-${f.amountPaise}` : f.category);
        pushRow(
          insightDismissalKey('large-tx', largeId, f.multiple),
          label,
          `large-${f.txId ?? `${merchant}-${f.amountPaise}-${idx}`}`,
        );
      });

    return rows;
  }, [transactions, trackedBills, accounts, nowMs, consciencePrefs, insightDismissals, stealth]);

  const detailTransactions = useMemo(
    () =>
      detailSelection
        ? detailSelection.categories.flatMap((cat) => whereItWent.txsByCategory.get(cat) ?? [])
        : [],
    [detailSelection, whereItWent.txsByCategory],
  );

  const handleSelectCategory = useCallback((category: string) => {
    setDetailSelection({
      title: category === 'Other' ? 'Uncategorised' : category,
      categories: [category],
    });
  }, []);

  const handleSelectOthers = useCallback((categories: string[]) => {
    setDetailSelection({ title: 'Everything else', categories });
  }, []);

  const closeDetailSheet = useCallback(() => {
    setDetailSelection(null);
  }, []);

  // Same edit seam as Ledger/Pulse: look up the tx, mount TransactionEditModal.
  const handleOpenTransaction = useCallback(
    (txId: number) => {
      setEditingTx(transactions.find((t) => t.id === txId) ?? null);
    },
    [transactions],
  );

  const commitments = useMemo(
    () => computeRecurringCommitments(visibleRecurring, nowMs),
    [visibleRecurring, nowMs],
  );

  // Month-end projection inputs (lite): derived total mirrors the Pulse
  // pill (empty balance map -> null, never 0); commitments adapt BOTH
  // sources — visible recurring subscriptions and active tracked bills
  // (the pill's bill lines already come from tracked bills alone) — so
  // the payday card and the pill book the same obligations. No dated
  // income events exist in the store yet, so the util books dues only.
  // Invalid adapted rows are skipped and flagged partial inside the util.
  const paydayDerivedTotalPaise = useMemo(() => {
    // As-of only: derivedBalancesByAccount falls back to a future
    // snapshot when no anchor is at/before nowMs, which would seed
    // today's projection with tomorrow's balance. Re-derive strictly
    // as of nowMs per key and skip accounts with no eligible snapshot.
    const balances = derivedBalancesByAccount(transactions, nowMs);
    let totalPaise = 0;
    let counted = 0;
    for (const key of balances.keys()) {
      const bal = deriveBalanceAsOf(transactions, key, nowMs);
      if (bal != null) {
        totalPaise += bal;
        counted += 1;
      }
    }
    return counted === 0 ? null : totalPaise;
  }, [transactions, nowMs]);

  // ONE combined obligations memo feeds both payday surfaces: the
  // projection commitments and the 45-day timeline bills are two
  // projections of the same `bills` array, so the dues subtracted in
  // the projection and the bill rows in the timeline can never
  // disagree (one obligations input, no duplicated dedupe math).
  const paydayObligations = useMemo<{
    commitments: PaydayCommitmentLike[];
    bills: PaydayTimelineBillLike[];
  }>(() => {
    // RecurringSubscription carries `merchant` directly (no name
    // field), so the timeline like maps merchant -> merchant,
    // nextExpectedMs -> nextDueMs, lastTimestampMs -> lastPaidMs,
    // occurrences -> paymentsMade, totalPayments null (the detector is
    // open-ended), active true, plus a caller-chosen id for
    // timeline-event identity and sort tie-breaks.
    const fromSubs: PaydayTimelineBillLike[] = visibleRecurring.map((sub, idx) => ({
      id: `sub:${sub.merchant}-${sub.amountPaise}-${sub.cadence}-${idx}`,
      merchant: sub.merchant,
      amountPaise: sub.amountPaise,
      cadence: sub.cadence,
      nextDueMs: sub.nextExpectedMs,
      lastPaidMs: sub.lastTimestampMs,
      paymentsMade: sub.occurrences,
      totalPayments: null,
      active: true,
    }));
    // Dedupe tradeoff: a detected subscription matching an active
    // tracked bill on normalized merchant AND equal amount AND due
    // within 3 days is assumed to be the same obligation seen twice
    // (detector vs manual bill), so the DETECTED copy is suppressed
    // and the tracked bill — with the user's own due date — is kept.
    // Discarding the tracked copy instead would move the obligation to
    // the detector's estimate (possibly next month, where the
    // projection no longer subtracts it). Two genuinely distinct
    // same-merchant/same-amount obligations due within 3 days would
    // undercount by one — accepted over double-booking. Ended bills
    // contribute zero inside the projection util, so they are not
    // pre-filtered here.
    const threeDaysMs = 3 * 86_400_000;
    const activeBills = trackedBills.filter((bill) => bill.active);
    const dedupedSubs = fromSubs.filter(
      (sub) =>
        !activeBills.some(
          (bill) =>
            normalizeMerchantName(bill.merchant) ===
              normalizeMerchantName(sub.merchant) &&
            bill.amountPaise === sub.amountPaise &&
            Math.abs(bill.nextDueMs - sub.nextDueMs) <= threeDaysMs,
        ),
    );
    const fromBills: PaydayTimelineBillLike[] = [];
    for (const bill of activeBills) {
      // A tracked bill satisfies the timeline like directly (id,
      // merchant, cadence, counts all present); its extra schedule
      // fields (fundingAccountKey, note) are ignored by both utils.
      fromBills.push(bill);
    }
    const bills = [...dedupedSubs, ...fromBills];
    const commitments: PaydayCommitmentLike[] = bills.map((b) => ({
      amountPaise: b.amountPaise,
      cadence: b.cadence,
      nextDueMs: b.nextDueMs,
      lastPaidMs: b.lastPaidMs,
      paymentsMade: b.paymentsMade,
      totalPayments: b.totalPayments,
    }));
    return { commitments, bills };
  }, [visibleRecurring, trackedBills]);

  const paydayCommitments = useMemo(
    () => paydayObligations.commitments,
    [paydayObligations],
  );

  // 45-day timeline cards: active card rows only. The label is the
  // prettified bank name plus the masked digits ('••1234'), falling
  // back to 'Card' when the row carries neither; a null statementDay
  // simply yields no close for that card inside the util.
  const paydayTimelineCards = useMemo<PaydayTimelineCardLike[]>(
    () =>
      accounts
        .filter((a) => a.type === 'card' && a.active)
        .map((a) => {
          const bank = prettifyBankName(a.bankName);
          const mask = a.accountMask.trim();
          const label = mask ? `${bank || 'Card'} ••${mask}` : bank || 'Card';
          return { key: a.key, label, statementDay: a.statementDay, active: a.active };
        }),
    [accounts],
  );

  const paydayTimeline = useMemo(
    () => buildPaydayTimeline({ bills: paydayObligations.bills, cards: paydayTimelineCards, nowMs }),
    [paydayObligations.bills, paydayTimelineCards, nowMs],
  );

  // Flagged from the two latest merchant charges, which need not both
  // belong to the recurring series (a one-off purchase at the same
  // merchant can be the latest) — so the row labels this as a change
  // in recent merchant charges, not a subscription price change.
  const priceFlagByMerchant = useMemo(() => {
    const flags = detectPriceChanges(
      transactions,
      visibleRecurring.map((sub) => sub.merchant),
      nowMs,
    );
    const map = new Map<string, (typeof flags)[number]>();
    for (const flag of flags) {
      map.set(flag.merchant.trim().toLowerCase(), flag);
    }
    return map;
  }, [transactions, visibleRecurring, nowMs]);

  const dismissRecurring = useCallback((key: string) => {
    if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
    setDismissedRecurringKeys((prev) => {
      const next = new Set(prev);
      next.add(key);
      AsyncStorage.setItem(DISMISSED_RECURRING_STORAGE_KEY, JSON.stringify([...next])).catch(() => {});
      return next;
    });
  }, [hapticsEnabled]);

  useEffect(() => {
    const sub = AppState.addEventListener('change', (nextState) => {
      if (nextState === 'active') {
        setNowMs(Date.now());
      }
    });
    return () => sub.remove();
  }, []);

  // Refresh the Insights clock when the ledger changes while this
  // screen stays open (a just-posted expense must not read as
  // future-dated), on focus, and at each local midnight so the
  // displayed month advances without an app background cycle. The
  // midnight timer re-arms itself for multi-day foreground sessions;
  // cleanup clears whichever timer is pending.
  useEffect(
    () =>
      useKharchaStore.subscribe((state, prevState) => {
        if (state.transactions !== prevState.transactions) setNowMs(Date.now());
      }),
    [],
  );
  useFocusEffect(
    useCallback(() => {
      setNowMs(Date.now());
      let timer: ReturnType<typeof setTimeout> | undefined;
      const scheduleMidnight = () => {
        const now = Date.now();
        const d = new Date(now);
        const midnightMs = new Date(d.getFullYear(), d.getMonth(), d.getDate() + 1).getTime();
        timer = setTimeout(() => {
          setNowMs(Date.now());
          scheduleMidnight();
        }, Math.max(0, midnightMs - now) + 250);
      };
      scheduleMidnight();
      return () => clearTimeout(timer);
    }, []),
  );

  const { categories, displayCategories, grandTotal } = useMemo(() => {
    const days = PERIOD_OPTIONS.find((p) => p.key === period)?.days ?? 30;
    const cutoffMs = nowMs - days * 86_400_000;
    const totals = new Map<string, number>();
    let grand = 0;
    for (const t of transactions) {
      if (t.isIncome || t.category === 'Transfer' || t.timestampMs < cutoffMs) continue;
      totals.set(t.category, (totals.get(t.category) ?? 0) + t.amountPaise);
      grand += t.amountPaise;
    }
    const sorted = [...totals.entries()].sort((a, b) => b[1] - a[1]);
    const display =
      sorted.length > 4
        ? [
            ...sorted.slice(0, 4),
            ['Other', sorted.slice(4).reduce((sum, [, amt]) => sum + amt, 0)] as [string, number],
          ]
        : sorted;
    return { categories: sorted, displayCategories: display, grandTotal: grand };
  }, [transactions, period, nowMs]);

  const consistency = useMemo(
    () => computeConsistencyScore(transactions, 14),
    [transactions],
  );

  const monthlySpendByCategoryPaise = useMemo(() => {
    const now = new Date(nowMs);
    const monthStartMs = new Date(now.getFullYear(), now.getMonth(), 1).getTime();
    const map: Record<string, number> = {};
    for (const t of transactions) {
      if (t.isDeleted || t.isIncome || t.category === 'Transfer' || t.timestampMs < monthStartMs) continue;
      map[t.category] = (map[t.category] ?? 0) + t.amountPaise;
    }
    return map;
  }, [transactions, nowMs]);

  // Budget rows read the same effective budgets as Plan/Home (active
  // LIMIT rows via effectiveBudgets, incl. legacy-synthesised) and the
  // same computeEffectiveBudget spent/effective pair, so the % and bar
  // here agree with Plan. Helper null (invalid row/overflow) falls back
  // to the legacy reading: base limit + calendar-month spend map.
  const categoryBudgets = useMemo<InsightCategoryBudgetStatus[]>(() => {
    const rows = effectiveBudgets(budgets, categoryLimitsPaise).filter(
      (b) => b.active && b.kind === 'LIMIT',
    );
    const statuses = rows.map((budget) => {
      const eff = computeEffectiveBudget(budget, transactions, nowMs);
      const spentPaise = eff?.spentPaise ?? (monthlySpendByCategoryPaise[budget.category] ?? 0);
      const limitPaise = eff?.effectiveLimitPaise ?? budget.basePaise;
      const status = computeCategoryBudgetStatus(spentPaise, limitPaise);
      // Consume budgetUsage (incl. its zero-limit over reading) for the
      // over flag so a floored-to-0 effective limit does not read "ok".
      const usage = eff
        ? budgetUsage(spentPaise, limitPaise, eff.elapsedMs, eff.windowMs)
        : null;
      // Pace excess in days, in the row's own units: the budget's cycle
      // (elapsed/window from computeEffectiveBudget) for effective
      // rows, calendar-month arithmetic only for the legacy fallback.
      let daysOverPace = 0;
      if (limitPaise > 0) {
        if (eff) {
          daysOverPace = Math.trunc(
            (spentPaise / limitPaise) * (eff.windowMs / 86_400_000) -
              eff.elapsedMs / 86_400_000,
          );
        } else {
          const nowDate = new Date(nowMs);
          const daysInMonth = new Date(
            nowDate.getFullYear(),
            nowDate.getMonth() + 1,
            0,
          ).getDate();
          daysOverPace = Math.trunc(
            (spentPaise * daysInMonth) / limitPaise - nowDate.getDate(),
          );
        }
      }
      const cycleEndMs = eff
        ? eff.windowStartMs + eff.windowMs - 1
        : (() => {
            const nd = new Date(nowMs);
            return new Date(nd.getFullYear(), nd.getMonth() + 1, 0, 23, 59, 59, 999).getTime();
          })();
      return {
        category: budget.category,
        cycleEndMs,
        ...status,
        pct: usage ? Math.max(status.pct, usage.pctFloored) : status.pct,
        barPct: usage ? Math.min(100, Math.max(status.barPct, usage.pctFloored)) : status.barPct,
        // Effective rows use the same thresholds as Plan (budgetUsage:
        // over only past the limit, warn at >=80% spent before 80% of
        // the window elapsed); the legacy 70/90% status is kept only
        // for the calendar-month fallback.
        status: usage
          ? usage.isOver
            ? ('over' as BudgetTrafficStatus)
            : usage.warn
              ? ('warn' as BudgetTrafficStatus)
              : ('ok' as BudgetTrafficStatus)
          : status.status,
        daysOverPace,
      };
    });
    statuses.sort((a, b) => b.pct - a.pct || a.category.localeCompare(b.category));
    return statuses;
  }, [budgets, categoryLimitsPaise, transactions, nowMs, monthlySpendByCategoryPaise]);

  const unbudgetedCategories = useMemo(
    () => CATEGORIES.filter((c) => !(categoryLimitsPaise[c] > 0)),
    [categoryLimitsPaise],
  );

  const openBudgetModal = useCallback(
    (category: string) => {
      if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
      const existing = categoryLimitsPaise[category];
      const suggested = suggestedBudgetRupees(transactions, category, nowMs);
      setLimitInput(
        existing ? String(Math.round(existing / 100)) : suggested !== null ? String(suggested) : '',
      );
      setLimitError(null);
      setEditingCategory(category);
    },
    [categoryLimitsPaise, transactions, nowMs, hapticsEnabled],
  );

  const closeBudgetModal = useCallback(() => {
    setEditingCategory(null);
    setLimitError(null);
  }, []);

  const saveBudgetLimit = useCallback(() => {
    if (!editingCategory) return;
    const trimmed = limitInput.trim();
    if (trimmed === '') {
      setCategoryLimit(editingCategory, null);
      closeBudgetModal();
      return;
    }
    const paise = parseRupeesToPaise(trimmed);
    if (paise === null) {
      setLimitError('Enter a valid amount in ₹.');
      return;
    }
    if (paise === 0) {
      setCategoryLimit(editingCategory, null);
      closeBudgetModal();
      return;
    }
    if (!setCategoryLimit(editingCategory, paise)) {
      setLimitError(
        useKharchaStore.getState().errorMsg ?? 'Budget limit reached — remove a budget first',
      );
      return;
    }
    closeBudgetModal();
  }, [editingCategory, limitInput, setCategoryLimit, closeBudgetModal]);

  const statusColor = useCallback(
    (status: BudgetTrafficStatus) => {
      if (status === 'over') return theme.spendOver;
      if (status === 'warn') return theme.warn;
      return theme.accent;
    },
    [theme.accent, theme.spendOver, theme.warn],
  );

  const calendarMonthLabel = MONTH_YEAR_FMT.format(new Date(nowMs));
  const header = useMemo(() => {
    const radius = 42;
    const circ = 2 * Math.PI * radius;
    const activePeriodDays = PERIOD_OPTIONS.find((p) => p.key === period)?.days ?? 30;
    const activePeriodOption = PERIOD_OPTIONS.find((p) => p.key === period) ?? { key: '30d', label: 'Month', days: 30 };
    const windowLabel = `Last ${activePeriodDays} days · ${formatWindowRange(nowMs - activePeriodDays * 86_400_000, nowMs)}`;
    const shareCardPeriod: ShareCardPeriod = period === '7d' ? 'week' : period === '1y' ? 'year' : 'month';
    // The chart above uses trailing ranges (last 7/30/365 days) while
    // the share summary uses calendar periods (week from Monday,
    // calendar month/year) — label the action as that separate
    // calendar-period summary so its dates are never mistaken for the
    // chart's trailing window.
    const shareCardLabel =
      shareCardPeriod === 'week'
        ? 'Share calendar week summary'
        : shareCardPeriod === 'year'
          ? 'Share calendar year summary'
          : 'Share calendar month summary';
    const shareCardAvailable = shareCard(transactions, shareCardPeriod, nowMs) !== null;
    const donutSegments = displayCategories.reduce<
      { cat: string; amt: number; dash: number; offset: number }[]
    >((acc, [cat, amt]) => {
      const frac = grandTotal > 0 ? amt / grandTotal : 0;
      const dash = frac * circ;
      const prev = acc[acc.length - 1];
      const segOffset = prev ? prev.offset + prev.dash : 0;
      return [...acc, { cat, amt, dash, offset: segOffset }];
    }, []);
    const donutA11yLabel = `Spend breakdown chart, ${windowLabel}: ${displayCategories
      .map(([cat, amt]) =>
        stealth
          ? `${cat} ••••`
          : `${cat} ${formatPaiseWhole(amt)} (${grandTotal > 0 ? Math.round((amt / grandTotal) * 100) : 0}%)`,
      )
      .join(', ')}`;

    return (
      <>
        <Text accessibilityRole="header" style={[Type.screenTitle, { color: theme.ink, marginBottom: 14 }]}>Insights</Text>
        {hydrated && errorMsg ? (
          <View style={[styles.errorBanner, { backgroundColor: theme.warnTint, borderColor: theme.warn }]}>
            <Text accessibilityRole="alert" style={[styles.errorBannerText, { color: theme.warn }]}>
              {errorMsg}
            </Text>
            <PressableScale
              onPress={() => void hydrate()}
              accessibilityRole="button"
              accessibilityLabel="Retry loading transactions"
              hitSlop={6}
              style={styles.errorRetryBtn}
            >
              <Text style={[styles.errorRetryText, { color: theme.warn }]}>Retry</Text>
            </PressableScale>
          </View>
        ) : null}
        <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
          <View style={styles.cardHead}>
            <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Spend Breakdown</Text>
            <Text style={[styles.subLabel, { color: theme.ink3 }]}>
              {stealth ? '••••' : formatPaise(grandTotal)}
            </Text>
            {shareCardAvailable ? (
              <PressableScale
                accessibilityRole="button"
                accessibilityLabel={shareCardLabel}
                onPress={() => {
                  if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                  router.push({ pathname: '/share-card', params: { period: shareCardPeriod } });
                }}
                hitSlop={8}
                style={[styles.shareCardBtn, { backgroundColor: theme.accentTint, borderColor: theme.accentBorder }]}
              >
                <ShareNetwork size={17} color={theme.accent} weight="regular" />
              </PressableScale>
            ) : null}
          </View>
          <Text style={[Type.meta, { color: theme.ink3, marginBottom: 8 }]}>
            {`Trailing ${activePeriodOption.label} · last ${activePeriodOption.days} days`}
          </Text>
          <View accessibilityRole="tablist" style={[styles.segmented, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}>
            {PERIOD_OPTIONS.map((opt) => {
              const active = period === opt.key;
              return (
                <PressableScale
                  key={opt.key}
                  accessibilityRole="tab"
                  accessibilityLabel={`${opt.label} period`}
                  accessibilityState={{ selected: active }}
                  onPress={() => {
                    if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                    setPeriod(opt.key);
                  }}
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
          {categories.length === 0 ? (
            <ExpressiveEmptyState
              title="No expenses logged yet"
              subtitle="Add an expense or scan your SMS inbox to see your category breakdown."
              theme={theme}
              actionLabel="Scan SMS inbox"
              onAction={() => {
                if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                router.push('/settings-sms-checkup' as Parameters<typeof router.push>[0]);
              }}
              style={styles.emptyDonutState}
            />
          ) : (
            <View style={styles.ringRow}>
              <View style={styles.donutWrap}>
                <Svg width={116} height={116} viewBox="0 0 116 116" accessibilityLabel={donutA11yLabel}>
                  <Circle cx={58} cy={58} r={radius} fill="none" stroke={theme.surface2} strokeWidth={11} />
                  {donutSegments.map(({ cat, dash, offset: currentOffset }) => {
                    const isSelected = selectedCategory === cat;
                    const hasSelection = selectedCategory !== null && displayCategories.some(([c]) => c === selectedCategory);
                    return (
                      <Circle
                        key={cat}
                        cx={58}
                        cy={58}
                        r={radius}
                        fill="none"
                        stroke={getCategoryColor(cat, theme.ringColors)}
                        strokeWidth={isSelected ? 13 : 11}
                        opacity={hasSelection && !isSelected ? 0.35 : 1}
                        strokeDasharray={`${dash} ${circ - dash}`}
                        strokeDashoffset={-currentOffset}
                        rotation={-90}
                        origin="58, 58"
                        onPress={() => setSelectedCategory((prev) => (prev === cat ? null : cat))}
                      />
                    );
                  })}
                </Svg>
                {(() => {
                  const selectedEntry = displayCategories.find(([c]) => c === selectedCategory) ?? null;
                  const centerAmount = selectedEntry ? selectedEntry[1] : grandTotal;
                  const centerPct = selectedEntry && grandTotal > 0 ? Math.round((selectedEntry[1] / grandTotal) * 100) : null;
                  return (
                    <View style={styles.donutCenter} pointerEvents="none" accessibilityLiveRegion="polite">
                      <Text numberOfLines={1} ellipsizeMode="tail" style={[styles.donutTotal, { color: theme.ink }]}>
                        {stealth ? '••••' : formatPaise(centerAmount)}
                      </Text>
                      <Text numberOfLines={1} style={[styles.donutPeriod, { color: theme.ink3 }]}>
                        {selectedEntry ? `${selectedEntry[0]} · ${centerPct}%` : windowLabel}
                      </Text>
                    </View>
                  );
                })()}
              </View>
              <View style={styles.legend}>
                {displayCategories.map(([cat, amt]) => {
                  const pct = grandTotal > 0 ? Math.round((amt / grandTotal) * 100) : 0;
                  const isSelected = selectedCategory === cat;
                  const hasSelection = selectedCategory !== null && displayCategories.some(([c]) => c === selectedCategory);
                  return (
                    <PressableScale
                      key={cat}
                      hitSlop={0}
                      onPress={() => setSelectedCategory((prev) => (prev === cat ? null : cat))}
                      accessibilityRole="button"
                      accessibilityLabel={`${cat}, ${stealth ? 'hidden amount' : formatPaise(amt)}, ${pct} percent${isSelected ? ', selected' : ''}. Select ${cat} category.`}
                      accessibilityState={{ selected: isSelected }}
                      style={[styles.legendRow, hasSelection && !isSelected && { opacity: 0.5 }]}
                    >
                      <View style={styles.legendLeft}>
                        <View
                          style={[styles.swatch, { backgroundColor: getCategoryColor(cat, theme.ringColors) }]}
                        />
                        <Text
                          numberOfLines={1}
                          style={[
                            styles.legendCat,
                            { color: theme.ink, flexShrink: 1 },
                            isSelected && { fontFamily: AlloFont.bold },
                          ]}
                        >
                          {cat}
                        </Text>
                      </View>
                      <Text style={[styles.legendPct, { color: isSelected ? theme.ink : theme.ink2 }]}>
                        {stealth ? '••••' : `${formatPaise(amt)} · ${pct}%`}
                      </Text>
                    </PressableScale>
                  );
                })}
              </View>
            </View>
          )}
        </View>

        <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
          <View style={styles.cardHead}>
            <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
              Category Budgets
            </Text>
            <Text style={[styles.subLabel, { color: theme.ink3 }]}>Tap to set</Text>
          </View>
          {categoryBudgets.length === 0 ? (
            <View>
              <Text style={[styles.emptyLegend, { color: theme.ink2, marginBottom: 10 }]}>
                Set a monthly limit per category to track traffic-light alerts.
              </Text>
              <Text style={[styles.subLabel, { color: theme.ink3, marginBottom: 6 }]}>Quick templates</Text>
              <View style={[styles.budgetChipsWrap, { marginBottom: 10 }]}>
                {[
                  { category: 'Food', limitPaise: 500000, label: 'Food ₹5,000' },
                  { category: 'Transport', limitPaise: 200000, label: 'Transport ₹2,000' },
                  { category: 'Shopping', limitPaise: 300000, label: 'Shopping ₹3,000' },
                ].map((tpl) => (
                  <PressableScale
                    key={tpl.category}
                    hitSlop={4}
                    onPress={() => setCategoryLimit(tpl.category, tpl.limitPaise)}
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
              {categoryBudgets.map((b) => {
                const barColor = statusColor(b.status);
                const daysOver = b.daysOverPace;
                return (
                  <PressableScale
                    key={b.category}
                    hitSlop={0}
                    onPress={() => openBudgetModal(b.category)}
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
                  onPress={() => openBudgetModal(cat)}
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

        {monthOutlook.forecast.projectedPaise !== null ||
        monthOutlook.savings.ratePct !== null ||
        monthOutlook.runwayMonths !== null ? (
          <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <View style={styles.cardHead}>
              <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
                {`Month outlook · ${calendarMonthLabel}`}
              </Text>
            </View>
            <Text style={[Type.meta, { color: theme.ink3, marginBottom: 12 }]}>Calendar month</Text>
            {monthOutlook.forecast.projectedPaise !== null ? (
              <>
                <View style={styles.cardHead}>
                  <Text style={[Type.rowSub, { color: theme.ink2 }]}>Projection</Text>
                  <Text style={[Type.amount, { color: theme.ink }]}>
                    {stealth ? '••••' : formatPaise(monthOutlook.forecast.projectedPaise)}
                  </Text>
                </View>
                <Text style={[Type.rowSub, { color: theme.ink3, marginTop: -10, marginBottom: 12 }]}>
                  {monthOutlook.forecast.usualPaise !== null
                    ? monthOutlook.forecast.overUsualPaise !== null
                      ? `${stealth ? '••••' : formatPaise(monthOutlook.forecast.overUsualPaise)} over your usual${monthOutlook.forecast.dailyToStayAtUsualPaise !== null ? ` · ${stealth ? '••••' : formatPaise(monthOutlook.forecast.dailyToStayAtUsualPaise)}/day lands on usual` : ''}`
                      : `Usual ${stealth ? '••••' : formatPaise(monthOutlook.forecast.usualPaise)}`
                    : "at this month's pace"}
                </Text>
              </>
            ) : null}
            {monthOutlook.savings.ratePct !== null ? (
              <>
                <View style={styles.cardHead}>
                  <Text style={[Type.rowSub, { color: theme.ink2 }]}>Savings</Text>
                  <Text style={[Type.amount, { color: theme.ink }]}>
                    {monthOutlook.savings.ratePct < 0
                      ? `${monthOutlook.savings.ratePct}% · over income`
                      : `${monthOutlook.savings.ratePct}% saved`}
                  </Text>
                </View>
                {monthOutlook.savings.band !== null ? (
                  <Text style={[Type.rowSub, { color: theme.ink3, marginTop: -10, marginBottom: 12 }]}>
                    {monthOutlook.savings.band === 'good'
                      ? 'Above 20% — nice'
                      : 'Spent more than income this month'}
                  </Text>
                ) : null}
              </>
            ) : null}
            {monthOutlook.runwayMonths !== null && monthOutlook.forecast.usualPaise !== null ? (
              <>
                <View style={styles.cardHead}>
                  <Text style={[Type.rowSub, { color: theme.ink2 }]}>Runway</Text>
                  <Text style={[Type.amount, { color: theme.ink }]}>{`${monthOutlook.runwayMonths.toFixed(1)} months`}</Text>
                </View>
                <Text style={[Type.rowSub, { color: theme.ink3, marginTop: -10, marginBottom: 12 }]}>
                  {`at your usual ${stealth ? '••••' : formatPaise(monthOutlook.forecast.usualPaise)}/mo${monthOutlook.runwayMonths >= 6 ? ' · 6+ months covered' : ''}`}
                </Text>
              </>
            ) : null}
          </View>
        ) : null}

        <MonthBars series={monthlySeries} />

        <WhereItWentList
          rows={whereItWent.rows}
          totalPaise={whereItWent.totalPaise}
          onSelectCategory={handleSelectCategory}
          onSelectOthers={handleSelectOthers}
          periodLabel={`${calendarMonthLabel} · Calendar month`}
        />

        {insightFactRows.length > 0 ? (
          <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <View style={styles.cardHead}>
              <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Worth noting</Text>
            </View>
            <View style={{ gap: 10 }}>
              {insightFactRows.map((row) => (
                <View key={row.reactKey} style={styles.factRow}>
                  <View accessible accessibilityLabel={row.label} style={styles.factTextWrap}>
                    <Text numberOfLines={2} style={[Type.rowSub, { color: theme.ink }]}>{row.label}</Text>
                  </View>
                  <PressableScale
                    hitSlop={6}
                    onPress={() => {
                      if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                      dismissInsight(row.dismissKey);
                    }}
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
        ) : null}

        <PaydayCard derivedTotalPaise={paydayDerivedTotalPaise} commitments={paydayCommitments} nowMs={nowMs} timeline={paydayTimeline} />

        <SpendingHeatmap transactions={transactions} theme={theme} stealth={stealth} />

        <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
          <View style={[styles.cardHead, { marginBottom: 10 }]}>
            <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Consistency</Text>
            <Text style={[styles.subLabel, { color: theme.accent }]}>
              {consistency.scorePct}% · {consistency.label}
            </Text>
          </View>
          <WavyMeter
            progress={consistency.scorePct / 100}
            theme={theme}
            color={theme.accent}
            trackColor={theme.surface2}
            accessibilityLabel={`Consistency ${consistency.scorePct} percent`}
          />
          <Text style={[Type.rowSub, { color: theme.ink2, marginTop: 8 }]}>
            {consistency.activeDays} of {consistency.windowDays} days logged
          </Text>
          <PressableScale
            onPress={() => router.push('/calendar')}
            accessibilityRole="button"
            accessibilityLabel="Open spending calendar"
            hitSlop={6}
            style={{ marginTop: 10, alignSelf: 'flex-start' }}
          >
            <Text style={[styles.subLabel, { color: theme.accent }]}>Spending calendar ›</Text>
          </PressableScale>
        </View>

        <View style={styles.sectionHead}>
          <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Recurring</Text>
          <Text style={[styles.subLabel, { color: theme.ink3 }]}>
            {`${visibleRecurring.length} active${commitments.monthlyEquivalentPaise > 0 ? ` · ${stealth ? '••••' : formatPaise(commitments.monthlyEquivalentPaise)}/mo` : ''}`}
          </Text>
          <PressableScale
            hitSlop={6}
            onPress={() => router.push('/reviews')}
            accessibilityRole="button"
            accessibilityLabel="Open period reviews"
          >
            <Text style={[styles.subLabel, { color: theme.accent }]}>Reviews</Text>
          </PressableScale>
        </View>
      </>
    );
  }, [theme, stealth, grandTotal, categories.length, displayCategories, selectedCategory, period, transactions, consistency, visibleRecurring.length, categoryBudgets, unbudgetedCategories, openBudgetModal, statusColor, setCategoryLimit, monthOutlook, commitments, monthlySeries, whereItWent.rows, whereItWent.totalPaise, handleSelectCategory, handleSelectOthers, insightFactRows, dismissInsight, paydayDerivedTotalPaise, paydayCommitments, paydayTimeline, nowMs, calendarMonthLabel, hapticsEnabled, hydrated, errorMsg, hydrate]);

  const handleScanSms = useCallback(async () => {
    if (hapticsEnabled) void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => {});
    setScanning(true);
    try {
      const { saved, refreshed, ran } = await drainSms();
      if (!ran) {
        setSyncMsg('Scan did not run. Check SMS permission in Settings, then retry.');
      } else if (saved > 0 && refreshed) {
        setSyncMsg(`Synced ${saved} new SMS transaction${saved === 1 ? '' : 's'}`);
      } else if (saved > 0 && !refreshed) {
        setSyncMsg(`Saved ${saved} on this device — reopen the app to see them.`);
      } else {
        setSyncMsg('No new transactions in recent SMS.');
      }
    } catch {
      setSyncMsg('Failed to scan SMS inbox.');
    } finally {
      setScanning(false);
    }
  }, [drainSms, hapticsEnabled]);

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
            {scanning ? 'Scanning...' : 'Scan SMS inbox'}
          </Text>
        </PressableScale>
        {scanning ? (
          <PressableScale
            onPress={() => KharchaEngine.cancelSmsScan()}
            accessibilityRole="button"
            accessibilityLabel="Cancel SMS scan"
            style={[styles.syncBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline, borderWidth: 1 }]}
          >
            <Text style={[styles.syncBtnText, { color: theme.ink2 }]}>Cancel scan</Text>
          </PressableScale>
        ) : null}
        {syncMsg ? (
          <Text accessibilityLiveRegion="polite" style={[styles.syncMsg, { color: theme.ink2 }]}>
            {syncMsg}
          </Text>
        ) : null}
      </View>
    ),
    [scanning, handleScanSms, theme.accent, theme.accentInk, theme.ink2, theme.surface2, theme.hairline, syncMsg]
  );

  const keyExtractor = useCallback(
    (sub: RecurringSubscription, index: number) => `${sub.merchant}-${sub.amountPaise}-${sub.cadence}-${index}`,
    []
  );

  const renderItem = useCallback(
    ({ item: sub, index }: { item: RecurringSubscription; index: number }) => {
      const subKey = `${sub.merchant}-${sub.cadence}`;
      const priceFlag = priceFlagByMerchant.get(sub.merchant.trim().toLowerCase());
      return (
        <PressableScale
          hitSlop={0}
          onPress={() => router.push({ pathname: '/(tabs)/ledger', params: { q: sub.merchant } })}
          accessibilityRole="button"
          accessibilityLabel={`Search ledger for ${sub.merchant}`}
          style={[
            styles.rowWrap,
            { backgroundColor: theme.surface1, borderColor: theme.hairline },
            index === 0 && styles.firstRow,
            index === visibleRecurring.length - 1 && styles.lastRow,
          ]}
        >
          <View
            style={[
              styles.subRow,
              index < visibleRecurring.length - 1 && {
                borderBottomWidth: StyleSheet.hairlineWidth,
                borderBottomColor: theme.hairline,
              },
            ]}
          >
            <View style={styles.subInfo}>
              <Text numberOfLines={1} ellipsizeMode="middle" style={[Type.rowTitle, { color: theme.ink }]}>{sub.merchant}</Text>
              <Text numberOfLines={1} ellipsizeMode="middle" style={[Type.rowSub, { color: theme.ink2 }]}>
                {sub.cadence} · {sub.occurrences} charges · Next {SHORT_DATE_FMT.format(new Date(sub.nextExpectedMs))}
              </Text>
              {priceFlag ? (
                <Text numberOfLines={1} ellipsizeMode="middle" style={[Type.rowSub, { color: theme.warn }]}>
                  {stealth
                    ? 'Recent charges changed •••• → ••••'
                    : `Recent charges changed ${formatPaise(priceFlag.previousPaise)} → ${formatPaise(priceFlag.latestPaise)}`}
                </Text>
              ) : null}
            </View>
            <Text style={[Type.amount, { color: theme.ink }]}>
              {stealth ? '••••' : formatPaise(sub.amountPaise)}
            </Text>
            <PressableScale
              hitSlop={4}
              onPress={(e) => {
                e.stopPropagation?.();
                dismissRecurring(subKey);
              }}
              accessibilityRole="button"
              accessibilityLabel={`Dismiss ${sub.merchant} recurring detection`}
              style={styles.dismissBtn}
            >
              <X size={14} weight="bold" color={theme.ink3} />
            </PressableScale>
          </View>
        </PressableScale>
      );
    },
    [theme, stealth, visibleRecurring.length, dismissRecurring, priceFlagByMerchant]
  );

  const listBottomPad = Math.max(insets.bottom, 10) + 124;

  // Never paint a zeroed dashboard before the store finishes hydrating: every
  // module would flash "0" / an empty donut, which reads as "no data".
  if (!hydrated) {
    return (
      <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top']}>
        <View style={styles.loadingGate}>
          <ActivityIndicator color={theme.accent} />
        </View>
      </SafeAreaView>
    );
  }

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top']}>
      <FlatList
        data={visibleRecurring}
        keyExtractor={keyExtractor}
        ListHeaderComponent={header}
        ListFooterComponent={footer}
        showsVerticalScrollIndicator={false}
        contentContainerStyle={[styles.container, { paddingBottom: listBottomPad }]}
        ListEmptyComponent={
          <ExpressiveEmptyState
            icon={<Repeat size={28} weight="duotone" color={theme.accent} />}
            title="No recurring subscriptions yet"
            subtitle="Repeated charges from the same merchant will appear here automatically."
            theme={theme}
            style={[styles.emptyCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
          />
        }
        renderItem={renderItem}
      />
      <Dialog
        visible={editingCategory !== null}
        onRequestClose={closeBudgetModal}
        title={editingCategory ? `${editingCategory} Budget` : 'Budget'}
        dismissAccessibilityLabel="Close budget modal"
      >
        <Text style={[styles.emptyLegend, { color: theme.ink2, marginBottom: 12 }]}>
          Monthly limit in ₹ (leave empty or 0 to clear)
        </Text>
        <TextInput
          value={limitInput}
          onChangeText={(val) => {
            setLimitInput(val);
            if (limitError) setLimitError(null);
          }}
          keyboardType="numeric"
          placeholder="e.g. 5000"
          placeholderTextColor={theme.ink3}
          accessibilityLabel={`${editingCategory ?? 'Category'} monthly budget in rupees`}
          autoFocus
          style={[
            styles.modalInput,
            {
              color: theme.ink,
              backgroundColor: theme.surface2,
              borderColor: limitError ? theme.spendOver : theme.hairline,
            },
          ]}
        />
        <Text accessibilityLiveRegion="polite" style={[styles.modalError, { color: theme.spendOver, opacity: limitError ? 1 : 0 }]}>{limitError ?? ' '}</Text>
        <View style={styles.modalActions}>
          {editingCategory && categoryLimitsPaise[editingCategory] ? (
            <Pressable
              onPress={() => {
                setCategoryLimit(editingCategory, null);
                closeBudgetModal();
              }}
              accessibilityRole="button"
              style={styles.modalBtn}
            >
              <Text style={[styles.modalBtnText, { color: theme.spendOver }]}>Clear</Text>
            </Pressable>
          ) : null}
          <Pressable onPress={closeBudgetModal} accessibilityRole="button" style={styles.modalBtn}>
            <Text style={[styles.modalBtnText, { color: theme.ink3 }]}>Cancel</Text>
          </Pressable>
          <Pressable
            onPress={saveBudgetLimit}
            accessibilityRole="button"
            style={[styles.modalSaveBtn, { backgroundColor: theme.accent }]}
          >
            <Text style={[styles.modalBtnText, { color: theme.accentInk }]}>Save</Text>
          </Pressable>
        </View>
      </Dialog>
      <CategoryDetailSheet
        visible={detailSelection !== null}
        title={detailSelection?.title ?? ''}
        transactions={detailTransactions}
        onClose={closeDetailSheet}
        onOpenTransaction={handleOpenTransaction}
      />
      <TransactionEditModal tx={editingTx} onClose={() => setEditingTx(null)} />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  loadingGate: { flex: 1, alignItems: 'center', justifyContent: 'center' },
  errorBanner: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: 12, paddingHorizontal: 14, paddingVertical: 10, borderRadius: Radius.md, borderWidth: 1, marginBottom: 18 },
  errorBannerText: { flex: 1, fontSize: 12, fontFamily: AlloFont.semiBold, lineHeight: 16 },
  errorRetryBtn: { minHeight: 44, minWidth: 44, paddingHorizontal: 12, justifyContent: 'center', alignItems: 'center' },
  errorRetryText: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16 },
  flex: { flex: 1 },
  container: { padding: Space[5] },
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 18, overflow: 'hidden' },
  cardHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 14 },
  shareCardBtn: { width: 32, height: 32, borderRadius: Radius.sm, borderWidth: 1, alignItems: 'center', justifyContent: 'center', alignSelf: 'center' },
  segmented: { flexDirection: 'row', borderRadius: Radius.pill, borderWidth: 1, padding: 3, marginBottom: 12, gap: 4 },
  segmentBtn: { minHeight: 44, paddingVertical: 10, justifyContent: 'center', borderRadius: Radius.pill, alignItems: 'center', borderWidth: StyleSheet.hairlineWidth, borderColor: 'transparent' },
  segmentText: { fontSize: 13, fontFamily: AlloFont.semiBold },
  subLabel: { fontSize: 11, fontFamily: AlloFont.semiBold, fontVariant: ['tabular-nums'] },
  emptyDonutState: { paddingVertical: 20, alignItems: 'center', justifyContent: 'center' },
  ringRow: { flexDirection: 'row', alignItems: 'center', gap: 18 },
  donutWrap: { width: 116, height: 116, alignItems: 'center', justifyContent: 'center' },
  donutCenter: { position: 'absolute', width: 72, alignItems: 'center', justifyContent: 'center' },
  donutTotal: { fontSize: 13, fontFamily: AlloFont.bold, lineHeight: 16, fontVariant: ['tabular-nums'] },
  donutPeriod: { fontSize: 10, fontFamily: AlloFont.semiBold, marginTop: 1 },
  legend: { flex: 1, gap: 8 },
  legendRow: { minHeight: 44, paddingVertical: 10, flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  legendLeft: { flexDirection: 'row', alignItems: 'center', gap: 8, flex: 1, minWidth: 0, marginRight: 8 },
  swatch: { width: 12, height: 4, borderRadius: 2 },
  legendCat: { fontSize: 13, fontFamily: AlloFont.medium },
  legendPct: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16, fontVariant: ['tabular-nums'] },
  emptyLegend: { fontSize: 12 },
  progressTrack: { height: 6, borderRadius: Radius.pill, overflow: 'hidden' },
  progressFill: { height: '100%', borderRadius: Radius.pill },
  sectionHead: { flexDirection: 'row', justifyContent: 'space-between', marginBottom: 10 },
  rowWrap: { borderLeftWidth: 1, borderRightWidth: 1 },
  firstRow: { borderTopWidth: 1, borderTopLeftRadius: Radius.lg, borderTopRightRadius: Radius.lg, overflow: 'hidden' },
  lastRow: { borderBottomWidth: 1, borderBottomLeftRadius: Radius.lg, borderBottomRightRadius: Radius.lg, overflow: 'hidden' },
  subRow: { minHeight: 44, padding: 14, flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: 12 },
  subInfo: { flex: 1 },
  dismissBtn: { width: 40, height: 40, alignItems: 'center', justifyContent: 'center' },
  factRow: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  factTextWrap: { flex: 1 },
  emptyCard: { borderRadius: Radius.lg, borderWidth: 1, padding: 18 },
  emptyTitle: { fontSize: 14, fontFamily: AlloFont.semiBold, marginBottom: 4 },
  emptySub: { fontSize: 12 },
  footer: { marginTop: 18 },
  syncBtn: { minHeight: 48, borderRadius: Radius.pill, alignItems: 'center', justifyContent: 'center', marginTop: 4 },
  syncBtnText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
  syncMsg: { fontSize: 12, textAlign: 'center', marginTop: 10 },
  budgetList: { gap: 12, marginBottom: 12 },
  budgetRow: { minHeight: 48, justifyContent: 'center', gap: 6 },
  budgetRowHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: 8 },
  budgetChipsWrap: { flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginTop: 4 },
  budgetChip: { minHeight: 36, paddingHorizontal: 10, paddingVertical: 8, justifyContent: 'center', borderRadius: Radius.pill, borderWidth: 1 },
  budgetChipText: { fontSize: 12, fontFamily: AlloFont.semiBold },
  modalInput: { borderRadius: Radius.md, borderWidth: 1, paddingHorizontal: 12, paddingVertical: 10, fontSize: 16, fontVariant: ['tabular-nums'], marginBottom: 10 },
  modalError: { fontSize: 12, fontFamily: AlloFont.semiBold, lineHeight: 16, minHeight: 16, marginBottom: 10 },
  modalActions: { flexDirection: 'row', justifyContent: 'flex-end', alignItems: 'center', gap: 12, marginTop: 4 },
  modalBtn: { minHeight: 44, minWidth: 44, paddingHorizontal: 12, justifyContent: 'center', alignItems: 'center' },
  modalSaveBtn: { minHeight: 44, paddingHorizontal: 18, borderRadius: Radius.pill, justifyContent: 'center', alignItems: 'center' },
  modalBtnText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
});
