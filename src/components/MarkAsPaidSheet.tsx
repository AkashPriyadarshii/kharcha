import React, { useMemo, useState } from 'react';
import { Modal, Platform, Pressable, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import type { TrackedBill } from '../utils/billSchedule';
import {
  buildMarkPaidSummary,
  type MarkPaidSummary,
  type MinimalTx,
  type PaidDateKind,
} from '../utils/markPaidSummary';
import { formatDateDefault } from '../utils/dateFormat';
import { formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  bill: TrackedBill | null;
  txs: MinimalTx[];
  nowMs?: number;
  onClose: () => void;
  onConfirmPaid: (paidMs: number) => void;
  onSkip: () => void;
}

const DATE_LABELS: Record<PaidDateKind, string> = {
  today: 'Today',
  yesterday: 'Yesterday',
  due: 'Due date',
};

/**
 * The one honest moment of bill truth before a payment is recorded: it shows
 * the claim matcher verdict and the chosen paid date, then hands the choice
 * back to the caller. This sheet never creates a transaction itself, so
 * when no charge matches, confirming is blocked: the expense must be
 * entered first, otherwise advancing the bill would leave its payment
 * absent from the ledger (and inflate safe-to-spend by the bill amount).
 */
export function MarkAsPaidSheet({ visible, bill, txs, nowMs, onClose, onConfirmPaid, onSkip }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  const [fallbackNowMs] = useState(() => Date.now());
  const effectiveNowMs = nowMs ?? fallbackNowMs;
  const summary = useMemo<MarkPaidSummary | null>(
    () => (bill ? buildMarkPaidSummary({ bill, txs, nowMs: effectiveNowMs }) : null),
    [bill, txs, effectiveNowMs],
  );

  // Manual fallback: the automatic matcher only searches occurrences
  // within ±5 days of now, so a bill opened late (due Jan 10, opened
  // Jan 20) finds no claim even when the exact due-date expense exists.
  // Re-run the same matcher anchored on the selected occurrence
  // (summary.dueMs) over already-recorded expenses, so that charge can
  // be confirmed explicitly. Still blocked when nothing is recorded.
  const manualClaim = useMemo<MarkPaidSummary['claim']>(() => {
    if (!bill || !summary || summary.claim || !(summary.dueMs > 0)) return null;
    const recorded = txs.filter(
      (t) => Number.isFinite(t.timestampMs) && t.timestampMs <= effectiveNowMs,
    );
    return buildMarkPaidSummary({ bill, txs: recorded, nowMs: summary.dueMs }).claim;
  }, [bill, summary, txs, effectiveNowMs]);
  const effectiveClaim = summary?.claim ?? manualClaim;

  const [selectedMs, setSelectedMs] = useState<number | null>(null);

  // Seed the paid date when the sheet opens for a (possibly different) bill.
  const [prevVisible, setPrevVisible] = useState(visible);
  const [prevBillId, setPrevBillId] = useState<string | null>(bill?.id ?? null);
  const billId = bill?.id ?? null;
  if (visible !== prevVisible || (visible && billId !== prevBillId)) {
    setPrevVisible(visible);
    setPrevBillId(billId);
    if (visible) {
      const today = summary?.paidDateOptions.find((o) => o.kind === 'today')?.ms;
      setSelectedMs(today ?? summary?.paidDateOptions[0]?.ms ?? null);
    }
  }

  const money = (paise: number) => (stealth ? '•••••' : formatPaise(paise));

  const buzz = () => {
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
  };

  const handleConfirm = () => {
    if (!bill || selectedMs === null || !effectiveClaim) return;
    buzz();
    onConfirmPaid(selectedMs);
  };

  const handleSkip = () => {
    if (!bill) return;
    buzz();
    onSkip();
  };

  if (!bill || !summary) return null;

  const dueDateText = formatDateDefault(summary.dueMs, dateFormat);
  const dueLine =
    summary.dueLabelKind === 'overdue'
      ? `Overdue · due ${dueDateText}`
      : summary.dueLabelKind === 'today'
        ? 'Due today'
        : summary.dueLabelKind === 'soon'
          ? `Due soon · ${dueDateText}`
          : `Due ${dueDateText}`;
  // Never advance a bill without a matching expense: the ledger entry is what
  // keeps safe-to-spend honest. When no charge matches, the primary is blocked.
  const canConfirm = selectedMs !== null && effectiveClaim !== null;
  const claimLine = !effectiveClaim
    ? 'No matching charge found — confirm if you already paid this bill'
    : effectiveClaim.kind === 'exact'
      ? 'Matching charge found'
      : `Charge differs: expected ${money(effectiveClaim.expectedPaise ?? bill.amountPaise)}, found ${money(effectiveClaim.amountPaise)}`;

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType="slide"
      onRequestClose={onClose}
    >
      <View style={styles.backdropWrap}>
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
              Mark paid
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close mark paid sheet"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>

          <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
            {bill.merchant}
          </Text>
          <Text
            accessibilityLabel={stealth ? 'Amount hidden' : undefined}
            style={[styles.amount, { color: theme.ink }]}
          >
            {money(bill.amountPaise)}
          </Text>
          <Text
            style={[
              styles.subLine,
              { color: summary.dueLabelKind === 'overdue' ? theme.warn : theme.ink2 },
            ]}
          >
            {dueLine} · {bill.cadence}
          </Text>

          <View accessibilityLiveRegion="polite">
            <Text
              style={[
                styles.claimLine,
                { color: effectiveClaim ? theme.ink : theme.ink2 },
              ]}
            >
              {claimLine}
            </Text>
            {summary.completesBill ? (
              <Text style={[styles.claimLine, { color: theme.warn }]}>
                This payment completes the bill.
              </Text>
            ) : null}
          </View>

          <Text style={[styles.label, { color: theme.ink2 }]}>Paid date</Text>
          <View style={styles.chips}>
            {summary.paidDateOptions.map((option) => {
              const selected = selectedMs === option.ms;
              return (
                <PressableScale
                  key={`${option.kind}-${option.ms}`}
                  onPress={() => setSelectedMs(option.ms)}
                  accessibilityRole="button"
                  accessibilityLabel={`Paid ${DATE_LABELS[option.kind].toLowerCase()}`}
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
                    {DATE_LABELS[option.kind]}
                  </Text>
                </PressableScale>
              );
            })}
          </View>

          <PressableScale
            disabled={!canConfirm}
            onPress={handleConfirm}
            accessibilityRole="button"
            accessibilityLabel={`Mark ${bill.merchant} paid`}
            accessibilityHint={
              !effectiveClaim ? 'Add the matching expense first, then mark paid' : undefined
            }
            accessibilityState={{ disabled: !canConfirm }}
            style={[styles.primaryBtn, { backgroundColor: !canConfirm ? theme.surface3 : theme.accent }]}
          >
            <Text style={[styles.btnText, { color: !canConfirm ? theme.ink2 : theme.accentInk }]}>
              {effectiveClaim ? 'Mark paid' : 'Add expense first'}
            </Text>
          </PressableScale>
          <View style={styles.secondaryRow}>
            <PressableScale
              onPress={handleSkip}
              accessibilityRole="button"
              accessibilityLabel={`Skip this ${bill.merchant} occurrence`}
              style={[styles.secondaryBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline }]}
            >
              <Text style={[styles.btnText, { color: theme.ink2 }]}>Skip this occurrence</Text>
            </PressableScale>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Cancel"
              style={[styles.secondaryBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline }]}
            >
              <Text style={[styles.btnText, { color: theme.ink2 }]}>Cancel</Text>
            </PressableScale>
          </View>
        </View>
      </View>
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
  amount: {
    fontSize: 22,
    fontFamily: AlloFont.bold,
    fontVariant: ['tabular-nums'],
    marginTop: Space[2],
  },
  subLine: {
    fontSize: 13,
    fontFamily: AlloFont.medium,
    marginTop: 4,
  },
  claimLine: {
    fontSize: 14,
    fontFamily: AlloFont.medium,
    marginTop: Space[3],
  },
  label: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginTop: Space[4],
    marginBottom: 6,
  },
  chips: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginBottom: Space[4],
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
  primaryBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  secondaryRow: {
    flexDirection: 'row',
    gap: Space[2],
    marginTop: Space[2],
  },
  secondaryBtn: {
    flex: 1,
    minHeight: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: Space[3],
  },
  btnText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
