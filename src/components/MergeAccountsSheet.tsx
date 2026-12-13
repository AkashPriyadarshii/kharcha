import React, { useState } from 'react';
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
import { useKharchaStore, type AccountRow } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { accountKeyFor } from '../utils/accountKey';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  accounts: AccountRow[];
  onClose: () => void;
  onMerged: () => void;
}

/** Mirror of the accounts-list display identity: prettified bank, else a type fallback, never a raw key. */
function accountLabel(row: AccountRow): string {
  const bank = row.bankName.trim();
  const base = bank
    ? bank
        .split(/\s+/)
        .filter(Boolean)
        .map((word) => word.charAt(0).toUpperCase() + word.slice(1))
        .join(' ')
    : row.type === 'card'
      ? 'Card'
      : 'Account';
  const mask = row.accountMask.trim();
  return mask ? `${base} ••${mask}` : base;
}

/**
 * Guided merge (Batch 5, F4-UI): pick a source account, pick an existing
 * target account, then confirm against a freshly computed plan. The
 * target can only be an existing row in this slice — creating a new
 * target account during a merge is deferred. The confirm button never
 * fires on a stale plan: the plan is recomputed on open, on every
 * source/target/transactions change, and once more immediately before
 * the async merge call.
 */
export function MergeAccountsSheet({ visible, accounts, onClose, onMerged }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const planMergeAccounts = useKharchaStore((s) => s.planMergeAccounts);
  const mergeAccounts = useKharchaStore((s) => s.mergeAccounts);
  const retryPendingMergeSettings = useKharchaStore((s) => s.retryPendingMergeSettings);
  // Subscribed so this sheet re-renders (and re-plans below) when
  // transactions change underneath it (e.g. a background sync) — the
  // plan then reflects current rows instead of the rows seen when a
  // target was tapped.
  useKharchaStore((s) => s.transactions);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  const [sourceKey, setSourceKey] = useState<string | null>(null);
  const [targetKey, setTargetKey] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [busy, setBusy] = useState(false);
  const [mergeFailed, setMergeFailed] = useState(false);
  const [errorText, setErrorText] = useState<string | null>(null);

  // Reset the guided flow every time the sheet opens (GoalEditSheet pattern).
  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setSourceKey(null);
      setTargetKey(null);
      setQuery('');
      setBusy(false);
      setMergeFailed(false);
      setErrorText(null);
    }
  }

  const sourceRow = sourceKey ? (accounts.find((row) => row.key === sourceKey) ?? null) : null;
  const targetRow = targetKey ? (accounts.find((row) => row.key === targetKey) ?? null) : null;
  const targetCanonicalKey = targetRow
    ? accountKeyFor({ bank: targetRow.bankName, mask: targetRow.accountMask })
    : null;

  // Computed fresh on every render (re-renders are driven by the
  // transactions subscription above), so the displayed count can never
  // lag the store while the sheet is open.
  const plan =
    sourceRow && targetRow
      ? planMergeAccounts(sourceRow.key, {
          bankName: targetRow.bankName,
          accountMask: targetRow.accountMask,
        })
      : null;

  const canMerge =
    busy === false &&
    sourceRow !== null &&
    targetRow !== null &&
    plan !== null &&
    plan.affectedCount > 0 &&
    targetCanonicalKey !== null &&
    plan.targetKey === targetCanonicalKey;

  const reasonText = (() => {
    if (!sourceRow) return 'Pick the account to merge from.';
    if (!targetRow) return 'Pick the account to merge into.';
    if (!plan || plan.targetKey !== targetCanonicalKey) return 'These accounts cannot be merged.';
    if (plan.affectedCount === 0) return 'No transactions on the source account to move.';
    return null;
  })();

  const trimmedQuery = query.trim().toLowerCase();
  const filteredAccounts = trimmedQuery
    ? accounts.filter((row) =>
        `${accountLabel(row)} ${row.key}`.toLowerCase().includes(trimmedQuery),
      )
    : accounts;

  const fireHaptic = (kind: 'select' | 'success' | 'error') => {
    if (!hapticsEnabled || Platform.OS === 'web') return;
    if (kind === 'select') {
      void Haptics.selectionAsync().catch(() => {});
    } else if (kind === 'success') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    } else {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error).catch(() => {});
    }
  };

  const handleClose = () => {
    if (!busy) onClose();
  };

  const pickSource = (row: AccountRow) => {
    if (busy) return;
    fireHaptic('select');
    setErrorText(null);
    setSourceKey(row.key);
    // The target list excludes the source, so promoting the current
    // target to source invalidates it.
    if (targetKey === row.key) setTargetKey(null);
  };

  const pickTarget = (row: AccountRow) => {
    if (busy) return;
    fireHaptic('select');
    setErrorText(null);
    setTargetKey(row.key);
  };

  const handleMerge = async () => {
    if (busy || !sourceRow || !targetRow) return;
    const to = { bankName: targetRow.bankName, accountMask: targetRow.accountMask };
    // Final freshness gate: re-plan immediately before any write so a
    // merge can never fire against the count the user just read if the
    // underlying transactions moved since that render.
    const freshPlan = planMergeAccounts(sourceRow.key, to);
    if (
      !freshPlan ||
      freshPlan.affectedCount === 0 ||
      freshPlan.targetKey !== targetCanonicalKey
    ) {
      setErrorText('The merge plan changed. Review the accounts and try again.');
      return;
    }
    setBusy(true);
    setMergeFailed(false);
    setErrorText(null);
    try {
      const result = await mergeAccounts(sourceRow.key, to);
      if (result.changedCount === 0) {
        setErrorText('No transactions were moved. Review the accounts and try again.');
        return;
      }
      fireHaptic('success');
      onMerged();
      onClose();
    } catch (err) {
      fireHaptic('error');
      setMergeFailed(true);
      setErrorText(
        err instanceof Error && err.message ? `Merge failed: ${err.message}` : 'Merge failed. Try again.',
      );
    } finally {
      setBusy(false);
    }
  };

  const handleRetryPendingSettings = async () => {
    if (busy) return;
    setBusy(true);
    setErrorText(null);
    try {
      const saved = await retryPendingMergeSettings();
      if (!saved) throw new Error('No pending merge settings were found.');
      fireHaptic('success');
      onMerged();
      onClose();
    } catch (err) {
      fireHaptic('error');
      setErrorText(
        err instanceof Error && err.message
          ? `Could not save merge settings: ${err.message}`
          : 'Could not save merge settings. Try again.',
      );
    } finally {
      setBusy(false);
    }
  };

  const renderRow = (row: AccountRow, selected: boolean, onPick: (row: AccountRow) => void) => (
    <PressableScale
      key={row.key}
      disabled={busy}
      onPress={() => onPick(row)}
      accessibilityRole="radio"
      accessibilityLabel={accountLabel(row)}
      accessibilityState={{ checked: selected, disabled: busy }}
      hitSlop={0}
      style={[
        styles.pickerRow,
        {
          backgroundColor: selected ? theme.accentTint : theme.surface1,
          borderColor: selected ? theme.accentBorder : theme.hairline,
        },
      ]}
    >
      <View
        style={[
          styles.radio,
          { borderColor: selected ? theme.accent : theme.hairlineStrong },
        ]}
      >
        {selected ? <View style={[styles.radioDot, { backgroundColor: theme.accent }]} /> : null}
      </View>
      <Text numberOfLines={1} style={[Type.rowTitle, styles.flex, { color: theme.ink }]}>
        {accountLabel(row)}
      </Text>
    </PressableScale>
  );

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType="slide"
      onRequestClose={handleClose}
    >
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : 'height'}
        style={styles.backdropWrap}
      >
        <Pressable
          style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
          onPress={handleClose}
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
              Merge accounts
            </Text>
            <PressableScale
              disabled={busy}
              onPress={handleClose}
              accessibilityRole="button"
              accessibilityLabel="Close merge"
              accessibilityState={{ disabled: busy }}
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
            <TextInput
              value={query}
              onChangeText={setQuery}
              placeholder="Search accounts"
              placeholderTextColor={theme.ink3}
              returnKeyType="search"
              accessibilityLabel="Search accounts"
              style={[
                styles.input,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />

            <Text style={[styles.label, { color: theme.ink2 }]}>Merge from</Text>
            {filteredAccounts.length === 0 ? (
              <Text style={[styles.helperText, { color: theme.ink3 }]}>
                No accounts match your search.
              </Text>
            ) : (
              filteredAccounts.map((row) => renderRow(row, row.key === sourceKey, pickSource))
            )}

            <Text style={[styles.label, styles.labelSpaced, { color: theme.ink2 }]}>Merge into</Text>
            <Text style={[styles.helperText, { color: theme.ink3 }]}>
              The target must be an existing account. Creating a new target account during a merge
              is not available yet.
            </Text>
            {filteredAccounts.filter((row) => row.key !== sourceKey).length === 0 ? (
              <Text style={[styles.helperText, { color: theme.ink3 }]}>
                {sourceRow ? 'No other account to merge into.' : 'Pick a source account first.'}
              </Text>
            ) : (
              filteredAccounts
                .filter((row) => row.key !== sourceKey)
                .map((row) => renderRow(row, row.key === targetKey, pickTarget))
            )}

            {sourceRow && targetRow && plan && plan.affectedCount > 0 ? (
              <Text accessibilityLiveRegion="polite" style={[styles.summaryText, { color: theme.ink }]}>
                {plan.affectedCount} transaction{plan.affectedCount === 1 ? '' : 's'} from{' '}
                {accountLabel(sourceRow)} will move to {accountLabel(targetRow)}. Undo available
                this session only.
              </Text>
            ) : reasonText ? (
              <Text accessibilityLiveRegion="polite" style={[styles.summaryText, { color: theme.ink2 }]}>
                {reasonText}
              </Text>
            ) : null}

            {errorText ? (
              <Text accessibilityLiveRegion="polite" style={[styles.errorText, { color: theme.warn }]}>
                {errorText}
              </Text>
            ) : null}

            <PressableScale
              disabled={!canMerge}
              onPress={() => void handleMerge()}
              accessibilityRole="button"
              accessibilityLabel="Merge accounts"
              accessibilityHint={canMerge ? undefined : 'Pick a source and a target with transactions to move'}
              accessibilityState={{ disabled: !canMerge }}
              style={[styles.mergeBtn, { backgroundColor: canMerge ? theme.accent : theme.surface3 }]}
            >
              <Text style={[styles.mergeText, { color: canMerge ? theme.accentInk : theme.ink2 }]}>
                {busy ? 'Merging…' : 'Merge accounts'}
              </Text>
            </PressableScale>

            {mergeFailed ? (
              <PressableScale
                disabled={busy}
                onPress={() => void handleRetryPendingSettings()}
                accessibilityRole="button"
                accessibilityLabel="Retry saving merge"
                accessibilityState={{ disabled: busy }}
                style={[styles.mergeBtn, { marginTop: 8, backgroundColor: theme.surface3 }]}
              >
                <Text style={[styles.mergeText, { color: theme.ink }]}>
                  {busy ? 'Saving…' : 'Retry saving'}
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
    maxHeight: '92%',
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
  input: {
    minHeight: 48,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    fontSize: 15,
    fontFamily: AlloFont.semiBold,
    marginBottom: Space[4],
  },
  label: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginBottom: 6,
  },
  labelSpaced: { marginTop: Space[5] },
  helperText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginBottom: 10,
  },
  flex: { flex: 1 },
  pickerRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    minHeight: 48,
    borderWidth: 1,
    borderRadius: Radius.lg,
    paddingHorizontal: Space[4],
    paddingVertical: Space[3],
    marginBottom: Space[2],
  },
  radio: {
    width: 22,
    height: 22,
    borderRadius: 11,
    borderWidth: 2,
    alignItems: 'center',
    justifyContent: 'center',
  },
  radioDot: {
    width: 10,
    height: 10,
    borderRadius: 5,
  },
  summaryText: {
    fontSize: 14,
    fontFamily: AlloFont.medium,
    lineHeight: 20,
    marginTop: Space[4],
  },
  errorText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginTop: Space[3],
  },
  mergeBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: Space[4],
  },
  mergeText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
