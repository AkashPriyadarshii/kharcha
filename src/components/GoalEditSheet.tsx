import React, { useEffect, useRef, useState } from 'react';
import {
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore, type Goal } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { parseRupeesToPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

const DATE_PRESETS = [
  { label: 'No date', months: null },
  { label: '+3 months', months: 3 },
  { label: '+6 months', months: 6 },
  { label: '+12 months', months: 12 },
] as const;

type DatePresetMonths = 3 | 6 | 12;

interface Props {
  visible: boolean;
  goal: Goal | null;
  onClose: () => void;
}

function rupeesText(amountPaise: number): string {
  const rupees = Math.floor(amountPaise / 100);
  const rem = amountPaise % 100;
  return rem === 0 ? String(rupees) : `${rupees}.${String(rem).padStart(2, '0')}`;
}

/** Calendar month addition with the day clamped to the target month. */
function addMonthsClamped(fromMs: number, months: number): number {
  const anchor = new Date(fromMs);
  const target = new Date(anchor.getFullYear(), anchor.getMonth() + months, 1);
  const lastDay = new Date(target.getFullYear(), target.getMonth() + 1, 0).getDate();
  return new Date(
    target.getFullYear(),
    target.getMonth(),
    Math.min(anchor.getDate(), lastDay),
    anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
  ).getTime();
}

/**
 * Chips are presets counted from today, used only to pre-select a chip.
 * Saving without touching the date control preserves the stored
 * targetDateMs exactly (see dateChanged in handleSave); the nearest-preset
 * snap only seeds the chip highlight.
 */
function nearestPresetMonths(goal: Goal | null, nowMs: number): DatePresetMonths | null {
  if (!goal || goal.targetDateMs === null) return null;
  let best: DatePresetMonths = 3;
  let bestDiff = Number.POSITIVE_INFINITY;
  for (const months of [3, 6, 12] as const) {
    const diff = Math.abs(addMonthsClamped(nowMs, months) - goal.targetDateMs);
    if (diff < bestDiff) {
      bestDiff = diff;
      best = months;
    }
  }
  return best;
}

export function GoalEditSheet({ visible, goal, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const addGoal = useKharchaStore((s) => s.addGoal);
  const updateGoal = useKharchaStore((s) => s.updateGoal);
  const deleteGoal = useKharchaStore((s) => s.deleteGoal);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();
  const nameInputRef = useRef<React.ComponentRef<typeof TextInput>>(null);

  // Session-start timestamp for the nearest-preset snap: Date.now() is
  // impure during render, and the mount-time initializer is the purity-safe
  // pattern already used for this screen's nowMs. The snap tolerance is
  // ~45 days, so within-session drift cannot pick a wrong preset except
  // for a date already within minutes of a boundary.
  const [sessionNowMs] = useState(() => Date.now());
  const [name, setName] = useState('');
  const [amount, setAmount] = useState('');
  const [presetMonths, setPresetMonths] = useState<DatePresetMonths | null>(null);
  const [dateChanged, setDateChanged] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);

  // Seed the form when the sheet opens for a (possibly different) goal.
  const [prevVisible, setPrevVisible] = useState(visible);
  const [prevGoalId, setPrevGoalId] = useState<string | null>(goal?.id ?? null);
  const goalId = goal?.id ?? null;
  if (visible !== prevVisible || (visible && goalId !== prevGoalId)) {
    setPrevVisible(visible);
    setPrevGoalId(goalId);
    if (visible) {
      setName(goal?.name ?? '');
      setAmount(goal ? rupeesText(goal.targetPaise) : '');
      setPresetMonths(nearestPresetMonths(goal, sessionNowMs));
      setDateChanged(false);
      setConfirmDelete(false);
    }
  }

  useEffect(() => {
    if (!visible) return;
    const timer = setTimeout(() => nameInputRef.current?.focus(), 180);
    return () => clearTimeout(timer);
  }, [visible]);

  const trimmedName = name.trim();
  const nameValid = trimmedName.length >= 1 && trimmedName.length <= 60;
  const parsedPaise = parseRupeesToPaise(amount);
  const amountValid = parsedPaise !== null && parsedPaise > 0;
  const canSave = nameValid && amountValid && parsedPaise !== null;

  const handleSave = () => {
    if (!canSave) return;
    // Untouched date control on an existing goal keeps its stored date;
    // otherwise derive from the selected preset counted from today.
    const targetDateMs =
      goal && !dateChanged
        ? goal.targetDateMs
        : presetMonths === null
          ? null
          : addMonthsClamped(Date.now(), presetMonths);
    if (goal) {
      updateGoal(goal.id, {
        name: trimmedName,
        targetPaise: parsedPaise,
        targetDateMs,
      });
    } else {
      const id = addGoal({ name: trimmedName, targetPaise: parsedPaise, targetDateMs });
      if (!id) return;
    }
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
    onClose();
  };

  const handleDelete = () => {
    if (!goal) return;
    if (!confirmDelete) {
      setConfirmDelete(true);
      return;
    }
    // Deleting a goal never touches its linked transactions.
    deleteGoal(goal.id);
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
              {goal ? 'Edit goal' : 'New goal'}
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close goal editor"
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
            <Text style={[styles.label, { color: theme.ink2 }]}>Goal name</Text>
            <TextInput
              ref={nameInputRef}
              value={name}
              onChangeText={setName}
              placeholder="e.g. Emergency fund"
              placeholderTextColor={theme.ink3}
              maxLength={60}
              returnKeyType="done"
              accessibilityLabel="Goal name"
              style={[
                styles.input,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />
            {trimmedName.length > 60 ? (
              <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
                Keep the goal name under 60 characters
              </Text>
            ) : null}

            <Text style={[styles.label, { color: theme.ink2 }]}>Target (₹)</Text>
            <TextInput
              value={amount}
              onChangeText={setAmount}
              placeholder="0"
              placeholderTextColor={theme.ink3}
              keyboardType="decimal-pad"
              maxLength={12}
              accessibilityLabel="Goal target in rupees"
              style={[
                styles.input,
                styles.amountInput,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />
            {amount.trim().length > 0 && !amountValid ? (
              <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
                Enter a valid target above zero
              </Text>
            ) : null}

            <Text style={[styles.label, { color: theme.ink2 }]}>Target date</Text>
            <View style={styles.chips}>
              {DATE_PRESETS.map((preset) => {
                const selected = presetMonths === preset.months;
                return (
                  <PressableScale
                    key={preset.label}
                    onPress={() => {
                      setPresetMonths(preset.months);
                      setDateChanged(true);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={`Target date ${preset.label}`}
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
              Presets count from today. Progress is worked out from linked transactions, never typed in.
            </Text>

            <PressableScale
              disabled={!canSave}
              onPress={handleSave}
              accessibilityRole="button"
              accessibilityLabel={goal ? 'Save goal' : 'Add goal'}
              accessibilityHint={!canSave ? 'Enter a name and a valid target to save' : undefined}
              accessibilityState={{ disabled: !canSave }}
              style={[styles.saveBtn, { backgroundColor: canSave ? theme.accent : theme.surface3 }]}
            >
              <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink2 }]}>
                {goal ? 'Save goal' : 'Add goal'}
              </Text>
            </PressableScale>

            {goal ? (
              <PressableScale
                onPress={handleDelete}
                accessibilityRole="button"
                accessibilityLabel={confirmDelete ? `Confirm delete ${goal.name} goal` : `Delete ${goal.name} goal`}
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
                  {confirmDelete ? 'Tap again to delete' : 'Delete goal'}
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
    borderTopWidth: 1,
    borderLeftWidth: 1,
    borderRightWidth: 1,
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
