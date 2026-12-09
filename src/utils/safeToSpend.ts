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
