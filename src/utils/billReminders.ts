import { accountKeyFor } from './accountKey.ts';
import { claimChargesForBills } from './billClaim.ts';
import type { BillClaimTxLike } from './billClaim.ts';
import { dateKeyLocal } from './billDueDots.ts';
import { formatPaise } from './money.ts';
import { computeCardPaidSinceStatement } from './cardBill.ts';
import type { CardBillTxLike } from './cardBill.ts';
import { isBillEnded, occurrencesBetween } from './billSchedule.ts';
import type { TrackedBill } from './billSchedule.ts';
import type { CardBill } from '../../modules/kharcha-engine/index.ts';

/**
 * Pure bill/card-due reminder scheduling core (T-D1). No platform, storage,
 * or shell code: callers inject `nowMs` and the already-loaded tracked
 * bills, card bills, and transactions; this module returns the reminder
 * intents a notification shell (T-D2) would schedule.
 *
 * Fire times, all local time:
 * - scheduled: 09:00 on due-3d, due-1d, and the due day itself. A fire time
 *   that is not strictly after `nowMs` is skipped (never scheduled in the
 *   past), so opening the app late on the due day yields no due-day intent
 *   for that occurrence rather than a retroactive one.
 * - overdue: a tracked bill whose unpaid `nextDueMs` falls before today, or
 *   a card bill whose `dueMs` falls before today, yields exactly ONE overdue
 *   intent per computation, firing at the next 09:00 strictly after
 *   `nowMs`. Copy carries the honest due date and whole days overdue.
 *   "Once per computation" is all a pure util can promise: remembering that
 *   an overdue intent already fired needs shell-side persistence, which is
 *   deliberately not invented here.
 *
 * Paid suppression reuses the existing detectors verbatim:
 * - tracked bills: `claimChargesForBills` (exact-amount first, then the
 *   repriced band, within its +/-5d window around `nowMs`). An occurrence
 *   settled by a claim produces no intents, overdue included.
 * - card bills: `computeCardPaidSinceStatement` over credits on the card
 *   account in (receivedMs, nowMs]; fully paid (>= total due) suppresses,
 *   partial payment does not (the remainder is still due) and is reported
 *   as `paidSincePaise`. Refund-worded credits never count as paid.
 *
 * Determinism: invalid or inert rows are skipped, duplicates collapse by
 * stable id, and output is sorted by fireAtMs, then dueMs, then kind, then
 * billKey. The id is a stable FNV-1a hash of kind + bill key + due-date
 * key + lead slot, so it survives re-runs and amount/merchant edits but
 * differs per fire slot; shells can cancel and reschedule per id.
 */

export type BillReminderKind = 'bill' | 'card_due';

/**
 * Transaction shape consumed here. A superset of the billClaim and cardBill
 * `TxLike` shapes (plus the bank/mask fields the default card account-key
 * derivation reads), so existing engine/store rows satisfy it directly.
 */
export interface BillReminderTxLike {
  id?: string | number;
  merchant: string;
  amountPaise: number;
  isIncome: boolean;
  category: string;
  timestampMs: number;
  isDeleted?: boolean;
  paymentMethod?: string | null;
  note?: string | null;
  bankName?: string | null;
  accountMask?: string | null;
}

export interface BillReminderIntent {
  /** Stable hash of kind + bill key + due date + lead slot. */
  id: string;
  kind: BillReminderKind;
  /** Tracked bill id, or `cardacct:<accountKey>` / `card:<rowId>` for cards. */
  billKey: string;
  /** Merchant/biller for bills; bank name (else SMS sender) for cards. */
  merchant: string;
  title: string;
  body: string;
  /** Bills: the bill amount. Cards: total due, else min due, else null. */
  amountPaise: number | null;
  /** Cards only: statement minimum due, else null. Always null for bills. */
  minDuePaise: number | null;
  /** Cards only: statement total due, else null. Always null for bills. */
  totalDuePaise: number | null;
  /** Cards only: paid since the statement SMS when derivable, else null. */
  paidSincePaise: number | null;
  dueMs: number;
  /** Local YYYY-MM-DD due-date key. */
  dueDateKey: string;
  fireAtMs: number;
  /** 3 | 1 | 0 days before the due date, or null for the overdue intent. */
  leadDays: 3 | 1 | 0 | null;
  overdue: boolean;
  /** Whole calendar days overdue; 0 when not overdue. */
  daysOverdue: number;
}

export interface BillReminderInput {
  /** Injected clock. Non-finite values yield no intents. */
  nowMs: number;
  trackedBills?: readonly TrackedBill[];
  /** Engine `CardBill` rows (the `listCardBills` shape). */
  cardBills?: readonly CardBill[];
  transactions?: readonly BillReminderTxLike[];
  /**
   * Account-key derivation for card paid detection. Defaults to the
   * canonical `accountKeyFor` over each transaction's bankName/accountMask,
   * matching the card account key derived from the bill's bankName/mask.
   * A custom function must use that same canonical scheme.
   */
  accountKeyOf?: (tx: BillReminderTxLike) => string | null;
  /** Upcoming-window in days from today. Default 30, clamped to [1, 365]. */
  horizonDays?: number;
}

const DAY_MS = 86_400_000;
const LEADS = [3, 1, 0] as const;
const DEFAULT_HORIZON_DAYS = 30;
const MAX_HORIZON_DAYS = 365;
const MAX_TRACKED = 200;
const MAX_CARDS = 200;

function cmpStr(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}

/** FNV-1a 32-bit hash as 8 hex chars. Stable across runs and platforms. */
function stableHash8(raw: string): string {
  let hash = 0x811c9dc5;
  for (let i = 0; i < raw.length; i += 1) {
    hash ^= raw.charCodeAt(i);
    hash = Math.imul(hash, 0x01000193);
  }
  return (hash >>> 0).toString(16).padStart(8, '0');
}

function reminderId(kind: BillReminderKind, billKey: string, dueDateKey: string, leadDays: number | null): string {
  const slot = leadDays === null ? 'overdue' : String(leadDays);
  return `br-${stableHash8(`v1|${kind}|${billKey}|${dueDateKey}|${slot}`)}`;
}

function startOfDayMs(ms: number): number {
  const d = new Date(ms);
  return new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
}

/** 09:00 local on the due date shifted back by `leadDays` calendar days. */
function nineAmBeforeMs(dueMs: number, leadDays: number): number {
  const d = new Date(dueMs);
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() - leadDays, 9, 0, 0).getTime();
}

/** Next 09:00 local strictly after `nowMs`. */
function nextNineAmAfterMs(nowMs: number): number {
  const d = new Date(nowMs);
  const today9 = new Date(d.getFullYear(), d.getMonth(), d.getDate(), 9, 0, 0).getTime();
  return today9 > nowMs
    ? today9
    : new Date(d.getFullYear(), d.getMonth(), d.getDate() + 1, 9, 0, 0).getTime();
}

/** Whole local calendar days from `fromMs` to `toMs` (DST-safe via rounding). */
function calendarDaysBetween(fromMs: number, toMs: number): number {
  return Math.round((startOfDayMs(toMs) - startOfDayMs(fromMs)) / DAY_MS);
}

function sanitizeHorizonDays(raw: number | undefined): number {
  if (raw === undefined) return DEFAULT_HORIZON_DAYS;
  if (typeof raw !== 'number' || !Number.isFinite(raw) || raw <= 0) return DEFAULT_HORIZON_DAYS;
  return Math.min(MAX_HORIZON_DAYS, Math.max(1, Math.floor(raw)));
}

function sanitizePaise(raw: unknown): number | null {
  return typeof raw === 'number' && Number.isSafeInteger(raw) && raw >= 0 ? raw : null;
}

/** Mirrors the usable-bill guard in insightFacts: bad rows never schedule. */
function isUsableTrackedBill(bill: unknown): bill is TrackedBill {
  if (!bill || typeof bill !== 'object') return false;
  const b = bill as TrackedBill;
  if (typeof b.id !== 'string' || b.id.trim() === '') return false;
  if (typeof b.merchant !== 'string' || b.merchant.trim() === '') return false;
  if (!Number.isSafeInteger(b.amountPaise) || b.amountPaise <= 0) return false;
  if (b.cadence !== 'Weekly' && b.cadence !== 'Monthly' && b.cadence !== 'Yearly') return false;
  if (!Number.isFinite(b.nextDueMs) || b.nextDueMs <= 0) return false;
  if (b.active !== true) return false;
  if (!Number.isSafeInteger(b.paymentsMade) || b.paymentsMade < 0) return false;
  if (b.totalPayments !== null && (!Number.isSafeInteger(b.totalPayments) || b.totalPayments < 0)) return false;
  return true;
}

function asTxList(raw: readonly BillReminderTxLike[] | undefined): BillReminderTxLike[] {
  if (!Array.isArray(raw)) return [];
  const out: BillReminderTxLike[] = [];
  for (const tx of raw) {
    if (!tx || typeof tx !== 'object') continue;
    out.push(tx);
  }
  return out;
}

function toClaimTxs(txs: readonly BillReminderTxLike[]): BillClaimTxLike[] {
  return txs.map((tx) => ({
    id: tx.id !== undefined && tx.id !== null ? String(tx.id) : undefined,
    merchant: typeof tx.merchant === 'string' ? tx.merchant : '',
    amountPaise: tx.amountPaise,
    isIncome: tx.isIncome === true,
    category: typeof tx.category === 'string' ? tx.category : '',
    timestampMs: tx.timestampMs,
    isDeleted: tx.isDeleted === true ? true : undefined,
  }));
}

function toCardTxs(txs: readonly BillReminderTxLike[]): CardBillTxLike[] {
  return txs.map((tx) => ({
    id: tx.id !== undefined && tx.id !== null ? String(tx.id) : undefined,
    amountPaise: tx.amountPaise,
    isIncome: tx.isIncome === true,
    category: typeof tx.category === 'string' ? tx.category : '',
    paymentMethod: tx.paymentMethod ?? null,
    merchant: typeof tx.merchant === 'string' ? tx.merchant : undefined,
    note: tx.note ?? null,
    timestampMs: tx.timestampMs,
    isDeleted: tx.isDeleted === true ? true : undefined,
    // Bank/mask ride along for the default account-key derivation, the
    // same adapter the account screen uses with the paid detector.
    bankName: tx.bankName ?? null,
    accountMask: tx.accountMask ?? null,
  } as CardBillTxLike));
}

interface IntentDraft {
  kind: BillReminderKind;
  billKey: string;
  merchant: string;
  amountPaise: number | null;
  minDuePaise: number | null;
  totalDuePaise: number | null;
  paidSincePaise: number | null;
  dueMs: number;
  fireAtMs: number;
  leadDays: 3 | 1 | 0 | null;
  overdue: boolean;
  daysOverdue: number;
  /** Extra label for card copy, e.g. the masked account suffix. */
  suffix?: string;
}

function leadPhrase(leadDays: 3 | 1 | 0): string {
  return leadDays === 3 ? 'in 3 days' : leadDays === 1 ? 'tomorrow' : 'today';
}

function overduePhrase(days: number): string {
  return `${days} day${days === 1 ? '' : 's'} overdue`;
}

function buildIntent(draft: IntentDraft): BillReminderIntent {
  const dueDateKey = dateKeyLocal(draft.dueMs);
  const label = draft.suffix ? `${draft.merchant}${draft.suffix}` : draft.merchant;
  const amountLabel = draft.amountPaise !== null ? formatPaise(draft.amountPaise) : 'amount not in statement';
  let title: string;
  let body: string;
  if (draft.overdue) {
    title = draft.kind === 'bill' ? 'Bill overdue' : 'Card payment overdue';
    body = `${label}: ${amountLabel} was due on ${dueDateKey} (${overduePhrase(draft.daysOverdue)}).`;
  } else {
    const lead = draft.leadDays ?? 0;
    title = draft.kind === 'bill' ? `Bill due ${leadPhrase(lead)}` : `Card payment due ${leadPhrase(lead)}`;
    body = `${label}: ${amountLabel} due on ${dueDateKey}.`;
  }
  if (
    draft.kind === 'card_due' &&
    draft.minDuePaise !== null &&
    (draft.totalDuePaise === null || draft.minDuePaise < draft.totalDuePaise)
  ) {
    body += ` Minimum due ${formatPaise(draft.minDuePaise)}.`;
  }
  return {
    id: reminderId(draft.kind, draft.billKey, dueDateKey, draft.leadDays),
    kind: draft.kind,
    billKey: draft.billKey,
    merchant: draft.merchant,
    title,
    body,
    amountPaise: draft.amountPaise,
    minDuePaise: draft.minDuePaise,
    totalDuePaise: draft.totalDuePaise,
    paidSincePaise: draft.paidSincePaise,
    dueMs: draft.dueMs,
    dueDateKey,
    fireAtMs: draft.fireAtMs,
    leadDays: draft.leadDays,
    overdue: draft.overdue,
    daysOverdue: draft.daysOverdue,
  };
}

/**
 * Reminder intents for tracked bills and card bills at `nowMs`, sorted by
 * fireAtMs (then dueMs, kind, billKey). Pure: same input, same output.
 */
export function buildBillReminderIntents(input: BillReminderInput): BillReminderIntent[] {
  if (!input || typeof input !== 'object') return [];
  const nowMs = input.nowMs;
  if (typeof nowMs !== 'number' || !Number.isFinite(nowMs)) return [];
  const todayStart = startOfDayMs(nowMs);
  const horizonEnd = todayStart + sanitizeHorizonDays(input.horizonDays) * DAY_MS;
  const txs = asTxList(input.transactions);
  const byId = new Map<string, BillReminderIntent>();
  const push = (draft: IntentDraft): void => {
    const intent = buildIntent(draft);
    if (!intent.dueDateKey || !Number.isFinite(intent.fireAtMs)) return;
    if (!byId.has(intent.id)) byId.set(intent.id, intent);
  };

  // ---- Tracked bills -----------------------------------------------------
  const rawBills = Array.isArray(input.trackedBills) ? input.trackedBills : [];
  const seenBillIds = new Set<string>();
  const bills: TrackedBill[] = [];
  for (const bill of rawBills.slice(0, MAX_TRACKED)) {
    if (!isUsableTrackedBill(bill) || isBillEnded(bill)) continue;
    if (seenBillIds.has(bill.id)) continue;
    seenBillIds.add(bill.id);
    bills.push(bill);
  }
  const claims = bills.length > 0 ? claimChargesForBills(bills, toClaimTxs(txs), nowMs) : new Map();
  for (const bill of bills) {
    const merchant = bill.merchant.trim();
    const claimDueMs = claims.get(bill.id)?.dueMs;
    if (bill.nextDueMs < todayStart && claimDueMs !== bill.nextDueMs) {
      push({
        kind: 'bill',
        billKey: bill.id,
        merchant,
        amountPaise: bill.amountPaise,
        minDuePaise: null,
        totalDuePaise: null,
        paidSincePaise: null,
        dueMs: bill.nextDueMs,
        fireAtMs: nextNineAmAfterMs(nowMs),
        leadDays: null,
        overdue: true,
        daysOverdue: Math.max(1, calendarDaysBetween(bill.nextDueMs, nowMs)),
      });
    }
    // Window starts at today (not nowMs) so a due-today occurrence whose
    // timestamp is already past still enumerates; its past fires drop below.
    for (const dueMs of occurrencesBetween(bill, todayStart, horizonEnd)) {
      if (dueMs === claimDueMs || dueMs < todayStart) continue;
      for (const lead of LEADS) {
        const fireAtMs = nineAmBeforeMs(dueMs, lead);
        if (fireAtMs > nowMs) {
          push({
            kind: 'bill',
            billKey: bill.id,
            merchant,
            amountPaise: bill.amountPaise,
            minDuePaise: null,
            totalDuePaise: null,
            paidSincePaise: null,
            dueMs,
            fireAtMs,
            leadDays: lead,
            overdue: false,
            daysOverdue: 0,
          });
        }
      }
    }
  }

  // ---- Card bills ---------------------------------------------------------
  const rawCards = Array.isArray(input.cardBills) ? input.cardBills : [];
  interface CardCandidate {
    billKey: string;
    label: string;
    suffix: string;
    accountKey: string | null;
    totalDuePaise: number | null;
    minDuePaise: number | null;
    dueMs: number;
    receivedMs: number;
    rowId: number;
  }
  const candidates = new Map<string, CardCandidate>();
  for (const card of rawCards.slice(0, MAX_CARDS)) {
    if (!card || typeof card !== 'object') continue;
    if (typeof card.dueMs !== 'number' || !Number.isFinite(card.dueMs) || card.dueMs <= 0) continue;
    const totalDuePaise = sanitizePaise(card.totalDuePaise);
    const minRaw = sanitizePaise(card.minDuePaise);
    const minDuePaise = totalDuePaise !== null && minRaw !== null && minRaw > totalDuePaise ? null : minRaw;
    const accountKey = accountKeyFor({
      bank: typeof card.bankName === 'string' ? card.bankName : null,
      mask: typeof card.accountMask === 'string' ? card.accountMask : null,
    });
    const rowId = Number.isSafeInteger(card.id) ? (card.id as number) : -1;
    if (accountKey === null && rowId < 0) continue;
    const billKey = accountKey !== null ? `cardacct:${accountKey}` : `card:${rowId}`;
    const bankLabel = typeof card.bankName === 'string' && card.bankName.trim() ? card.bankName.trim() : '';
    const senderLabel = typeof card.sender === 'string' ? card.sender.trim() : '';
    const maskDigits = typeof card.accountMask === 'string' ? card.accountMask.replace(/[^0-9]/g, '') : '';
    const candidate: CardCandidate = {
      billKey,
      label: bankLabel || senderLabel || 'Card',
      suffix: maskDigits ? ` ••${maskDigits}` : '',
      accountKey,
      totalDuePaise,
      minDuePaise,
      dueMs: Math.round(card.dueMs),
      receivedMs: typeof card.receivedMs === 'number' && Number.isFinite(card.receivedMs) ? card.receivedMs : Number.NaN,
      rowId,
    };
    // Same physical statement re-parsed under a new row id collapses to one
    // candidate: latest statement SMS wins, then larger total, then row id.
    const key = `${billKey}|${dateKeyLocal(candidate.dueMs)}`;
    const prev = candidates.get(key);
    if (
      !prev ||
      candidate.receivedMs > prev.receivedMs ||
      (candidate.receivedMs === prev.receivedMs &&
        ((candidate.totalDuePaise ?? -1) > (prev.totalDuePaise ?? -1) ||
          ((candidate.totalDuePaise ?? -1) === (prev.totalDuePaise ?? -1) && candidate.rowId > prev.rowId)))
    ) {
      candidates.set(key, candidate);
    }
  }

  const accountKeyOfTx =
    typeof input.accountKeyOf === 'function'
      ? input.accountKeyOf
      : (tx: BillReminderTxLike): string | null =>
          accountKeyFor({ bank: tx.bankName ?? null, mask: tx.accountMask ?? null });
  const cardKeyAdapter = (tx: CardBillTxLike): string | null =>
    accountKeyOfTx(tx as unknown as BillReminderTxLike);
  const cardTxs = toCardTxs(txs);

  for (const cand of candidates.values()) {
    let paidSincePaise: number | null = null;
    if (
      cand.accountKey !== null &&
      Number.isFinite(cand.receivedMs) &&
      cand.receivedMs > 0 &&
      cand.receivedMs <= nowMs
    ) {
      const paid = computeCardPaidSinceStatement(cardTxs, cardKeyAdapter, {
        statementStartMs: cand.receivedMs,
        nowMs,
        cardAccountKey: cand.accountKey,
      });
      paidSincePaise = paid?.paidPaise ?? null;
    }
    const fullyPaid =
      cand.totalDuePaise !== null &&
      cand.totalDuePaise > 0 &&
      paidSincePaise !== null &&
      paidSincePaise >= cand.totalDuePaise;
    if (fullyPaid) continue;
    const amountPaise = cand.totalDuePaise ?? cand.minDuePaise;
    const base = {
      kind: 'card_due' as const,
      billKey: cand.billKey,
      merchant: cand.label,
      suffix: cand.suffix,
      amountPaise,
      minDuePaise: cand.minDuePaise,
      totalDuePaise: cand.totalDuePaise,
      paidSincePaise,
      dueMs: cand.dueMs,
    };
    if (cand.dueMs < todayStart) {
      push({
        ...base,
        fireAtMs: nextNineAmAfterMs(nowMs),
        leadDays: null,
        overdue: true,
        daysOverdue: Math.max(1, calendarDaysBetween(cand.dueMs, nowMs)),
      });
    } else if (cand.dueMs <= horizonEnd) {
      for (const lead of LEADS) {
        const fireAtMs = nineAmBeforeMs(cand.dueMs, lead);
        if (fireAtMs > nowMs) {
          push({ ...base, fireAtMs, leadDays: lead, overdue: false, daysOverdue: 0 });
        }
      }
    }
  }

  return [...byId.values()].sort(
    (a, b) =>
      a.fireAtMs - b.fireAtMs ||
      a.dueMs - b.dueMs ||
      cmpStr(a.kind, b.kind) ||
      cmpStr(a.billKey, b.billKey) ||
      (b.leadDays ?? -1) - (a.leadDays ?? -1) ||
      cmpStr(a.id, b.id),
  );
}
