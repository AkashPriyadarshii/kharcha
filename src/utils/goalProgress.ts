// Goal progress oracle: the one place goal maths lives, so later store/UI
// slices never invent their own. Pure, paise integers only, no deps, and
// inputs are never mutated (frozen inputs are safe).
//
// Adapter contract (for the later store slice): map a linked transaction
// into a GoalContributionView ONLY when it is forecast-eligible, matching
// the counting rules used for spend totals — expense (not income),
// non-Transfer, and NOT soft-deleted. Soft-delete exclusion therefore
// happens before this util ever sees a row: a contribution linked to a
// soft-deleted transaction is simply omitted (undoing the delete makes it
// eligible again and it counts again). This util cannot re-check those
// flags because the view carries no type/deleted fields; it re-checks the
// rest: timestamp, amount validity, duplicate links, and the target cap.
// The per-transaction linked-share cap ACROSS goals (linked shares never
// exceed the transaction amount) is likewise the adapter's job — this
// util only guarantees the within-goal rules below.
//
// Invalid goal shape, target, or nowMs -> null. Null means "progress is
// unknown", never a fabricated 0%: 0% is returned only for a valid goal
// with no counted contributions.

/** Adapter shape for one linked transaction. This util knows no store types. */
export interface GoalContributionView {
  txId: string;
  amountPaise: number;
  timestampMs: number;
}

/**
 * Progress toward a goal target.
 *
 * - targetPaise must be a safe integer > 0, nowMs a safe integer, and
 *   contributions an array; anything else -> null.
 * - A contribution counts only when its txId is a non-empty string seen for
 *   the first time, amountPaise is a safe integer > 0, and timestampMs is a
 *   safe integer <= nowMs. Future-dated contributions are excluded and
 *   count toward nothing (not saved, not the cap). Individually invalid
 *   entries are skipped; they do not poison the valid ones.
 * - Duplicate txId: first occurrence wins and is registered on first sight
 *   of the id, before the amount/timestamp checks — so a later duplicate
 *   never counts, even when the first occurrence was itself excluded
 *   (future-dated or invalid amount).
 * - saved is capped at the target: capped is true only when the raw counted
 *   sum exceeds the target (an exact hit is funded, not capped), and then
 *   savedPaise equals the target. Accumulation saturates at the target so
 *   the running sum can never overflow a safe integer.
 * - pctFloored is floor(saved * 100 / target) in [0, 100], computed as
 *   Number((BigInt(saved) * 100n) / BigInt(target)). BigInt is required
 *   because saved * 100 can overflow the safe-integer range even when both
 *   operands are safe, and float division (saved / target * 100) loses
 *   precision at boundaries (e.g. 99.999...% can round to 100). BigInt
 *   integer division is exact and floors for non-negative operands.
 */
export function computeGoalProgress(
  goal: { targetPaise: number; contributions: readonly GoalContributionView[] },
  nowMs: number,
): { savedPaise: number; remainingPaise: number; pctFloored: number; capped: boolean } | null {
  if (!goal || typeof goal !== 'object') return null;
  if (!Number.isSafeInteger(goal.targetPaise) || goal.targetPaise <= 0) return null;
  if (!Number.isSafeInteger(nowMs)) return null;
  if (!Array.isArray(goal.contributions)) return null;

  const target = goal.targetPaise;
  const seen = new Set<string>();
  let counted = 0; // invariant: 0 <= counted <= target
  let capped = false;

  for (const entry of goal.contributions) {
    if (!entry || typeof entry !== 'object') continue;
    const { txId, amountPaise, timestampMs } = entry;
    if (typeof txId !== 'string' || txId.length === 0) continue;
    if (seen.has(txId)) continue;
    seen.add(txId);
    if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) continue;
    if (!Number.isSafeInteger(timestampMs) || timestampMs > nowMs) continue;
    if (capped) continue;
    if (amountPaise > target - counted) {
      capped = true;
    } else {
      counted += amountPaise;
    }
  }

  const savedPaise = capped ? target : counted;
  const pctFloored = Number((BigInt(savedPaise) * 100n) / BigInt(target));
  return {
    savedPaise,
    remainingPaise: target - savedPaise,
    pctFloored,
    capped,
  };
}

/**
 * Required saving per month from now: ceil((target - saved) / monthsLeft).
 *
 * Options-object form (deliberately explicit about what is already saved,
 * instead of deriving it from a monthly series).
 *
 * - Validation first: targetPaise safe integer > 0, savedPaise safe integer
 *   >= 0, monthsLeft safe integer >= 1. Any violation -> null, even when the
 *   goal is already funded (an invalid input is unknown pace, not 0).
 * - Already funded (saved >= target) with valid inputs -> 0.
 * - Otherwise ceil division in BigInt, so exact divisions never ceil up and
 *   large values never overflow or lose precision through floats.
 */
export function goalMonthlyPace(input: {
  savedPaise: number;
  targetPaise: number;
  monthsLeft: number;
}): number | null {
  if (!input || typeof input !== 'object') return null;
  const { savedPaise, targetPaise, monthsLeft } = input;
  if (!Number.isSafeInteger(targetPaise) || targetPaise <= 0) return null;
  if (!Number.isSafeInteger(savedPaise) || savedPaise < 0) return null;
  if (!Number.isSafeInteger(monthsLeft) || monthsLeft < 1) return null;

  const remaining = targetPaise - savedPaise;
  if (remaining <= 0) return 0;
  return Number((BigInt(remaining) + BigInt(monthsLeft) - 1n) / BigInt(monthsLeft));
}
