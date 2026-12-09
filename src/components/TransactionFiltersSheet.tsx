import React, { useMemo, useState } from 'react';
import { Modal, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { X } from 'phosphor-react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import {
  filterTransactions,
  type FilterableTransaction,
  type LedgerFilterId,
} from '../utils/ledgerFilter';
import { computeFilteredTotals } from '../utils/ledgerTotals';
import { CATEGORIES, formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

// Mirrors the chip row in app/(tabs)/ledger.tsx — ids/labels must stay in sync.
const FILTERS: { id: LedgerFilterId; label: string }[] = [
  { id: 'all', label: 'All' },
  { id: 'debit', label: 'Debits' },
  { id: 'income', label: 'Income' },
  { id: 'transfer', label: 'Transfers' },
  { id: 'rupay', label: 'RuPay CC' },
  { id: 'lite', label: 'UPI Lite' },
  { id: 'review', label: 'Review' },
];

interface Props {
  visible: boolean;
  onClose: () => void;
  activeFilter: LedgerFilterId;
  activeCategory: string | null;
  onApply: (filterId: LedgerFilterId, category: string | null) => void;
  transactions: readonly FilterableTransaction[];
}

export function TransactionFiltersSheet({
  visible,
  onClose,
  activeFilter,
  activeCategory,
  onApply,
  transactions,
}: Props) {
  const insets = useSafeAreaInsets();
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];

  const [draftFilter, setDraftFilter] = useState<LedgerFilterId>(activeFilter);
  const [draftCategory, setDraftCategory] = useState<string | null>(activeCategory);

  // Render adjustment: re-seed draft from props each time the sheet opens.
  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setDraftFilter(activeFilter);
      setDraftCategory(activeCategory);
    }
  }

  const categoryOptions = useMemo(() => {
    const options: (string | null)[] = [null, ...CATEGORIES];
    if (draftCategory !== null && !(CATEGORIES as readonly string[]).includes(draftCategory)) {
      options.push(draftCategory);
    }
    return options;
  }, [draftCategory]);

  const preview = useMemo(() => {
    const previewTxs = filterTransactions(transactions, '', draftFilter, draftCategory);
    return computeFilteredTotals(previewTxs);
  }, [transactions, draftFilter, draftCategory]);

  const tap = (fn: () => void) => () => {
    if (hapticsEnabled) Haptics.selectionAsync();
    fn();
  };

  return (
    <Modal
      visible={visible}
      transparent
      animationType="fade"
      statusBarTranslucent
      onRequestClose={onClose}
    >
      <View style={[styles.backdrop, { backgroundColor: theme.backdrop }]}>
        <Pressable
          style={StyleSheet.absoluteFill}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Cancel filters"
        />
        <View
          style={[
            styles.card,
            {
              backgroundColor: theme.surface1,
              borderColor: theme.hairline,
              paddingBottom: Math.max(insets.bottom, Space[3]) + Space[2],
            },
          ]}
        >
          <View style={styles.headerRow}>
            <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
              Filters
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close filters"
              hitSlop={6}
              style={styles.closeBtn}
            >
              <X size={16} color={theme.ink2} weight="bold" />
            </PressableScale>
          </View>

          <ScrollView style={styles.scroll} contentContainerStyle={styles.scrollContent}>
            <Text style={[Type.sectionTitle, styles.sectionLabel, { color: theme.ink2 }]}>
              Type
            </Text>
            <View style={styles.chips}>
              {FILTERS.map((f) => {
                const selected = draftFilter === f.id;
                return (
                  <PressableScale
                    key={f.id}
                    hitSlop={6}
                    onPress={tap(() => setDraftFilter(f.id))}
                    accessibilityRole="button"
                    accessibilityLabel={`Type ${f.label}`}
                    accessibilityState={{ selected }}
                    style={[
                      styles.chip,
                      {
                        backgroundColor: selected ? theme.ink : theme.surface2,
                        borderColor: selected ? theme.ink : theme.hairline,
                      },
                    ]}
                  >
                    <Text style={[styles.chipText, { color: selected ? theme.bg : theme.ink2 }]}>
                      {f.label}
                    </Text>
                  </PressableScale>
                );
              })}
            </View>

            <Text style={[Type.sectionTitle, styles.sectionLabel, { color: theme.ink2 }]}>
              Category
            </Text>
            <View style={styles.chips}>
              {categoryOptions.map((cat) => {
                const selected = draftCategory === cat;
                const label = cat ?? 'All';
                return (
                  <PressableScale
                    key={label}
                    hitSlop={6}
                    onPress={tap(() => setDraftCategory(cat))}
                    accessibilityRole="button"
                    accessibilityLabel={`Category ${label}`}
                    accessibilityState={{ selected }}
                    style={[
                      styles.chip,
                      {
                        backgroundColor: selected ? theme.ink : theme.surface2,
                        borderColor: selected ? theme.ink : theme.hairline,
                      },
                    ]}
                  >
                    <Text style={[styles.chipText, { color: selected ? theme.bg : theme.ink2 }]}>
                      {label}
                    </Text>
                  </PressableScale>
                );
              })}
            </View>
          </ScrollView>

          <Text
            accessibilityLiveRegion="polite"
            style={[styles.previewText, { color: theme.ink2 }]}
          >
            {preview.count} transaction{preview.count === 1 ? '' : 's'} · Spent{' '}
            {stealth ? '••••' : formatPaise(preview.spentPaise)} · Income +
            {stealth ? '••••' : formatPaise(preview.incomePaise)}
          </Text>

          <View style={styles.actions}>
            <PressableScale
              onPress={tap(() => {
                setDraftFilter('all');
                setDraftCategory(null);
              })}
              accessibilityRole="button"
              accessibilityLabel="Clear all filters"
              style={styles.clearBtn}
            >
              <Text style={[styles.actionText, { color: theme.ink3 }]}>Clear all</Text>
            </PressableScale>
            <PressableScale
              onPress={tap(() => {
                onApply(draftFilter, draftCategory);
                onClose();
              })}
              accessibilityRole="button"
              accessibilityLabel="Apply filters"
              style={[styles.applyBtn, { backgroundColor: theme.accent }]}
            >
              <Text style={[styles.actionText, { color: theme.accentInk }]}>Apply</Text>
            </PressableScale>
          </View>
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdrop: { flex: 1, justifyContent: 'flex-end' },
  card: {
    borderTopLeftRadius: Radius.xl,
    borderTopRightRadius: Radius.xl,
    borderWidth: 1,
    paddingHorizontal: Space[5],
    paddingTop: Space[5],
  },
  headerRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: Space[4],
  },
  title: { fontSize: 17, fontFamily: AlloFont.bold, letterSpacing: -0.3 },
  closeBtn: {
    width: 36,
    height: 36,
    alignItems: 'center',
    justifyContent: 'center',
  },
  scroll: { maxHeight: 360 },
  scrollContent: { paddingBottom: Space[2] },
  sectionLabel: { marginBottom: Space[2] },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginBottom: Space[5] },
  chip: {
    minHeight: 44,
    paddingHorizontal: 14,
    borderRadius: Radius.pill,
    borderWidth: 1,
    justifyContent: 'center',
  },
  chipText: { fontSize: 12, fontFamily: AlloFont.semiBold },
  previewText: {
    fontSize: 13,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
    marginBottom: Space[4],
  },
  actions: { flexDirection: 'row', justifyContent: 'flex-end', alignItems: 'center', gap: 12 },
  clearBtn: { minHeight: 44, minWidth: 44, paddingHorizontal: 12, justifyContent: 'center', alignItems: 'center' },
  applyBtn: { minHeight: 44, paddingHorizontal: 18, borderRadius: Radius.pill, justifyContent: 'center', alignItems: 'center' },
  actionText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
});
