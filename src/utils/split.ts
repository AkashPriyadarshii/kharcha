export interface BalanceDraft {
  /** Stable row id from the caller; keyed lookups (payee VPA) must use it, never the display name. */
  id?: string;
  name: string;
  netRupees: string;
}

export interface PreparedBalances {
  parsed: { id: string; name: string; netBalancePaise: number }[];
  sumPaise: number;
  hasNonZero: boolean;
  /** True when any non-empty balance text failed to parse — callers must block, not settle it as ₹0. */
  hasInvalid: boolean;
  /** Display names of the invalid rows, for the blocking message. */
  invalidLabels: string[];
}

/**
 * Normalizes Settle Up participant drafts into integer paise balances,
 * falling back to "Person N" for blank names and reporting sum/non-zero state.
 * A non-empty balance that does not parse is flagged via hasInvalid (its
 * parsed value stays 0 only so sums stay finite); an empty draft is unset,
 * not invalid, and never blocks.
 */
export function prepareBalancesForSettlement(
  balances: BalanceDraft[],
  parseSignedRupees: (raw: string) => number | null,
): PreparedBalances {
  let sumPaise = 0;
  let hasNonZero = false;
  const invalidLabels: string[] = [];
  const parsed = balances.map((b, idx) => {
    const name = b.name.trim() || `Person ${idx + 1}`;
    const raw = b.netRupees.trim();
    const parsedValue = parseSignedRupees(raw);
    if (raw !== '' && parsedValue === null) invalidLabels.push(name);
    const netBalancePaise = parsedValue ?? 0;
    sumPaise += netBalancePaise;
    if (netBalancePaise !== 0) hasNonZero = true;
    return {
      id: b.id?.trim() ? b.id : `row-${idx + 1}`,
      name,
      netBalancePaise,
    };
  });
  return { parsed, sumPaise, hasNonZero, hasInvalid: invalidLabels.length > 0, invalidLabels };
}

/** UPI VPA shape: local part @ bank handle (optionally subdomain). */
export const VPA_PATTERN = /^[A-Za-z0-9._-]{2,}@[A-Za-z]{2,}(?:\.[A-Za-z]{2,})?$/;

/** True when `vpa` is a well-formed UPI id (after trimming). */
export function isValidVpa(vpa: string): boolean {
  return VPA_PATTERN.test(vpa.trim());
}

export interface SplitPrefillParams {
  billRupees: string;
  merchant: string | null;
  mode: 'split';
}

function parseRupeesToPaise(input: string): number | null {
  const s = input.trim().replace(/,/g, '');
  if (!s || s.startsWith('-') || !/^\d+(?:\.\d{1,2})?$/.test(s)) return null;
  const [intPart, fracPart = ''] = s.split('.');
  const intVal = Number(intPart);
  if (!Number.isSafeInteger(intVal)) return null;
  const p1 = Number(fracPart[0] || 0);
  const p2 = Number(fracPart[1] || 0);
  const paise = intVal * 100 + p1 * 10 + p2;
  return Number.isSafeInteger(paise) ? paise : null;
}

/**
 * Parses route params for pre-filling Split Bill mode from a ledger transaction.
 */
export function parseSplitPrefillParams(params: {
  amount?: string;
  merchant?: string;
}): SplitPrefillParams | null {
  const rawAmount = params.amount?.trim();
  if (!rawAmount) return null;
  const paise = parseRupeesToPaise(rawAmount);
  if (paise === null || paise <= 0) return null;
  return {
    billRupees: rawAmount.replace(/,/g, ''),
    merchant: params.merchant?.trim() || null,
    mode: 'split',
  };
}

export interface SettlementTxPayload {
  amountPaise: number;
  merchant: string;
  category: 'Transfer';
  note: string;
}

/**
 * Builds the manual ledger transaction payload for logging a Settle Up row.
 */
export function buildSettlementTxPayload(settlement: {
  debtor: string;
  creditor: string;
  amountPaise: number;
}): SettlementTxPayload {
  return {
    amountPaise: settlement.amountPaise,
    merchant: `${settlement.debtor} → ${settlement.creditor}`,
    category: 'Transfer',
    note: 'Split settlement',
  };
}
