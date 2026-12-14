import React, { useMemo, useState } from 'react';
import { KeyboardAvoidingView, Linking, Platform, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context';
import { useLocalSearchParams } from 'expo-router';
import { KharchaEngine } from '../../modules/kharcha-engine';
import { PressableScale } from '../../src/components/PressableScale';
import { useKharchaStore } from '../../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../../src/theme/tokens';
import { formatPaise, parseRupeesToPaise, parseSignedRupeesToPaise } from '../../src/utils/money';
import {
  buildSettlementTxPayload,
  isValidVpa,
  parseSplitPrefillParams,
  prepareBalancesForSettlement,
} from '../../src/utils/split';

const PARTY_PRESETS = [2, 3, 4, 5] as const;

export default function SplitScreen() {
  const insets = useSafeAreaInsets();
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const transactions = useKharchaStore((s) => s.transactions);
  const hydrated = useKharchaStore((s) => s.hydrated);
  const theme = Palette[themeMode];

  const nextBalanceId = React.useRef(3);
  const createBalanceRow = () => ({ id: `p-${nextBalanceId.current++}`, name: '', netRupees: '' });

  const [mode, setMode] = useState<'split' | 'settle'>('split');
  const [billRupees, setBillRupees] = useState('');
  const [peopleInput, setPeopleInput] = useState('3');
  const [loggedKeys, setLoggedKeys] = useState<Record<string, boolean>>({});
  const [loggingKey, setLoggingKey] = useState<string | null>(null);
  // Keyed by stable participant id, never display name: renaming a person
  // must not orphan their VPA, and renaming someone else TO that name must
  // not inherit it (wrong-payee risk).
  const [payeeVpaByCreditorId, setPayeeVpaByCreditorId] = useState<Record<string, string>>({});
  const [upiError, setUpiError] = useState<string | null>(null);
  const params = useLocalSearchParams<{ amount?: string; merchant?: string }>();

  // Render adjustment: apply navigation prefill when the params change.
  // Tracker starts empty so the mount-time prefill also applies.
  const prefillKey = `${params.amount ?? ''}|${params.merchant ?? ''}`;
  const [prevPrefillKey, setPrevPrefillKey] = useState('');
  if (prefillKey !== prevPrefillKey) {
    setPrevPrefillKey(prefillKey);
    const prefill = parseSplitPrefillParams(params);
    if (prefill) {
      setBillRupees(prefill.billRupees);
      setMode(prefill.mode);
    }
  }
  const [balances, setBalances] = useState([
    { id: 'p-1', name: '', netRupees: '' },
    { id: 'p-2', name: '', netRupees: '' },
  ]);

  // loggedKeys are keyed by participant IDs + amount (see settle rows) and
  // are deliberately NEVER cleared mid-session: clearing on structural
  // changes (add/remove/clear) or value edits un-marked already-logged
  // settlements and allowed duplicate manual transactions.

  const billPaise = parseRupeesToPaise(billRupees) ?? 0;
  const peopleCount = Math.max(1, Math.min(20, Math.trunc(Number(peopleInput)) || 1));

  const splitParts = useMemo(() => {
    return KharchaEngine.splitBill(billPaise, peopleCount);
  }, [billPaise, peopleCount]);

  const recentExpenses = useMemo(
    () =>
      transactions
        .filter((tx) => !tx.isDeleted && !tx.isIncome && tx.amountPaise > 0)
        .sort((a, b) => b.timestampMs - a.timestampMs)
        .slice(0, 4),
    [transactions],
  );

  const { settlements, sumPaise, hasNonZero, hasInvalid, invalidLabels, idByName } = useMemo(() => {
    const prepared = prepareBalancesForSettlement(balances, parseSignedRupeesToPaise);
    const ids = new Map<string, string>();
    prepared.parsed.forEach((p) => {
      if (!ids.has(p.name)) ids.set(p.name, p.id);
    });
    return {
      // The native simplifier speaks name+balance only; ids stay TS-side
      // for VPA keying.
      settlements: KharchaEngine.simplifyDebts(
        prepared.parsed.map(({ name, netBalancePaise }) => ({ name, netBalancePaise }))
      ),
      sumPaise: prepared.sumPaise,
      hasNonZero: prepared.hasNonZero,
      hasInvalid: prepared.hasInvalid,
      invalidLabels: prepared.invalidLabels,
      idByName: ids,
    };
  }, [balances]);

  const scrollBottomPad = Math.max(insets.bottom, 10) + 96;

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top']}>
      <KeyboardAvoidingView behavior={Platform.OS === 'ios' ? 'padding' : 'height'} style={styles.flex}>
        <ScrollView
          contentContainerStyle={[styles.container, { paddingBottom: scrollBottomPad }]}
          keyboardShouldPersistTaps="handled"
          showsVerticalScrollIndicator={false}
        >
          <View accessibilityRole="tablist" style={[styles.segmented, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <PressableScale
              onPress={() => setMode('split')}
              accessibilityRole="tab"
              accessibilityLabel="Split Bill"
              accessibilityState={{ selected: mode === 'split' }}
              containerStyle={styles.flex}
              style={[styles.segBtn, mode === 'split' && { backgroundColor: theme.accent }]}
            >
              <Text style={[styles.segText, { color: mode === 'split' ? theme.accentInk : theme.ink2 }]}>
                Split Bill
              </Text>
            </PressableScale>
            <PressableScale
              onPress={() => setMode('settle')}
              accessibilityRole="tab"
              accessibilityLabel="Settle Up"
              accessibilityState={{ selected: mode === 'settle' }}
              containerStyle={styles.flex}
              style={[styles.segBtn, mode === 'settle' && { backgroundColor: theme.accent }]}
            >
              <Text style={[styles.segText, { color: mode === 'settle' ? theme.accentInk : theme.ink2 }]}>
                Settle Up
              </Text>
            </PressableScale>
          </View>

          {mode === 'split' ? (
          <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitleMb, { color: theme.ink2 }]}>
              Split a Bill
            </Text>
            <View style={styles.splitInputs}>
              <View style={styles.flex}>
                <Text style={[styles.label, { color: theme.ink2 }]}>Total (₹)</Text>
                <TextInput
                  value={billRupees}
                  onChangeText={setBillRupees}
                  placeholder="100.00"
                  placeholderTextColor={theme.ink3}
                  keyboardType="decimal-pad"
                  returnKeyType="done"
                  accessibilityLabel="Total bill amount in rupees"
                  style={[styles.input, { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink }]}
                />
              </View>
              <View style={styles.countBox}>
                <Text style={[styles.label, { color: theme.ink2 }]}>People</Text>
                <View style={styles.stepperRow}>
                  <PressableScale
                    onPress={() => setPeopleInput(String(Math.max(1, peopleCount - 1)))}
                    disabled={peopleCount <= 1}
                    accessibilityRole="button"
                    accessibilityLabel="Decrease people"
                    style={[
                      styles.stepperBtn,
                      { backgroundColor: peopleCount <= 1 ? theme.surface3 : theme.surface2, borderColor: theme.hairline },
                    ]}
                  >
                    <Text style={[styles.stepperText, { color: peopleCount <= 1 ? theme.ink3 : theme.ink }]}>−</Text>
                  </PressableScale>
                  <TextInput
                    value={peopleInput}
                    onChangeText={(val) => {
                      const digits = val.replace(/[^0-9]/g, '');
                      setPeopleInput(digits);
                    }}
                    onBlur={() => setPeopleInput(String(peopleCount))}
                    keyboardType="number-pad"
                    returnKeyType="done"
                    accessibilityLabel="Number of people"
                    style={[styles.input, styles.stepperInput, { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink }]}
                  />
                  <PressableScale
                    onPress={() => setPeopleInput(String(Math.min(20, peopleCount + 1)))}
                    disabled={peopleCount >= 20}
                    accessibilityRole="button"
                    accessibilityLabel="Increase people"
                    style={[
                      styles.stepperBtn,
                      { backgroundColor: peopleCount >= 20 ? theme.surface3 : theme.surface2, borderColor: theme.hairline },
                    ]}
                  >
                    <Text style={[styles.stepperText, { color: peopleCount >= 20 ? theme.ink3 : theme.ink }]}>+</Text>
                  </PressableScale>
                </View>
                <View style={styles.presetRow}>
                  {PARTY_PRESETS.map((n) => {
                    const active = peopleCount === n;
                    return (
                      <PressableScale
                        key={n}
                        onPress={() => setPeopleInput(String(n))}
                        accessibilityRole="button"
                        accessibilityLabel={`${n} people`}
                        accessibilityState={{ selected: active }}
                        containerStyle={styles.flex}
                        style={[
                          styles.presetChip,
                          {
                            backgroundColor: active ? theme.accentTint : theme.surface2,
                            borderColor: active ? theme.accent : theme.hairline,
                          },
                        ]}
                      >
                        <Text style={[styles.presetText, { color: active ? theme.accent : theme.ink2 }]}>
                          {n}
                        </Text>
                      </PressableScale>
                    );
                  })}
                </View>
              </View>
            </View>
            {recentExpenses.length > 0 ? (
              <View style={styles.recentWrap}>
                <Text style={[styles.label, styles.recentLabel, { color: theme.ink2 }]}>Pick from recent</Text>
                <ScrollView
                  horizontal
                  overScrollMode="never"
                  showsHorizontalScrollIndicator={false}
                  keyboardShouldPersistTaps="handled"
                  contentContainerStyle={styles.recentStrip}
                >
                  {recentExpenses.map((tx) => {
                    const active = billPaise === tx.amountPaise;
                    return (
                      <PressableScale
                        key={tx.id}
                        hitSlop={4}
                        onPress={() => setBillRupees(String(tx.amountPaise / 100))}
                        accessibilityRole="button"
                        accessibilityLabel={`Use ${tx.merchant} ${formatPaise(tx.amountPaise)}`}
                        style={[
                          styles.recentChip,
                          {
                            backgroundColor: active ? theme.accentTint : theme.surface2,
                            borderColor: active ? theme.accent : theme.hairline,
                          },
                        ]}
                      >
                        <Text
                          numberOfLines={1}
                          style={[styles.recentMerchant, { color: active ? theme.accent : theme.ink }]}
                        >
                          {tx.merchant}
                        </Text>
                        <Text style={[styles.recentAmt, { color: active ? theme.accent : theme.ink2 }]}>
                          {stealth ? '••••' : formatPaise(tx.amountPaise)}
                        </Text>
                      </PressableScale>
                    );
                  })}
                </ScrollView>
              </View>
            ) : null}
            {billPaise <= 0 ? (
              <View
                style={[
                  styles.warnPill,
                  { backgroundColor: theme.surface2, borderColor: theme.hairline },
                ]}
              >
                <Text style={[styles.warnText, { color: theme.ink2 }]}>
                  Enter a total bill amount to see each person&apos;s share.
                </Text>
              </View>
            ) : (
              <View style={styles.chipsWrap}>
                {splitParts.map((paise, i) => (
                  <View
                    key={i}
                    style={[
                      styles.partChip,
                      { backgroundColor: theme.surface2, borderColor: theme.hairline },
                    ]}
                  >
                    <Text style={[styles.partText, { color: theme.ink }]}>
                      P{i + 1}: {stealth ? '••••' : formatPaise(paise)}
                    </Text>
                  </View>
                ))}
              </View>
            )}
          </View>
          ) : (
          <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <View style={styles.settleHeader}>
              <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
                Settle Up
              </Text>
              <PressableScale
                disabled={Boolean(loggingKey)}
                onPress={() => setBalances([createBalanceRow(), createBalanceRow()])}
                accessibilityRole="button"
                accessibilityLabel="Reset participants"
                hitSlop={10}
                style={styles.clearBtn}
              >
                <Text style={[styles.clearBtnText, { color: theme.accent }]}>Reset</Text>
              </PressableScale>
            </View>
            {balances.map((b, idx) => {
              const isNegative = b.netRupees.trim().startsWith('-');
              return (
              <View key={b.id} style={styles.debtRow}>
                <TextInput
                  editable={!loggingKey}
                  value={b.name}
                  onChangeText={(val) => {
                    setBalances((prev) =>
                      prev.map((item) => (item.id === b.id ? { ...item, name: val } : item))
                    );
                  }}
                  placeholder={`Person ${idx + 1}`}
                  placeholderTextColor={theme.ink3}
                  returnKeyType="next"
                  accessibilityLabel={`Participant ${idx + 1} name`}
                  style={[styles.debtName, { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink }]}
                />
                <PressableScale
                  onPress={() => {
                    setBalances((prev) =>
                      prev.map((item) => {
                        if (item.id !== b.id) return item;
                        const trimmed = item.netRupees.trim();
                        if (trimmed.startsWith('-')) {
                          return { ...item, netRupees: trimmed.slice(1) };
                        }
                        return { ...item, netRupees: `-${trimmed.replace(/^\+/, '')}` };
                      })
                    );
                  }}
                  hitSlop={4}
                  accessibilityRole="button"
                  accessibilityLabel={`Toggle sign for ${b.name || `Participant ${idx + 1}`}, currently ${isNegative ? 'owes' : 'owed'}`}
                  style={[
                    styles.signBtn,
                    {
                      backgroundColor: isNegative ? theme.warnTint : theme.accentTint,
                      borderColor: isNegative ? theme.warn : theme.accentBorder,
                    },
                  ]}
                >
                  <Text style={[styles.signBtnText, { color: isNegative ? theme.warn : theme.accent }]}>
                    {isNegative ? '−' : '+'}
                  </Text>
                </PressableScale>
                <TextInput
                  editable={!loggingKey}
                  value={b.netRupees}
                  onChangeText={(val) => {
                    setBalances((prev) =>
                      prev.map((item) => (item.id === b.id ? { ...item, netRupees: val } : item))
                    );
                  }}
                  placeholder="0"
                  placeholderTextColor={theme.ink3}
                  keyboardType={Platform.OS === 'ios' ? 'numbers-and-punctuation' : 'decimal-pad'}
                  returnKeyType="done"
                  accessibilityLabel={`${b.name || `Participant ${idx + 1}`} net balance in rupees`}
                  style={[styles.debtInput, { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink }]}
                />
                {balances.length > 2 ? (
                  <PressableScale
                    disabled={Boolean(loggingKey)}
                    onPress={() => setBalances((prev) => prev.filter((item) => item.id !== b.id))}
                    accessibilityRole="button"
                    accessibilityLabel={`Remove participant ${idx + 1}`}
                    hitSlop={6}
                    style={[styles.removeBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
                  >
                    <Text style={[styles.removeBtnText, { color: theme.ink2 }]}>×</Text>
                  </PressableScale>
                ) : null}
              </View>
              );
            })}

            <PressableScale
              disabled={Boolean(loggingKey)}
              onPress={() => setBalances((prev) => [...prev, createBalanceRow()])}
              accessibilityRole="button"
              accessibilityLabel="Add person"
              style={[styles.addPersonBtn, { borderColor: theme.hairline }]}
            >
              <Text style={[styles.addPersonText, { color: theme.accent }]}>+ Add person</Text>
            </PressableScale>

            {settlements.length > 0 ? (
              <Text style={[styles.vpaNote, { color: theme.ink3 }]}>
                Optional: add each payee&apos;s UPI ID (VPA) below if your UPI app requires it to prefill payments.
              </Text>
            ) : null}

            <View style={styles.settleList}>
              {hasInvalid ? (
                <View
                  accessibilityLiveRegion="polite"
                  style={[
                    styles.warnPill,
                    { backgroundColor: theme.warnTint, borderColor: theme.warn },
                  ]}
                >
                  <Text style={[styles.warnText, { color: theme.warn }]}>
                    Enter a valid net balance for {invalidLabels.join(', ')} — amounts must be
                    numbers like 100 or -50. Settlements are blocked until then.
                  </Text>
                </View>
              ) : sumPaise !== 0 ? (
                <View
                  accessibilityLiveRegion="polite"
                  style={[
                    styles.warnPill,
                    { backgroundColor: theme.warnTint, borderColor: theme.warn },
                  ]}
                >
                  <Text style={[styles.warnText, { color: theme.warn }]}>
                    Off by {stealth ? '••••' : formatPaise(Math.abs(sumPaise))} — net balances must sum to ₹0.
                  </Text>
                </View>
              ) : !hydrated ? null : settlements.length === 0 ? (
                <View
                  accessibilityLiveRegion="polite"
                  style={[
                    styles.warnPill,
                    { backgroundColor: theme.surface2, borderColor: theme.hairline },
                  ]}
                >
                  <Text style={[styles.warnText, { color: theme.ink2 }]}>
                    {hasNonZero
                      ? 'Everyone is settled up.'
                      : "Enter each person's net balance (+owed, -owes) to simplify debts."}
                  </Text>
                </View>
              ) : (
                settlements.map((s, idx) => {
                  const creditorId = idByName.get(s.creditor) ?? s.creditor;
                  const rowKey = `${idByName.get(s.debtor) ?? s.debtor}->${creditorId}:${s.amountPaise}`;
                  const isLogged = Boolean(loggedKeys[rowKey]);
                  const isLogging = loggingKey === rowKey;
                  return (
                    <View
                      key={rowKey}
                      style={[
                        styles.settleRow,
                        { backgroundColor: theme.surface2, borderColor: theme.hairline },
                      ]}
                    >
                      <View style={styles.settleInfo}>
                        <Text numberOfLines={2} style={[styles.settleText, { color: theme.ink }]}>
                          {s.debtor} pays {s.creditor}
                        </Text>
                        <Text style={[styles.settleAmt, { color: theme.accent }]}>
                          {stealth ? '••••' : formatPaise(s.amountPaise)}
                        </Text>
                        <TextInput
                          value={payeeVpaByCreditorId[creditorId] ?? ''}
                          onChangeText={(val) => {
                            setPayeeVpaByCreditorId((prev) => ({ ...prev, [creditorId]: val }));
                            if (upiError) setUpiError(null);
                          }}
                          placeholder={`${s.creditor} UPI ID (optional)`}
                          placeholderTextColor={theme.ink3}
                          autoCapitalize="none"
                          autoCorrect={false}
                          keyboardType="email-address"
                          returnKeyType="done"
                          accessibilityLabel={`Optional payee UPI ID for ${s.creditor}`}
                          style={[styles.input, { marginTop: 6, backgroundColor: theme.surface1, borderColor: theme.hairline, color: theme.ink }]}
                        />
                      </View>
                      <View style={styles.settleActions}>
                        <PressableScale
                          onPress={async () => {
                            setUpiError(null);
                            const vpa = (payeeVpaByCreditorId[creditorId] ?? '').trim();
                            if (vpa && !isValidVpa(vpa)) {
                              setUpiError('Enter a valid UPI ID (for example name@okbank), or leave the UPI ID blank to pay without prefill.');
                              return;
                            }
                            const paParam = vpa ? `&pa=${encodeURIComponent(vpa)}` : '';
                            const url = `upi://pay?pn=${encodeURIComponent(s.creditor)}${paParam}&am=${(s.amountPaise / 100).toFixed(2)}&cu=INR&tn=${encodeURIComponent('Kharcha split')}`;
                            try {
                              await Linking.openURL(url);
                            } catch (err) {
                              const detail = err instanceof Error && err.message ? ` (${err.message})` : '';
                              setUpiError(`Could not open UPI app${detail}. Add a valid payee UPI ID or pay manually.`);
                            }
                          }}
                          accessibilityRole="button"
                          accessibilityLabel={`Pay ${s.creditor} via UPI`}
                          hitSlop={6}
                          style={[
                            styles.logBtn,
                            {
                              borderColor: theme.hairline,
                              backgroundColor: theme.surface1,
                            },
                          ]}
                        >
                          <Text style={[styles.logBtnText, { color: theme.ink }]}>Pay via UPI</Text>
                        </PressableScale>
                        <PressableScale
                          disabled={isLogged || isLogging}
                          onPress={async () => {
                            if (loggingKey === rowKey || loggedKeys[rowKey]) return;
                            setLoggingKey(rowKey);
                            try {
                              const payload = buildSettlementTxPayload(s);
                              await useKharchaStore
                                .getState()
                                .addManual(payload.amountPaise, payload.merchant, payload.category, payload.note);
                              setLoggedKeys((prev) => ({ ...prev, [rowKey]: true }));
                            } finally {
                              setLoggingKey((curr) => (curr === rowKey ? null : curr));
                            }
                          }}
                          accessibilityRole="button"
                          accessibilityLabel={isLogged ? 'Settlement logged' : `Log settlement ${s.debtor} to ${s.creditor}`}
                          hitSlop={6}
                          style={[
                            styles.logBtn,
                            {
                              borderColor: isLogged ? theme.hairline : theme.accent,
                              backgroundColor: isLogged ? theme.surface1 : theme.accentTint,
                            },
                          ]}
                        >
                          <Text style={[styles.logBtnText, { color: isLogged ? theme.ink3 : theme.accent }]}>
                            {isLogged ? 'Logged ✓' : isLogging ? 'Logging...' : 'Log settlement'}
                          </Text>
                        </PressableScale>
                      </View>
                    </View>
                  );
                })
              )}
              {upiError ? (
                <View
                  accessibilityLiveRegion="polite"
                  style={[
                    styles.warnPill,
                    { backgroundColor: theme.warnTint, borderColor: theme.spendOver },
                  ]}
                >
                  <Text style={[styles.warnText, { color: theme.spendOver }]}>{upiError}</Text>
                </View>
              ) : null}
            </View>
          </View>
          )}
        </ScrollView>
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  flex: { flex: 1 },
  container: { padding: Space[5] },
  segmented: { flexDirection: 'row', borderRadius: Radius.pill, borderWidth: 1, padding: 4, marginBottom: 18 },
  segBtn: { flex: 1, minHeight: 44, borderRadius: Radius.pill, alignItems: 'center', justifyContent: 'center' },
  segText: { fontSize: 13, fontFamily: AlloFont.bold, lineHeight: 17 },
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 18 },
  sectionTitleMb: { marginBottom: 12 },
  splitInputs: { flexDirection: 'row', gap: 10, marginBottom: 12 },
  countBox: { width: 140 },
  stepperRow: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  stepperBtn: { width: 44, height: 44, borderRadius: Radius.sm, borderWidth: 1, alignItems: 'center', justifyContent: 'center' },
  stepperText: { fontSize: 18, fontFamily: AlloFont.bold, lineHeight: 22 },
  stepperInput: { flex: 1, textAlign: 'center', paddingHorizontal: 4 },
  presetRow: { flexDirection: 'row', gap: 4, marginTop: 6 },
  presetChip: { minHeight: 40, borderRadius: Radius.sm, borderWidth: 1, alignItems: 'center', justifyContent: 'center' },
  presetText: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16, fontVariant: ['tabular-nums'] },
  recentWrap: { marginBottom: 12 },
  recentLabel: { marginBottom: 6 },
  recentStrip: { gap: 8, paddingRight: 4 },
  recentChip: { maxWidth: 160, paddingHorizontal: 12, paddingVertical: 8, borderRadius: Radius.pill, borderWidth: 1, flexDirection: 'row', alignItems: 'center', gap: 6 },
  recentMerchant: { fontSize: 12, fontFamily: AlloFont.semiBold, flexShrink: 1 },
  recentAmt: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16, fontVariant: ['tabular-nums'] },
  label: { fontSize: 11, fontFamily: AlloFont.semiBold, marginBottom: 4 },
  input: { minHeight: 44, borderRadius: Radius.sm, borderWidth: 1, paddingHorizontal: 12, fontSize: 14, fontVariant: ['tabular-nums'] },
  chipsWrap: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  partChip: { paddingHorizontal: 12, paddingVertical: 8, borderRadius: Radius.pill, borderWidth: 1 },
  partText: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16, fontVariant: ['tabular-nums'] },
  debtRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 },
  debtName: { flex: 1, minWidth: 0, marginRight: 8, minHeight: 44, borderRadius: Radius.sm, borderWidth: 1, paddingHorizontal: 10, fontSize: 14, fontFamily: AlloFont.semiBold },
  signBtn: { width: 40, height: 44, marginRight: 6, borderRadius: Radius.sm, borderWidth: 1, alignItems: 'center', justifyContent: 'center' },
  signBtnText: { fontSize: 18, fontFamily: AlloFont.bold, lineHeight: 20 },
  debtInput: { width: 88, minHeight: 44, borderRadius: Radius.sm, borderWidth: 1, paddingHorizontal: 10, fontSize: 14, textAlign: 'right', fontVariant: ['tabular-nums'] },
  vpaWrap: { marginBottom: 8 },
  vpaNote: { fontSize: 11, marginTop: 4 },
  settleHeader: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12 },
  clearBtn: { paddingHorizontal: 10, paddingVertical: 4, minHeight: 44, justifyContent: 'center' },
  clearBtnText: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16 },
  settleList: { marginTop: 8, gap: 8 },
  settleRow: { padding: 12, borderRadius: Radius.md, borderWidth: 1, flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  settleInfo: { flex: 1, marginRight: 10 },
  settleActions: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  settleText: { fontSize: 13, fontFamily: AlloFont.semiBold },
  settleAmt: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18, fontVariant: ['tabular-nums'] },
  logBtn: { minHeight: 44, justifyContent: 'center', paddingHorizontal: 10, paddingVertical: 6, borderRadius: Radius.sm, borderWidth: 1 },
  logBtnText: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16 },
  warnPill: { paddingHorizontal: 12, paddingVertical: 10, borderRadius: Radius.md, borderWidth: 1 },
  warnText: { fontSize: 12, fontFamily: AlloFont.semiBold },
  removeBtn: { width: 44, height: 44, marginLeft: 8, borderRadius: Radius.sm, borderWidth: 1, alignItems: 'center', justifyContent: 'center' },
  removeBtnText: { fontSize: 18, fontFamily: AlloFont.semiBold, lineHeight: 20 },
  addPersonBtn: { minHeight: 44, borderRadius: Radius.sm, borderWidth: 1, borderStyle: 'dashed', alignItems: 'center', justifyContent: 'center', marginBottom: 10 },
  addPersonText: { fontSize: 13, fontFamily: AlloFont.bold, lineHeight: 17 },
});
