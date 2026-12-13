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
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import type { TrackedBill } from '../utils/billSchedule';
import { parseRupeesToPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

const CADENCES: TrackedBill['cadence'][] = ['Weekly', 'Monthly', 'Yearly'];
const DAY_MS = 86_400_000;

interface Props {
  visible: boolean;
  bill: TrackedBill | null;
  onClose: () => void;
}

function rupeesText(amountPaise: number): string {
  const rupees = Math.floor(amountPaise / 100);
  const rem = amountPaise % 100;
  return rem === 0 ? String(rupees) : `${rupees}.${String(rem).padStart(2, '0')}`;
}

/** Local DD-MM-YYYY for a timestamp ('' when not finite). */
function formatDueDate(ms: number): string {
  if (!Number.isFinite(ms)) return '';
  const d = new Date(ms);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(d.getDate())}-${pad(d.getMonth() + 1)}-${d.getFullYear()}`;
}

/** Parse a DD-MM-YYYY field, keeping the seed's time-of-day. Null when the
 * shape is wrong or the calendar date does not exist (e.g. 31-02). */
function parseDueDate(text: string, seedMs: number): number | null {
  const m = /^(\d{1,2})-(\d{1,2})-(\d{4})$/.exec(text.trim());
  if (!m) return null;
  const day = Number(m[1]);
  const month = Number(m[2]);
  const year = Number(m[3]);
  const seed = new Date(seedMs);
  const parsed = new Date(
    year,
    month - 1,
    day,
    seed.getHours(),
    seed.getMinutes(),
    seed.getSeconds(),
    seed.getMilliseconds(),
  );
  if (
    Number.isNaN(parsed.getTime()) ||
    parsed.getFullYear() !== year ||
    parsed.getMonth() !== month - 1 ||
    parsed.getDate() !== day
  ) {
    return null;
  }
  return parsed.getTime();
}

/** First due date for a new bill: one clamped cadence step from creation. */
function firstDueMs(cadence: TrackedBill['cadence'], fromMs: number): number {
  const anchor = new Date(fromMs);
  if (cadence === 'Weekly') return fromMs + 7 * DAY_MS;
  if (cadence === 'Yearly') {
    const year = anchor.getFullYear() + 1;
    const lastDay = new Date(year, anchor.getMonth() + 1, 0).getDate();
    return new Date(
      year,
      anchor.getMonth(),
      Math.min(anchor.getDate(), lastDay),
      anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
    ).getTime();
  }
  const target = new Date(anchor.getFullYear(), anchor.getMonth() + 1, 1);
  const lastDay = new Date(target.getFullYear(), target.getMonth() + 1, 0).getDate();
  return new Date(
    target.getFullYear(),
    target.getMonth(),
    Math.min(anchor.getDate(), lastDay),
    anchor.getHours(), anchor.getMinutes(), anchor.getSeconds(), anchor.getMilliseconds(),
  ).getTime();
}

export function BillEditSheet({ visible, bill, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const addTrackedBill = useKharchaStore((s) => s.addTrackedBill);
  const updateTrackedBill = useKharchaStore((s) => s.updateTrackedBill);
  const deleteTrackedBill = useKharchaStore((s) => s.deleteTrackedBill);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();
  const merchantInputRef = useRef<React.ComponentRef<typeof TextInput>>(null);

  const [merchant, setMerchant] = useState('');
  const [amount, setAmount] = useState('');
  const [cadence, setCadence] = useState<TrackedBill['cadence']>('Monthly');
  const [dueDateText, setDueDateText] = useState('');
  const [dueDateSeedMs, setDueDateSeedMs] = useState(() => Date.now());
  // Session-start timestamp for seeding a new bill's default due date
  // during render (lazy init, same pattern as GoalEditSheet).
  const [sessionNowMs] = useState(() => Date.now());
  const [dueDateTouched, setDueDateTouched] = useState(false);
  const [totalPayments, setTotalPayments] = useState('');
  const [note, setNote] = useState('');
  const [confirmDelete, setConfirmDelete] = useState(false);

  // Seed the form when the sheet opens for a (possibly different) bill.
  const [prevVisible, setPrevVisible] = useState(visible);
  const [prevBillId, setPrevBillId] = useState<string | null>(bill?.id ?? null);
  const billId = bill?.id ?? null;
  if (visible !== prevVisible || (visible && billId !== prevBillId)) {
    setPrevVisible(visible);
    setPrevBillId(billId);
    if (visible) {
      setMerchant(bill?.merchant ?? '');
      setAmount(bill ? rupeesText(bill.amountPaise) : '');
      setCadence(bill?.cadence ?? 'Monthly');
      // First/next due date: default is the computed first due (new) or
      // the stored next due (edit); the field lets the user choose any
      // other date, and that choice is persisted as nextDueMs on save.
      const dueSeed = bill ? bill.nextDueMs : firstDueMs('Monthly', sessionNowMs);
      setDueDateSeedMs(dueSeed);
      setDueDateText(formatDueDate(dueSeed));
      setDueDateTouched(false);
      setTotalPayments(bill?.totalPayments == null ? '' : String(bill.totalPayments));
      setNote(bill?.note ?? '');
      setConfirmDelete(false);
    }
  }

  useEffect(() => {
    if (!visible) return;
    const timer = setTimeout(() => merchantInputRef.current?.focus(), 180);
    return () => clearTimeout(timer);
  }, [visible]);

  const trimmedMerchant = merchant.trim();
  const merchantValid = trimmedMerchant.length >= 1 && trimmedMerchant.length <= 60;
  const parsedPaise = parseRupeesToPaise(amount);
  const amountValid = parsedPaise !== null && parsedPaise > 0;
  const trimmedTotal = totalPayments.trim();
  const parsedTotal = /^\d+$/.test(trimmedTotal) ? Number(trimmedTotal) : null;
  const totalValid =
    trimmedTotal === '' ||
    (parsedTotal !== null && Number.isSafeInteger(parsedTotal) && parsedTotal > 0);
  const parsedDueMs = parseDueDate(dueDateText, dueDateSeedMs);
  const canSave =
    merchantValid && amountValid && totalValid && parsedPaise !== null && parsedDueMs !== null;

  const handleSave = () => {
    if (!canSave) return;
    const total = trimmedTotal === '' ? null : parsedTotal;
    const trimmedNote = note.trim();
    if (bill) {
      updateTrackedBill(bill.id, {
        merchant: trimmedMerchant,
        amountPaise: parsedPaise,
        cadence,
        nextDueMs: parsedDueMs,
        totalPayments: total,
        note: trimmedNote ? trimmedNote : null,
      });
    } else {
      addTrackedBill({
        merchant: trimmedMerchant,
        amountPaise: parsedPaise,
        cadence,
        nextDueMs: parsedDueMs,
        totalPayments: total,
        note: trimmedNote ? trimmedNote : null,
      });
    }
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
    onClose();
  };

  const handleDelete = () => {
    if (!bill) return;
    if (!confirmDelete) {
      setConfirmDelete(true);
      return;
    }
    // Removing a bill never touches past transactions.
    deleteTrackedBill(bill.id);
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
              {bill ? 'Edit bill' : 'New bill'}
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close bill editor"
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
            <Text style={[styles.label, { color: theme.ink2 }]}>Merchant</Text>
            <TextInput
              ref={merchantInputRef}
              value={merchant}
              onChangeText={setMerchant}
              placeholder="e.g. Electricity board"
              placeholderTextColor={theme.ink3}
              maxLength={60}
              returnKeyType="done"
              accessibilityLabel="Merchant"
              style={[
                styles.input,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />
            {trimmedMerchant.length > 60 ? (
              <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
                Keep the merchant under 60 characters
              </Text>
            ) : null}

            <Text style={[styles.label, { color: theme.ink2 }]}>Amount (₹)</Text>
            <TextInput
              value={amount}
              onChangeText={setAmount}
              placeholder="0"
              placeholderTextColor={theme.ink3}
              keyboardType="decimal-pad"
              maxLength={12}
              accessibilityLabel="Bill amount in rupees"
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

            <Text style={[styles.label, { color: theme.ink2 }]}>Repeats</Text>
            <View style={styles.chips}>
              {CADENCES.map((option) => {
                const selected = cadence === option;
                return (
                  <PressableScale
                    key={option}
                    onPress={() => {
                      setCadence(option);
                      // Untouched default follows the cadence for new
                      // bills; an edited/explicit date is never moved.
                      if (!bill && !dueDateTouched) {
                        const seed = firstDueMs(option, Date.now());
                        setDueDateSeedMs(seed);
                        setDueDateText(formatDueDate(seed));
                      }
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={`Repeat ${option.toLowerCase()}`}
                    accessibilityState={{ selected }}
                    containerStyle={styles.cadenceChipWrap}
                    style={[
                      styles.chip,
                      styles.cadenceChip,
                      {
                        backgroundColor: selected ? theme.accent : theme.surface3,
                        borderColor: selected ? theme.accent : theme.hairline,
                      },
                    ]}
                  >
                    <Text
                      numberOfLines={1}
                      style={[styles.chipText, { color: selected ? theme.accentInk : theme.ink2 }]}
                    >
                      {option}
                    </Text>
                  </PressableScale>
                );
              })}
            </View>

            <Text style={[styles.label, { color: theme.ink2 }]}>
              {bill ? 'Next due date' : 'First due date'}
            </Text>
            <TextInput
              value={dueDateText}
              onChangeText={(text) => {
                setDueDateText(text);
                setDueDateTouched(true);
              }}
              placeholder="DD-MM-YYYY"
              placeholderTextColor={theme.ink3}
              maxLength={10}
              keyboardType="number-pad"
              accessibilityLabel={bill ? 'Next due date, day month year' : 'First due date, day month year'}
              style={[
                styles.input,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />
            {parsedDueMs === null ? (
              <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
                Enter the due date as DD-MM-YYYY
              </Text>
            ) : null}

            <Text style={[styles.label, { color: theme.ink2 }]}>Total payments (optional)</Text>
            <TextInput
              value={totalPayments}
              onChangeText={setTotalPayments}
              placeholder="Leave blank for open-ended"
              placeholderTextColor={theme.ink3}
              keyboardType="number-pad"
              maxLength={6}
              accessibilityLabel="Total payments, blank for open-ended"
              style={[
                styles.input,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />
            {!totalValid ? (
              <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
                Enter a whole number above zero, or leave blank
              </Text>
            ) : null}

            <Text style={[styles.label, { color: theme.ink2 }]}>Note (optional)</Text>
            <TextInput
              value={note}
              onChangeText={setNote}
              placeholder="Anything to remember"
              placeholderTextColor={theme.ink3}
              maxLength={200}
              returnKeyType="done"
              onSubmitEditing={handleSave}
              accessibilityLabel="Bill note"
              style={[
                styles.input,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />

            <PressableScale
              disabled={!canSave}
              onPress={handleSave}
              accessibilityRole="button"
              accessibilityLabel={bill ? 'Save bill' : 'Add bill'}
              accessibilityHint={!canSave ? 'Enter a merchant and a valid amount to save' : undefined}
              accessibilityState={{ disabled: !canSave }}
              style={[styles.saveBtn, { backgroundColor: canSave ? theme.accent : theme.surface3 }]}
            >
              <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink2 }]}>
                {bill ? 'Save bill' : 'Add bill'}
              </Text>
            </PressableScale>

            {bill ? (
              <>
                <Text style={[styles.deleteCopy, { color: theme.ink3 }]}>
                  Remove this bill? Its due dates and home pill amounts will update. Past transactions are not affected.
                </Text>
                <PressableScale
                  onPress={handleDelete}
                  accessibilityRole="button"
                  accessibilityLabel={confirmDelete ? `Confirm delete ${bill.merchant} bill` : `Delete ${bill.merchant} bill`}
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
                    {confirmDelete ? 'Tap again to delete' : 'Delete bill'}
                  </Text>
                </PressableScale>
              </>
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
  chips: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginBottom: 18,
  },
  cadenceChipWrap: {
    flexGrow: 1,
    flexBasis: 0,
  },
  cadenceChip: {
    alignItems: 'center',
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
  deleteCopy: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    lineHeight: 17,
    marginTop: Space[3],
    marginBottom: Space[2],
  },
  deleteBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  deleteText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
