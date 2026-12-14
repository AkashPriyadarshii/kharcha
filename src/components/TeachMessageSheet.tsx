import React, { useMemo, useRef, useState } from 'react';
import { Modal, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { Check } from 'phosphor-react-native/src/icons/Check';
import { X } from 'phosphor-react-native/src/icons/X';
import { KharchaEngine, type UnrecognizedInboxItem } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { buildCategoryModel, suggestFor } from '../utils/categorySuggestion';
import { formatDateDefault, type DateFormatPref } from '../utils/dateFormat';
import { visibleCategories } from '../utils/categoryRegistry';
import {
  applyLearnedCategories,
  isPlaceholderMerchant,
  learnCategory,
  learnedCategoryFor,
  merchantCategoryKey,
} from '../utils/merchantCategory';
import { PressableScale } from './PressableScale';
import { useRestoreFocusOnClose } from './Dialog';

function timestampTextOf(ms: number, dateFormat: DateFormatPref): string {
  const date = formatDateDefault(ms, dateFormat);
  if (!date) return '';
  const d = new Date(ms);
  const pad2 = (value: number): string => String(value).padStart(2, '0');
  return `${date} ${pad2(d.getHours())}:${pad2(d.getMinutes())}:${pad2(d.getSeconds())}`;
}

interface Props {
  visible: boolean;
  item: UnrecognizedInboxItem | null;
  onClose: () => void;
  onTaught: (info: { item: UnrecognizedInboxItem; kind: 'taught' | 'dismissed' }) => void;
  /** C4 return-focus: trigger ref restored on close (see Dialog). */
  restoreFocusTo?: { current: unknown };
}

export function TeachMessageSheet({ visible, item, onClose, onTaught, restoreFocusTo }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const transactions = useKharchaStore((s) => s.transactions);
  const merchantCategories = useKharchaStore((s) => s.merchantCategories);
  const categories = useKharchaStore((s) => s.categories);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const addRule = useKharchaStore((s) => s.addRule);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();
  useRestoreFocusOnClose(visible, restoreFocusTo);

  const [selected, setSelected] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [createRule, setCreateRule] = useState(false);
  const [ruleNote, setRuleNote] = useState<string | null>(null);

  // Bumped synchronously in the render-phase reset below on every open for
  // a new item, so an async completion from an earlier draft cannot touch
  // the newer draft's state or close it — even if it resumes after the new
  // item commits but before any passive effect would flush.
  const draftSessionRef = useRef(0);

  // Render adjustment: draft resets each time the sheet opens for a new item.
  const [prevOpen, setPrevOpen] = useState<{ visible: boolean; id: number | null }>({ visible: false, id: null });
  if (visible !== prevOpen.visible || (visible && item?.id !== prevOpen.id)) {
    setPrevOpen({ visible, id: item?.id ?? null });
    if (visible) {
      // eslint-disable-next-line react-hooks/refs -- intentional render-phase bump, with the draft reset above
      draftSessionRef.current += 1;
      const sender = item?.sender ?? '';
      setSelected(sender ? learnedCategoryFor(useKharchaStore.getState().merchantCategories, sender, false) : null);
      setBusy(false);
      setError(null);
      setCreateRule(false);
      setRuleNote(null);
    }
  }

  const categoryNames = useMemo(
    () => visibleCategories(categories).map((e) => e.name).filter((name) => name !== 'Other'),
    [categories],
  );

  // Sender-only hint, and only when the exact learned map has no lesson for
  // this sender. The message body is never parsed for a suggestion.
  const categoryModel = useMemo(() => buildCategoryModel(transactions), [transactions]);
  const suggestion = useMemo(() => {
    if (!item) return null;
    if (learnedCategoryFor(merchantCategories, item.sender, false)) return null;
    return suggestFor(
      { merchant: item.sender, amountPaise: 0, isIncome: false },
      categoryModel,
      categoryNames,
    );
  }, [item, merchantCategories, categoryModel, categoryNames]);

  const tick = () => {
    if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
  };

  const handleSave = async () => {
    if (!item || !selected || busy) return;
    tick();
    setBusy(true);
    setError(null);
    setRuleNote(null);
    const session = draftSessionRef.current;
    const isCurrentDraft = () => draftSessionRef.current === session;
    const state = useKharchaStore.getState();
    const prevMap = state.merchantCategories;
    // Existing learned-map writer (merchantCategory.ts learnCategory, the same
    // one updateTx uses); there is no sender-scoped store setter, so setState
    // + a no-op persisting setter writes the map through persistSettings.
    const nextMap = learnCategory(prevMap, item.sender, selected, false);
    // Retroactive overlay in the same save: this sender's transactions
    // still in Other take the taught category now, not at next hydrate.
    const prevTransactions = state.transactions;
    const overlaidTransactions = applyLearnedCategories(prevTransactions, nextMap);
    useKharchaStore.setState({
      merchantCategories: nextMap,
      transactions: overlaidTransactions,
    });
    state.setProfileName(state.profileName);
    try {
      await KharchaEngine.setUnrecognizedStatus(item.id, 'taught');
    } catch {
      // Targeted rollback only: restore just this sender's entry (and only
      // while it still holds what this save wrote) so lessons learned
      // concurrently for other senders are not wiped with the whole map.
      const key = merchantCategoryKey(item.sender, false);
      const currentMap = useKharchaStore.getState().merchantCategories;
      if (currentMap[key] === selected) {
        const rolledBack = { ...currentMap };
        if (prevMap[key] === undefined) {
          delete rolledBack[key];
        } else {
          rolledBack[key] = prevMap[key];
        }
        // Undo this teach's overlay rows too, but only while they are
        // still the exact objects this save wrote (concurrent edits win).
        const prevById = new Map(prevTransactions.map((t) => [t.id, t]));
        const overlaidById = new Map(
          overlaidTransactions
            .filter((t, i) => t !== prevTransactions[i])
            .map((t) => [t.id, t]),
        );
        const restoredTransactions = useKharchaStore
          .getState()
          .transactions.map((t) => {
            const applied = overlaidById.get(t.id);
            return applied && t === applied ? (prevById.get(t.id) ?? t) : t;
          });
        useKharchaStore.setState({
          merchantCategories: rolledBack,
          transactions: restoredTransactions,
        });
        useKharchaStore.getState().setProfileName(useKharchaStore.getState().profileName);
      }
      if (isCurrentDraft()) {
        setBusy(false);
        setError('Could not save. Please try again.');
      }
      return;
    }
    // Teach-first order: the learned-map write and 'taught' status above have
    // already succeeded, so a rule failure must never roll them back or fail
    // the teach. The rule is attempted only after the teach lands.
    const senderToken = item.sender.trim().slice(0, 60);
    if (createRule && senderToken) {
      // Name token is capped at 55 so `From ${senderTrunc}` stays within the
      // 60-char validateRule name limit; the condition keeps the full token.
      const senderTrunc = senderToken.slice(0, 55);
      let ruleId = '';
      try {
        ruleId = addRule({
          name: `From ${senderTrunc}`,
          enabled: true,
          priority: 100,
          conditions: [{ field: 'merchant', op: 'contains', value: senderToken }],
          actions: [{ type: 'setCategory', value: selected }],
        });
      } catch {
        ruleId = '';
      }
      if (!ruleId) {
        // Non-blocking: teach is already saved. Keep the sheet open so the
        // note is actually seen; Cancel/Close still dismiss normally.
        if (isCurrentDraft()) {
          setBusy(false);
          setRuleNote("Rule couldn't be created — teach saved anyway.");
        }
        onTaught({ item, kind: 'taught' });
        return;
      }
    }
    if (isCurrentDraft()) {
      setBusy(false);
    }
    onTaught({ item, kind: 'taught' });
    // An earlier save finishing after a newer draft opened must not close
    // (or otherwise overwrite) that newer draft.
    if (isCurrentDraft()) {
      onClose();
    }
  };

  const handleDismiss = async () => {
    if (!item || busy) return;
    tick();
    setBusy(true);
    setError(null);
    try {
      await KharchaEngine.setUnrecognizedStatus(item.id, 'dismissed');
    } catch {
      setBusy(false);
      setError('Could not dismiss. Please try again.');
      return;
    }
    setBusy(false);
    onTaught({ item, kind: 'dismissed' });
    onClose();
  };

  const learnable = item ? !isPlaceholderMerchant(item.sender) : false;
  const senderToken = (item?.sender ?? '').trim().slice(0, 60);
  const showRuleCheckbox = !!selected && selected !== 'Other' && senderToken.length > 0;

  return (
    <Modal visible={visible} transparent animationType="fade" statusBarTranslucent onRequestClose={onClose}>
      <View style={styles.backdropWrap}>
        <Pressable
          style={[StyleSheet.absoluteFill, { backgroundColor: theme.backdrop }]}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Close teach sheet"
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
            <Text accessibilityRole="header" style={[Type.sectionTitle, styles.headerTitle, { color: theme.ink }]}>
              Teach this message
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close teach sheet"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>

          {item ? (
            <ScrollView overScrollMode="never" bounces={false} showsVerticalScrollIndicator={false}>
              <Text numberOfLines={2} style={[Type.rowTitle, { color: theme.ink }]}>
                {item.sender || 'Unknown sender'}
              </Text>
              <Text style={[Type.rowSub, styles.dateLine, { color: theme.ink3 }]}>
                {timestampTextOf(item.receivedMs, dateFormat)}
              </Text>
              <View style={[styles.bodyBox, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                <Text selectable style={[Type.mono, { color: theme.ink2 }]}>
                  {item.body}
                </Text>
              </View>
              <Text style={[styles.privacyNote, { color: theme.ink3 }]}>
                Stays on this device · never saved into a transaction
              </Text>

              <Text style={[styles.label, { color: theme.ink2 }]}>Category for this sender</Text>
              {suggestion && suggestion.category !== selected ? (
                <View style={[styles.chipsRow, { marginBottom: 8 }]}>
                  <PressableScale
                    hitSlop={6}
                    disabled={busy}
                    onPress={() => {
                      tick();
                      setSelected(suggestion.category);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={`Use suggested category ${suggestion.category}`}
                    accessibilityState={{ disabled: busy }}
                    style={[
                      styles.chip,
                      {
                        backgroundColor: theme.surface1,
                        borderColor: theme.accent,
                      },
                    ]}
                  >
                    <Text style={[styles.chipText, { color: theme.ink2 }]}>
                      Suggested · {suggestion.category}
                    </Text>
                  </PressableScale>
                </View>
              ) : null}
              <View style={styles.chipsRow}>
                {categoryNames.map((name) => {
                  const isSelected = selected === name;
                  return (
                    <PressableScale
                      key={name}
                      hitSlop={6}
                      onPress={() => {
                        tick();
                        setSelected(name);
                      }}
                      accessibilityRole="button"
                      accessibilityLabel={`Category ${name}`}
                      accessibilityState={{ selected: isSelected }}
                      style={[
                        styles.chip,
                        {
                          backgroundColor: isSelected ? theme.ink : theme.surface1,
                          borderColor: isSelected ? theme.ink : theme.hairline,
                        },
                      ]}
                    >
                      <Text style={[styles.chipText, { color: isSelected ? theme.bg : theme.ink2 }]}>{name}</Text>
                    </PressableScale>
                  );
                })}
              </View>

              {showRuleCheckbox ? (
                <>
                  <PressableScale
                    onPress={() => {
                      tick();
                      setCreateRule((v) => !v);
                    }}
                    disabled={busy}
                    accessibilityRole="checkbox"
                    accessibilityLabel="Also create a rule for messages like this"
                    accessibilityState={{ checked: createRule, disabled: busy }}
                    hitSlop={6}
                    style={styles.ruleRow}
                  >
                    <View
                      style={[
                        styles.checkbox,
                        {
                          backgroundColor: createRule ? theme.accent : 'transparent',
                          borderColor: createRule ? theme.accent : theme.hairlineStrong,
                        },
                      ]}
                    >
                      {createRule ? <Check size={15} color={theme.accentInk} weight="bold" /> : null}
                    </View>
                    <Text style={[styles.ruleLabel, { color: theme.ink }]}>
                      Also create a rule for messages like this
                    </Text>
                  </PressableScale>
                  <Text style={[styles.ruleMicrocopy, { color: theme.ink3 }]}>
                    Matches when the parsed merchant contains this sender text.
                  </Text>
                </>
              ) : null}

              <Text style={[styles.note, { color: theme.ink2 }]}>
                {learnable
                  ? 'This category is remembered for this sender and may apply to future recognised messages.'
                  : 'This sender can’t be remembered automatically — teaching still clears it from Waiting.'}
              </Text>
              {error ? (
                <Text accessibilityLiveRegion="polite" style={[styles.errorText, { color: theme.ink2 }]}>
                  {error}
                </Text>
              ) : null}
              {ruleNote ? (
                <Text accessibilityLiveRegion="polite" style={[styles.errorText, { color: theme.ink2 }]}>
                  {ruleNote}
                </Text>
              ) : null}

              <Text style={[styles.note, { color: theme.ink3 }]}>
                No transaction is created from this message.
              </Text>
              <View style={styles.actions}>
                <PressableScale
                  onPress={() => void handleDismiss()}
                  disabled={busy}
                  accessibilityRole="button"
                  accessibilityLabel="Not a transaction, dismiss"
                  accessibilityState={{ disabled: busy }}
                  style={styles.dismissBtn}
                >
                  <Text style={[styles.dismissText, { color: theme.ink2 }]}>Not a transaction — dismiss</Text>
                </PressableScale>
                <PressableScale
                  onPress={onClose}
                  disabled={busy}
                  accessibilityRole="button"
                  accessibilityLabel="Cancel"
                  accessibilityState={{ disabled: busy }}
                  style={styles.cancelBtn}
                >
                  <Text style={[styles.actionText, { color: theme.ink3 }]}>Cancel</Text>
                </PressableScale>
                <PressableScale
                  onPress={() => void handleSave()}
                  disabled={busy || !selected}
                  accessibilityRole="button"
                  accessibilityLabel="Save category"
                  accessibilityState={{ disabled: busy || !selected }}
                  style={[styles.saveBtn, { backgroundColor: busy || !selected ? theme.surface3 : theme.accent }]}
                >
                  <Text style={[styles.actionText, { color: busy || !selected ? theme.ink3 : theme.accentInk }]}>Save category</Text>
                </PressableScale>
              </View>
            </ScrollView>
          ) : null}
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdropWrap: { flex: 1, justifyContent: 'flex-end' },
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
  grabber: { alignSelf: 'center', width: 36, height: 4, borderRadius: 2, marginBottom: 14 },
  header: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16 },
  headerTitle: { fontSize: 16, lineHeight: 22 },
  closeBtn: { width: 44, height: 44, borderRadius: 22, alignItems: 'center', justifyContent: 'center' },
  dateLine: { marginTop: 2 },
  bodyBox: { borderWidth: 1, borderRadius: Radius.md, padding: Space[3], marginTop: Space[3] },
  privacyNote: { fontSize: 11, fontFamily: AlloFont.semiBold, marginTop: Space[2] },
  label: { fontSize: 11, fontFamily: AlloFont.semiBold, marginTop: Space[4], marginBottom: 8 },
  chipsRow: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  chip: { minHeight: 44, paddingHorizontal: 14, borderRadius: Radius.pill, borderWidth: 1, justifyContent: 'center' },
  chipText: { fontSize: 12, fontFamily: AlloFont.semiBold },
  ruleRow: { flexDirection: 'row', alignItems: 'center', gap: Space[3], minHeight: 48, marginTop: Space[3] },
  checkbox: {
    width: 26,
    height: 26,
    borderRadius: 7,
    borderWidth: 1.5,
    alignItems: 'center',
    justifyContent: 'center',
  },
  ruleLabel: { flex: 1, fontSize: 13, fontFamily: AlloFont.semiBold, lineHeight: 18 },
  ruleMicrocopy: { fontSize: 12, lineHeight: 17, marginTop: 2, marginLeft: 38 },
  note: { fontSize: 12, lineHeight: 17, marginTop: Space[3] },
  errorText: { fontSize: 12, fontFamily: AlloFont.semiBold, marginTop: Space[2] },
  actions: { flexDirection: 'row', alignItems: 'center', gap: 8, marginTop: Space[4], flexWrap: 'wrap' },
  dismissBtn: { minHeight: 48, paddingHorizontal: 8, justifyContent: 'center' },
  cancelBtn: { minHeight: 48, paddingHorizontal: 12, justifyContent: 'center', alignItems: 'center' },
  saveBtn: { minHeight: 48, paddingHorizontal: 20, borderRadius: Radius.pill, justifyContent: 'center', alignItems: 'center' },
  actionText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
  dismissText: { fontSize: 13, fontFamily: AlloFont.semiBold, lineHeight: 18 },
});
