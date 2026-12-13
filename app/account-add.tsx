import React, { useState } from 'react';
import { ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore, type AccountType } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { accountKeyFor, normalizeMask } from '../src/utils/accountKey';
import { parseRupeesToPaise } from '../src/utils/money';

const TYPE_OPTIONS: { value: AccountType; label: string }[] = [
  { value: 'bank', label: 'Bank' },
  { value: 'card', label: 'Card' },
  { value: 'loan', label: 'Loan' },
  { value: 'wallet', label: 'Wallet' },
];

// Statement-day entry (shared shape with the account detail screen):
// common presets as chips plus one numeric field for any other day.
// Both write the same draft string; empty means unset, valid is 1..28
// (the store sanitizer drops anything outside that range to null).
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

export default function AccountAddScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const accounts = useKharchaStore((s) => s.accounts);
  const upsertAccountRow = useKharchaStore((s) => s.upsertAccountRow);
  const theme = Palette[themeMode];

  const [bankName, setBankName] = useState('');
  const [maskInput, setMaskInput] = useState('');
  const [type, setType] = useState<AccountType>('bank');
  const [creditLimitInput, setCreditLimitInput] = useState('');
  const [statementDayInput, setStatementDayInput] = useState('');
  const [error, setError] = useState<string | null>(null);

  const isCardLoan = type === 'card' || type === 'loan';

  const handleSave = () => {
    const key = accountKeyFor({ bank: bankName, mask: maskInput });
    if (!key) {
      setError('Add a bank name or last digits');
      return;
    }
    if (accounts.some((row) => row.key === key)) {
      setError('This account already exists');
      return;
    }

    let creditLimitPaise: number | null = null;
    if (isCardLoan && creditLimitInput.trim()) {
      const parsed = parseRupeesToPaise(creditLimitInput);
      if (parsed == null || parsed <= 0) {
        setError('Enter a valid credit limit');
        return;
      }
      creditLimitPaise = parsed;
    }

    let statementDay: number | null = null;
    if (isCardLoan) {
      const parsedDay = parseStatementDayInput(statementDayInput);
      if (!parsedDay.ok) {
        setError('Enter a day from 1 to 28');
        return;
      }
      statementDay = parsedDay.value;
    }

    // Metadata only: this row never touches transactions. A manual row
    // is created inferred:false by the store.
    upsertAccountRow({
      key,
      type,
      ...(isCardLoan ? { creditLimitPaise, statementDay } : {}),
    });
    router.back();
  };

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
          Add account
        </Text>
      </View>

      <ScrollView
        automaticallyAdjustKeyboardInsets
        showsVerticalScrollIndicator={false}
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={styles.content}
      >
        <View style={styles.field}>
          <Text style={[Type.rowTitle, { color: theme.ink }]}>Bank name</Text>
          <TextInput
            value={bankName}
            onChangeText={(text) => {
              setBankName(text);
              setError(null);
            }}
            placeholder="Bank name"
            placeholderTextColor={theme.ink3}
            accessibilityLabel="Bank name"
            returnKeyType="next"
            autoCapitalize="none"
            style={[
              styles.input,
              { backgroundColor: theme.surface1, borderColor: theme.hairline, color: theme.ink },
            ]}
          />
        </View>

        <View style={styles.field}>
          <Text style={[Type.rowTitle, { color: theme.ink }]}>Last digits</Text>
          <TextInput
            value={maskInput}
            // Mirror normalizeMask: digits only, more than 4 keeps the last 4.
            onChangeText={(text) => {
              setMaskInput(normalizeMask(text));
              setError(null);
            }}
            placeholder="1234"
            placeholderTextColor={theme.ink3}
            accessibilityLabel="Last digits"
            returnKeyType="done"
            keyboardType="number-pad"
            style={[
              styles.input,
              { backgroundColor: theme.surface1, borderColor: theme.hairline, color: theme.ink },
            ]}
          />
          <Text style={[Type.rowSub, { color: theme.ink2 }]}>
            Last 4 digits, if you know them. A bank name alone is enough.
          </Text>
        </View>

        <View style={styles.field}>
          <Text style={[Type.rowTitle, { color: theme.ink }]}>Type</Text>
          <View accessibilityRole="radiogroup" accessibilityLabel="Account type" style={styles.chipRow}>
            {TYPE_OPTIONS.map((option) => {
              const selected = type === option.value;
              return (
                <PressableScale
                  key={option.value}
                  onPress={() => {
                    setType(option.value);
                    setError(null);
                  }}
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
        </View>

        {isCardLoan ? (
          <>
            <View style={styles.field}>
              <Text style={[Type.rowTitle, { color: theme.ink }]}>Credit limit (optional)</Text>
              <TextInput
                value={creditLimitInput}
                onChangeText={(text) => {
                  setCreditLimitInput(text);
                  setError(null);
                }}
                placeholder="₹0"
                placeholderTextColor={theme.ink3}
                accessibilityLabel="Credit limit in rupees"
                returnKeyType="done"
                keyboardType="decimal-pad"
                style={[
                  styles.input,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline, color: theme.ink },
                ]}
              />
            </View>

            <View style={styles.field}>
              <Text style={[Type.rowTitle, { color: theme.ink }]}>Statement day (optional)</Text>
              <View style={styles.chipRow}>
                {STATEMENT_PRESETS.map((preset) => {
                  const selected = statementDayInput.trim() === String(preset.day);
                  return (
                    <PressableScale
                      key={preset.day}
                      onPress={() => {
                        setStatementDayInput(String(preset.day));
                        setError(null);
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
                    setError(null);
                  }}
                  placeholder="Other day"
                  placeholderTextColor={theme.ink3}
                  accessibilityLabel="Other statement day"
                  returnKeyType="done"
                  keyboardType="number-pad"
                  style={[
                    styles.dayInput,
                    { backgroundColor: theme.surface1, borderColor: theme.hairline, color: theme.ink },
                  ]}
                />
              </View>
              <Text style={[Type.rowSub, { color: theme.ink2 }]}>Day of the month, 1 to 28.</Text>
            </View>
          </>
        ) : null}

        {error ? (
          <Text accessibilityLiveRegion="polite" style={[Type.body, { color: theme.spendOver }]}>
            {error}
          </Text>
        ) : null}

        <PressableScale
          onPress={handleSave}
          accessibilityRole="button"
          accessibilityLabel="Add account"
          hitSlop={0}
          style={[styles.saveBtn, { backgroundColor: theme.accent }]}
        >
          <Text style={[styles.saveBtnText, { color: theme.accentInk }]}>Add account</Text>
        </PressableScale>
      </ScrollView>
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
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[5] },
  field: { gap: Space[2] },
  input: {
    minHeight: 52,
    borderRadius: Radius.md,
    borderWidth: 1,
    paddingHorizontal: Space[4],
    fontSize: 16,
  },
  chipRow: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: Space[2] },
  chip: {
    minHeight: 44,
    justifyContent: 'center',
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[4],
    paddingVertical: Space[2],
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
    minHeight: 52,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: Space[5],
  },
  saveBtnText: { fontSize: 15, fontFamily: AlloFont.bold },
});
