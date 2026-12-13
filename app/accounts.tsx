import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { ScrollView, Pressable, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useFocusEffect } from 'expo-router';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { ArrowsLeftRight } from 'phosphor-react-native/src/icons/ArrowsLeftRight';
import { Bank } from 'phosphor-react-native/src/icons/Bank';
import { Plus } from 'phosphor-react-native/src/icons/Plus';
import { TrendUp } from 'phosphor-react-native/src/icons/TrendUp';
import { Warning } from 'phosphor-react-native/src/icons/Warning';
import { X } from 'phosphor-react-native/src/icons/X';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { MergeAccountsSheet } from '../src/components/MergeAccountsSheet';
import { PressableScale } from '../src/components/PressableScale';
import {
  useKharchaStore,
  type AccountRow,
  type AccountType,
  type LastMergeUndo,
} from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { derivedBalancesByAccount } from '../src/utils/accountBalance';
import { accountKeyFor, parseAccountKey } from '../src/utils/accountKey';
import { formatPaise } from '../src/utils/money';
import { computeNetWorth } from '../src/utils/netWorth';

const SHORT_DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });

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

function initialOf(bankName: string): string {
  return bankName.trim().charAt(0).toUpperCase() || '?';
}

/** Title-case each word's first letter, leaving the rest untouched (canonical banks are lowercase; acronyms on a row survive). */
function prettifyBankName(name: string): string {
  return name
    .trim()
    .split(/\s+/)
    .filter(Boolean)
    .map((word) => word.charAt(0).toUpperCase() + word.slice(1))
    .join(' ');
}

interface AccountDisplay {
  label: string;
  mask: string;
  hasBank: boolean;
}

/**
 * One display-identity path for a canonical account key: the typed
 * accounts-slice row matched by key wins, else the parsed key's bank
 * prettified. Mask-only keys show a type fallback ('Card' for card rows,
 * else 'Account'); unparseable keys never render raw.
 */
function resolveAccountDisplay(key: string, row: AccountRow | undefined): AccountDisplay {
  const parsed = parseAccountKey(key);
  const bankRaw = row?.bankName?.trim() || parsed?.bank || '';
  const mask = row?.accountMask?.trim() || parsed?.mask || '';
  if (bankRaw) return { label: prettifyBankName(bankRaw), mask, hasBank: true };
  if (mask) return { label: row?.type === 'card' ? 'Card' : 'Account', mask, hasBank: false };
  return { label: 'Account', mask: '', hasBank: false };
}

/**
 * Type badge copy: an unknown type is never guessed, so it reads as the
 * action the user still owes ('Add type', accent-tinted, tap opens the
 * detail picker). 'Detected' (paired chip, inferred + unknown only) says
 * where the row came from — found in transaction history — without
 * claiming what kind of account it is.
 */
function typeBadgeLabel(type: AccountType): string {
  switch (type) {
    case 'bank':
      return 'Bank';
    case 'card':
      return 'Card';
    case 'loan':
      return 'Loan';
    case 'wallet':
      return 'Wallet';
    default:
      return 'Add type';
  }
}

function discrepancyLabel(key: string, row: AccountRow | undefined): string {
  const display = resolveAccountDisplay(key, row);
  if (display.mask) return `${display.label} ••${display.mask}`;
  return display.hasBank ? `${display.label} Wallet` : 'Wallet';
}

export default function AccountsScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const transactions = useKharchaStore((s) => s.transactions);
  const accountRows = useKharchaStore((s) => s.accounts);
  const balanceDiscrepancies = useKharchaStore((s) => s.balanceDiscrepancies);
  const lastMergeUndo = useKharchaStore((s) => s.lastMergeUndo);
  const undoLastMerge = useKharchaStore((s) => s.undoLastMerge);
  const theme = Palette[themeMode];

  const [mergeVisible, setMergeVisible] = useState(false);
  // The exact payload the user dismissed with X; a later merge produces
  // a new payload object, so its banner shows again.
  const [dismissedUndo, setDismissedUndo] = useState<LastMergeUndo | null>(null);
  const [undoBusy, setUndoBusy] = useState(false);
  const [undoError, setUndoError] = useState<string | null>(null);

  const [nowMs, setNowMs] = useState(() => Date.now());
  // Refresh the balance cutoff when the ledger changes or this screen
  // regains focus, so a snapshot arriving while the screen stays mounted
  // (foreground hydration) is not excluded by the mount-time cutoff.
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
  const accountRowsByKey = useMemo(
    () => new Map(accountRows.map((row) => [row.key, row])),
    [accountRows],
  );

  // Derived truth is unchanged: totals still sum the derived-balance map
  // (last stated snapshot walked forward), never the slice rows, and the
  // slice is only the typed identity layer joined onto those balances.
  const derivedBalances = useMemo(
    () => derivedBalancesByAccount(transactions, nowMs),
    [transactions, nowMs],
  );
  const totalBalancePaise = useMemo(
    () => [...derivedBalances.values()].reduce((sum, value) => sum + value, 0),
    [derivedBalances],
  );
  const latestMsByKey = useMemo(() => {
    const latest = new Map<string, number>();
    for (const tx of transactions) {
      if (tx.isDeleted || tx.balancePaise == null) continue;
      const key = accountKeyFor({ bank: tx.bankName, mask: tx.accountMask });
      if (!key) continue;
      const prev = latest.get(key);
      if (prev === undefined || tx.timestampMs >= prev) latest.set(key, tx.timestampMs);
    }
    return latest;
  }, [transactions]);

  // Manage list rows come from the accounts slice only (backfill on
  // hydrate makes an empty slice rare), active first, then bankName.
  const sortedRows = useMemo(() => {
    const withDisplay = accountRows.map((row) => ({
      row,
      display: resolveAccountDisplay(row.key, row),
    }));
    withDisplay.sort((a, b) => {
      if (a.row.active !== b.row.active) return a.row.active ? -1 : 1;
      return a.display.label.localeCompare(b.display.label) || a.row.key.localeCompare(b.row.key);
    });
    return withDisplay;
  }, [accountRows]);

  // Typed net worth (same partition as the net-worth screen): bank/wallet
  // balances are assets, card/loan negatives are liabilities, and
  // unknown-typed balances are never presented as confirmed assets — a
  // partial result is surfaced instead of silently counted.
  const netWorthResult = useMemo(
    () =>
      computeNetWorth(
        accountRows.map((row) => ({
          key: row.key,
          type: row.type,
          derivedBalancePaise: derivedBalances.get(row.key) ?? null,
          active: row.active,
        })),
      ),
    [accountRows, derivedBalances],
  );
  const netWorthPaise = netWorthResult?.netPaise ?? null;
  // computeNetWorth returns null (losing its partial flag) when no row
  // is counted — e.g. every active row's derived balance is null — so
  // the all-null partial case is derived here for the headline label.
  // The row renders on this flag alone (no derived total) and its a11y
  // label carries the partial state too.
  const netWorthAllNullPartial =
    netWorthPaise == null &&
    accountRows.some((row) => row.active) &&
    !accountRows.some((row) => row.active && derivedBalances.get(row.key) != null);
  const money = (paise: number) => (stealth ? '•••••' : formatPaise(paise));

  const openDetail = (key: string) => {
    // Keys carry '|' (and '%25'/'%7C' escapes in the bank segment);
    // encode so the segment survives routing intact. The detail screen
    // canonicalizes whatever arrives back via parseAccountKey.
    router.push(`/account/${encodeURIComponent(key)}` as Parameters<typeof router.push>[0]);
  };

  const discrepancyBanner =
    balanceDiscrepancies.length > 0 ? (
      <View
        accessible
        accessibilityLabel={`Balance mismatch, ${balanceDiscrepancies.length} ${
          balanceDiscrepancies.length === 1 ? 'discrepancy' : 'discrepancies'
        }`}
        style={[styles.mismatchCard, { backgroundColor: theme.warnTint, borderColor: theme.warn }]}
      >
        <View style={styles.mismatchHeader}>
          <Warning size={18} color={theme.warn} weight="bold" />
          <Text style={[Type.rowTitle, { color: theme.ink }]}>
            Balance mismatch · {balanceDiscrepancies.length}
          </Text>
        </View>
        {balanceDiscrepancies.slice(0, 3).map((d, idx) => (
          <View key={`disc-${idx}-${d.atMs}-${d.key}`} style={styles.mismatchRow}>
            <Text numberOfLines={1} style={[Type.rowSub, styles.flex, { color: theme.ink2 }]}>
              {discrepancyLabel(d.key, accountRowsByKey.get(d.key))}
            </Text>
            <Text style={[Type.amount, { color: theme.warn }]}>
              {stealth ? '••••' : formatPaise(d.deltaPaise, true)}
            </Text>
          </View>
        ))}
        {balanceDiscrepancies.length > 3 ? (
          <Text style={[Type.rowSub, { color: theme.ink2 }]}>
            +{balanceDiscrepancies.length - 3} more
          </Text>
        ) : null}
      </View>
    ) : null;

  const handleUndoMerge = async () => {
    if (!lastMergeUndo || undoBusy) return;
    setUndoBusy(true);
    setUndoError(null);
    try {
      // The store keeps the payload on failure (rollback), so the banner
      // stays up for a retry; on success it clears lastMergeUndo and the
      // banner disappears. The accounts list derives from the store, so
      // no manual refresh is needed either way.
      const ok = await undoLastMerge();
      if (!ok) setUndoError('Undo failed. Try again.');
    } catch {
      setUndoError('Undo failed. Try again.');
    } finally {
      setUndoBusy(false);
    }
  };

  // Session-only merge undo: driven purely by the store payload, so it
  // also appears when returning to this screen after a merge done
  // elsewhere in the session. The shared UndoToast only covers deletes,
  // hence this inline banner.
  const showMergeUndo = lastMergeUndo !== null && lastMergeUndo !== dismissedUndo;
  const mergeUndoBanner =
    showMergeUndo && lastMergeUndo ? (
      <View
        accessible
        accessibilityLabel={`Accounts merged, ${lastMergeUndo.changedCount} transactions moved. Undo available this session only.`}
        style={[styles.mergeUndoCard, { backgroundColor: theme.surface2, borderColor: theme.hairlineStrong }]}
      >
        <View style={styles.flex}>
          <Text style={[Type.rowTitle, { color: theme.ink }]}>Accounts merged</Text>
          <Text style={[Type.rowSub, { color: theme.ink2 }]}>
            {lastMergeUndo.changedCount} moved · Undo available this session only
          </Text>
          {undoError ? (
            <Text accessibilityLiveRegion="polite" style={[Type.rowSub, styles.undoError, { color: theme.warn }]}>
              {undoError}
            </Text>
          ) : null}
        </View>
        <PressableScale
          disabled={undoBusy}
          onPress={() => void handleUndoMerge()}
          accessibilityRole="button"
          accessibilityLabel="Undo merge"
          accessibilityState={{ disabled: undoBusy }}
          hitSlop={12}
          style={styles.mergeUndoBtn}
        >
          <Text style={[styles.undoText, { color: theme.accent }]}>{undoBusy ? 'Undoing…' : 'Undo'}</Text>
        </PressableScale>
        <PressableScale
          disabled={undoBusy}
          onPress={() => {
            setDismissedUndo(lastMergeUndo);
            setUndoError(null);
          }}
          accessibilityRole="button"
          accessibilityLabel="Dismiss undo"
          accessibilityState={{ disabled: undoBusy }}
          hitSlop={8}
          style={styles.mergeUndoDismiss}
        >
          <X size={16} color={theme.ink2} />
        </PressableScale>
      </View>
    ) : null;

  const hasDerived = derivedBalances.size > 0;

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
        <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
          Accounts
        </Text>
        <PressableScale
          onPress={() => router.push('/account-add' as Parameters<typeof router.push>[0])}
          accessibilityRole="button"
          accessibilityLabel="Add account"
          hitSlop={12}
          style={[styles.backBtn, { backgroundColor: theme.accent, borderColor: theme.accent }]}
        >
          <Plus size={18} color={theme.accentInk} />
        </PressableScale>
      </View>

      {sortedRows.length === 0 ? (
        <View style={styles.emptyWrap}>
          {discrepancyBanner}
          {mergeUndoBanner}
          <ExpressiveEmptyState
            theme={theme}
            icon={<Bank size={36} color={theme.ink3} weight="duotone" />}
            title="No accounts yet"
            subtitle="Accounts found in your transactions appear here. Add one yourself to get started."
            actionLabel="Add account"
            onAction={() => router.push('/account-add' as Parameters<typeof router.push>[0])}
          />
        </View>
      ) : (
        <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
          {hasDerived || netWorthAllNullPartial ? (
            <>
              {hasDerived ? (
                <View style={[styles.totalCard, { backgroundColor: theme.accentTint, borderColor: theme.accentBorder }]}>
                  <Bank size={22} color={theme.ink} weight="duotone" />
                  <Text style={[styles.totalLabel, { color: theme.ink2 }]}>In your accounts</Text>
                  <Text
                    accessible
                    accessibilityLabel={stealth ? 'Total balance hidden' : `In your accounts ${formatPaise(totalBalancePaise)}`}
                    style={[styles.totalValue, { color: theme.ink }]}
                  >
                    {money(totalBalancePaise)}
                  </Text>
                </View>
              ) : null}

              <Pressable
                onPress={() => router.push('/networth' as Parameters<typeof router.push>[0])}
                accessibilityRole="button"
                accessibilityLabel="View net worth details"
                style={[styles.netWorthRow, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
              >
                <View style={[styles.netWorthIcon, { backgroundColor: theme.surface2 }]}>
                  <TrendUp size={20} color={theme.accent} />
                </View>
                <View style={styles.flex}>
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>Net worth</Text>
                  <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                    What you own minus what you owe
                    {netWorthResult?.partial || netWorthAllNullPartial ? ' · Partial' : ''}
                  </Text>
                </View>
                <Text
                  accessible
                  accessibilityLabel={
                    stealth
                      ? 'Net worth hidden'
                      : netWorthPaise == null
                        ? netWorthAllNullPartial
                          ? 'Net worth not reported, partial estimate'
                          : 'Net worth not reported'
                        : `Net worth ${formatPaise(netWorthPaise)}${netWorthResult?.partial ? ', partial estimate' : ''}`
                  }
                  style={[Type.amount, { color: theme.ink }]}
                >
                  {netWorthPaise == null
                    ? netWorthAllNullPartial
                      ? '— · Partial'
                      : '—'
                    : money(netWorthPaise)}
                </Text>
              </Pressable>
            </>
          ) : null}

          {discrepancyBanner}

          {mergeUndoBanner}

          <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
            Accounts
          </Text>

          {/* Merge entry: the header already mirrors back/title/net-worth/
              add as icon buttons, so a labelled row above the list is the
              discoverable home for this text action. Needs 2+ accounts. */}
          {sortedRows.length >= 2 ? (
            <PressableScale
              onPress={() => setMergeVisible(true)}
              accessibilityRole="button"
              accessibilityLabel="Merge accounts"
              accessibilityHint="Move transactions from one account to another"
              hitSlop={0}
              style={[styles.mergeEntry, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
            >
              <View style={[styles.netWorthIcon, { backgroundColor: theme.surface2 }]}>
                <ArrowsLeftRight size={20} color={theme.accent} />
              </View>
              <View style={styles.flex}>
                <Text style={[Type.rowTitle, { color: theme.ink }]}>Merge accounts</Text>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                  Move transactions from one account to another
                </Text>
              </View>
            </PressableScale>
          ) : null}

          <View>
            {sortedRows.map(({ row, display }, idx) => {
              const balancePaise = derivedBalances.get(row.key);
              const latestMs = latestMsByKey.get(row.key);
              const typeLabel = typeBadgeLabel(row.type);
              const isUnknown = row.type === 'unknown';
              const isDetected = row.inferred && isUnknown;
              const subParts = [
                display.mask ? `••${display.mask}` : null,
                latestMs != null ? relativeTime(latestMs) : null,
              ].filter((part): part is string => part != null);
              return (
                <PressableScale
                  key={row.key}
                  onPress={() => openDetail(row.key)}
                  accessibilityRole="button"
                  accessibilityLabel={`${display.label}${
                    display.mask ? ` ending ${display.mask}` : ''
                  }, ${typeLabel}${isDetected ? ', detected from your transactions' : ''}, balance ${
                    balancePaise == null ? 'not reported' : stealth ? 'hidden' : formatPaise(balancePaise)
                  }${latestMs != null ? `, ${relativeTime(latestMs)}` : ''}. Tap for details.`}
                  hitSlop={0}
                  style={[
                    styles.accountRow,
                    { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    idx > 0 ? styles.accountRowSpaced : null,
                    !row.active ? styles.accountRowInactive : null,
                  ]}
                >
                  <View style={[styles.tile, { backgroundColor: theme.surface2 }]}>
                    <Text style={[styles.tileText, { color: theme.accent }]}>
                      {initialOf(display.label)}
                    </Text>
                  </View>
                  <View style={styles.flex}>
                    <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                      {display.label}
                    </Text>
                    <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                      {subParts.length > 0 ? subParts.join(' · ') : 'No activity yet'}
                    </Text>
                    <View style={styles.badgeRow}>
                      <View
                        style={[
                          styles.badge,
                          isUnknown
                            ? { backgroundColor: theme.accentTint, borderColor: theme.accentBorder }
                            : { backgroundColor: theme.surface2, borderColor: theme.hairline },
                        ]}
                      >
                        <Text
                          style={[
                            Type.badge,
                            { color: isUnknown ? theme.accent : theme.ink2 },
                          ]}
                        >
                          {typeLabel}
                        </Text>
                      </View>
                      {isDetected ? (
                        <View
                          style={[
                            styles.badge,
                            { backgroundColor: theme.surface2, borderColor: theme.hairline },
                          ]}
                        >
                          <Text style={[Type.badge, { color: theme.ink2 }]}>Detected</Text>
                        </View>
                      ) : null}
                    </View>
                  </View>
                  <Text
                    style={[
                      Type.amount,
                      {
                        color:
                          balancePaise != null && balancePaise < 0 ? theme.spendOver : theme.ink,
                      },
                    ]}
                  >
                    {balancePaise == null ? '—' : money(balancePaise)}
                  </Text>
                </PressableScale>
              );
            })}
          </View>
        </ScrollView>
      )}

      <MergeAccountsSheet
        visible={mergeVisible}
        accounts={accountRows}
        onClose={() => setMergeVisible(false)}
        onMerged={() => {
          setDismissedUndo(null);
          setUndoError(null);
        }}
      />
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
    width: 44,
    height: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { flex: 1, ...Type.screenTitle },
  emptyWrap: { paddingHorizontal: Space[5], gap: Space[4] },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[4] },
  totalCard: {
    borderWidth: 1,
    borderRadius: Radius.xl,
    padding: Space[5],
    gap: Space[2],
  },
  totalLabel: { fontSize: 14, fontFamily: AlloFont.semiBold },
  totalValue: { ...Type.display },
  netWorthRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
  },
  netWorthIcon: {
    width: 44,
    height: 44,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  flex: { flex: 1 },
  mismatchCard: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    gap: Space[2],
  },
  mismatchHeader: { flexDirection: 'row', alignItems: 'center', gap: Space[2] },
  mergeUndoCard: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
  },
  mergeUndoBtn: { paddingHorizontal: Space[2], paddingVertical: Space[2] },
  mergeUndoDismiss: {
    width: 36,
    height: 36,
    alignItems: 'center',
    justifyContent: 'center',
  },
  undoText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
  undoError: { marginTop: Space[1] },
  mergeEntry: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
  },
  mismatchRow: { flexDirection: 'row', alignItems: 'center', gap: Space[3] },
  sectionTitle: { marginTop: Space[2], textTransform: 'uppercase' },
  accountRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
  },
  accountRowSpaced: { marginTop: Space[3] },
  accountRowInactive: { opacity: 0.55 },
  tile: {
    width: 44,
    height: 44,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  tileText: { fontSize: 18, fontFamily: AlloFont.bold },
  badgeRow: { flexDirection: 'row', flexWrap: 'wrap', gap: Space[2], marginTop: Space[2] },
  badge: {
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[2],
    paddingVertical: 2,
  },
});
