import AsyncStorage from '@react-native-async-storage/async-storage';
import { AppState, Appearance, PermissionsAndroid, Platform } from 'react-native';
import { create } from 'zustand';
import {
  KharchaEngine,
  type CardBill,
  type KharchaTransaction,
  type ManualTransactionInput,
  type RecurringSubscription,
  type RuleFieldPatch,
} from '../../modules/kharcha-engine';
import { resolveThemeMode, type ResolvedThemeMode, type ThemeMode } from '../theme/tokens';
import { disableBiometricLock } from '../utils/biometric';
import { createSubmissionDeduper } from '../utils/dedupe';
import { createHydrateCoordinator } from '../utils/hydrateCoordinator';
import { mergeHydratedTransactions } from '../utils/transactionMerge';
import {
  DEFAULT_CONSCIENCE_PREFS,
  applyBudgetWriteThrough,
  buildBackupPayload,
  computeSmsDrainSinceMs,
  effectiveBudgets,
  extractBackupSettingsPatch,
  nextFallbackIdBase,
  sanitizeBudgets,
  sanitizeConsciencePrefs,
  applyCorrectionEvent,
  classifyCorrectionEvent,
  sanitizeCorrectionEventCounters,
  DEFAULT_CORRECTION_EVENT_COUNTERS,
  type CorrectionEventCounters,
  sanitizeHomeBannerDismissedForPeriod,
  sanitizeInsightDismissals,
  sanitizeLockTimeoutMs,
  sanitizeBackupIntervalHours,
  isScheduledBackupDue,
  sanitizeProfileName,
  sanitizeThemeMode,
  sanitizeNumberFormat,
  sanitizeDateFormat,
  sanitizeTrackedBills,
  sanitizeGoals,
  sanitizeChallenges,
  sanitizeAccounts,
  sanitizeRules,
  applyRulesToPastTwoPass,
  sanitizeCardBills,
  withSanitizedOutcomeFields,
  sanitizeBillRemindersOptIn,
  sanitizeBillReminderOverdueFiredKeys,
  withBillReminderOverdueFiredKeys,
  backfillAccountsFromHints,
  HOME_LOCKED_SECTION_IDS,
  HOME_SECTION_IDS,
  sanitizeHomeLayout,
  type HomeSectionId,
} from '../utils/storeHelpers';
import { accountHintsFromTxs, accountKeyFor, parseAccountKey } from '../utils/accountKey';
import {
  mergeAccountTxs,
  planAccountMerge,
  type AccountMergeTarget,
} from '../utils/accountMerge';
import { isBillEnded, nextDueAfter, reconciledAnchorMs, type TrackedBill } from '../utils/billSchedule';
import { dedupeTransactions } from '../utils/txDedupe';
import {
  applyLearnedCategories,
  clearLearnedCategory,
  isOtherCategory,
  isPlaceholderMerchant,
  learnCategory,
  sanitizeMerchantCategoryMap,
  type MerchantCategoryMap,
} from '../utils/merchantCategory';
import {
  learnAlias,
  resolveAlias,
  sanitizeAliasMap,
  type MerchantAliasMap,
} from '../utils/merchantAlias';
import {
  BUILTIN_CATEGORIES,
  ensureCustomCategory,
  slugifyCategoryId,
  type CategoryEntry,
} from '../utils/categoryRegistry';
import {
  findBalanceDiscrepancies,
  type BalanceDiscrepancy,
} from '../utils/balanceDiscrepancy';
import {
  applyRules,
  canDeleteRule,
  validateRule,
  type SmartRule,
} from '../utils/ruleEngine';

import { setNumberGroupingConfig, type NumberGrouping } from '../utils/money';
import { cancelStaleBillReminders } from '../utils/billNotifications';
import type { DateFormatPref } from '../utils/dateFormat';

export type StoreTransaction = KharchaTransaction & { userEdited?: boolean };

/**
 * A savings goal funded only by linked real transactions (ids stored as
 * strings via String(tx.id)). Progress is always derived from those linked
 * transactions, never typed/stored. Deleting a goal removes only the goal;
 * it never touches transactions. Inactive goals accept no new links
 * (linkTxToGoal is a no-op for them) and the active toggle UI is reserved.
 */
export interface Goal {
  id: string;
  name: string;
  targetPaise: number;
  targetDateMs: number | null;
  createdAtMs: number;
  linkedTxIds: string[];
  active: boolean;
}

/**
 * A daily-spend challenge over a fixed window. Only the limit, grace
 * allowance and window are stored; clean/grace/failed truth is derived
 * daily from real counted spend (see challenges.ts), so editing or
 * deleting a past transaction rewrites the challenge truth to match.
 */
export interface Challenge {
  id: string;
  name: string;
  dailyLimitPaise: number;
  graceDaysAllowed: number;
  startMs: number;
  endMs: number;
  createdAtMs: number;
  active: boolean;
}

export type BudgetKind = 'LIMIT' | 'EXPECTED' | 'TARGET';

/**
 * One budget row per category (kind is a property of the row; changing kind
 * replaces it in place). Rows are truth once the slice is non-empty:
 * migration-on-read (effectiveBudgets in storeHelpers) synthesises LIMIT
 * rows from the legacy categoryLimitsPaise map until the first budgets
 * write seeds the slice, and every budgets mutation writes through to the
 * legacy map so Pulse/pill/preview keep reading one truth. Only LIMIT rows
 * cap, pace-warn or alert; EXPECTED/TARGET rows are pace-neutral display.
 * Rollover carry is single-period (immediately previous window only).
 */
export interface BudgetRow {
  id: string;
  category: string;
  kind: BudgetKind;
  basePaise: number;
  rolloverEnabled: boolean;
  cycleStartDay: number;
  createdAtMs: number;
  active: boolean;
}

export type AccountType = 'bank' | 'card' | 'loan' | 'wallet' | 'unknown';

/**
 * One typed account row keyed by the canonical accountKeyFor key.
 * Identity is only (bank, mask) — paymentMethod is NEVER a type source.
 * Rows backfilled from transaction history are inferred:true with type
 * 'unknown' (surfaces render partial, never a guessed bank/card) until a
 * manual edit types them. Manual balance truth stays the stated-balance
 * anchor rows on transactions; this row carries no balance. Inactive
 * rows are kept so backfill never resurrects a deactivated account.
 */
export interface AccountRow {
  key: string;
  bankName: string;
  accountMask: string;
  type: AccountType;
  inferred: boolean;
  creditLimitPaise: number | null;
  statementDay: number | null;
  createdAtMs: number;
  active: boolean;
}

/**
 * Per-detector conscience toggles (Batch 6, G4), gating the detectors in
 * conscience.ts: burst -> detectSpendingBurst, lateNight ->
 * detectLateNightSpend, weeklySpike -> detectWeeklySpike. Defaults (see
 * DEFAULT_CONSCIENCE_PREFS in storeHelpers): burst/lateNight ON (the
 * first-slice detectors), weeklySpike OFF — it ships LAST, behind this
 * explicit opt-in, so no device gets weekly nagging it never asked for.
 * Sanitised field-by-field on every read boundary (sanitizeConsciencePrefs):
 * a malformed stored shape falls back per-field, never wholesale.
 */
export interface ConsciencePrefs {
  burst: boolean;
  lateNight: boolean;
  weeklySpike: boolean;
}

/**
 * A SmartRule plus its store-managed match count. usageCount is NOT part of
 * the SmartRule/validateRule contract (validateRule rejects it as an unknown
 * field), so every boundary strips it before validating and re-attaches it
 * after (see sanitizeRules); engine calls strip it before applyRules too.
 * System rows (system:true) are switch-off only: toggleRule may disable
 * them, deleteRule refuses them at the action layer.
 */
export type StoredRule = SmartRule & { usageCount: number };

/**
 * Session-only undo payload for the most recent account merge (Batch 5,
 * F4). Single-level: a new merge replaces this payload wholesale, and an
 * app kill loses it (accepted lite — later UI copy must not promise
 * cross-restart undo). Deliberately absent from PersistedSettings,
 * persistSettings, hydrateSettings and every backup payload, so it can
 * never be persisted, restored, or exported. The snapshots are the exact
 * pre-merge array references (store actions never mutate these arrays in
 * place), so restoring them is an exact undo.
 */
export interface LastMergeUndo {
  snapshot: StoreTransaction[];
  accountsSnapshot: AccountRow[];
  deletedSnapshot: StoreTransaction[];
  fromKey: string;
  toKey: string;
  changedCount: number;
}

/**
 * Session-only undo payload for apply-rules-to-past (Batch 7, H4b), the
 * direct analogue of LastMergeUndo: single-level, lost on app kill, and
 * deliberately absent from PersistedSettings, persistSettings,
 * hydrateSettings and every backup payload. `snapshot` is the exact
 * pre-apply transactions array reference (applyRulesToPast never mutates
 * its inputs and returns a new array), so restoring it is an exact undo.
 * blockedCount rides along for the success banner; blocked rows were
 * never rewritten, so they need no restore work.
 */
export interface LastRuleApplyUndo {
  snapshot: StoreTransaction[];
  /** Pre-apply deletedStack (exact refs); the apply transforms deleted rows too. */
  deletedSnapshot: StoreTransaction[];
  /** Per-id fields changed by Apply, restoring originals without touching other native fields. */
  restoreFields?: RuleFieldPatch[];
  changedCount: number;
  blockedCount: number;
}

const SETTINGS_STORAGE_KEY = 'kharcha.settings.v1';
const PENDING_MERGE_SETTINGS_KEY = 'kharcha.pendingMergeSettings.v1';
const manualTxDeduper = createSubmissionDeduper(5000);
let persistQueue: Promise<void> = Promise.resolve();
let pendingMergeSettingsMemory: { accounts: AccountRow[] } | null = null;
const dirtySettingKeys = new Set<keyof PersistedSettings>();
let trackedBillIdCounter = 0;
let goalIdCounter = 0;
let challengeIdCounter = 0;
let budgetIdCounter = 0;
let ruleIdCounter = 0;

function nextBudgetId(existingRows: readonly BudgetRow[], nowMs: number): string {
  budgetIdCounter += 1;
  const seqPart = budgetIdCounter.toString(36).padStart(2, '0');
  const randPart = Math.floor(Math.random() * 36 ** 4).toString(36).padStart(4, '0');
  let id = `budget-${nowMs}-${seqPart}${randPart}`;
  let guard = 0;
  while (existingRows.some((b) => b.id === id) && guard < 10) {
    guard += 1;
    id = `budget-${nowMs}-${seqPart}${randPart}-${guard}`;
  }
  return id;
}

function nextRuleId(existingRows: readonly StoredRule[], nowMs: number): string {
  ruleIdCounter += 1;
  const seqPart = ruleIdCounter.toString(36).padStart(2, '0');
  const randPart = Math.floor(Math.random() * 36 ** 6).toString(36).padStart(6, '0');
  let id = `rule-${nowMs}-${seqPart}${randPart}`;
  let guard = 0;
  while (existingRows.some((r) => r.id === id) && guard < 10) {
    guard += 1;
    id = `rule-${nowMs}-${seqPart}${randPart}-${guard}`;
  }
  return id;
}

/** Strips the store-managed usageCount so validateRule/applyRules accept the row. */
function withoutUsageCount(row: StoredRule): SmartRule {
  const { usageCount, ...rule } = row;
  void usageCount;
  return rule;
}

/** Canonicalizes an account key input (legacy spellings accepted on read); null when unkeyable. */
function canonicalAccountKey(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  const parsed = parseAccountKey(raw.trim());
  return parsed ? accountKeyFor(parsed) : null;
}

/** Linked transaction ids are stored as strings; numeric tx ids normalize here. */
function goalTxIdString(txId: string | number): string {
  if (typeof txId === 'number') {
    return Number.isSafeInteger(txId) && txId > 0 ? String(txId) : '';
  }
  return txId.trim();
}

function markSettingDirty(key: keyof PersistedSettings, settingsHydrated: boolean): void {
  if (!settingsHydrated) {
    dirtySettingKeys.add(key);
  }
}

/**
 * Run fn after two animation frames (setTimeout fallback where rAF is
 * absent, e.g. node tests). Startup sync work scheduled this way cannot
 * block the hydration set()/render/splash-hide that precedes it.
 * Best-effort: a throw inside fn is swallowed by design.
 */
function deferAfterFrames(fn: () => void): void {
  const run = () => {
    try { fn(); } catch { /* best-effort deferred work */ }
  };
  const raf = (globalThis as { requestAnimationFrame?: (cb: (t: number) => void) => number }).requestAnimationFrame;
  if (typeof raf === 'function') {
    raf(() => raf(() => run()));
  } else {
    setTimeout(run, 0);
  }
}

/** Last rules JSON successfully synced natively; null = never synced. */
let lastSyncedNativeRulesJson: string | null = null;
/** Last builtin on/off signature fully synced natively; null = never. */
let lastSyncedSystemRuleSignature: string | null = null;

/** Keep native live-capture evaluation in lockstep with the validated slice. */
function syncNativeRules(state: { rules?: StoredRule[] }): void {
  if (!KharchaEngine.isNativeAvailable()) return;
  // System templates are evaluated ONCE by the native builtin enrichment
  // pass; sending them again as user rules lets a priority-5 template copy
  // win the user-rule pass over a lower-priority user rule (e.g. blockSave).
  const enabledRules = (state.rules ?? [])
    .filter((rule) => rule.enabled && rule.system !== true)
    .map(withoutUsageCount);
  const rulesJson = JSON.stringify(enabledRules);
  // K2: skip the bridge call + native prefs write when the validated slice
  // serializes identically to the last successful sync. A failed sync does
  // not update the cache, so the next persist retries it.
  if (rulesJson !== lastSyncedNativeRulesJson) {
    try {
      KharchaEngine.setNativeRulesJson(rulesJson);
      lastSyncedNativeRulesJson = rulesJson;
    } catch {
      // Best-effort: a native sync failure must never break hydration.
    }
  }
  // Native3 toggle sync: system rows are excluded from the JSON above, so
  // their on/off state crosses via the native per-builtin pref instead
  // (key `system-builtin-b<N>` is normalized natively to `b<N>`; absent
  // pref defaults to enabled, matched here for a missing row). Best-effort
  // per rule: a native failure must never break the JSON sync above or
  // any store action that triggered this. The 10 per-builtin calls are
  // skipped entirely when the on/off signature matches the last full sync.
  try {
    const rows = state.rules ?? [];
    const systemStates = SYSTEM_BUILTIN_RULES.map((template) => {
      const row = rows.find((rule) => rule.id === template.id);
      const enabled = row ? row.enabled !== false : template.enabled !== false;
      return { id: template.id, enabled };
    });
    const systemSignature = systemStates.map((s) => `${s.id}:${s.enabled ? 1 : 0}`).join(',');
    if (systemSignature !== lastSyncedSystemRuleSignature) {
      let allSynced = true;
      for (const systemState of systemStates) {
        try {
          KharchaEngine.setSystemRuleEnabled(systemState.id, systemState.enabled);
        } catch {
          // Best-effort: keep syncing the remaining builtins.
          allSynced = false;
        }
      }
      if (allSynced) {
        lastSyncedSystemRuleSignature = systemSignature;
      }
    }
  } catch {
    // Best-effort: toggle sync must not break store sync.
  }
}

/**
 * Live native rows missing from a JS payload, fetched immediately before a
 * bulk replace so captures committed after the JS projection was read are
 * carried into the payload (and state) instead of being deleted by it.
 * Best-effort: any read failure yields [] (the pre-existing behaviour).
 */
/**
 * Best-effort native card-bill load (DB v7): sanitized rows, or null when
 * native is unavailable or the read fails — callers keep prior state.
 */
async function loadCardBills(): Promise<CardBill[] | null> {
  if (!KharchaEngine.isNativeAvailable()) return null;
  try {
    return sanitizeCardBills(await KharchaEngine.getCardBills(200));
  } catch {
    return null;
  }
}

/**
 * Preservation read for bulk replaces. Returns null when native is
 * available but the read rejects: callers must abort BEFORE publishing
 * state or replacing the ledger (an unseen native-only row would be
 * deleted by the replace), leaving the operation retryable. A null is
 * never conflated with a successful empty read. Native-unavailable
 * yields [] because replaceTransactions is then a no-op too.
 */
async function nativeLiveExtras(
  payload: readonly { id: number }[],
): Promise<KharchaTransaction[] | null> {
  if (!KharchaEngine.isNativeAvailable()) return [];
  try {
    const ids = new Set(payload.map((tx) => tx.id));
    const rows = await KharchaEngine.getTransactions();
    return rows.filter((tx) => !ids.has(tx.id)).map(withSanitizedOutcomeFields);
  } catch {
    return null;
  }
}

/**
 * Payload copies of soft-deleted rows with the native deleted flag set
 * from stack membership. deletedStack holds the original live objects
 * (isDeleted untouched by softDeleteTx); submitting them as-is would
 * resurrect the rows on the next hydration. State objects are untouched.
 */
function withDeletedFlag<T extends { isDeleted?: boolean }>(txs: readonly T[]): T[] {
  return txs.map((tx) => (tx.isDeleted ? tx : { ...tx, isDeleted: true }));
}

/**
 * Persists a bulk transaction update using the atomic `applyLedgerPatch`
 * when available on the native binary, falling back to `replaceTransactions`
 * on stale binaries where `applyLedgerPatch` returns 0 for a non-empty payload.
 */
async function persistLedgerPatchOrReplace(
  payload: KharchaTransaction[],
  deleteIds: number[] = [],
): Promise<void> {
  if (payload.length === 0 && deleteIds.length === 0) return;
  const applied = await KharchaEngine.applyLedgerPatch(payload, deleteIds);
  if (applied === 0 && KharchaEngine.isNativeAvailable()) {
    await KharchaEngine.replaceTransactions(payload);
  }
}

/** Scoped per-id patch; never rewrites unrelated fields or rows. */
async function persistRuleFieldsPatch(patches: RuleFieldPatch[]): Promise<void> {
  if (patches.length === 0 || !KharchaEngine.isNativeAvailable()) return;
  const applied = await KharchaEngine.applyRuleFieldsPatch(patches);
  if (applied === -1) throw new Error('Scoped rule patch unavailable on this native build');
}

function collectRuleFieldChanges(
  originals: readonly StoreTransaction[],
  appliedRows: readonly StoreTransaction[],
): { patches: RuleFieldPatch[]; restores: RuleFieldPatch[] } {
  const patches: RuleFieldPatch[] = [];
  const restores: RuleFieldPatch[] = [];
  const keys = ['merchant', 'category', 'needsReview'] as const;
  for (let i = 0; i < originals.length; i += 1) {
    const original = originals[i];
    const applied = appliedRows[i];
    const patch: RuleFieldPatch = { id: original.id };
    const restore: RuleFieldPatch = { id: original.id };
    for (const key of keys) {
      if (original[key] === applied[key]) continue;
      Object.assign(patch, { [key]: applied[key] });
      Object.assign(restore, { [key]: original[key] });
    }
    if (keys.some((key) => Object.prototype.hasOwnProperty.call(patch, key))) {
      patches.push(patch);
      restores.push(restore);
    }
  }
  return { patches, restores };
}

/**
 * Recurring-slice refresh shared by hydrate and every ledger mutation
 * (updateTx / addManual / addManualBatch import / softDeleteTx /
 * applyRulesToAll + its undo). Detection is the existing native scan
 * over all live non-income rows — the same O(ledger) cost hydrate
 * already pays, with no new native API; callers invoke it only AFTER
 * their native write commits, so the scan reads the canonical rows.
 * Native-unavailable keeps the prior slice (the fallback seed / last
 * hydrate), and any failure is swallowed: a refresh must never fail a
 * mutation that already committed.
 */
async function refreshRecurringSlice(
  setState: (patch: Partial<KharchaState>) => void,
): Promise<void> {
  if (!KharchaEngine.isNativeAvailable()) return;
  try {
    const subs = await KharchaEngine.detectRecurring();
    setState({ recurring: subs });
  } catch {
    // Keep the prior slice; the next hydrate re-detects.
  }
}

/**
 * Kotlin BUILTIN_RULES b1..b10, expressed in the shared ruleEngine shape.
 * `priority` is list order; `createdAtMs` is epoch-zero. Existing rows win.
 */
const SYSTEM_BUILTIN_SOURCES = [
  ['b1', 'swiggy instamart', 'Groceries', 'Swiggy Instamart'],
  ['b2', 'zepto', 'Groceries', 'Zepto'],
  ['b3', 'blinkit', 'Groceries', 'Blinkit'],
  ['b4', 'swiggy', 'Food', 'Swiggy'],
  ['b5', 'zomato', 'Food', 'Zomato'],
  ['b6', 'netflix', 'Subscriptions', 'Netflix'],
  ['b7', 'spotify', 'Subscriptions', 'Spotify'],
  ['b8', 'uber', 'Travel', 'Uber'],
  ['b9', 'ola', 'Travel', 'Ola'],
  ['b10', 'amazon', 'Shopping', 'Amazon'],
] as const;

export const SYSTEM_BUILTIN_RULES: readonly StoredRule[] = SYSTEM_BUILTIN_SOURCES.map(
  ([id, match, category, name], priority) => ({
    id: `system-builtin-${id}`,
    name,
    enabled: true,
    priority,
    system: true,
    createdAtMs: 0,
    conditions: [{ field: 'merchant', op: 'contains', value: match }],
    actions: [
      { type: 'setCategory', value: category },
      { type: 'renameMerchant', value: name },
    ],
    usageCount: 0,
  }),
);

function cloneSystemRule(rule: StoredRule): StoredRule {
  return {
    ...rule,
    conditions: rule.conditions.map((condition) => ({ ...condition })),
    actions: rule.actions.map((action) => ({ ...action })),
  };
}

/** Add missing system templates in source order; never replace existing ids. */
export function ensureSystemRules(existing: readonly StoredRule[] = []): StoredRule[] {
  const rows = [...existing];
  const seenIds = new Set(rows.map((rule) => rule.id));
  const missing = SYSTEM_BUILTIN_RULES.filter((template) => !seenIds.has(template.id));
  // Reserve capacity for the system templates BEFORE the total 100-row cap
  // (sanitizeRules keeps the first 100 persisted rows): appending past the
  // cap would lose saved system toggles on the next load, re-seeding them
  // enabled. Only the over-cap case rebuilds the order.
  if (rows.length + missing.length > 100) {
    const byId = new Map(rows.map((rule) => [rule.id, rule]));
    // Rebuild recognized templates from their canonical definitions,
    // retaining only the saved toggle (and usage count): a tampered
    // template row cannot smuggle altered actions into the reserved
    // slots. Non-template rows (incl. system-flagged ones) share the
    // user-class remainder below.
    const systemRows = SYSTEM_BUILTIN_RULES.map((template) => {
      const saved = byId.get(template.id);
      return saved
        ? { ...cloneSystemRule(template), enabled: saved.enabled, usageCount: saved.usageCount ?? 0 }
        : cloneSystemRule(template);
    });
    const templateIds = new Set(SYSTEM_BUILTIN_RULES.map((template) => template.id));
    const userRows = rows.filter((rule) => !templateIds.has(rule.id));
    return [...systemRows, ...userRows.slice(0, 100 - systemRows.length)];
  }
  for (const template of missing) {
    rows.push(cloneSystemRule(template));
    seenIds.add(template.id);
  }
  return rows;
}

/**
 * Merge native live-only match counts into the store-managed usageCount.
 * MAX(existing, live) per rule, NEVER additive: native counts are
 * cumulative live-only (realtime capture), while the store count also
 * carries manual-entry and SMS-drain bumps (bumpRuleUsage); adding the
 * two would double-count any live match already folded into the store
 * count by an earlier merge. Max-baseline keeps the larger total, so a
 * later live increment still wins once it passes the store baseline.
 * Native builtin ids are suffixes (`b1`..`b10`) while JS system rows are
 * `system-builtin-b1`...; both key forms resolve to the JS row. Unknown
 * native ids (deleted/renamed rules) are dropped. Best-effort: any
 * native unavailability or failure returns the rows unchanged.
 */
function mergeLiveRuleUsage(rules: readonly StoredRule[]): StoredRule[] {
  if (!KharchaEngine.isNativeAvailable()) return [...rules];
  let live: Record<string, number>;
  try {
    live = KharchaEngine.getLiveRuleUsage();
  } catch {
    return [...rules];
  }
  if (!live || typeof live !== 'object') return [...rules];
  const knownIds = new Set(rules.map((rule) => rule.id));
  const liveByJsId = new Map<string, number>();
  for (const [nativeId, raw] of Object.entries(live)) {
    if (typeof raw !== 'number' || !Number.isFinite(raw) || raw <= 0) continue;
    const count = Math.min(Number.MAX_SAFE_INTEGER, Math.floor(raw));
    const jsId = [nativeId, `system-builtin-${nativeId}`, nativeId.replace(/^system-builtin-/, '')].find(
      (candidate) => knownIds.has(candidate),
    );
    if (!jsId) continue;
    liveByJsId.set(jsId, Math.max(liveByJsId.get(jsId) ?? 0, count));
  }
  if (liveByJsId.size === 0) return [...rules];
  return rules.map((rule) => {
    const liveCount = liveByJsId.get(rule.id);
    return liveCount !== undefined && liveCount > rule.usageCount
      ? { ...rule, usageCount: liveCount }
      : rule;
  });
}

/** True when a merge raised any usageCount (by index; merges never reorder). */
function liveUsageChanged(before: readonly StoredRule[], after: readonly StoredRule[]): boolean {
  return after.some((rule, i) => rule.usageCount !== (before[i]?.usageCount ?? -1));
}

interface PersistedSettings {
  monthlyLimitPaise: number;
  categoryLimitsPaise: Record<string, number>;
  themeMode: ThemeMode;
  stealth: boolean;
  onboardingDismissed: boolean;
  hapticsEnabled: boolean;
  biometricEnabled: boolean;
  profileName: string;
  lockTimeoutMs: number;
  lastSmsSyncMs: number | null;
  lastBackupAtMs: number | null;
  // Optional on read: scheduled-backup interval (hours, 0=off). Device-local
  // only (not in backup payloads); mirrored to the native worker schedule.
  backupIntervalHours?: number;
  userEditedIds: number[];
  merchantCategories: MerchantCategoryMap;
  // Optional on read: settings written before merchant aliases existed lack
  // this and hydrate to {} untouched.
  merchantAliases?: MerchantAliasMap;
  // Optional on read: settings written before the registry existed lack these.
  customCategories?: CategoryEntry[];
  hiddenCategoryIds?: string[];
  // Optional on read: settings written before tracked bills existed lack this.
  trackedBills?: TrackedBill[];
  // Optional on read: settings written before goals existed lack this.
  goals?: Goal[];
  // Optional on read: settings written before challenges existed lack this.
  challenges?: Challenge[];
  // Optional on read: settings written before budgets existed lack this.
  budgets?: BudgetRow[];
  // Optional on read: settings written before accounts existed lack this;
  // backfill-on-hydrate re-derives inferred rows from transactions.
  accounts?: AccountRow[];
  // Optional on read: settings written before the banner field existed lack this.
  homeBannerDismissedForPeriod?: string;
  // Optional on read: settings written before conscience prefs existed lack
  // this and hydrate to the defaults untouched.
  consciencePrefs?: ConsciencePrefs;
  // Optional on read: settings written before insight dismissals existed
  // lack this and hydrate to {} untouched.
  insightDismissals?: Record<string, number>;
  // Optional on read: settings written before smart rules existed lack
  // this and hydrate to the default empty list untouched.
  rules?: StoredRule[];
  // Optional on read: settings written before edit-home existed lack these
  // and hydrate to the canonical order / nothing hidden untouched.
  homeSectionOrder?: HomeSectionId[];
  homeHiddenSections?: HomeSectionId[];
  // Optional on read: settings written before correction event counters
  // existed lack this and hydrate to zeroed counters untouched.
  correctionEventCounters?: CorrectionEventCounters;
  // Optional on read: settings written before bill reminders (T-D2) existed
  // lack these and hydrate to off/[] untouched. Device-local only (the OS
  // permission is per-install): never carried by backup payloads.
  billRemindersOptIn?: boolean;
  billReminderOverdueFiredKeys?: string[];
  // Optional on read: settings written before format prefs existed lack
  // these and hydrate to the defaults ('in' / 'DMY') untouched.
  numberFormat?: NumberGrouping;
  dateFormat?: DateFormatPref;
}

/** One clamped cadence step from an anchor; fallback when the schedule cap is hit. */
function advanceOneCadenceStep(anchorMs: number, cadence: TrackedBill['cadence']): number {
  const anchor = new Date(anchorMs);
  if (cadence === 'Weekly') return anchorMs + 7 * DAY_MS;
  if (cadence === 'Yearly') {
    const year = anchor.getFullYear() + 1;
    const lastDay = new Date(year, anchor.getMonth() + 1, 0).getDate();
    return new Date(
      year,
      anchor.getMonth(),
      Math.min(anchor.getDate(), lastDay),
      anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
    ).getTime();
  }
  const target = new Date(anchor.getFullYear(), anchor.getMonth() + 1, 1);
  const lastDay = new Date(target.getFullYear(), target.getMonth() + 1, 0).getDate();
  return new Date(
    target.getFullYear(),
    target.getMonth(),
    Math.min(anchor.getDate(), lastDay),
    anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
  ).getTime();
}

/**
 * Next occurrence strictly after both the current due date and the payment
 * time, so an on-time or early mark-paid always advances one cycle and a
 * late mark-paid rolls forward to the first future occurrence.
 */
function nextBillDueAfterPaid(bill: TrackedBill, paidMs: number): number {
  const fromMs = Math.max(paidMs, bill.nextDueMs) + 1;
  return nextDueAfter(bill, fromMs) ?? advanceOneCadenceStep(Math.max(bill.nextDueMs, paidMs), bill.cadence);
}

/** Validate persisted custom entries; drops system entries, dup ids/names, bad shapes. */
function sanitizeCustomCategories(raw: unknown): CategoryEntry[] {
  if (!Array.isArray(raw)) return [];
  const takenIds = new Set(BUILTIN_CATEGORIES.map((e) => e.id));
  const takenNames = new Set(BUILTIN_CATEGORIES.map((e) => e.name.trim().toLowerCase()));
  const out: CategoryEntry[] = [];
  for (const item of raw) {
    if (out.length >= 200) break;
    if (!item || typeof item !== 'object') continue;
    const e = item as Record<string, unknown>;
    if (e.system === true) continue;
    const name = typeof e.name === 'string' ? e.name.trim() : '';
    if (!name || name.length > 80) continue;
    if (takenNames.has(name.toLowerCase())) continue;
    const rawId = typeof e.id === 'string' ? e.id.trim() : '';
    const id = rawId || slugifyCategoryId(name);
    if (takenIds.has(id)) continue;
    takenIds.add(id);
    takenNames.add(name.toLowerCase());
    const rawParentId = typeof e.parentId === 'string' ? e.parentId.trim() : '';
    out.push({
      id,
      name,
      parentId: rawParentId || null,
      system: false,
      hidden: false,
      sortOrder:
        typeof e.sortOrder === 'number' && Number.isFinite(e.sortOrder)
          ? Math.round(e.sortOrder)
          : BUILTIN_CATEGORIES.length + out.length,
    });
  }
  // Parent cleanup (mirrors storeHelpers' backup sanitizer): a parentId
  // that is self-referential, dangling (not a builtin/custom id), or part
  // of a cycle becomes null — one corrupt stored row must never poison
  // every chain walk downstream.
  const knownIds = new Set<string>([
    ...BUILTIN_CATEGORIES.map((e) => e.id),
    ...out.map((e) => e.id),
  ]);
  const parentById = new Map<string, string | null>(out.map((e) => [e.id, e.parentId]));
  for (const entry of out) {
    let parentId = entry.parentId;
    if (parentId === entry.id || (parentId !== null && !knownIds.has(parentId))) {
      parentId = null;
    } else if (parentId !== null) {
      const seen = new Set<string>([entry.id]);
      let cursor: string | null = parentId;
      while (cursor !== null) {
        if (seen.has(cursor)) {
          parentId = null;
          break;
        }
        seen.add(cursor);
        cursor = parentById.get(cursor) ?? null;
      }
    }
    if (parentId !== entry.parentId) {
      entry.parentId = parentId;
      parentById.set(entry.id, parentId);
    }
  }
  return out;
}

/** Trim, collapse whitespace runs to one space, cap at 60 chars (rename input). */
function normalizeCategoryRename(raw: string): string {
  if (typeof raw !== 'string') return '';
  return raw.trim().replace(/\s+/g, ' ').slice(0, 60).trim();
}

/**
 * True when making `candidateParentId` the parent of `childId` would close
 * a cycle: walking up from the candidate parent encounters the child.
 * The walk is visited-guarded so a pre-existing corrupt cycle elsewhere
 * terminates instead of looping.
 */
function wouldCreateParentCycle(
  entries: readonly CategoryEntry[],
  childId: string,
  candidateParentId: string,
): boolean {
  const byId = new Map<string, CategoryEntry>(entries.map((e) => [e.id, e]));
  const seen = new Set<string>();
  let cursor: string | null = candidateParentId;
  while (cursor !== null) {
    if (cursor === childId) return true;
    if (seen.has(cursor)) return false;
    seen.add(cursor);
    cursor = byId.get(cursor)?.parentId ?? null;
  }
  return false;
}

function sanitizeHiddenCategoryIds(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const out: string[] = [];
  for (const v of raw) {
    if (typeof v !== 'string') continue;
    const id = v.trim();
    if (!id || seen.has(id)) continue;
    seen.add(id);
    out.push(id);
    if (out.length >= 500) break;
  }
  return out;
}

function homeSectionIdsEqual(a: readonly string[], b: readonly string[]): boolean {
  return a.length === b.length && a.every((id, i) => id === b[i]);
}

function computeDiscrepancies(txs: StoreTransaction[]): BalanceDiscrepancy[] {
  return findBalanceDiscrepancies(txs);
}

/**
 * Rebuilds the registry from BUILTIN + customs with hidden flags applied
 * (mirrors hydrateSettings). A dimension absent from the patch preserves the
 * current value, so a hidden-only or customs-only backup never wipes the other.
 */
function buildRestoredCategories(
  current: CategoryEntry[],
  patch: { customCategories?: CategoryEntry[]; hiddenCategoryIds?: string[] },
): CategoryEntry[] | undefined {
  if (patch.customCategories === undefined && patch.hiddenCategoryIds === undefined) return undefined;
  const customs = patch.customCategories ?? current.filter((e) => !e.system);
  const hiddenIds = new Set(
    patch.hiddenCategoryIds ?? current.filter((e) => e.hidden).map((e) => e.id),
  );
  return [
    ...BUILTIN_CATEGORIES.map((e) => ({ ...e, hidden: hiddenIds.has(e.id) })),
    ...customs.map((e) => ({ ...e, hidden: hiddenIds.has(e.id) })),
  ];
}

type PersistState = PersistedSettings & {
  settingsHydrated: boolean;
  categories: CategoryEntry[];
  themePreference: ThemeMode;
};

function buildSettingsPayload(state: PersistState): PersistedSettings {
  return {
    monthlyLimitPaise: state.monthlyLimitPaise,
    categoryLimitsPaise: state.categoryLimitsPaise,
    themeMode: state.themePreference,
    stealth: state.stealth,
    onboardingDismissed: state.onboardingDismissed,
    hapticsEnabled: state.hapticsEnabled,
    biometricEnabled: state.biometricEnabled,
    profileName: state.profileName,
    lockTimeoutMs: state.lockTimeoutMs,
    lastSmsSyncMs: state.lastSmsSyncMs,
    lastBackupAtMs: state.lastBackupAtMs,
    backupIntervalHours: state.backupIntervalHours,
    userEditedIds: state.userEditedIds,
    merchantCategories: state.merchantCategories,
    merchantAliases: state.merchantAliases ?? {},
    customCategories: state.categories.filter((e) => !e.system),
    hiddenCategoryIds: state.categories.filter((e) => e.hidden).map((e) => e.id),
    trackedBills: state.trackedBills,
    goals: state.goals,
    challenges: state.challenges,
    budgets: state.budgets,
    accounts: state.accounts,
    homeBannerDismissedForPeriod: state.homeBannerDismissedForPeriod,
    // Persisted payload always carries both fields (like goals/accounts);
    // the !=defaults / non-empty trimming applies only to backup payloads.
    consciencePrefs: state.consciencePrefs,
    insightDismissals: state.insightDismissals,
    correctionEventCounters: state.correctionEventCounters,
    billRemindersOptIn: state.billRemindersOptIn,
    billReminderOverdueFiredKeys: state.billReminderOverdueFiredKeys,
    rules: state.rules,
    // Persisted payload always carries both fields (like goals/accounts);
    // the differ-from-defaults trimming applies only to backup payloads.
    homeSectionOrder: state.homeSectionOrder,
    homeHiddenSections: state.homeHiddenSections,
    numberFormat: state.numberFormat,
    dateFormat: state.dateFormat,
  };
}

function persistSettings(state: PersistState): Promise<void> {
  if (!state.settingsHydrated) return Promise.resolve();
  syncNativeRules(state);
  const payload = buildSettingsPayload(state);
  persistQueue = persistQueue
    .catch(() => {})
    .then(async () => {
      try {
        await AsyncStorage.setItem(SETTINGS_STORAGE_KEY, JSON.stringify(payload));
      } catch {
        // Ignore storage write errors so UI never blocks
      }
    });
  return persistQueue;
}

/**
 * Checked settings write for flows that commit the native ledger first
 * (merge and its undo): the returned promise rejects when the storage
 * write fails, so success is never reported against stale on-disk
 * account metadata. The shared queue itself stays failure-proof for
 * later writes. Callers retry once and, if it still fails, keep the
 * JS state matching the committed ledger — the next successful persist
 * (any later settings write) rewrites the full payload from that state
 * and reconciles disk, instead of rolling JS back over a committed
 * ledger.
 */
function persistSettingsChecked(state: PersistState): Promise<void> {
  if (!state.settingsHydrated) return Promise.resolve();
  syncNativeRules(state);
  const payload = buildSettingsPayload(state);
  const write = persistQueue
    .catch(() => {})
    .then(async () => {
      await AsyncStorage.setItem(SETTINGS_STORAGE_KEY, JSON.stringify(payload));
    });
  persistQueue = write.catch(() => {});
  return write;
}

async function savePendingMergeSettings(accounts: readonly AccountRow[]): Promise<void> {
  const pending = { accounts: [...accounts] };
  pendingMergeSettingsMemory = pending;
  try {
    await AsyncStorage.setItem(PENDING_MERGE_SETTINGS_KEY, JSON.stringify(pending));
  } catch {
    // Keep in-memory retry; a failing pending key must not roll back a committed ledger.
  }
}

async function clearPendingMergeSettings(): Promise<void> {
  pendingMergeSettingsMemory = null;
  try {
    await AsyncStorage.removeItem(PENDING_MERGE_SETTINGS_KEY);
  } catch {
    // A stale pending key retries an already-applied accounts patch; harmless.
  }
}

async function readPendingMergeSettings(): Promise<{ accounts: AccountRow[] } | null> {
  if (pendingMergeSettingsMemory) return pendingMergeSettingsMemory;
  try {
    const raw = await AsyncStorage.getItem(PENDING_MERGE_SETTINGS_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as { accounts?: unknown };
    if (!parsed || typeof parsed !== 'object') return null;
    return { accounts: sanitizeAccounts(parsed.accounts ?? []) };
  } catch {
    return pendingMergeSettingsMemory;
  }
}

/** Retry only the pending `accounts` field; preserve every other persisted setting. */
async function retryPendingMergeSettingsOnly(): Promise<boolean> {
  const pending = await readPendingMergeSettings();
  if (!pending) return false;

  let current: Record<string, unknown> = {};
  const rawCurrent = await AsyncStorage.getItem(SETTINGS_STORAGE_KEY);
  if (rawCurrent) {
    const parsed = JSON.parse(rawCurrent) as unknown;
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      throw new Error('Persisted settings are invalid; cannot retry merge settings');
    }
    current = parsed as Record<string, unknown>;
  }
  const next = { ...current, accounts: pending.accounts };
  const write = persistQueue
    .catch(() => {})
    .then(async () => {
      await AsyncStorage.setItem(SETTINGS_STORAGE_KEY, JSON.stringify(next));
    });
  persistQueue = write.catch(() => {});
  await write;
  await clearPendingMergeSettings();
  return true;
}

function isNullableString(val: unknown): val is string | null {
  return val === null || typeof val === 'string';
}

function isValidTransaction(item: unknown): item is KharchaTransaction {
  if (!item || typeof item !== 'object') return false;
  const tx = item as Record<string, unknown>;
  return (
    typeof tx.id === 'number' &&
    Number.isSafeInteger(tx.id) &&
    typeof tx.amountPaise === 'number' &&
    Number.isSafeInteger(tx.amountPaise) &&
    tx.amountPaise >= 0 &&
    // Blank merchant/category would make the native restore writer reject
    // the whole batch; skip such rows here instead (see restoreFromJson).
    typeof tx.merchant === 'string' &&
    tx.merchant.trim().length > 0 &&
    typeof tx.category === 'string' &&
    tx.category.trim().length > 0 &&
    typeof tx.isIncome === 'boolean' &&
    isNullableString(tx.upiRef) &&
    (tx.balancePaise === null || (typeof tx.balancePaise === 'number' && Number.isSafeInteger(tx.balancePaise))) &&
    isNullableString(tx.accountMask) &&
    isNullableString(tx.bankName) &&
    typeof tx.needsReview === 'boolean' &&
    isNullableString(tx.paymentMethod) &&
    isNullableString(tx.note) &&
    typeof tx.sender === 'string' &&
    typeof tx.timestampMs === 'number' &&
    Number.isFinite(tx.timestampMs) &&
    typeof tx.contentHash === 'string' &&
    typeof tx.isDeleted === 'boolean'
  );
}

const DAY_MS = 86_400_000;
const now = Date.now();

const SEED_TRANSACTIONS: KharchaTransaction[] = [
  { id: 1, amountPaise: 34000, merchant: 'Zomato', category: 'Food', isIncome: false, upiRef: '623829102812', balancePaise: 1240000, accountMask: '1234', bankName: 'HDFC', needsReview: false, paymentMethod: 'UPI', note: 'lunch #office', sender: 'AD-HDFCBK-S', timestampMs: now - 3_600_000, contentHash: '1', isDeleted: false },
  { id: 2, amountPaise: 68500, merchant: 'Swiggy Instamart', category: 'Groceries', isIncome: false, upiRef: '529018471234', balancePaise: 4821000, accountMask: '1092', bankName: 'ICICI', needsReview: false, paymentMethod: 'RUPAY_CC', note: '#home', sender: 'VM-ICICIB-T', timestampMs: now - 14_400_000, contentHash: '2', isDeleted: false },
  { id: 3, amountPaise: 12000, merchant: 'Mother Dairy', category: 'Groceries', isIncome: false, upiRef: null, balancePaise: 88000, accountMask: null, bankName: 'UPI Lite', needsReview: false, paymentMethod: 'UPI_LITE', note: null, sender: 'COM.PHONEPE.APP', timestampMs: now - 25_000_000, contentHash: '3', isDeleted: false },
  { id: 4, amountPaise: 64900, merchant: 'Netflix', category: 'Subscriptions', isIncome: false, upiRef: '449012349876', balancePaise: null, accountMask: '1234', bankName: 'HDFC', needsReview: false, paymentMethod: 'UPI', note: 'AutoPay', sender: 'AD-HDFCBK-S', timestampMs: now - 2 * DAY_MS, contentHash: '4', isDeleted: false },
  { id: 5, amountPaise: 42000, merchant: 'Uber', category: 'Travel', isIncome: false, upiRef: null, balancePaise: null, accountMask: '9912', bankName: 'Axis', needsReview: true, paymentMethod: 'RUPAY_CC', note: null, sender: 'AX-AXISBK-S', timestampMs: now - 3 * DAY_MS, contentHash: '5', isDeleted: false },
  { id: 6, amountPaise: 4505000, merchant: 'Acme Corp', category: 'Income', isIncome: true, upiRef: '998811223344', balancePaise: null, accountMask: '1234', bankName: 'HDFC', needsReview: false, paymentMethod: 'UPI', note: 'Salary', sender: 'AD-HDFCBK-S', timestampMs: now - 4 * DAY_MS, contentHash: '6', isDeleted: false },
  { id: 7, amountPaise: 64900, merchant: 'Netflix', category: 'Subscriptions', isIncome: false, upiRef: '449012340001', balancePaise: null, accountMask: '1234', bankName: 'HDFC', needsReview: false, paymentMethod: 'UPI', note: 'AutoPay', sender: 'AD-HDFCBK-S', timestampMs: now - 32 * DAY_MS, contentHash: '7', isDeleted: false },
];

interface KharchaState {
  /** Resolved light/dark actually rendered; existing Palette[themeMode] sites read this. */
  themeMode: ResolvedThemeMode;
  /** User preference incl. 'system'; persisted and backed up as themeMode. */
  themePreference: ThemeMode;
  stealth: boolean;
  onboardingDismissed: boolean;
  hapticsEnabled: boolean;
  biometricEnabled: boolean;
  profileName: string;
  lockTimeoutMs: number;
  lastSmsSyncMs: number | null;
  lastBackupAtMs: number | null;
  /** Scheduled-backup interval in whole hours (0=off, default). Device-local. */
  backupIntervalHours: number;
  /**
   * In-memory mirror of the native `backup_due` flag OR the JS computed
   * due (interval elapsed since lastBackupAtMs). Not persisted: settings
   * hydration, the AppState 'active' refresh registered at module init,
   * and explicit checkBackupDue calls recompute it, so a stale persisted
   * true can never nag.
   * The passphrase is never persisted, so headless encryption is impossible;
   * due surfaces here for the existing manual export flow to complete.
   */
  backupDue: boolean;
  monthlyLimitPaise: number;
  categoryLimitsPaise: Record<string, number>;
  userEditedIds: number[];
  merchantCategories: MerchantCategoryMap;
  merchantAliases: MerchantAliasMap;
  categories: CategoryEntry[];
  trackedBills: TrackedBill[];
  goals: Goal[];
  challenges: Challenge[];
  budgets: BudgetRow[];
  accounts: AccountRow[];
  homeBannerDismissedForPeriod: string;
  consciencePrefs: ConsciencePrefs;
  /** Severity-versioned dismissal keys -> dismissedAtMs (see insightDismissalKey). */
  insightDismissals: Record<string, number>;
  /** True correction events (approve-as-is / fix / edit-never-flagged), persisted. */
  correctionEventCounters: CorrectionEventCounters;
  /** Bill/card reminder opt-in (T-D2). Device-local; false until the user taps Reminders and grants POST_NOTIFICATIONS. */
  billRemindersOptIn: boolean;
  /** `${billKey}|${dueDateKey}` keys whose overdue reminder was already scheduled (once-ever). */
  billReminderOverdueFiredKeys: string[];
  rules: StoredRule[];
  /** Edit-home layout: sanitized ordered section ids (hero pinned first). */
  homeSectionOrder: HomeSectionId[];
  /** Edit-home layout: sanitized hidden ids (locked hero/recent never present). */
  homeHiddenSections: HomeSectionId[];
  /** Rupee grouping for every formatPaise call ('in' lakh/crore default). */
  numberFormat: NumberGrouping;
  /** Numeric date order for formatDateDefault sites ('DMY' default). */
  dateFormat: DateFormatPref;
  balanceDiscrepancies: BalanceDiscrepancy[];
  transactions: StoreTransaction[];
  /** Native card bills (DB v7, parsed fields only); hydrated read-only, never booked as txs. */
  cardBills: CardBill[];
  recurring: RecurringSubscription[];
  hydrated: boolean;
  settingsHydrated: boolean;
  deletedStack: StoreTransaction[];
  lastDeleted: StoreTransaction | null;
  /** Session-only single-level merge undo; see LastMergeUndo. Never persisted. */
  lastMergeUndo: LastMergeUndo | null;
  /** Session-only single-level rule-apply undo; see LastRuleApplyUndo. Never persisted. */
  lastRuleApplyUndo: LastRuleApplyUndo | null;
  errorMsg: string | null;
  toggleTheme: () => void;
  setThemeMode: (mode: ThemeMode) => void;
  toggleStealth: () => void;
  setOnboardingDismissed: (v: boolean) => void;
  toggleHaptics: () => void;
  setBiometricEnabled: (v: boolean) => void;
  setProfileName: (name: string) => void;
  dismissHomeBanner: (periodKey: string) => void;
  setLockTimeoutMs: (ms: number) => void;
  setBackupIntervalHours: (hours: number) => void;
  checkBackupDue: () => void;
  setNumberFormat: (grouping: NumberGrouping) => void;
  setDateFormat: (pref: DateFormatPref) => void;
  setConsciencePref: (key: keyof ConsciencePrefs, value: boolean) => void;
  dismissInsight: (key: string) => void;
  setBillRemindersOptIn: (value: boolean) => void;
  markBillReminderOverdueFired: (keys: readonly string[]) => void;
  setHomeSectionOrder: (ids: string[]) => void;
  moveHomeSection: (id: string, dir: -1 | 1) => void;
  toggleHomeSectionHidden: (id: string) => void;
  setMonthlyLimit: (paise: number) => void;
  setCategoryLimit: (category: string, limitPaise: number | null) => boolean;
  addCustomCategory: (name: string, parentId?: string | null) => string | null;
  renameCustomCategory: (id: string, newNameRaw: string) => Promise<boolean>;
  setCategoryParent: (id: string, parentId: string | null) => boolean;
  setCategoryHidden: (id: string, hidden: boolean) => void;
  forgetMerchantCategory: (key: string) => void;
  resolveMerchantAlias: (rawMerchant: string) => string | null;
  addTrackedBill: (input: {
    merchant: string;
    amountPaise: number;
    cadence: TrackedBill['cadence'];
    nextDueMs: number;
    totalPayments?: number | null;
    fundingAccountKey?: string | null;
    note?: string | null;
  }) => string;
  updateTrackedBill: (
    id: string,
    patch: Partial<Pick<TrackedBill, 'merchant' | 'amountPaise' | 'cadence' | 'nextDueMs' | 'totalPayments' | 'active' | 'note' | 'fundingAccountKey'>>,
  ) => void;
  deleteTrackedBill: (id: string) => void;
  markBillPaid: (id: string, paidMs: number) => void;
  skipBillOccurrence: (id: string) => void;
  addGoal: (input: { name: string; targetPaise: number; targetDateMs: number | null }) => string;
  updateGoal: (
    id: string,
    patch: { name?: string; targetPaise?: number; targetDateMs?: number | null; active?: boolean },
  ) => void;
  deleteGoal: (id: string) => void;
  linkTxToGoal: (goalId: string, txId: string | number) => void;
  unlinkTxFromGoal: (goalId: string, txId: string | number) => void;
  addChallenge: (input: {
    name: string;
    dailyLimitPaise: number;
    graceDaysAllowed: number;
    startMs: number;
    endMs: number;
  }) => string;
  updateChallenge: (
    id: string,
    patch: {
      name?: string;
      dailyLimitPaise?: number;
      graceDaysAllowed?: number;
      startMs?: number;
      endMs?: number;
      active?: boolean;
    },
  ) => void;
  deleteChallenge: (id: string) => void;
  addRule: (input: Omit<SmartRule, 'id' | 'createdAtMs'> & { id?: string }) => string;
  updateRule: (id: string, patch: Partial<SmartRule>) => boolean;
  deleteRule: (id: string) => boolean;
  toggleRule: (id: string, enabled: boolean) => boolean;
  duplicateRule: (id: string) => string;
  bumpRuleUsage: (id: string) => void;
  importRules: (rules: SmartRule[]) => { added: number; skipped: number };
  upsertBudget: (input: {
    category: string;
    kind: BudgetKind;
    basePaise: number;
    rolloverEnabled: boolean;
    cycleStartDay: number;
  }) => string;
  updateBudgetRow: (
    id: string,
    patch: Partial<Pick<BudgetRow, 'category' | 'kind' | 'basePaise' | 'rolloverEnabled' | 'cycleStartDay' | 'active'>>,
  ) => void;
  deleteBudgetRow: (id: string) => void;
  upsertAccountRow: (input: {
    key: string;
    type?: AccountType;
    creditLimitPaise?: number | null;
    statementDay?: number | null;
    active?: boolean;
  }) => void;
  removeAccountRow: (key: string) => void;
  ensureAccountsBackfilled: () => void;
  planMergeAccounts: (
    fromKey: string,
    to: AccountMergeTarget,
  ) => { affectedCount: number; targetKey: string | null } | null;
  mergeAccounts: (fromKey: string, to: AccountMergeTarget) => Promise<{ changedCount: number }>;
  /** Retry a persistently failed merge settings commit without repeating the ledger merge. */
  retryPendingMergeSettings: () => Promise<boolean>;
  undoLastMerge: () => Promise<boolean>;
  applyRulesToAll: () => Promise<{ changedCount: number; blockedCount: number }>;
  undoRuleApply: () => Promise<boolean>;
  hydrate: (opts?: { forceRerun?: boolean }) => Promise<boolean>;
  hydrateSettings: () => Promise<void>;
  refreshCardBills: () => Promise<void>;
  addManual: (amountPaise: number, merchant: string, category: string, note?: string, opts?: { isIncome?: boolean }) => Promise<void>;
  addManualBatch: (items: ManualTransactionInput[]) => Promise<void>;
  updateTx: (id: number, merchant: string, category: string, note: string | null, opts?: { isIncome?: boolean; amountPaise?: number }) => Promise<void>;
  softDeleteTx: (id: number) => Promise<void>;
  undoDelete: () => Promise<void>;
  clearLastDeleted: () => void;
  clearError: () => void;
  drainSms: () => Promise<{ saved: number; refreshed: boolean; ran: boolean }>;
  exportJsonBackup: () => string;
  markBackupExported: () => void;
  restoreFromJson: (raw: string) => Promise<number>;
  wipeAllData: () => Promise<void>;
}

const initialThemeMode: ResolvedThemeMode =
  Appearance.getColorScheme() === 'light' ? 'light' : 'dark';

export const useKharchaStore = create<KharchaState>((set, get) => ({
  themeMode: initialThemeMode,
  themePreference: initialThemeMode,
  stealth: false,
  onboardingDismissed: false,
  hapticsEnabled: true,
  biometricEnabled: false,
  profileName: '',
  lockTimeoutMs: 0,
  lastSmsSyncMs: null,
  lastBackupAtMs: null,
  backupIntervalHours: 0,
  backupDue: false,
  monthlyLimitPaise: 3_000_000,
  categoryLimitsPaise: {},
  userEditedIds: [],
  merchantCategories: {},
  merchantAliases: {},
  categories: BUILTIN_CATEGORIES,
  trackedBills: [],
  goals: [],
  challenges: [],
  budgets: [],
  accounts: [],
  homeBannerDismissedForPeriod: '',
  // Fresh copies, never the shared DEFAULT_CONSCIENCE_PREFS reference.
  consciencePrefs: { ...DEFAULT_CONSCIENCE_PREFS },
  insightDismissals: {},
  correctionEventCounters: { ...DEFAULT_CORRECTION_EVENT_COUNTERS },
  billRemindersOptIn: false,
  billReminderOverdueFiredKeys: [],
  rules: [],
  // Fresh copies of the canonical defaults, never the shared constants.
  homeSectionOrder: [...HOME_SECTION_IDS],
  homeHiddenSections: [],
  numberFormat: 'in',
  dateFormat: 'DMY',
  balanceDiscrepancies: [],
  transactions: KharchaEngine.isNativeAvailable() ? [] : SEED_TRANSACTIONS,
  cardBills: [],
  recurring: KharchaEngine.isNativeAvailable()
    ? []
    : [
        { merchant: 'Netflix', amountPaise: 64900, cadence: 'Monthly', occurrences: 2, lastTimestampMs: now - 2 * DAY_MS, nextExpectedMs: now + 28 * DAY_MS },
      ],
  hydrated: false,
  settingsHydrated: false,
  deletedStack: [],
  lastDeleted: null,
  lastMergeUndo: null,
  lastRuleApplyUndo: null,
  errorMsg: null,

  toggleTheme: () => {
    markSettingDirty('themeMode', get().settingsHydrated);
    set((s) => {
      const next: ResolvedThemeMode = s.themeMode === 'dark' ? 'light' : 'dark';
      return { themeMode: next, themePreference: next };
    });
    persistSettings(get());
  },
  setThemeMode: (mode) => {
    const preference = sanitizeThemeMode(mode) ?? get().themePreference;
    markSettingDirty('themeMode', get().settingsHydrated);
    set({
      themePreference: preference,
      themeMode: resolveThemeMode(preference, Appearance.getColorScheme()),
    });
    persistSettings(get());
  },
  toggleStealth: () => {
    markSettingDirty('stealth', get().settingsHydrated);
    set((s) => ({ stealth: !s.stealth }));
    persistSettings(get());
  },
  setOnboardingDismissed: (v) => {
    markSettingDirty('onboardingDismissed', get().settingsHydrated);
    set({ onboardingDismissed: v });
    persistSettings(get());
  },
  toggleHaptics: () => {
    markSettingDirty('hapticsEnabled', get().settingsHydrated);
    set((s) => ({ hapticsEnabled: !s.hapticsEnabled }));
    persistSettings(get());
  },
  setBiometricEnabled: (v) => {
    markSettingDirty('biometricEnabled', get().settingsHydrated);
    set({ biometricEnabled: v });
    persistSettings(get());
  },
  setProfileName: (name) => {
    markSettingDirty('profileName', get().settingsHydrated);
    set({ profileName: sanitizeProfileName(name) ?? '' });
    persistSettings(get());
  },
  dismissHomeBanner: (periodKey) => {
    const clean = sanitizeHomeBannerDismissedForPeriod(periodKey);
    if (!clean) return;
    markSettingDirty('homeBannerDismissedForPeriod', get().settingsHydrated);
    set({ homeBannerDismissedForPeriod: clean });
    persistSettings(get());
  },
  // Edit-home actions: every write re-sanitises through sanitizeHomeLayout
  // (the persist/backup boundary), so unknown ids drop, missing ids append
  // canonically, hero stays pinned first, and locked sections (hero +
  // recent) can never enter the hidden set — even if a caller bypasses the
  // sheet UI. No-ops (unknown/locked hero move/already-equal) persist nothing.
  setHomeSectionOrder: (ids) => {
    const clean = sanitizeHomeLayout(ids, get().homeHiddenSections);
    if (homeSectionIdsEqual(clean.order, get().homeSectionOrder)) return;
    markSettingDirty('homeSectionOrder', get().settingsHydrated);
    set({ homeSectionOrder: clean.order });
    persistSettings(get());
  },
  moveHomeSection: (id, dir) => {
    if (dir !== -1 && dir !== 1) return;
    // Hero is pinned at index 0: moving it is a no-op in either direction,
    // and no other section may cross it (target index 0 is unreachable).
    if (id === HOME_SECTION_IDS[0]) return;
    const current = sanitizeHomeLayout(get().homeSectionOrder, get().homeHiddenSections).order;
    const idx = (current as string[]).indexOf(id);
    if (idx < 0) return;
    const target = idx + dir;
    if (target < 1 || target >= current.length) return;
    const next = [...current];
    [next[idx], next[target]] = [next[target], next[idx]];
    const clean = sanitizeHomeLayout(next, get().homeHiddenSections);
    if (homeSectionIdsEqual(clean.order, get().homeSectionOrder)) return;
    markSettingDirty('homeSectionOrder', get().settingsHydrated);
    set({ homeSectionOrder: clean.order });
    persistSettings(get());
  },
  toggleHomeSectionHidden: (id) => {
    if (!(HOME_SECTION_IDS as readonly string[]).includes(id)) return;
    // Locked sections fail closed at the ACTION layer too (not just the
    // sanitizer): hero + recent always stay shown.
    if ((HOME_LOCKED_SECTION_IDS as readonly string[]).includes(id)) return;
    const currentHidden = get().homeHiddenSections;
    const nextHidden = (currentHidden as string[]).includes(id)
      ? currentHidden.filter((s) => s !== id)
      : [...currentHidden, id as HomeSectionId];
    const clean = sanitizeHomeLayout(get().homeSectionOrder, nextHidden);
    if (homeSectionIdsEqual(clean.hidden, get().homeHiddenSections)) return;
    markSettingDirty('homeHiddenSections', get().settingsHydrated);
    set({ homeHiddenSections: clean.hidden });
    persistSettings(get());
  },
  setLockTimeoutMs: (ms) => {
    markSettingDirty('lockTimeoutMs', get().settingsHydrated);
    set({ lockTimeoutMs: sanitizeLockTimeoutMs(ms) ?? 0 });
    persistSettings(get());
  },
  // Scheduled backup (due-flag design): the native worker only stamps
  // `backup_due`; the actual plain/encrypted export stays the existing
  // manual flow (passphrase never persisted — see checkBackupDue). Invalid
  // input keeps the current schedule; 0 cancels natively and clears due.
  setBackupIntervalHours: (hours) => {
    const clean = sanitizeBackupIntervalHours(hours) ?? get().backupIntervalHours;
    if (clean === get().backupIntervalHours) return;
    markSettingDirty('backupIntervalHours', get().settingsHydrated);
    set({ backupIntervalHours: clean, backupDue: clean === 0 ? false : get().backupDue });
    persistSettings(get());
    try {
      KharchaEngine.setBackupSchedule(clean);
    } catch {
      // Best-effort: the JS computed due still works if native is unavailable.
    }
    if (clean > 0) get().checkBackupDue();
  },
  // Due-check on settings hydration and on AppState 'active' (see the
  // module-init listener below): native stamped flag OR the computed
  // interval since the last successful export. Sync (native getter is sync);
  // a native read failure degrades to the computed due only.
  checkBackupDue: () => {
    const s = get();
    if (s.backupIntervalHours <= 0) {
      if (s.backupDue) set({ backupDue: false });
      return;
    }
    let nativeDue = false;
    try {
      nativeDue = KharchaEngine.getBackupDue();
    } catch {
      nativeDue = false;
    }
    const due = nativeDue || isScheduledBackupDue(s.lastBackupAtMs, s.backupIntervalHours);
    if (due !== s.backupDue) set({ backupDue: due });
  },
  // Number grouping is applied GLOBALLY through the money module config:
  // the setter flips preference, module config and persistence together, so
  // every formatPaise call site re-renders in the new grouping next render
  // with zero call-site churn. Unknown runtime values keep the current pref.
  setNumberFormat: (grouping) => {
    const clean = sanitizeNumberFormat(grouping) ?? get().numberFormat;
    if (clean === get().numberFormat) return;
    markSettingDirty('numberFormat', get().settingsHydrated);
    set({ numberFormat: clean });
    setNumberGroupingConfig(clean);
    persistSettings(get());
  },
  setDateFormat: (pref) => {
    const clean = sanitizeDateFormat(pref) ?? get().dateFormat;
    if (clean === get().dateFormat) return;
    markSettingDirty('dateFormat', get().settingsHydrated);
    set({ dateFormat: clean });
    persistSettings(get());
  },
  setConsciencePref: (key, value) => {
    if (key !== 'burst' && key !== 'lateNight' && key !== 'weeklySpike') return;
    if (typeof value !== 'boolean') return;
    if (get().consciencePrefs[key] === value) return;
    markSettingDirty('consciencePrefs', get().settingsHydrated);
    set({
      consciencePrefs: sanitizeConsciencePrefs({ ...get().consciencePrefs, [key]: value }),
    });
    persistSettings(get());
  },
  // Stamps `key` (build it with insightDismissalKey in storeHelpers so the
  // severity bucket is part of the key) at Date.now(), re-sanitised through
  // the boundary sanitizer so the 200-entry newest-kept cap always holds.
  // Invalid keys are a no-op (nothing marked, nothing persisted). There is
  // deliberately no clearInsightDismissals action in this slice: the
  // settings-reset path is wipeAllData, which resets the map to {}.
  dismissInsight: (key) => {
    if (typeof key !== 'string') return;
    const clean = sanitizeInsightDismissals({ ...get().insightDismissals, [key]: Date.now() });
    if (!Object.prototype.hasOwnProperty.call(clean, key)) return;
    markSettingDirty('insightDismissals', get().settingsHydrated);
    set({ insightDismissals: clean });
    persistSettings(get());
  },
  // Bill-reminder opt-in (T-D2): the Insights Reminders row flips this ONLY
  // after the OS permission request resolves (granted -> true; denied or
  // toggled off -> false). The flag alone never prompts.
  setBillRemindersOptIn: (value) => {
    if (typeof value !== 'boolean') return;
    if (get().billRemindersOptIn === value) return;
    markSettingDirty('billRemindersOptIn', get().settingsHydrated);
    set({ billRemindersOptIn: value });
    persistSettings(get());
  },
  // Persists overdue keys the notification adapter actually scheduled, so
  // an overdue bill reminds once ever instead of once per sync. No-op when
  // the merged set is unchanged (nothing marked, nothing persisted).
  markBillReminderOverdueFired: (keys) => {
    const prev = get().billReminderOverdueFiredKeys;
    const clean = withBillReminderOverdueFiredKeys(prev, keys);
    if (clean.length === prev.length && clean.every((k, i) => k === prev[i])) return;
    markSettingDirty('billReminderOverdueFiredKeys', get().settingsHydrated);
    set({ billReminderOverdueFiredKeys: clean });
    persistSettings(get());
  },
  setMonthlyLimit: (paise) => {
    markSettingDirty('monthlyLimitPaise', get().settingsHydrated);
    set({ monthlyLimitPaise: Math.max(10_000, Math.round(paise)) });
    persistSettings(get());
  },
  setCategoryLimit: (category, limitPaise) => {
    const current = get();
    const roundedRaw =
      typeof limitPaise === 'number' && Number.isFinite(limitPaise) && limitPaise > 0
        ? Math.round(limitPaise)
        : null;
    const rounded = roundedRaw !== null && roundedRaw > 0 ? roundedRaw : null;
    // Reverse write-through: once budget rows exist they are truth, so the
    // legacy limit editor edits the category's row (converting it to an
    // active LIMIT, preserving rollover/cycle) instead of forking a
    // legacy-only value the budgets surfaces could never see. With no rows
    // yet the legacy map is the only spelling and reads synthesise from it.
    if (current.budgets.length > 0) {
      const existing = current.budgets.find((b) => b.category === category);
      if (rounded === null) {
        // Clearing removes the row with its legacy key: "no limit for this
        // category" in both spellings, never a resurrected ghost row.
        if (existing) {
          const nextLimits = { ...current.categoryLimitsPaise };
          delete nextLimits[category];
          markSettingDirty('categoryLimitsPaise', current.settingsHydrated);
          markSettingDirty('budgets', current.settingsHydrated);
          set({
            budgets: current.budgets.filter((b) => b.id !== existing.id),
            categoryLimitsPaise: nextLimits,
          });
          persistSettings(get());
          return true;
        }
      } else {
        const nowMs = Date.now();
        const candidate: BudgetRow = existing
          ? { ...existing, kind: 'LIMIT', basePaise: rounded, active: true }
          : {
              id: nextBudgetId(current.budgets, nowMs),
              category,
              kind: 'LIMIT',
              basePaise: rounded,
              rolloverEnabled: false,
              cycleStartDay: 1,
              createdAtMs: nowMs,
              active: true,
            };
        const [clean] = sanitizeBudgets([candidate]);
        if (clean && (existing || current.budgets.length < 60)) {
          markSettingDirty('categoryLimitsPaise', current.settingsHydrated);
          markSettingDirty('budgets', current.settingsHydrated);
          set({
            budgets: existing
              ? current.budgets.map((b) => (b.id === existing.id ? clean : b))
              : [...current.budgets, clean],
            categoryLimitsPaise: applyBudgetWriteThrough(current.categoryLimitsPaise, existing ?? null, clean),
          });
          persistSettings(get());
          return true;
        }
        // Capacity/validity edge: budget rows are truth once any exist, so a
        // legacy-only write would be invisible to every budget surface.
        // Report failure (and change nothing) instead; edits to an EXISTING
        // row above still succeed at capacity. Callers keep the editor open.
        set({
          errorMsg: !clean
            ? 'Invalid budget limit — check the amount and category'
            : 'Budget limit reached — remove a budget first',
        });
        return false;
      }
      // Clearing a category with no budget row: fall through to the
      // legacy-key delete below.
    }
    markSettingDirty('categoryLimitsPaise', get().settingsHydrated);
    const next = { ...get().categoryLimitsPaise };
    if (rounded === null) {
      delete next[category];
    } else {
      next[category] = rounded;
    }
    set({ categoryLimitsPaise: next });
    persistSettings(get());
    return true;
  },
  addCustomCategory: (name, parentId) => {
    const trimmed = name.trim();
    if (!trimmed) return null;
    const current = get().categories;
    const next = ensureCustomCategory(current, name);
    if (next === current) {
      return current.find((e) => e.name.trim().toLowerCase() === trimmed.toLowerCase())?.id ?? null;
    }
    // Hydration keeps only 200 custom entries (sanitizeCustomCategories);
    // creating a 201st would vanish on restart while reporting success.
    if (current.filter((e) => !e.system).length >= 200) return null;
    // Optional parent (edit-sheet create path only): validated against the
    // pre-create registry. A dangling id or the 'Other' builtin is dropped
    // to null (tolerant boundary) rather than failing the whole create;
    // cycles are impossible for a brand-new entry (no descendants yet).
    let cleanParentId: string | null = null;
    if (typeof parentId === 'string' && parentId.trim()) {
      const parent = current.find((e) => e.id === parentId.trim());
      if (parent && parent.name.trim() !== 'Other') cleanParentId = parent.id;
    }
    const newEntryId = next[next.length - 1]?.id ?? null;
    const finalNext =
      cleanParentId !== null && newEntryId !== null
        ? next.map((e) => (e.id === newEntryId ? { ...e, parentId: cleanParentId } : e))
        : next;
    markSettingDirty('customCategories', get().settingsHydrated);
    set({ categories: finalNext });
    persistSettings(get());
    return newEntryId;
  },
  // Rename-by-id as ONE atomic store transaction (mirrors mergeAccounts):
  // the registry row, every live + soft-deleted tx.category string, the
  // categoryLimitsPaise key, budget rows and learned-merchant values are
  // rewritten together in one set, committed by updating only the affected
  // rows by id (never a ledger-wide replace, which could erase a row a
  // concurrent capture committed after the JS projection was read). On
  // throw every slice rolls back to
  // its exact pre-image ref and the error rethrows — after a successful
  // commit the old name exists nowhere. Ids are stable, so hidden flags
  // and parentId links are untouched. Builtins are never renameable and
  // renaming onto any other registry entry's name (case-insensitive) is
  // rejected, including hidden entries. For orphaned data under the new
  // name, limits keep the existing newName value and drop the old (never
  // summed); budgets keep the existing newName row and drop the old row.
  renameCustomCategory: async (id, newNameRaw) => {
    const state = get();
    const entry = state.categories.find((e) => e.id === id);
    if (!entry || entry.system) return false;
    const oldName = entry.name;
    const newName = normalizeCategoryRename(newNameRaw);
    if (!newName || newName === oldName) return false;
    const newLower = newName.toLowerCase();
    const collision = state.categories.some(
      (e) => e.id !== id && e.name.trim().toLowerCase() === newLower,
    );
    if (collision) return false;

    const prevCategories = state.categories;
    const prevTransactions = state.transactions;
    const prevDeleted = state.deletedStack;
    const prevLastDeleted = state.lastDeleted;
    const prevLimits = state.categoryLimitsPaise;
    const prevBudgets = state.budgets;
    const prevMerchantCategories = state.merchantCategories;
    const prevRules = state.rules;

    // updateTransaction clears needs_review natively; align the JS rows so
    // the renamed (now categorised) rows do not diverge on reload.
    const renameTxCategory = (tx: StoreTransaction): StoreTransaction =>
      tx.category === oldName ? { ...tx, category: newName, needsReview: false } : tx;
    const nextTransactions = prevTransactions.map(renameTxCategory);
    const nextDeleted = prevDeleted.map(renameTxCategory);
    const nextLastDeleted = prevLastDeleted ? renameTxCategory(prevLastDeleted) : null;

    let nextLimits = prevLimits;
    if (Object.prototype.hasOwnProperty.call(prevLimits, oldName)) {
      nextLimits = { ...prevLimits };
      const oldValue = nextLimits[oldName];
      delete nextLimits[oldName];
      if (!Object.prototype.hasOwnProperty.call(nextLimits, newName)) {
        nextLimits[newName] = oldValue;
      }
      markSettingDirty('categoryLimitsPaise', get().settingsHydrated);
    }

    let nextBudgets = prevBudgets;
    if (prevBudgets.some((b) => b.category === oldName)) {
      const hasNewNameRow = prevBudgets.some((b) => b.category === newName);
      nextBudgets = hasNewNameRow
        ? prevBudgets.filter((b) => b.category !== oldName)
        : prevBudgets.map((b) => (b.category === oldName ? { ...b, category: newName } : b));
      markSettingDirty('budgets', get().settingsHydrated);
    }

    let nextMerchantCategories = prevMerchantCategories;
    if (Object.values(prevMerchantCategories).includes(oldName)) {
      const remapped: MerchantCategoryMap = {};
      for (const [key, value] of Object.entries(prevMerchantCategories)) {
        remapped[key] = value === oldName ? newName : value;
      }
      nextMerchantCategories = remapped;
      markSettingDirty('merchantCategories', get().settingsHydrated);
    }

    // Smart rules referencing the old category by exact string (setCategory
    // actions and category conditions) follow the rename, or the next
    // matching save/capture would resurrect the old name.
    let nextRules = prevRules;
    if (
      prevRules.some(
        (rule) =>
          rule.actions.some((a) => a.type === 'setCategory' && a.value === oldName) ||
          rule.conditions.some((c) => c.field === 'category' && c.value === oldName),
      )
    ) {
      nextRules = prevRules.map((rule) => {
        const actions = rule.actions.map((a) =>
          a.type === 'setCategory' && a.value === oldName ? { ...a, value: newName } : a,
        );
        const conditions = rule.conditions.map((c) =>
          c.field === 'category' && c.value === oldName ? { ...c, value: newName } : c,
        );
        return actions === rule.actions && conditions === rule.conditions
          ? rule
          : { ...rule, actions, conditions };
      });
      markSettingDirty('rules', get().settingsHydrated);
    }

    markSettingDirty('customCategories', get().settingsHydrated);
    set({
      categories: prevCategories.map((e) => (e.id === id ? { ...e, name: newName } : e)),
      transactions: nextTransactions,
      deletedStack: nextDeleted,
      lastDeleted: nextLastDeleted,
      categoryLimitsPaise: nextLimits,
      budgets: nextBudgets,
      merchantCategories: nextMerchantCategories,
      rules: nextRules,
    });
    try {
      // Scoped per-row updates only: unrelated rows (including any capture
      // committed meanwhile) are never rewritten. Soft-deleted affected
      // rows update by id too, so an undo-delete resurfaces the new name.
      const affected = [...prevTransactions, ...prevDeleted].filter((tx) => tx.category === oldName);
      const updated: StoreTransaction[] = [];
      try {
        for (const tx of affected) {
          const preserved = await KharchaEngine.updateTransactionPreservingReview(
            tx.id,
            tx.merchant,
            newName,
            tx.note,
            tx.isIncome,
          );
          if (!preserved) {
            await KharchaEngine.updateTransaction(tx.id, tx.merchant, newName, tx.note, tx.isIncome);
          }
          updated.push(tx);
        }
        // persistSettings also syncs the remapped rules to native — only now,
        // after the rename has committed. Inside this try so a sync throw
        // from persist (e.g. syncNativeRules) also reverts the native rows
        // above instead of leaving them renamed under rolled-back JS state.
        await persistSettings(get());
      } catch (err) {
        // Best-effort native revert of the rows already updated.
        for (const tx of updated) {
          try {
            const preserved = await KharchaEngine.updateTransactionPreservingReview(
              tx.id,
              tx.merchant,
              oldName,
              tx.note,
              tx.isIncome,
            );
            if (!preserved) {
              await KharchaEngine.updateTransaction(tx.id, tx.merchant, oldName, tx.note, tx.isIncome);
            }
          } catch {
            // Swallowed: the JS rollback below + rethrow still surface failure.
          }
        }
        throw err;
      }
    } catch (err) {
      set({
        categories: prevCategories,
        transactions: prevTransactions,
        deletedStack: prevDeleted,
        lastDeleted: prevLastDeleted,
        categoryLimitsPaise: prevLimits,
        budgets: prevBudgets,
        merchantCategories: prevMerchantCategories,
        rules: prevRules,
      });
      throw err;
    }
    return true;
  },
  // Parent link by id (custom children only — builtins are unparentable in
  // v1). The parent must exist (builtin or custom), must not be the child
  // itself, must not be the 'Other' builtin (rollup must never target the
  // uncategorized bucket), and must not close a cycle. No tx rewrite:
  // parentage is a registry-only link; breakdown reads it at query time.
  setCategoryParent: (id, parentId) => {
    const current = get().categories;
    const child = current.find((e) => e.id === id);
    if (!child || child.system) return false;
    if (parentId === null) {
      if (child.parentId === null) return true;
      markSettingDirty('customCategories', get().settingsHydrated);
      set({
        categories: current.map((e) => (e.id === id ? { ...e, parentId: null } : e)),
      });
      persistSettings(get());
      return true;
    }
    if (!parentId || typeof parentId !== 'string') return false;
    const cleanParentId = parentId.trim();
    if (!cleanParentId) return false;
    const parent = current.find((e) => e.id === cleanParentId);
    if (!parent) return false;
    if (parent.id === id) return false;
    if (parent.name.trim() === 'Other') return false;
    if (wouldCreateParentCycle(current, id, parent.id)) return false;
    if (child.parentId === parent.id) return true;
    markSettingDirty('customCategories', get().settingsHydrated);
    set({
      categories: current.map((e) => (e.id === id ? { ...e, parentId: parent.id } : e)),
    });
    persistSettings(get());
    return true;
  },
  setCategoryHidden: (id, hidden) => {
    const target = get().categories.find((e) => e.id === id);
    if (!target || target.hidden === hidden) return;
    markSettingDirty('hiddenCategoryIds', get().settingsHydrated);
    if (!target.system) markSettingDirty('customCategories', get().settingsHydrated);
    set((s) => ({
      categories: s.categories.map((e) => (e.id === id ? { ...e, hidden } : e)),
    }));
    persistSettings(get());
  },
  forgetMerchantCategory: (key) => {
    if (!Object.prototype.hasOwnProperty.call(get().merchantCategories, key)) return;
    markSettingDirty('merchantCategories', get().settingsHydrated);
    set((s) => {
      const next = { ...s.merchantCategories };
      delete next[key];
      return { merchantCategories: next };
    });
    persistSettings(get());
  },
  resolveMerchantAlias: (rawMerchant) => resolveAlias(get().merchantAliases, rawMerchant),

  addTrackedBill: (input) => {
    const current = get().trackedBills;
    if (current.length >= 200) return '';
    const nowMs = Date.now();
    trackedBillIdCounter += 1;
    const seqPart = trackedBillIdCounter.toString(36).padStart(2, '0');
    const randPart = Math.floor(Math.random() * 36 ** 4).toString(36).padStart(4, '0');
    let id = `bill-${nowMs}-${seqPart}${randPart}`;
    let guard = 0;
    while (current.some((b) => b.id === id) && guard < 10) {
      guard += 1;
      id = `bill-${nowMs}-${seqPart}${randPart}-${guard}`;
    }
    const candidate: TrackedBill = {
      id,
      merchant: input.merchant,
      amountPaise: input.amountPaise,
      cadence: input.cadence,
      nextDueMs: input.nextDueMs,
      // Immutable recurrence anchor: the first due date at creation.
      // All create paths (edit sheet, detected bills) go through here.
      anchorMs: input.nextDueMs,
      lastPaidMs: null,
      paymentsMade: 0,
      totalPayments: input.totalPayments ?? null,
      fundingAccountKey: input.fundingAccountKey ?? null,
      active: true,
      note: input.note ?? null,
    };
    const [clean] = sanitizeTrackedBills([candidate]);
    if (!clean) return '';
    markSettingDirty('trackedBills', get().settingsHydrated);
    set({ trackedBills: [...current, clean] });
    persistSettings(get());
    return clean.id;
  },

  updateTrackedBill: (id, patch) => {
    const current = get().trackedBills;
    const existing = current.find((b) => b.id === id);
    if (!existing) return;
    // The anchor is immutable for ordinary edits (the patch type already
    // excludes it; forcing it here also guards runtime callers), BUT an
    // explicit due-date or cadence change re-anchors to the edited
    // schedule — otherwise the saved next due date is not the date the
    // recurrence math generates next. Payment/skip paths never come
    // through here and keep the original anchor. A bill without an
    // anchor migrates in the sanitizer, once.
    const [clean] = sanitizeTrackedBills([
      { ...existing, ...patch, anchorMs: reconciledAnchorMs(existing, patch) },
    ]);
    if (!clean) return;
    markSettingDirty('trackedBills', get().settingsHydrated);
    set({ trackedBills: current.map((b) => (b.id === id ? clean : b)) });
    persistSettings(get());
  },

  deleteTrackedBill: (id) => {
    const current = get().trackedBills;
    if (!current.some((b) => b.id === id)) return;
    markSettingDirty('trackedBills', get().settingsHydrated);
    set({ trackedBills: current.filter((b) => b.id !== id) });
    persistSettings(get());
  },

  markBillPaid: (id, paidMs) => {
    if (!Number.isFinite(paidMs) || paidMs <= 0) return;
    const bill = get().trackedBills.find((b) => b.id === id);
    if (!bill || !bill.active || isBillEnded(bill)) return;
    const paymentsMade = bill.paymentsMade + 1;
    const ended = bill.totalPayments !== null && paymentsMade >= bill.totalPayments;
    const updated: TrackedBill = {
      ...bill,
      paymentsMade,
      lastPaidMs: Math.round(paidMs),
      nextDueMs: nextBillDueAfterPaid(bill, paidMs),
      active: ended ? false : bill.active,
    };
    const [clean] = sanitizeTrackedBills([updated]);
    if (!clean) return;
    markSettingDirty('trackedBills', get().settingsHydrated);
    set((s) => ({ trackedBills: s.trackedBills.map((b) => (b.id === id ? clean : b)) }));
    persistSettings(get());
  },

  skipBillOccurrence: (id) => {
    const bill = get().trackedBills.find((b) => b.id === id);
    if (!bill || !bill.active || isBillEnded(bill)) return;
    const nextDueMs = nextDueAfter(bill, bill.nextDueMs + 1) ?? advanceOneCadenceStep(bill.nextDueMs, bill.cadence);
    const [clean] = sanitizeTrackedBills([{ ...bill, nextDueMs }]);
    if (!clean) return;
    markSettingDirty('trackedBills', get().settingsHydrated);
    set((s) => ({ trackedBills: s.trackedBills.map((b) => (b.id === id ? clean : b)) }));
    persistSettings(get());
  },

  addGoal: (input) => {
    const current = get().goals;
    if (current.length >= 50) return '';
    const nowMs = Date.now();
    goalIdCounter += 1;
    const seqPart = goalIdCounter.toString(36).padStart(2, '0');
    const randPart = Math.floor(Math.random() * 36 ** 4).toString(36).padStart(4, '0');
    let id = `goal-${nowMs}-${seqPart}${randPart}`;
    let guard = 0;
    while (current.some((g) => g.id === id) && guard < 10) {
      guard += 1;
      id = `goal-${nowMs}-${seqPart}${randPart}-${guard}`;
    }
    const candidate: Goal = {
      id,
      name: input.name,
      targetPaise: input.targetPaise,
      targetDateMs: input.targetDateMs,
      createdAtMs: nowMs,
      linkedTxIds: [],
      active: true,
    };
    const [clean] = sanitizeGoals([candidate]);
    if (!clean) return '';
    markSettingDirty('goals', get().settingsHydrated);
    set({ goals: [...current, clean] });
    persistSettings(get());
    return clean.id;
  },

  updateGoal: (id, patch) => {
    const current = get().goals;
    const existing = current.find((g) => g.id === id);
    if (!existing) return;
    const [clean] = sanitizeGoals([{ ...existing, ...patch }]);
    if (!clean) return;
    markSettingDirty('goals', get().settingsHydrated);
    set({ goals: current.map((g) => (g.id === id ? clean : g)) });
    persistSettings(get());
  },

  deleteGoal: (id) => {
    const current = get().goals;
    if (!current.some((g) => g.id === id)) return;
    markSettingDirty('goals', get().settingsHydrated);
    // Removes the goal only; linked transactions are never touched.
    set({ goals: current.filter((g) => g.id !== id) });
    persistSettings(get());
  },

  linkTxToGoal: (goalId, txId) => {
    const cleanTxId = goalTxIdString(txId);
    if (!cleanTxId) return;
    const current = get().goals;
    const target = current.find((g) => g.id === goalId);
    // Inactive (or missing) goals accept no new links: no-op.
    if (!target || !target.active) return;
    const alreadyLinkedHere = target.linkedTxIds.includes(cleanTxId);
    const linkedElsewhere = current.some((g) => g.id !== goalId && g.linkedTxIds.includes(cleanTxId));
    if (alreadyLinkedHere && !linkedElsewhere) return;
    if (!alreadyLinkedHere && target.linkedTxIds.length >= 500) return;
    // Cross-goal cap: one tx funds at most one goal, so strip the tx from
    // every other goal first, then link it here.
    const next = current.map((g) => {
      if (g.id === goalId) {
        return { ...g, linkedTxIds: alreadyLinkedHere ? g.linkedTxIds : [...g.linkedTxIds, cleanTxId] };
      }
      return g.linkedTxIds.includes(cleanTxId)
        ? { ...g, linkedTxIds: g.linkedTxIds.filter((id) => id !== cleanTxId) }
        : g;
    });
    const clean = sanitizeGoals(next);
    markSettingDirty('goals', get().settingsHydrated);
    set({ goals: clean });
    persistSettings(get());
  },

  unlinkTxFromGoal: (goalId, txId) => {
    const cleanTxId = goalTxIdString(txId);
    if (!cleanTxId) return;
    const current = get().goals;
    const target = current.find((g) => g.id === goalId);
    if (!target || !target.linkedTxIds.includes(cleanTxId)) return;
    markSettingDirty('goals', get().settingsHydrated);
    set({
      goals: current.map((g) =>
        g.id === goalId ? { ...g, linkedTxIds: g.linkedTxIds.filter((id) => id !== cleanTxId) } : g,
      ),
    });
    persistSettings(get());
  },

  addChallenge: (input) => {
    const current = get().challenges;
    if (current.length >= 20) return '';
    const nowMs = Date.now();
    challengeIdCounter += 1;
    const seqPart = challengeIdCounter.toString(36).padStart(2, '0');
    const randPart = Math.floor(Math.random() * 36 ** 4).toString(36).padStart(4, '0');
    let id = `challenge-${nowMs}-${seqPart}${randPart}`;
    let guard = 0;
    while (current.some((c) => c.id === id) && guard < 10) {
      guard += 1;
      id = `challenge-${nowMs}-${seqPart}${randPart}-${guard}`;
    }
    const candidate: Challenge = {
      id,
      name: input.name,
      dailyLimitPaise: input.dailyLimitPaise,
      graceDaysAllowed: input.graceDaysAllowed,
      startMs: input.startMs,
      endMs: input.endMs,
      createdAtMs: nowMs,
      active: true,
    };
    const [clean] = sanitizeChallenges([candidate]);
    if (!clean) return '';
    markSettingDirty('challenges', get().settingsHydrated);
    set({ challenges: [...current, clean] });
    persistSettings(get());
    return clean.id;
  },

  updateChallenge: (id, patch) => {
    const current = get().challenges;
    const existing = current.find((c) => c.id === id);
    if (!existing) return;
    const [clean] = sanitizeChallenges([{ ...existing, ...patch }]);
    if (!clean) return;
    markSettingDirty('challenges', get().settingsHydrated);
    set({ challenges: current.map((c) => (c.id === id ? clean : c)) });
    persistSettings(get());
  },

  deleteChallenge: (id) => {
    const current = get().challenges;
    if (!current.some((c) => c.id === id)) return;
    markSettingDirty('challenges', get().settingsHydrated);
    set({ challenges: current.filter((c) => c.id !== id) });
    persistSettings(get());
  },

  // Every rule mutation revalidates through validateRule (the single source
  // shared with sanitizeRules and the editor): nothing enters the slice
  // unvalidated, so the engine can trust state blindly.
  addRule: (input) => {
    const current = get().rules;
    if (current.length >= 100) return '';
    const nowMs = Date.now();
    const candidate: SmartRule = {
      ...input,
      id: input.id === undefined ? nextRuleId(current, nowMs) : input.id,
      createdAtMs: nowMs,
    };
    const res = validateRule(candidate);
    if (!res.ok) return '';
    if (current.some((r) => r.id === res.rule.id)) return '';
    markSettingDirty('rules', get().settingsHydrated);
    set({ rules: [...current, { ...res.rule, usageCount: 0 }] });
    persistSettings(get());
    return res.rule.id;
  },

  updateRule: (id, patch) => {
    const current = get().rules;
    const existing = current.find((r) => r.id === id);
    if (!existing) return false;
    // id/createdAtMs/system are immutable via update (patch values for them
    // are overridden by the existing row) and usageCount is store-managed:
    // stripped before validation so it can never be patched.
    const merged = {
      ...withoutUsageCount(existing),
      ...(patch ?? {}),
      id: existing.id,
      createdAtMs: existing.createdAtMs,
      system: existing.system,
    } as SmartRule & { usageCount?: number };
    const { usageCount, ...candidate } = merged;
    void usageCount;
    const res = validateRule(candidate);
    if (!res.ok) return false;
    markSettingDirty('rules', get().settingsHydrated);
    set({
      rules: current.map((r) => (r.id === id ? { ...res.rule, usageCount: existing.usageCount } : r)),
    });
    persistSettings(get());
    return true;
  },

  deleteRule: (id) => {
    const current = get().rules;
    const existing = current.find((r) => r.id === id);
    if (!existing) return false;
    // System templates are structurally undeletable at the ACTION layer
    // (canDeleteRule), not merely hidden in UI: switch-off only.
    if (!canDeleteRule(existing)) return false;
    markSettingDirty('rules', get().settingsHydrated);
    set({ rules: current.filter((r) => r.id !== id) });
    persistSettings(get());
    return true;
  },

  toggleRule: (id, enabled) => {
    if (typeof enabled !== 'boolean') return false;
    return get().updateRule(id, { enabled });
  },

  duplicateRule: (id) => {
    const current = get().rules;
    const existing = current.find((r) => r.id === id);
    if (!existing || current.length >= 100) return '';
    const nowMs = Date.now();
    // Base truncated to 55 so the ' copy' suffix fits the 60-char name cap.
    const baseName = existing.name.length > 55 ? existing.name.slice(0, 55) : existing.name;
    // Copies are never system (deletable user rules), and validateRule
    // rebuilds conditions/actions fresh, so no nested arrays are shared.
    const candidate: SmartRule = {
      ...withoutUsageCount(existing),
      id: nextRuleId(current, nowMs),
      name: `${baseName} copy`,
      system: false,
      createdAtMs: nowMs,
    };
    const res = validateRule(candidate);
    if (!res.ok) return '';
    markSettingDirty('rules', get().settingsHydrated);
    set({ rules: [...current, { ...res.rule, usageCount: 0 }] });
    persistSettings(get());
    return res.rule.id;
  },

  bumpRuleUsage: (id) => {
    const current = get().rules;
    const existing = current.find((r) => r.id === id);
    if (!existing) return;
    const nextCount = Math.min(Number.MAX_SAFE_INTEGER, existing.usageCount + 1);
    if (nextCount === existing.usageCount) return;
    markSettingDirty('rules', get().settingsHydrated);
    set({ rules: current.map((r) => (r.id === id ? { ...r, usageCount: nextCount } : r)) });
    persistSettings(get());
  },

  // Batch import (H4b): the pure parser already validated and deduped
  // within the file, but this is the store boundary, so every rule is
  // re-validated here before it can enter the slice. Imported rules are
  // never system (an exported system template re-enters as a deletable
  // user rule) and never overwrite an existing id: collisions with the
  // store or with an earlier accepted row in this batch regenerate the
  // id via nextRuleId. The 100-row cap is on the TOTAL slice, matching
  // addRule/duplicateRule. One set + one persist for the whole batch.
  importRules: (rules) => {
    const current = get().rules;
    const nowMs = Date.now();
    const nextRules: StoredRule[] = [...current];
    const seenIds = new Set(current.map((r) => r.id));
    let added = 0;
    let skipped = 0;
    for (const raw of rules) {
      if (nextRules.length >= 100) {
        skipped += 1;
        continue;
      }
      const res = validateRule({ ...raw, system: false });
      if (!res.ok) {
        skipped += 1;
        continue;
      }
      let rule = res.rule;
      if (seenIds.has(rule.id)) {
        const reId = validateRule({ ...rule, id: nextRuleId(nextRules, nowMs) });
        if (!reId.ok) {
          skipped += 1;
          continue;
        }
        rule = reId.rule;
      }
      seenIds.add(rule.id);
      nextRules.push({ ...rule, usageCount: 0 });
      added += 1;
    }
    if (added === 0) return { added: 0, skipped };
    markSettingDirty('rules', get().settingsHydrated);
    set({ rules: nextRules });
    persistSettings(get());
    return { added, skipped };
  },

  upsertBudget: (input) => {
    const state = get();
    // Migration made real on first write: when only legacy limits exist,
    // seed the slice from the synthesised rows (they keep their
    // `legacy-<category>` ids and createdAtMs 0) then apply the upsert, so
    // no legacy budget is lost and an upserted category keeps its identity.
    const seeded =
      state.budgets.length > 0 ? state.budgets : effectiveBudgets([], state.categoryLimitsPaise);
    const category = input.category.trim();
    // One row per category: an existing row for the category is updated in
    // place (id/createdAtMs preserved); kind changes replace, never fork.
    const existing = seeded.find((b) => b.category === category);
    if (!existing && seeded.length >= 60) return '';
    const nowMs = Date.now();
    const candidate: BudgetRow = existing
      ? {
          ...existing,
          kind: input.kind,
          basePaise: input.basePaise,
          rolloverEnabled: input.rolloverEnabled,
          cycleStartDay: input.cycleStartDay,
        }
      : {
          id: nextBudgetId(seeded, nowMs),
          category: input.category,
          kind: input.kind,
          basePaise: input.basePaise,
          rolloverEnabled: input.rolloverEnabled,
          cycleStartDay: input.cycleStartDay,
          createdAtMs: nowMs,
          active: true,
        };
    const [clean] = sanitizeBudgets([candidate]);
    if (!clean) return '';
    markSettingDirty('budgets', state.settingsHydrated);
    markSettingDirty('categoryLimitsPaise', state.settingsHydrated);
    set({
      budgets: existing ? seeded.map((b) => (b.id === existing.id ? clean : b)) : [...seeded, clean],
      // Write-through (direct map manipulation, never via setCategoryLimit,
      // so there is no recursion): active LIMIT rows set the legacy key;
      // anything else clears it only when it still holds the prev base.
      categoryLimitsPaise: applyBudgetWriteThrough(state.categoryLimitsPaise, existing ?? null, clean),
    });
    persistSettings(get());
    return clean.id;
  },

  updateBudgetRow: (id, patch) => {
    const current = get().budgets;
    const existing = current.find((b) => b.id === id);
    if (!existing) return;
    const [clean] = sanitizeBudgets([{ ...existing, ...patch }]);
    if (!clean) return;
    // One row per category: if the patch moves this row onto a category
    // that already has a row, the edited row wins and the displaced row is
    // removed; its legacy value clears under the same equality rule.
    const displaced = current.find((b) => b.id !== id && b.category === clean.category) ?? null;
    let nextLimits = get().categoryLimitsPaise;
    if (displaced) {
      nextLimits = applyBudgetWriteThrough(nextLimits, displaced, null);
    }
    nextLimits = applyBudgetWriteThrough(nextLimits, existing, clean);
    markSettingDirty('budgets', get().settingsHydrated);
    markSettingDirty('categoryLimitsPaise', get().settingsHydrated);
    set({
      budgets: current
        .map((b) => (b.id === id ? clean : b))
        .filter((b) => !displaced || b.id !== displaced.id),
      categoryLimitsPaise: nextLimits,
    });
    persistSettings(get());
  },

  deleteBudgetRow: (id) => {
    const current = get().budgets;
    const existing = current.find((b) => b.id === id);
    if (!existing) return;
    markSettingDirty('budgets', get().settingsHydrated);
    markSettingDirty('categoryLimitsPaise', get().settingsHydrated);
    set({
      budgets: current.filter((b) => b.id !== id),
      // Removes the row only; the legacy key goes with it only when it
      // still equals this row's base (see applyBudgetWriteThrough).
      categoryLimitsPaise: applyBudgetWriteThrough(get().categoryLimitsPaise, existing, null),
    });
    persistSettings(get());
  },

  upsertAccountRow: (input) => {
    const key = canonicalAccountKey(input?.key);
    if (!key) return;
    const parsed = parseAccountKey(key);
    if (!parsed) return;
    const current = get().accounts;
    const existing = current.find((a) => a.key === key);
    if (!existing && current.length >= 100) return;
    // Manual edits of type/limit flip inferred to false: the row is no
    // longer purely system-derived. Statement-day/active-only touches
    // leave inferred as-was. Rows created here are manual by definition.
    const manualContent = input.type !== undefined || input.creditLimitPaise !== undefined;
    const candidate: AccountRow = existing
      ? {
          ...existing,
          ...(input.type !== undefined ? { type: input.type } : {}),
          ...(input.creditLimitPaise !== undefined ? { creditLimitPaise: input.creditLimitPaise } : {}),
          ...(input.statementDay !== undefined ? { statementDay: input.statementDay } : {}),
          ...(input.active !== undefined ? { active: input.active } : {}),
          ...(manualContent ? { inferred: false } : {}),
        }
      : {
          key,
          bankName: parsed.bank,
          accountMask: parsed.mask,
          type: input.type ?? 'unknown',
          inferred: false,
          creditLimitPaise: input.creditLimitPaise ?? null,
          statementDay: input.statementDay ?? null,
          createdAtMs: Date.now(),
          active: input.active ?? true,
        };
    const [clean] = sanitizeAccounts([candidate]);
    if (!clean) return;
    markSettingDirty('accounts', get().settingsHydrated);
    set({
      accounts: existing
        ? current.map((a) => (a.key === key ? clean : a))
        : [...current, clean],
    });
    persistSettings(get());
  },

  removeAccountRow: (key) => {
    const canonical = canonicalAccountKey(key);
    if (!canonical) return;
    const current = get().accounts;
    if (!current.some((a) => a.key === canonical)) return;
    markSettingDirty('accounts', get().settingsHydrated);
    // Hard delete, undo-less in v1. If transactions still reference this
    // key, backfill re-adds it later as an inferred 'unknown' row (typed
    // fields lost); set active:false via upsertAccountRow to suppress that.
    set({ accounts: current.filter((a) => a.key !== canonical) });
    persistSettings(get());
  },

  ensureAccountsBackfilled: () => {
    const state = get();
    const hints = accountHintsFromTxs(
      state.transactions.map((tx) => ({
        bank: tx.bankName,
        mask: tx.accountMask,
        timestampMs: tx.timestampMs,
        isDeleted: tx.isDeleted,
      })),
    );
    const next = backfillAccountsFromHints(state.accounts, hints);
    if (next.length <= state.accounts.length) return;
    // System-derived, not a user edit: deliberately no markSettingDirty,
    // so a pre-hydration backfill never blocks persisted rows from
    // winning in hydrateSettings. persistSettings itself no-ops until
    // settings are hydrated and persists the whole payload after.
    set({ accounts: next });
    persistSettings(get());
  },

  planMergeAccounts: (fromKey, to) => planAccountMerge(get().transactions, fromKey, to),

  mergeAccounts: async (fromKey, to) => {
    const state = get();
    const result = mergeAccountTxs(state.transactions, fromKey, to);
    // No-op (self/invalid/zero-affected): touch nothing at all — in
    // particular the prior undo payload stays intact for a later undo.
    if (result.changedCount === 0) return { changedCount: 0 };
    const plan = planAccountMerge(state.transactions, fromKey, to);
    const toKey = plan?.targetKey ?? accountKeyFor({ bank: to.bankName, mask: to.accountMask });
    if (!toKey) return { changedCount: 0 };
    const fromCanonical = canonicalAccountKey(fromKey) ?? fromKey;
    const prevAccounts = state.accounts;
    const prevDeleted = state.deletedStack;
    const prevUndo = state.lastMergeUndo;
    // Soft-deleted rows ride along in the same bulk write, re-keyed too,
    // so a later undoDelete resurrects them under the target identity
    // rather than the merged-away source one.
    const mergedDeleted = mergeAccountTxs(prevDeleted, fromKey, to).txs;
    // Accounts slice reconciled inline in the same set (mirrors the
    // linkTxToGoal cross-strip): drop the source row, upsert the target
    // row manual. An existing target keeps its type/limits/statement/
    // active/createdAt; only its identity spellings become `to` verbatim
    // (matching the re-keyed tx rows) and inferred flips false, since a
    // user-confirmed merge is a manual identity statement. sanitizeAccounts
    // is deliberately not run on the candidate: it rebuilds bank/mask from
    // the canonical key, discarding the `to` spellings the txs now carry.
    // The 100-row cap mirrors upsertAccountRow for a brand-new target row.
    const withoutSource = prevAccounts.filter((a) => a.key !== fromCanonical);
    const targetExisting = withoutSource.find((a) => a.key === toKey);
    const nextAccounts: AccountRow[] = targetExisting
      ? withoutSource.map((a) =>
          a.key === toKey
            ? { ...a, bankName: to.bankName, accountMask: to.accountMask, inferred: false }
            : a,
        )
      : withoutSource.length >= 100
        ? withoutSource
        : [
            ...withoutSource,
            {
              key: toKey,
              bankName: to.bankName,
              accountMask: to.accountMask,
              type: 'unknown',
              inferred: false,
              creditLimitPaise: null,
              statementDay: null,
              createdAtMs: Date.now(),
              active: true,
            },
          ];
    markSettingDirty('accounts', get().settingsHydrated);
    // Captures committed natively after the JS projection was read are not
    // in result.txs; carry them (re-keyed like the rest) into both the
    // payload and state so the bulk write below cannot delete them.
    const rawExtras = await nativeLiveExtras([...result.txs, ...mergedDeleted]);
    // Preservation read failed: abort before publishing state or
    // replacing the ledger; the merge stays retryable and nothing is lost.
    if (rawExtras === null) {
      throw new Error('Could not verify native transactions before merge');
    }
    const extras = mergeAccountTxs(rawExtras, fromKey, to);
    const finalTxs = [...(extras.txs as StoreTransaction[]), ...result.txs];
    const finalChangedCount = result.changedCount + extras.changedCount;
    // Originals of the native-only rows this merge actually re-keyed:
    // they ride in the undo snapshot so undo moves them back under the
    // source key instead of stranding them under the target key.
    // Genuinely post-merge rows are not in this snapshot and stay put.
    const movedExtraOriginals = rawExtras.filter(
      (tx, i) => extras.txs[i] !== tx,
    ) as StoreTransaction[];
    set({
      transactions: finalTxs,
      accounts: nextAccounts,
      deletedStack: mergedDeleted,
      lastDeleted: mergedDeleted[mergedDeleted.length - 1] ?? null,
      balanceDiscrepancies: computeDiscrepancies(finalTxs),
      // result.snapshot is the exact pre-merge state array ref (util
      // contract: inputs are never mutated); the cast only drops the
      // util's readonly view of that same array so undo can restore the
      // reference itself. This replaces any prior undo (single-level).
      lastMergeUndo: {
        snapshot: [...(result.snapshot as StoreTransaction[]), ...movedExtraOriginals],
        accountsSnapshot: prevAccounts,
        deletedSnapshot: prevDeleted,
        fromKey: fromCanonical,
        toKey,
        changedCount: finalChangedCount,
      },
    });
    try {
      // replaceTransactions is the one existing bulk writer that can
      // persist bank/mask (updateTransaction writes merchant/category/
      // note only); restoreFromJson uses the same path. The payload must
      // include soft-deleted rows or its delete-all would erase them.
      // ensureAccountsBackfilled is intentionally not called: hints derive
      // from txs, and merged txs carry only the target identity, so the
      // source key cannot be resurrected from history.
      await persistLedgerPatchOrReplace([...finalTxs, ...withDeletedFlag(mergedDeleted)]);
    } catch (err) {
      set({
        transactions: state.transactions,
        accounts: prevAccounts,
        deletedStack: prevDeleted,
        lastDeleted: state.lastDeleted,
        balanceDiscrepancies: computeDiscrepancies(state.transactions),
        lastMergeUndo: prevUndo,
      });
      throw err;
    }
    // Checked settings write, retried once: the ledger has committed, so
    // a settings failure must not roll JS back over it (that would pair
    // rolled-back JS with the merged ledger) and must not report success
    // against stale on-disk accounts. On persistent failure the merged
    // JS state + undo payload stay in place (matching the ledger), and
    // `retryPendingMergeSettings` rewrites ONLY the pending accounts field.
    await savePendingMergeSettings(get().accounts);
    try {
      await persistSettingsChecked(get());
    } catch {
      await persistSettingsChecked(get());
    }
    await clearPendingMergeSettings();
    return { changedCount: finalChangedCount };
  },

  retryPendingMergeSettings: async () => retryPendingMergeSettingsOnly(),

  undoLastMerge: async () => {
    const undo = get().lastMergeUndo;
    if (!undo) return false;
    const state = get();
    // Targeted restore: snapshot rows (by id, live or deleted at merge
    // time) return to their pre-merge refs, but rows ADDED after the merge
    // keep their current rows instead of being erased by the undo write.
    // Edits to pre-merge rows after the merge are discarded — this is an
    // immediate, single-level undo.
    const preMergeById = new Map<number, StoreTransaction>();
    for (const tx of [...undo.snapshot, ...undo.deletedSnapshot]) preMergeById.set(tx.id, tx);
    const targetedDeleted = state.deletedStack.map((tx) => preMergeById.get(tx.id) ?? tx);
    const targetedLive = state.transactions.map((tx) => preMergeById.get(tx.id) ?? tx);
    const rawExtras = await nativeLiveExtras([...targetedLive, ...targetedDeleted]);
    // Preservation read failed: keep the payload and state untouched so
    // the undo stays retryable instead of deleting the unseen row.
    if (rawExtras === null) return false;
    markSettingDirty('accounts', get().settingsHydrated);
    const extras = rawExtras as StoreTransaction[];
    const finalLive = [...extras, ...targetedLive];
    set({
      transactions: finalLive,
      accounts: undo.accountsSnapshot,
      deletedStack: targetedDeleted,
      lastDeleted: targetedDeleted[targetedDeleted.length - 1] ?? null,
      balanceDiscrepancies: computeDiscrepancies(finalLive),
      lastMergeUndo: null,
    });
    try {
      await persistLedgerPatchOrReplace([...finalLive, ...withDeletedFlag(targetedDeleted)]);
    } catch {
      // Roll back and keep the payload: the undo did not happen and the
      // caller may retry it.
      set({
        transactions: state.transactions,
        accounts: state.accounts,
        deletedStack: state.deletedStack,
        lastDeleted: state.lastDeleted,
        balanceDiscrepancies: computeDiscrepancies(state.transactions),
        lastMergeUndo: undo,
      });
      return false;
    }
    // Checked settings write (retried once): the ledger commit already
    // happened, so on persistent failure do not clear the payload or
    // report success — but also do not roll JS back over the committed
    // ledger. Keep the payload for a retry (targeted restore is
    // idempotent against the already-undone rows) with JS matching the
    // ledger; the next successful persist reconciles disk accounts.
    try {
      await persistSettingsChecked(get());
    } catch {
      try {
        await persistSettingsChecked(get());
      } catch {
        set({ lastMergeUndo: undo });
        return false;
      }
    }
    return true;
  },

  // Apply-to-past commit (H4b), mirroring mergeAccounts: the pure
  // transform (applyRulesToPastTwoPass) computes the whole result before
  // any write — blocked rows stay byte-identical refs, userEdited rows
  // are skipped by the util on live AND deleted rows alike, and
  // deletedStack rows transform through the same two-pass so they ride
  // along in the one replaceTransactions payload (undo must never
  // resurrect a pre-rule category from the stack). A zero-change apply
  // writes nothing and leaves any prior undo payload intact. Otherwise
  // ONE replaceTransactions commits, and failure rolls live + deleted
  // state back to the exact pre-image and restores the previous undo
  // payload before rethrowing.
  applyRulesToAll: async () => {
    const state = get();
    syncNativeRules(state);
    // Shared two-pass transform (system enrich, then user rules on the
    // enriched rows; a row blocked by either pass keeps its original
    // object) — the same pure function the preview should use, so
    // preview counts can never diverge from this commit. deletedStack
    // rows carry no isDeleted flag in JS, so the same transform reaches
    // them; the payload re-flags copies via withDeletedFlag.
    const transformed = applyRulesToPastTwoPass(state.rules, state.transactions);
    const deletedTransformed = applyRulesToPastTwoPass(state.rules, state.deletedStack);
    // Structural transfer guard (as in native capture): a transfer leg
    // keeps category "Transfer" through rule application, so it stays out
    // of spending totals; merchant renames above still apply. Rows a rule
    // actually changed also leave the review queue (needsReview=false);
    // userEdited is preserved untouched.
    const guardRows = <T extends StoreTransaction>(rows: T[], preRows: readonly T[]): T[] =>
      rows.map((tx, i) => {
        const pre = preRows[i];
        const isTransfer =
          pre.category === 'Transfer' || pre.paymentMethod?.trim().toUpperCase() === 'TRANSFER';
        const fixed =
          isTransfer && tx.category !== 'Transfer' ? { ...tx, category: 'Transfer' } : tx;
        const changed = fixed.category !== pre.category || fixed.merchant !== pre.merchant;
        return changed && fixed.needsReview ? { ...fixed, needsReview: false } : fixed;
      });
    const guarded = guardRows(transformed.txs, state.transactions);
    const guardedDeleted = guardRows(deletedTransformed.txs, state.deletedStack);
    const changedCount =
      guarded.filter(
        (tx, i) =>
          tx.category !== state.transactions[i].category ||
          tx.merchant !== state.transactions[i].merchant,
      ).length +
      guardedDeleted.filter(
        (tx, i) =>
          tx.category !== state.deletedStack[i].category ||
          tx.merchant !== state.deletedStack[i].merchant,
      ).length;
    const blockedCount = transformed.blockedCount + deletedTransformed.blockedCount;
    if (changedCount === 0) {
      return { changedCount: 0, blockedCount };
    }
    const prevUndo = state.lastRuleApplyUndo;
    const preImage = state.transactions;
    const prevDeleted = state.deletedStack;
    // Carry captures committed after the JS projection into the payload.
    // Preservation read failed: abort before publishing state or
    // replacing the ledger; the apply stays retryable.
    const rawExtras = await nativeLiveExtras([...guarded, ...guardedDeleted]);
    if (rawExtras === null) {
      throw new Error('Could not verify native transactions before applying rules');
    }
    const extras = rawExtras as StoreTransaction[];
    const finalTxs = [...extras, ...guarded];
    const liveFieldChanges = collectRuleFieldChanges(preImage, guarded);
    const deletedFieldChanges = collectRuleFieldChanges(prevDeleted, guardedDeleted);
    const applyPatches = [...liveFieldChanges.patches, ...deletedFieldChanges.patches];
    const restoreFields = [...liveFieldChanges.restores, ...deletedFieldChanges.restores];
    set({
      transactions: finalTxs,
      deletedStack: guardedDeleted,
      balanceDiscrepancies: computeDiscrepancies(finalTxs),
      lastRuleApplyUndo: {
        snapshot: preImage,
        deletedSnapshot: prevDeleted,
        restoreFields,
        changedCount,
        blockedCount,
      },
    });
    try {
      await persistRuleFieldsPatch(applyPatches);
      await persistSettings(get());
      await refreshRecurringSlice((patch) => set(patch));
    } catch (err) {
      set({
        transactions: preImage,
        deletedStack: prevDeleted,
        balanceDiscrepancies: computeDiscrepancies(preImage),
        lastRuleApplyUndo: prevUndo,
      });
      throw err;
    }
    return { changedCount, blockedCount };
  },

  undoRuleApply: async () => {
    const undo = get().lastRuleApplyUndo;
    if (!undo) return false;
    const state = get();

    // Scoped restore for applies recorded with per-field changes. Current
    // native row + deletion status are preserved; unrelated rows/fields and
    // rows added after Apply are left alone. Works whether the row is live,
    // deleted, or moved between those states before Undo.
    if (undo.restoreFields && undo.restoreFields.length > 0) {
      const restoreById = new Map(undo.restoreFields.map((patch) => [patch.id, patch]));
      const currentDeleted = get().deletedStack;
      const restoreRows = <T extends StoreTransaction>(rows: readonly T[]): T[] =>
        rows.map((tx) => {
          const patch = restoreById.get(tx.id);
          if (!patch) return tx;
          return {
            ...tx,
            ...(patch.merchant !== undefined ? { merchant: patch.merchant } : {}),
            ...(patch.category !== undefined ? { category: patch.category } : {}),
            ...(patch.needsReview !== undefined ? { needsReview: patch.needsReview } : {}),
          };
        });
      const nextTransactions = restoreRows(state.transactions);
      const nextDeleted = restoreRows(currentDeleted);
      set({
        transactions: nextTransactions,
        deletedStack: nextDeleted,
        balanceDiscrepancies: computeDiscrepancies(nextTransactions),
        lastRuleApplyUndo: null,
      });
      try {
        await persistRuleFieldsPatch(undo.restoreFields);
        await persistSettings(get());
        await refreshRecurringSlice((patch) => set(patch));
        return true;
      } catch {
        set({
          transactions: state.transactions,
          deletedStack: currentDeleted,
          balanceDiscrepancies: computeDiscrepancies(state.transactions),
          lastRuleApplyUndo: undo,
        });
        return false;
      }
    }
    // The apply transforms deletedStack too, so the undo restores it
    // The apply transforms deletedStack too, so the undo restores it
    // targeted from its pre-apply snapshot. Targeted restore: snapshot
    // rows return to their pre-apply refs, but rows ADDED after the apply
    // (live captures, later soft-deletes) keep their current rows instead
    // of being erased by the undo write. Edits to pre-apply rows after
    // the apply are discarded — this is an immediate, single-level undo.
    const snapshotById = new Map(undo.snapshot.map((tx) => [tx.id, tx]));
    const targetedLive = state.transactions.map((tx) => snapshotById.get(tx.id) ?? tx);
    const currentDeleted = get().deletedStack;
    const deletedSnapshotById = new Map((undo.deletedSnapshot ?? []).map((tx) => [tx.id, tx]));
    const targetedDeleted = currentDeleted.map(
      (tx) => deletedSnapshotById.get(tx.id) ?? tx,
    );
    const rawExtras = await nativeLiveExtras([...targetedLive, ...currentDeleted]);
    // Preservation read failed: keep payload + state untouched (retryable).
    if (rawExtras === null) return false;
    const extras = rawExtras as StoreTransaction[];
    const finalLive = [...extras, ...targetedLive];
    set({
      transactions: finalLive,
      deletedStack: targetedDeleted,
      balanceDiscrepancies: computeDiscrepancies(finalLive),
      lastRuleApplyUndo: null,
    });
    try {
      await persistLedgerPatchOrReplace([...finalLive, ...withDeletedFlag(targetedDeleted)]);
      await persistSettings(get());
      await refreshRecurringSlice((patch) => set(patch));
    } catch {
      // Roll back and keep the payload: the undo did not happen and the
      // caller may retry it.
      set({
        transactions: state.transactions,
        deletedStack: currentDeleted,
        balanceDiscrepancies: computeDiscrepancies(state.transactions),
        lastRuleApplyUndo: undo,
      });
      return false;
    }
    return true;
  },

  hydrateSettings: async () => {
    try {
      const raw = await AsyncStorage.getItem(SETTINGS_STORAGE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw) as Partial<PersistedSettings>;
        const patch: Partial<KharchaState> = {};
        if (
          !dirtySettingKeys.has('monthlyLimitPaise') &&
          typeof parsed.monthlyLimitPaise === 'number' &&
          Number.isFinite(parsed.monthlyLimitPaise)
        ) {
          patch.monthlyLimitPaise = Math.max(10_000, Math.round(parsed.monthlyLimitPaise));
        }
        if (
          !dirtySettingKeys.has('categoryLimitsPaise') &&
          parsed.categoryLimitsPaise &&
          typeof parsed.categoryLimitsPaise === 'object' &&
          !Array.isArray(parsed.categoryLimitsPaise)
        ) {
          const clean: Record<string, number> = {};
          for (const [k, v] of Object.entries(parsed.categoryLimitsPaise)) {
            if (typeof v === 'number' && Number.isFinite(v) && v > 0) {
              clean[k] = Math.round(v);
            }
          }
          patch.categoryLimitsPaise = clean;
        }
        const storedThemeMode = sanitizeThemeMode(parsed.themeMode);
        if (!dirtySettingKeys.has('themeMode') && storedThemeMode !== null) {
          patch.themePreference = storedThemeMode;
          patch.themeMode = resolveThemeMode(storedThemeMode, Appearance.getColorScheme());
        }
        if (!dirtySettingKeys.has('stealth') && typeof parsed.stealth === 'boolean') {
          patch.stealth = parsed.stealth;
        }
        if (!dirtySettingKeys.has('onboardingDismissed') && typeof parsed.onboardingDismissed === 'boolean') {
          patch.onboardingDismissed = parsed.onboardingDismissed;
        }
        if (!dirtySettingKeys.has('hapticsEnabled') && typeof parsed.hapticsEnabled === 'boolean') {
          patch.hapticsEnabled = parsed.hapticsEnabled;
        }
        if (!dirtySettingKeys.has('biometricEnabled') && typeof parsed.biometricEnabled === 'boolean') {
          patch.biometricEnabled = parsed.biometricEnabled;
        }
        // Optional-tolerant: settings written before profile fields existed
        // lack these keys and hydrate to defaults ('', 0) untouched.
        const storedProfileName = sanitizeProfileName(parsed.profileName);
        if (!dirtySettingKeys.has('profileName') && storedProfileName !== null) {
          patch.profileName = storedProfileName;
        }
        const storedLockTimeoutMs = sanitizeLockTimeoutMs(parsed.lockTimeoutMs);
        if (!dirtySettingKeys.has('lockTimeoutMs') && storedLockTimeoutMs !== null) {
          patch.lockTimeoutMs = storedLockTimeoutMs;
        }
        // Optional-tolerant: settings written before format prefs existed
        // lack these keys and hydrate to the defaults ('in' / 'DMY')
        // untouched. Applied to the money module config below, after set.
        const storedNumberFormat = sanitizeNumberFormat(parsed.numberFormat);
        if (!dirtySettingKeys.has('numberFormat') && storedNumberFormat !== null) {
          patch.numberFormat = storedNumberFormat;
        }
        const storedDateFormat = sanitizeDateFormat(parsed.dateFormat);
        if (!dirtySettingKeys.has('dateFormat') && storedDateFormat !== null) {
          patch.dateFormat = storedDateFormat;
        }
        // Optional-tolerant: settings written before the banner field existed
        // lack this key and hydrate to the default '' untouched.
        const storedHomeBannerDismissedForPeriod = sanitizeHomeBannerDismissedForPeriod(
          parsed.homeBannerDismissedForPeriod,
        );
        if (
          !dirtySettingKeys.has('homeBannerDismissedForPeriod') &&
          storedHomeBannerDismissedForPeriod !== null
        ) {
          patch.homeBannerDismissedForPeriod = storedHomeBannerDismissedForPeriod;
        }
        if (
          !dirtySettingKeys.has('lastSmsSyncMs') &&
          typeof parsed.lastSmsSyncMs === 'number' &&
          Number.isFinite(parsed.lastSmsSyncMs) &&
          parsed.lastSmsSyncMs > 0
        ) {
          patch.lastSmsSyncMs = parsed.lastSmsSyncMs;
        }
        if (
          !dirtySettingKeys.has('lastBackupAtMs') &&
          typeof parsed.lastBackupAtMs === 'number' &&
          Number.isFinite(parsed.lastBackupAtMs) &&
          parsed.lastBackupAtMs > 0
        ) {
          patch.lastBackupAtMs = parsed.lastBackupAtMs;
        }
        // Optional-tolerant: settings written before the schedule existed
        // lack this key and hydrate to 0 (off) untouched.
        const storedBackupIntervalHours = sanitizeBackupIntervalHours(parsed.backupIntervalHours);
        if (!dirtySettingKeys.has('backupIntervalHours') && storedBackupIntervalHours !== null) {
          patch.backupIntervalHours = storedBackupIntervalHours;
        }
        if (!dirtySettingKeys.has('userEditedIds') && Array.isArray(parsed.userEditedIds)) {
          patch.userEditedIds = parsed.userEditedIds.filter(
            (id): id is number => typeof id === 'number' && Number.isSafeInteger(id) && id > 0
          );
        }
        if (!dirtySettingKeys.has('merchantCategories')) {
          const cleanMap = sanitizeMerchantCategoryMap(parsed.merchantCategories);
          if (cleanMap) patch.merchantCategories = cleanMap;
        }
        // Optional-tolerant: settings written before merchant aliases existed
        // lack this key and hydrate to {} untouched. A present object is
        // sanitised (garbage entries dropped, never throws); a non-object
        // persisted value is ignored like an absent key.
        if (
          !dirtySettingKeys.has('merchantAliases') &&
          parsed.merchantAliases &&
          typeof parsed.merchantAliases === 'object' &&
          !Array.isArray(parsed.merchantAliases)
        ) {
          patch.merchantAliases = sanitizeAliasMap(parsed.merchantAliases);
        }
        // Either field dirty means an in-memory registry edit predates hydration; keep it whole.
        if (!dirtySettingKeys.has('customCategories') && !dirtySettingKeys.has('hiddenCategoryIds')) {
          const hiddenIds = new Set(sanitizeHiddenCategoryIds(parsed.hiddenCategoryIds));
          patch.categories = [
            ...BUILTIN_CATEGORIES.map((e) => ({ ...e, hidden: hiddenIds.has(e.id) })),
            ...sanitizeCustomCategories(parsed.customCategories).map((e) => ({
              ...e,
              hidden: hiddenIds.has(e.id),
            })),
          ];
        }
        // Optional-tolerant: settings written before tracked bills existed
        // lack this key and hydrate to the default empty list untouched.
        if (!dirtySettingKeys.has('trackedBills') && Array.isArray(parsed.trackedBills)) {
          patch.trackedBills = sanitizeTrackedBills(parsed.trackedBills);
        }
        // Optional-tolerant: settings written before goals existed lack this
        // key and hydrate to the default empty list untouched.
        if (!dirtySettingKeys.has('goals') && Array.isArray(parsed.goals)) {
          patch.goals = sanitizeGoals(parsed.goals);
        }
        // Optional-tolerant: settings written before challenges existed lack
        // this key and hydrate to the default empty list untouched.
        if (!dirtySettingKeys.has('challenges') && Array.isArray(parsed.challenges)) {
          patch.challenges = sanitizeChallenges(parsed.challenges);
        }
        // Optional-tolerant: settings written before budgets existed lack
        // this key and hydrate to the default empty list untouched; reads
        // then synthesise rows from the legacy limits (effectiveBudgets).
        if (!dirtySettingKeys.has('budgets') && Array.isArray(parsed.budgets)) {
          patch.budgets = sanitizeBudgets(parsed.budgets);
        }
        // Optional-tolerant: settings written before accounts existed lack
        // this key and hydrate to the default empty list untouched;
        // backfill-on-hydrate then derives inferred rows from transactions.
        if (!dirtySettingKeys.has('accounts') && Array.isArray(parsed.accounts)) {
          patch.accounts = sanitizeAccounts(parsed.accounts);
        }
        // Optional-tolerant: settings written before conscience prefs
        // existed lack this key and hydrate to the defaults untouched. A
        // present object sanitises field-by-field (one bad key never
        // nukes the surviving prefs).
        if (
          !dirtySettingKeys.has('consciencePrefs') &&
          parsed.consciencePrefs &&
          typeof parsed.consciencePrefs === 'object' &&
          !Array.isArray(parsed.consciencePrefs)
        ) {
          patch.consciencePrefs = sanitizeConsciencePrefs(parsed.consciencePrefs);
        }
        // Optional-tolerant: settings written before insight dismissals
        // existed lack this key and hydrate to {} untouched.
        if (
          !dirtySettingKeys.has('insightDismissals') &&
          parsed.insightDismissals &&
          typeof parsed.insightDismissals === 'object' &&
          !Array.isArray(parsed.insightDismissals)
        ) {
          patch.insightDismissals = sanitizeInsightDismissals(parsed.insightDismissals);
        }
        // Optional-tolerant: settings written before correction event
        // counters existed lack this key and hydrate to zeroes untouched.
        // A present object sanitises field-by-field.
        if (
          !dirtySettingKeys.has('correctionEventCounters') &&
          parsed.correctionEventCounters &&
          typeof parsed.correctionEventCounters === 'object' &&
          !Array.isArray(parsed.correctionEventCounters)
        ) {
          patch.correctionEventCounters = sanitizeCorrectionEventCounters(parsed.correctionEventCounters);
        }
        // Optional-tolerant: settings written before bill reminders (T-D2)
        // existed lack these keys and hydrate to off/[] untouched.
        // Device-local: backup restores never overwrite them.
        if (!dirtySettingKeys.has('billRemindersOptIn')) {
          const cleanOptIn = sanitizeBillRemindersOptIn(parsed.billRemindersOptIn);
          if (cleanOptIn !== null) patch.billRemindersOptIn = cleanOptIn;
        }
        if (
          !dirtySettingKeys.has('billReminderOverdueFiredKeys') &&
          Array.isArray(parsed.billReminderOverdueFiredKeys)
        ) {
          patch.billReminderOverdueFiredKeys = sanitizeBillReminderOverdueFiredKeys(parsed.billReminderOverdueFiredKeys);
        }
        // Optional-tolerant: settings written before smart rules existed
        // lack this key and hydrate with only the system templates added.
        // Invalid rows drop silently in sanitizeRules.
        if (!dirtySettingKeys.has('rules') && Array.isArray(parsed.rules)) {
          patch.rules = sanitizeRules(parsed.rules);
        }
        // Optional-tolerant: settings written before edit-home existed lack
        // these keys and hydrate to the canonical defaults untouched. Either
        // field present sanitises the pair (absent sibling defaults).
        if (
          !dirtySettingKeys.has('homeSectionOrder') &&
          !dirtySettingKeys.has('homeHiddenSections') &&
          (Array.isArray(parsed.homeSectionOrder) || Array.isArray(parsed.homeHiddenSections))
        ) {
          const cleanHomeLayout = sanitizeHomeLayout(parsed.homeSectionOrder, parsed.homeHiddenSections);
          patch.homeSectionOrder = cleanHomeLayout.order;
          patch.homeHiddenSections = cleanHomeLayout.hidden;
        }
        const hadDirty = dirtySettingKeys.size > 0;
        dirtySettingKeys.clear();
        const rulesBefore = patch.rules ?? get().rules;
        const rulesWithSystem = ensureSystemRules(rulesBefore);
        const mergedRules = mergeLiveRuleUsage(rulesWithSystem);
        const nextEditedIds = patch.userEditedIds ?? get().userEditedIds;
        const editedSet = new Set(nextEditedIds);
        const reconcileEdited = (list: StoreTransaction[]) => {
          let changed = false;
          const next = list.map((tx) => {
            if (editedSet.has(tx.id) && !tx.userEdited) {
              changed = true;
              return { ...tx, userEdited: true };
            }
            return tx;
          });
          return changed ? next : list;
        };
        set((s) => ({
          ...patch,
          rules: mergedRules,
          settingsHydrated: true,
          transactions: reconcileEdited(s.transactions),
          deletedStack: reconcileEdited(s.deletedStack),
        }));
        // Every formatPaise call now reads the hydrated grouping.
        setNumberGroupingConfig(get().numberFormat);
        // Deferred past the first frames: sync UniFFI calls here must
        // not block the render/splash-hide that follows this set().
        deferAfterFrames(() => syncNativeRules(get()));
        // Re-assert the native periodic schedule from the hydrated pref
        // (covers native prefs cleared while JS settings survived), then
        // surface any due backup for the existing manual export flow.
        try {
          KharchaEngine.setBackupSchedule(get().backupIntervalHours);
        } catch {
          // Best-effort: computed due still applies without native.
        }
        get().checkBackupDue();
        if (
          hadDirty ||
          mergedRules.length !== rulesBefore.length ||
          liveUsageChanged(rulesWithSystem, mergedRules)
        ) {
          persistSettings(get());
        }
        // Tx load may have beaten settings hydration; backfill against the
        // persisted rows now that they are truth (no-op until txs exist).
        get().ensureAccountsBackfilled();
        return;
      }
    } catch {
      // Ignore storage read/parse errors and mark hydrated
    }
    const hadDirty = dirtySettingKeys.size > 0;
    dirtySettingKeys.clear();
    const rulesBefore = get().rules;
    const rulesWithSystem = ensureSystemRules(rulesBefore);
    const mergedRules = mergeLiveRuleUsage(rulesWithSystem);
    set({ rules: mergedRules, settingsHydrated: true });
    // No/corrupt stored settings: keep the in-memory pref (a pre-hydrate
    // tap already set the module config) and re-assert it either way.
    setNumberGroupingConfig(get().numberFormat);
    deferAfterFrames(() => syncNativeRules(get()));
    if (
      hadDirty ||
      mergedRules.length !== rulesBefore.length ||
      liveUsageChanged(rulesWithSystem, mergedRules)
    ) {
      persistSettings(get());
    }
    get().ensureAccountsBackfilled();
  },

  // Created once with the store: a plain refresh during a flight shares
  // that pass; a post-write caller (forceRerun) queues one rerun pass
  // instead of settling with the flight's pre-write snapshot.
  hydrate: (() => {
    const loadOnce = async (): Promise<boolean> => {
      if (!KharchaEngine.isNativeAvailable()) {
        set({ hydrated: true, errorMsg: null, balanceDiscrepancies: computeDiscrepancies(get().transactions) });
        get().ensureAccountsBackfilled();
        return true;
      }
      try {
        // Snapshot local ids before the read so the set below can union
        // in rows added during flight and drop rows deleted during it.
        const localStartIds = new Set(get().transactions.map((t) => t.id));
        const localStartRows = new Map(get().transactions.map((t) => [t.id, t]));
        const txs = await KharchaEngine.getTransactions();
        const editedSet = new Set(get().userEditedIds);
        // DB v7 outcome fields ride in on every native row; sanitize at
        // this boundary (manual/pre-v7 rows arrive null/absent -> null).
        const annotated: StoreTransaction[] = txs.map((tx) => {
          const clean = withSanitizedOutcomeFields(tx);
          return editedSet.has(tx.id) ? { ...clean, userEdited: true } : clean;
        });
        const { unique } = dedupeTransactions(annotated);
        const merged = mergeHydratedTransactions(unique, localStartIds, get().transactions, localStartRows);
        const withLearned = applyLearnedCategories(merged, get().merchantCategories);
        set({
          transactions: withLearned,
          hydrated: true,
          errorMsg: null,
          balanceDiscrepancies: computeDiscrepancies(withLearned),
        });
        await refreshRecurringSlice((patch) => set(patch));
        // Card bills load alongside txs (best-effort: a failed read keeps
        // the prior slice and never fails the tx hydrate).
        const bills = await loadCardBills();
        if (bills) set({ cardBills: bills });
        // Refresh path for live capture: fold native live-only counts into
        // usageCount (MAX merge, see mergeLiveRuleUsage) and persist only
        // when a count actually rose.
        const rulesBeforeMerge = get().rules;
        const mergedRules = mergeLiveRuleUsage(rulesBeforeMerge);
        if (liveUsageChanged(rulesBeforeMerge, mergedRules)) {
          set({ rules: mergedRules });
          persistSettings(get());
        }
        // Tx-load completion seam: backfill inferred account rows from the
        // just-loaded (bank, mask) pairs. Idempotent; also re-run at the
        // end of hydrateSettings in case settings landed after this.
        get().ensureAccountsBackfilled();
        return true;
      } catch (err) {
        set({
          hydrated: true,
          errorMsg: err instanceof Error ? err.message : 'Failed to load transactions',
        });
        return false;
      }
    };
    const coordinator = createHydrateCoordinator(loadOnce);
    return (opts?: { forceRerun?: boolean }) => coordinator.run(opts);
  })(),

  // Standalone card-bill refresh for paths that capture bills without
  // saving transactions (a card-bill-only drain never triggers hydrate).
  // Guarded on native availability; failures keep the prior slice.
  refreshCardBills: async () => {
    const bills = await loadCardBills();
    if (bills) set({ cardBills: bills });
  },

  addManual: async (amountPaise, merchant, category, note, opts) => {
    const isIncome = Boolean(opts?.isIncome);
    const trimmedNote = note?.trim() || null;
    // Smart rules fire pre-save on the manual draft (manual entries carry no
    // bank/mask). usageCount is stripped first: applyRules re-validates via
    // validateRule, which rejects it as unknown and would skip every rule.
    // Rules run before the deduper so a blocked attempt always surfaces the
    // error channel below instead of silently returning as a duplicate; a
    // deduped double-tap therefore still counts as a match (documented).
    // A match bumps usage — blocked matches count as fired. blockSave saves
    // nothing and rejects via errorMsg + throw (the existing failure path
    // callers already surface); setCategory/renameMerchant rewrite the draft.
    // Two passes mirroring native capture: system templates enrich first,
    // user rules then evaluate the enriched draft (a template copy must
    // not pre-empt a user blockSave by priority alone).
    const allRules = get().rules.map(withoutUsageCount);
    const systemResult = applyRules(
      allRules.filter((r) => r.system === true),
      { amountPaise, isIncome, merchant, category },
    );
    const enrichedMerchant = systemResult.merchant ?? merchant;
    const enrichedCategory = systemResult.category ?? category;
    // Structural Transfer goes into the user pass (merchant enrichment
    // above still applies), mirroring native capture: a category-driven
    // user rule (e.g. blockSave on Transfer) must see the structural
    // category, not the system-enriched one. The final guard below
    // still prevents any category rewrite for transfers.
    const ruleResult = applyRules(
      allRules.filter((r) => r.system !== true),
      {
        amountPaise,
        isIncome,
        merchant: enrichedMerchant,
        category: category === 'Transfer' ? 'Transfer' : enrichedCategory,
      },
    );
    const matchedRuleId = ruleResult.matchedRuleId ?? systemResult.matchedRuleId;
    if (matchedRuleId) get().bumpRuleUsage(matchedRuleId);
    if (ruleResult.blocked || systemResult.blocked) {
      const message = 'Blocked by a smart rule';
      set({ errorMsg: message });
      throw new Error(message);
    }
    const finalMerchant = ruleResult.merchant ?? enrichedMerchant;
    // Manual transfers (AddExpenseModal supplies category "Transfer") keep
    // that structural classification through rules — renames above still
    // apply — so they stay out of spending totals.
    const finalCategory =
      category === 'Transfer' ? 'Transfer' : (ruleResult.category ?? enrichedCategory);
    // Dedupe key stays on the pre-rule draft, so a double-tap dedupes
    // regardless of any renaming the rule applied.
    const dedupeKey = `${amountPaise}:${merchant.trim().toLowerCase()}:${category}:${isIncome ? '1' : '0'}`;
    if (!manualTxDeduper.shouldAllow(dedupeKey)) return;
    // Learn from the explicit manual entry as saved (final merchant /
    // category after rules), mirroring updateTx semantics: placeholder
    // merchants teach nothing, and an explicit Other entry clears any
    // lesson for that merchant instead of leaving siblings to flip later.
    const prevMerchantCategories = get().merchantCategories;
    const nextMerchantCategories =
      finalCategory === 'Transfer'
        ? prevMerchantCategories
        : isOtherCategory(finalCategory)
          ? clearLearnedCategory(prevMerchantCategories, finalMerchant, isIncome)
          : learnCategory(prevMerchantCategories, finalMerchant, finalCategory, isIncome);
    if (nextMerchantCategories !== prevMerchantCategories) {
      markSettingDirty('merchantCategories', get().settingsHydrated);
    }
    try {
      const created = await KharchaEngine.addManualTransaction(amountPaise, finalMerchant, finalCategory, isIncome, trimmedNote);
      set((s) => {
        const tx: StoreTransaction = created ?? {
          id: nextFallbackIdBase(s.transactions),
          amountPaise,
          merchant: finalMerchant,
          category: finalCategory,
          isIncome,
          upiRef: null,
          balancePaise: null,
          accountMask: null,
          bankName: null,
          needsReview: false,
          paymentMethod: 'CASH',
          note: trimmedNote,
          sender: 'MANUAL',
          timestampMs: Date.now(),
          contentHash: '0',
          isDeleted: false,
        };
        // Overlay applies the just-learned lesson to existing Other
        // siblings in the same update (never to user-edited rows).
        const next = applyLearnedCategories([tx, ...s.transactions], nextMerchantCategories);
        return {
          merchantCategories: nextMerchantCategories,
          transactions: next,
          balanceDiscrepancies: computeDiscrepancies(next),
          errorMsg: null,
        };
      });
      if (nextMerchantCategories !== prevMerchantCategories) {
        persistSettings(get());
      }
      await refreshRecurringSlice((patch) => set(patch));
    } catch (err) {
      manualTxDeduper.release(dedupeKey);
      set({ errorMsg: err instanceof Error ? err.message : 'Failed to add transaction' });
      throw err;
    }
  },

  // Rules are deliberately not applied to batch import in this slice; the
  // wired manual path is addManual above. Prescribed follow-up: applyRules
  // per item here (blocked -> reject the batch via errorMsg + throw).
  addManualBatch: async (items) => {
    if (items.length === 0) return;
    try {
      const created = KharchaEngine.isNativeAvailable()
        ? await KharchaEngine.addManualBatch(
            items.map((item) => ({
              ...item,
              bankName: item.bankName?.trim() || null,
              accountMask: item.accountMask?.trim() || null,
            })),
          )
        : null;
      set((s) => {
        const baseId = nextFallbackIdBase(s.transactions);
        const baseTs = Date.now();
        const rows: StoreTransaction[] = created ?? items.map((item, idx) => ({
          id: baseId + idx,
          amountPaise: item.amountPaise,
          merchant: item.merchant,
          category: item.category,
          isIncome: Boolean(item.isIncome),
          upiRef: item.upiRef?.trim() || null,
          balancePaise: null,
          accountMask: item.accountMask?.trim() || null,
          bankName: item.bankName?.trim() || null,
          needsReview: false,
          paymentMethod: item.paymentMethod?.trim() || 'CASH',
          note: item.note?.trim() || null,
          sender: item.sender?.trim() || 'MANUAL',
          timestampMs:
            typeof item.timestampMs === 'number' && Number.isFinite(item.timestampMs) && item.timestampMs > 0
              ? item.timestampMs
              : baseTs + idx,
          contentHash: '0',
          isDeleted: false,
        }));
        // Import overlay only (no rules engine here): imported Other rows
        // pick up already-learned merchant categories immediately instead
        // of waiting for the next hydrate overlay.
        const overlaidRows = applyLearnedCategories(rows, s.merchantCategories);
        const next = [...overlaidRows, ...s.transactions];
        return { transactions: next, balanceDiscrepancies: computeDiscrepancies(next), errorMsg: null };
      });
      // Statement imports arrive here with bank/mask identities not yet in
      // the accounts slice; backfill inferred rows (existing typed/inactive
      // rows win) so the imported account is manageable immediately.
      get().ensureAccountsBackfilled();
      await refreshRecurringSlice((patch) => set(patch));
    } catch (err) {
      set({ errorMsg: err instanceof Error ? err.message : 'Failed to add transactions' });
      throw err;
    }
  },

  updateTx: async (id, merchant, category, note, opts) => {
    const prev = get().transactions;
    const prevEditedIds = get().userEditedIds;
    const prevCorrectionEventCounters = get().correctionEventCounters;
    const prevMerchantCategories = get().merchantCategories;
    const prevMerchantAliases = get().merchantAliases;
    const prevMerchantAliasesDirty = dirtySettingKeys.has('merchantAliases');
    const nextIsIncome = opts?.isIncome;
    const nextAmountPaise = opts?.amountPaise;
    if (
      nextAmountPaise !== undefined &&
      (!Number.isSafeInteger(nextAmountPaise) || nextAmountPaise <= 0)
    ) {
      throw new Error('Amount must be a positive whole number of paise');
    }
    const currentTx = prev.find((t) => t.id === id);
    const amountChanged =
      nextAmountPaise !== undefined && currentTx !== undefined && nextAmountPaise !== currentTx.amountPaise;
    const finalIsIncome = nextIsIncome ?? currentTx?.isIncome ?? false;
    // Explicit edit back to Other clears the lesson for BOTH merchant keys
    // (old row merchant and the name typed in the editor), so siblings do
    // not flip back to the old category on the next hydrate overlay.
    const learnedBase = currentTx
      ? isOtherCategory(category)
        ? clearLearnedCategory(prevMerchantCategories, currentTx.merchant, finalIsIncome)
        : learnCategory(prevMerchantCategories, currentTx.merchant, category, finalIsIncome)
      : prevMerchantCategories;
    const nextMerchantCategories = isOtherCategory(category)
      ? clearLearnedCategory(learnedBase, merchant, finalIsIncome)
      : learnCategory(learnedBase, merchant, category, finalIsIncome);
    // userEdited only when a tracked field actually changed; a no-change
    // save is an approve-as-is and must not inflate the corrected count.
    // needsReview still clears below on any explicit editor save.
    const fieldChanged =
      currentTx !== undefined &&
      (merchant !== currentTx.merchant ||
        category !== currentTx.category ||
        note !== (currentTx.note ?? null) ||
        amountChanged ||
        (nextIsIncome !== undefined && nextIsIncome !== currentTx.isIncome));
    const nextEditedIds =
      fieldChanged && !prevEditedIds.includes(id) ? [...prevEditedIds, id] : prevEditedIds;
    // True correction EVENT (vs the reviewOutcomes snapshot buckets):
    // classified at this single edit site from the pre-save needsReview
    // state. Rolled back with everything else if the native write fails.
    const correctionEvent = currentTx
      ? classifyCorrectionEvent(currentTx.needsReview === true, fieldChanged)
      : null;
    const nextCorrectionEventCounters =
      correctionEvent !== null
        ? applyCorrectionEvent(prevCorrectionEventCounters, correctionEvent)
        : prevCorrectionEventCounters;
    if (nextCorrectionEventCounters !== prevCorrectionEventCounters) {
      markSettingDirty('correctionEventCounters', get().settingsHydrated);
    }
    // Alias lesson on the same user-edit path: raw merchant -> the clean
    // name the user typed. learnAlias itself drops blank/self-alias/no-op
    // edits and never mutates the previous map; placeholder/channel names
    // on either side teach nothing (no merchant signal, mirrors
    // learnCategory).
    const nextMerchantAliases =
      currentTx &&
      !isPlaceholderMerchant(currentTx.merchant) &&
      !isPlaceholderMerchant(merchant)
        ? learnAlias(prevMerchantAliases, currentTx.merchant, merchant)
        : prevMerchantAliases;
    if (nextEditedIds !== prevEditedIds) {
      markSettingDirty('userEditedIds', get().settingsHydrated);
    }
    if (nextMerchantCategories !== prevMerchantCategories) {
      markSettingDirty('merchantCategories', get().settingsHydrated);
    }
    if (nextMerchantAliases !== prevMerchantAliases) {
      markSettingDirty('merchantAliases', get().settingsHydrated);
    }
    set((s) => {
      const mapped = s.transactions.map((t) =>
        t.id === id
          ? {
              ...t,
              merchant,
              category,
              note,
              needsReview: false,
              ...(fieldChanged ? { userEdited: true } : {}),
              ...(amountChanged ? { amountPaise: nextAmountPaise } : {}),
              ...(nextIsIncome !== undefined ? { isIncome: nextIsIncome } : {}),
            }
          : t
      );
      // Retroactive overlay in the SAME update: Other siblings pick up the
      // lesson just learned (and stay Other after a clear-on-Other). The
      // edited row itself is safe: its explicit category is never Other-
      // filled, and a changed row is userEdited. Rollback below restores
      // the exact pre-image, overlay included.
      const next = applyLearnedCategories(mapped, nextMerchantCategories);
      return {
        userEditedIds: nextEditedIds,
        correctionEventCounters: nextCorrectionEventCounters,
        merchantCategories: nextMerchantCategories,
        merchantAliases: nextMerchantAliases,
        transactions: next,
        balanceDiscrepancies: computeDiscrepancies(next),
      };
    });
    try {
      await KharchaEngine.updateTransaction(id, merchant, category, note, nextIsIncome);
      if (amountChanged) {
        // The native updateTransaction has no amount param (and Wave M owns
        // kharcha-engine this wave), so persist the corrected amount as a
        // single-row ledger patch. contentHash is deliberately KEPT: it is
        // the capture identity (re-scans match on it), the same precedent
        // as merchant/category edits; userEdited (set above) blocks dedupe
        // repair from resurrecting the misread amount. A stale binary that
        // applies 0 rows throws into the rollback below rather than
        // silently losing the edit.
        const editedRow = get().transactions.find((t) => t.id === id);
        if (!editedRow) throw new Error('Edited transaction vanished before amount persist');
        const { userEdited: _dropped, ...payloadRow } = editedRow;
        const applied = await KharchaEngine.applyLedgerPatch([payloadRow], []);
        if (applied === 0 && KharchaEngine.isNativeAvailable()) {
          throw new Error('Amount edit could not be saved on this device');
        }
      }
      persistSettings(get());
      await refreshRecurringSlice((patch) => set(patch));
    } catch (err) {
      if (prevMerchantAliasesDirty) {
        dirtySettingKeys.add('merchantAliases');
      } else {
        dirtySettingKeys.delete('merchantAliases');
      }
      set({
        transactions: prev,
        userEditedIds: prevEditedIds,
        correctionEventCounters: prevCorrectionEventCounters,
        merchantCategories: prevMerchantCategories,
        merchantAliases: prevMerchantAliases,
        balanceDiscrepancies: computeDiscrepancies(prev),
      });
      throw err;
    }
  },

  softDeleteTx: async (id) => {
    const target = get().transactions.find((t) => t.id === id) ?? null;
    if (!target) return;
    set((s) => {
      const nextStack = [...s.deletedStack, target];
      const next = s.transactions.filter((t) => t.id !== id);
      return {
        transactions: next,
        balanceDiscrepancies: computeDiscrepancies(next),
        deletedStack: nextStack,
        lastDeleted: target,
      };
    });
    try {
      await KharchaEngine.softDeleteTransaction(id);
      await refreshRecurringSlice((patch) => set(patch));
    } catch (err) {
      set((s) => {
        const nextStack = s.deletedStack.filter((t) => t.id !== id);
        const alreadyPresent = s.transactions.some((t) => t.id === id);
        const next = alreadyPresent
          ? s.transactions
          : [target, ...s.transactions].sort((a, b) => b.timestampMs - a.timestampMs);
        return {
          transactions: next,
          balanceDiscrepancies: computeDiscrepancies(next),
          deletedStack: nextStack,
          lastDeleted: nextStack[nextStack.length - 1] ?? null,
        };
      });
      throw err;
    }
  },

  undoDelete: async () => {
    const stack = get().deletedStack;
    const target = stack[stack.length - 1] ?? get().lastDeleted;
    if (!target) return;
    set((s) => {
      const nextStack = s.deletedStack.slice(0, -1);
      const alreadyPresent = s.transactions.some((t) => t.id === target.id);
      const next = alreadyPresent
        ? s.transactions
        : [target, ...s.transactions].sort((a, b) => b.timestampMs - a.timestampMs);
      return {
        transactions: next,
        balanceDiscrepancies: computeDiscrepancies(next),
        deletedStack: nextStack,
        lastDeleted: nextStack[nextStack.length - 1] ?? null,
      };
    });
    if (KharchaEngine.isNativeAvailable()) {
      try {
        await KharchaEngine.restoreTransaction(target.id);
      } catch (err) {
        set((s) => {
          const next = s.transactions.filter((t) => t.id !== target.id);
          return {
            transactions: next,
            balanceDiscrepancies: computeDiscrepancies(next),
            deletedStack: [...s.deletedStack, target],
            lastDeleted: target,
            errorMsg: err instanceof Error ? err.message : 'Failed to restore transaction',
          };
        });
        throw err;
      }
    }
  },

  clearLastDeleted: () => set({ deletedStack: [], lastDeleted: null }),
  clearError: () => set({ errorMsg: null }),

  // User smart rules cross the bridge once per drain as JSON: they are
  // already validateRule-gated in this slice, enabled-only here, with the
  // store-managed usageCount stripped (payload hygiene; the native parser
  // ignores unknown keys anyway, but only the validated SmartRule shape
  // should cross). Native order: builtin rules enrich the parsed row first,
  // then user rules rewrite/block pre-insert. Live realtime capture
  // (notification listener / SMS receiver) reads the same native rules JSON.
  drainSms: async () => {
    if (Platform.OS === 'android' && KharchaEngine.isNativeAvailable()) {
      // READ_SMS powers the inbox drain; RECEIVE_SMS powers the realtime
      // KharchaSmsReceiver. Requesting one does not grant the other.
      const results = await PermissionsAndroid.requestMultiple([
        PermissionsAndroid.PERMISSIONS.READ_SMS,
        PermissionsAndroid.PERMISSIONS.RECEIVE_SMS,
      ]);
      if (
        results[PermissionsAndroid.PERMISSIONS.READ_SMS] !== PermissionsAndroid.RESULTS.GRANTED
      ) {
        return { saved: 0, refreshed: false, ran: false };
      }
    }
    const nowMs = Date.now();
    const sinceMs = computeSmsDrainSinceMs(get().lastSmsSyncMs, nowMs);
    // User rules only: system templates run once in the native builtin
    // enrichment pass and must not duplicate-win the user-rule pass.
    const rulesJson = JSON.stringify(
      get().rules.filter((r) => r.enabled && r.system !== true).map(withoutUsageCount),
    );
    const result = await KharchaEngine.drainSmsInbox(sinceMs, rulesJson);
    const count = result.saved;
    // One bump per fired row (blocked matches count, mirroring addManual);
    // ids repeat when one rule fires on several drained rows.
    for (const matchedRuleId of result.matchedRuleIds) {
      get().bumpRuleUsage(matchedRuleId);
    }
    // A denied, gated, unavailable, or otherwise skipped native scan must
    // not advance the SMS watermark past messages it never examined, and a
    // saved drain only advances it once the refresh shows the new rows.
    let refreshed = false;
    if (count > 0) {
      refreshed = await get().hydrate({ forceRerun: true });
      if (refreshed && result.ran) {
        set({ lastSmsSyncMs: nowMs });
        persistSettings(get());
      }
    } else {
      // A drain that saved no transactions may still have captured card
      // bills (they never book); refresh that slice directly.
      await get().refreshCardBills();
      refreshed = result.ran;
      if (result.ran) {
        set({ lastSmsSyncMs: nowMs });
        persistSettings(get());
      }
    }
    return { saved: count, refreshed, ran: result.ran };
  },

  exportJsonBackup: () => {
    const s = get();
    const payload = buildBackupPayload({
      monthlyLimitPaise: s.monthlyLimitPaise,
      categoryLimitsPaise: s.categoryLimitsPaise,
      themeMode: s.themePreference,
      stealth: s.stealth,
      hapticsEnabled: s.hapticsEnabled,
      merchantCategories: s.merchantCategories,
      customCategories: s.categories.filter((e) => !e.system),
      hiddenCategoryIds: s.categories.filter((e) => e.hidden).map((e) => e.id),
      profileName: s.profileName,
      lockTimeoutMs: s.lockTimeoutMs,
      homeBannerDismissedForPeriod: s.homeBannerDismissedForPeriod,
      trackedBills: s.trackedBills,
      goals: s.goals,
      challenges: s.challenges,
      budgets: s.budgets,
      accounts: s.accounts,
      consciencePrefs: s.consciencePrefs,
      insightDismissals: s.insightDismissals,
      rules: s.rules,
      homeSectionOrder: s.homeSectionOrder,
      homeHiddenSections: s.homeHiddenSections,
      numberFormat: s.numberFormat,
      dateFormat: s.dateFormat,
      transactions: s.transactions,
    });
    // merchantAliases rides along only when non-empty (the merchantCategories
    // pattern, store-side): buildBackupPayload predates the field, so it is
    // merged here and sanitised again on restore/hydrate.
    const cleanAliases = sanitizeAliasMap(s.merchantAliases);
    // Correction counters ride along only when non-zero (merchantAliases
    // pattern): older backups lack the field and restore leaves this
    // device's counters untouched.
    const cleanCounters = sanitizeCorrectionEventCounters(s.correctionEventCounters);
    const hasCounters =
      cleanCounters.approveAsIs > 0 || cleanCounters.fixFields > 0 || cleanCounters.editNeverReviewed > 0;
    const merged = {
      ...payload,
      ...(Object.keys(cleanAliases).length ? { merchantAliases: cleanAliases } : {}),
      ...(hasCounters ? { correctionEventCounters: cleanCounters } : {}),
    };
    return JSON.stringify(merged);
  },

  // Device-local only: intentionally excluded from extractBackupSettingsPatch
  // so a restore never overwrites this device's last-export time.
  markBackupExported: () => {
    set({ lastBackupAtMs: Date.now(), backupDue: false });
    try {
      KharchaEngine.clearBackupDue();
    } catch {
      // Best-effort: computed due resets via lastBackupAtMs either way.
    }
    persistSettings(get());
  },

  restoreFromJson: async (raw) => {
    // Lossy by design: the reviver drops constructor/prototype keys at all
    // levels (pollution guard wins), so a learned "constructor" alias is
    // lost on restore; single-key alias loss is acceptable.
    const parsed = JSON.parse(raw, (key, value) =>
      key === '__proto__' || key === 'constructor' || key === 'prototype' ? undefined : value
    ) as {
      transactions?: unknown;
      monthlyLimitPaise?: unknown;
      categoryLimitsPaise?: unknown;
      themeMode?: unknown;
      stealth?: unknown;
      hapticsEnabled?: unknown;
      merchantAliases?: unknown;
      customCategories?: unknown;
      hiddenCategoryIds?: unknown;
      profileName?: unknown;
      lockTimeoutMs?: unknown;
      homeBannerDismissedForPeriod?: unknown;
      trackedBills?: unknown;
      goals?: unknown;
      challenges?: unknown;
      budgets?: unknown;
      accounts?: unknown;
      consciencePrefs?: unknown;
      insightDismissals?: unknown;
      correctionEventCounters?: unknown;
      rules?: unknown;
      homeSectionOrder?: unknown;
      homeHiddenSections?: unknown;
      numberFormat?: unknown;
      dateFormat?: unknown;
    } | null;
    if (!parsed || typeof parsed !== 'object' || !Array.isArray(parsed.transactions)) {
      throw new Error('Invalid backup JSON: missing transactions array');
    }
    // Forward-tolerant: unknown fields are ignored everywhere, and malformed
    // rows are skipped instead of rejecting the whole backup (a newer-app
    // backup restored into this build must not brick on one new field).
    const validTxs: KharchaTransaction[] = [];
    for (const item of parsed.transactions) {
      // Outcome fields (snippet/kind/confidence/...) sanitize to null on
      // garbage but never reject the row (forward-tolerant restore rule).
      if (isValidTransaction(item)) validTxs.push(withSanitizedOutcomeFields(item));
    }
    // An explicitly empty ledger is a valid backup (settings-only export);
    // only a nonempty array with zero valid rows is malformed.
    if (validTxs.length === 0 && parsed.transactions.length > 0) {
      throw new Error('Invalid backup JSON: no valid transaction entries');
    }
    const s = get();
    const settingsPatch = extractBackupSettingsPatch(parsed, {
      monthlyLimitPaise: s.monthlyLimitPaise,
      categoryLimitsPaise: s.categoryLimitsPaise,
      themeMode: s.themePreference,
      stealth: s.stealth,
      hapticsEnabled: s.hapticsEnabled,
      profileName: s.profileName,
      lockTimeoutMs: s.lockTimeoutMs,
      homeBannerDismissedForPeriod: s.homeBannerDismissedForPeriod,
      trackedBills: s.trackedBills,
      goals: s.goals,
      challenges: s.challenges,
      budgets: s.budgets,
      accounts: s.accounts,
      consciencePrefs: s.consciencePrefs,
      insightDismissals: s.insightDismissals,
      rules: s.rules,
      homeSectionOrder: s.homeSectionOrder,
      homeHiddenSections: s.homeHiddenSections,
      numberFormat: s.numberFormat,
      dateFormat: s.dateFormat,
    });
    // Categories are rebuilt (buildRestoredCategories); profile fields are flat
    // state fields carried in restPatch only when the backup has them.
    const { customCategories, hiddenCategoryIds, themeMode: restoredThemePreference, ...restPatch } =
      settingsPatch;
    if (restPatch.rules !== undefined) restPatch.rules = ensureSystemRules(restPatch.rules);
    const themePatch: Partial<KharchaState> =
      restoredThemePreference !== undefined
        ? {
            themePreference: restoredThemePreference,
            themeMode: resolveThemeMode(restoredThemePreference, Appearance.getColorScheme()),
          }
        : {};
    const restoredCategories = buildRestoredCategories(s.categories, { customCategories, hiddenCategoryIds });
    const categoriesPatch = restoredCategories ? { categories: restoredCategories } : {};
    // merchantAliases is store-side (not in extractBackupSettingsPatch):
    // surface it only when the backup carries a present object, sanitised
    // the same way as hydrate, so older backups leave this device's
    // aliases untouched and garbage entries never crash or leak through.
    const merchantAliasesPatch: Partial<KharchaState> =
      parsed.merchantAliases &&
      typeof parsed.merchantAliases === 'object' &&
      !Array.isArray(parsed.merchantAliases)
        ? { merchantAliases: sanitizeAliasMap(parsed.merchantAliases) }
        : {};
    // Same store-side pattern for correction counters: only a present
    // object replaces this device's counts; absent (older backups) leaves
    // them untouched, garbage fields sanitise to zero.
    const correctionCountersPatch: Partial<KharchaState> =
      parsed.correctionEventCounters &&
      typeof parsed.correctionEventCounters === 'object' &&
      !Array.isArray(parsed.correctionEventCounters)
        ? { correctionEventCounters: sanitizeCorrectionEventCounters(parsed.correctionEventCounters) }
        : {};
    if (KharchaEngine.isNativeAvailable()) {
      await KharchaEngine.replaceTransactions(validTxs);
      set({
        ...restPatch,
        ...themePatch,
        ...categoriesPatch,
        ...merchantAliasesPatch,
        ...correctionCountersPatch,
        userEditedIds: [],
        deletedStack: [],
        lastDeleted: null,
        // A restore replaces every transaction; a retained merge undo
        // would resurrect the pre-restore array on undoLastMerge.
        lastMergeUndo: null,
        lastRuleApplyUndo: null,
        errorMsg: null,
      });
      await get().hydrate({ forceRerun: true });
    } else {
      const nextTxs = validTxs.filter((t) => !t.isDeleted);
      set({
        transactions: nextTxs,
        ...restPatch,
        ...themePatch,
        ...categoriesPatch,
        ...merchantAliasesPatch,
        ...correctionCountersPatch,
        userEditedIds: [],
        deletedStack: [],
        lastDeleted: null,
        lastMergeUndo: null,
        lastRuleApplyUndo: null,
        errorMsg: null,
        balanceDiscrepancies: computeDiscrepancies(nextTxs),
      });
      // Non-native restore bypasses hydrate(); backfill inferred rows from
      // the restored txs here (native path gets this via hydrate above).
      get().ensureAccountsBackfilled();
    }
    // A restored numberFormat (when the backup carries one) drives every
    // formatPaise call from here on; absent fields keep the current pref.
    setNumberGroupingConfig(get().numberFormat);
    persistSettings(get());
    return validTxs.length;
  },

  wipeAllData: async () => {
    if (KharchaEngine.isNativeAvailable()) {
      await KharchaEngine.wipeAllTransactions();
    }
    await persistQueue.catch(() => {});
    try {
      await AsyncStorage.removeItem(SETTINGS_STORAGE_KEY);
    } catch {
      // Ignore storage deletion errors
    }
    await disableBiometricLock();
    dirtySettingKeys.clear();
    set({
      transactions: [],
      recurring: [],
      cardBills: [],
      deletedStack: [],
      lastDeleted: null,
      lastMergeUndo: null,
      lastRuleApplyUndo: null,
      errorMsg: null,
      biometricEnabled: false,
      profileName: '',
      lockTimeoutMs: 0,
      lastSmsSyncMs: null,
      lastBackupAtMs: null,
      backupIntervalHours: 0,
      backupDue: false,
      userEditedIds: [],
      merchantCategories: {},
      merchantAliases: {},
      categories: BUILTIN_CATEGORIES,
      trackedBills: [],
      goals: [],
      challenges: [],
      budgets: [],
      accounts: [],
      homeBannerDismissedForPeriod: '',
      consciencePrefs: { ...DEFAULT_CONSCIENCE_PREFS },
      insightDismissals: {},
      correctionEventCounters: { ...DEFAULT_CORRECTION_EVENT_COUNTERS },
  billRemindersOptIn: false,
  billReminderOverdueFiredKeys: [],
      rules: [],
      homeSectionOrder: [...HOME_SECTION_IDS],
      homeHiddenSections: [],
      numberFormat: 'in',
      dateFormat: 'DMY',
      balanceDiscrepancies: [],
      monthlyLimitPaise: 3_000_000,
      categoryLimitsPaise: {},
      stealth: false,
      onboardingDismissed: false,
      hapticsEnabled: true,
    });
    syncNativeRules(get());
    try {
      KharchaEngine.setBackupSchedule(0);
    } catch {
      // Best-effort: wipe already reset the JS pref to off.
    }
    setNumberGroupingConfig('in');
    // Scheduled reminders carry merchant/amounts: wipe must not leave them
    // armed after the ledger is gone. Best-effort — the wipe has already
    // committed above, and a cancel failure is reconciled by the next sync.
    await cancelStaleBillReminders().catch(() => {});
  },
}));

// Scheduled-backup due refresh on foreground: checkBackupDue ran only on
// settings hydration, so a long-lived backgrounded process kept a stale
// backupDue after the worker had stamped the native flag. Register once
// at module init (guarded, so re-running this block cannot stack duplicate
// listeners); the store lives for the app's lifetime, so no cleanup.
let backupDueForegroundRegistered = false;
if (!backupDueForegroundRegistered && typeof AppState.addEventListener === 'function') {
  backupDueForegroundRegistered = true;
  AppState.addEventListener('change', (nextState) => {
    if (nextState === 'active') {
      useKharchaStore.getState().checkBackupDue();
    }
  });
}

// Realtime card-bill capture persists natively with no JS save, so the
// hydrate-time cardBills slice goes stale. The native pipeline bumps a
// revision and emits onCardBillChanged; refresh (read-only) on each event.
// Guarded once at module init like the backup-due listener above; the
// wrapper no-ops on binaries without the event API, and the store lives
// for the app's lifetime so no cleanup.
let cardBillChangedRegistered = false;
if (!cardBillChangedRegistered && typeof KharchaEngine.addCardBillChangedListener === 'function') {
  cardBillChangedRegistered = true;
  KharchaEngine.addCardBillChangedListener(() => {
    void useKharchaStore.getState().refreshCardBills();
  });
}

// Realtime transaction capture persists natively with no JS save, so the
// hydrate-time transactions slice goes stale. The native pipeline bumps a
// revision and emits onTransactionChanged; hydrate (read-only) on each
// event. Guarded once at module init like the card-bill listener above;
// the wrapper no-ops on binaries without the event API, and the store
// lives for the app's lifetime so no cleanup.
let transactionChangedRegistered = false;
if (!transactionChangedRegistered && typeof KharchaEngine.addTransactionChangedListener === 'function') {
  transactionChangedRegistered = true;
  KharchaEngine.addTransactionChangedListener(() => {
    void useKharchaStore.getState().hydrate({ forceRerun: true });
  });
}

// Live system-follow: flipping the OS scheme while preference is 'system'
// updates the resolved themeMode, which re-renders every subscriber.
if (typeof Appearance.addChangeListener === 'function') {
  Appearance.addChangeListener(({ colorScheme }) => {
    const s = useKharchaStore.getState();
    if (s.themePreference !== 'system') return;
    const resolved = resolveThemeMode('system', colorScheme);
    if (s.themeMode !== resolved) {
      useKharchaStore.setState({ themeMode: resolved });
    }
  });
}
