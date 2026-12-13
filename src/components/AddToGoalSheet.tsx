import React, { useMemo, useState } from 'react';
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
import { Check } from 'phosphor-react-native/src/icons/Check';
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore, type Goal, type StoreTransaction } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { formatDateDefault, type DateFormatPref } from '../utils/dateFormat';
import { formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  goal: Goal | null;
  transactions: readonly StoreTransaction[];
  goals: readonly Goal[];
  onClose: () => void;
}

const MAX_RENDERED = 50;

/**
 * Counted-expense predicate: the same rules the plan goal adapter applies
 * before computeGoalProgress (app/plan.tsx renderGoalRow — not deleted, not
 * Transfer by category or payment method, not income) plus the amount
 * guard from the counted-spend helpers (finite, > 0). Candidates outside
 * this set can never move goal progress, so they are never offered here.
 */
function isCountedExpense(tx: StoreTransaction): boolean {
  return (
    !tx.isIncome &&
    !tx.isDeleted &&
    tx.category !== 'Transfer' &&
    tx.paymentMethod !== 'TRANSFER' &&
    Number.isFinite(tx.amountPaise) &&
    tx.amountPaise > 0
  );
}

function timestampOf(tx: StoreTransaction): number {
  return Number.isFinite(tx.timestampMs) ? tx.timestampMs : 0;
}

function dateTextOf(tx: StoreTransaction, dateFormat: DateFormatPref): string {
  return Number.isFinite(tx.timestampMs) ? formatDateDefault(tx.timestampMs, dateFormat) : '—';
}

/**
 * Funding picker for one goal: tick real counted expenses and their amounts
 * become the goal's progress (derived, never typed). Ticks live in a local
 * draft set — nothing reaches the store until Save applies the diff, so
 * closing or cancelling discards every change. The store enforces the
 * single-goal cap: linking a transaction already linked elsewhere strips
 * it from that goal.
 */
export function AddToGoalSheet({ visible, goal, transactions, goals, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const linkTxToGoal = useKharchaStore((s) => s.linkTxToGoal);
  const unlinkTxFromGoal = useKharchaStore((s) => s.unlinkTxFromGoal);
  const resolveMerchantAlias = useKharchaStore((s) => s.resolveMerchantAlias);
  // Resolver reads live state; subscribe to the map so learned aliases refresh.
  useKharchaStore((s) => s.merchantAliases);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  const candidates = useMemo(
    () =>
      transactions
        .filter(isCountedExpense)
        .sort((a, b) => timestampOf(b) - timestampOf(a)),
    [transactions],
  );

  const otherGoalByTxId = useMemo(() => {
    const map = new Map<string, string>();
    for (const other of goals) {
      if (other.id === goal?.id) continue;
      for (const txId of other.linkedTxIds) {
        if (!map.has(txId)) map.set(txId, other.name);
      }
    }
    return map;
  }, [goals, goal?.id]);

  const [draft, setDraft] = useState<Set<string>>(() => new Set());
  const [search, setSearch] = useState('');
  const [renderLimit, setRenderLimit] = useState(MAX_RENDERED);
  const [saveError, setSaveError] = useState<string | null>(null);

  // Seed the draft when the sheet opens for a (possibly different) goal:
  // currently linked counted expenses start ticked. Linked ids that are not
  // counted candidates (e.g. a since-deleted transaction) stay out of the
  // draft and are left untouched by Save, so undoing a delete can make them
  // count again.
  const [prevVisible, setPrevVisible] = useState(visible);
  const [prevGoalId, setPrevGoalId] = useState<string | null>(goal?.id ?? null);
  const goalId = goal?.id ?? null;
  if (visible !== prevVisible || (visible && goalId !== prevGoalId)) {
    setPrevVisible(visible);
    setPrevGoalId(goalId);
    if (visible && goal) {
      const candidateIds = new Set(candidates.map((tx) => String(tx.id)));
      setDraft(new Set(goal.linkedTxIds.filter((txId) => candidateIds.has(txId))));
      setSearch('');
      setRenderLimit(MAX_RENDERED);
      setSaveError(null);
    }
  }

  const money = (paise: number) => (stealth ? '•••••' : formatPaise(paise));

  const query = search.trim().toLowerCase();
  const filtered =
    query.length === 0
      ? candidates
      : candidates.filter((tx) => (tx.merchant ?? '').toLowerCase().includes(query));
  const rendered = filtered.slice(0, renderLimit);

  const toggleTx = (txId: string) => {
    setSaveError(null);
    setDraft((prev) => {
      const next = new Set(prev);
      if (next.has(txId)) {
        next.delete(txId);
      } else {
        next.add(txId);
      }
      return next;
    });
  };

  const handleSave = () => {
    if (!goal) return;
    const candidateIds = new Set(candidates.map((tx) => String(tx.id)));
    // Validate the full draft against live store state before moving
    // anything: links not shown in the picker still count toward the
    // 500-link cap, and a rejected save must not leave earlier moves
    // (e.g. a cross-goal steal) persisted behind the error.
    const liveGoal = useKharchaStore.getState().goals.find((g) => g.id === goal.id);
    if (!liveGoal) {
      setSaveError('This goal no longer exists. Close and try again.');
      return;
    }
    const liveLinkedIds = new Set(liveGoal.linkedTxIds);
    // Linked ids that are not counted candidates are never unlinked here,
    // but they stay in the resulting count.
    const removals = [...liveLinkedIds].filter(
      (txId) => candidateIds.has(txId) && !draft.has(txId),
    );
    const additions = [...draft].filter((txId) => !liveLinkedIds.has(txId));
    const resultingCount = liveLinkedIds.size - removals.length + additions.length;
    if (additions.length > 0 && resultingCount > 500) {
      setSaveError(
        `${additions.length} ticked transaction${additions.length === 1 ? '' : 's'} could not be linked — this goal is at its limit. Untick some transactions and try again.`,
      );
      return;
    }
    if (additions.length > 0 && !liveGoal.active) {
      setSaveError(
        `${additions.length} ticked transaction${additions.length === 1 ? '' : 's'} could not be linked — this goal is inactive. Reactivate it and try again.`,
      );
      return;
    }
    // Apply removals before additions so replacing a contribution at the
    // store's 500-link limit can succeed (additions first would be
    // rejected while the goal is still full).
    for (const txId of removals) unlinkTxFromGoal(goal.id, txId);
    for (const txId of additions) linkTxToGoal(goal.id, txId);
    // Validate against live store state: if the limit blocked any ticked
    // row, keep the sheet open with an error instead of claiming success.
    const updatedGoal = useKharchaStore.getState().goals.find((g) => g.id === goal.id);
    const missingCount = [...draft].filter((txId) => !updatedGoal?.linkedTxIds.includes(txId)).length;
    if (missingCount > 0) {
      setSaveError(
        `${missingCount} ticked transaction${missingCount === 1 ? '' : 's'} could not be linked — this goal is at its limit. Untick some transactions and try again.`,
      );
      return;
    }
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
    onClose();
  };

  if (!goal) return null;

  const emptyText =
    candidates.length === 0
      ? 'No expenses to link yet'
      : 'No transactions match your search';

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
              numberOfLines={1}
              accessibilityRole="header"
              style={[Type.sectionTitle, styles.headerTitle, { color: theme.ink }]}
            >
              Add transactions to {goal.name}
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close transaction picker"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>

          <Text style={[styles.helperText, { color: theme.ink3 }]}>
            A transaction can fund one goal — ticking one from another goal moves it.
          </Text>

          <TextInput
            value={search}
            onChangeText={(text) => {
              setSearch(text);
              setRenderLimit(MAX_RENDERED);
              setSaveError(null);
            }}
            placeholder="Search by merchant"
            placeholderTextColor={theme.ink3}
            autoCorrect={false}
            returnKeyType="search"
            accessibilityLabel="Search transactions by merchant"
            style={[
              styles.input,
              { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
            ]}
          />

          <ScrollView
            style={styles.list}
            overScrollMode="never"
            keyboardShouldPersistTaps="handled"
            bounces={false}
            showsVerticalScrollIndicator={false}
          >
            {rendered.length === 0 ? (
              <Text style={[styles.emptyText, { color: theme.ink2 }]}>{emptyText}</Text>
            ) : (
              rendered.map((tx) => {
                const txId = String(tx.id);
                const checked = draft.has(txId);
                const otherGoalName = otherGoalByTxId.get(txId);
                const dateText = dateTextOf(tx, dateFormat);
                const aliasedMerchant = resolveMerchantAlias(tx.merchant);
                const displayMerchant = aliasedMerchant ?? (tx.merchant || tx.category);
                return (
                  <PressableScale
                    key={txId}
                    onPress={() => toggleTx(txId)}
                    accessibilityRole="checkbox"
                    accessibilityLabel={`${displayMerchant}${aliasedMerchant && aliasedMerchant !== tx.merchant ? `, ${tx.merchant}` : ''}, ${tx.category}, ${dateText}, ${
                      stealth ? 'amount hidden' : formatPaise(tx.amountPaise)
                    }${checked ? ', linked to this goal' : ''}${
                      otherGoalName ? `, currently linked to ${otherGoalName}` : ''
                    }`}
                    accessibilityState={{ checked }}
                    hitSlop={4}
                    style={[
                      styles.txRow,
                      { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    ]}
                  >
                    <View
                      style={[
                        styles.checkbox,
                        {
                          backgroundColor: checked ? theme.accent : 'transparent',
                          borderColor: checked ? theme.accent : theme.hairlineStrong,
                        },
                      ]}
                    >
                      {checked ? <Check size={15} color={theme.accentInk} weight="bold" /> : null}
                    </View>
                    <View style={styles.flex}>
                      <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                        {displayMerchant}
                      </Text>
                      <View style={styles.subRow}>
                        <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                          {tx.category} · {dateText}
                        </Text>
                        {otherGoalName ? (
                          <View style={[styles.badge, { backgroundColor: theme.surface3 }]}>
                            <Text style={[Type.badge, { color: theme.ink2 }]}>{otherGoalName}</Text>
                          </View>
                        ) : null}
                      </View>
                    </View>
                    <Text
                      accessibilityLabel={stealth ? 'Amount hidden' : undefined}
                      style={[Type.amount, { color: theme.ink }]}
                    >
                      {money(tx.amountPaise)}
                    </Text>
                  </PressableScale>
                );
              })
            )}
            {filtered.length > rendered.length ? (
              <PressableScale
                onPress={() => setRenderLimit((limit) => limit + MAX_RENDERED)}
                accessibilityRole="button"
                accessibilityLabel={`Show more transactions, ${filtered.length - rendered.length} more not shown`}
                style={styles.showMoreBtn}
              >
                <Text style={[styles.noteText, { color: theme.accent }]}>
                  Show more · {rendered.length} of {filtered.length}
                </Text>
              </PressableScale>
            ) : null}
          </ScrollView>

          {saveError ? (
            <Text accessibilityLiveRegion="polite" style={[styles.errorText, { color: theme.spendOver }]}>
              {saveError}
            </Text>
          ) : null}

          <View style={styles.actionRow}>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Cancel"
              style={[styles.secondaryBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline }]}
            >
              <Text style={[styles.btnText, { color: theme.ink2 }]}>Cancel</Text>
            </PressableScale>
            <PressableScale
              onPress={handleSave}
              accessibilityRole="button"
              accessibilityLabel="Save links"
              style={[styles.saveBtn, { backgroundColor: theme.accent }]}
            >
              <Text style={[styles.btnText, { color: theme.accentInk }]}>Save links</Text>
            </PressableScale>
          </View>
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
    marginBottom: Space[2],
  },
  headerTitle: {
    flex: 1,
    fontSize: 16,
    lineHeight: 22,
    marginRight: Space[3],
  },
  closeBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  helperText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginBottom: Space[3],
  },
  input: {
    minHeight: 48,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    fontSize: 16,
    fontFamily: AlloFont.semiBold,
    marginBottom: Space[3],
  },
  list: {
    flexShrink: 1,
  },
  txRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    minHeight: 56,
    borderWidth: 1,
    borderRadius: Radius.md,
    paddingHorizontal: Space[3],
    paddingVertical: Space[2],
    marginBottom: Space[2],
  },
  checkbox: {
    width: 26,
    height: 26,
    borderRadius: 7,
    borderWidth: 1.5,
    alignItems: 'center',
    justifyContent: 'center',
  },
  flex: { flex: 1 },
  subRow: {
    flexDirection: 'row',
    alignItems: 'center',
    flexWrap: 'wrap',
    gap: Space[2],
    marginTop: 2,
  },
  badge: {
    borderRadius: Radius.pill,
    paddingHorizontal: Space[2],
    paddingVertical: 2,
  },
  emptyText: {
    ...Type.body,
    paddingVertical: Space[5],
    textAlign: 'center',
  },
  noteText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    textAlign: 'center',
    marginTop: Space[1],
    marginBottom: Space[2],
  },
  showMoreBtn: {
    alignSelf: 'center',
    minHeight: 44,
    justifyContent: 'center',
    paddingHorizontal: Space[3],
  },
  errorText: {
    ...Type.body,
    fontSize: 12,
    marginTop: Space[2],
    textAlign: 'center',
  },
  actionRow: {
    flexDirection: 'row',
    gap: Space[2],
    marginTop: Space[3],
  },
  secondaryBtn: {
    flex: 1,
    height: 48,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  saveBtn: {
    flex: 1,
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  btnText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
