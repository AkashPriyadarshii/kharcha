import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ActivityIndicator, AppState, FlatList, Platform, ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { DotsThreeVertical } from 'phosphor-react-native/src/icons/DotsThreeVertical';
import { Eye } from 'phosphor-react-native/src/icons/Eye';
import { EyeSlash } from 'phosphor-react-native/src/icons/EyeSlash';
import { Moon } from 'phosphor-react-native/src/icons/Moon';
import { Plus } from 'phosphor-react-native/src/icons/Plus';
import { Receipt } from 'phosphor-react-native/src/icons/Receipt';
import { Sun } from 'phosphor-react-native/src/icons/Sun';
import { UserCircle } from 'phosphor-react-native/src/icons/UserCircle';
import { X } from 'phosphor-react-native/src/icons/X';
import { router, useFocusEffect } from 'expo-router';
import { KharchaEngine, type KharchaTransaction } from '../../modules/kharcha-engine';
import { AddExpenseModal } from '../../src/components/AddExpenseModal';
import { QuickAddSheet } from '../../src/components/QuickAddSheet';
import { BudgetLimitModal } from '../../src/components/BudgetLimitModal';
import { EditHomeSheet } from '../../src/components/EditHomeSheet';
import { ExpressiveEmptyState } from '../../src/components/ExpressiveEmptyState';
import { GroupedList } from '../../src/components/GroupedList';
import { HomeBudgetsPreview } from '../../src/components/HomeBudgetsPreview';
import { HomeMoreSheet } from '../../src/components/HomeMoreSheet';
import { HomeShortcutTiles } from '../../src/components/HomeShortcutTiles';
import { OnboardingModal } from '../../src/components/OnboardingModal';
import { PressableScale } from '../../src/components/PressableScale';
import { RollingCurrencyText } from '../../src/components/RollingCurrencyText';
import { SafeToSpendSheet } from '../../src/components/SafeToSpendSheet';
import { SpendingHeatmap } from '../../src/components/SpendingHeatmap';
import { TransactionEditModal } from '../../src/components/TransactionEditModal';
import { TransactionRow } from '../../src/components/TransactionRow';
import { WavyMeter } from '../../src/components/WavyMeter';
import { useKharchaStore, type AccountRow } from '../../src/store/useKharchaStore';
import { AlloFont, nextThemeMode, Palette, Radius, Space, Type } from '../../src/theme/tokens';
import { derivedBalancesByAccount } from '../../src/utils/accountBalance';
import { parseAccountKey } from '../../src/utils/accountKey';
import { isBillEnded, occurrencesBetween } from '../../src/utils/billSchedule';
import { budgetBarColor } from '../../src/utils/colorLerp';
import type { HomeDeltaResult } from '../../src/utils/homeDelta';
import { formatPaise, splitRupeeParts } from '../../src/utils/money';
import { computePulseBudgetMetrics } from '../../src/utils/pulseMetrics';
import {
  computeSafeToSpendBreakdown,
  computeSafeToSpendLite,
  type SafeToSpendAccountLineInput,
  type SafeToSpendBillLineInput,
} from '../../src/utils/safeToSpend';
import { isUnsortedTx } from '../../src/utils/unsorted';
import { budgetWindowFor } from '../../src/utils/budgetWindows';
import { computeEffectiveBudget } from '../../src/utils/budgetRollover';
import { effectiveBudgets } from '../../src/utils/storeHelpers';

type ActiveSheet =
  | { kind: 'add' }
  | { kind: 'budget' }
  | { kind: 'onboarding' }
  | { kind: 'edit'; tx: KharchaTransaction }
  | null;

/** Title-case each word's first letter, leaving the rest untouched (canonical banks are lowercase; acronyms on a row survive). */
function prettifyBankName(name: string): string {
  return name
    .trim()
    .split(/\s+/)
    .filter(Boolean)
    .map((word) => word.charAt(0).toUpperCase() + word.slice(1))
    .join(' ');
}

interface AccountDisplay {
  label: string;
  mask: string;
  hasBank: boolean;
}

/**
 * One display-identity path for a canonical account key: the typed
 * accounts-slice row matched by key wins, else the parsed key's bank
 * prettified. Mask-only keys show a type fallback ('Card' for card rows,
 * else 'Account'); unparseable keys never render raw.
 */
function resolveAccountDisplay(key: string, row: AccountRow | undefined): AccountDisplay {
  const parsed = parseAccountKey(key);
  const bankRaw = row?.bankName?.trim() || parsed?.bank || '';
  const mask = row?.accountMask?.trim() || parsed?.mask || '';
  if (bankRaw) return { label: prettifyBankName(bankRaw), mask, hasBank: true };
  if (mask) return { label: row?.type === 'card' ? 'Card' : 'Account', mask, hasBank: false };
  return { label: 'Account', mask: '', hasBank: false };
}

export default function PulseScreen() {
  const insets = useSafeAreaInsets();
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const stealth = useKharchaStore((s) => s.stealth);
  const monthlyLimitPaise = useKharchaStore((s) => s.monthlyLimitPaise);
  const categoryLimitsPaise = useKharchaStore((s) => s.categoryLimitsPaise);
  const budgets = useKharchaStore((s) => s.budgets);
  const transactions = useKharchaStore((s) => s.transactions);
  const trackedBills = useKharchaStore((s) => s.trackedBills);
  const accountRows = useKharchaStore((s) => s.accounts);
  const onboardingDismissed = useKharchaStore((s) => s.onboardingDismissed);
  const homeBannerDismissedForPeriod = useKharchaStore((s) => s.homeBannerDismissedForPeriod);
  const dismissHomeBanner = useKharchaStore((s) => s.dismissHomeBanner);
  const homeSectionOrder = useKharchaStore((s) => s.homeSectionOrder);
  const homeHiddenSections = useKharchaStore((s) => s.homeHiddenSections);
  const settingsHydrated = useKharchaStore((s) => s.settingsHydrated);
  const hydrated = useKharchaStore((s) => s.hydrated);
  const themePreference = useKharchaStore((s) => s.themePreference);
  const setThemeMode = useKharchaStore((s) => s.setThemeMode);
  const toggleStealth = useKharchaStore((s) => s.toggleStealth);
  const setOnboardingDismissed = useKharchaStore((s) => s.setOnboardingDismissed);
  const hydrate = useKharchaStore((s) => s.hydrate);
  const errorMsg = useKharchaStore((s) => s.errorMsg);
  const softDeleteTx = useKharchaStore((s) => s.softDeleteTx);

  const theme = Palette[themeMode];
  const [sheet, setSheet] = useState<ActiveSheet>(null);
  // Wave C2 C4-call-sites: return-focus triggers. Row nodes register per
  // tx id; the tapped row is copied into editTriggerRef at press time.
  const fabTriggerRef = useRef<unknown>(null);
  const editTriggerRef = useRef<unknown>(null);
  const editRowNodesRef = useRef(new Map<number, unknown>());
  const [listenerOn, setListenerOn] = useState(
    () => !KharchaEngine.isNativeAvailable() || KharchaEngine.isNotificationListenerEnabled()
  );
  const [, setListenerBound] = useState(
    () => !KharchaEngine.isNativeAvailable() || KharchaEngine.isNotificationListenerBound()
  );
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [showQuickAdd, setShowQuickAdd] = useState(false);
  const [showMore, setShowMore] = useState(false);
  const [showEditHome, setShowEditHome] = useState(false);
  const [showSafeSheet, setShowSafeSheet] = useState(false);
  const appStateRef = useRef<string | null | undefined>(AppState.currentState);
  const lastHydrateRef = useRef<number>(0);
  const autoOpenedOnboardingRef = useRef(false);

  useEffect(() => {
    lastHydrateRef.current = Date.now();
    hydrate();
    const boundTimers: ReturnType<typeof setTimeout>[] = [];
    const refreshBoundAndRetry = (enabled: boolean) => {
      const boundNow =
        !KharchaEngine.isNativeAvailable() || KharchaEngine.isNotificationListenerBound();
      setListenerBound(boundNow);
      if (KharchaEngine.isNativeAvailable() && enabled && !boundNow) {
        KharchaEngine.rebindNotificationListener();
        // Binding completes asynchronously and the native toggle fallback
        // fires at ~1500ms: keep polling until bound (cleanup clears timers).
        boundTimers.forEach(clearTimeout);
        boundTimers.length = 0;
        const pollBound = () => {
          const boundNow2 =
            !KharchaEngine.isNativeAvailable() || KharchaEngine.isNotificationListenerBound();
          setListenerBound(boundNow2);
          if (!boundNow2) {
            boundTimers.push(setTimeout(pollBound, 2500));
          }
        };
        boundTimers.push(setTimeout(pollBound, 600));
      }
    };
    refreshBoundAndRetry(KharchaEngine.isNotificationListenerEnabled());
    const sub = AppState.addEventListener('change', (nextState) => {
      const prevState = appStateRef.current;
      appStateRef.current = nextState;
      if (nextState === 'active') {
        const enabledRefresh = KharchaEngine.isNotificationListenerEnabled();
        setListenerOn(!KharchaEngine.isNativeAvailable() || enabledRefresh);
        refreshBoundAndRetry(enabledRefresh);
        // Skip redundant full SQLite re-hydration on quick inactive->active transitions (e.g. biometric prompt)
        const activeNowMs = Date.now();
        setNowMs(activeNowMs);
        if (prevState === 'background' && activeNowMs - lastHydrateRef.current > 2000) {
          lastHydrateRef.current = activeNowMs;
          hydrate();
        }
      }
    });
    return () => {
      sub.remove();
      boundTimers.forEach(clearTimeout);
    };
  }, [hydrate]);

  // Refresh the Home clock when the ledger changes (e.g. a Quick Add
  // expense saved while Home stays mounted): the same nowMs feeds the
  // safe-to-spend pill, its breakdown and every other Home figure, so
  // they never keep using the mount/foreground timestamp after a save.
  useEffect(
    () =>
      useKharchaStore.subscribe((state, prevState) => {
        if (state.transactions !== prevState.transactions) setNowMs(Date.now());
      }),
    [],
  );

  // ...and on focus, plus at each local midnight while Home stays
  // visible (calendar boundaries roll month/day figures over). The
  // midnight timer re-arms itself so a multi-day foreground session
  // keeps rolling over; cleanup clears whichever timer is pending.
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

  useEffect(() => {
    if (
      settingsHydrated &&
      hydrated &&
      !onboardingDismissed &&
      !listenerOn &&
      !autoOpenedOnboardingRef.current
    ) {
      autoOpenedOnboardingRef.current = true;
      setSheet({ kind: 'onboarding' });
    }
  }, [settingsHydrated, hydrated, onboardingDismissed, listenerOn]);

  const { spend, spentToday, income, reviewCount, recent, wallets, derivedTotalPaise, accountLines, unsortedCount, homeDelta } = useMemo(() => {
    const now = new Date(nowMs);
    const monthStartMs = new Date(now.getFullYear(), now.getMonth(), 1).getTime();
    const dayStartMs = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
    // Same-point last-month windows, copied verbatim from
    // samePointLastMonthDelta (src/utils/homeDelta.ts) so the delta
    // is folded into this single pass with identical semantics.
    const elapsedMs = nowMs - monthStartMs;
    const lastMonthStartMs = new Date(now.getFullYear(), now.getMonth() - 1, 1).getTime();
    const lastMonthEndMs = monthStartMs - 1;
    const lastWindowEndMs = Math.min(lastMonthStartMs + elapsedMs, lastMonthEndMs);
    const homeDeltaInvalid =
      typeof nowMs !== 'number' ||
      !Number.isSafeInteger(nowMs) ||
      Number.isNaN(now.getTime()) ||
      Number.isNaN(monthStartMs) ||
      Number.isNaN(lastMonthStartMs) ||
      Number.isNaN(lastWindowEndMs);
    let sp = 0;
    let spToday = 0;
    let inc = 0;
    let rev = 0;
    let unsorted = 0;
    let currentPaise = 0;
    let lastMonthPaise = 0;
    let lastMonthRows = 0;
    const rec: KharchaTransaction[] = [];
    for (const t of transactions) {
      if (t.timestampMs >= monthStartMs) {
        if (!t.isIncome && t.category !== 'Transfer') {
          sp += t.amountPaise;
          if (t.timestampMs >= dayStartMs) spToday += t.amountPaise;
        }
        if (t.isIncome) inc += t.amountPaise;
      }
      if (t.needsReview) rev += 1;
      if (isUnsortedTx(t)) unsorted += 1;
      // Counted-spend guard from homeDelta.ts isCountedSpend, inverted:
      // reject = isIncome/isDeleted, Transfer (category or payment
      // method), non-finite or non-positive amount, non-finite time.
      if (
        !t.isIncome &&
        !t.isDeleted &&
        t.category !== 'Transfer' &&
        t.paymentMethod !== 'TRANSFER' &&
        Number.isFinite(t.amountPaise) &&
        t.amountPaise > 0 &&
        Number.isFinite(t.timestampMs)
      ) {
        if (t.timestampMs >= monthStartMs && t.timestampMs <= nowMs) {
          currentPaise += t.amountPaise;
        } else if (t.timestampMs >= lastMonthStartMs && t.timestampMs <= lastWindowEndMs) {
          lastMonthPaise += t.amountPaise;
          lastMonthRows += 1;
        }
      }
      if (rec.length < 6) rec.push(t);
    }
    const homeDelta: HomeDeltaResult | null = homeDeltaInvalid
      ? null
      : {
          currentPaise,
          lastMonthPaise,
          deltaPaise: currentPaise - lastMonthPaise,
          hasLastMonth: lastMonthRows > 0,
        };
    const balances = derivedBalancesByAccount(transactions, nowMs);
    const accountRowByKey = new Map(accountRows.map((row) => [row.key, row]));
    const wallets = [...balances.entries()].map(([key, bal]) => {
      const display = resolveAccountDisplay(key, accountRowByKey.get(key));
      return {
        key,
        bank: display.label,
        mask: display.mask ? `••${display.mask}` : 'Wallet',
        bal,
      };
    });
    // Safe-to-spend account lines from the same balances map the wallets
    // strip reads. Card/loan and deactivated accounts are excluded with a
    // named reason (net-worth partition honesty: a liability balance is
    // not spendable money) and stay out of derivedTotalPaise below, so
    // the included lines sum exactly to the oracle's balance input.
    // Unknown/untyped rows stay included: backfill defaults every
    // history account to 'unknown', so excluding them would hide the
    // pill for anyone who never typed their accounts.
    const accountLineLabel = (key: string, row: AccountRow | undefined): string => {
      const display = resolveAccountDisplay(key, row);
      return display.mask ? `${display.label} ••${display.mask}` : display.label;
    };
    const liabilityReason = (row: AccountRow | undefined): string | null =>
      row && !row.active
        ? 'Account deactivated'
        : row?.type === 'card'
          ? 'Card account — not spendable balance'
          : row?.type === 'loan'
            ? 'Loan account — not spendable balance'
            : null;
    const accountLines: SafeToSpendAccountLineInput[] = [];
    let includedTotalPaise = 0;
    let includedCount = 0;
    for (const [key, bal] of balances.entries()) {
      const row = accountRowByKey.get(key);
      const reason = liabilityReason(row);
      const label = accountLineLabel(key, row);
      if (reason) {
        accountLines.push({ label, derivedBalancePaise: bal, included: false, excludeReason: reason });
      } else {
        accountLines.push({ label, derivedBalancePaise: bal, included: true });
        includedTotalPaise += bal;
        includedCount += 1;
      }
    }
    for (const row of accountRows) {
      if (!row.active || balances.has(row.key)) continue;
      accountLines.push({
        label: accountLineLabel(row.key, row),
        derivedBalancePaise: null,
        included: false,
        excludeReason: liabilityReason(row) ?? 'No balance reported',
      });
    }
    const derivedTotalPaise = includedCount === 0 ? null : includedTotalPaise;
    return {
      spend: sp,
      spentToday: spToday,
      income: inc,
      reviewCount: rev,
      recent: rec,
      wallets,
      derivedTotalPaise,
      accountLines,
      unsortedCount: unsorted,
      homeDelta,
    };
  }, [transactions, nowMs, accountRows]);

  const {
    remaining,
    pct,
    daysLeft,
    pacePct,
    todayRemainingPaise,
    tomorrowDailySafePaise,
  } = useMemo(
    () => computePulseBudgetMetrics(spend, monthlyLimitPaise, nowMs, spentToday),
    [spend, monthlyLimitPaise, nowMs, spentToday]
  );

  const bannerPeriodKey = useMemo(() => {
    const d = new Date(nowMs);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
  }, [nowMs]);

  // One breakdown input object feeds both the lite oracle (pill) and
  // the itemised breakdown (sheet), so the two surfaces agree by
  // construction. Bill lines are collected per occurrence from the same
  // occurrencesBetween window that sums billsDuePaise.
  const { safeToSpend, safeToSpendBreakdown } = useMemo(() => {
    const nowDate = new Date(nowMs);
    const monthEndExclusiveMs = new Date(nowDate.getFullYear(), nowDate.getMonth() + 1, 1).getTime();

    let billsDuePaise = 0;
    const billLines: SafeToSpendBillLineInput[] = [];
    for (const bill of trackedBills) {
      if (!bill.active || isBillEnded(bill)) continue;
      const occurrences = occurrencesBetween(bill, nowMs + 1, monthEndExclusiveMs - 1).filter(
        (dueMs) => dueMs > nowMs && dueMs < monthEndExclusiveMs,
      );
      billsDuePaise += bill.amountPaise * occurrences.length;
      for (const dueMs of occurrences) {
        billLines.push({
          label: bill.merchant.trim() ? bill.merchant : 'Bill',
          amountPaise: bill.amountPaise,
          dueMs,
        });
      }
    }

    // Pill cap: sum of per-row remaining over active LIMIT rows, each
    // from computeEffectiveBudget (the Plan/Home/Insights single
    // source) — an over-limit row contributes 0, never negative. No
    // LIMIT rows -> null (uncapped), as before. Helper-null fallback
    // per row: legacy base minus counted spend in that row's own
    // cycle window (same counted-spend guards, window-bounded).
    // One aggregation pass below feeds every row in O(1): windows once
    // per distinct cycleStartDay, buckets by cycle x trimmedCategory.
    const limitRows = effectiveBudgets(budgets, categoryLimitsPaise).filter(
      (b) => b.active && b.kind === 'LIMIT',
    );
    let monthlyLimitRemainingPaise: number | null = null;
    if (limitRows.length > 0) {
      // Util buckets replicate countedSpendPaise in ledger order,
      // prefix-poison permanently; fallback buckets replicate the
      // old fallback loop per bucket (safe-int per-row skip, end-
      // exclusive bound, category coercion to ''), so a bucket sum
      // accumulated in ledger order equals the old loop's total.
      const cycleWindows = new Map<number, { cycleWindow: ReturnType<typeof budgetWindowFor>; prevStartMs: number | null }>();
      for (const row of limitRows) {
        if (!cycleWindows.has(row.cycleStartDay)) {
          const cycleWindow = budgetWindowFor(nowMs, row.cycleStartDay);
          const prevWindow = cycleWindow ? budgetWindowFor(cycleWindow.startMs - 1, row.cycleStartDay) : null;
          cycleWindows.set(row.cycleStartDay, { cycleWindow, prevStartMs: prevWindow ? prevWindow.startMs : null });
        }
      }
      const spendBuckets = new Map<number, Map<string, { cur: number; curPoison: boolean; prev: number; prevPoison: boolean }>>();
      const fallbackBuckets = new Map<number, Map<string, number>>();
      let legacyThrowTx: unknown = undefined;
      let hasLegacyThrowTx = false;
      for (const t of transactions) {
        if (t == null) {
          // countedSpendPaise skips nullish entries; the old fallback
          // loop threw on them when it computed cat. Defer that throw
          // to a row that actually falls back (below) so rows that
          // succeed via the util keep the old outcome.
          if (!hasLegacyThrowTx) {
            hasLegacyThrowTx = true;
            legacyThrowTx = t;
          }
          continue;
        }
        if (typeof t !== 'object') continue;
        if (t.isIncome || t.isDeleted) continue;
        const fallbackCat = typeof t.category === 'string' ? t.category.trim() : '';
        const utilCounted =
          typeof t === 'object' &&
          !t.isIncome &&
          !t.isDeleted &&
          typeof t.category === 'string' &&
          fallbackCat !== 'Transfer' &&
          t.paymentMethod !== 'TRANSFER' &&
          Number.isFinite(t.amountPaise) &&
          t.amountPaise > 0 &&
          Number.isFinite(t.timestampMs);
        for (const [cycleStartDay, cycleInfo] of cycleWindows) {
          const cycleWindow = cycleInfo.cycleWindow;
          if (!cycleWindow) continue;
          if (utilCounted) {
            const inCur = t.timestampMs >= cycleWindow.startMs && t.timestampMs <= nowMs;
            const inPrev =
              !inCur && cycleInfo.prevStartMs !== null && t.timestampMs >= cycleInfo.prevStartMs && t.timestampMs < cycleWindow.startMs;
            if (inCur || inPrev) {
              let byCategory = spendBuckets.get(cycleStartDay);
              if (!byCategory) {
                byCategory = new Map();
                spendBuckets.set(cycleStartDay, byCategory);
              }
              let bucket = byCategory.get(fallbackCat);
              if (!bucket) {
                bucket = { cur: 0, curPoison: false, prev: 0, prevPoison: false };
                byCategory.set(fallbackCat, bucket);
              }
              if (inCur) {
                if (!bucket.curPoison) {
                  bucket.cur += t.amountPaise;
                  if (!Number.isSafeInteger(bucket.cur)) bucket.curPoison = true;
                }
              } else if (!bucket.prevPoison) {
                bucket.prev += t.amountPaise;
                if (!Number.isSafeInteger(bucket.prev)) bucket.prevPoison = true;
              }
            }
          }
          if (
            t.isIncome ||
            t.isDeleted ||
            fallbackCat === 'Transfer' ||
            t.paymentMethod === 'TRANSFER' ||
            !Number.isSafeInteger(t.amountPaise) ||
            t.amountPaise <= 0 ||
            !Number.isFinite(t.timestampMs) ||
            t.timestampMs < cycleWindow.startMs ||
            t.timestampMs >= cycleWindow.endMsExclusive ||
            t.timestampMs > nowMs
          ) {
            continue;
          }
          let fallbackByCategory = fallbackBuckets.get(cycleStartDay);
          if (!fallbackByCategory) {
            fallbackByCategory = new Map();
            fallbackBuckets.set(cycleStartDay, fallbackByCategory);
          }
          fallbackByCategory.set(fallbackCat, (fallbackByCategory.get(fallbackCat) ?? 0) + t.amountPaise);
        }
      }
      let totalRemainingPaise = 0;
      for (const row of limitRows) {
        const categoryKey = typeof row.category === 'string' ? row.category.trim() : '';
        const spendBucket = spendBuckets.get(row.cycleStartDay)?.get(categoryKey);
        const precomputed = {
          currentPaise: spendBucket?.curPoison ? null : (spendBucket?.cur ?? 0),
          previousPaise: spendBucket?.prevPoison ? null : (spendBucket?.prev ?? 0),
        };
        const eff = computeEffectiveBudget(row, transactions, nowMs, precomputed);
        if (eff) {
          totalRemainingPaise += Math.max(0, eff.effectiveLimitPaise - eff.spentPaise);
          continue;
        }
        const cycleWindow = cycleWindows.get(row.cycleStartDay)?.cycleWindow ?? null;
        let windowSpentPaise = 0;
        if (cycleWindow) {
          const wanted = row.category.trim();
          if (hasLegacyThrowTx) {
            // Replay the old fallback cat access, which read
            // t.category before any guard and threw on nullish rows.
            const replayCat = typeof (legacyThrowTx as KharchaTransaction).category === 'string' ? (legacyThrowTx as KharchaTransaction).category.trim() : '';
            void replayCat;
          }
          windowSpentPaise = fallbackBuckets.get(row.cycleStartDay)?.get(wanted) ?? 0;
        }
        totalRemainingPaise += Math.max(0, row.basePaise - windowSpentPaise);
      }
      monthlyLimitRemainingPaise = totalRemainingPaise;
    }

    const breakdownInput = {
      derivedTotalPaise,
      billsDuePaise,
      monthlyLimitRemainingPaise,
      accountLines,
      billLines,
    };
    return {
      safeToSpend: computeSafeToSpendLite(breakdownInput),
      safeToSpendBreakdown: computeSafeToSpendBreakdown(breakdownInput),
    };
  }, [derivedTotalPaise, transactions, trackedBills, categoryLimitsPaise, budgets, nowMs, accountLines]);

  const parts = splitRupeeParts(remaining);
  const heroAmountPaise = safeToSpend ? safeToSpend.amountPaise : remaining;
  const heroParts = safeToSpend ? splitRupeeParts(safeToSpend.amountPaise) : parts;
  const safeWhyText = !safeToSpend
    ? ''
    : safeToSpend.cappedBy === 'bills'
      ? 'After bills due this month'
      : safeToSpend.cappedBy === 'limit'
        ? 'Limited by your monthly limit'
        : 'Limited by your balance';
  const barColor = budgetBarColor(pct, remaining < 0, theme);

  // Same-point delta wording carries the sign in words (more/less), never
  // colour alone. Hidden entirely in stealth (a masked "•••• more than
  // last month" carries no usable information) and when last month has
  // no counted rows in the comparable window.
  const deltaText = !stealth && homeDelta?.hasLastMonth
    ? homeDelta.deltaPaise > 0
      ? `${formatPaise(homeDelta.deltaPaise)} more than last month`
      : homeDelta.deltaPaise < 0
        ? `${formatPaise(Math.abs(homeDelta.deltaPaise))} less than last month`
        : 'Same as last month'
    : null;

  const heroAccessibilityLabel = stealth
    ? deltaText
      ? `Monthly budget summary hidden in stealth mode, ${deltaText}`
      : 'Monthly budget summary hidden in stealth mode'
    : safeToSpend
      ? `Safe to spend ${formatPaise(safeToSpend.amountPaise)}${safeToSpend.partial ? ' estimate' : ''}, ${remaining < 0 ? 'above monthly target' : 'remaining this month'} ${formatPaise(Math.abs(remaining))} of ${formatPaise(monthlyLimitPaise)} limit, spent ${formatPaise(spend)}, inflow ${formatPaise(income)}${deltaText ? `, ${deltaText}` : ''}`
      : `${remaining < 0 ? 'Above monthly target' : 'Remaining this month'} ${formatPaise(Math.abs(remaining))}, spent ${formatPaise(spend)} of ${formatPaise(monthlyLimitPaise)} limit, inflow ${formatPaise(income)}${deltaText ? `, ${deltaText}` : ''}`;

  const handleEditTx = useCallback((tx: KharchaTransaction) => {
    editTriggerRef.current = editRowNodesRef.current.get(tx.id) ?? null;
    setSheet({ kind: 'edit', tx });
  }, []);

  const handleSplit = useCallback((tx: KharchaTransaction) => {
    router.push({
      pathname: '/(tabs)/split',
      params: { amount: String(tx.amountPaise / 100), merchant: tx.merchant },
    });
  }, []);

  const closeSheet = useCallback(() => {
    setSheet(null);
  }, []);

  const closeOnboarding = useCallback(() => {
    setOnboardingDismissed(true);
    setSheet(null);
  }, [setOnboardingDismissed]);

  const openEditHome = useCallback(() => {
    if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
    setShowEditHome(true);
  }, [hapticsEnabled]);

  // Edit-home: sections render generically from the persisted order
  // (visible ids only; the store sanitizer guarantees hero stays first
  // and hero+recent stay visible). Each case below is one pre-existing
  // Pulse block moved verbatim; ids/labels live in storeHelpers
  // (HOME_SECTION_IDS). The "Why this amount?" pill is its own section,
  // not folded into hero: the hero already carries the safe-to-spend
  // figure, the pill only opens its breakdown. Edit Home stays reachable from the More menu:
  // the shortcut tiles claim their own touches, so a wrapper
  // long-press over the tile row never received the gesture (and its
  // hint promised a gesture that could not start there).
  const visibleHomeSections = homeSectionOrder.filter(
    (id) => !homeHiddenSections.includes(id),
  );

  // Only these two sections have narrow, already-stable inputs, so only
  // they are memoized. The other cases close over broad figure/array
  // sets (hero/safe figures, wallets, recent, transactions for the
  // heatmap); memoizing them would need per-section extraction.
  const budgetsSection = useMemo(
    () => (
      <>
        <HomeBudgetsPreview nowMs={nowMs} />
      </>
    ),
    [nowMs],
  );
  const shortcutsSection = useMemo(
    () => (
      <>
        <HomeShortcutTiles
          theme={theme}
          unsortedCount={unsortedCount}
          onUnsorted={() =>
            router.push({
              pathname: '/(tabs)/ledger',
              params: { filter: 'unsorted' },
            })
          }
          onSearch={() => router.push('/(tabs)/ledger')}
          onReviews={() => router.push('/reviews')}
          onCalendar={() => router.push('/calendar')}
        />
      </>
    ),
    [theme, unsortedCount],
  );

  const renderHomeSection = (sectionId: string): React.ReactNode => {
    switch (sectionId) {
      case 'hero':
        return (
          <>
            <PressableScale
              onPress={() => {
                if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                setSheet({ kind: 'budget' });
              }}
              accessibilityRole="button"
              accessibilityLabel={heroAccessibilityLabel}
              accessibilityHint="Edit monthly budget"
              style={[styles.heroBlock, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
            >
              <View style={styles.heroKickerRow}>
                <Text style={[styles.heroKicker, { color: theme.ink2 }]}>
                  {safeToSpend ? 'Safe to spend' : remaining < 0 ? 'Above monthly target' : 'Remaining this month'}
                </Text>
                <Text style={[styles.budgetEditHint, { color: theme.ink3 }]}>
                  {stealth ? '••••' : `${formatPaise(monthlyLimitPaise)} limit`}
                </Text>
              </View>
              <View style={styles.heroFigureRow}>
                <RollingCurrencyText
                  value={stealth ? '₹•••••' : heroParts.main}
                  direction={heroAmountPaise < 0 ? 'down' : 'up'}
                  style={[
                    Type.heroRupees,
                    { color: heroAmountPaise < 0 ? theme.spendOver : theme.ink },
                  ]}
                />
                {!stealth ? (
                  <Text style={[Type.heroPaise, { color: theme.ink3, fontVariant: ['tabular-nums'] }]}>
                    {heroParts.paise}
                  </Text>
                ) : null}
                {safeToSpend?.partial ? (
                  <Text style={[Type.heroPaise, { color: theme.ink3, fontVariant: ['tabular-nums'] }]}> est.</Text>
                ) : null}
              </View>
              {safeToSpend ? (
                <Text style={[styles.pacingHint, { color: theme.ink2, marginTop: 4 }]} numberOfLines={1}>
                  {`${remaining < 0 ? 'Above monthly target' : 'Remaining this month'} ${stealth ? '••••' : formatPaise(Math.abs(remaining))} · ${stealth ? '••••' : formatPaise(monthlyLimitPaise)} limit`}
                </Text>
              ) : null}
              {stealth ? (
                <Text style={[styles.pacingHint, { color: theme.ink2 }]} numberOfLines={1}>
                  ••••
                </Text>
              ) : remaining >= 0 ? (
                <View style={styles.pacingRow}>
                  <Text
                    style={[
                      styles.pacingHint,
                      { color: todayRemainingPaise < 0 ? theme.spendOver : theme.ink2 },
                    ]}
                    numberOfLines={1}
                  >
                    {todayRemainingPaise >= 0
                      ? `${formatPaise(todayRemainingPaise)} left today`
                      : `${formatPaise(Math.abs(todayRemainingPaise))} over today`}
                  </Text>
                  <Text style={[styles.pacingDot, { color: theme.ink3 }]}>·</Text>
                  <Text style={[styles.pacingHint, { color: theme.ink3 }]} numberOfLines={1}>
                    {daysLeft > 1
                      ? `Tomorrow ${formatPaise(tomorrowDailySafePaise)}/day (${daysLeft}d left)`
                      : 'Last day of month'}
                  </Text>
                </View>
              ) : (
                <Text style={[styles.pacingHint, { color: theme.spendOver }]} numberOfLines={1}>
                  {`${formatPaise(Math.abs(remaining))} above target · tap to adjust`}
                </Text>
              )}
              <View style={styles.meterWrap}>
                <WavyMeter
                  progress={pct / 100}
                  theme={theme}
                  color={barColor}
                  trackColor={theme.surface2}
                  accessibilityLabel={`Monthly budget used ${pct}%`}
                />
                <View
                  accessibilityLabel="Today pace"
                  style={[
                    styles.paceTick,
                    {
                      left: `${pacePct}%`,
                      backgroundColor: theme.ink,
                    },
                  ]}
                />
                <Text
                  accessibilityElementsHidden
                  importantForAccessibility="no-hide-descendants"
                  style={[
                    styles.paceTodayLabel,
                    { left: `${pacePct}%`, color: theme.ink3 },
                  ]}
                >
                  today
                </Text>
              </View>
              <View style={styles.heroFoot}>
                <Text style={[styles.footLabel, { color: theme.ink2 }]}>
                  Spent{' '}
                  <Text style={[styles.footVal, { color: theme.ink }]}>
                    {stealth ? '••••' : formatPaise(spend)}
                  </Text>
                </Text>
                <Text style={[styles.footLabel, { color: theme.ink2 }]}>
                  Inflow{' '}
                  <Text style={[styles.footVal, { color: theme.income }]}>
                    {stealth ? '••••' : formatPaise(income, true)}
                  </Text>
                </Text>
              </View>
              {deltaText ? (
                <View style={[styles.deltaPill, { backgroundColor: theme.surface2 }]}>
                  <Text style={[styles.deltaPillText, { color: theme.ink2 }]}>{deltaText}</Text>
                </View>
              ) : null}
            </PressableScale>
            {/* C5 settled live region: Text-form (RN #59329), bound to the
                settled paise value only — never the rolling hero digits. */}
            <Text
              accessibilityLiveRegion="polite"
              style={styles.srOnly}
            >
              {stealth ? '' : `Safe to spend ${formatPaise(heroAmountPaise)}`}
            </Text>
          </>
        );
      case 'safeToSpend':
        return (
          <>
            {safeToSpend ? (
              <PressableScale
                onPress={() => {
                  if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                  setShowSafeSheet(true);
                }}
                accessibilityRole="button"
                accessibilityLabel={
                  stealth
                    ? 'Why this amount? Safe to spend hidden in stealth mode'
                    : `Why this amount? ${safeWhyText}${safeToSpend.partial ? ', estimate' : ''}`
                }
                accessibilityHint="Tap for breakdown"
                style={[styles.safePill, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
              >
                <Text style={[styles.safePillText, { color: theme.ink }]}>
                  Why this amount?
                </Text>
                <Text style={[styles.safePillSubtext, { color: theme.ink2 }]} numberOfLines={1}>
                  {safeWhyText}
                  {safeToSpend.partial ? ' · estimate' : ''}
                </Text>
              </PressableScale>
            ) : null}
          </>
        );
      case 'reviewBanner':
        return (
          <>
            {reviewCount > 0 && homeBannerDismissedForPeriod !== bannerPeriodKey ? (
              <View
                style={[
                  styles.reviewBanner,
                  { backgroundColor: theme.warnTint, borderColor: theme.warn },
                ]}
              >
                <PressableScale
                  onPress={() => router.push({ pathname: '/(tabs)/ledger', params: { filter: 'review' } })}
                  accessibilityRole="button"
                  accessibilityLabel={`${reviewCount} transaction${reviewCount === 1 ? '' : 's'} ${reviewCount === 1 ? 'needs' : 'need'} review`}
                  containerStyle={styles.reviewMainWrap}
                  style={styles.reviewMain}
                >
                  <View style={styles.reviewCopy}>
                    <Text style={[styles.reviewTag, { color: theme.warn }]}>Needs Review</Text>
                    <Text numberOfLines={1} style={[styles.reviewSub, { color: theme.ink }]}>
                      {reviewCount} transaction{reviewCount > 1 ? 's' : ''} {reviewCount === 1 ? 'needs' : 'need'} review
                    </Text>
                  </View>
                  <Text style={[styles.reviewAction, { color: theme.warn }]}>Review</Text>
                </PressableScale>
                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                    dismissHomeBanner(bannerPeriodKey);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Dismiss review banner"
                  hitSlop={8}
                  style={styles.reviewDismiss}
                >
                  <X size={16} color={theme.warn} />
                </PressableScale>
              </View>
            ) : null}
          </>
        );
      case 'shortcuts':
        return shortcutsSection;
      case 'budgets': {
        // Always render the preview: monthly-limit-only users previously had no
        // home entry to budgets at all when no per-category LIMIT row existed.
        return budgetsSection;
      }
      case 'bankAccounts':
        return (
          <>
            {wallets.length > 0 ? (
              <>
                <View style={styles.listHead}>
                  <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Bank Accounts</Text>
                  <PressableScale
                    onPress={() => router.push('/accounts')}
                    accessibilityRole="button"
                    accessibilityLabel="Manage bank accounts"
                    hitSlop={14}
                  >
                    <Text style={[styles.seeAll, { color: theme.accent }]}>Manage ›</Text>
                  </PressableScale>
                </View>
              <FlatList
                horizontal
                overScrollMode="never"
                data={wallets}
                keyExtractor={(item) => item.key}
                showsHorizontalScrollIndicator={false}
                contentContainerStyle={styles.walletStrip}
                renderItem={({ item }) => (
                  <View
                    accessible
                    accessibilityLabel={
                      stealth
                        ? `${item.bank} ${item.mask} balance hidden`
                        : `${item.bank} ${item.mask} balance ${formatPaise(item.bal)}`
                    }
                    style={[
                      styles.metalCard,
                      { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    ]}
                  >
                    <View style={styles.metalTop}>
                      <Text style={[styles.metalBank, { color: theme.ink2 }]} numberOfLines={1}>{item.bank}</Text>
                      <Text style={[styles.metalMask, { color: theme.ink3 }]}>{item.mask}</Text>
                    </View>
                    <Text style={[styles.metalBal, { color: theme.ink }]}>
                      {stealth ? '••••' : formatPaise(item.bal)}
                    </Text>
                  </View>
                )}
              />
              </>
            ) : null}
          </>
        );
      case 'recent':
        return (
          <>
            <View style={styles.listHead}>
              <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Recent Activity</Text>
              <PressableScale
                onPress={() => router.push('/(tabs)/ledger')}
                accessibilityRole="button"
                accessibilityLabel="See all transactions"
                hitSlop={14}
              >
                <Text style={[styles.seeAll, { color: theme.accent }]}>See all</Text>
              </PressableScale>
            </View>

            {recent.length === 0 && !hydrated ? null : recent.length === 0 ? (
              <ExpressiveEmptyState
                theme={theme}
                icon={<Receipt size={36} color={theme.ink3} weight="duotone" />}
                title="No transactions yet"
                subtitle="Scan your SMS inbox to capture expenses automatically, or tap + to add one manually."
                actionLabel="Scan SMS inbox"
                onAction={() => {
                  if (hapticsEnabled) void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => {});
                  router.push('/settings-sms-checkup');
                }}
              />
            ) : (
              <GroupedList theme={theme}>
                {recent.map((item, idx) => (
                  <TransactionRow
                    key={item.id}
                    ref={(node) => {
                      if (node) editRowNodesRef.current.set(item.id, node);
                      else editRowNodesRef.current.delete(item.id);
                    }}
                    tx={item}
                    theme={theme}
                    stealth={stealth}
                    isLast={idx === recent.length - 1}
                    onPress={handleEditTx}
                    onDelete={softDeleteTx}
                    onSplit={handleSplit}
                  />
                ))}
              </GroupedList>
            )}
          </>
        );
      case 'activity':
        return (
          <>
            {transactions.length > 0 ? (
              <>
                <View style={[styles.listHead, styles.activityHead]}>
                  <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Activity</Text>
                  <PressableScale
                    onPress={() => router.push('/calendar')}
                    accessibilityRole="button"
                    accessibilityLabel="Open calendar"
                    hitSlop={14}
                  >
                    <Text style={[styles.seeAll, { color: theme.accent }]}>Calendar ›</Text>
                  </PressableScale>
                </View>
                <SpendingHeatmap transactions={transactions} theme={theme} stealth={stealth} />
              </>
            ) : null}
          </>
        );
      default:
        return null;
    }
  };

  // Floating tab capsule occupies ~68pt above the bottom inset (62pt
  // capsule + float gap). Dock the FAB 16pt above it and pad scroll
  // content so the last rows clear FAB + tab bar at rest.
  const bottomChrome = Math.max(insets.bottom, 10);
  const fabBottom = bottomChrome + 84;
  const scrollBottomPad = fabBottom + 52 + 24;

  if (!hydrated) {
    return (
      <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top']}>
        <View style={styles.loadingGate}>
          <ActivityIndicator accessibilityLabel="Loading transactions" color={theme.accent} />
          <Text style={[styles.loadingText, { color: theme.ink2 }]}>Loading your ledger</Text>
        </View>
      </SafeAreaView>
    );
  }

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top']}>
      <ScrollView
        showsVerticalScrollIndicator={false}
        contentContainerStyle={[styles.container, { paddingBottom: scrollBottomPad }]}
      >
        <View style={styles.topBar}>
          <View style={styles.brandRow}>
            <Text accessibilityRole="header" style={[styles.brandTitle, { color: theme.ink }]}>Kharcha</Text>
          </View>
          <View style={styles.topActions}>
            <PressableScale
              onPress={() => {
                if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                toggleStealth();
              }}
              accessibilityLabel={stealth ? 'Stealth on, show balances' : 'Stealth off, hide balances'}
              accessibilityRole="button"
              accessibilityState={{ selected: stealth }}
              style={[
                styles.iconBtn,
                stealth && styles.stealthBtnOn,
                { backgroundColor: theme.surface1, borderColor: theme.hairline },
              ]}
            >
              {stealth ? <EyeSlash size={18} color={theme.ink2} /> : <Eye size={18} color={theme.ink2} />}
              {stealth ? (
                <Text style={[styles.stealthMiniLabel, { color: theme.ink2 }]}>Stealth</Text>
              ) : null}
            </PressableScale>
            <PressableScale
              onPress={() => {
                if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                // 3-way cycle so a System preference is never collapsed to
                // a binary opposite: light -> dark -> system -> light.
                setThemeMode(nextThemeMode(themePreference));
              }}
              accessibilityLabel={`Switch theme, currently ${themePreference === 'system' ? `system (${themeMode})` : themePreference}`}
              accessibilityRole="button"
              style={[styles.iconBtn, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
            >
              {themeMode === 'dark' ? <Sun size={18} color={theme.ink2} /> : <Moon size={18} color={theme.ink2} />}
            </PressableScale>
            <PressableScale
              onPress={() => {
                if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                router.push('/profile');
              }}
              accessibilityLabel="Profile and settings"
              accessibilityRole="button"
              style={[styles.iconBtn, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
            >
              <UserCircle size={18} color={theme.ink2} />
            </PressableScale>
            <PressableScale
              onPress={() => {
                if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
                setShowMore(true);
              }}
              accessibilityLabel="More options"
              accessibilityRole="button"
              style={[styles.iconBtn, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
            >
              <DotsThreeVertical size={18} color={theme.ink2} />
            </PressableScale>
          </View>
        </View>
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
        {visibleHomeSections.map((sectionId) => (
          <React.Fragment key={sectionId}>{renderHomeSection(sectionId)}</React.Fragment>
        ))}
      </ScrollView>
      <PressableScale
        ref={(node) => {
          fabTriggerRef.current = node;
        }}
        onPress={() => {
          if (hapticsEnabled) void Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light).catch(() => {});
          setShowQuickAdd(true);
        }}
        accessibilityLabel="Add expense"
        accessibilityRole="button"
        containerStyle={[styles.fabWrap, { bottom: fabBottom }]}
        style={[styles.fab, { backgroundColor: theme.accent }]}
      >
        <Plus size={22} color={theme.accentInk} weight="bold" />
      </PressableScale>
      {sheet?.kind === 'edit' ? (
        <TransactionEditModal tx={sheet.tx} onClose={closeSheet} restoreFocusTo={editTriggerRef} />
      ) : null}
      {sheet?.kind === 'add' ? (
        <AddExpenseModal visible onClose={closeSheet} restoreFocusTo={fabTriggerRef} />
      ) : null}
      <QuickAddSheet
        visible={showQuickAdd}
        onClose={() => setShowQuickAdd(false)}
        onOpenFullForm={() => {
          setShowQuickAdd(false);
          setSheet({ kind: 'add' });
        }}
      />
      {sheet?.kind === 'budget' ? (
        <BudgetLimitModal visible onClose={closeSheet} />
      ) : null}
      <SafeToSpendSheet
        visible={showSafeSheet && safeToSpendBreakdown != null}
        breakdown={safeToSpendBreakdown}
        onClose={() => setShowSafeSheet(false)}
        onViewBills={() => {
          setShowSafeSheet(false);
          router.push('/plan');
        }}
      />
      {sheet?.kind === 'onboarding' ? (
        <OnboardingModal visible onClose={closeOnboarding} />
      ) : null}
      <HomeMoreSheet
        visible={showMore}
        onClose={() => setShowMore(false)}
        onEditHome={openEditHome}
      />
      <EditHomeSheet visible={showEditHome} onClose={() => setShowEditHome(false)} />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  loadingGate: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: 12, paddingHorizontal: Space[5] },
  loadingText: { ...Type.segmentLabel },
  errorBanner: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: 12, paddingHorizontal: 14, paddingVertical: 10, borderRadius: Radius.md, borderWidth: 1, marginBottom: 16 },
  errorBannerText: { flex: 1, ...Type.chipLabel, lineHeight: 16 },
  errorRetryBtn: { minHeight: 44, minWidth: 44, paddingHorizontal: 12, justifyContent: 'center', alignItems: 'center' },
  errorRetryText: { ...Type.actionLabel, lineHeight: 16 },
  container: { padding: Space[5] },
  topBar: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 18 },
  brandRow: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  brandTitle: { fontSize: 20, fontFamily: AlloFont.bold, letterSpacing: -0.5 },
  setupPill: { minHeight: 36, paddingHorizontal: 10, paddingVertical: 5, borderRadius: Radius.pill, borderWidth: 1, justifyContent: 'center' },
  setupPillText: { ...Type.tagLabel, lineHeight: 15 },
  safePill: { minHeight: 36, paddingHorizontal: 12, paddingVertical: 6, borderRadius: Radius.pill, borderWidth: 1, alignSelf: 'flex-start', justifyContent: 'center', marginBottom: 16 },
  safePillText: { ...Type.chipLabel, lineHeight: 16 },
  safePillSubtext: { fontSize: 11, fontFamily: AlloFont.medium, lineHeight: 15, marginTop: 2 },
  topActions: { flexDirection: 'row', gap: 8 },
  iconBtn: { width: 48, height: 48, borderRadius: 24, borderWidth: 1, alignItems: 'center', justifyContent: 'center' },
  stealthBtnOn: { flexDirection: 'column', gap: 1 },
  stealthMiniLabel: { fontSize: 8, lineHeight: 10, fontFamily: AlloFont.bold },
  heroBlock: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 22 },
  // Visually hidden but accessibility-visible live text (C5).
  srOnly: { position: 'absolute', width: 1, height: 1, opacity: 0, overflow: 'hidden' },
  heroKickerRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  heroKicker: { ...Type.chipLabel },
  budgetEditHint: { ...Type.subLabel },
  heroFigureRow: { flexDirection: 'row', alignItems: 'baseline', marginTop: 6 },
  pacingRow: { flexDirection: 'row', alignItems: 'center', gap: 6, marginTop: 4 },
  pacingHint: { fontSize: 12, fontFamily: AlloFont.medium, fontVariant: ['tabular-nums'], flexShrink: 1 },
  pacingDot: { ...Type.hintLabel, flexShrink: 0 },
  meterWrap: { position: 'relative', justifyContent: 'center', marginVertical: 10, paddingBottom: 13 },
  paceTick: { position: 'absolute', top: 1, bottom: 14, width: 2, borderRadius: 1, marginLeft: -1 },
  paceTodayLabel: { position: 'absolute', bottom: 0, marginLeft: -14, fontSize: 9, lineHeight: 12, fontFamily: AlloFont.semiBold },
  heroFoot: { flexDirection: 'row', justifyContent: 'space-between' },
  footLabel: { fontSize: 12 },
  footVal: { fontFamily: AlloFont.bold, fontVariant: ['tabular-nums'] },
  walletStrip: { gap: 10, paddingBottom: 20 },
  metalCard: { minWidth: 148, padding: 14, borderRadius: Radius.lg, borderWidth: 1 },
  metalTop: { flexDirection: 'row', justifyContent: 'space-between', gap: 8 },
  metalBank: { ...Type.fieldLabel, flexShrink: 1 },
  metalMask: { fontSize: 11, fontVariant: ['tabular-nums'] },
  metalBal: { fontSize: 16, fontFamily: AlloFont.bold, marginTop: 10, fontVariant: ['tabular-nums'] },
  reviewBanner: { paddingLeft: 14, paddingRight: 6, paddingVertical: 8, borderRadius: Radius.md, borderWidth: 1, flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 20 },
  reviewMainWrap: { flex: 1 },
  reviewMain: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', paddingVertical: 6 },
  reviewDismiss: { width: 48, height: 48, alignItems: 'center', justifyContent: 'center' },
  reviewCopy: { flex: 1, marginRight: 12 },
  deltaPill: { alignSelf: 'flex-start', borderRadius: Radius.pill, paddingHorizontal: 10, paddingVertical: 4, marginTop: 10 },
  deltaPillText: { ...Type.fieldLabel, lineHeight: 15 },
  activityHead: { marginTop: 18 },
  reviewTag: { ...Type.tagLabel, lineHeight: 15 },
  reviewSub: { ...Type.chipLabel, marginTop: 2 },
  reviewAction: { ...Type.actionLabel, lineHeight: 16 },
  listHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 },
  seeAll: { ...Type.chipLabel },
  fabWrap: { position: 'absolute', right: 18 },
  fab: {
    width: 52,
    height: 52,
    borderRadius: 26,
    alignItems: 'center',
    justifyContent: 'center',
    ...Platform.select({
      ios: {
        shadowColor: '#09090C',
        shadowOffset: { width: 0, height: 6 },
        shadowOpacity: 0.22,
        shadowRadius: 12,
      },
      android: {
        elevation: 6,
      },
      default: {},
    }),
  },
});
