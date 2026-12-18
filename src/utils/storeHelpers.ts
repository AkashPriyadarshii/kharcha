import type { CardBill, KharchaTransaction } from '../../modules/kharcha-engine';
import type { ThemeMode } from '../theme/tokens';
import { sanitizeMerchantCategoryMap, type MerchantCategoryMap } from './merchantCategory.ts';
import {
  BUILTIN_CATEGORIES,
  slugifyCategoryId,
  type CategoryEntry,
} from './categoryRegistry.ts';
import type { TrackedBill } from './billSchedule.ts';
import type {
  AccountRow,
  AccountType,
  BudgetRow,
  Challenge,
  ConsciencePrefs,
  Goal,
  StoredRule,
} from '../store/useKharchaStore';
import { accountKeyFor, parseAccountKey } from './accountKey.ts';
import { validateRule } from './ruleEngine.ts';
import { applyRulesToPast, type RulePastTx } from './ruleApplyPast.ts';
import type { NumberGrouping } from './money.ts';
import type { DateFormatPref } from './dateFormat.ts';

const DAY_MS = 24 * 60 * 60 * 1000;

export function computeSmsDrainSinceMs(lastSmsSyncMs: number | null | undefined, nowMs = Date.now()): number {
  const floorMs = nowMs - 30 * DAY_MS;
  if (
    typeof lastSmsSyncMs !== 'number' ||
    !Number.isFinite(lastSmsSyncMs) ||
    lastSmsSyncMs <= 0 ||
    lastSmsSyncMs > nowMs
  ) {
    return floorMs;
  }
  return Math.max(lastSmsSyncMs - 60_000, floorMs);
}

export const PROFILE_NAME_MAX_LENGTH = 40;
export const LOCK_TIMEOUT_MAX_MS = 1_800_000;

export function sanitizeProfileName(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  return raw.trim().slice(0, PROFILE_NAME_MAX_LENGTH);
}

export function sanitizeLockTimeoutMs(raw: unknown): number | null {
  if (typeof raw !== 'number' || !Number.isFinite(raw)) return null;
  return Math.min(LOCK_TIMEOUT_MAX_MS, Math.max(0, raw));
}

/**
 * Scheduled-backup interval cap: 720h (30 days). 0 = off (the default);
 * positive values are whole hours >= 1 after rounding. Mirrored natively
 * in BackupSchedule.MAX_INTERVAL_HOURS (native pref `backup_interval_hours`).
 */
export const BACKUP_INTERVAL_MAX_HOURS = 720;

export function sanitizeBackupIntervalHours(raw: unknown): number | null {
  if (typeof raw !== 'number' || !Number.isFinite(raw)) return null;
  const rounded = Math.round(raw);
  if (rounded <= 0) return 0;
  return Math.min(rounded, BACKUP_INTERVAL_MAX_HOURS);
}

/**
 * JS-side due computation (the fallback when the periodic worker has not
 * run yet/is delayed): off -> never due; never backed up (null/invalid
 * lastBackupAtMs) -> due once a schedule is on; otherwise due when the
 * interval has elapsed since the last successful export. Non-finite
 * nowMs falls back to Date.now().
 */
export function isScheduledBackupDue(
  lastBackupAtMs: number | null | undefined,
  intervalHours: unknown,
  nowMs: number = Date.now(),
): boolean {
  const clean = sanitizeBackupIntervalHours(intervalHours);
  if (!clean) return false;
  if (
    typeof lastBackupAtMs !== 'number' ||
    !Number.isFinite(lastBackupAtMs) ||
    lastBackupAtMs <= 0
  ) {
    return true;
  }
  const now = Number.isFinite(nowMs) ? nowMs : Date.now();
  return now - lastBackupAtMs >= clean * 3_600_000;
}

export function sanitizeThemeMode(raw: unknown): ThemeMode | null {
  return raw === 'light' || raw === 'dark' || raw === 'system' ? raw : null;
}

/**
 * Format-preference defaults. 'in' grouping is the pre-preference en-IN
 * behaviour byte for byte; 'DMY' matches the day-first ordering of the
 * app's existing en-IN date renders. Old settings/backups lacking these
 * fields hydrate to exactly these values, untouched.
 */
export const DEFAULT_NUMBER_FORMAT: NumberGrouping = 'in';
export const DEFAULT_DATE_FORMAT: DateFormatPref = 'DMY';

/** Boundary sanitizer (themeMode pattern): exact enum or null; callers fall back. */
export function sanitizeNumberFormat(raw: unknown): NumberGrouping | null {
  return raw === 'in' || raw === 'intl' ? raw : null;
}

/** Boundary sanitizer (themeMode pattern): exact enum or null; callers fall back. */
export function sanitizeDateFormat(raw: unknown): DateFormatPref | null {
  return raw === 'DMY' || raw === 'MDY' || raw === 'ISO' ? raw : null;
}

export function sanitizeHomeBannerDismissedForPeriod(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  return raw.trim().slice(0, 40);
}

/**
 * Canonical home (Pulse) section ids in default top-to-bottom order, mapped
 * to the real blocks in app/(tabs)/index.tsx:
 * - hero: the budget hero card (remaining figure, meter, footprint; the
 *   same-point delta pill lives inside it). LOCKED + PINNED (see below).
 * - safeToSpend: the "Safe to spend" pill directly under the hero. Kept as
 *   its OWN section (not folded into hero) so it can be hidden/moved alone.
 * - reviewBanner: the conditional "Needs Review" banner.
 * - shortcuts: HomeShortcutTiles.
 * - budgets: HomeBudgetsPreview.
 * - bankAccounts: the wallet strip (renders nothing when there are no wallets).
 * - recent: the "Recent Activity" header + list (or empty state). LOCKED.
 * - activity: the Activity heatmap (renders nothing with zero transactions).
 * The top bar (brand + stealth/theme/profile/more actions) is chrome, not a
 * section: it always renders above this order and is not reorderable.
 */
export const HOME_SECTION_IDS = [
  'hero',
  'safeToSpend',
  'reviewBanner',
  'shortcuts',
  'budgets',
  'bankAccounts',
  'recent',
  'activity',
] as const;

export type HomeSectionId = (typeof HOME_SECTION_IDS)[number];

/** Sections that can never be hidden: hero + recent (sanitizer-enforced). */
export const HOME_LOCKED_SECTION_IDS: readonly HomeSectionId[] = ['hero', 'recent'];

export const HOME_SECTION_LABELS: Record<HomeSectionId, string> = {
  hero: 'Budget summary',
  safeToSpend: 'Safe to spend',
  reviewBanner: 'Needs review',
  shortcuts: 'Shortcuts',
  budgets: 'Budgets',
  bankAccounts: 'Bank accounts',
  recent: 'Recent activity',
  activity: 'Activity',
};

const HOME_SECTION_ID_SET: ReadonlySet<string> = new Set(HOME_SECTION_IDS);
const HOME_LOCKED_SET: ReadonlySet<string> = new Set(HOME_LOCKED_SECTION_IDS);

/**
 * Boundary sanitizer for the edit-home layout (persisted settings + backup
 * payloads). Tolerant by construction:
 * - unknown ids dropped (ids are trimmed first; matching is exact/case-sensitive)
 * - duplicate ids dropped (first occurrence wins)
 * - known ids missing from the stored order append in canonical order
 * - hero is PINNED to index 0 regardless of stored position (move attempts
 *   on hero are no-ops in the store; other sections move within 1..n-1)
 * - locked ids (hero, recent) are removed from hidden: hero + recent ALWAYS
 *   render, even from a corrupt backup that tries to hide them
 * - non-array inputs yield the defaults (canonical order, nothing hidden)
 * Caps fall out of the known-id set: order <= known count, hidden <=
 * hideable count. Always returns fresh arrays.
 */
export function sanitizeHomeLayout(
  orderRaw: unknown,
  hiddenRaw: unknown,
): { order: HomeSectionId[]; hidden: HomeSectionId[] } {
  const order: HomeSectionId[] = [];
  const seenOrder = new Set<string>();
  if (Array.isArray(orderRaw)) {
    for (const value of orderRaw) {
      if (typeof value !== 'string') continue;
      const id = value.trim();
      if (!HOME_SECTION_ID_SET.has(id) || seenOrder.has(id)) continue;
      seenOrder.add(id);
      order.push(id as HomeSectionId);
    }
  }
  for (const id of HOME_SECTION_IDS) {
    if (!seenOrder.has(id)) order.push(id);
  }
  // Pin: hero (canonical index 0) always first, wherever it was stored.
  const heroIndex = order.indexOf(HOME_SECTION_IDS[0]);
  if (heroIndex > 0) {
    order.splice(heroIndex, 1);
    order.unshift(HOME_SECTION_IDS[0]);
  }
  const hidden: HomeSectionId[] = [];
  const seenHidden = new Set<string>();
  if (Array.isArray(hiddenRaw)) {
    for (const value of hiddenRaw) {
      if (typeof value !== 'string') continue;
      const id = value.trim();
      if (!HOME_SECTION_ID_SET.has(id) || HOME_LOCKED_SET.has(id) || seenHidden.has(id)) continue;
      seenHidden.add(id);
      hidden.push(id as HomeSectionId);
    }
  }
  return { order, hidden };
}

function isDefaultHomeLayout(order: readonly string[], hidden: readonly string[]): boolean {
  return (
    order.length === HOME_SECTION_IDS.length &&
    HOME_SECTION_IDS.every((id, i) => order[i] === id) &&
    hidden.length === 0
  );
}

/**
 * Conscience-prefs defaults: burst (detectSpendingBurst) and late-night
 * (detectLateNightSpend) ship ON (first-slice conscience), while
 * weekly-spike (detectWeeklySpike) is OFF — it ships LAST, behind an
 * explicit opt-in. See ConsciencePrefs in the store.
 */
export const DEFAULT_CONSCIENCE_PREFS: ConsciencePrefs = {
  burst: true,
  lateNight: true,
  weeklySpike: false,
};

/**
 * Boundary sanitizer for persisted settings and backup payloads. Tolerant
 * field-by-field: a non-object (or array) shape yields the defaults
 * wholesale, and inside an object each field keeps its value only when it
 * is a real boolean — otherwise that field alone falls back to its
 * default, so one bad stored key never nukes the surviving prefs. Always
 * returns a fresh object with exactly the three known fields.
 */
export function sanitizeConsciencePrefs(raw: unknown): ConsciencePrefs {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    return { ...DEFAULT_CONSCIENCE_PREFS };
  }
  const p = raw as Record<string, unknown>;
  return {
    burst: typeof p.burst === 'boolean' ? p.burst : DEFAULT_CONSCIENCE_PREFS.burst,
    lateNight: typeof p.lateNight === 'boolean' ? p.lateNight : DEFAULT_CONSCIENCE_PREFS.lateNight,
    weeklySpike:
      typeof p.weeklySpike === 'boolean' ? p.weeklySpike : DEFAULT_CONSCIENCE_PREFS.weeklySpike,
  };
}

/**
 * Persisted correction EVENT counters (true event history, unlike the
 * reviewOutcomes snapshot buckets): incremented once per editor save in
 * updateTx and classified by (wasNeedsReview, fieldChanged) at that site.
 */
export interface CorrectionEventCounters {
  /** Needs-review row saved with no field change (approve-as-is). */
  approveAsIs: number;
  /** Needs-review row saved with a field change (fix). */
  fixFields: number;
  /** Never-flagged row edited through the editor. */
  editNeverReviewed: number;
}

export const DEFAULT_CORRECTION_EVENT_COUNTERS: CorrectionEventCounters = {
  approveAsIs: 0,
  fixFields: 0,
  editNeverReviewed: 0,
};

export type CorrectionEventKind = keyof CorrectionEventCounters;

function sanitizeCounterValue(raw: unknown): number {
  return typeof raw === 'number' && Number.isSafeInteger(raw) && raw >= 0 ? raw : 0;
}

/**
 * Boundary sanitizer for persisted correction counters (settings + backup
 * payloads). Optional-tolerant like sanitizeConsciencePrefs: non-object
 * shapes yield the defaults wholesale; inside an object each counter keeps
 * its value only when it is a safe non-negative integer — otherwise that
 * field alone falls back to 0. Always returns a fresh object.
 */
export function sanitizeCorrectionEventCounters(raw: unknown): CorrectionEventCounters {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    return { ...DEFAULT_CORRECTION_EVENT_COUNTERS };
  }
  const p = raw as Record<string, unknown>;
  return {
    approveAsIs: sanitizeCounterValue(p.approveAsIs),
    fixFields: sanitizeCounterValue(p.fixFields),
    editNeverReviewed: sanitizeCounterValue(p.editNeverReviewed),
  };
}

/**
 * Classifies one editor save. A no-change save on a never-flagged row is
 * not a correction event (null — no counter moves).
 */
export function classifyCorrectionEvent(
  wasNeedsReview: boolean,
  fieldChanged: boolean,
): CorrectionEventKind | null {
  if (fieldChanged) return wasNeedsReview ? 'fixFields' : 'editNeverReviewed';
  return wasNeedsReview ? 'approveAsIs' : null;
}

export interface CorrectionFixRate {
  /** fixFields / (approveAsIs + fixFields), or null when no reviewed event yet. */
  rate: number | null;
  /** approveAsIs + fixFields — the denominator (reviewed saves only). */
  reviewedEvents: number;
}

/**
 * Correction-rate readout over the persisted EVENT counters (v1.1.0 plan
 * item 13): the share of flagged-row saves that needed a field fix.
 * Low (<5%) means the confidence bar flags too much; high (>30%) means it
 * flags too little. editNeverReviewed stays out of both sides — those
 * rows were never flagged, so they say nothing about the bar. Counter
 * values pass the same sanitizer as the boundary, so a corrupt in-memory
 * shape can never yield NaN/Infinity.
 */
export function correctionFixRate(
  counters: CorrectionEventCounters,
): CorrectionFixRate {
  const clean = sanitizeCorrectionEventCounters(counters);
  const reviewedEvents = clean.approveAsIs + clean.fixFields;
  return {
    rate: reviewedEvents > 0 ? clean.fixFields / reviewedEvents : null,
    reviewedEvents,
  };
}

/**
 * Bill-reminder opt-in flag (T-D2). Device-local by construction: the OS
 * notification permission is per-device/install, so this flag is persisted
 * in store settings only and NEVER rides backup payloads (see
 * buildBackupPayload) — restoring a backup on another device must not
 * claim its permission state. Boundary sanitizer (themeMode pattern):
 * exact booleans survive, anything else is null so hydrate keeps the
 * in-memory prior (default false).
 */
export function sanitizeBillRemindersOptIn(raw: unknown): boolean | null {
  return raw === true ? true : raw === false ? false : null;
}

/**
 * Overdue once-ever cap (T-D2): one persisted key per (billKey, due date)
 * whose overdue reminder was already scheduled, so the pure util's
 * once-per-computation overdue intent cannot re-remind on every sync.
 * 500 keys bound the settings payload for decades of monthly bills; the
 * cap keeps the newest (tail), which is safe because an evicted key's due
 * date is a past occurrence that no longer emits overdue intents once
 * paid/superseded.
 */
export const BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX = 500;
const BILL_REMINDER_DUE_DATE_KEY_RE = /^(\d{4})-(\d{2})-(\d{2})$/;
const BILL_REMINDER_KEY_CONTROL_CHARS = /[\u0000-\u001f\u007f]/;

function isValidBillReminderDueDateKey(raw: unknown): raw is string {
  if (typeof raw !== 'string') return false;
  const m = BILL_REMINDER_DUE_DATE_KEY_RE.exec(raw);
  if (!m) return false;
  const month = Number(m[2]);
  const day = Number(m[3]);
  return month >= 1 && month <= 12 && day >= 1 && day <= 31;
}

/**
 * The one persisted spelling of an overdue fired-set entry:
 * `${billKey}|${dueDateKey}` (billKey verbatim apart from trimming
 * surrounding whitespace; pipes inside a billKey ride along — the due
 * date is always the trailing segment). Null for unusable parts, so a
 * malformed intent can never mint a persisted key.
 */
export function billReminderOverdueKey(billKey: unknown, dueDateKey: unknown): string | null {
  if (typeof billKey !== 'string') return null;
  if (BILL_REMINDER_KEY_CONTROL_CHARS.test(billKey)) return null;
  const cleanBillKey = billKey.trim();
  if (!cleanBillKey || cleanBillKey.length > 120) return null;
  if (!isValidBillReminderDueDateKey(dueDateKey)) return null;
  return `${cleanBillKey}|${dueDateKey}`;
}

function isValidBillReminderOverdueKey(raw: unknown): raw is string {
  if (typeof raw !== 'string' || raw.length < 1 || raw.length > 200) return false;
  if (BILL_REMINDER_KEY_CONTROL_CHARS.test(raw)) return false;
  const sep = raw.length - 11;
  if (sep < 1 || raw[sep] !== '|') return false;
  const billKey = raw.slice(0, sep);
  if (!billKey || billKey.trim() !== billKey) return false;
  return isValidBillReminderDueDateKey(raw.slice(sep + 1));
}

/**
 * Boundary sanitizer for the persisted overdue fired-set (settings +
 * store actions): non-arrays yield []; entries survive only as exact
 * billReminderOverdueKey spellings (validated, never rebuilt, so a pipe
 * inside a billKey round-trips); duplicates drop (first wins); capped at
 * BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX keeping the newest tail.
 */
export function sanitizeBillReminderOverdueFiredKeys(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const out: string[] = [];
  for (const item of raw) {
    if (!isValidBillReminderOverdueKey(item) || seen.has(item)) continue;
    seen.add(item);
    out.push(item);
  }
  return out.slice(-BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX);
}

/** Merges newly fired overdue keys into the persisted set. Never mutates input. */
export function withBillReminderOverdueFiredKeys(existing: unknown, additions: unknown): string[] {
  return sanitizeBillReminderOverdueFiredKeys([
    ...sanitizeBillReminderOverdueFiredKeys(existing),
    ...sanitizeBillReminderOverdueFiredKeys(additions),
  ]);
}

/** Increments one counter (null kind = unchanged copy). Never mutates input. */
export function applyCorrectionEvent(
  counters: CorrectionEventCounters | null | undefined,
  kind: CorrectionEventKind | null,
): CorrectionEventCounters {
  const base = sanitizeCorrectionEventCounters(counters ?? undefined);
  if (kind === null) return base;
  return { ...base, [kind]: base[kind] + 1 };
}

function isDefaultConsciencePrefs(prefs: ConsciencePrefs): boolean {
  return (
    prefs.burst === DEFAULT_CONSCIENCE_PREFS.burst &&
    prefs.lateNight === DEFAULT_CONSCIENCE_PREFS.lateNight &&
    prefs.weeklySpike === DEFAULT_CONSCIENCE_PREFS.weeklySpike
  );
}

const INSIGHT_DISMISSAL_KEY_MAX_LENGTH = 120;
const INSIGHT_DISMISSALS_MAX_ENTRIES = 200;
const INSIGHT_DISMISSAL_CONTROL_CHARS = /[\u0000-\u001f\u007f]/;

/**
 * Boundary sanitizer for insight dismissals (key -> dismissedAtMs).
 * Loosely validated: non-object/array shapes yield {}; a key survives when
 * it is 1..120 chars with no control characters (kept verbatim, never
 * trimmed — the exact string is what consumers look up), and a value
 * survives only when it is a safe integer >= 0. Capped at 200 entries,
 * newest (largest dismissedAtMs) kept; ties at the cap keep the
 * lexicographically smallest keys first, so pruning is deterministic.
 */
export function sanitizeInsightDismissals(raw: unknown): Record<string, number> {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return {};
  const valid: [string, number][] = [];
  for (const [key, value] of Object.entries(raw as Record<string, unknown>)) {
    if (key.length < 1 || key.length > INSIGHT_DISMISSAL_KEY_MAX_LENGTH) continue;
    if (INSIGHT_DISMISSAL_CONTROL_CHARS.test(key)) continue;
    if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0) continue;
    valid.push([key, value]);
  }
  valid.sort(
    (a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0),
  );
  const out: Record<string, number> = {};
  for (const [key, value] of valid.slice(0, INSIGHT_DISMISSALS_MAX_ENTRIES)) {
    out[key] = value;
  }
  return out;
}

/**
 * Severity-versioned dismissal key: `${kind}:${id}:${severity}`. Callers
 * pass a severity BUCKET (e.g. a spike's pctOver bucket or a card's
 * utilization bucket), never a raw float: dismissing today's warning at
 * one severity must not hide tomorrow's bigger alert, so a higher
 * severity bucket produces a different key and the alert reappears.
 * Severity is clamped to an integer >= 0 (floats truncate; non-finite
 * becomes 0). kind/id are used verbatim when strings, else ''. A result
 * over 120 chars is dropped by sanitizeInsightDismissals at the persist
 * boundary, so callers pass compact ids (category, billId, card key,
 * txId or merchant).
 */
export function insightDismissalKey(kind: string, id: string, severity: number): string {
  const cleanKind = typeof kind === 'string' ? kind : '';
  const cleanId = typeof id === 'string' ? id : '';
  const cleanSeverity = Number.isFinite(severity) ? Math.max(0, Math.trunc(severity)) : 0;
  return `${cleanKind}:${cleanId}:${cleanSeverity}`;
}

/**
 * Pure lookup for consumers/tests: true only when `key` is present in
 * `dismissals` with a valid dismissedAtMs (safe integer >= 0). Build the
 * lookup key with insightDismissalKey so the severity bucket matches the
 * one stamped at dismissal time.
 */
export function isInsightDismissed(
  dismissals: Record<string, number> | null | undefined,
  key: string,
): boolean {
  if (!dismissals || typeof dismissals !== 'object' || Array.isArray(dismissals)) return false;
  if (typeof key !== 'string' || !key) return false;
  if (!Object.prototype.hasOwnProperty.call(dismissals, key)) return false;
  const value = (dismissals as Record<string, unknown>)[key];
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0;
}

export interface BackupSettingsSnapshot {
  monthlyLimitPaise: number;
  categoryLimitsPaise: Record<string, number>;
  themeMode: ThemeMode;
  stealth: boolean;
  hapticsEnabled: boolean;
  numberFormat?: NumberGrouping;
  dateFormat?: DateFormatPref;
  merchantCategories?: MerchantCategoryMap;
  customCategories?: CategoryEntry[];
  hiddenCategoryIds?: string[];
  profileName?: string;
  lockTimeoutMs?: number;
  homeBannerDismissedForPeriod?: string;
  trackedBills?: TrackedBill[];
  goals?: Goal[];
  challenges?: Challenge[];
  budgets?: BudgetRow[];
  accounts?: AccountRow[];
  consciencePrefs?: ConsciencePrefs;
  insightDismissals?: Record<string, number>;
  rules?: StoredRule[];
  homeSectionOrder?: HomeSectionId[];
  homeHiddenSections?: HomeSectionId[];
}

/**
 * Mirrors the planned billSchedule TrackedBill shape. Boundary sanitizer for
 * persisted settings and backup payloads: drops invalid rows, caps at 200
 * bills, merchant 1-60 chars, amount safe-int > 0, cadence enum, finite
 * timestamps. A bill whose paymentsMade reaches totalPayments is ended.
 * `anchorMs` (immutable recurrence anchor) is preserved when valid
 * (finite number > 0, rounded like nextDueMs); a present-but-invalid
 * anchor is dropped (omitted), never fabricated. Legacy rows with NO
 * anchorMs migrate once from nextDueMs (the billSchedule fallback) —
 * idempotent, because the derived value is present and valid on
 * re-sanitize, so later nextDueMs changes never move it.
 */
export function sanitizeTrackedBills(raw: unknown): TrackedBill[] {
  if (!Array.isArray(raw)) return [];
  const seenIds = new Set<string>();
  const out: TrackedBill[] = [];
  for (const item of raw) {
    if (out.length >= 200) break;
    if (!item || typeof item !== 'object') continue;
    const b = item as Record<string, unknown>;
    const id = typeof b.id === 'string' ? b.id.trim() : '';
    if (!id || id.length > 80 || seenIds.has(id)) continue;
    const merchant = typeof b.merchant === 'string' ? b.merchant.trim() : '';
    if (!merchant || merchant.length > 60) continue;
    if (typeof b.amountPaise !== 'number' || !Number.isSafeInteger(b.amountPaise) || b.amountPaise <= 0) continue;
    if (b.cadence !== 'Weekly' && b.cadence !== 'Monthly' && b.cadence !== 'Yearly') continue;
    if (typeof b.nextDueMs !== 'number' || !Number.isFinite(b.nextDueMs) || b.nextDueMs <= 0) continue;
    seenIds.add(id);
    const paymentsMade =
      typeof b.paymentsMade === 'number' && Number.isSafeInteger(b.paymentsMade) && b.paymentsMade >= 0
        ? b.paymentsMade
        : 0;
    const totalPayments =
      typeof b.totalPayments === 'number' && Number.isSafeInteger(b.totalPayments) && b.totalPayments > 0
        ? b.totalPayments
        : null;
    const ended = totalPayments !== null && paymentsMade >= totalPayments;
    const fundingRaw = typeof b.fundingAccountKey === 'string' ? b.fundingAccountKey.trim() : '';
    const noteRaw = typeof b.note === 'string' ? b.note.trim() : '';
    const nextDueRounded = Math.round(b.nextDueMs);
    const validAnchor =
      typeof b.anchorMs === 'number' && Number.isFinite(b.anchorMs) && b.anchorMs > 0
        ? Math.round(b.anchorMs)
        : null;
    // Valid anchor: preserve. Absent anchor (legacy row): migrate once
    // from nextDueMs. Present-but-invalid: drop (omit), never fabricate.
    const anchorMs =
      validAnchor !== null && validAnchor > 0
        ? validAnchor
        : b.anchorMs === undefined
          ? nextDueRounded
          : null;
    out.push({
      id,
      merchant,
      amountPaise: b.amountPaise,
      cadence: b.cadence,
      nextDueMs: nextDueRounded,
      ...(anchorMs !== null ? { anchorMs } : {}),
      lastPaidMs:
        typeof b.lastPaidMs === 'number' && Number.isFinite(b.lastPaidMs) && b.lastPaidMs > 0
          ? Math.round(b.lastPaidMs)
          : null,
      paymentsMade,
      totalPayments,
      fundingAccountKey: fundingRaw ? fundingRaw.slice(0, 120) : null,
      active: ended ? false : typeof b.active === 'boolean' ? b.active : true,
      note: noteRaw ? noteRaw.slice(0, 200) : null,
    });
  }
  return out;
}

/**
 * Boundary sanitizer for persisted settings and backup payloads: drops
 * invalid rows, caps at 50 goals, name 1-60 chars, target safe-int > 0,
 * targetDateMs finite-or-null, linkedTxIds deduped (cap 500/goal). One
 * transaction funds at most one goal: a txId already linked to an earlier
 * goal is stripped from later goals (first goal wins), matching the
 * cross-goal cap the store actions enforce.
 */
export function sanitizeGoals(raw: unknown): Goal[] {
  if (!Array.isArray(raw)) return [];
  const seenIds = new Set<string>();
  const seenTxIds = new Set<string>();
  const out: Goal[] = [];
  for (const item of raw) {
    if (out.length >= 50) break;
    if (!item || typeof item !== 'object') continue;
    const g = item as Record<string, unknown>;
    const id = typeof g.id === 'string' ? g.id.trim() : '';
    if (!id || id.length > 80 || seenIds.has(id)) continue;
    const name = typeof g.name === 'string' ? g.name.trim() : '';
    if (!name || name.length > 60) continue;
    if (typeof g.targetPaise !== 'number' || !Number.isSafeInteger(g.targetPaise) || g.targetPaise <= 0) continue;
    seenIds.add(id);
    const linkedTxIds: string[] = [];
    if (Array.isArray(g.linkedTxIds)) {
      const seenLinked = new Set<string>();
      for (const v of g.linkedTxIds) {
        if (typeof v !== 'string') continue;
        const txId = v.trim();
        if (!txId || seenLinked.has(txId) || seenTxIds.has(txId)) continue;
        seenLinked.add(txId);
        seenTxIds.add(txId);
        linkedTxIds.push(txId);
        if (linkedTxIds.length >= 500) break;
      }
    }
    out.push({
      id,
      name,
      targetPaise: g.targetPaise,
      targetDateMs:
        typeof g.targetDateMs === 'number' && Number.isFinite(g.targetDateMs)
          ? Math.round(g.targetDateMs)
          : null,
      createdAtMs:
        typeof g.createdAtMs === 'number' && Number.isFinite(g.createdAtMs) ? Math.round(g.createdAtMs) : 0,
      linkedTxIds,
      active: typeof g.active === 'boolean' ? g.active : true,
    });
  }
  return out;
}

/**
 * Boundary sanitizer for persisted settings and backup payloads: drops
 * invalid rows, caps at 20 challenges, name 1-60 chars, dailyLimitPaise
 * safe-int > 0, graceDaysAllowed int 0..30 then clamped to the window
 * length in days (totalDays = floor((endMs-startMs)/DAY_MS)+1, matching
 * the challenges classifier's inclusive day counting),
 * finite start/end with endMs >= startMs and a window of at most 366
 * days (endMs - startMs), createdAtMs finite-or-0, unique ids, active
 * defaults true. The clamp matters: the classifier nulls any challenge
 * whose grace exceeds its window, so an unclamped grace (e.g. 5 on a
 * 3-day window) would be permanently unavailable. Challenge truth
 * itself is never stored here; it is derived daily from spend.
 */
export function sanitizeChallenges(raw: unknown): Challenge[] {
  if (!Array.isArray(raw)) return [];
  const seenIds = new Set<string>();
  const out: Challenge[] = [];
  for (const item of raw) {
    if (out.length >= 20) break;
    if (!item || typeof item !== 'object') continue;
    const c = item as Record<string, unknown>;
    const id = typeof c.id === 'string' ? c.id.trim() : '';
    if (!id || id.length > 80 || seenIds.has(id)) continue;
    const name = typeof c.name === 'string' ? c.name.trim() : '';
    if (!name || name.length > 60) continue;
    if (typeof c.dailyLimitPaise !== 'number' || !Number.isSafeInteger(c.dailyLimitPaise) || c.dailyLimitPaise <= 0) continue;
    if (
      typeof c.graceDaysAllowed !== 'number' ||
      !Number.isSafeInteger(c.graceDaysAllowed) ||
      c.graceDaysAllowed < 0 ||
      c.graceDaysAllowed > 30
    ) continue;
    if (typeof c.startMs !== 'number' || !Number.isFinite(c.startMs)) continue;
    if (typeof c.endMs !== 'number' || !Number.isFinite(c.endMs)) continue;
    if (c.endMs < c.startMs || c.endMs - c.startMs > 366 * DAY_MS) continue;
    seenIds.add(id);
    const startMs = Math.round(c.startMs);
    const endMs = Math.round(c.endMs);
    const totalDays = Math.floor((endMs - startMs) / DAY_MS) + 1;
    out.push({
      id,
      name,
      dailyLimitPaise: c.dailyLimitPaise,
      graceDaysAllowed: Math.min(c.graceDaysAllowed, totalDays),
      startMs,
      endMs,
      createdAtMs:
        typeof c.createdAtMs === 'number' && Number.isFinite(c.createdAtMs) ? Math.round(c.createdAtMs) : 0,
      active: typeof c.active === 'boolean' ? c.active : true,
    });
  }
  return out;
}

/**
 * Boundary sanitizer for persisted settings and backup payloads: drops
 * invalid rows, caps at 60 budgets, category trimmed 1-60 chars, kind enum
 * (LIMIT/EXPECTED/TARGET), basePaise safe-int > 0, cycleStartDay int 1..28
 * else 1, createdAtMs finite-or-0, unique ids, active defaults true.
 * One row per category: kind is a property of the category's single row,
 * so duplicates for a category keep the LATEST createdAtMs (a tie keeps
 * the later row in the array) and the 60 cap applies after that dedupe.
 * Rollover exists on LIMIT rows only, so other kinds lose the flag here.
 */
export function sanitizeBudgets(raw: unknown): BudgetRow[] {
  if (!Array.isArray(raw)) return [];
  const seenIds = new Set<string>();
  const byCategory = new Map<string, BudgetRow>();
  for (const item of raw) {
    if (!item || typeof item !== 'object') continue;
    const b = item as Record<string, unknown>;
    const id = typeof b.id === 'string' ? b.id.trim() : '';
    if (!id || id.length > 80 || seenIds.has(id)) continue;
    const category = typeof b.category === 'string' ? b.category.trim() : '';
    if (!category || category.length > 60) continue;
    if (b.kind !== 'LIMIT' && b.kind !== 'EXPECTED' && b.kind !== 'TARGET') continue;
    if (typeof b.basePaise !== 'number' || !Number.isSafeInteger(b.basePaise) || b.basePaise <= 0) continue;
    seenIds.add(id);
    const row: BudgetRow = {
      id,
      category,
      kind: b.kind,
      basePaise: b.basePaise,
      rolloverEnabled: b.kind === 'LIMIT' && b.rolloverEnabled === true,
      cycleStartDay:
        typeof b.cycleStartDay === 'number' &&
        Number.isSafeInteger(b.cycleStartDay) &&
        b.cycleStartDay >= 1 &&
        b.cycleStartDay <= 28
          ? b.cycleStartDay
          : 1,
      createdAtMs:
        typeof b.createdAtMs === 'number' && Number.isFinite(b.createdAtMs) ? Math.round(b.createdAtMs) : 0,
      active: typeof b.active === 'boolean' ? b.active : true,
    };
    const existing = byCategory.get(category);
    if (!existing || row.createdAtMs >= existing.createdAtMs) {
      byCategory.set(category, row);
    }
  }
  return [...byCategory.values()].slice(0, 60);
}

/**
 * Migration-on-read: `budgets` rows are truth once present. When the slice
 * is empty (old installs, older backups), LIMIT rows are synthesised from
 * the legacy categoryLimitsPaise map so no surface loses a budget; the
 * first budgets write seeds the real slice from these rows (see the store
 * upsert) and they become ordinary rows from then on. Invalid legacy
 * entries are skipped; finite positive floats round like the legacy
 * sanitizer. Synthesised rows are never persisted by this helper itself.
 */
export function effectiveBudgets(
  budgets: readonly BudgetRow[],
  categoryLimitsPaise: Record<string, number>,
): BudgetRow[] {
  if (budgets.length > 0) return [...budgets];
  const out: BudgetRow[] = [];
  for (const [category, value] of Object.entries(categoryLimitsPaise)) {
    if (!category.trim() || category.length > 60) continue;
    if (typeof value !== 'number' || !Number.isFinite(value) || value <= 0) continue;
    const basePaise = Math.round(value);
    if (!Number.isSafeInteger(basePaise) || basePaise <= 0) continue;
    out.push({
      id: `legacy-${category}`,
      category,
      kind: 'LIMIT',
      basePaise,
      rolloverEnabled: false,
      cycleStartDay: 1,
      createdAtMs: 0,
      active: true,
    });
  }
  return out;
}

/**
 * Write-through from budget rows to the legacy categoryLimitsPaise map that
 * Pulse/pill/preview still read, so there is ONE truth with two spellings:
 * - next row is an active LIMIT -> its base is written to its category.
 * - otherwise (deleted, kind changed away from LIMIT, deactivated, or the
 *   row moved category) -> the prev category key is removed ONLY when it
 *   still equals the prev row's base, i.e. only the value this row wrote.
 *   A divergent legacy value (re-set by the old limit UI since) is never
 *   clobbered. Returns a new map; the input is not mutated.
 */
export function applyBudgetWriteThrough(
  categoryLimitsPaise: Record<string, number>,
  prevRow: BudgetRow | null,
  nextRow: BudgetRow | null,
): Record<string, number> {
  const next = { ...categoryLimitsPaise };
  const nextWritesLegacy =
    nextRow !== null && nextRow.kind === 'LIMIT' && nextRow.active;
  if (prevRow) {
    const sameCategoryLiveLimit =
      nextWritesLegacy && nextRow !== null && nextRow.category === prevRow.category;
    if (!sameCategoryLiveLimit && next[prevRow.category] === prevRow.basePaise) {
      delete next[prevRow.category];
    }
  }
  if (nextWritesLegacy && nextRow) {
    next[nextRow.category] = nextRow.basePaise;
  }
  return next;
}

const ACCOUNT_TYPES: readonly AccountType[] = ['bank', 'card', 'loan', 'wallet', 'unknown'];

/**
 * Boundary sanitizer for persisted settings and backup payloads: drops
 * invalid rows, caps at 100 accounts, unique canonical keys (first wins).
 * The key is truth: it must parse via parseAccountKey AND equal its own
 * canonical accountKeyFor form (non-canonical keys are dropped, never
 * silently rewritten), and bankName/accountMask are overwritten from the
 * parsed key segments so a row can never disagree with its key. Type
 * falls back to 'unknown' (renders partial, never guessed); inferred
 * defaults false when missing/non-boolean (backfill writes true
 * explicitly); creditLimitPaise is safe-int > 0 else null; statementDay
 * is int 1..28 else null; createdAtMs finite >= 0 rounded else 0; active
 * defaults true.
 */
export function sanitizeAccounts(raw: unknown): AccountRow[] {
  if (!Array.isArray(raw)) return [];
  const seenKeys = new Set<string>();
  const out: AccountRow[] = [];
  for (const item of raw) {
    if (out.length >= 100) break;
    if (!item || typeof item !== 'object') continue;
    const a = item as Record<string, unknown>;
    const key = typeof a.key === 'string' ? a.key.trim() : '';
    const parsed = parseAccountKey(key);
    if (!parsed || accountKeyFor(parsed) !== key || seenKeys.has(key)) continue;
    seenKeys.add(key);
    out.push({
      key,
      bankName: parsed.bank,
      accountMask: parsed.mask,
      type:
        typeof a.type === 'string' && (ACCOUNT_TYPES as readonly string[]).includes(a.type)
          ? (a.type as AccountType)
          : 'unknown',
      inferred: typeof a.inferred === 'boolean' ? a.inferred : false,
      creditLimitPaise:
        typeof a.creditLimitPaise === 'number' &&
        Number.isSafeInteger(a.creditLimitPaise) &&
        a.creditLimitPaise > 0
          ? a.creditLimitPaise
          : null,
      statementDay:
        typeof a.statementDay === 'number' &&
        Number.isSafeInteger(a.statementDay) &&
        a.statementDay >= 1 &&
        a.statementDay <= 28
          ? a.statementDay
          : null,
      createdAtMs:
        typeof a.createdAtMs === 'number' && Number.isFinite(a.createdAtMs) && a.createdAtMs >= 0
          ? Math.round(a.createdAtMs)
          : 0,
      active: typeof a.active === 'boolean' ? a.active : true,
    });
  }
  return out;
}

/** Total persisted-rule rows, mirroring the store's 100-row slice cap. */
const RULES_MAX_TOTAL = 100;
/**
 * Slots reserved for system templates inside that total, mirroring
 * `SYSTEM_BUILTIN_RULES.length` (templates b1..b10) in useKharchaStore:
 * ensureSystemRules there slices user rows to `100 - systemRows.length`.
 * Mirrored rather than imported because the store imports this module
 * (a value import back would be a cycle; the store import above is
 * type-only for the same reason).
 */
const RULES_SYSTEM_RESERVED = 10;
const RULES_MAX_USER = RULES_MAX_TOTAL - RULES_SYSTEM_RESERVED;

/**
 * Recognized built-in template ids (`system-builtin-b1`..`b10` in the
 * store, mirrored here). Only these rows may occupy the reserved system
 * slots: a non-template row merely flagged `system:true` (e.g. a tampered
 * backup) counts as an ordinary user-class row for the cap, so it can
 * neither consume a template slot nor evict user rules by priority.
 */
const TEMPLATE_RULE_IDS: ReadonlySet<string> = new Set(
  Array.from({ length: RULES_SYSTEM_RESERVED }, (_, i) => `system-builtin-b${i + 1}`),
);

/**
 * Boundary sanitizer for persisted settings and backup payloads. The store
 * boundary IS the rule validation table: every row must pass validateRule
 * (the single source shared with the editor/engine) or it drops silently —
 * never partially repaired into a different rule. Non-arrays yield [].
 * `usageCount` is a store-managed extra key validateRule would reject as
 * unknown, so it is stripped before validation and re-attached after:
 * kept only as a safe integer >= 0, else 0. `system` needs no workaround:
 * validateRule round-trips a boolean system flag, preserved exactly
 * (true/false kept, absent stays absent). Unique ids, first VALID wins.
 * Cap mirrors the store total (see RULES_SYSTEM_RESERVED), classified by
 * recognized template id BEFORE either cap: template rows (see
 * TEMPLATE_RULE_IDS) keep the reserved slots wherever they appear, every
 * other valid row — user rules and non-template system-flagged rows alike
 * — fills the remaining slots in input order. The total can therefore
 * never exceed 100 by construction; there is no system-first rebuild.
 */
export function sanitizeRules(raw: unknown): StoredRule[] {
  if (!Array.isArray(raw)) return [];
  const seenIds = new Set<string>();
  const out: StoredRule[] = [];
  let userCount = 0;
  let templateCount = 0;
  for (const item of raw) {
    if (userCount >= RULES_MAX_USER && templateCount >= RULES_SYSTEM_RESERVED) break;
    if (!item || typeof item !== 'object' || Array.isArray(item)) continue;
    const { usageCount, ...candidate } = item as Record<string, unknown>;
    const res = validateRule(candidate);
    if (!res.ok) continue;
    if (seenIds.has(res.rule.id)) continue;
    if (TEMPLATE_RULE_IDS.has(res.rule.id)) {
      if (templateCount >= RULES_SYSTEM_RESERVED) continue;
      templateCount += 1;
    } else {
      if (userCount >= RULES_MAX_USER) continue;
      userCount += 1;
    }
    seenIds.add(res.rule.id);
    out.push({
      ...res.rule,
      usageCount:
        typeof usageCount === 'number' && Number.isSafeInteger(usageCount) && usageCount >= 0
          ? usageCount
          : 0,
    });
  }
  return out;
}

/**
 * Shared two-pass apply-to-past transform (preview and commit must use
 * this one function so they can never diverge): system templates enrich
 * first, then user rules evaluate the enriched rows, mirroring native
 * capture. A row blocked by EITHER pass is restored to its original
 * object — pass 2 alone would otherwise persist pass 1's enrichment for
 * a pass-2-blocked row (and vice versa), contradicting "kept as-is".
 * Blocked detection only runs for rows a pass actually changed, via a
 * single-row replay of that pass (applyRulesToPast returns the input ref
 * for blocked rows, with no per-row flag). Inputs are never mutated.
 */
export function applyRulesToPastTwoPass<T extends RulePastTx>(
  rules: readonly StoredRule[],
  txs: readonly T[],
): { txs: T[]; changedCount: number; blockedCount: number } {
  const systemRules = rules.filter((r) => r.system === true);
  const userRules = rules.filter((r) => r.system !== true);
  const isTransferRow = (tx: T): boolean =>
    tx.category === 'Transfer' ||
    (tx as { paymentMethod?: string | null }).paymentMethod?.trim().toUpperCase() === 'TRANSFER';
  const out: T[] = [];
  let changedCount = 0;
  let blockedCount = 0;

  for (const original of txs) {
    if (original.isDeleted || original.userEdited) {
      out.push(original);
      continue;
    }

    const systemPass = applyRulesToPast(systemRules, [original]);
    blockedCount += systemPass.blockedCount;
    if (systemPass.blockedCount > 0) {
      out.push(original);
      continue;
    }

    let enriched = systemPass.txs[0];
    if (isTransferRow(original) && enriched.category !== 'Transfer') {
      enriched = { ...enriched, category: 'Transfer' };
    }

    const userPass = applyRulesToPast(userRules, [enriched]);
    blockedCount += userPass.blockedCount;
    if (userPass.blockedCount > 0) {
      out.push(original);
      continue;
    }

    let result = userPass.txs[0];
    if (isTransferRow(original) && result.category !== 'Transfer') {
      result = { ...result, category: 'Transfer' };
    }

    if (result.merchant === original.merchant && result.category === original.category) {
      out.push(original);
    } else {
      out.push(result);
      changedCount += 1;
    }
  }

  return { txs: out, changedCount, blockedCount };
}

/** Minimal hint shape backfill needs (accountHintsFromTxs output minus counts). */
export interface AccountBackfillHint {
  key: string;
  bank: string;
  mask: string;
}

/**
 * Adds one inferred row per hint key not already present. Existing rows
 * (active or inactive) block re-add, so a deactivated account is never
 * resurrected and a manually typed row is never downgraded; re-running
 * with the same hints is a no-op (idempotent). Hint keys must be
 * canonical; their parsed segments win over hint bank/mask. New rows are
 * type 'unknown' + inferred:true so surfaces render them partial
 * ('Add type'), never a guessed bank/card. Total capped at 100.
 * Inputs are not mutated.
 */
export function backfillAccountsFromHints(
  existing: readonly AccountRow[],
  hints: readonly AccountBackfillHint[],
): AccountRow[] {
  const out = sanitizeAccounts(Array.isArray(existing) ? existing : []);
  const present = new Set(out.map((a) => a.key));
  if (!Array.isArray(hints)) return out;
  for (const hint of hints) {
    if (out.length >= 100) break;
    if (!hint || typeof hint !== 'object' || typeof hint.key !== 'string') continue;
    const key = hint.key.trim();
    const parsed = parseAccountKey(key);
    if (!parsed || accountKeyFor(parsed) !== key || present.has(key)) continue;
    present.add(key);
    out.push({
      key,
      bankName: parsed.bank,
      accountMask: parsed.mask,
      type: 'unknown',
      inferred: true,
      creditLimitPaise: null,
      statementDay: null,
      createdAtMs: 0,
      active: true,
    });
  }
  return out;
}

/**
 * DB v7 transaction outcome fields (ParseOutcome consumption). Native keys
 * are evidenceSnippet/outcomeKind/confidence/reviewReason/groupId
 * (KharchaDb StoredTransaction.toMap); manual/pre-v7 rows carry null.
 * These sanitizers are the JS defence layer at every boundary (native
 * hydrate, backup build, backup restore): invalid outcome fields degrade
 * to null and NEVER reject the transaction itself.
 */
export const EVIDENCE_SNIPPET_MAX_CODEPOINTS = 120;

/** Closed ParseOutcome kinds core actually emits (transfer is a paymentMethod/category, never a kind). */
export const TX_OUTCOME_KINDS = [
  'debit',
  'credit',
  'card_bill',
  'upcoming',
  'financial_unparsed',
  'non_financial',
] as const;
export type TxOutcomeKind = (typeof TX_OUTCOME_KINDS)[number];
const TX_OUTCOME_KIND_SET: ReadonlySet<string> = new Set(TX_OUTCOME_KINDS);
const TX_CONTROL_CHARS = /[\u0000-\u001f\u007f-\u009f]/;

/**
 * Snippet: string only, single-line (any control char incl. newline/tab
 * drops it to null — never partial-scrubbed), trimmed, blank -> null.
 * Overlong input truncates to 120 CODEPOINTS via [...str] (never slice,
 * which can split a surrogate pair) as defence; core/Kotlin already cap.
 */
export function sanitizeEvidenceSnippet(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  if (TX_CONTROL_CHARS.test(raw)) return null;
  const trimmed = raw.trim();
  if (!trimmed) return null;
  const chars = [...trimmed];
  if (chars.length <= EVIDENCE_SNIPPET_MAX_CODEPOINTS) return trimmed;
  const cut = chars.slice(0, EVIDENCE_SNIPPET_MAX_CODEPOINTS).join('').trimEnd();
  return cut ? cut : null;
}

/** Outcome kind: closed whitelist, exact match, else null. */
export function sanitizeOutcomeKind(raw: unknown): string | null {
  return typeof raw === 'string' && TX_OUTCOME_KIND_SET.has(raw) ? raw : null;
}

/** Confidence: finite number in [0, 1], else null. */
export function sanitizeTxConfidence(raw: unknown): number | null {
  return typeof raw === 'number' && Number.isFinite(raw) && raw >= 0 && raw <= 1 ? raw : null;
}

/** Shared code-field sanitizer (reviewReason, groupId): non-blank single-line string, capped at 120 codepoints, else null. */
function sanitizeTxCode(raw: unknown): string | null {
  if (typeof raw !== 'string' || TX_CONTROL_CHARS.test(raw)) return null;
  const trimmed = raw.trim();
  if (!trimmed) return null;
  const chars = [...trimmed];
  if (chars.length <= EVIDENCE_SNIPPET_MAX_CODEPOINTS) return trimmed;
  const cut = chars.slice(0, EVIDENCE_SNIPPET_MAX_CODEPOINTS).join('').trimEnd();
  return cut ? cut : null;
}

export function sanitizeReviewReason(raw: unknown): string | null {
  return sanitizeTxCode(raw);
}

export function sanitizeTxGroupId(raw: unknown): string | null {
  return sanitizeTxCode(raw);
}

/**
 * Returns a fresh tx with the five DB v7 outcome fields sanitized (absent
 * -> null); every other field rides along verbatim. Never throws, never
 * drops the row.
 */
export function withSanitizedOutcomeFields(tx: KharchaTransaction): KharchaTransaction {
  if (!tx) return tx;
  return {
    ...tx,
    evidenceSnippet: sanitizeEvidenceSnippet(tx.evidenceSnippet),
    outcomeKind: sanitizeOutcomeKind(tx.outcomeKind),
    confidence: sanitizeTxConfidence(tx.confidence),
    reviewReason: sanitizeReviewReason(tx.reviewReason),
    groupId: sanitizeTxGroupId(tx.groupId),
  };
}

function nullableCardBillPaise(raw: unknown): number | null {
  return typeof raw === 'number' && Number.isSafeInteger(raw) && raw >= 0 ? raw : null;
}

function nullableCardBillString(raw: unknown): string | null {
  return typeof raw === 'string' && raw.trim() ? raw : null;
}

/**
 * Boundary sanitizer for native card bills (getCardBills): drops rows
 * without a safe-integer id, non-empty sender, or finite receivedMs;
 * amounts are safe-int paise >= 0 else null; a min-due above the total
 * is dropped to null (core already guards min <= total). Canonical
 * fields only — the native map's short aliases (issuer/totalPaise/mask/
 * createdMs) are not carried. Caps at 200, mirroring the native limit.
 */
export function sanitizeCardBills(raw: unknown): CardBill[] {
  if (!Array.isArray(raw)) return [];
  const out: CardBill[] = [];
  for (const item of raw) {
    if (out.length >= 200) break;
    if (!item || typeof item !== 'object') continue;
    const b = item as Record<string, unknown>;
    if (typeof b.id !== 'number' || !Number.isSafeInteger(b.id)) continue;
    const sender = nullableCardBillString(b.sender);
    if (sender === null) continue;
    if (typeof b.receivedMs !== 'number' || !Number.isFinite(b.receivedMs)) continue;
    const totalDuePaise = nullableCardBillPaise(b.totalDuePaise);
    const minRaw = nullableCardBillPaise(b.minDuePaise);
    const minDuePaise = totalDuePaise !== null && minRaw !== null && minRaw > totalDuePaise ? null : minRaw;
    out.push({
      id: b.id,
      sender,
      bankName: nullableCardBillString(b.bankName),
      accountMask: nullableCardBillString(b.accountMask),
      totalDuePaise,
      minDuePaise,
      dueMs:
        typeof b.dueMs === 'number' && Number.isFinite(b.dueMs) ? Math.round(b.dueMs) : null,
      receivedMs: Math.round(b.receivedMs),
    });
  }
  return out;
}

export function buildBackupPayload(
  snapshot: BackupSettingsSnapshot & { transactions: KharchaTransaction[] }
) {
  const profileName = sanitizeProfileName(snapshot.profileName);
  const lockTimeoutMs = sanitizeLockTimeoutMs(snapshot.lockTimeoutMs);
  const homeBannerDismissedForPeriod = sanitizeHomeBannerDismissedForPeriod(
    snapshot.homeBannerDismissedForPeriod,
  );
  const cleanBills = sanitizeTrackedBills(snapshot.trackedBills);
  const cleanGoals = sanitizeGoals(snapshot.goals);
  const cleanChallenges = sanitizeChallenges(snapshot.challenges);
  const cleanBudgets = sanitizeBudgets(snapshot.budgets);
  const cleanAccounts = sanitizeAccounts(snapshot.accounts);
  const cleanConsciencePrefs = sanitizeConsciencePrefs(snapshot.consciencePrefs);
  const cleanInsightDismissals = sanitizeInsightDismissals(snapshot.insightDismissals);
  const cleanRules = sanitizeRules(snapshot.rules);
  const cleanHomeLayout = sanitizeHomeLayout(snapshot.homeSectionOrder, snapshot.homeHiddenSections);
  const cleanNumberFormat = sanitizeNumberFormat(snapshot.numberFormat);
  const cleanDateFormat = sanitizeDateFormat(snapshot.dateFormat);
  return {
    version: 1,
    exportedAt: new Date().toISOString(),
    monthlyLimitPaise: snapshot.monthlyLimitPaise,
    categoryLimitsPaise: snapshot.categoryLimitsPaise,
    themeMode: snapshot.themeMode,
    stealth: snapshot.stealth,
    hapticsEnabled: snapshot.hapticsEnabled,
    ...(snapshot.merchantCategories ? { merchantCategories: snapshot.merchantCategories } : {}),
    ...(snapshot.customCategories?.length ? { customCategories: snapshot.customCategories } : {}),
    ...(snapshot.hiddenCategoryIds?.length ? { hiddenCategoryIds: snapshot.hiddenCategoryIds } : {}),
    ...(profileName ? { profileName } : {}),
    ...(lockTimeoutMs !== null && lockTimeoutMs > 0 ? { lockTimeoutMs } : {}),
    ...(homeBannerDismissedForPeriod ? { homeBannerDismissedForPeriod } : {}),
    ...(cleanBills.length ? { trackedBills: cleanBills } : {}),
    ...(cleanGoals.length ? { goals: cleanGoals } : {}),
    ...(cleanChallenges.length ? { challenges: cleanChallenges } : {}),
    ...(cleanBudgets.length ? { budgets: cleanBudgets } : {}),
    ...(cleanAccounts.length ? { accounts: cleanAccounts } : {}),
    // Prefs ride along only when they differ from the defaults (the
    // lockTimeoutMs pattern): a defaults backup must not stomp another
    // device's explicit toggles on restore — and omitting them keeps
    // older backups byte-stable.
    ...(isDefaultConsciencePrefs(cleanConsciencePrefs)
      ? {}
      : { consciencePrefs: cleanConsciencePrefs }),
    // Dismissals ride along only when non-empty (the goals pattern).
    ...(Object.keys(cleanInsightDismissals).length ? { insightDismissals: cleanInsightDismissals } : {}),
    // Rules ride along only when non-empty (the goals pattern): older
    // backups carry no rules field and restore leaves this device's alone.
    ...(cleanRules.length ? { rules: cleanRules } : {}),
    // Home layout rides along as a PAIR only when it differs from the
    // defaults (the lockTimeoutMs pattern): a defaults backup must not stomp
    // another device's customised home, and omitting it keeps older backups
    // byte-stable. Corrupt values sanitise back to defaults -> omitted.
    ...(isDefaultHomeLayout(cleanHomeLayout.order, cleanHomeLayout.hidden)
      ? {}
      : { homeSectionOrder: cleanHomeLayout.order, homeHiddenSections: cleanHomeLayout.hidden }),
    // Format prefs ride along only when non-default (the lockTimeoutMs
    // pattern): a defaults backup must not stomp another device's explicit
    // formats on restore — and omitting them keeps older backups stable.
    ...(cleanNumberFormat !== null && cleanNumberFormat !== DEFAULT_NUMBER_FORMAT
      ? { numberFormat: cleanNumberFormat }
      : {}),
    ...(cleanDateFormat !== null && cleanDateFormat !== DEFAULT_DATE_FORMAT
      ? { dateFormat: cleanDateFormat }
      : {}),
    // Wholesale like before, but each row passes the outcome-field
    // sanitizer so snippet/kind/confidence round-trip while a corrupt
    // in-memory value can never poison the backup (restore re-sanitizes).
    transactions: snapshot.transactions.map(withSanitizedOutcomeFields),
  };
}

export function sanitizeCategoryLimits(raw: unknown): Record<string, number> | null {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const clean: Record<string, number> = {};
  for (const [k, v] of Object.entries(raw as Record<string, unknown>)) {
    if (typeof v === 'number' && Number.isFinite(v) && v > 0) {
      clean[k] = Math.round(v);
    }
  }
  return clean;
}

/** Mirrors the store's persisted-settings sanitizer; caps at 200, drops system/dup entries. */
function sanitizeBackupCustomCategories(raw: unknown): CategoryEntry[] {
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
  // Parent cleanup (mirrors the store's persisted-settings sanitizer):
  // self/dangling/cyclic parentIds become null. Known ids are the builtins
  // plus the customs that survived above — a parent dropped for colliding
  // with a builtin name leaves its children dangling, hence null here.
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

/** Mirrors the store's persisted-settings sanitizer; caps at 500, drops dup ids. */
function sanitizeBackupHiddenCategoryIds(raw: unknown): string[] {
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

export function extractBackupSettingsPatch(
  parsed: {
    monthlyLimitPaise?: unknown;
    categoryLimitsPaise?: unknown;
    themeMode?: unknown;
    stealth?: unknown;
    hapticsEnabled?: unknown;
    numberFormat?: unknown;
    dateFormat?: unknown;
    merchantCategories?: unknown;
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
    rules?: unknown;
    homeSectionOrder?: unknown;
    homeHiddenSections?: unknown;
  },
  current: BackupSettingsSnapshot
): BackupSettingsSnapshot {
  const monthlyLimitPaise =
    typeof parsed.monthlyLimitPaise === 'number' && Number.isFinite(parsed.monthlyLimitPaise)
      ? Math.max(10_000, Math.round(parsed.monthlyLimitPaise))
      : current.monthlyLimitPaise;

  const cleanCategoryLimits = sanitizeCategoryLimits(parsed.categoryLimitsPaise);
  const categoryLimitsPaise = cleanCategoryLimits ?? current.categoryLimitsPaise;

  const cleanNumberFormat = sanitizeNumberFormat(parsed.numberFormat);
  const cleanDateFormat = sanitizeDateFormat(parsed.dateFormat);

  const themeMode: ThemeMode = sanitizeThemeMode(parsed.themeMode) ?? current.themeMode;

  const stealth = typeof parsed.stealth === 'boolean' ? parsed.stealth : current.stealth;

  const hapticsEnabled =
    typeof parsed.hapticsEnabled === 'boolean' ? parsed.hapticsEnabled : current.hapticsEnabled;

  const patch: BackupSettingsSnapshot = {
    monthlyLimitPaise,
    categoryLimitsPaise,
    themeMode,
    stealth,
    hapticsEnabled,
  };
  // Format prefs surface only when present and valid, so older backups
  // (no such fields) leave this device's formats untouched (the
  // profileName/lockTimeoutMs pattern).
  if (cleanNumberFormat !== null) patch.numberFormat = cleanNumberFormat;
  if (cleanDateFormat !== null) patch.dateFormat = cleanDateFormat;
  const cleanMap = sanitizeMerchantCategoryMap(parsed.merchantCategories);
  if (cleanMap) patch.merchantCategories = cleanMap;
  // Only surface sanitized category data when a non-empty result survives, so
  // older backups (no such fields) fall back to current settings untouched.
  if (Array.isArray(parsed.customCategories)) {
    const cleanCustoms = sanitizeBackupCustomCategories(parsed.customCategories);
    if (cleanCustoms.length > 0) patch.customCategories = cleanCustoms;
  }
  if (Array.isArray(parsed.hiddenCategoryIds)) {
    const cleanHidden = sanitizeBackupHiddenCategoryIds(parsed.hiddenCategoryIds);
    if (cleanHidden.length > 0) patch.hiddenCategoryIds = cleanHidden;
  }
  // Profile fields surface only when present and valid, so older backups
  // (no such fields) leave this device's identity/lock timeout untouched.
  const profileName = sanitizeProfileName(parsed.profileName);
  if (profileName !== null) patch.profileName = profileName;
  const lockTimeoutMs = sanitizeLockTimeoutMs(parsed.lockTimeoutMs);
  if (lockTimeoutMs !== null) patch.lockTimeoutMs = lockTimeoutMs;
  const homeBannerDismissedForPeriod = sanitizeHomeBannerDismissedForPeriod(
    parsed.homeBannerDismissedForPeriod,
  );
  if (homeBannerDismissedForPeriod !== null) {
    patch.homeBannerDismissedForPeriod = homeBannerDismissedForPeriod;
  }
  // Bills surface only when a non-empty sanitized result survives, so older
  // backups (no such field) leave this device's tracked bills untouched.
  if (Array.isArray(parsed.trackedBills)) {
    const cleanBills = sanitizeTrackedBills(parsed.trackedBills);
    if (cleanBills.length > 0) patch.trackedBills = cleanBills;
  }
  // Goals surface only when a non-empty sanitized result survives, so older
  // backups (no such field) leave this device's goals untouched.
  if (Array.isArray(parsed.goals)) {
    const cleanGoals = sanitizeGoals(parsed.goals);
    if (cleanGoals.length > 0) patch.goals = cleanGoals;
  }
  // Challenges surface only when a non-empty sanitized result survives, so
  // older backups (no such field) leave this device's challenges untouched.
  if (Array.isArray(parsed.challenges)) {
    const cleanChallenges = sanitizeChallenges(parsed.challenges);
    if (cleanChallenges.length > 0) patch.challenges = cleanChallenges;
  }
  // Budgets surface only when a non-empty sanitized result survives, so
  // older backups (no such field) leave this device's budgets untouched and
  // keep synthesising them from the restored legacy limits instead.
  if (Array.isArray(parsed.budgets)) {
    const cleanBudgets = sanitizeBudgets(parsed.budgets);
    if (cleanBudgets.length > 0) patch.budgets = cleanBudgets;
  }
  // Accounts surface only when a non-empty sanitized result survives, so
  // older backups (no such field) leave this device's accounts untouched;
  // backfill-on-hydrate re-derives inferred rows from restored txs anyway.
  if (Array.isArray(parsed.accounts)) {
    const cleanAccounts = sanitizeAccounts(parsed.accounts);
    if (cleanAccounts.length > 0) patch.accounts = cleanAccounts;
  }
  // Conscience prefs surface only when the backup carries a prefs object,
  // so older backups (no such field) leave this device's toggles untouched.
  // A present object sanitises field-by-field against the DEFAULTS (not
  // current), matching sanitizeConsciencePrefs on the persisted-settings
  // read path.
  if (
    parsed.consciencePrefs &&
    typeof parsed.consciencePrefs === 'object' &&
    !Array.isArray(parsed.consciencePrefs)
  ) {
    patch.consciencePrefs = sanitizeConsciencePrefs(parsed.consciencePrefs);
  }
  // Insight dismissals surface only when a non-empty sanitized result
  // survives, so older backups (no such field) leave this device's
  // dismissals untouched (mirror goals).
  if (
    parsed.insightDismissals &&
    typeof parsed.insightDismissals === 'object' &&
    !Array.isArray(parsed.insightDismissals)
  ) {
    const cleanDismissals = sanitizeInsightDismissals(parsed.insightDismissals);
    if (Object.keys(cleanDismissals).length > 0) patch.insightDismissals = cleanDismissals;
  }
  // Rules surface only when a non-empty sanitized result survives, so older
  // backups (no such field) leave this device's rules untouched (mirror goals).
  if (Array.isArray(parsed.rules)) {
    const cleanRules = sanitizeRules(parsed.rules);
    if (cleanRules.length > 0) patch.rules = cleanRules;
  }
  // Home layout surfaces as a PAIR only when the backup carries at least one
  // of the two fields, so older backups (neither field) leave this device's
  // layout untouched. A present field sanitises against the DEFAULTS (not
  // current, like consciencePrefs): the absent sibling defaults, unknown ids
  // drop, hero re-pins to the top, and locked ids leave the hidden set.
  if (Array.isArray(parsed.homeSectionOrder) || Array.isArray(parsed.homeHiddenSections)) {
    const cleanHomeLayout = sanitizeHomeLayout(parsed.homeSectionOrder, parsed.homeHiddenSections);
    patch.homeSectionOrder = cleanHomeLayout.order;
    patch.homeHiddenSections = cleanHomeLayout.hidden;
  }
  return patch;
}

/**
 * Allocates a monotonic fallback transaction ID guaranteed to be greater than
 * every existing safe integer ID and at least `nowMs`.
 */
export function nextFallbackIdBase(
  transactions: readonly { id: number }[],
  nowMs: number = Date.now(),
): number {
  let maxExistingId = 0;
  for (const tx of transactions) {
    if (Number.isSafeInteger(tx.id) && tx.id > maxExistingId) {
      maxExistingId = tx.id;
    }
  }
  return Math.max(nowMs, maxExistingId + 1);
}
