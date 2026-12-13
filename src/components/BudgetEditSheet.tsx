import React, { useMemo, useState } from 'react';
import {
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  ScrollView,
  StyleSheet,
  Switch,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore, type BudgetKind, type BudgetRow, type StoreTransaction } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { visibleCategories } from '../utils/categoryRegistry';
import { suggestBudgetPaise } from '../utils/budgetSuggest';
import { formatPaise, parseRupeesToPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

const KIND_OPTIONS: { value: BudgetKind; label: string }[] = [
  { value: 'LIMIT', label: 'Limit' },
  { value: 'EXPECTED', label: 'Expected' },
  { value: 'TARGET', label: 'Target' },
];

// Simplification: the store accepts any cycle start day in 1..28, but the
// editor only offers these presets. An existing row on another day snaps
// to the nearest preset when the sheet opens (GoalEditSheet precedent);
// saving without touching the chips stores that preset day.
const CYCLE_PRESETS = [
  { day: 1, label: '1st' },
  { day: 11, label: '11th' },
  { day: 21, label: '21st' },
] as const;

interface Props {
  visible: boolean;
  row: BudgetRow | null;
  transactions: readonly StoreTransaction[];
  onClose: () => void;
}

function rupeesText(amountPaise: number): string {
  const rupees = Math.floor(amountPaise / 100);
  const rem = amountPaise % 100;
  return rem === 0 ? String(rupees) : `${rupees}.${String(rem).padStart(2, '0')}`;
}

function nearestCyclePreset(day: number): number {
  let best: number = CYCLE_PRESETS[0].day;
  let bestDiff = Number.POSITIVE_INFINITY;
  for (const preset of CYCLE_PRESETS) {
    const diff = Math.abs(preset.day - day);
    if (diff < bestDiff) {
      bestDiff = diff;
      best = preset.day;
    }
  }
  return best;
}

/**
 * Counted spend per category in the last 3 complete calendar months
 * (the month before this one and the two before that), mirroring the
 * forecast counted-spend rules: expense only, not deleted, amount > 0,
 * and neither Transfer guard (category or payment method) matched.
 */
function priorMonthlyCategorySpends(
  txs: readonly StoreTransaction[],
  category: string,
  nowMs: number,
): number[] {
  const now = new Date(nowMs);
  const totals: number[] = [];
  for (let i = 1; i <= 3; i += 1) {
    const startMs = new Date(now.getFullYear(), now.getMonth() - i, 1).getTime();
    const endMs = new Date(now.getFullYear(), now.getMonth() - i + 1, 1).getTime();
    let sum = 0;
    for (const tx of txs) {
      if (
        tx.isIncome ||
        tx.isDeleted ||
        tx.category !== category ||
        tx.category === 'Transfer' ||
        tx.paymentMethod === 'TRANSFER'
      ) {
        continue;
      }
      if (!Number.isFinite(tx.amountPaise) || tx.amountPaise <= 0) continue;
      if (tx.timestampMs < startMs || tx.timestampMs >= endMs) continue;
      sum += tx.amountPaise;
    }
    totals.push(sum);
  }
  return totals;
}

export function BudgetEditSheet({ visible, row, transactions, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const categories = useKharchaStore((s) => s.categories);
  const stealth = useKharchaStore((s) => s.stealth);
  const budgets = useKharchaStore((s) => s.budgets);
  const upsertBudget = useKharchaStore((s) => s.upsertBudget);
  const updateBudgetRow = useKharchaStore((s) => s.updateBudgetRow);
  const deleteBudgetRow = useKharchaStore((s) => s.deleteBudgetRow);
  const setCategoryLimit = useKharchaStore((s) => s.setCategoryLimit);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  const [sessionNowMs] = useState(() => Date.now());
  const [category, setCategory] = useState<string | null>(null);
  const [kind, setKind] = useState<BudgetKind>('LIMIT');
  const [amount, setAmount] = useState('');
  const [rollover, setRollover] = useState(false);
  const [cycleStartDay, setCycleStartDay] = useState<number>(1);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [saveError, setSaveError] = useState<string | null>(null);

  // Seed the form when the sheet opens for a (possibly different) row.
  const [prevVisible, setPrevVisible] = useState(visible);
  const [prevRowId, setPrevRowId] = useState<string | null>(row?.id ?? null);
  const rowId = row?.id ?? null;
  if (visible !== prevVisible || (visible && rowId !== prevRowId)) {
    setPrevVisible(visible);
    setPrevRowId(rowId);
    if (visible) {
      setCategory(row?.category ?? null);
      setKind(row?.kind ?? 'LIMIT');
      setAmount(row ? rupeesText(row.basePaise) : '');
      setRollover(row?.rolloverEnabled ?? false);
      setCycleStartDay(row ? nearestCyclePreset(row.cycleStartDay) : 1);
      setConfirmDelete(false);
      setSaveError(null);
    }
  }

  const pickerCategories = visibleCategories(categories).map((e) => e.name);
  if (row?.category && !pickerCategories.includes(row.category)) pickerCategories.push(row.category);
  if (category && !pickerCategories.includes(category)) pickerCategories.push(category);

  // A synthesised legacy row (id `legacy-<category>`) is not in the slice
  // yet: saving it goes through the category-keyed upsert (which seeds the
  // slice first) and deleting it clears the legacy limit directly.
  const persisted = row ? budgets.some((b) => b.id === row.id) : false;

  const suggestionPaise = useMemo(() => {
    if (!category || kind !== 'LIMIT') return null;
    return suggestBudgetPaise(priorMonthlyCategorySpends(transactions, category, sessionNowMs));
  }, [transactions, category, kind, sessionNowMs]);

  const parsedPaise = parseRupeesToPaise(amount);
  const amountValid = parsedPaise !== null && parsedPaise > 0;
  const canSave = category !== null && amountValid;

  const handleSave = () => {
    if (!canSave || !category || parsedPaise === null) return;
    const rolloverEnabled = kind === 'LIMIT' && rollover;
    if (row && persisted) {
      updateBudgetRow(row.id, {
        category,
        kind,
        basePaise: parsedPaise,
        rolloverEnabled,
        cycleStartDay,
      });
    } else {
      const id = upsertBudget({
        category,
        kind,
        basePaise: parsedPaise,
        rolloverEnabled,
        cycleStartDay,
      });
      if (!id) {
        setSaveError('Could not save this budget. Please try again.');
        return;
      }
    }
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
    onClose();
  };

  const handleDelete = () => {
    if (!row) return;
    if (!confirmDelete) {
      setConfirmDelete(true);
      return;
    }
    if (persisted) {
      deleteBudgetRow(row.id);
    } else {
      setCategoryLimit(row.category, null);
    }
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
    onClose();
  };

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType="slide"
      onRequestClose={onClose}
    >
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : 'height'}
        style={styles.backdropWrap}
      >
        <Pressable
          style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Dismiss"
        />
        <View
          accessibilityViewIsModal
          style={[
            styles.sheet,
            {
              backgroundColor: theme.surface2,
              borderColor: theme.hairlineStrong,
              borderTopColor: theme.specularTop,
              paddingBottom: Math.max(insets.bottom, 16) + Space[4],
            },
          ]}
        >
          <View style={[styles.grabber, { backgroundColor: theme.hairlineStrong }]} />
          <View style={styles.header}>
            <Text
              accessibilityRole="header"
              style={[Type.sectionTitle, { color: theme.ink, fontSize: 16, lineHeight: 22 }]}
            >
              {row ? 'Edit budget' : 'New budget'}
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close budget editor"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>

          <ScrollView
            overScrollMode="never"
            keyboardShouldPersistTaps="handled"
            bounces={false}
            showsVerticalScrollIndicator={false}
          >
            <Text style={[styles.label, { color: theme.ink2 }]}>Category</Text>
            <View style={styles.chips}>
              {pickerCategories.map((name) => {
                const selected = category === name;
                return (
                  <PressableScale
                    key={name}
                    onPress={() => setCategory(name)}
                    accessibilityRole="button"
                    accessibilityLabel={`Budget category ${name}`}
                    accessibilityState={{ selected }}
                    style={[
                      styles.chip,
                      {
                        backgroundColor: selected ? theme.accent : theme.surface3,
                        borderColor: selected ? theme.accent : theme.hairline,
                      },
                    ]}
                  >
                    <Text style={[styles.chipText, { color: selected ? theme.accentInk : theme.ink2 }]}>
                      {name}
                    </Text>
                  </PressableScale>
                );
              })}
            </View>

            <Text style={[styles.label, { color: theme.ink2 }]}>Kind</Text>
            <View style={styles.chips}>
              {KIND_OPTIONS.map((option) => {
                const selected = kind === option.value;
                return (
                  <PressableScale
                    key={option.value}
                    onPress={() => setKind(option.value)}
                    accessibilityRole="button"
                    accessibilityLabel={`Budget kind ${option.label}`}
                    accessibilityState={{ selected }}
                    style={[
                      styles.chip,
                      {
                        backgroundColor: selected ? theme.accent : theme.surface3,
                        borderColor: selected ? theme.accent : theme.hairline,
                      },
                    ]}
                  >
                    <Text style={[styles.chipText, { color: selected ? theme.accentInk : theme.ink2 }]}>
                      {option.label}
                    </Text>
                  </PressableScale>
                );
              })}
            </View>
            <Text style={[styles.helperText, { color: theme.ink3 }]}>
              Only Limit caps spending and alerts. Expected and Target just show pace.
            </Text>

            <Text style={[styles.label, { color: theme.ink2 }]}>Amount (₹)</Text>
            <TextInput
              value={amount}
              onChangeText={setAmount}
              placeholder="0"
              placeholderTextColor={theme.ink3}
              keyboardType="decimal-pad"
              maxLength={12}
              accessibilityLabel="Budget amount in rupees"
              style={[
                styles.input,
                styles.amountInput,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />
            {amount.trim().length > 0 && !amountValid ? (
              <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
                Enter a valid amount above zero
              </Text>
            ) : null}
            {suggestionPaise !== null ? (
              <PressableScale
                onPress={() => setAmount(rupeesText(suggestionPaise))}
                accessibilityRole="button"
                accessibilityLabel={`Use suggested budget ${stealth ? 'a hidden amount' : formatPaise(suggestionPaise)}`}
                hitSlop={8}
                style={[styles.suggestionBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline }]}
              >
                <Text style={[styles.suggestionText, { color: theme.ink2 }]}>
                  Suggested {stealth ? '••••' : formatPaise(suggestionPaise)} — tap to use
                </Text>
              </PressableScale>
            ) : null}

            <View style={styles.toggleRow}>
              <View style={styles.flex}>
                <Text style={[styles.label, styles.toggleLabel, { color: theme.ink2 }]}>
                  Carry unused amount over
                </Text>
                <Text style={[styles.helperText, styles.noMargin, { color: theme.ink3 }]}>
                  {kind === 'LIMIT'
                    ? 'Unused amount carries into the next cycle only.'
                    : 'Rollover applies to Limit budgets.'}
                </Text>
              </View>
              <Switch
                value={kind === 'LIMIT' && rollover}
                disabled={kind !== 'LIMIT'}
                onValueChange={setRollover}
                accessibilityLabel="Carry unused amount over"
                accessibilityState={{ disabled: kind !== 'LIMIT', checked: kind === 'LIMIT' && rollover }}
                trackColor={{ false: theme.surface3, true: theme.accent }}
                thumbColor={theme.surface1}
              />
            </View>

            <Text style={[styles.label, { color: theme.ink2 }]}>Cycle starts</Text>
            <View style={styles.chips}>
              {CYCLE_PRESETS.map((preset) => {
                const selected = cycleStartDay === preset.day;
                return (
                  <PressableScale
                    key={preset.day}
                    onPress={() => setCycleStartDay(preset.day)}
                    accessibilityRole="button"
                    accessibilityLabel={`Cycle starts on the ${preset.label}`}
                    accessibilityState={{ selected }}
                    style={[
                      styles.chip,
                      {
                        backgroundColor: selected ? theme.accent : theme.surface3,
                        borderColor: selected ? theme.accent : theme.hairline,
                      },
                    ]}
                  >
                    <Text style={[styles.chipText, { color: selected ? theme.accentInk : theme.ink2 }]}>
                      {preset.label}
                    </Text>
                  </PressableScale>
                );
              })}
            </View>
            <Text style={[styles.helperText, { color: theme.ink3 }]}>
              Cycle start presets: the 1st, 11th or 21st.
            </Text>

            {saveError ? (
              <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
                {saveError}
              </Text>
            ) : null}

            <PressableScale
              disabled={!canSave}
              onPress={handleSave}
              accessibilityRole="button"
              accessibilityLabel={row ? 'Save budget' : 'Add budget'}
              accessibilityHint={!canSave ? 'Pick a category and enter a valid amount to save' : undefined}
              accessibilityState={{ disabled: !canSave }}
              style={[styles.saveBtn, { backgroundColor: canSave ? theme.accent : theme.surface3 }]}
            >
              <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink2 }]}>
                {row ? 'Save budget' : 'Add budget'}
              </Text>
            </PressableScale>

            {row ? (
              <PressableScale
                onPress={handleDelete}
                accessibilityRole="button"
                accessibilityLabel={confirmDelete ? `Confirm delete ${row.category} budget` : `Delete ${row.category} budget`}
                accessibilityHint={confirmDelete ? undefined : 'Tap once to arm, tap again to delete'}
                accessibilityState={{ selected: confirmDelete }}
                style={[
                  styles.deleteBtn,
                  {
                    backgroundColor: confirmDelete ? theme.warn : theme.surface3,
                    borderColor: confirmDelete ? theme.warn : theme.hairline,
                  },
                ]}
              >
                <Text style={[styles.deleteText, { color: confirmDelete ? theme.warnInk : theme.warn }]}>
                  {confirmDelete ? 'Tap again to delete' : 'Delete budget'}
                </Text>
              </PressableScale>
            ) : null}
          </ScrollView>
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdropWrap: { flex: 1, justifyContent: 'flex-end' },
  backdrop: { ...StyleSheet.absoluteFill },
  sheet: {
    maxHeight: '90%',
    borderTopLeftRadius: Radius.xl,
    borderTopRightRadius: Radius.xl,
    borderWidth: 1,
    borderBottomWidth: 0,
    paddingHorizontal: Space[5],
    paddingTop: 10,
  },
  grabber: {
    alignSelf: 'center',
    width: 36,
    height: 4,
    borderRadius: 2,
    marginBottom: 14,
  },
  header: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 16,
  },
  closeBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  label: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginBottom: 6,
  },
  input: {
    minHeight: 54,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    fontSize: 16,
    fontFamily: AlloFont.semiBold,
    marginBottom: 14,
  },
  amountInput: {
    fontSize: 22,
    fontFamily: AlloFont.bold,
    fontVariant: ['tabular-nums'],
  },
  hintText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginTop: -8,
    marginBottom: 12,
  },
  helperText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginTop: -8,
    marginBottom: 14,
  },
  noMargin: { marginBottom: 0, marginTop: 0 },
  chips: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginBottom: 18,
  },
  chip: {
    minHeight: 44,
    paddingHorizontal: 12,
    borderRadius: Radius.pill,
    borderWidth: 1,
    justifyContent: 'center',
  },
  chipText: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
  },
  suggestionBtn: {
    alignSelf: 'flex-start',
    minHeight: 36,
    paddingHorizontal: Space[3],
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: 14,
  },
  suggestionText: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
  },
  toggleRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    marginBottom: 18,
  },
  toggleLabel: { marginBottom: 2 },
  flex: { flex: 1 },
  saveBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: Space[2],
  },
  saveText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
  deleteBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: Space[3],
  },
  deleteText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
