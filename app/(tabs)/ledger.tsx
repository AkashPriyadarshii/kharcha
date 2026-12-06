import React, { useCallback, useDeferredValue, useMemo, useState } from 'react';
import { KeyboardAvoidingView, Platform, ScrollView, Share, StyleSheet, Text, TextInput, View } from 'react-native';
import { FlashList } from '@shopify/flash-list';
import { SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { Export } from 'phosphor-react-native';
import { type KharchaTransaction } from '../../modules/kharcha-engine';
import { PressableScale } from '../../src/components/PressableScale';
import { TransactionEditModal } from '../../src/components/TransactionEditModal';
import { TransactionRow } from '../../src/components/TransactionRow';
import { useKharchaStore } from '../../src/store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../../src/theme/tokens';
import { buildTransactionsCsv } from '../../src/utils/csv';

const FILTERS = [
  { id: 'all', label: 'All' },
  { id: 'debit', label: 'Debits' },
  { id: 'income', label: 'Income' },
  { id: 'transfer', label: 'Transfers' },
  { id: 'rupay', label: 'RuPay CC' },
  { id: 'lite', label: 'UPI Lite' },
  { id: 'review', label: 'Review' },
] as const;

export default function LedgerScreen() {
  const insets = useSafeAreaInsets();
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const transactions = useKharchaStore((s) => s.transactions);
  const softDeleteTx = useKharchaStore((s) => s.softDeleteTx);
  const theme = Palette[themeMode];
  const [query, setQuery] = useState('');
  const deferredQuery = useDeferredValue(query);
  const [activeFilter, setActiveFilter] = useState<(typeof FILTERS)[number]['id']>('all');
  const [selectedTx, setSelectedTx] = useState<KharchaTransaction | null>(null);

  const filtered = useMemo(() => {
    const tokens = deferredQuery.trim().toLowerCase().split(/\s+/).filter(Boolean);
    return transactions.filter((t) => {
      if (activeFilter === 'debit' && t.isIncome) return false;
      if (activeFilter === 'income' && !t.isIncome) return false;
      if (activeFilter === 'transfer' && t.category !== 'Transfer') return false;
      if (activeFilter === 'rupay' && t.paymentMethod !== 'RUPAY_CC') return false;
      if (activeFilter === 'lite' && t.paymentMethod !== 'UPI_LITE') return false;
      if (activeFilter === 'review' && !t.needsReview) return false;
      if (tokens.length === 0) return true;
      const amt = (t.amountPaise / 100).toString();
      const hay = `${t.merchant} ${t.category} ${t.note ?? ''} ${t.upiRef ?? ''} ${amt}`.toLowerCase();
      return tokens.every((tok) => hay.includes(tok));
    });
  }, [transactions, deferredQuery, activeFilter]);

  const keyExtractor = useCallback((item: KharchaTransaction) => String(item.id), []);

  const renderItem = useCallback(
    ({ item, index }: { item: KharchaTransaction; index: number }) => (
      <View
        style={[
          styles.rowWrap,
          { backgroundColor: theme.surface1, borderColor: theme.hairline },
          index === 0 && styles.firstRow,
        ]}
      >
        <TransactionRow
          tx={item}
          theme={theme}
          stealth={stealth}
          isLast={false}
          onPress={setSelectedTx}
          onDelete={softDeleteTx}
        />
      </View>
    ),
    [theme, stealth, softDeleteTx]
  );

  const listBottomPad = Math.max(insets.bottom, 10) + 96;

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top']}>
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : 'height'}
        style={styles.flex}
      >
        <View style={styles.header}>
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
          <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.chips}>
            {FILTERS.map((f) => {
              const selected = activeFilter === f.id;
              return (
                <PressableScale
                  key={f.id}
                  hitSlop={6}
                  onPress={() => {
                    Haptics.selectionAsync();
                    setActiveFilter(f.id);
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
          <View style={styles.metaRow}>
            <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>Transactions</Text>
            <View style={styles.metaRight}>
              <Text style={[styles.countText, { color: theme.ink3 }]}>{filtered.length}</Text>
              <PressableScale
                onPress={() => {
                  Haptics.selectionAsync();
                  Share.share({
                    message: buildTransactionsCsv(filtered),
                    title: 'kharcha-export.csv',
                  });
                }}
                accessibilityLabel="Export filtered transactions as CSV"
                accessibilityRole="button"
                hitSlop={8}
                style={[styles.exportBtn, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
              >
                <Export size={14} color={theme.ink2} weight="bold" />
              </PressableScale>
            </View>
          </View>
        </View>

        <FlashList
          data={filtered}
          keyExtractor={keyExtractor}
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={[styles.listContent, { paddingBottom: listBottomPad }]}
          renderItem={renderItem}
          ListEmptyComponent={
            <View style={[styles.emptyBox, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
              <Text style={[styles.emptyText, { color: theme.ink2 }]}>
                {transactions.length === 0 ? 'No transactions yet' : 'No matching transactions'}
              </Text>
              {query.length > 0 || activeFilter !== 'all' ? (
                <PressableScale
                  onPress={() => {
                    Haptics.selectionAsync();
                    setQuery('');
                    setActiveFilter('all');
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Clear filters"
                  style={[styles.clearBtn, { backgroundColor: theme.surface2, borderColor: theme.hairlineStrong }]}
                >
                  <Text style={[styles.clearBtnText, { color: theme.ink }]}>Clear filters</Text>
                </PressableScale>
              ) : null}
            </View>
          }
        />
      </KeyboardAvoidingView>
      <TransactionEditModal tx={selectedTx} onClose={() => setSelectedTx(null)} />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  flex: { flex: 1 },
  header: { paddingHorizontal: Space[5], paddingTop: Space[3] },
  searchInput: { minHeight: 46, borderRadius: Radius.md, borderWidth: 1, paddingHorizontal: 14, fontSize: 14, marginBottom: 10 },
  chips: { gap: 8, paddingBottom: 12 },
  chip: { minHeight: 38, paddingHorizontal: 14, borderRadius: Radius.pill, borderWidth: 1, justifyContent: 'center' },
  chipText: { fontSize: 12, fontWeight: '600' },
  metaRow: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 8 },
  metaRight: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  exportBtn: { width: 36, height: 36, borderRadius: Radius.sm, borderWidth: 1, alignItems: 'center', justifyContent: 'center' },
  countText: { fontSize: 12, fontWeight: '600', fontVariant: ['tabular-nums'] },
  listContent: { paddingHorizontal: Space[5] },
  rowWrap: { borderLeftWidth: 1, borderRightWidth: 1 },
  firstRow: { borderTopWidth: 1, borderTopLeftRadius: Radius.lg, borderTopRightRadius: Radius.lg },
  lastRow: { borderBottomWidth: 1, borderBottomLeftRadius: Radius.lg, borderBottomRightRadius: Radius.lg },
  emptyBox: { padding: 24, borderRadius: Radius.lg, borderWidth: 1, alignItems: 'center', gap: 12 },
  emptyText: { fontSize: 13 },
  clearBtn: { minHeight: 44, paddingHorizontal: 14, paddingVertical: 8, borderRadius: Radius.pill, borderWidth: 1, justifyContent: 'center' },
  clearBtnText: { fontSize: 12, fontWeight: '600' },
});
