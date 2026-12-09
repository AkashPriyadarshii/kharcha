// Typed net-worth partition: every counted row lands in exactly one
// bucket by account TYPE, so the headline (assets - liabilities) is
// explainable line-by-line. Money whose type/sign is ambiguous is the
// unknown bucket — never silently counted as an asset or as debt.
// One sign case is NOT ambiguous: a negative bank/wallet derived
// balance is an overdraft, which is debt-like, so it lands in
// liabilities at abs value (and marks partial) instead of unknown.
//
// Sign convention (verified against accountBalance.signedEffectPaise):
// a derived balance is a stated anchor plus signed effects, income
// adding and expense subtracting, so negative means net spend exceeded
// the anchor. On bank/wallet that reads as an overdraft; on card/loan
// its magnitude is the amount owed, floored at 0 exactly like the
// owed = max(0, due - paid) precedent in cardBill.cardAvailablePaise
// — a positive (credit/overpaid) balance is not negative debt.

export type NetWorthAccountType = 'bank' | 'card' | 'loan' | 'wallet' | 'unknown';

export interface NetWorthRow {
  key: string;
  type: NetWorthAccountType;
  derivedBalancePaise: number | null;
  /** Inactive rows are skipped entirely (not counted, never partial). */
  active?: boolean;
}

export interface NetWorthResult {
  assetsPaise: number;
  liabilitiesPaise: number;
  netPaise: number;
  unknownPaise: number;
  partial: boolean;
  countedRows: number;
}

/**
 * Partition derived balances into assets / liabilities / unknown.
 * Returns null when no row is counted, or when any bucket overflows
 * the safe-integer range at any accumulation step. Inputs are never
 * mutated.
 */
export function computeNetWorth(rows: readonly NetWorthRow[]): NetWorthResult | null {
  if (!Array.isArray(rows)) return null;

  let assetsPaise = 0;
  let liabilitiesPaise = 0;
  let unknownPaise = 0;
  let partial = false;
  let countedRows = 0;

  for (const row of rows) {
    if (!row || typeof row !== 'object') {
      partial = true;
      continue;
    }
    // Inactive first: skipped entirely — not counted, no partial mark,
    // whatever its derived balance or type would have contributed.
    if (row.active === false) continue;

    const derived = row.derivedBalancePaise;
    // Null / non-safe-integer derived: unknown figure, skip + partial.
    if (derived === null || !Number.isSafeInteger(derived)) {
      partial = true;
      continue;
    }

    switch (row.type) {
      case 'bank':
      case 'wallet': {
        if (derived > 0) {
          assetsPaise += derived;
          if (!Number.isSafeInteger(assetsPaise)) return null;
        } else if (derived < 0) {
          // Negative bank/wallet balance is an overdraft: debt-like, so
          // count its magnitude as a liability at abs value + partial.
          // (Previously parked in unknown, which hid real debt from the
          // headline.) Still partial: an overdrawn asset-type account
          // is not a cleanly typed liability row.
          liabilitiesPaise += -derived;
          if (!Number.isSafeInteger(liabilitiesPaise)) return null;
          partial = true;
        }
        // derived === 0: counted row, contributes 0 to its bucket.
        countedRows += 1;
        break;
      }
      case 'card':
      case 'loan': {
        if (derived < 0) {
          // Owed = max(0, -derived): the negative magnitude is the debt.
          liabilitiesPaise += -derived;
          if (!Number.isSafeInteger(liabilitiesPaise)) return null;
        } else if (derived > 0) {
          // Credit balance / overpaid loan: not negative debt and (in
          // this lite partition) not an asset either — unknown + partial.
          unknownPaise += derived;
          if (!Number.isSafeInteger(unknownPaise)) return null;
          partial = true;
        }
        countedRows += 1;
        break;
      }
      case 'unknown': {
        // Type unknown: sign (asset vs debt) is lost, so bucket at abs
        // value and mark partial. Still a counted row — an all-unknown
        // portfolio yields a partial zero headline, not null.
        unknownPaise += Math.abs(derived);
        if (!Number.isSafeInteger(unknownPaise)) return null;
        partial = true;
        countedRows += 1;
        break;
      }
      default:
        // Off-enum type at runtime: never guess asset vs debt.
        partial = true;
        continue;
    }
  }

  // Null only when nothing at all was counted (empty input, or every
  // row skipped as inactive / null-derived / invalid).
  if (countedRows === 0) return null;

  const netPaise = assetsPaise - liabilitiesPaise;
  if (!Number.isSafeInteger(netPaise)) return null;

  return { assetsPaise, liabilitiesPaise, netPaise, unknownPaise, partial, countedRows };
}
