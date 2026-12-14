import React, { useCallback, useDeferredValue, useEffect, useMemo, useRef, useState } from 'react';
import { KeyboardAvoidingView, Platform, ScrollView, Share, StyleSheet, Text, TextInput, View } from 'react-native';
import { router, useLocalSearchParams } from 'expo-router';
import { FlashList } from '@shopify/flash-list';
import { SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { CaretRight } from 'phosphor-react-native/src/icons/CaretRight';
import { Check } from 'phosphor-react-native/src/icons/Check';
import { Export } from 'phosphor-react-native/src/icons/Export';
import { FunnelSimple } from 'phosphor-react-native/src/icons/FunnelSimple';
import { MagnifyingGlass } from 'phosphor-react-native/src/icons/MagnifyingGlass';
import { Receipt } from 'phosphor-react-native/src/icons/Receipt';
import { X } from 'phosphor-react-native/src/icons/X';
import { type KharchaTransaction } from '../../modules/kharcha-engine';
import { Dialog } from '../../src/components/Dialog';
import { ExpressiveEmptyState } from '../../src/components/ExpressiveEmptyState';
import { PressableScale } from '../../src/components/PressableScale';
import { TransactionEditModal } from '../../src/components/TransactionEditModal';
import { TransactionFiltersSheet } from '../../src/components/TransactionFiltersSheet';
import { TransactionRow } from '../../src/components/TransactionRow';
import { UnsortedWalk } from '../../src/components/UnsortedWalk';
import { useKharchaStore } from '../../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../../src/theme/tokens';
import { buildTransactionsCsv } from '../../src/utils/csv';
import { formatDateDefault } from '../../src/utils/dateFormat';
import {
  filterTransactions,
  parseLedgerDateKey,
  sortTransactions,
  type LedgerFilterId,
  type LedgerSortKey,
  reconcileSelectedIds,
} from '../../src/utils/ledgerFilter';
import { buildDayRows, type LedgerDayRow } from '../../src/utils/ledgerDays';
import { computeFilteredTotals } from '../../src/utils/ledgerTotals';
import { formatPaise } from '../../src/utils/money';

const FILTERS = [
  { id: 'all', label: 'All' },
  { id: 'debit', label: 'Debits' },
  { id: 'income', label: 'Income' },
  { id: 'transfer', label: 'Transfers' },
  { id: 'rupay', label: 'RuPay CC' },
  { id: 'lite', label: 'UPI Lite' },
  { id: 'review', label: 'Review' },
  { id: 'unsorted', label: 'Unsorted' },
] as const;

const SORT_ORDER: LedgerSortKey[] = ['newest', 'oldest', 'amountDesc', 'amountAsc', 'name'];

const SORT_LABELS: Record<LedgerSortKey, string> = {
  newest: 'Newest',
  oldest: 'Oldest',
  amountDesc: 'Amount ↓',
  amountAsc: 'Amount ↑',
  name: 'Name A–Z',
};

export default function LedgerScreen() {
  const insets = useSafeAreaInsets();
  const themeMode = useKharchaStore((s) => s.themeMode);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const stealth = useKharchaStore((s) => s.stealth);
  const transactions = useKharchaStore((s) => s.transactions);
  const softDeleteTx = useKharchaStore((s) => s.softDeleteTx);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const hydrated = useKharchaStore((s) => s.hydrated);
  const errorMsg = useKharchaStore((s) => s.errorMsg);
  const hydrate = useKharchaStore((s) => s.hydrate);
  const theme = Palette[themeMode];
  const { filter, category, q, date } = useLocalSearchParams<{ filter?: string; category?: string; q?: string; date?: string }>();
  const [query, setQuery] = useState('');
  const deferredQuery = useDeferredValue(query);
  const [activeFilter, setActiveFilter] = useState<(typeof FILTERS)[number]['id']>('all');
  const [activeCategory, setActiveCategory] = useState<string | null>(null);
  // Wave C C2: calendar deep-link date (local YYYY-MM-DD); null = no date filter.
  const [activeDate, setActiveDate] = useState<string | null>(null);
  const [sortKey, setSortKey] = useState<LedgerSortKey>('newest');
  const [selectedTx, setSelectedTx] = useState<KharchaTransaction | null>(null);
  // Wave C2 C4-call-sites: TxEdit return-focus. Row nodes register per
  // tx id; the tapped row is copied into editTriggerRef at press time.
  const editTriggerRef = useRef<unknown>(null);
  const editRowNodesRef = useRef(new Map<number, unknown>());
  const registerEditRowNode = useCallback((id: number, node: unknown) => {
    if (node) editRowNodesRef.current.set(id, node);
    else editRowNodesRef.current.delete(id);
  }, []);
  const [selectedIds, setSelectedIds] = useState<Set<number>>(new Set());
  const [showWalk, setShowWalk] = useState(false);
  const [confirmBatchDelete, setConfirmBatchDelete] = useState(false);
  const [filtersVisible, setFiltersVisible] = useState(false);
  const [sortMenuVisible, setSortMenuVisible] = useState(false);
  const [showChipScrollHint, setShowChipScrollHint] = useState(false);
  const chipsLayoutWidthRef = useRef(0);
  const chipsContentWidthRef = useRef(0);
  const selectedIdsRef = useRef(selectedIds);
  useEffect(() => {
    selectedIdsRef.current = selectedIds;
  }, [selectedIds]);

  // Selection ref is synced at event time (handlers below) plus the
  // effect above, so the stable renderItem reads the new selection
  // during the extraData recall in the same commit.
  const toggleSelection = useCallback((id: number) => {
    const next = new Set(selectedIdsRef.current);
    if (next.has(id)) next.delete(id);
    else next.add(id);
    selectedIdsRef.current = next;
    setSelectedIds(next);
  }, []);

  // Event-time ref sync (same pattern as toggle): a state-only clear
  // would let the same-commit extraData recall read a stale ref.
  const clearSelection = useCallback(() => {
    selectedIdsRef.current = new Set();
    setSelectedIds(selectedIdsRef.current);
  }, []);

  const enterSelectionMode = useCallback(
    (id: number) => {
      if (hapticsEnabled) Haptics.selectionAsync();
      const next = new Set(selectedIdsRef.current);
      next.add(id);
      selectedIdsRef.current = next;
      setSelectedIds(next);
    },
    [hapticsEnabled]
  );

  const handleRowPress = useCallback(
    (tx: KharchaTransaction) => {
      if (selectedIdsRef.current.size > 0) {
        toggleSelection(tx.id);
      } else {
        editTriggerRef.current = editRowNodesRef.current.get(tx.id) ?? null;
        setSelectedTx(tx);
      }
    },
    [toggleSelection]
  );

  const handleRowLongPress = useCallback(
    (tx: KharchaTransaction) => {
      enterSelectionMode(tx.id);
    },
    [enterSelectionMode]
  );

  // Route-param sync via render adjustment (React docs pattern) instead of
  // effects: applies exactly when a param value changes between renders.
  const [prevFilterParam, setPrevFilterParam] = useState<string | undefined>(undefined);
  if (filter !== prevFilterParam) {
    setPrevFilterParam(filter);
    if (filter && FILTERS.some((f) => f.id === filter)) {
      setActiveFilter(filter as LedgerFilterId);
    }
  }
  const [prevCategoryParam, setPrevCategoryParam] = useState<string | undefined>(undefined);
  if (category !== prevCategoryParam) {
    setPrevCategoryParam(category);
    if (category) {
      setActiveCategory(category);
      setQuery('');
    }
  }
  const [prevQParam, setPrevQParam] = useState<string | undefined>(undefined);
  if (q !== prevQParam) {
    setPrevQParam(q);
    if (q) {
      setQuery(q);
      setActiveCategory(null);
    }
  }
  const [prevDateParam, setPrevDateParam] = useState<string | undefined>(undefined);
  if (date !== prevDateParam) {
    setPrevDateParam(date);
    // Malformed date params are dropped honestly (no restriction) rather
    // than hiding every row behind an unparseable filter.
    setActiveDate(parseLedgerDateKey(date) !== null ? (date ?? null) : null);
  }

  const filtered = useMemo(
    () => filterTransactions(transactions, deferredQuery, activeFilter, activeCategory, activeDate),
    [transactions, deferredQuery, activeFilter, activeCategory, activeDate]
  );
  const sortedFiltered = useMemo(() => sortTransactions(filtered, sortKey), [filtered, sortKey]);
  // Day grouping only reads correctly newest-first; other sorts keep the
  // flat stream (mapped into the same row shape so FlashList has one path).
  const listRows = useMemo<LedgerDayRow<KharchaTransaction>[]>(() => {
    if (sortKey === 'newest') return buildDayRows(sortedFiltered);
    return sortedFiltered.map((tx, idx) => ({ type: 'tx', tx, isFirstInGroup: idx === 0, isLastInGroup: idx === sortedFiltered.length - 1 }));
  }, [sortedFiltered, sortKey]);
  const filteredTotals = useMemo(() => computeFilteredTotals(filtered), [filtered]);
  const [prevFiltered, setPrevFiltered] = useState(filtered);
  if (filtered !== prevFiltered) {
    setPrevFiltered(filtered);
    setSelectedIds((prev) => reconcileSelectedIds(prev, filtered));
  }
  if (selectedIds.size === 0 && confirmBatchDelete) {
    setConfirmBatchDelete(false);
  }

  const chipHintRef = useRef(false);
  const updateChipScrollHint = useCallback((scrollX = 0) => {
    const canScrollMore = chipsContentWidthRef.current - chipsLayoutWidthRef.current - scrollX > 12;
    if (chipHintRef.current !== canScrollMore) {
      chipHintRef.current = canScrollMore;
      setShowChipScrollHint(canScrollMore);
    }
  }, []);

  const keyExtractor = useCallback(
    (item: LedgerDayRow<KharchaTransaction>) => (item.type === 'header' ? item.key : `tx:${item.tx.id}`),
    []
  );

  const getItemType = useCallback(
    (item: LedgerDayRow<KharchaTransaction>) => item.type,
    []
  );

  const handleSplit = useCallback((t: KharchaTransaction) => {
    router.push({
      pathname: '/(tabs)/split',
      params: { amount: String(t.amountPaise / 100), merchant: t.merchant },
    });
  }, []);

  const renderItem = useCallback(
    ({ item }: { item: LedgerDayRow<KharchaTransaction> }) => {
      if (item.type === 'header') {
        const dateLabel = formatDateDefault(item.dateMs, dateFormat) || '—';
        const dayTotal = stealth ? '••••' : formatPaise(item.daySpendPaise);
        return (
          <View style={styles.dayHeader}>
            <Text accessibilityRole="header" numberOfLines={1} style={[Type.sectionTitle, styles.dayHeaderDate, { color: theme.ink2 }]}>
              {dateLabel}
            </Text>
            <Text numberOfLines={1} style={[Type.value, { color: theme.ink2 }]}>
              {dayTotal}
            </Text>
          </View>
        );
      }
      const tx = item.tx;
      const isSelected = selectedIdsRef.current.has(tx.id);
      // Card rounding/divider suppression is per day-group (header or list
      // edge), so each day reads as its own card under its header. Edges are
      // precomputed on the row (M5) -- identical derivation, no listRows dep.
      const isFirstInGroup = item.isFirstInGroup;
      const isLast = item.isLastInGroup;
      return (
        <View
          style={[
            styles.rowWrap,
            {
              backgroundColor: isSelected ? theme.surface2 : theme.surface1,
              borderColor: isSelected ? theme.accent : theme.hairline,
            },
            isFirstInGroup && styles.firstRow,
            isLast && styles.lastRow,
          ]}
        >
          <TransactionRow
            ref={(node) => registerEditRowNode(tx.id, node)}
            tx={tx}
            theme={theme}
            stealth={stealth}
            isLast={isLast}
            selected={isSelected}
            onPress={handleRowPress}
            onLongPress={handleRowLongPress}
            onDelete={softDeleteTx}
            onSplit={handleSplit}
          />
        </View>
      );
    },
    [theme, stealth, dateFormat, softDeleteTx, handleRowPress, handleRowLongPress, handleSplit, registerEditRowNode]
  );

  // Batch-bar space reserved always so selection start does not reflow the
  // list. Clears the docked batch bar (bottom offset + ~66pt bar) and the
  // floating tab capsule beneath it, so the last row rests above both.
  const listBottomPad = Math.max(insets.bottom, 10) + 84 + 66 + 24;
  const hasActiveFilters = query.length > 0 || activeFilter !== 'all' || activeCategory !== null || activeDate !== null;
  const activeDateMs = activeDate ? parseLedgerDateKey(activeDate) : null;
  const activeDateLabel = activeDateMs !== null ? formatDateDefault(activeDateMs, dateFormat) : null;
  const isEmptyLedger = transactions.length === 0;

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top']}>
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : 'height'}
        style={styles.flex}
      >
        <View style={styles.header}>
          <Text accessibilityRole="header" style={[styles.screenTitle, { color: theme.ink }]}>
            Ledger
          </Text>
          <View style={styles.searchWrap}>
            <TextInput
              value={query}
              onChangeText={setQuery}
              placeholder="Search merchant, #tag, UPI ref, or amount"
              placeholderTextColor={theme.ink3}
              accessibilityLabel="Search transactions"
              returnKeyType="search"
              style={[
                styles.searchInput,
                { backgroundColor: theme.surface1, borderColor: theme.hairline, color: theme.ink },
              ]}
            />
            {query.length > 0 ? (
              <PressableScale
                onPress={() => {
                  if (hapticsEnabled) Haptics.selectionAsync();
                  setQuery('');
                  router.setParams({ q: undefined });
                }}
                accessibilityRole="button"
                accessibilityLabel="Clear search"
                hitSlop={6}
                containerStyle={styles.searchClearBtn}
              >
                <X size={16} color={theme.ink3} weight="bold" />
              </PressableScale>
            ) : null}
          </View>
          <View style={styles.chipsWrap}>
            <ScrollView
              horizontal
              showsHorizontalScrollIndicator={false}
              fadingEdgeLength={24}
              scrollEventThrottle={32}
              onLayout={(e) => {
                chipsLayoutWidthRef.current = e.nativeEvent.layout.width;
                updateChipScrollHint(0);
              }}
              onContentSizeChange={(w) => {
                chipsContentWidthRef.current = w;
                updateChipScrollHint(0);
              }}
              onScroll={(e) => {
                updateChipScrollHint(e.nativeEvent.contentOffset.x);
              }}
              style={styles.chipsScroll}
              contentContainerStyle={styles.chips}
            >
            {activeCategory ? (
              <PressableScale
                hitSlop={6}
                onPress={() => {
                  if (hapticsEnabled) Haptics.selectionAsync();
                  setActiveCategory(null);
                  router.setParams({ category: undefined });
                }}
                accessibilityRole="button"
                accessibilityLabel={`Clear category filter ${activeCategory}`}
                style={[
                  styles.chip,
                  styles.categoryChip,
                  {
                    backgroundColor: theme.accentTint,
                    borderColor: theme.accentBorder,
                  },
                ]}
              >
                <Text numberOfLines={1} style={[styles.chipText, { color: theme.accent, maxWidth: 180 }]}>
                  Category: {activeCategory}
                </Text>
                <X size={12} color={theme.accent} weight="bold" />
              </PressableScale>
            ) : null}
            {activeDate && activeDateLabel ? (
              <PressableScale
                hitSlop={6}
                onPress={() => {
                  if (hapticsEnabled) Haptics.selectionAsync();
                  setActiveDate(null);
                  router.setParams({ date: undefined });
                }}
                accessibilityRole="button"
                accessibilityLabel={`Clear date filter ${activeDateLabel}`}
                style={[
                  styles.chip,
                  styles.categoryChip,
                  {
                    backgroundColor: theme.accentTint,
                    borderColor: theme.accentBorder,
                  },
                ]}
              >
                <Text numberOfLines={1} style={[styles.chipText, { color: theme.accent, maxWidth: 180 }]}>
                  {activeDateLabel}
                </Text>
                <X size={12} color={theme.accent} weight="bold" />
              </PressableScale>
            ) : null}
            {FILTERS.map((f) => {
              const selected = activeFilter === f.id;
              return (
                <PressableScale
                  key={f.id}
                  hitSlop={6}
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setActiveFilter(f.id);
                    router.setParams({ filter: f.id === 'all' ? undefined : f.id });
                  }}
                  accessibilityRole="button"
                  accessibilityState={{ selected }}
                  style={[
                    styles.chip,
                    {
                      backgroundColor: selected ? theme.ink : theme.surface1,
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
            </ScrollView>
            {showChipScrollHint ? (
              <View
                pointerEvents="none"
                style={[styles.chipsScrollHint, { backgroundColor: theme.bg }]}
              >
                <CaretRight size={14} color={theme.ink3} weight="bold" />
              </View>
            ) : null}
          </View>
          <View style={styles.metaRow}>
            <Text
              accessibilityRole="header"
              accessibilityLiveRegion="polite"
              numberOfLines={1}
              style={[Type.sectionTitle, styles.countText, { color: theme.ink2 }]}
            >
              {hydrated
                ? `${filtered.length} transaction${filtered.length === 1 ? '' : 's'}`
                : 'Loading…'}
            </Text>
            <View style={styles.metaRight}>
              <PressableScale
                hitSlop={6}
                onPress={() => {
                  if (hapticsEnabled) Haptics.selectionAsync();
                  setFiltersVisible(true);
                }}
                accessibilityRole="button"
                accessibilityLabel="Open filters"
                style={[
                  styles.exportBtn,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline },
                ]}
              >
                <FunnelSimple size={16} color={theme.ink2} weight="bold" />
              </PressableScale>
              <PressableScale
                hitSlop={6}
                onPress={() => {
                  if (hapticsEnabled) Haptics.selectionAsync();
                  setSortMenuVisible(true);
                }}
                accessibilityRole="button"
                accessibilityLabel={`Sort order, currently ${SORT_LABELS[sortKey]}. Tap to change.`}
                style={[
                  styles.sortBtn,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline },
                ]}
              >
                <Text numberOfLines={1} style={[styles.chipText, { color: theme.ink2 }]}>
                  Sort: {SORT_LABELS[sortKey]}
                </Text>
                <CaretRight size={12} color={theme.ink3} weight="bold" />
              </PressableScale>
              <PressableScale
                disabled={filtered.length === 0}
                onPress={async () => {
                  if (hapticsEnabled) Haptics.selectionAsync();
                  try {
                    await Share.share({
                      message: buildTransactionsCsv(sortedFiltered),
                      title: 'kharcha-export.csv',
                    });
                  } catch {
                    // Ignore cancelled or failed share sheet
                  }
                }}
                accessibilityLabel="Export filtered transactions as CSV"
                accessibilityRole="button"
                accessibilityState={{ disabled: filtered.length === 0 }}
                hitSlop={8}
                style={[
                  styles.exportBtn,
                  {
                    backgroundColor: filtered.length === 0 ? theme.surface3 : theme.surface1,
                    borderColor: theme.hairline,
                  },
                ]}
              >
                <Export size={14} color={filtered.length === 0 ? theme.ink3 : theme.ink2} weight="bold" />
              </PressableScale>
            </View>
          </View>
          {hasActiveFilters && filtered.length > 0 ? (
            <Text style={[styles.totalsText, { color: theme.ink2 }]}>
              Spent {stealth ? '••••' : formatPaise(filteredTotals.spentPaise)} · Income +{stealth ? '••••' : formatPaise(filteredTotals.incomePaise)}
            </Text>
          ) : null}
          {activeFilter === 'review' || activeFilter === 'unsorted' ? (
            <PressableScale
              onPress={() => setShowWalk(true)}
              accessibilityRole="button"
              accessibilityLabel="Open categorize walk"
              hitSlop={6}
              style={[styles.walkBtn, { borderColor: theme.hairline, backgroundColor: theme.surface1 }]}
            >
              <Text style={[styles.chipText, { color: theme.accent }]}>Categorize walk ›</Text>
            </PressableScale>
          ) : null}
        </View>
        {hydrated && errorMsg ? (
          <View style={[styles.errorBanner, { backgroundColor: theme.warnTint, borderColor: theme.warn }]}>
            <Text accessibilityRole="alert" style={[styles.errorBannerText, { color: theme.warn }]}>
              {errorMsg}
            </Text>
            <PressableScale
              onPress={() => void hydrate()}
              accessibilityRole="button"
              accessibilityLabel="Retry loading transactions"
              hitSlop={6}
              style={styles.errorRetryBtn}
            >
              <Text style={[styles.errorRetryText, { color: theme.warn }]}>Retry</Text>
            </PressableScale>
          </View>
        ) : null}

        <FlashList
          data={listRows}
          extraData={selectedIds}
          keyExtractor={keyExtractor}
          getItemType={getItemType}
          drawDistance={800}
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={[styles.listContent, { paddingBottom: listBottomPad }]}
          renderItem={renderItem}
          ListEmptyComponent={
            hydrated ? (
            <ExpressiveEmptyState
              theme={theme}
              icon={
                hasActiveFilters ? (
                  <MagnifyingGlass size={32} color={theme.ink3} weight="duotone" />
                ) : (
                  <Receipt size={32} color={theme.ink3} weight="duotone" />
                )
              }
              title={isEmptyLedger ? 'No transactions yet' : 'No matching transactions'}
              subtitle={
                hasActiveFilters
                  ? 'Try adjusting your search or clearing active filters.'
                  : isEmptyLedger
                    ? 'Import SMS to see your ledger, or add an expense on Pulse.'
                    : undefined
              }
              actionLabel={
                hasActiveFilters
                  ? 'Clear filters'
                  : isEmptyLedger
                    ? 'Scan SMS inbox'
                    : undefined
              }
              onAction={
                hasActiveFilters
                  ? () => {
                      if (hapticsEnabled) Haptics.selectionAsync();
                      setQuery('');
                      setActiveFilter('all');
                      setActiveCategory(null);
                      setActiveDate(null);
                      router.setParams({ filter: undefined, category: undefined, q: undefined, date: undefined });
                    }
                  : isEmptyLedger
                    ? () => {
                        if (hapticsEnabled) Haptics.selectionAsync();
                        router.push('/settings-sms-checkup' as Parameters<typeof router.push>[0]);
                      }
                    : undefined
              }
            />
            ) : null
          }
        />
      </KeyboardAvoidingView>
      {selectedIds.size > 0 ? (
        <View
          style={[
            styles.batchBar,
            {
              bottom: Math.max(insets.bottom, 10) + 84,
              backgroundColor: theme.surface2,
              borderColor: theme.hairlineStrong,
            },
          ]}
        >
          <Text style={[styles.batchCount, { color: theme.ink }]}>
            {selectedIds.size} selected
          </Text>
          <View style={styles.batchActions}>
            <PressableScale
              onPress={() => setConfirmBatchDelete(true)}
              accessibilityRole="button"
              accessibilityLabel={`Delete ${selectedIds.size} selected transactions`}
              style={[styles.batchBtn, { backgroundColor: theme.spendOver }]}
            >
              <Text style={[styles.batchBtnText, { color: theme.spendOverInk }]}>Delete</Text>
            </PressableScale>
            <PressableScale
              onPress={clearSelection}
              accessibilityRole="button"
              accessibilityLabel="Cancel selection"
              style={[styles.batchBtn, { backgroundColor: theme.surface3, borderColor: theme.hairline, borderWidth: 1 }]}
            >
              <Text style={[styles.batchBtnText, { color: theme.ink }]}>Cancel</Text>
            </PressableScale>
          </View>
        </View>
      ) : null}
      {/* C1: conditional mounts (memo10 P1-4) — sheets mount only while
          open; their internal close animations call onClose only after
          finishing, so unmounting on the flipped state is safe. */}
      {selectedTx && (
        <TransactionEditModal tx={selectedTx} onClose={() => setSelectedTx(null)} restoreFocusTo={editTriggerRef} />
      )}
      {showWalk && <UnsortedWalk visible={showWalk} onClose={() => setShowWalk(false)} />}
      {filtersVisible && (
        <TransactionFiltersSheet
          visible={filtersVisible}
          onClose={() => setFiltersVisible(false)}
          activeFilter={activeFilter}
          activeCategory={activeCategory}
          transactions={transactions}
          searchQuery={deferredQuery}
          onApply={(filterId, category) => {
            setActiveFilter(filterId);
            setActiveCategory(category);
            router.setParams({
              filter: filterId === 'all' ? undefined : filterId,
              category: category ?? undefined,
            });
          }}
        />
      )}
      {sortMenuVisible && (
        <Dialog
          visible={sortMenuVisible}
          onRequestClose={() => setSortMenuVisible(false)}
          dismissAccessibilityLabel="Close sort options"
          title="Sort transactions"
        >
          {SORT_ORDER.map((key) => {
            const selected = key === sortKey;
            return (
              <PressableScale
                key={key}
                hitSlop={6}
                onPress={() => {
                  if (hapticsEnabled) Haptics.selectionAsync();
                  setSortKey(key);
                  setSortMenuVisible(false);
                }}
                accessibilityRole="button"
                accessibilityLabel={`Sort by ${SORT_LABELS[key]}`}
                accessibilityState={{ selected }}
                style={[
                  styles.sortOption,
                  { borderColor: theme.hairline, backgroundColor: selected ? theme.surface3 : theme.surface1 },
                ]}
              >
                <Text style={[styles.chipText, styles.sortOptionText, { color: selected ? theme.ink : theme.ink2 }]}>
                  {SORT_LABELS[key]}
                </Text>
                {selected ? <Check size={16} color={theme.accent} weight="bold" /> : null}
              </PressableScale>
            );
          })}
        </Dialog>
      )}
      {confirmBatchDelete && selectedIds.size > 0 && (
        <Dialog
          visible={confirmBatchDelete}
          onRequestClose={() => setConfirmBatchDelete(false)}
          dismissAccessibilityLabel="Cancel batch delete"
          destructive
          title="Delete transactions?"
        >
          <Text style={[Type.body, styles.modalBody, { color: theme.ink2 }]}>
            Delete {selectedIds.size} selected transaction{selectedIds.size === 1 ? '' : 's'}? You can undo from the toast.
          </Text>
          <View style={styles.modalActions}>
            <PressableScale
              onPress={() => setConfirmBatchDelete(false)}
              accessibilityRole="button"
              accessibilityLabel="Cancel delete"
              style={styles.modalCancelBtn}
            >
              <Text style={[styles.modalBtnText, { color: theme.ink3 }]}>Cancel</Text>
            </PressableScale>
            <PressableScale
              onPress={async () => {
                setConfirmBatchDelete(false);
                const ids = Array.from(selectedIds);
                await Promise.allSettled(ids.map((id) => softDeleteTx(id)));
                if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Warning);
                clearSelection();
              }}
              accessibilityRole="button"
              accessibilityLabel="Confirm delete selected transactions"
              style={[styles.modalDeleteBtn, { backgroundColor: theme.spendOver }]}
            >
              <Text style={[styles.modalBtnText, { color: theme.spendOverInk }]}>Delete</Text>
            </PressableScale>
          </View>
        </Dialog>
      )}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  flex: { flex: 1 },
  header: { paddingHorizontal: Space[5], paddingTop: Space[3] },
  screenTitle: { fontSize: 22, fontFamily: AlloFont.bold, letterSpacing: -0.4, marginBottom: 10 },
  searchWrap: { position: 'relative', justifyContent: 'center', marginBottom: 10 },
  searchInput: { minHeight: 46, borderRadius: Radius.md, borderWidth: 1, paddingLeft: 14, paddingRight: 40, fontSize: 14 },
  // C6: 44dp visual floor (WCAG AAA; see touchTarget48Invariants waiver registry).
  searchClearBtn: { position: 'absolute', right: 6, width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },
  batchBar: {
    position: 'absolute',
    left: Space[5],
    right: Space[5],
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 14,
    paddingVertical: 10,
    borderRadius: Radius.md,
    borderWidth: 1,
  },
  batchCount: { fontSize: 13, fontFamily: AlloFont.bold, lineHeight: 17, fontVariant: ['tabular-nums'] },
  batchActions: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  batchBtn: { minHeight: 44, justifyContent: 'center', paddingHorizontal: 12, paddingVertical: 8, borderRadius: Radius.sm },
  batchBtnText: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16 },
  chipsWrap: { position: 'relative', justifyContent: 'center' },
  chipsScroll: { marginHorizontal: -Space[5] },
  chipsScrollHint: {
    position: 'absolute',
    right: -Space[5],
    top: 0,
    bottom: 12,
    width: 26,
    alignItems: 'center',
    justifyContent: 'center',
    opacity: 0.9,
  },
  chips: { gap: 8, paddingHorizontal: Space[5], paddingBottom: 12 },
  chip: { minHeight: 44, paddingHorizontal: 14, borderRadius: Radius.pill, borderWidth: 1, justifyContent: 'center' },
  categoryChip: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  chipText: { fontSize: 12, fontFamily: AlloFont.semiBold },
  metaRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 8 },
  metaRight: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  exportBtn: { width: 44, height: 44, borderRadius: 22, borderWidth: 1, alignItems: 'center', justifyContent: 'center' },
  countText: { fontSize: 12, fontFamily: AlloFont.semiBold, fontVariant: ['tabular-nums'] },
  errorBanner: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: 12, marginHorizontal: Space[5], marginBottom: 8, paddingHorizontal: 14, paddingVertical: 10, borderRadius: Radius.md, borderWidth: 1 },
  errorBannerText: { flex: 1, fontSize: 12, fontFamily: AlloFont.semiBold, lineHeight: 16 },
  errorRetryBtn: { minHeight: 44, minWidth: 44, paddingHorizontal: 12, justifyContent: 'center', alignItems: 'center' },
  errorRetryText: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16 },
  sortBtn: { minHeight: 44, paddingHorizontal: 12, borderRadius: Radius.pill, borderWidth: 1, flexDirection: 'row', alignItems: 'center', gap: 6, justifyContent: 'center' },
  sortOption: { minHeight: 44, paddingHorizontal: 14, borderRadius: Radius.md, borderWidth: 1, flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', marginBottom: 8 },
  sortOptionText: { fontSize: 13 },
  totalsText: { fontSize: 12, fontFamily: AlloFont.semiBold, fontVariant: ['tabular-nums'], marginBottom: 8 },
  walkBtn: { minHeight: 44, paddingHorizontal: 14, borderRadius: Radius.pill, borderWidth: 1, justifyContent: 'center', alignSelf: 'flex-start', marginBottom: 8 },
  listContent: { paddingHorizontal: Space[5] },
  rowWrap: { borderLeftWidth: 1, borderRightWidth: 1 },
  firstRow: { borderTopWidth: 1, borderTopLeftRadius: Radius.lg, borderTopRightRadius: Radius.lg, overflow: 'hidden' },
  lastRow: { borderBottomWidth: 1, borderBottomLeftRadius: Radius.lg, borderBottomRightRadius: Radius.lg, overflow: 'hidden' },
  dayHeader: { flexDirection: 'row', alignItems: 'baseline', justifyContent: 'space-between', paddingHorizontal: 4, paddingTop: 14, paddingBottom: 6 },
  dayHeaderDate: { fontVariant: ['tabular-nums'] },
  modalBody: { marginBottom: 16 },
  modalActions: { flexDirection: 'row', justifyContent: 'flex-end', alignItems: 'center', gap: 12 },
  modalCancelBtn: { minHeight: 44, minWidth: 44, paddingHorizontal: 12, justifyContent: 'center', alignItems: 'center' },
  modalDeleteBtn: { minHeight: 44, paddingHorizontal: 18, borderRadius: Radius.pill, justifyContent: 'center', alignItems: 'center' },
  modalBtnText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
});
