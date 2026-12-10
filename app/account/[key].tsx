import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useFocusEffect, useLocalSearchParams } from 'expo-router';
import { ArrowLeft, ArrowsLeftRight, Trash } from 'phosphor-react-native';
import { PressableScale } from '../../src/components/PressableScale';
import {
  useKharchaStore,
  type AccountRow,
  type AccountType,
} from '../../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../../src/theme/tokens';
import { derivedBalancesByAccount } from '../../src/utils/accountBalance';
import {
  accountKeyFor,
  normalizeBankName,
  normalizeMask,
  parseAccountKey,
} from '../../src/utils/accountKey';
import {
  REFUND_WORDS,
  cardAvailablePaise,
  computeCardPaidSinceStatement,
  type CardBillTxLike,
} from '../../src/utils/cardBill';
import { formatPaise, parseRupeesToPaise } from '../../src/utils/money';

const SHORT_DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });
const HISTORY_DATE_FMT = new Intl.DateTimeFormat('en-IN', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
});

function relativeTime(ts: number): string {
  const diffMs = Date.now() - ts;
  if (diffMs < 60_000) return 'Just now';
  const mins = Math.floor(diffMs / 60_000);
  if (mins < 60) return `${mins}m ago`;
  const hrs = Math.floor(diffMs / 3_600_000);
  if (hrs < 24) return `${hrs}h ago`;
  const days = Math.floor(diffMs / 86_400_000);
  if (days === 1) return 'Yesterday';
  return SHORT_DATE_FMT.format(new Date(ts));
}

/** Title-case each word's first letter (same prettify as the accounts list). */
function prettifyBankName(name: string): string {
  return name
    .trim()
    .split(/\s+/)
    .filter(Boolean)
    .map((word) => word.charAt(0).toUpperCase() + word.slice(1))
    .join(' ');
}

/**
 * Compare-only fold for the card-bill bank guard below: repeatedly drop
 * trailing legal/role tokens so 'hdfc' matches 'hdfc bank' and 'hdfc bank
 * limited' matches 'hdfc'. Local to this screen and this guard only —
 * accountKey identity semantics stay strict for every other caller
 * (normalizeBankName there is deliberately untouched).
 */
const BANK_MATCH_SUFFIX_TOKENS = new Set(['bank', 'limited', 'ltd', 'co', 'company']);

function foldBankNameForMatch(normalized: string): string {
  const tokens = normalized.split(' ').filter(Boolean);
  while (tokens.length > 0 && BANK_MATCH_SUFFIX_TOKENS.has(tokens[tokens.length - 1])) {
    tokens.pop();
  }
  return tokens.join(' ');
}

/**
 * Canonical key from the route param. The list pushes
 * encodeURIComponent(key), so `%7C`/`%25` escapes and the `|` separator
 * arrive percent-encoded; the router may also hand back an already
 * decoded param. Try the raw value first, then one decode, then a
 * second: a canonical key (which may itself contain `%25`/`%7C`) parses
 * on the first pass and is never blindly decoded again into a bogus
 * extra separator. Anything unparseable at every level is null.
 */
function resolveCanonicalKey(raw: string | string[] | undefined): string | null {
  const first = Array.isArray(raw) ? raw[0] : raw;
  if (!first) return null;
  const candidates = [first];
  try {
    const once = decodeURIComponent(first);
    if (once !== first) candidates.push(once);
    const twice = decodeURIComponent(once);
    if (twice !== once) candidates.push(twice);
  } catch {
    // Malformed percent escapes: fall through with the raw candidate only.
  }
  for (const candidate of candidates) {
    const parsed = parseAccountKey(candidate);
    if (parsed) {
      const canonical = accountKeyFor(parsed);
      if (canonical) return canonical;
    }
  }
  return null;
}

/**
 * Display label for the key: slice row wins, else the parsed key
 * (deleted-row case: a mask-only key shows 'Account', the mask in the
 * subline; a bank key shows the prettified bank). Never renders raw.
 */
function resolveLabel(key: string | null, row: AccountRow | undefined): string {
  if (row) {
    const bank = row.bankName?.trim() || parseAccountKey(key ?? '')?.bank || '';
    if (bank) return prettifyBankName(bank);
    return row.type === 'card' ? 'Card' : 'Account';
  }
  const parsed = key ? parseAccountKey(key) : null;
  if (parsed?.bank) return prettifyBankName(parsed.bank);
  return 'Account';
}

function paiseToRupeesInput(paise: number | null): string {
  if (paise == null) return '';
  const rupees = Math.floor(paise / 100);
  const rem = paise % 100;
  if (rem === 0) return String(rupees);
  return `${rupees}.${String(rem).padStart(2, '0').replace(/0$/, '')}`;
}

const TYPE_OPTIONS: { value: AccountType; label: string }[] = [
  { value: 'bank', label: 'Bank' },
  { value: 'card', label: 'Card' },
  { value: 'loan', label: 'Loan' },
  { value: 'wallet', label: 'Wallet' },
  { value: 'unknown', label: 'Unknown' },
];

// Same statement-day entry as the add screen: 1st/15th preset chips plus
// one numeric field for any other day, one shared draft string, 1..28.
const STATEMENT_PRESETS: { day: number; label: string }[] = [
  { day: 1, label: '1st' },
  { day: 15, label: '15th' },
];

type StatementDayParse = { ok: true; value: number | null } | { ok: false };

function parseStatementDayInput(text: string): StatementDayParse {
  const trimmed = text.trim();
  if (!trimmed) return { ok: true, value: null };
  if (!/^\d+$/.test(trimmed)) return { ok: false };
  const day = Number(trimmed);
  if (!Number.isSafeInteger(day) || day < 1 || day > 28) return { ok: false };
  return { ok: true, value: day };
}

function isTransfer(tx: { category: string; paymentMethod: string | null }): boolean {
  return tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER';
}

/**
 * Statement-cycle dates (lite): startMs is the most recent clamped
 * statement day at-or-before today (local midnight) — if today's date
 * is on/after this month's clamped day the cycle opened this month,
 * else last month. statementDay is stored 1..28; clamp to the month's
 * length anyway so short months never overflow into the next month.
 * nextMs is the first clamped statement day strictly after today,
 * shown only as an approximate due-by hint — true statement-cycle due
 * dating is full-scope work, not this lite pass.
 */
function statementCycleDates(
  statementDay: number | null,
  nowMs: number,
): { startMs: number; nextMs: number } | null {
  if (
    statementDay == null ||
    !Number.isSafeInteger(statementDay) ||
    statementDay < 1 ||
    statementDay > 28
  ) {
    return null;
  }
  const clampedDay = (year: number, month: number) =>
    Math.min(statementDay, new Date(year, month + 1, 0).getDate());
  const today = new Date(nowMs);
  const year = today.getFullYear();
  const month = today.getMonth();
  const thisMonthDay = clampedDay(year, month);
  if (today.getDate() >= thisMonthDay) {
    const nextMonth = new Date(year, month + 1, 1);
    return {
      startMs: new Date(year, month, thisMonthDay).getTime(),
      nextMs: new Date(
        nextMonth.getFullYear(),
        nextMonth.getMonth(),
        clampedDay(nextMonth.getFullYear(), nextMonth.getMonth()),
      ).getTime(),
    };
  }
  const prevMonth = new Date(year, month - 1, 1);
  return {
    startMs: new Date(
      prevMonth.getFullYear(),
      prevMonth.getMonth(),
      clampedDay(prevMonth.getFullYear(), prevMonth.getMonth()),
    ).getTime(),
    nextMs: new Date(year, month, thisMonthDay).getTime(),
  };
}

export default function AccountDetailScreen() {
  const params = useLocalSearchParams<{ key?: string | string[] }>();
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const transactions = useKharchaStore((s) => s.transactions);
  const cardBills = useKharchaStore((s) => s.cardBills);
  const accounts = useKharchaStore((s) => s.accounts);
  const upsertAccountRow = useKharchaStore((s) => s.upsertAccountRow);
  const removeAccountRow = useKharchaStore((s) => s.removeAccountRow);
  const theme = Palette[themeMode];

  const [nowMs, setNowMs] = useState(() => Date.now());
  // Refresh the time cutoff when transactions change or this screen
  // regains focus, so a later transaction is not excluded by the
  // mount-time cutoff while History (uncutoffed) already shows it.
  useEffect(
    () =>
      useKharchaStore.subscribe((state, prevState) => {
        if (state.transactions !== prevState.transactions) setNowMs(Date.now());
      }),
    [],
  );
  useFocusEffect(
    useCallback(() => {
      setNowMs(Date.now());
    }, []),
  );
  const [confirmRemove, setConfirmRemove] = useState(false);

  const canonicalKey = useMemo(() => resolveCanonicalKey(params.key), [params.key]);
  const row = useMemo(
    () => (canonicalKey ? accounts.find((a) => a.key === canonicalKey) : undefined),
    [accounts, canonicalKey],
  );
  const label = resolveLabel(canonicalKey, row);
  const mask = row?.accountMask || (canonicalKey ? parseAccountKey(canonicalKey)?.mask || '' : '');
  const selectedType: AccountType = row?.type ?? 'unknown';
  const isCardLoan = selectedType === 'card' || selectedType === 'loan';
  const isDetected = Boolean(row?.inferred) && selectedType === 'unknown';

  // Card/loan drafts mirror the stored row. Adjusting state during
  // render when the stored values change (row created by a type chip,
  // or just saved) keeps drafts in step without an effect; typing only
  // changes local state, so an in-progress edit is never overwritten.
  const storedCreditLimitPaise = row?.creditLimitPaise ?? null;
  const storedStatementDay = row?.statementDay ?? null;
  const [creditLimitInput, setCreditLimitInput] = useState(() =>
    paiseToRupeesInput(storedCreditLimitPaise),
  );
  const [statementDayInput, setStatementDayInput] = useState(() =>
    storedStatementDay != null ? String(storedStatementDay) : '',
  );
  const [cardError, setCardError] = useState<string | null>(null);
  const [prevStored, setPrevStored] = useState({
    creditLimitPaise: storedCreditLimitPaise,
    statementDay: storedStatementDay,
  });
  if (
    prevStored.creditLimitPaise !== storedCreditLimitPaise ||
    prevStored.statementDay !== storedStatementDay
  ) {
    setPrevStored({
      creditLimitPaise: storedCreditLimitPaise,
      statementDay: storedStatementDay,
    });
    setCreditLimitInput(paiseToRupeesInput(storedCreditLimitPaise));
    setStatementDayInput(storedStatementDay != null ? String(storedStatementDay) : '');
  }

  const derivedBalances = useMemo(
    () => derivedBalancesByAccount(transactions, nowMs),
    [transactions, nowMs],
  );
  const balancePaise = canonicalKey ? derivedBalances.get(canonicalKey) : undefined;

  // Card bill (rows typed 'card' only): paid-since-statement = credits
  // ON the card key in (cycle start, now]; owed-now lite = derived
  // balance magnitude. The derived balance already reflects most paid
  // credits (non-transfer credits after the latest snapshot are walked
  // into it, and everything at/before that snapshot is baked into the
  // stated balance), so available credit subtracts only paid credits
  // the derived balance does not yet include — transfer credits after
  // the snapshot, which the derived walk skips. Subtracting all of
  // paid-since again would double-count those payments. paid null
  // (invalid window/overflow) omits the paid and available rows; the
  // derived-only owed/limit lines still render.
  const cardBill = useMemo(() => {
    if (selectedType !== 'card' || !canonicalKey) return null;
    const owedPaise = balancePaise == null ? null : Math.max(0, -balancePaise);
    const cycle = statementCycleDates(storedStatementDay, nowMs);
    if (!cycle) return { cycle: null, owedPaise, paid: null, availablePaise: null };
    const accountKeyOfFn = (
      tx: CardBillTxLike & { bankName?: string | null; accountMask?: string | null },
    ) => accountKeyFor({ bank: tx.bankName, mask: tx.accountMask });
    // Store rows carry a numeric id while the oracle's TxLike id is a
    // string, so pass id-free likes; bank/mask ride along for the key fn.
    const cardBillTxs = transactions.map((tx) => ({
      amountPaise: tx.amountPaise,
      isIncome: tx.isIncome,
      category: tx.category,
      paymentMethod: tx.paymentMethod,
      merchant: tx.merchant,
      note: tx.note,
      timestampMs: tx.timestampMs,
      isDeleted: tx.isDeleted,
      bankName: tx.bankName,
      accountMask: tx.accountMask,
    }));
    const paid = computeCardPaidSinceStatement(cardBillTxs, accountKeyOfFn, {
      statementStartMs: cycle.startMs,
      nowMs,
      cardAccountKey: canonicalKey,
    });
    // Paid credits NOT yet reflected in the derived balance: transfer
    // credits (signedEffect skips them) timestamped after the latest
    // snapshot anchoring the derived walk. Falls back to the newest
    // snapshot overall when none is at/before nowMs (the derived
    // map's future-snapshot fallback), mirroring derivedBalances.
    let unreflectedPaidPaise: number | null = null;
    if (paid) {
      let anchorTs: number | null = null;
      let latestSnapshotTs: number | null = null;
      for (const tx of transactions) {
        if (tx.isDeleted || tx.balancePaise == null) continue;
        if (accountKeyFor({ bank: tx.bankName, mask: tx.accountMask }) !== canonicalKey) continue;
        if (latestSnapshotTs == null || tx.timestampMs >= latestSnapshotTs) {
          latestSnapshotTs = tx.timestampMs;
        }
        if (
          tx.timestampMs <= nowMs &&
          (anchorTs == null || tx.timestampMs >= anchorTs)
        ) {
          anchorTs = tx.timestampMs;
        }
      }
      const cutoffMs = anchorTs ?? latestSnapshotTs ?? nowMs;
      let sum = 0;
      let overflow = false;
      for (const tx of transactions) {
        if (tx.isDeleted || tx.isIncome !== true || !isTransfer(tx)) continue;
        if (tx.timestampMs <= cycle.startMs || tx.timestampMs <= cutoffMs || tx.timestampMs > nowMs) {
          continue;
        }
        if (accountKeyFor({ bank: tx.bankName, mask: tx.accountMask }) !== canonicalKey) continue;
        if (!Number.isSafeInteger(tx.amountPaise) || tx.amountPaise <= 0) continue;
        const refundWorded =
          REFUND_WORDS.some((w) => tx.merchant?.toLowerCase().includes(w)) ||
          REFUND_WORDS.some((w) => tx.note?.toLowerCase().includes(w));
        if (refundWorded) continue;
        sum += tx.amountPaise;
        if (!Number.isSafeInteger(sum)) {
          overflow = true;
          break;
        }
      }
      unreflectedPaidPaise = overflow ? null : sum;
    }
    const availablePaise = cardAvailablePaise(
      storedCreditLimitPaise,
      owedPaise,
      unreflectedPaidPaise,
    );
    return { cycle, owedPaise, paid, availablePaise };
  }, [
    selectedType,
    canonicalKey,
    balancePaise,
    storedStatementDay,
    storedCreditLimitPaise,
    transactions,
    nowMs,
  ]);

  // Latest stated-balance snapshot for this key, mirroring the accounts
  // list: the newest live row carrying a balancePaise for the key.
  const latestSnapshotMs = useMemo(() => {
    if (!canonicalKey) return null;
    let latest: number | null = null;
    for (const tx of transactions) {
      if (tx.isDeleted || tx.balancePaise == null) continue;
      if (accountKeyFor({ bank: tx.bankName, mask: tx.accountMask }) !== canonicalKey) continue;
      if (latest == null || tx.timestampMs >= latest) latest = tx.timestampMs;
    }
    return latest;
  }, [transactions, canonicalKey]);

  const history = useMemo(() => {
    if (!canonicalKey) return [];
    return transactions
      .filter(
        (tx) =>
          !tx.isDeleted &&
          accountKeyFor({ bank: tx.bankName, mask: tx.accountMask }) === canonicalKey,
      )
      .sort((a, b) => b.timestampMs - a.timestampMs || b.id - a.id);
  }, [transactions, canonicalKey]);

  // Native card bills for this account: the canonical key carries a
  // normalized last-4 mask, so matching is determinable — a bill matches
  // when its normalized mask equals this screen's mask and its bank
  // (when both sides name one) does not contradict this account's bank.
  // Bills without a mask, or on a mask-less (bank-only) account, cannot
  // be attributed and are left out. Newest received first.
  const matchingCardBills = useMemo(() => {
    const screenMask = normalizeMask(mask);
    if (!screenMask) return [];
    const screenBank =
      normalizeBankName(row?.bankName) ||
      (canonicalKey ? parseAccountKey(canonicalKey)?.bank || '' : '');
    return cardBills
      .filter((bill) => {
        if (normalizeMask(bill.accountMask) !== screenMask) return false;
        const billBank = normalizeBankName(bill.bankName);
        return (
          !billBank ||
          !screenBank ||
          foldBankNameForMatch(billBank) === foldBankNameForMatch(screenBank)
        );
      })
      .sort((a, b) => b.receivedMs - a.receivedMs || b.id - a.id);
  }, [cardBills, canonicalKey, mask, row]);

  const money = (paise: number) => (stealth ? '•••••' : formatPaise(paise));

  const handleTypeChange = (type: AccountType) => {
    if (!canonicalKey) return;
    setCardError(null);
    setConfirmRemove(false);
    // Typing an account is metadata only; the store flips inferred to
    // false for manual type/limit edits, and creates the row on the
    // deleted-row path so a picker tap here is how it comes back.
    upsertAccountRow({ key: canonicalKey, type });
  };

  const handleSaveCardLoan = () => {
    if (!canonicalKey) return;
    let creditLimitPaise: number | null = null;
    if (creditLimitInput.trim()) {
      const parsed = parseRupeesToPaise(creditLimitInput);
      if (parsed == null || parsed <= 0) {
        setCardError('Enter a valid credit limit');
        return;
      }
      creditLimitPaise = parsed;
    }
    const parsedDay = parseStatementDayInput(statementDayInput);
    if (!parsedDay.ok) {
      setCardError('Enter a day from 1 to 28');
      return;
    }
    setCardError(null);
    upsertAccountRow({ key: canonicalKey, creditLimitPaise, statementDay: parsedDay.value });
  };

  const handleRemove = () => {
    if (!canonicalKey) return;
    if (!confirmRemove) {
      setConfirmRemove(true);
      return;
    }
    removeAccountRow(canonicalKey);
    router.back();
  };

  const signedAmountText = (tx: (typeof history)[number]): string => {
    if (stealth) return '•••••';
    if (isTransfer(tx)) return formatPaise(tx.amountPaise);
    return tx.isIncome ? formatPaise(tx.amountPaise, true) : formatPaise(-tx.amountPaise);
  };

  const cardCycle = cardBill?.cycle ?? null;
  const cardPaid = cardBill?.paid ?? null;
  const cardOwedPaise = cardBill?.owedPaise ?? null;
  const cardAvailableValue = cardBill?.availablePaise ?? null;

  const billRow = (
    rowLabel: string,
    value: string,
    valueColor: string,
    a11yLabel: string,
    sub?: string,
  ) => (
    <View accessible accessibilityLabel={a11yLabel} style={styles.billRow}>
      <View style={styles.flex}>
        <Text style={[Type.rowTitle, { color: theme.ink }]}>{rowLabel}</Text>
        {sub ? <Text style={[Type.rowSub, { color: theme.ink3 }]}>{sub}</Text> : null}
      </View>
      <Text style={[Type.amount, { color: valueColor }]}>{value}</Text>
    </View>
  );

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top', 'bottom']}>
      <View style={styles.header}>
        <PressableScale
          onPress={() => router.back()}
          accessibilityRole="button"
          accessibilityLabel="Go back"
          hitSlop={12}
          style={[styles.backBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
        >
          <ArrowLeft size={18} color={theme.ink} />
        </PressableScale>
        <Text numberOfLines={1} accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
          {label}
        </Text>
      </View>

      {!canonicalKey ? (
        <View style={styles.content}>
          <Text style={[Type.body, { color: theme.ink2 }]}>This account link is invalid.</Text>
        </View>
      ) : (
        <ScrollView
          showsVerticalScrollIndicator={false}
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={styles.content}
        >
          <View style={[styles.balanceCard, { backgroundColor: theme.accentTint, borderColor: theme.accentBorder }]}>
            <Text style={[Type.rowSub, { color: theme.ink2 }]}>
              Balance{mask ? ` · ••${mask}` : ''}
            </Text>
            <Text
              accessible
              accessibilityLabel={
                balancePaise == null
                  ? 'Balance not reported'
                  : stealth
                    ? 'Balance hidden'
                    : `Balance ${formatPaise(balancePaise)}`
              }
              style={[styles.balanceValue, { color: theme.ink }]}
            >
              {balancePaise == null ? '—' : money(balancePaise)}
            </Text>
            <Text style={[Type.rowSub, { color: theme.ink2 }]}>
              {latestSnapshotMs != null
                ? `As of ${relativeTime(latestSnapshotMs)}`
                : 'No balance reported yet'}
            </Text>
          </View>

          <View style={styles.section}>
            <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
              Account type
            </Text>
            <View accessibilityRole="radiogroup" accessibilityLabel="Account type" style={styles.chipRow}>
              {TYPE_OPTIONS.map((option) => {
                const selected = selectedType === option.value;
                return (
                  <PressableScale
                    key={option.value}
                    onPress={() => handleTypeChange(option.value)}
                    accessibilityRole="radio"
                    accessibilityState={{ selected, checked: selected }}
                    accessibilityLabel={option.label}
                    hitSlop={4}
                    style={[
                      styles.chip,
                      {
                        borderColor: selected ? theme.accentBorder : theme.hairline,
                        backgroundColor: selected ? theme.accentTint : theme.surface2,
                      },
                    ]}
                  >
                    <Text style={[Type.rowTitle, { color: selected ? theme.accent : theme.ink2 }]}>
                      {option.label}
                    </Text>
                  </PressableScale>
                );
              })}
            </View>
            {isDetected ? (
              <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                Detected from your transactions. Choose a type — we won&apos;t guess it.
              </Text>
            ) : null}
          </View>

          {isCardLoan ? (
            <View
              style={[
                styles.cardSection,
                { backgroundColor: theme.surface1, borderColor: theme.hairline },
              ]}
            >
              <View style={styles.field}>
                <Text style={[Type.rowTitle, { color: theme.ink }]}>Credit limit (₹)</Text>
                <TextInput
                  value={creditLimitInput}
                  onChangeText={(text) => {
                    setCreditLimitInput(text);
                    setCardError(null);
                  }}
                  placeholder="₹0"
                  placeholderTextColor={theme.ink3}
                  accessibilityLabel="Credit limit in rupees"
                  returnKeyType="done"
                  keyboardType="decimal-pad"
                  style={[
                    styles.input,
                    { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink },
                  ]}
                />
              </View>

              <View style={styles.field}>
                <Text style={[Type.rowTitle, { color: theme.ink }]}>Statement day</Text>
                <View style={styles.chipRow}>
                  {STATEMENT_PRESETS.map((preset) => {
                    const selected = statementDayInput.trim() === String(preset.day);
                    return (
                      <PressableScale
                        key={preset.day}
                        onPress={() => {
                          setStatementDayInput(String(preset.day));
                          setCardError(null);
                        }}
                        accessibilityRole="radio"
                        accessibilityState={{ selected, checked: selected }}
                        accessibilityLabel={`Statement day ${preset.label}`}
                        hitSlop={4}
                        style={[
                          styles.chip,
                          {
                            borderColor: selected ? theme.accentBorder : theme.hairline,
                            backgroundColor: selected ? theme.accentTint : theme.surface2,
                          },
                        ]}
                      >
                        <Text style={[Type.rowTitle, { color: selected ? theme.accent : theme.ink2 }]}>
                          {preset.label}
                        </Text>
                      </PressableScale>
                    );
                  })}
                  <TextInput
                    value={statementDayInput}
                    onChangeText={(text) => {
                      setStatementDayInput(text.replace(/[^0-9]/g, '').slice(0, 2));
                      setCardError(null);
                    }}
                    placeholder="Other day"
                    placeholderTextColor={theme.ink3}
                    accessibilityLabel="Other statement day"
                    returnKeyType="done"
                    keyboardType="number-pad"
                    style={[
                      styles.dayInput,
                      { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink },
                    ]}
                  />
                </View>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>Day of the month, 1 to 28.</Text>
              </View>

              {cardError ? (
                <Text accessibilityLiveRegion="polite" style={[Type.body, { color: theme.spendOver }]}>
                  {cardError}
                </Text>
              ) : null}

              <PressableScale
                onPress={handleSaveCardLoan}
                accessibilityRole="button"
                accessibilityLabel="Save credit limit and statement day"
                hitSlop={0}
                style={[styles.saveBtn, { backgroundColor: theme.accent }]}
              >
                <Text style={[styles.saveBtnText, { color: theme.accentInk }]}>Save</Text>
              </PressableScale>
            </View>
          ) : null}

          {row?.type === 'card' && cardBill ? (
            <View style={styles.section}>
              <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
                Card bill
              </Text>
              <View
                style={[
                  styles.cardSection,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline },
                ]}
              >
                {!cardCycle ? (
                  <Text style={[Type.body, { color: theme.ink2 }]}>
                    Set statement day above to see paid since your last statement.
                  </Text>
                ) : cardPaid ? (
                  billRow(
                    `Paid since ${HISTORY_DATE_FMT.format(new Date(cardCycle.startMs))}`,
                    money(cardPaid.paidPaise),
                    theme.ink,
                    `Paid since ${HISTORY_DATE_FMT.format(new Date(cardCycle.startMs))}${
                      stealth ? ', amount hidden' : `, ${formatPaise(cardPaid.paidPaise)}`
                    }`,
                    `${cardPaid.paymentCount} payment${cardPaid.paymentCount === 1 ? '' : 's'}${
                      cardPaid.excludedRefundCount > 0 ? ' · excludes refund-worded credits' : ''
                    }`,
                  )
                ) : null}

                {billRow(
                  'Owed now',
                  cardOwedPaise == null ? '—' : money(cardOwedPaise),
                  theme.ink,
                  cardOwedPaise == null
                    ? 'Owed now not reported'
                    : stealth
                      ? 'Owed now, amount hidden'
                      : `Owed now ${formatPaise(cardOwedPaise)}`,
                )}

                {cardCycle
                  ? billRow(
                      'Due by (approx.)',
                      HISTORY_DATE_FMT.format(new Date(cardCycle.nextMs)),
                      theme.ink,
                      `Due by approximately ${HISTORY_DATE_FMT.format(new Date(cardCycle.nextMs))}`,
                    )
                  : null}

                {cardAvailableValue != null ? (
                  billRow(
                    'Available credit',
                    money(cardAvailableValue),
                    cardAvailableValue < 0 ? theme.spendOver : theme.ink,
                    stealth
                      ? 'Available credit, amount hidden'
                      : `Available credit ${formatPaise(cardAvailableValue)}${
                          cardAvailableValue < 0 ? ', over limit' : ''
                        }`,
                    cardAvailableValue < 0 ? 'over limit' : undefined,
                  )
                ) : storedCreditLimitPaise == null ? (
                  <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                    Add credit limit to see available credit
                  </Text>
                ) : null}

                {storedCreditLimitPaise != null
                  ? billRow(
                      'Credit limit',
                      money(storedCreditLimitPaise),
                      theme.ink,
                      stealth
                        ? 'Credit limit, amount hidden'
                        : `Credit limit ${formatPaise(storedCreditLimitPaise)}`,
                    )
                  : null}

                <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                  Owed now is estimated from your derived balance.
                  {cardCycle ? ' Due date is approximated as the next statement day.' : ''}
                </Text>
              </View>
            </View>
          ) : null}

          {matchingCardBills.length > 0 ? (
            <View style={styles.section}>
              <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
                Card bills from messages
              </Text>
              {matchingCardBills.map((bill) => {
                // A message-routing id is never an issuer name: heading/
                // a11y use the bank name when present, else generic.
                const issuer = bill.bankName ? prettifyBankName(bill.bankName.trim()) : '';
                const heading = issuer || 'Card bill';
                const displayMask = normalizeMask(bill.accountMask);
                return (
                  <View
                    key={bill.id}
                    accessible
                    accessibilityLabel={`${heading}${issuer ? ' card bill' : ''}${
                      displayMask ? `, card ending ${displayMask}` : ''
                    }${bill.dueMs != null ? `, due ${HISTORY_DATE_FMT.format(new Date(bill.dueMs))}` : ''}`}
                    style={[
                      styles.cardSection,
                      { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    ]}
                  >
                    <View>
                      <Text style={[Type.rowTitle, { color: theme.ink }]}>{heading}</Text>
                      {displayMask ? (
                        <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                          Card ••{displayMask}
                        </Text>
                      ) : null}
                    </View>
                    {billRow(
                      'Total due',
                      bill.totalDuePaise == null ? '—' : money(bill.totalDuePaise),
                      theme.ink,
                      bill.totalDuePaise == null
                        ? 'Total due not reported'
                        : stealth
                          ? 'Total due, amount hidden'
                          : `Total due ${formatPaise(bill.totalDuePaise)}`,
                    )}
                    {bill.minDuePaise != null
                      ? billRow(
                          'Minimum due',
                          money(bill.minDuePaise),
                          theme.ink,
                          stealth
                            ? 'Minimum due, amount hidden'
                            : `Minimum due ${formatPaise(bill.minDuePaise)}`,
                        )
                      : null}
                    {bill.dueMs != null
                      ? billRow(
                          'Due date',
                          HISTORY_DATE_FMT.format(new Date(bill.dueMs)),
                          theme.ink,
                          `Due date ${HISTORY_DATE_FMT.format(new Date(bill.dueMs))}`,
                        )
                      : null}
                  </View>
                );
              })}
            </View>
          ) : null}

          <View style={styles.section}>
            <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
              History
            </Text>
            {history.length === 0 ? (
              <Text style={[Type.body, { color: theme.ink2 }]}>
                No transactions for this account yet.
              </Text>
            ) : (
              <View
                style={[
                  styles.historyCard,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline },
                ]}
              >
                {history.map((tx, idx) => {
                  const transfer = isTransfer(tx);
                  const merchantLabel =
                    tx.merchant || (transfer ? 'Transfer' : 'Transaction');
                  return (
                    <View
                      key={tx.id}
                      accessible
                      accessibilityLabel={`${merchantLabel}, ${HISTORY_DATE_FMT.format(new Date(tx.timestampMs))}${
                        transfer ? ', transfer' : ''
                      }, ${stealth ? 'amount hidden' : signedAmountText(tx)}`}
                      style={[styles.historyRow, idx > 0 ? styles.historyRowSpaced : null]}
                    >
                      <View style={[styles.historyTile, { backgroundColor: theme.surface2 }]}>
                        {transfer ? (
                          <ArrowsLeftRight size={18} color={theme.ink2} />
                        ) : (
                          <Text style={[styles.historyTileText, { color: theme.accent }]}>
                            {merchantLabel.trim().charAt(0).toUpperCase() || '?'}
                          </Text>
                        )}
                      </View>
                      <View style={styles.flex}>
                        <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                          {merchantLabel}
                        </Text>
                        <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                          {HISTORY_DATE_FMT.format(new Date(tx.timestampMs))}
                          {transfer ? ' · Transfer' : ''}
                        </Text>
                      </View>
                      <Text
                        style={[
                          Type.amount,
                          {
                            color: transfer
                              ? theme.ink2
                              : tx.isIncome
                                ? theme.income
                                : theme.ink,
                          },
                        ]}
                      >
                        {signedAmountText(tx)}
                      </Text>
                    </View>
                  );
                })}
              </View>
            )}
          </View>

          {row ? (
            <View style={styles.section}>
              <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                Removing this account removes only its saved details. Its transactions stay in
                your ledger.
              </Text>
              <PressableScale
                onPress={handleRemove}
                accessibilityRole="button"
                accessibilityLabel={confirmRemove ? 'Tap again to remove this account' : 'Remove account'}
                hitSlop={0}
                style={[
                  styles.removeBtn,
                  confirmRemove
                    ? { backgroundColor: theme.spendOver, borderColor: theme.spendOver }
                    : { backgroundColor: theme.surface1, borderColor: theme.spendOver },
                ]}
              >
                <Trash size={16} color={confirmRemove ? theme.spendOverInk : theme.spendOver} />
                <Text
                  style={[
                    Type.rowTitle,
                    { color: confirmRemove ? theme.spendOverInk : theme.spendOver },
                  ]}
                >
                  {confirmRemove ? 'Tap again to remove' : 'Remove account'}
                </Text>
              </PressableScale>
            </View>
          ) : null}
        </ScrollView>
      )}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    paddingHorizontal: Space[5],
    paddingTop: Space[3],
    paddingBottom: Space[4],
  },
  backBtn: {
    width: 38,
    height: 38,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { flex: 1, fontSize: 28, fontFamily: AlloFont.bold, letterSpacing: -0.6 },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[5] },
  balanceCard: {
    borderWidth: 1,
    borderRadius: Radius.xl,
    padding: Space[5],
    gap: Space[2],
  },
  balanceValue: { fontSize: 34, fontFamily: AlloFont.bold, letterSpacing: -0.8 },
  section: { gap: Space[3] },
  sectionTitle: { textTransform: 'uppercase' },
  chipRow: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: Space[2] },
  chip: {
    minHeight: 44,
    justifyContent: 'center',
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[4],
    paddingVertical: Space[2],
  },
  cardSection: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    gap: Space[4],
  },
  billRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: Space[3],
  },
  field: { gap: Space[2] },
  input: {
    minHeight: 52,
    borderRadius: Radius.md,
    borderWidth: 1,
    paddingHorizontal: Space[4],
    fontSize: 16,
  },
  dayInput: {
    minWidth: 104,
    minHeight: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    paddingHorizontal: Space[4],
    fontSize: 16,
  },
  saveBtn: {
    minHeight: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: Space[5],
  },
  saveBtnText: { fontSize: 15, fontFamily: AlloFont.bold },
  historyCard: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    gap: Space[3],
  },
  historyRow: { flexDirection: 'row', alignItems: 'center', gap: Space[3] },
  historyRowSpaced: { marginTop: Space[1] },
  historyTile: {
    width: 40,
    height: 40,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  historyTileText: { fontSize: 16, fontFamily: AlloFont.bold },
  flex: { flex: 1 },
  removeBtn: {
    minHeight: 48,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: Space[2],
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[5],
  },
});
