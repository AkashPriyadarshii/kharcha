import React, { useMemo, useState } from 'react';
import { KeyboardAvoidingView, Platform, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context';
import { KharchaEngine } from '../../modules/kharcha-engine';
import { PressableScale } from '../../src/components/PressableScale';
import { useKharchaStore } from '../../src/store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../../src/theme/tokens';
import { formatPaise, parseRupeesToPaise, parseSignedRupeesToPaise } from '../../src/utils/money';

export default function SplitScreen() {
  const insets = useSafeAreaInsets();
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];

  const [mode, setMode] = useState<'split' | 'settle'>('split');
  const [billRupees, setBillRupees] = useState('100.00');
  const [peopleCount, setPeopleCount] = useState('3');
  const [balances, setBalances] = useState([
    { name: '', netRupees: '' },
    { name: '', netRupees: '' },
  ]);

  const splitParts = useMemo(() => {
    const paise = parseRupeesToPaise(billRupees) ?? 0;
    const count = Math.max(1, Math.min(20, Math.trunc(Number(peopleCount)) || 1));
    return KharchaEngine.splitBill(paise, count);
  }, [billRupees, peopleCount]);

  const settlements = useMemo(() => {
    const parsed = balances.map((b) => ({
      name: b.name,
      netBalancePaise: parseSignedRupeesToPaise(b.netRupees) ?? 0,
    }));
    return KharchaEngine.simplifyDebts(parsed);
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
          <View style={[styles.segmented, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <PressableScale
              onPress={() => setMode('split')}
              accessibilityRole="button"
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
              accessibilityRole="button"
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
            <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2, marginBottom: 12 }]}>
              Split a Bill
            </Text>
            <View style={styles.splitInputs}>
              <View style={styles.flex}>
                <Text style={[styles.label, { color: theme.ink2 }]}>Total (₹)</Text>
                <TextInput
                  value={billRupees}
                  onChangeText={setBillRupees}
                  keyboardType="decimal-pad"
                  accessibilityLabel="Total bill amount in rupees"
                  style={[styles.input, { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink }]}
                />
              </View>
              <View style={styles.countBox}>
                <Text style={[styles.label, { color: theme.ink2 }]}>People</Text>
                <TextInput
                  value={peopleCount}
                  onChangeText={setPeopleCount}
                  keyboardType="number-pad"
                  accessibilityLabel="Number of people"
                  style={[styles.input, { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink }]}
                />
              </View>
            </View>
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
                    P{i + 1}: {formatPaise(paise)}
                  </Text>
                </View>
              ))}
            </View>
          </View>
          ) : (
          <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12 }}>
              <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
                Settle Up
              </Text>
              <PressableScale
                onPress={() =>
                  setBalances([
                    { name: '', netRupees: '' },
                    { name: '', netRupees: '' },
                  ])
                }
                accessibilityRole="button"
                accessibilityLabel="Clear participants"
                hitSlop={10}
                style={{ paddingHorizontal: 10, paddingVertical: 4 }}
              >
                <Text style={{ fontSize: 12, fontWeight: '700', color: theme.accent }}>Clear</Text>
              </PressableScale>
            </View>
            {balances.map((b, idx) => (
              <View key={idx} style={styles.debtRow}>
                <TextInput
                  value={b.name}
                  onChangeText={(val) => {
                    const next = [...balances];
                    next[idx] = { ...next[idx], name: val };
                    setBalances(next);
                  }}
                  placeholder={`Person ${idx + 1}`}
                  placeholderTextColor={theme.ink3}
                  accessibilityLabel={`Participant ${idx + 1} name`}
                  style={[styles.debtName, { flex: 1, marginRight: 10, minHeight: 44, borderRadius: Radius.sm, borderWidth: 1, paddingHorizontal: 10, backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink }]}
                />
                <TextInput
                  value={b.netRupees}
                  onChangeText={(val) => {
                    const next = [...balances];
                    next[idx] = { ...next[idx], netRupees: val };
                    setBalances(next);
                  }}
                  placeholder="0"
                  placeholderTextColor={theme.ink3}
                  keyboardType="numbers-and-punctuation"
                  accessibilityLabel={`${b.name || `Participant ${idx + 1}`} net balance in rupees`}
                  style={[styles.debtInput, { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink }]}
                />
              </View>
            ))}

            <View style={styles.settleList}>
              {settlements.length === 0 ? (
                <View
                  accessibilityLiveRegion="polite"
                  style={[
                    styles.warnPill,
                    { backgroundColor: theme.warnTint, borderColor: theme.warn },
                  ]}
                >
                  <Text style={[styles.warnText, { color: theme.warn }]}>
                    Net balances must sum to ₹0 to simplify debts.
                  </Text>
                </View>
              ) : (
                settlements.map((s, idx) => (
                  <View
                    key={idx}
                    style={[
                      styles.settleRow,
                      { backgroundColor: theme.surface2, borderColor: theme.hairline },
                    ]}
                  >
                    <Text style={[styles.settleText, { color: theme.ink }]}>
                      {s.debtor} pays {s.creditor}
                    </Text>
                    <Text style={[styles.settleAmt, { color: theme.accent }]}>
                      {formatPaise(s.amountPaise)}
                    </Text>
                  </View>
                ))
              )}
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
  segBtn: { flex: 1, minHeight: 40, borderRadius: Radius.pill, alignItems: 'center', justifyContent: 'center' },
  segText: { fontSize: 13, fontWeight: '700' },
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 18 },
  splitInputs: { flexDirection: 'row', gap: 10, marginBottom: 12 },
  countBox: { width: 84 },
  label: { fontSize: 11, fontWeight: '600', marginBottom: 4 },
  input: { minHeight: 44, borderRadius: Radius.sm, borderWidth: 1, paddingHorizontal: 12, fontSize: 14, fontVariant: ['tabular-nums'] },
  chipsWrap: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  partChip: { paddingHorizontal: 12, paddingVertical: 8, borderRadius: Radius.pill, borderWidth: 1 },
  partText: { fontSize: 12, fontWeight: '700', fontVariant: ['tabular-nums'] },
  debtRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 },
  debtName: { fontSize: 14, fontWeight: '600' },
  debtInput: { width: 110, minHeight: 44, borderRadius: Radius.sm, borderWidth: 1, paddingHorizontal: 10, textAlign: 'right', fontVariant: ['tabular-nums'] },
  settleList: { marginTop: 8, gap: 8 },
  settleRow: { padding: 12, borderRadius: Radius.md, borderWidth: 1, flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  settleText: { fontSize: 13, fontWeight: '600' },
  settleAmt: { fontSize: 14, fontWeight: '700', fontVariant: ['tabular-nums'] },
  warnPill: { paddingHorizontal: 12, paddingVertical: 10, borderRadius: Radius.md, borderWidth: 1 },
  warnText: { fontSize: 12, fontWeight: '600' },
});
