// Safe-to-spend (lite): the single arithmetic oracle every surface
// (home pill now, breakdown sheet later) must agree with.
// amount = derived balances - bills due, capped by monthly-limit
// remaining. Thin or unknown inputs degrade to partial-or-null; this
// module never fabricates a spendable figure from missing truth.
// All amounts are integer paise.

export interface SafeToSpendLiteInput {
  derivedTotalPaise: number | null;
  billsDuePaise: number | null;
  monthlyLimitRemainingPaise: number | null;
}

export interface SafeToSpendLite {
  amountPaise: number;
  cappedBy: 'balance' | 'bills' | 'limit';
  partial: boolean;
}

function isSafePaise(value: unknown): value is number {
  // Rejects null/undefined, NaN, Infinity, fractional paise, and
  // integers beyond the exactly-representable safe range.
  return typeof value === 'number' && Number.isSafeInteger(value);
}

/** Normalise -0 to +0 so callers never display a negative zero. */
function positiveZero(value: number): number {
  return value === 0 ? 0 : value;
}

export function computeSafeToSpendLite(input: SafeToSpendLiteInput): SafeToSpendLite | null {
  if (!input || typeof input !== 'object') return null;

  // No balance truth, no number: a missing/invalid derived total
  // returns null rather than an invented amount.
  if (!isSafePaise(input.derivedTotalPaise)) return null;
  const derivedTotal = input.derivedTotalPaise;

  // Bills due: null/invalid (including negative, a caller bug) counts
  // as 0 due but flags partial, so the figure is shown as incomplete
  // instead of silently pretending no bills exist.
  let partial = false;
  let billsDue = 0;
  if (isSafePaise(input.billsDuePaise) && input.billsDuePaise >= 0) {
    billsDue = input.billsDuePaise;
  } else {
    partial = true;
  }

  const base = derivedTotal - billsDue;
  // Subtraction leaving the safe-integer range (e.g. MIN_SAFE minus a
  // positive due) has no exact answer, so degrade to null.
  if (!Number.isSafeInteger(base)) return null;

  // Overdrawn wallets: a negative derived total caps spendable at 0
  // and is named 'balance' even when bills also exceed it. This
  // tie-break is checked first; partial still reflects unknown bills.
  if (derivedTotal < 0) {
    return { amountPaise: 0, cappedBy: 'balance', partial };
  }

  // Monthly limit: null means no budget is set, which is the normal
  // uncapped state, not a partial one. An invalid limit (NaN,
  // Infinity, fractional, unsafe) is likewise treated as unset: only
  // a valid safe-integer limit may cap. partial never comes from the
  // limit field.
  const limit = isSafePaise(input.monthlyLimitRemainingPaise)
    ? input.monthlyLimitRemainingPaise
    : null;

  // A negative remaining limit means the budget is already overspent:
  // nothing is spendable. Checked before the bills overrun below, so
  // when both would give 0 the limit is named (documented tie-break).
  if (limit !== null && limit < 0) {
    return { amountPaise: 0, cappedBy: 'limit', partial };
  }

  // Bills alone exceed the derived balance: spendable clamps to 0.
  if (base < 0) {
    return { amountPaise: 0, cappedBy: 'bills', partial };
  }

  // The limit binds only when strictly below base; limit == base
  // names the earlier constraint (bills or balance), not 'limit'.
  if (limit !== null && limit < base) {
    return { amountPaise: positiveZero(limit), cappedBy: 'limit', partial };
  }

  // cappedBy names the binding constraint: bills reduced the base,
  // otherwise the balance itself is the cap.
  if (billsDue > 0) {
    return { amountPaise: positiveZero(base), cappedBy: 'bills', partial };
  }
  return { amountPaise: positiveZero(base), cappedBy: 'balance', partial };
}

// --- Itemised breakdown (sheet) -------------------------------------------
// Optional detail rides alongside the same scalar inputs the lite oracle
// reads. The breakdown never re-derives the headline: it delegates to
// computeSafeToSpendLite on the identical input, so pill and sheet agree
// by construction. Lines only explain that number.

export interface SafeToSpendAccountLineInput {
  label: string;
  derivedBalancePaise: number | null;
  included: boolean;
  excludeReason?: string;
}

export interface SafeToSpendBillLineInput {
  label: string;
  amountPaise: number;
  dueMs: number;
}

export interface SafeToSpendBreakdownInput extends SafeToSpendLiteInput {
  accountLines?: SafeToSpendAccountLineInput[];
  billLines?: SafeToSpendBillLineInput[];
}

export interface SafeToSpendBreakdownLine {
  kind: 'account' | 'bill' | 'cap' | 'total';
  label: string;
  amountPaise: number | null;
  note?: string;
}

export type SafeToSpendBreakdown = SafeToSpendLite & { lines: SafeToSpendBreakdownLine[] };

const SHORT_DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });

function lineLabel(value: unknown, fallback: string): string {
  return typeof value === 'string' && value.trim() ? value : fallback;
}

/**
 * Itemises the lite oracle result over the same input. Returns null
 * exactly when the lite oracle does. Line order is deterministic:
 * account lines in input order, bill lines by dueMs ascending, the
 * monthly-limit cap line when a valid limit is set, then the total.
 * Inputs are never mutated.
 */
export function computeSafeToSpendBreakdown(
  input: SafeToSpendBreakdownInput,
): SafeToSpendBreakdown | null {
  const lite = computeSafeToSpendLite(input);
  if (!lite) return null;

  const lines: SafeToSpendBreakdownLine[] = [];

  if (Array.isArray(input.accountLines)) {
    for (const entry of input.accountLines) {
      if (!entry || typeof entry !== 'object') continue;
      const derived = isSafePaise(entry.derivedBalancePaise) ? entry.derivedBalancePaise : null;
      const label = lineLabel(entry.label, 'Account');
      if (entry.included === true) {
        lines.push({ kind: 'account', label, amountPaise: derived });
      } else {
        const reason =
          typeof entry.excludeReason === 'string' && entry.excludeReason.trim()
            ? entry.excludeReason
            : 'Not counted';
        lines.push({ kind: 'account', label, amountPaise: derived, note: reason });
      }
    }
  }

  if (Array.isArray(input.billLines)) {
    const valid = input.billLines.filter(
      (entry): entry is SafeToSpendBillLineInput =>
        !!entry &&
        typeof entry === 'object' &&
        isSafePaise(entry.amountPaise) &&
        typeof entry.dueMs === 'number' &&
        Number.isFinite(entry.dueMs) &&
        !Number.isNaN(new Date(entry.dueMs).getTime()),
    );
    // Copy before sorting: the caller's array (possibly frozen) is untouched.
    const sorted = [...valid].sort((a, b) => a.dueMs - b.dueMs);
    for (const entry of sorted) {
      lines.push({
        kind: 'bill',
        label: lineLabel(entry.label, 'Bill'),
        amountPaise: positiveZero(entry.amountPaise),
        note: SHORT_DATE_FMT.format(new Date(entry.dueMs)),
      });
    }
  }

  // Cap line mirrors the oracle's limit handling: only a valid
  // safe-integer remaining limit exists (null/invalid = unset, no cap
  // line). Amount is the ACTUAL remaining, unclamped (including a
  // negative overspent remaining): the clamped min(base, remaining)
  // contribution mislabelled a base < 0 state as "₹0 remaining" when
  // the real remaining was still positive. Note precedence: the
  // oracle's binding constraint first ('Limiting' when cappedBy is
  // 'limit'), then an already-overdrawn base (derived negative, or
  // bills exceeding derived) reads 'Overdrawn before limit', else
  // 'Not limiting'.
  const limit = isSafePaise(input.monthlyLimitRemainingPaise)
    ? input.monthlyLimitRemainingPaise
    : null;
  if (limit !== null) {
    const billsDue =
      isSafePaise(input.billsDuePaise) && input.billsDuePaise >= 0 ? input.billsDuePaise : 0;
    const base = (input.derivedTotalPaise as number) - billsDue;
    lines.push({
      kind: 'cap',
      label: 'Monthly limit remaining',
      amountPaise: positiveZero(limit),
      note:
        lite.cappedBy === 'limit'
          ? 'Limiting'
          : base < 0
            ? 'Overdrawn before limit'
            : 'Not limiting',
    });
  }

  lines.push({ kind: 'total', label: 'Safe to spend', amountPaise: lite.amountPaise });

  return { ...lite, lines };
}
