import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AppState, FlatList, Platform, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { Eye, EyeSlash, Moon, Plus, Sun, UserCircle } from 'phosphor-react-native';
import { router } from 'expo-router';
import { KharchaEngine, type KharchaTransaction } from '../../modules/kharcha-engine';
import { AddExpenseModal } from '../../src/components/AddExpenseModal';
import { BudgetLimitModal } from '../../src/components/BudgetLimitModal';
import { OnboardingModal } from '../../src/components/OnboardingModal';
import { PressableScale } from '../../src/components/PressableScale';
import { ProfileSettingsModal } from '../../src/components/ProfileSettingsModal';
import { TransactionEditModal } from '../../src/components/TransactionEditModal';
import { TransactionRow } from '../../src/components/TransactionRow';
import { useKharchaStore } from '../../src/store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../../src/theme/tokens';
import { budgetBarColor } from '../../src/utils/colorLerp';
import { formatPaise, splitRupeeParts } from '../../src/utils/money';

type ActiveSheet =
  | { kind: 'add' }
  | { kind: 'budget' }
  | { kind: 'profile' }
  | { kind: 'onboarding' }
  | { kind: 'edit'; tx: KharchaTransaction }
  | null;

export default function PulseScreen() {
  const insets = useSafeAreaInsets();
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const monthlyLimitPaise = useKharchaStore((s) => s.monthlyLimitPaise);
  const transactions = useKharchaStore((s) => s.transactions);
  const onboardingDismissed = useKharchaStore((s) => s.onboardingDismissed);
  const settingsHydrated = useKharchaStore((s) => s.settingsHydrated);
  const toggleTheme = useKharchaStore((s) => s.toggleTheme);
  const toggleStealth = useKharchaStore((s) => s.toggleStealth);
  const setOnboardingDismissed = useKharchaStore((s) => s.setOnboardingDismissed);
  const hydrate = useKharchaStore((s) => s.hydrate);
  const softDeleteTx = useKharchaStore((s) => s.softDeleteTx);

  const theme = Palette[themeMode];
  const [sheet, setSheet] = useState<ActiveSheet>(null);
  const [listenerOn, setListenerOn] = useState(
    () => !KharchaEngine.isNativeAvailable() || KharchaEngine.isNotificationListenerEnabled()
  );
  const appStateRef = useRef<string | null | undefined>(AppState.currentState);
  const lastHydrateRef = useRef<number>(0);
  const autoOpenedOnboardingRef = useRef(false);

  useEffect(() => {
    lastHydrateRef.current = Date.now();
    hydrate();
    const sub = AppState.addEventListener('change', (nextState) => {
      const prevState = appStateRef.current;
      appStateRef.current = nextState;
      if (nextState === 'active') {
        setListenerOn(
          !KharchaEngine.isNativeAvailable() || KharchaEngine.isNotificationListenerEnabled()
        );
        // Skip redundant full SQLite re-hydration on quick inactive->active transitions (e.g. biometric prompt)
        const nowMs = Date.now();
        if (prevState === 'background' && nowMs - lastHydrateRef.current > 2000) {
          lastHydrateRef.current = nowMs;
          hydrate();
        }
      }
    });
    return () => sub.remove();
  }, [hydrate]);

  useEffect(() => {
    if (
      settingsHydrated &&
      !onboardingDismissed &&
      !listenerOn &&
      !autoOpenedOnboardingRef.current
    ) {
      autoOpenedOnboardingRef.current = true;
      setSheet({ kind: 'onboarding' });
    }
  }, [settingsHydrated, onboardingDismissed, listenerOn]);

  const { spend, income, remaining, pct, reviewCount, recent, wallets } = useMemo(() => {
    let sp = 0;
    let inc = 0;
    let rev = 0;
    const walletMap = new Map<string, { bank: string; mask: string; bal: number }>();
    const rec: KharchaTransaction[] = [];
    for (const t of transactions) {
      if (!t.isIncome && t.category !== 'Transfer') sp += t.amountPaise;
      if (t.isIncome) inc += t.amountPaise;
      if (t.needsReview) rev += 1;
      if (rec.length < 6) rec.push(t);
      if (t.balancePaise != null && t.bankName) {
        const key = `${t.bankName}-${t.accountMask ?? ''}`;
        if (!walletMap.has(key)) {
          walletMap.set(key, {
            bank: t.bankName,
            mask: t.accountMask ? `••${t.accountMask}` : 'Wallet',
            bal: t.balancePaise,
          });
        }
      }
    }
    const rem = monthlyLimitPaise - sp;
    return {
      spend: sp,
      income: inc,
      remaining: rem,
      pct: Math.min(100, Math.round((sp / monthlyLimitPaise) * 100)),
      reviewCount: rev,
      recent: rec,
      wallets: [...walletMap.values()],
    };
  }, [transactions, monthlyLimitPaise]);

  const parts = splitRupeeParts(remaining);
  const barColor = budgetBarColor(pct, remaining < 0, theme);
  const daysLeft = useMemo(() => {
    const now = new Date();
    return Math.max(
      1,
      new Date(now.getFullYear(), now.getMonth() + 1, 0).getDate() - now.getDate() + 1
    );
  }, []);
  const dailySafe = Math.max(0, Math.floor(remaining / daysLeft));

  const heroAccessibilityLabel = stealth
    ? 'Monthly budget summary hidden in stealth mode'
    : `${remaining < 0 ? 'Above monthly target' : 'Remaining this month'} ${formatPaise(Math.abs(remaining))}, spent ${formatPaise(spend)} of ${formatPaise(monthlyLimitPaise)} limit, inflow ${formatPaise(income)}`;

  const listHeader = useMemo(
    () => (
    <>
        <View style={styles.topBar}>
          <View style={styles.brandRow}>
            <Text style={[styles.brandTitle, { color: theme.ink }]}>Kharcha</Text>
            {!listenerOn ? (
              <PressableScale
                onPress={() => {
                  Haptics.selectionAsync();
                  setSheet({ kind: 'onboarding' });
                }}
                accessibilityRole="button"
                accessibilityLabel="Enable notification capture"
                style={[styles.setupPill, { backgroundColor: theme.warnTint, borderColor: theme.warn }]}
              >
                <Text style={[styles.setupPillText, { color: theme.warn }]}>Enable capture</Text>
              </PressableScale>
            ) : null}
          </View>
          <View style={styles.topActions}>
            <PressableScale
              onPress={() => {
                Haptics.selectionAsync();
                toggleStealth();
              }}
              accessibilityLabel={stealth ? 'Show balances' : 'Hide balances'}
              accessibilityRole="button"
              style={[styles.iconBtn, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
            >
              {stealth ? <EyeSlash size={18} color={theme.ink2} /> : <Eye size={18} color={theme.ink2} />}
            </PressableScale>
            <PressableScale
              onPress={() => {
                Haptics.selectionAsync();
                toggleTheme();
              }}
              accessibilityLabel="Switch theme"
              accessibilityRole="button"
              style={[styles.iconBtn, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
            >
              {themeMode === 'dark' ? <Sun size={18} color={theme.ink2} /> : <Moon size={18} color={theme.ink2} />}
            </PressableScale>
            <PressableScale
              onPress={() => {
                Haptics.selectionAsync();
                setSheet({ kind: 'profile' });
              }}
              accessibilityLabel="Profile and settings"
              accessibilityRole="button"
              style={[styles.iconBtn, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
            >
              <UserCircle size={18} color={theme.ink2} />
            </PressableScale>
          </View>
        </View>

        <PressableScale
          onPress={() => {
            Haptics.selectionAsync();
            setSheet({ kind: 'budget' });
          }}
          accessibilityRole="button"
          accessibilityLabel={heroAccessibilityLabel}
          accessibilityHint="Edit monthly budget"
          style={[styles.heroBlock, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
        >
          <View style={styles.heroKickerRow}>
            <Text style={[styles.heroKicker, { color: theme.ink2 }]}>
              {remaining < 0 ? 'Above monthly target' : 'Remaining this month'}
            </Text>
            <Text style={[styles.budgetEditHint, { color: theme.ink3 }]}>
              {stealth ? '••••' : `${formatPaise(monthlyLimitPaise)} limit`}
            </Text>
          </View>
          <View style={styles.heroFigureRow}>
            <Text
              style={[
                Type.heroRupees,
                { color: remaining < 0 ? theme.spendOver : theme.ink, fontVariant: ['tabular-nums'] },
              ]}
            >
              {stealth ? '₹•••••' : parts.main}
            </Text>
            {!stealth ? (
              <Text style={[Type.heroPaise, { color: theme.ink3, fontVariant: ['tabular-nums'] }]}>
                {parts.paise}
              </Text>
            ) : null}
          </View>
          <Text style={[styles.pacingHint, { color: theme.ink2 }]} numberOfLines={1}>
            {stealth
              ? '••••'
              : remaining >= 0
                ? `${formatPaise(dailySafe)}/day safe to spend · ${daysLeft}d left`
                : `${formatPaise(Math.abs(remaining))} above target · tap to adjust`}
          </Text>
          <View style={[styles.meterTrack, { backgroundColor: theme.surface2 }]}>
            <View
              style={[
                styles.meterFill,
                {
                  width: `${pct}%`,
                  backgroundColor: barColor,
                },
              ]}
            />
          </View>
          <View style={styles.heroFoot}>
            <Text style={[styles.footLabel, { color: theme.ink2 }]}>
              Spent{' '}
              <Text style={[styles.footVal, { color: theme.ink }]}>
                {stealth ? '••••' : formatPaise(spend)}
              </Text>
            </Text>
            <Text style={[styles.footLabel, { color: theme.ink2 }]}>
              Inflow{' '}
              <Text style={[styles.footVal, { color: theme.income }]}>
                {stealth ? '••••' : formatPaise(income, true)}
              </Text>
            </Text>
          </View>
        </PressableScale>

        {wallets.length > 0 ? (
          <FlatList
            horizontal
            data={wallets}
            keyExtractor={(item) => `${item.bank}-${item.mask}`}
            showsHorizontalScrollIndicator={false}
            contentContainerStyle={styles.walletStrip}
            renderItem={({ item }) => (
              <View
                style={[
                  styles.metalCard,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline },
                ]}
              >
                <View style={styles.metalTop}>
                  <Text style={[styles.metalBank, { color: theme.ink2 }]}>{item.bank}</Text>
                  <Text style={[styles.metalMask, { color: theme.ink3 }]}>{item.mask}</Text>
                </View>
                <Text style={[styles.metalBal, { color: theme.ink }]}>
                  {stealth ? '••••' : formatPaise(item.bal)}
                </Text>
              </View>
            )}
          />
        ) : null}

        {reviewCount > 0 ? (
          <PressableScale
            onPress={() => router.push('/(tabs)/ledger')}
            accessibilityRole="button"
            accessibilityLabel={`${reviewCount} transactions need review`}
            style={[
              styles.reviewBanner,
              { backgroundColor: theme.warnTint, borderColor: theme.warn },
            ]}
          >
            <View>
              <Text style={[styles.reviewTag, { color: theme.warn }]}>Needs Review</Text>
              <Text style={[styles.reviewSub, { color: theme.ink }]}>
                {reviewCount} transaction{reviewCount > 1 ? 's' : ''} to confirm
              </Text>
            </View>
            <Text style={[styles.reviewAction, { color: theme.warn }]}>Review</Text>
          </PressableScale>
        ) : null}

        <View style={styles.listHead}>
          <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Recent Activity</Text>
          <PressableScale
            onPress={() => router.push('/(tabs)/ledger')}
            accessibilityRole="button"
            accessibilityLabel="See all transactions"
            hitSlop={14}
          >
            <Text style={[styles.seeAll, { color: theme.accent }]}>See all</Text>
          </PressableScale>
        </View>
    </>
    ),
    [
      theme,
      themeMode,
      listenerOn,
      stealth,
      heroAccessibilityLabel,
      remaining,
      monthlyLimitPaise,
      parts.main,
      parts.paise,
      dailySafe,
      daysLeft,
      pct,
      barColor,
      spend,
      income,
      wallets,
      reviewCount,
      toggleStealth,
      toggleTheme,
    ]
  );

  const handleEditTx = useCallback((tx: KharchaTransaction) => {
    setSheet({ kind: 'edit', tx });
  }, []);

  const closeSheet = useCallback(() => {
    setSheet(null);
  }, []);

  const closeOnboarding = useCallback(() => {
    setOnboardingDismissed(true);
    setSheet(null);
  }, [setOnboardingDismissed]);

  const keyExtractor = useCallback((item: KharchaTransaction) => String(item.id), []);

  const renderItem = useCallback(
    ({ item, index }: { item: KharchaTransaction; index: number }) => (
      <View
        style={[
          styles.rowWrap,
          { backgroundColor: theme.surface1, borderColor: theme.hairline },
          index === 0 && styles.firstRow,
          index === recent.length - 1 && styles.lastRow,
        ]}
      >
        <TransactionRow
          tx={item}
          theme={theme}
          stealth={stealth}
          isLast={index === recent.length - 1}
          onPress={handleEditTx}
          onDelete={softDeleteTx}
        />
      </View>
    ),
    [theme, stealth, recent.length, handleEditTx, softDeleteTx]
  );

  const scrollBottomPad = Math.max(insets.bottom, 10) + 148;
  const fabBottom = Math.max(insets.bottom, 10) + 80;

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top']}>
      <FlatList
        data={recent}
        keyExtractor={keyExtractor}
        initialNumToRender={8}
        maxToRenderPerBatch={8}
        ListHeaderComponent={listHeader}
        ListEmptyComponent={
          <View style={[styles.emptyCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <Text style={[styles.emptyTitle, { color: theme.ink }]}>No transactions yet</Text>
            <Text style={[styles.emptySub, { color: theme.ink2 }]}>
              Tap + to add an expense or enable notification capture.
            </Text>
          </View>
        }
        showsVerticalScrollIndicator={false}
        contentContainerStyle={[styles.container, { paddingBottom: scrollBottomPad }]}
        renderItem={renderItem}
      />
      <PressableScale
        onPress={() => {
          Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
          setSheet({ kind: 'add' });
        }}
        accessibilityLabel="Add expense"
        accessibilityRole="button"
        containerStyle={[styles.fabWrap, { bottom: fabBottom }]}
        style={[styles.fab, { backgroundColor: theme.accent }]}
      >
        <Plus size={22} color={theme.accentInk} weight="bold" />
      </PressableScale>
      {sheet?.kind === 'edit' ? (
        <TransactionEditModal tx={sheet.tx} onClose={closeSheet} />
      ) : null}
      {sheet?.kind === 'add' ? (
        <AddExpenseModal visible onClose={closeSheet} />
      ) : null}
      {sheet?.kind === 'budget' ? (
        <BudgetLimitModal visible onClose={closeSheet} />
      ) : null}
      {sheet?.kind === 'profile' ? (
        <ProfileSettingsModal
          visible
          onClose={closeSheet}
          onOpenBudget={() => setSheet({ kind: 'budget' })}
        />
      ) : null}
      {sheet?.kind === 'onboarding' ? (
        <OnboardingModal visible onClose={closeOnboarding} />
      ) : null}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  container: { padding: Space[5] },
  topBar: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 18 },
  brandRow: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  brandTitle: { fontSize: 20, fontWeight: '700', letterSpacing: -0.5 },
  setupPill: { paddingHorizontal: 10, paddingVertical: 5, borderRadius: Radius.pill, borderWidth: 1 },
  setupPillText: { fontSize: 11, fontWeight: '700' },
  topActions: { flexDirection: 'row', gap: 8 },
  iconBtn: { width: 40, height: 40, borderRadius: 20, borderWidth: 1, alignItems: 'center', justifyContent: 'center' },
  heroBlock: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 22 },
  heroKickerRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  heroKicker: { fontSize: 12, fontWeight: '600' },
  budgetEditHint: { fontSize: 11, fontWeight: '600', fontVariant: ['tabular-nums'] },
  heroFigureRow: { flexDirection: 'row', alignItems: 'baseline', marginTop: 6 },
  pacingHint: { fontSize: 12, fontWeight: '500', marginTop: 4, fontVariant: ['tabular-nums'] },
  meterTrack: { height: 5, borderRadius: Radius.pill, overflow: 'hidden', marginVertical: 12 },
  meterFill: { height: '100%', borderRadius: Radius.pill },
  heroFoot: { flexDirection: 'row', justifyContent: 'space-between' },
  footLabel: { fontSize: 12 },
  footVal: { fontWeight: '700', fontVariant: ['tabular-nums'] },
  walletStrip: { gap: 10, paddingBottom: 20 },
  metalCard: { minWidth: 148, padding: 14, borderRadius: Radius.lg, borderWidth: 1 },
  metalTop: { flexDirection: 'row', justifyContent: 'space-between', gap: 8 },
  metalBank: { fontSize: 11, fontWeight: '600' },
  metalMask: { fontSize: 10, fontVariant: ['tabular-nums'] },
  metalBal: { fontSize: 16, fontWeight: '700', marginTop: 10, fontVariant: ['tabular-nums'] },
  reviewBanner: { padding: 14, borderRadius: Radius.md, borderWidth: 1, flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 20 },
  reviewTag: { fontSize: 11, fontWeight: '700' },
  reviewSub: { fontSize: 12, fontWeight: '600', marginTop: 2 },
  reviewAction: { fontSize: 12, fontWeight: '700' },
  listHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 },
  seeAll: { fontSize: 12, fontWeight: '600' },
  rowWrap: { borderLeftWidth: 1, borderRightWidth: 1 },
  firstRow: { borderTopWidth: 1, borderTopLeftRadius: Radius.lg, borderTopRightRadius: Radius.lg, overflow: 'hidden' },
  lastRow: { borderBottomWidth: 1, borderBottomLeftRadius: Radius.lg, borderBottomRightRadius: Radius.lg, overflow: 'hidden' },
  emptyCard: { borderRadius: Radius.lg, borderWidth: 1, padding: 18 },
  emptyTitle: { fontSize: 14, fontWeight: '600', marginBottom: 4 },
  emptySub: { fontSize: 12 },
  fabWrap: { position: 'absolute', right: 18 },
  fab: {
    width: 52,
    height: 52,
    borderRadius: 26,
    alignItems: 'center',
    justifyContent: 'center',
    ...Platform.select({
      ios: {
        shadowColor: '#000000',
        shadowOffset: { width: 0, height: 6 },
        shadowOpacity: 0.22,
        shadowRadius: 12,
      },
      android: {
        elevation: 6,
      },
      default: {},
    }),
  },
});
