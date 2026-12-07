export interface BalanceDraft {
  name: string;
  netRupees: string;
}

export interface PreparedBalances {
  parsed: Array<{ name: string; netBalancePaise: number }>;
  sumPaise: number;
  hasNonZero: boolean;
}

/**
 * Normalizes Settle Up participant drafts into integer paise balances,
 * falling back to "Person N" for blank names and reporting sum/non-zero state.
 */
export function prepareBalancesForSettlement(
  balances: BalanceDraft[],
  parseSignedRupees: (raw: string) => number | null,
): PreparedBalances {
  let sumPaise = 0;
  let hasNonZero = false;
  const parsed = balances.map((b, idx) => {
    const netBalancePaise = parseSignedRupees(b.netRupees) ?? 0;
    sumPaise += netBalancePaise;
    if (netBalancePaise !== 0) hasNonZero = true;
    return {
      name: b.name.trim() || `Person ${idx + 1}`,
      netBalancePaise,
    };
  });
  return { parsed, sumPaise, hasNonZero };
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
