import React, { useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { ArrowLeft, Bank, TrendUp, Warning } from 'phosphor-react-native';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { derivedBalancesByAccount } from '../src/utils/accountBalance';
import { formatPaise } from '../src/utils/money';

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

function discrepancyLabel(key: string): string {
  const sep = key.indexOf('|');
  const bank = (sep >= 0 ? key.slice(0, sep) : key).trim();
  const mask = sep >= 0 ? key.slice(sep + 1).trim() : '';
  if (!bank) return 'Wallet';
  return mask ? `${bank} ••${mask}` : `${bank} Wallet`;
}

export default function AccountsScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const transactions = useKharchaStore((s) => s.transactions);
  const balanceDiscrepancies = useKharchaStore((s) => s.balanceDiscrepancies);
  const theme = Palette[themeMode];

  const [nowMs] = useState(() => Date.now());
  const { accounts, totalBalancePaise } = useMemo(() => {
    const derived = derivedBalancesByAccount(transactions, nowMs);
    const latestMsByKey = new Map<string, number>();
    for (const tx of transactions) {
      if (tx.isDeleted) continue;
      const bankName = tx.bankName?.trim() ?? '';
      if (!bankName || tx.balancePaise == null) continue;
      const key = `${bankName}|${tx.accountMask?.trim() ?? ''}`;
      const prev = latestMsByKey.get(key);
      if (prev === undefined || tx.timestampMs >= prev) latestMsByKey.set(key, tx.timestampMs);
    }
    const list = [...derived.entries()].map(([key, balancePaise]) => {
      const sep = key.lastIndexOf('|');
      const bankName = sep >= 0 ? key.slice(0, sep) : key;
      const maskRaw = sep >= 0 ? key.slice(sep + 1) : '';
      return {
        bankName,
        accountMask: maskRaw ? maskRaw : null,
        balancePaise,
        timestampMs: latestMsByKey.get(key) ?? nowMs,
      };
    });
    list.sort((a, b) => b.balancePaise - a.balancePaise);
    return {
      accounts: list,
      totalBalancePaise: list.reduce((sum, a) => sum + a.balancePaise, 0),
    };
  }, [transactions, nowMs]);

  // Liabilities (cards/loans owed) aren't modelled yet, so net worth currently
  // equals the bank-account total.
  const netWorthPaise = totalBalancePaise;
  const money = (paise: number) => (stealth ? '•••••' : formatPaise(paise));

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
      </View>

      {accounts.length === 0 ? (
        <ExpressiveEmptyState
          theme={theme}
          icon={<Bank size={36} color={theme.ink3} weight="duotone" />}
          title="No bank accounts yet"
          subtitle="Balances appear here once a transaction records one."
        />
      ) : (
        <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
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

          <View style={[styles.netWorthRow, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <View style={[styles.netWorthIcon, { backgroundColor: theme.surface2 }]}>
              <TrendUp size={20} color={theme.accent} />
            </View>
            <View style={styles.flex}>
              <Text style={[Type.rowTitle, { color: theme.ink }]}>Net worth</Text>
              <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                What you own minus what you owe
              </Text>
            </View>
            <Text
              accessible
              accessibilityLabel={stealth ? 'Net worth hidden' : `Net worth ${formatPaise(netWorthPaise)}`}
              style={[Type.amount, { color: theme.ink }]}
            >
              {money(netWorthPaise)}
            </Text>
          </View>

          {balanceDiscrepancies.length > 0 ? (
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
                    {discrepancyLabel(d.key)}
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
          ) : null}

          <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
            Bank Accounts
          </Text>

          <View>
            {accounts.map((account, idx) => (
              <View
                key={`${account.bankName}-${account.accountMask ?? ''}`}
                accessible
                accessibilityLabel={`${account.bankName} ${
                  account.accountMask ? `ending ${account.accountMask}` : 'wallet'
                }, balance ${stealth ? 'hidden' : formatPaise(account.balancePaise)}, ${relativeTime(account.timestampMs)}`}
                style={[
                  styles.accountRow,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline },
                  idx > 0 ? styles.accountRowSpaced : null,
                ]}
              >
                <View style={[styles.tile, { backgroundColor: theme.surface2 }]}>
                  <Text style={[styles.tileText, { color: theme.accent }]}>
                    {initialOf(account.bankName)}
                  </Text>
                </View>
                <View style={styles.flex}>
                  <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                    {account.bankName}
                  </Text>
                  <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                    {account.accountMask ? `••${account.accountMask}` : 'Wallet'} ·{' '}
                    {relativeTime(account.timestampMs)}
                  </Text>
                </View>
                <Text
                  style={[
                    Type.amount,
                    { color: account.balancePaise < 0 ? theme.spendOver : theme.ink },
                  ]}
                >
                  {money(account.balancePaise)}
                </Text>
              </View>
            ))}
          </View>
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
  title: { fontSize: 28, fontFamily: AlloFont.bold, letterSpacing: -0.6 },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[4] },
  totalCard: {
    borderWidth: 1,
    borderRadius: Radius.xl,
    padding: Space[5],
    gap: Space[2],
  },
  totalLabel: { fontSize: 14, fontFamily: AlloFont.semiBold },
  totalValue: { fontSize: 34, fontFamily: AlloFont.bold, letterSpacing: -0.8 },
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
  tile: {
    width: 44,
    height: 44,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  tileText: { fontSize: 18, fontFamily: AlloFont.bold },
});
