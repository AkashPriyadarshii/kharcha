import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useFocusEffect } from 'expo-router';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { TrendUp } from 'phosphor-react-native/src/icons/TrendUp';
import { Warning } from 'phosphor-react-native/src/icons/Warning';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore, type AccountType } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { derivedBalancesByAccount } from '../src/utils/accountBalance';
import { formatPaise } from '../src/utils/money';
import { computeNetWorth } from '../src/utils/netWorth';

/** Title-case each word's first letter, leaving the rest untouched (mirrors accounts.tsx). */
function prettifyBankName(name: string): string {
  return name
    .trim()
    .split(/\s+/)
    .filter(Boolean)
    .map((word) => word.charAt(0).toUpperCase() + word.slice(1))
    .join(' ');
}

function initialOf(label: string): string {
  return label.trim().charAt(0).toUpperCase() || '?';
}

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
      return 'Unknown';
  }
}

const TYPE_GROUPS: { type: AccountType; heading: string }[] = [
  { type: 'bank', heading: 'Bank' },
  { type: 'wallet', heading: 'Wallet' },
  { type: 'card', heading: 'Card' },
  { type: 'loan', heading: 'Loan' },
  { type: 'unknown', heading: 'Unknown' },
];

export default function NetWorthScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const transactions = useKharchaStore((s) => s.transactions);
  const accountRows = useKharchaStore((s) => s.accounts);
  const theme = Palette[themeMode];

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

  const derivedBalances = useMemo(
    () => derivedBalancesByAccount(transactions, nowMs),
    [transactions, nowMs],
  );

  const activeRows = useMemo(() => accountRows.filter((row) => row.active), [accountRows]);

  // The headline partition comes only from computeNetWorth; per-account
  // lines below show the raw derived balance grouped by type and never
  // re-derive the asset/liability/unknown rules locally.
  const result = useMemo(
    () =>
      computeNetWorth(
        activeRows.map((row) => ({
          key: row.key,
          type: row.type,
          derivedBalancePaise: derivedBalances.get(row.key) ?? null,
          active: row.active,
        })),
      ),
    [activeRows, derivedBalances],
  );

  const lines = useMemo(() => {
    const mapped = activeRows.map((row) => {
      const bankRaw = row.bankName?.trim() || '';
      const mask = row.accountMask?.trim() || '';
      const label = bankRaw
        ? prettifyBankName(bankRaw)
        : mask
          ? row.type === 'card'
            ? 'Card'
            : 'Account'
          : 'Account';
      return {
        row,
        label,
        mask,
        balancePaise: derivedBalances.get(row.key) ?? null,
      };
    });
    mapped.sort(
      (a, b) => a.label.localeCompare(b.label) || a.row.key.localeCompare(b.row.key),
    );
    return mapped;
  }, [activeRows, derivedBalances]);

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
          Net worth
        </Text>
      </View>

      {result == null ? (
        <View style={styles.emptyWrap}>
          <ExpressiveEmptyState
            theme={theme}
            icon={<TrendUp size={36} color={theme.ink3} weight="duotone" />}
            title="No balances yet"
            subtitle="Balances appear here once a balance is captured for your accounts. Set account types in Accounts to classify them."
            actionLabel="Go to Accounts"
            onAction={() => router.push('/accounts' as Parameters<typeof router.push>[0])}
          />
        </View>
      ) : (
        <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
          <View
            style={[
              styles.headlineCard,
              { backgroundColor: theme.accentTint, borderColor: theme.accentBorder },
            ]}
          >
            <Text style={[styles.headlineLabel, { color: theme.ink2 }]}>Net worth</Text>
            <Text
              accessible
              accessibilityLabel={
                stealth ? 'Net worth hidden' : `Net worth ${formatPaise(result.netPaise)}`
              }
              style={[styles.headlineValue, { color: theme.ink }]}
            >
              {money(result.netPaise)}
            </Text>
            <Text
              accessible
              accessibilityLabel={
                stealth
                  ? 'Assets and liabilities hidden'
                  : `Assets ${formatPaise(result.assetsPaise)}, liabilities ${formatPaise(result.liabilitiesPaise)}`
              }
              style={[Type.rowSub, { color: theme.ink2 }]}
            >
              {`Assets ${money(result.assetsPaise)} · Liabilities ${money(result.liabilitiesPaise)}`}
            </Text>
            {result.unknownPaise > 0 ? (
              <Text
                accessible
                accessibilityLabel={
                  stealth
                    ? 'Uncategorised amount hidden'
                    : `Uncategorised ${formatPaise(result.unknownPaise)}`
                }
                style={[Type.rowSub, { color: theme.ink2 }]}
              >
                {`Uncategorised ${money(result.unknownPaise)}`}
              </Text>
            ) : null}
          </View>

          {result.partial ? (
            <View
              accessible
              accessibilityLabel="Some money isn't classified yet. Set account types in Accounts."
              style={[
                styles.noticeCard,
                { backgroundColor: theme.warnTint, borderColor: theme.warn },
              ]}
            >
              <Warning size={18} color={theme.warn} weight="bold" />
              <Text style={[Type.rowSub, styles.flex, { color: theme.ink }]}>
                {"Some money isn't classified yet — set account types in Accounts."}
              </Text>
            </View>
          ) : null}

          {TYPE_GROUPS.map((group) => {
            const groupLines = lines.filter((line) => line.row.type === group.type);
            if (groupLines.length === 0) return null;
            return (
              <View key={group.type}>
                <Text
                  accessibilityRole="header"
                  style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}
                >
                  {group.heading}
                </Text>
                {groupLines.map((line, idx) => {
                  const typeLabel = typeBadgeLabel(line.row.type);
                  const subParts = [
                    line.mask ? `••${line.mask}` : null,
                    line.balancePaise == null ? 'No balance reported' : null,
                  ].filter((part): part is string => part != null);
                  return (
                    <View
                      key={line.row.key}
                      accessible
                      accessibilityLabel={`${line.label}${
                        line.mask ? ` ending ${line.mask}` : ''
                      }, ${typeLabel}, balance ${
                        line.balancePaise == null
                          ? 'not reported'
                          : stealth
                            ? 'hidden'
                            : formatPaise(line.balancePaise)
                      }`}
                      style={[
                        styles.accountRow,
                        { backgroundColor: theme.surface1, borderColor: theme.hairline },
                        idx > 0 ? styles.accountRowSpaced : null,
                      ]}
                    >
                      <View style={[styles.tile, { backgroundColor: theme.surface2 }]}>
                        <Text style={[styles.tileText, { color: theme.accent }]}>
                          {initialOf(line.label)}
                        </Text>
                      </View>
                      <View style={styles.flex}>
                        <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                          {line.label}
                        </Text>
                        <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                          {subParts.length > 0 ? subParts.join(' · ') : '—'}
                        </Text>
                        <View style={styles.badgeRow}>
                          <View
                            style={[
                              styles.badge,
                              {
                                backgroundColor: theme.surface2,
                                borderColor: theme.hairline,
                              },
                            ]}
                          >
                            <Text style={[Type.badge, { color: theme.ink2 }]}>{typeLabel}</Text>
                          </View>
                        </View>
                      </View>
                      <Text
                        style={[
                          Type.amount,
                          {
                            color:
                              line.balancePaise != null && line.balancePaise < 0
                                ? theme.spendOver
                                : theme.ink,
                          },
                        ]}
                      >
                        {line.balancePaise == null ? '—' : money(line.balancePaise)}
                      </Text>
                    </View>
                  );
                })}
              </View>
            );
          })}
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
  headlineCard: {
    borderWidth: 1,
    borderRadius: Radius.xl,
    padding: Space[5],
    gap: Space[2],
  },
  headlineLabel: { fontSize: 14, fontFamily: AlloFont.semiBold },
  headlineValue: { ...Type.display },
  noticeCard: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
  },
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
  badgeRow: { flexDirection: 'row', flexWrap: 'wrap', gap: Space[2], marginTop: Space[2] },
  badge: {
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[2],
    paddingVertical: 2,
  },
  flex: { flex: 1 },
});
