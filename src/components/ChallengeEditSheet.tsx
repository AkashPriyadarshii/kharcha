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
import { useKharchaStore, type Challenge } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { parseRupeesToPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

const DAY_MS = 86_400_000;

const DURATION_PRESETS = [
  { label: '7 days', days: 7 },
  { label: '30 days', days: 30 },
  { label: '90 days', days: 90 },
] as const;

type DurationDays = 7 | 30 | 90;

const GRACE_OPTIONS = [0, 1, 2, 3] as const;

interface Props {
  visible: boolean;
  challenge: Challenge | null;
  onClose: () => void;
}

function rupeesText(amountPaise: number): string {
  const rupees = Math.floor(amountPaise / 100);
  const rem = amountPaise % 100;
  return rem === 0 ? String(rupees) : `${rupees}.${String(rem).padStart(2, '0')}`;
}

function startOfDayMs(ms: number): number {
  const d = new Date(ms);
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}

/** Inclusive end boundary: local midnight `days` calendar dates after the
 * start date, minus 1ms. Calendar arithmetic (not fixed 24h steps) keeps
 * the boundary on the last millisecond of the final local date across
 * DST transitions. */
function endBoundaryMs(startMs: number, days: number): number {
  const d = new Date(startMs);
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() + days).getTime() - 1;
}

/**
 * Chips are presets, so an existing window that is not exactly a preset
 * snaps to the nearest preset when the sheet opens (a new challenge
 * seeds 30 days below) — but the snap is display-only: saving an edit
 * preserves the stored window unless the user explicitly picks a
 * duration chip. Window length is inclusive: a preset window saved as
 * [startOfDay, endBoundaryMs(startOfDay, days)] measures `days` here.
 */
function nearestDurationDays(challenge: Challenge | null): DurationDays {
  if (!challenge) return 30;
  const windowDays = Math.round((challenge.endMs - challenge.startMs) / DAY_MS) + 1;
  let best: DurationDays = 7;
  let bestDiff = Number.POSITIVE_INFINITY;
  for (const preset of DURATION_PRESETS) {
    const diff = Math.abs(preset.days - windowDays);
    if (diff < bestDiff) {
      bestDiff = diff;
      best = preset.days;
    }
  }
  return best;
}

export function ChallengeEditSheet({ visible, challenge, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const addChallenge = useKharchaStore((s) => s.addChallenge);
  const updateChallenge = useKharchaStore((s) => s.updateChallenge);
  const deleteChallenge = useKharchaStore((s) => s.deleteChallenge);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();
  const nameInputRef = useRef<React.ComponentRef<typeof TextInput>>(null);

  const [name, setName] = useState('');
  const [amount, setAmount] = useState('');
  const [graceDays, setGraceDays] = useState<number>(0);
  const [durationDays, setDurationDays] = useState<DurationDays>(30);
  const [durationTouched, setDurationTouched] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);

  // Seed the form when the sheet opens for a (possibly different) challenge.
  const [prevVisible, setPrevVisible] = useState(visible);
  const [prevChallengeId, setPrevChallengeId] = useState<string | null>(challenge?.id ?? null);
  const challengeId = challenge?.id ?? null;
  if (visible !== prevVisible || (visible && challengeId !== prevChallengeId)) {
    setPrevVisible(visible);
    setPrevChallengeId(challengeId);
    if (visible) {
      setName(challenge?.name ?? '');
      setAmount(challenge ? rupeesText(challenge.dailyLimitPaise) : '');
      // Grace is seeded as stored (it may exceed the chip range when
      // restored from a backup); tapping a chip replaces it.
      setGraceDays(challenge?.graceDaysAllowed ?? 0);
      setDurationDays(nearestDurationDays(challenge));
      setDurationTouched(false);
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
  const graceValid = Number.isSafeInteger(graceDays) && graceDays >= 0 && graceDays <= 30;
  const canSave = nameValid && amountValid && graceValid && parsedPaise !== null;

  const handleSave = () => {
    if (!canSave) return;
    if (challenge) {
      // Renaming/editing other fields preserves the existing window:
      // startMs/endMs are only replaced when the user explicitly picks
      // a duration chip, in which case the original start is kept and
      // the end moves to the new length (calendar arithmetic).
      updateChallenge(challenge.id, {
        name: trimmedName,
        dailyLimitPaise: parsedPaise,
        graceDaysAllowed: graceDays,
        ...(durationTouched
          ? { startMs: challenge.startMs, endMs: endBoundaryMs(challenge.startMs, durationDays) }
          : {}),
      });
    } else {
      const startMs = startOfDayMs(Date.now());
      const endMs = endBoundaryMs(startMs, durationDays);
      const id = addChallenge({
        name: trimmedName,
        dailyLimitPaise: parsedPaise,
        graceDaysAllowed: graceDays,
        startMs,
        endMs,
      });
      if (!id) return;
    }
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
    onClose();
  };

  const handleDelete = () => {
    if (!challenge) return;
    if (!confirmDelete) {
      setConfirmDelete(true);
      return;
    }
    deleteChallenge(challenge.id);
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
              {challenge ? 'Edit challenge' : 'New challenge'}
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close challenge editor"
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
            <Text style={[styles.label, { color: theme.ink2 }]}>Challenge name</Text>
            <TextInput
              ref={nameInputRef}
              value={name}
              onChangeText={setName}
              placeholder="e.g. Low-spend month"
              placeholderTextColor={theme.ink3}
              maxLength={60}
              returnKeyType="done"
              accessibilityLabel="Challenge name"
              style={[
                styles.input,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />
            {trimmedName.length > 60 ? (
              <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
                Keep the challenge name under 60 characters
              </Text>
            ) : null}

            <Text style={[styles.label, { color: theme.ink2 }]}>Daily limit (₹)</Text>
            <TextInput
              value={amount}
              onChangeText={setAmount}
              placeholder="0"
              placeholderTextColor={theme.ink3}
              keyboardType="decimal-pad"
              maxLength={12}
              accessibilityLabel="Daily limit in rupees"
              style={[
                styles.input,
                styles.amountInput,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />
            {amount.trim().length > 0 && !amountValid ? (
              <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
                Enter a valid daily limit above zero
              </Text>
            ) : null}

            <Text style={[styles.label, { color: theme.ink2 }]}>Grace days</Text>
            <View style={styles.chips}>
              {GRACE_OPTIONS.map((option) => {
                const selected = graceDays === option;
                return (
                  <PressableScale
                    key={option}
                    onPress={() => setGraceDays(option)}
                    accessibilityRole="button"
                    accessibilityLabel={`Grace days ${option}`}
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
                      {option === 0 ? 'None' : `${option} day${option > 1 ? 's' : ''}`}
                    </Text>
                  </PressableScale>
                );
              })}
            </View>
            <Text style={[styles.helperText, { color: theme.ink3 }]}>
              A day over the limit uses grace first instead of failing the challenge.
            </Text>

            <Text style={[styles.label, { color: theme.ink2 }]}>Duration</Text>
            <View style={styles.chips}>
              {DURATION_PRESETS.map((preset) => {
                const selected = durationDays === preset.days;
                return (
                  <PressableScale
                    key={preset.label}
                    onPress={() => {
                      setDurationDays(preset.days);
                      setDurationTouched(true);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={`Duration ${preset.label}`}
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
              {challenge && !durationTouched
                ? 'Your current window stays unchanged unless you pick a new duration. A day only counts clean once it has fully passed.'
                : challenge
                  ? 'The new duration applies from the original start date. A day only counts clean once it has fully passed.'
                  : 'Starts today. A day only counts clean once it has fully passed.'}
            </Text>

            <PressableScale
              disabled={!canSave}
              onPress={handleSave}
              accessibilityRole="button"
              accessibilityLabel={challenge ? 'Save challenge' : 'Add challenge'}
              accessibilityHint={!canSave ? 'Enter a name and a valid daily limit to save' : undefined}
              accessibilityState={{ disabled: !canSave }}
              style={[styles.saveBtn, { backgroundColor: canSave ? theme.accent : theme.surface3 }]}
            >
              <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink2 }]}>
                {challenge ? 'Save challenge' : 'Add challenge'}
              </Text>
            </PressableScale>

            {challenge ? (
              <PressableScale
                onPress={handleDelete}
                accessibilityRole="button"
                accessibilityLabel={confirmDelete ? `Confirm delete ${challenge.name} challenge` : `Delete ${challenge.name} challenge`}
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
                  {confirmDelete ? 'Tap again to delete' : 'Delete challenge'}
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
