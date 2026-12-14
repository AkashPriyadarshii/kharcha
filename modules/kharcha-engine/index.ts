import { requireOptionalNativeModule, type EventSubscription } from 'expo-modules-core';

export interface KharchaTransaction {
  id: number;
  amountPaise: number;
  merchant: string;
  category: string;
  isIncome: boolean;
  upiRef: string | null;
  balancePaise: number | null;
  accountMask: string | null;
  bankName: string | null;
  needsReview: boolean;
  paymentMethod: string | null;
  note: string | null;
  sender: string;
  timestampMs: number;
  contentHash: string; // u64 stored as string to prevent JS float64 truncation
  isDeleted: boolean;
  evidenceSnippet?: string | null;
  outcomeKind?: string | null;
  confidence?: number | null;
  reviewReason?: string | null;
  groupId?: string | null;
}

export interface CardBill {
  id: number;
  sender: string;
  bankName: string | null;
  accountMask: string | null;
  totalDuePaise: number | null;
  minDuePaise: number | null;
  dueMs: number | null;
  receivedMs: number;
  issuer?: string | null;
  totalPaise?: number | null;
  mask?: string | null;
  createdMs?: number;
}

/** Payload of the native `onCardBillChanged` event (realtime bill persist). */
export interface CardBillChangedEvent {
  /** Monotonic native revision, bumped once per realtime bill persist. */
  revision: number;
}

/** Payload of the native `onTransactionChanged` event (realtime transaction persist). */
export interface TransactionChangedEvent {
  /** Monotonic native revision, bumped once per realtime transaction insert. */
  revision: number;
}

/** Payload of the native `onSmsScanProgress` event (throttled drain progress). */
export interface SmsScanProgressEvent {
  examined: number;
  saved: number;
}

export interface RuleFieldPatch {
  id: number;
  merchant?: string;
  category?: string;
  needsReview?: boolean;
}

export interface SmartRuleInput {
  id: string;
  conditionType: 'contains' | 'startsWith' | 'exact';
  pattern: string;
  category: string | null;
  normalizedMerchant: string | null;
  priority: number;
}

export interface RecurringSubscription {
  merchant: string;
  amountPaise: number;
  cadence: 'Weekly' | 'Monthly' | 'Yearly';
  occurrences: number;
  lastTimestampMs: number;
  nextExpectedMs: number;
}

export interface DebtSettlement {
  debtor: string;
  creditor: string;
  amountPaise: number;
}

export interface ScanRecord {
  id: number;
  startedMs: number;
  endedMs: number | null;
  status: string;
  examined: number;
  parsed: number;
  saved: number;
  duplicates: number;
  failed: number;
  windowStartMs: number | null;
  windowEndMs: number | null;
}

export interface DrainSmsResult {
  saved: number;
  blocked: number;
  matchedRuleIds: string[];
  /** True only when a real native scan ran; false for denied/gated/unavailable skips. */
  ran: boolean;
}

export interface CaptureHealth {
  listenerRunning: boolean;
  batteryExempt: boolean;
}

export type FrameRateMode = 'auto' | 'sticky' | 'off';

export interface HighFrameRateResult {
  /** Max supported refresh rate at the current resolution (0 when not applied/off). */
  target: number;
  /** True when a vote was applied; false for off, <90Hz panels, or no activity. */
  applied: boolean;
  /** True on API>=35 (category vote + touch boost arms available). */
  api35: boolean;
  /** Display.hasArrSupport() on API>=36; false below API36 or when unknown. */
  arrSupport: boolean;
  /** Why not applied, when the native side reports one (e.g. "api_lt_30" on API<30); absent otherwise. */
  reason?: string;
}

/** JS mirror of the native ParsedPayment inside a parse outcome. */
export interface ParsedPaymentLike {
  amountPaise: number;
  merchant: string;
  isIncome: boolean;
  upiRef?: string | null;
  balancePaise?: number | null;
  accountMask?: string | null;
  bankName?: string | null;
  needsReview?: boolean;
  paymentMethod?: string | null;
  note?: string | null;
}

/** JS mirror of the native ParseOutcome (kind/payment/reasons). */
export interface ParseOutcomeLike {
  kind: string;
  payment: ParsedPaymentLike | null;
  confidence: number;
  reviewReasons: string[];
  infoReasons: string[];
}

/**
 * Flat map returned by the native `parseOutcomeText` bridge (Wave C2
 * C3-live): the ParseOutcome with its payment fields flattened to the
 * top level, plus `secretContext` derived natively from infoReasons.
 * Resolves null when the text parses to no payment (not an error).
 */
export interface ParseOutcomeTextLike {
  kind: string;
  amountPaise: number;
  merchant: string;
  isIncome: boolean;
  upiRef: string | null;
  accountMask: string | null;
  confidence: number;
  reviewReasons: string[];
  infoReasons: string[];
  secretContext: boolean;
  evidenceSnippet: string | null;
}

export interface ManualTransactionInput {
  amountPaise: number;
  merchant: string;
  category: string;
  isIncome?: boolean;
  note?: string | null;
  timestampMs?: number;
  paymentMethod?: string | null;
  upiRef?: string | null;
  sender?: string;
  bankName?: string | null;
  accountMask?: string | null;
}

interface NativeKharchaEngine {
  isAvailable(): boolean;
  /** High-refresh vote; optional so stale binaries degrade to applied:false. */
  setHighFrameRate?(mode: FrameRateMode): Promise<HighFrameRateResult>;
  isNotificationListenerEnabled(): boolean;
  isNotificationListenerBound(): boolean;
  rebindNotificationListener(): void;
  openNotificationListenerSettings(): void;
  openBatteryOptimizationSettings(): void;
  /** UnusedAppRestrictionsConstants status int; syncs via the compat future. */
  getUnusedAppRestrictionsStatus(): Promise<number>;
  openUnusedAppRestrictionsSettings(): void;
  ingestText(body: string, sender: string, timestampMs: number): Promise<KharchaTransaction | null>;
  /** Parse-only outcome (no booking). Optional: stale binaries lack it. */
  parseCaptureOutcome?: (body: string, sender: string, timestampMs: number) => Promise<ParseOutcomeLike | null>;
  /** Flat parse-only outcome for share-intent text. Optional: stale binaries lack it. */
  parseOutcomeText?: (text: string) => Promise<ParseOutcomeTextLike | null>;
  /** Stores validated enabled rules JSON in local native SharedPreferences. */
  setNativeRulesJson(json: string): void;
  /**
   * Gates one native builtin rule. `key` is the builtin suffix (`b1`..`b10`)
   * or the full JS system id (`system-builtin-b1`..); persisted natively as
   * boolean pref `system_rule_enabled_<suffix>` (default true when absent).
   */
  setSystemRuleEnabled(key: string, enabled: boolean): void;
  /** Live-only cumulative rule-match counts keyed by rule id (drain excluded). */
  getLiveRuleUsage(): Record<string, number>;
  /** Periodic backup-due schedule: 0 cancels, >=1 is whole hours (native caps at 720). Sync. */
  setBackupSchedule(intervalHours: number): void;
  /** True when the periodic worker has stamped a backup due. Sync. */
  getBackupDue(): boolean;
  /** Clears the stamped due flag (called after a successful manual export). Sync. */
  clearBackupDue(): void;
  cancelSmsScan(): void;
  drainSmsInbox(sinceMs: number, rulesJson: string): Promise<DrainSmsResult>;
  getLatestScanRecord(): Promise<ScanRecord | null>;
  getScanHistory(limit: number): Promise<ScanRecord[]>;
  getCaptureHealth(): Promise<CaptureHealth | null>;
  getUnrecognizedInbox(limit: number): Promise<UnrecognizedInboxItem[]>;
  getCardBills(limit: number): Promise<CardBill[]>;
  setUnrecognizedStatus(id: number, status: InboxStatus): Promise<void>;
  clearUnrecognizedInbox(): Promise<void>;
  /** Counts only `pending` rows; `taught` and `dismissed` are excluded. */
  getUnrecognizedCount(): Promise<number>;
  getTransactions(): Promise<KharchaTransaction[]>;
  updateTransaction(id: number, merchant: string, category: string, note: string | null, isIncome?: boolean | null): Promise<void>;
  /** Like updateTransaction but leaves needsReview untouched. Optional: stale binaries lack it. */
  updateTransactionPreservingReview?: (id: number, merchant: string, category: string, note: string | null, isIncome?: boolean | null) => Promise<boolean>;
  /** Scoped per-id field patch (one native transaction). Optional: stale binaries lack it. */
  applyRuleFieldsPatch?: (patches: RuleFieldPatch[]) => Promise<number>;
  /** Atomic upsert+delete patch (one native transaction). Optional: stale binaries lack it. */
  applyLedgerPatch?: (txs: KharchaTransaction[], deleteIds: number[]) => Promise<number>;
  softDeleteTransaction(id: number): Promise<void>;
  restoreTransaction(id: number): Promise<void>;
  replaceTransactions(txs: KharchaTransaction[]): Promise<void>;
  wipeAllTransactions(): Promise<void>;
  addManualTransaction(amountPaise: number, merchant: string, category: string, isIncome: boolean, note: string | null): Promise<KharchaTransaction>;
  addManualBatch(items: ManualTransactionInput[]): Promise<KharchaTransaction[]>;
  getRecentUnrecognized(): UnrecognizedCapture[];
  splitBill(totalPaise: number, count: number): number[];
  simplifyDebts(balances: { name: string; netBalancePaise: number }[]): DebtSettlement[];
  detectRecurring(): Promise<RecurringSubscription[]>;
  clearUnrecognized?: () => void;
  /** Expo module event emitter (present only on binaries with Events()). */
  addListener?: {
    (eventName: 'onCardBillChanged', listener: (event: CardBillChangedEvent) => void): EventSubscription;
    (eventName: 'onTransactionChanged', listener: (event: TransactionChangedEvent) => void): EventSubscription;
    (eventName: 'onSmsScanProgress', listener: (event: SmsScanProgressEvent) => void): EventSubscription;
  };
}

export interface UnrecognizedCapture {
  body: string;
  sender: string;
  timestampMs: number;
  recordedAtMs?: number;
  reason: string;
  kind?: string | null;
}

export type InboxStatus = 'pending' | 'taught' | 'dismissed';

export interface UnrecognizedInboxItem {
  id: number;
  sender: string;
  body: string;
  receivedMs: number;
  status: InboxStatus;
  kind?: string | null;
  reason?: string | null;
}

const Native = requireOptionalNativeModule<NativeKharchaEngine>('KharchaEngine');

export const KharchaEngine = {
  isNativeAvailable(): boolean {
    return Boolean(Native);
  },
  /**
   * Asks the window for the panel's max supported refresh rate (>=90Hz
   * only). 'auto' = API35+ HIGH category vote (idle drops on ARR devices);
   * 'sticky' = preferred-rate arm only; 'off' = no-op. Idempotent: safe to
   * re-call after mount and on AppState active. Resolves applied:false when
   * native is unavailable or a stale binary lacks the function.
   */
  async setHighFrameRate(mode: FrameRateMode = 'auto'): Promise<HighFrameRateResult> {
    if (!Native || typeof Native.setHighFrameRate !== 'function') {
      return { target: 0, applied: false, api35: false, arrSupport: false };
    }
    return Native.setHighFrameRate(mode);
  },
  isNotificationListenerEnabled(): boolean {
    return Native ? Native.isNotificationListenerEnabled() : false;
  },
  isNotificationListenerBound(): boolean {
    return Native ? Native.isNotificationListenerBound() : false;
  },
  rebindNotificationListener(): void {
    Native?.rebindNotificationListener();
  },
  openNotificationListenerSettings(): void {
    Native?.openNotificationListenerSettings();
  },
  openBatteryOptimizationSettings(): void {
    if (!Native || typeof Native.openBatteryOptimizationSettings !== 'function') return;
    Native.openBatteryOptimizationSettings();
  },
  /**
   * Unused-app restrictions status as the platform constants int
   * (0 ERROR, 1 FEATURE_NOT_AVAILABLE, 2 DISABLED/exempt, 3/4/5 enabled).
   * -1 when native is unavailable or a stale binary lacks the function.
   */
  async getUnusedAppRestrictionsStatus(): Promise<number> {
    if (!Native || typeof Native.getUnusedAppRestrictionsStatus !== 'function') return -1;
    return Native.getUnusedAppRestrictionsStatus();
  },
  openUnusedAppRestrictionsSettings(): void {
    if (!Native || typeof Native.openUnusedAppRestrictionsSettings !== 'function') return;
    Native.openUnusedAppRestrictionsSettings();
  },
  async ingestText(body: string, sender: string, timestampMs = Date.now()): Promise<KharchaTransaction | null> {
    if (!Native) return null;
    return Native.ingestText(body, sender, timestampMs);
  },
  /**
   * Parse-only outcome for one captured text (share-intent intake):
   * NEVER books. Resolves null when native is unavailable or a stale
   * binary lacks the Expo-module function (the uniffi
   * `parseCaptureOutcome` exists natively; exposing it through the Expo
   * module is the core wave's Kotlin slice) — callers must treat null as
   * "manual entry", never as a parsed payment.
   */
  async parseCaptureOutcome(body: string, sender: string, timestampMs = Date.now()): Promise<ParseOutcomeLike | null> {
    if (!Native || typeof Native.parseCaptureOutcome !== 'function') return null;
    return Native.parseCaptureOutcome(body, sender, timestampMs);
  },
  /**
   * Live flat parse-only outcome for one shared text (share-intent
   * intake): NEVER books. Resolves null when native is unavailable, a
   * stale binary lacks the Expo-module function (same guard pattern as
   * `setHighFrameRate`), or the text parses to no payment — callers
   * must treat null as "manual entry", never as a parsed payment.
   */
  async parseOutcomeText(text: string): Promise<ParseOutcomeTextLike | null> {
    if (!Native || typeof Native.parseOutcomeText !== 'function') return null;
    return Native.parseOutcomeText(text);
  },
  setNativeRulesJson(json: string): void {
    Native?.setNativeRulesJson(json);
  },
  setSystemRuleEnabled(key: string, enabled: boolean): void {
    if (!Native || typeof Native.setSystemRuleEnabled !== 'function') return;
    Native.setSystemRuleEnabled(key, enabled);
  },
  getLiveRuleUsage(): Record<string, number> {
    if (!Native || typeof Native.getLiveRuleUsage !== 'function') return {};
    return Native.getLiveRuleUsage() ?? {};
  },
  setBackupSchedule(intervalHours: number): void {
    if (!Native || typeof Native.setBackupSchedule !== 'function') return;
    Native.setBackupSchedule(intervalHours);
  },
  getBackupDue(): boolean {
    if (!Native || typeof Native.getBackupDue !== 'function') return false;
    return Native.getBackupDue() ?? false;
  },
  clearBackupDue(): void {
    if (!Native || typeof Native.clearBackupDue !== 'function') return;
    Native.clearBackupDue();
  },
  cancelSmsScan(): void {
    if (!Native || typeof Native.cancelSmsScan !== 'function') return;
    Native.cancelSmsScan();
  },
  async drainSmsInbox(sinceMs: number, rulesJson: string = '[]'): Promise<DrainSmsResult> {
    if (!Native) return { saved: 0, blocked: 0, matchedRuleIds: [], ran: false };
    return Native.drainSmsInbox(sinceMs, rulesJson);
  },
  async getLatestScanRecord(): Promise<ScanRecord | null> {
    if (!Native) return null;
    return Native.getLatestScanRecord();
  },
  async getScanHistory(limit: number): Promise<ScanRecord[]> {
    if (!Native) return [];
    return Native.getScanHistory(limit);
  },
  async getCaptureHealth(): Promise<CaptureHealth | null> {
    if (!Native) return null;
    return Native.getCaptureHealth();
  },
  async getTransactions(): Promise<KharchaTransaction[]> {
    if (!Native) return [];
    return Native.getTransactions();
  },
  async updateTransaction(id: number, merchant: string, category: string, note: string | null, isIncome?: boolean): Promise<void> {
    if (!Native) return;
    await Native.updateTransaction(id, merchant, category, note, isIncome ?? null);
  },
  async softDeleteTransaction(id: number): Promise<void> {
    if (!Native) return;
    await Native.softDeleteTransaction(id);
  },
  async restoreTransaction(id: number): Promise<void> {
    if (!Native) return;
    await Native.restoreTransaction(id);
  },
  async replaceTransactions(txs: KharchaTransaction[]): Promise<void> {
    if (!Native) return;
    await Native.replaceTransactions(txs);
  },
  /** Field edit that preserves needsReview; false when row missing or native unavailable/stale. */
  async updateTransactionPreservingReview(id: number, merchant: string, category: string, note: string | null, isIncome?: boolean): Promise<boolean> {
    if (!Native || typeof Native.updateTransactionPreservingReview !== 'function') return false;
    return Native.updateTransactionPreservingReview(id, merchant, category, note, isIncome ?? null);
  },
  /**
   * Atomic ledger patch: upserts `txs` and deletes only ids in `deleteIds`
   * (payload ids win) in one native transaction; unlisted rows — incl.
   * post-snapshot inserts — stay untouched. Resolves applied count
   * (upserted + deleted). 0 when native unavailable/stale means NOT applied.
   */
  /** Scoped per-id field patch. -1 when native unavailable/stale means NOT applied. */
  async applyRuleFieldsPatch(patches: RuleFieldPatch[]): Promise<number> {
    if (!Native || typeof Native.applyRuleFieldsPatch !== 'function') return -1;
    return Native.applyRuleFieldsPatch(patches);
  },
  async applyLedgerPatch(txs: KharchaTransaction[], deleteIds: number[]): Promise<number> {
    if (!Native || typeof Native.applyLedgerPatch !== 'function') return 0;
    return Native.applyLedgerPatch(txs, deleteIds);
  },
  async wipeAllTransactions(): Promise<void> {
    if (!Native) return;
    await Native.wipeAllTransactions();
  },
  async addManualTransaction(
    amountPaise: number,
    merchant: string,
    category: string,
    isIncome = false,
    note: string | null = null
  ): Promise<KharchaTransaction | null> {
    if (!Native) return null;
    return Native.addManualTransaction(amountPaise, merchant, category, isIncome, note);
  },
  async addManualBatch(items: ManualTransactionInput[]): Promise<KharchaTransaction[]> {
    if (!Native || items.length === 0) return [];
    return Native.addManualBatch(items);
  },
  getRecentUnrecognized(): UnrecognizedCapture[] {
    if (!Native) return [];
    return Native.getRecentUnrecognized();
  },
  splitBill(totalPaise: number, count: number): number[] {
    if (!Number.isInteger(totalPaise) || !Number.isInteger(count) || count <= 0 || count > 10000) return [];
    if (Native) return Native.splitBill(totalPaise, count);
    const base = Math.floor(totalPaise / count);
    const rem = totalPaise % count;
    return Array.from({ length: count }, (_, i) => base + (i < rem ? 1 : 0));
  },
  simplifyDebts(balances: { name: string; netBalancePaise: number }[]): DebtSettlement[] {
    if (Native) return Native.simplifyDebts(balances);
    const sum = balances.reduce((s, b) => s + b.netBalancePaise, 0);
    if (sum !== 0 || balances.length === 0) return [];
    const debtors = balances.filter((b) => b.netBalancePaise < 0).map((b) => ({ name: b.name, amt: -b.netBalancePaise }));
    const creditors = balances.filter((b) => b.netBalancePaise > 0).map((b) => ({ name: b.name, amt: b.netBalancePaise }));
    const out: DebtSettlement[] = [];
    while (debtors.length && creditors.length) {
      debtors.sort((a, b) => b.amt - a.amt);
      creditors.sort((a, b) => b.amt - a.amt);
      const d = debtors.shift()!;
      const c = creditors.shift()!;
      const pay = Math.min(d.amt, c.amt);
      out.push({ debtor: d.name, creditor: c.name, amountPaise: pay });
      if (d.amt > pay) debtors.push({ name: d.name, amt: d.amt - pay });
      if (c.amt > pay) creditors.push({ name: c.name, amt: c.amt - pay });
    }
    return out;
  },
  async detectRecurring(): Promise<RecurringSubscription[]> {
    if (!Native) return [];
    return Native.detectRecurring();
  },
  clearUnrecognized(): void {
    if (!Native || typeof Native.clearUnrecognized !== 'function') return;
    Native.clearUnrecognized();
  },
  async getUnrecognizedInbox(limit = 200): Promise<UnrecognizedInboxItem[]> {
    if (!Native) return [];
    return Native.getUnrecognizedInbox(limit);
  },
  async getCardBills(limit = 200): Promise<CardBill[]> {
    if (!Native || typeof Native.getCardBills !== 'function') return [];
    return Native.getCardBills(limit);
  },
  /**
   * Subscribes to the native realtime card-bill persist event. Guarded like
   * `clearUnrecognized`: a stale binary without the module event API gets a
   * no-op subscription instead of a throw.
   */
  addCardBillChangedListener(
    listener: (event: CardBillChangedEvent) => void,
  ): EventSubscription {
    if (!Native || typeof Native.addListener !== 'function') return { remove() {} };
    try {
      const subscription = Native.addListener('onCardBillChanged', listener);
      if (subscription && typeof subscription.remove === 'function') return subscription;
    } catch {
      // Stale binary / emitter refusal: fall through to the no-op handle.
    }
    return { remove() {} };
  },
  /**
   * Subscribes to the native realtime transaction persist event. Guarded
   * like `addCardBillChangedListener`: a stale binary without the module
   * event API gets a no-op subscription instead of a throw.
   */
  addTransactionChangedListener(
    listener: (event: TransactionChangedEvent) => void,
  ): EventSubscription {
    if (!Native || typeof Native.addListener !== 'function') return { remove() {} };
    try {
      const subscription = Native.addListener('onTransactionChanged', listener);
      if (subscription && typeof subscription.remove === 'function') return subscription;
    } catch {
      // Stale binary / emitter refusal: fall through to the no-op handle.
    }
    return { remove() {} };
  },
  /**
   * Subscribes to the native SMS drain progress event. Guarded like
   * `addTransactionChangedListener`: a stale binary without the module
   * event API gets a no-op subscription instead of a throw.
   */
  addSmsScanProgressListener(
    listener: (event: SmsScanProgressEvent) => void,
  ): EventSubscription {
    if (!Native || typeof Native.addListener !== 'function') return { remove() {} };
    try {
      const subscription = Native.addListener('onSmsScanProgress', listener);
      if (subscription && typeof subscription.remove === 'function') return subscription;
    } catch {
      // Stale binary / emitter refusal: fall through to the no-op handle.
    }
    return { remove() {} };
  },
  async setUnrecognizedStatus(id: number, status: InboxStatus): Promise<void> {
    if (!Native) return;
    await Native.setUnrecognizedStatus(id, status);
  },
  async clearUnrecognizedInbox(): Promise<void> {
    if (!Native) return;
    await Native.clearUnrecognizedInbox();
  },
  async getUnrecognizedCount(): Promise<number> {
    if (!Native) return 0;
    return Native.getUnrecognizedCount();
  },
};
