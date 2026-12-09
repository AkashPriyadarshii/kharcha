// Canonical account identity for Batch 5: the one normalization every
// account surface (backfill, merge, card bill, derived balances) keys off.
// Identity comes only from bank + mask; paymentMethod is never consulted
// and never implies an account type.
//
// Key format: esc(bank) + '|' + mask, where esc percent-escapes '%' as
// '%25' first and then '|' as '%7C' in the bank segment only; mask is
// digits only, so it needs no escaping. Bank-only keys end in '|'
// (e.g. 'hdfc|'), mask-only keys start with '|' (e.g. '|1234'), and the
// two can never collide. Both empty yields null — never '' or an
// 'unknown' bucket that would merge strangers into one account.
//
// Migration note — supersedes accountKeyOf in accountBalance.ts, which
// keys by `${trim(bank)}|${trim(mask)}`, requires a bank, preserves case
// and internal whitespace, does not digit-normalize the mask, and does
// not escape '|'. For already-canonical rows (lowercase bank, mask of
// at most 4 digits, no '%' or '|') the key strings are identical. For
// all other rows the keys intentionally differ: variants that used to
// split into separate groups now merge, and mask-only rows become
// keyable. The Batch 5 entity/backfill slice must switch derived-balance
// grouping over to accountKeyFor; parseAccountKey accepts legacy keys
// and normalizes them where the legacy form is unambiguous.
// This is NOT the dedupe bank matcher: no alias folding happens here,
// so 'state bank of india' and 'sbi' remain distinct identities.

export interface AccountIdentityInput {
  bank?: string | null;
  mask?: string | null;
}

export interface ParsedAccountKey {
  bank: string;
  mask: string;
}

export interface AccountHintTx {
  bank?: string | null;
  mask?: string | null;
  timestampMs?: number;
  isDeleted?: boolean;
}

export interface AccountHint {
  key: string;
  bank: string;
  mask: string;
  txCount: number;
  lastSeenMs: number;
}

/**
 * Trim, collapse internal whitespace to a single space, lowercase with
 * the locale-independent toLowerCase(), and strip control characters
 * (C0/C1/DEL; tab/LF/VT/FF/CR count as whitespace and collapse instead).
 * Empty result is ''.
 */
export function normalizeBankName(raw: string | null | undefined): string {
  if (typeof raw !== 'string') return '';
  let stripped = '';
  for (const ch of raw) {
    const code = ch.codePointAt(0) ?? 0;
    const isWhitespaceControl = code >= 9 && code <= 13;
    const isControl = code <= 31 || (code >= 127 && code <= 159);
    if (!isControl || isWhitespaceControl) stripped += ch;
  }
  return stripped.toLowerCase().replace(/\s+/g, ' ').trim();
}

/**
 * Digits only (ASCII 0-9; spaces, dashes, letters, 'x' prefixes dropped).
 * Masked identifiers in this app are last-4 style (seed/store masks are
 * 4-digit), so more than 4 digits keep the last 4. Fewer than 4 digits
 * is a valid partial mask and is kept as-is — never zero-padded, so
 * '001', '01', and '1' are distinct, and leading zeros stay significant.
 * Empty result is ''.
 */
export function normalizeMask(raw: string | null | undefined): string {
  if (typeof raw !== 'string') return '';
  const digits = raw.replace(/[^0-9]/g, '');
  return digits.length > 4 ? digits.slice(-4) : digits;
}

function escapeBankSegment(bank: string): string {
  return bank.replace(/%/g, '%25').replace(/\|/g, '%7C');
}

/**
 * Canonical key for a bank/mask pair, or null when both normalize to
 * empty. Bank-only and masked keys for the same bank are distinct.
 */
export function accountKeyFor(input: AccountIdentityInput): string | null {
  if (!input || typeof input !== 'object') return null;
  const bank = normalizeBankName(input.bank);
  const mask = normalizeMask(input.mask);
  if (!bank && !mask) return null;
  return `${escapeBankSegment(bank)}|${mask}`;
}

/**
 * Exact inverse of accountKeyFor: parsing a produced key returns the
 * normalized {bank, mask}. Bank casing/whitespace is normalized on read
 * so unambiguous legacy keys parse too. Structurally malformed keys
 * (no separator, extra unescaped separator, bad '%' escape, non-digit
 * or over-4-digit mask segment, both segments empty) return null.
 */
export function parseAccountKey(key: string): ParsedAccountKey | null {
  if (typeof key !== 'string' || key === '') return null;
  const sep = key.indexOf('|');
  if (sep < 0 || key.indexOf('|', sep + 1) >= 0) return null;
  const rawBank = key.slice(0, sep);
  const mask = key.slice(sep + 1);
  if (!/^[0-9]{0,4}$/.test(mask)) return null;
  if (/%(?!(?:25|7[Cc]))/.test(rawBank)) return null;
  // Decode %7C before %25 so an escaped literal '%7C' ('%257C') is not
  // double-decoded into '|'.
  const unescaped = rawBank.replace(/%7[Cc]/g, '|').replace(/%25/g, '%');
  const bank = normalizeBankName(unescaped);
  if (!bank && !mask) return null;
  return { bank, mask };
}

/**
 * Group live, identifiable rows by canonical key for backfill hints.
 * Deleted rows and null-key rows are skipped. txCount counts every
 * grouped row; lastSeenMs is the max valid timestamp (finite, >= 0) —
 * a row with a missing/invalid timestamp still counts but contributes
 * 0, so a group with no valid timestamps reports lastSeenMs 0.
 * Sorted by lastSeenMs descending, then key ascending. Inputs are
 * only read, never mutated.
 */
export function accountHintsFromTxs(txs: readonly AccountHintTx[]): AccountHint[] {
  const byKey = new Map<string, AccountHint>();
  for (const tx of txs) {
    if (!tx || tx.isDeleted) continue;
    const key = accountKeyFor(tx);
    if (!key) continue;
    const ts =
      typeof tx.timestampMs === 'number' &&
      Number.isFinite(tx.timestampMs) &&
      tx.timestampMs >= 0
        ? tx.timestampMs
        : 0;
    const prev = byKey.get(key);
    if (prev) {
      prev.txCount += 1;
      if (ts > prev.lastSeenMs) prev.lastSeenMs = ts;
    } else {
      byKey.set(key, {
        key,
        bank: normalizeBankName(tx.bank),
        mask: normalizeMask(tx.mask),
        txCount: 1,
        lastSeenMs: ts,
      });
    }
  }
  return [...byKey.values()].sort(
    (a, b) => b.lastSeenMs - a.lastSeenMs || (a.key < b.key ? -1 : a.key > b.key ? 1 : 0),
  );
}
