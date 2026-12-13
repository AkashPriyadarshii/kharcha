import React, { useMemo, useState } from 'react';
import { Modal, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { X } from 'phosphor-react-native/src/icons/X';
import { type KharchaTransaction } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { filterTransactions, type LedgerFilterId } from '../utils/ledgerFilter';
import { computeFilteredTotals } from '../utils/ledgerTotals';
import { visibleCategories } from '../utils/categoryRegistry';
import { formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

// Mirrors FILTERS ids/labels in app/(tabs)/ledger.tsx exactly (not exported from ledgerFilter.ts).
const FILTERS: readonly { id: LedgerFilterId; label: string }[] = [
  { id: 'all', label: 'All' },
  { id: 'debit', label: 'Debits' },
  { id: 'income', label: 'Income' },
  { id: 'transfer', label: 'Transfers' },
  { id: 'rupay', label: 'RuPay CC' },
  { id: 'lite', label: 'UPI Lite' },
  { id: 'review', label: 'Review' },
  { id: 'unsorted', label: 'Unsorted' },
];

interface Props {
  visible: boolean;
  onClose: () => void;
  activeFilter: LedgerFilterId;
  activeCategory: string | null;
  transactions: readonly KharchaTransaction[];
  /** Effective ledger search query (deferred); preview must use it so Apply does not change results. */
  searchQuery?: string;
  onApply: (filterId: LedgerFilterId, category: string | null) => void;
}

export function TransactionFiltersSheet({ visible, onClose, activeFilter, activeCategory, transactions, searchQuery = '', onApply }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const categories = useKharchaStore((s) => s.categories);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  const [draftFilter, setDraftFilter] = useState<LedgerFilterId>(activeFilter);
  const [draftCategory, setDraftCategory] = useState<string | null>(activeCategory);

  // Render adjustment: draft resets from applied props each time the sheet opens.
  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setDraftFilter(activeFilter);
      setDraftCategory(activeCategory);
    }
  }

  const previewFiltered = useMemo(
    () => filterTransactions(transactions, searchQuery, draftFilter, draftCategory),
    [transactions, searchQuery, draftFilter, draftCategory]
  );
  const previewTotals = useMemo(() => computeFilteredTotals(previewFiltered), [previewFiltered]);

  const tick = () => {
    if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
  };

  const handleApply = () => {
    tick();
    onApply(draftFilter, draftCategory);
    onClose();
  };

  const visibleCategoryNames = useMemo(
    () => visibleCategories(categories).map((e) => e.name),
    [categories],
  );

  const extraCategory =
    draftCategory !== null && !visibleCategoryNames.includes(draftCategory) ? draftCategory : null;

  const renderChip = (label: string, selected: boolean, onPress: () => void, a11yLabel: string) => (
    <PressableScale
      key={label}
      hitSlop={6}
      onPress={() => {
        tick();
        onPress();
      }}
      accessibilityRole="button"
      accessibilityLabel={a11yLabel}
      accessibilityState={{ selected }}
      style={[
        styles.chip,
        {
          backgroundColor: selected ? theme.ink : theme.surface1,
          borderColor: selected ? theme.ink : theme.hairline,
        },
      ]}
    >
      <Text style={[styles.chipText, { color: selected ? theme.bg : theme.ink2 }]}>{label}</Text>
    </PressableScale>
  );

  return (
    <Modal visible={visible} transparent animationType="fade" statusBarTranslucent onRequestClose={onClose}>
      <View style={styles.backdropWrap}>
        <Pressable
          style={[StyleSheet.absoluteFill, { backgroundColor: theme.backdrop }]}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Dismiss filters"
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
              Filters
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close filters"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>

          <ScrollView overScrollMode="never" bounces={false} showsVerticalScrollIndicator={false}>
            <Text style={[styles.label, { color: theme.ink2 }]}>Type</Text>
            <View style={styles.chipsRow}>
              {FILTERS.map((f) =>
                renderChip(f.label, draftFilter === f.id, () => setDraftFilter(f.id), `Filter type ${f.label}`)
              )}
            </View>

            <Text style={[styles.label, { color: theme.ink2 }]}>Category</Text>
            <View style={styles.chipsRow}>
              {renderChip('All', draftCategory === null, () => setDraftCategory(null), 'Category filter All')}
              {visibleCategoryNames.map((c) =>
                renderChip(c, draftCategory === c, () => setDraftCategory(c), `Category filter ${c}`)
              )}
              {extraCategory
                ? renderChip(extraCategory, true, () => setDraftCategory(extraCategory), `Category filter ${extraCategory}`)
                : null}
            </View>

            <Text accessibilityLiveRegion="polite" style={[styles.previewText, { color: theme.ink2 }]}>
              {previewTotals.count} transaction{previewTotals.count === 1 ? '' : 's'} · Spent{' '}
              {stealth ? '••••' : formatPaise(previewTotals.spentPaise)} · Income +
              {stealth ? '••••' : formatPaise(previewTotals.incomePaise)}
            </Text>

            <View style={styles.actions}>
              <PressableScale
                onPress={() => {
                  tick();
                  setDraftFilter('all');
                  setDraftCategory(null);
                }}
                accessibilityRole="button"
                accessibilityLabel="Clear all filters"
                style={styles.clearBtn}
              >
                <Text style={[styles.actionText, { color: theme.ink3 }]}>Clear all</Text>
              </PressableScale>
              <PressableScale
                onPress={handleApply}
                accessibilityRole="button"
                accessibilityLabel="Apply filters"
                style={[styles.applyBtn, { backgroundColor: theme.accent }]}
              >
                <Text style={[styles.actionText, { color: theme.accentInk }]}>Apply</Text>
              </PressableScale>
            </View>
          </ScrollView>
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
  label: { fontSize: 11, fontFamily: AlloFont.semiBold, marginBottom: 8 },
  chipsRow: { flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginBottom: 18 },
  chip: { minHeight: 44, paddingHorizontal: 14, borderRadius: Radius.pill, borderWidth: 1, justifyContent: 'center' },
  chipText: { fontSize: 12, fontFamily: AlloFont.semiBold },
  previewText: { fontSize: 12, fontFamily: AlloFont.semiBold, fontVariant: ['tabular-nums'], marginBottom: 18 },
  actions: { flexDirection: 'row', justifyContent: 'flex-end', alignItems: 'center', gap: 12 },
  clearBtn: { minHeight: 48, paddingHorizontal: 16, justifyContent: 'center', alignItems: 'center' },
  applyBtn: { minHeight: 48, paddingHorizontal: 24, borderRadius: Radius.pill, justifyContent: 'center', alignItems: 'center' },
  actionText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
});
