// Same-point last-month spend delta for the home hero.
//
// Why same-point: comparing a partial current month (1st..today) with a
// FULL last month would manufacture a trend. Instead both windows cover
// the elapsed part of their month, so the delta compares like with like.
//
// Exact arithmetic (all local time, all ms):
//   monthStartMs       = 1st of now's month, 00:00 local
//   elapsedMs          = nowMs - monthStartMs
//   current window     = [monthStartMs, nowMs]                     (inclusive both ends)
//   lastMonthStartMs   = 1st of the previous month, 00:00 local
//   lastMonthEndMs     = monthStartMs - 1   (last ms of last month, e.g.
//                        2026-02-28T23:59:59.999 local for a Mar "now")
//   lastWindowEndMs    = min(lastMonthStartMs + elapsedMs, lastMonthEndMs)
//   last-month window  = [lastMonthStartMs, lastWindowEndMs]       (inclusive both ends)
//
// The min() is the month-end clamp: when the current day-of-month does
// not exist last month (31 Mar -> Feb, 30 Mar -> Feb, 31 Mar -> 29 Feb in
// a leap year), lastMonthStartMs + elapsedMs overshoots into this month,
// so the window ends at lastMonthEndMs — the FULL last month (28/29
// days), which is the comparable completed span. When the day exists
// (15 Jun -> 15 May, 31 Jan -> 31 Dec, 29 Feb -> 29 Jan) the shifted
// instant is the same day/time last month and the clamp never engages.
// elapsedMs is raw ms, so a DST transition inside the elapsed span can
// shift the same-point instant by the DST offset; the clamp still holds.
//
// Counted spend follows the forecast rules: expense only (not income),
// category !== 'Transfer', paymentMethod !== 'TRANSFER', not deleted,
// finite amountPaise > 0. Rows with a non-finite timestamp never land
// in either window.
//
// hasLastMonth is true only when at least one counted row falls in the
// last-month window. The UI hides the delta entirely when it is false
// (no comparable history -> no trend line), and this function returns
// null ONLY for an invalid nowMs (non-safe-integer, or outside the
// representable Date range) — never for missing data.

export interface HomeDeltaTx {
  amountPaise: number;
  isIncome: boolean;
  category: string;
  paymentMethod?: string | null;
  isDeleted?: boolean;
  timestampMs: number;
}

export interface HomeDeltaResult {
  currentPaise: number;
  lastMonthPaise: number;
  deltaPaise: number;
  hasLastMonth: boolean;
}

function isCountedSpend(tx: HomeDeltaTx): boolean {
  if (tx.isIncome || tx.isDeleted) return false;
  if (tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER') return false;
  if (!Number.isFinite(tx.amountPaise) || tx.amountPaise <= 0) return false;
  if (!Number.isFinite(tx.timestampMs)) return false;
  return true;
}

export function samePointLastMonthDelta(
  txs: readonly HomeDeltaTx[],
  nowMs: number,
): HomeDeltaResult | null {
  if (typeof nowMs !== 'number' || !Number.isSafeInteger(nowMs)) return null;
  const now = new Date(nowMs);
  if (Number.isNaN(now.getTime())) return null;

  const monthStartMs = new Date(now.getFullYear(), now.getMonth(), 1).getTime();
  const elapsedMs = nowMs - monthStartMs;
  const lastMonthStartMs = new Date(now.getFullYear(), now.getMonth() - 1, 1).getTime();
  const lastMonthEndMs = monthStartMs - 1;
  const lastWindowEndMs = Math.min(lastMonthStartMs + elapsedMs, lastMonthEndMs);
  if (
    Number.isNaN(monthStartMs) ||
    Number.isNaN(lastMonthStartMs) ||
    Number.isNaN(lastWindowEndMs)
  ) {
    return null;
  }

  let currentPaise = 0;
  let lastMonthPaise = 0;
  let lastMonthRows = 0;
  if (Array.isArray(txs)) {
    for (const tx of txs) {
      if (!tx || !isCountedSpend(tx)) continue;
      if (tx.timestampMs >= monthStartMs && tx.timestampMs <= nowMs) {
        currentPaise += tx.amountPaise;
      } else if (tx.timestampMs >= lastMonthStartMs && tx.timestampMs <= lastWindowEndMs) {
        lastMonthPaise += tx.amountPaise;
        lastMonthRows += 1;
      }
    }
  }

  return {
    currentPaise,
    lastMonthPaise,
    deltaPaise: currentPaise - lastMonthPaise,
    hasLastMonth: lastMonthRows > 0,
  };
}
