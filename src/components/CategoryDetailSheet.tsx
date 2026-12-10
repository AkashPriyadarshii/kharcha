import React, { useMemo } from 'react';
import { Modal, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { X } from 'phosphor-react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { formatDateDefault } from '../utils/dateFormat';
import { formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

/**
 * Minimal structural tx for the drill-down. Breakdown's TxLike carries
 * no id/merchant, so the sheet defines the fields it actually renders;
 * store transactions (KharchaTransaction, numeric id) satisfy this.
 */
export interface CategoryDetailTx {
  id: number;
  merchant?: string | null;
  category: string;
  amountPaise: number;
  timestampMs: number;
}

export interface CategoryDetailSheetProps {
  visible: boolean;
  title: string;
  /** Already filtered by the caller to the selected category(ies). */
  transactions: readonly CategoryDetailTx[];
  onClose: () => void;
  onOpenTransaction: (txId: number) => void;
}

const STEALTH_MASK = '••••';

function displayCategory(category: string): string {
  const trimmed = typeof category === 'string' ? category.trim() : '';
  return trimmed === '' || trimmed === 'Other' ? 'Uncategorised' : trimmed;
}

/**
 * Drill-down sheet listing the actual transactions behind a category
 * total. The sheet sorts newest-first (timestampMs desc, id desc as
 * tiebreak) regardless of caller order. Amounts masked under stealth
 * in header total and every row. Tapping a row opens that transaction
 * via onOpenTransaction, then closes the sheet (onClose).
 */
export function CategoryDetailSheet({
  visible,
  title,
  transactions,
  onClose,
  onOpenTransaction,
}: CategoryDetailSheetProps) {
  const stealth = useKharchaStore((s) => s.stealth);
  const themeMode = useKharchaStore((s) => s.themeMode);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const resolveMerchantAlias = useKharchaStore((s) => s.resolveMerchantAlias);
  // Resolver reads live state; subscribe to the map so learned aliases refresh.
  useKharchaStore((s) => s.merchantAliases);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();
  const masked = (paise: number) => (stealth ? STEALTH_MASK : formatPaise(paise));

  const sorted = useMemo(
    () =>
      [...transactions].sort((a, b) => {
        const byTs = Number.isFinite(a.timestampMs) && Number.isFinite(b.timestampMs) ? b.timestampMs - a.timestampMs : 0;
        return byTs !== 0 ? byTs : b.id - a.id;
      }),
    [transactions],
  );
  const totalPaise = useMemo(() => sorted.reduce((sum, tx) => sum + tx.amountPaise, 0), [sorted]);

  const handleRowPress = (txId: number) => {
    onOpenTransaction(txId);
    onClose();
  };

  return (
    <Modal visible={visible} transparent animationType="fade" statusBarTranslucent onRequestClose={onClose}>
      <View style={styles.backdropWrap}>
        <Pressable
          style={[StyleSheet.absoluteFill, { backgroundColor: theme.backdrop }]}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Dismiss category transactions"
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
            <View style={styles.headerInfo}>
              <Text accessibilityRole="header" numberOfLines={1} ellipsizeMode="middle" style={[Type.sectionTitle, { color: theme.ink2 }]}>
                {title}
              </Text>
              <Text style={[styles.headerMeta, { color: theme.ink3 }]}>
                {masked(totalPaise)} · {sorted.length} transaction{sorted.length === 1 ? '' : 's'}
              </Text>
            </View>
            <PressableScale
              onPress={onClose}
              hitSlop={6}
              accessibilityRole="button"
              accessibilityLabel="Close category transactions"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>
          {sorted.length === 0 ? (
            <Text style={[Type.rowSub, styles.empty, { color: theme.ink3 }]}>No transactions</Text>
          ) : (
            <ScrollView
              overScrollMode="never"
              bounces={false}
              showsVerticalScrollIndicator={false}
              contentContainerStyle={styles.listContent}
            >
              {sorted.map((tx, idx) => {
                const merchant = typeof tx.merchant === 'string' ? tx.merchant.trim() : '';
                const aliasedMerchant = merchant !== '' ? resolveMerchantAlias(merchant) : null;
                const primary = aliasedMerchant ?? (merchant !== '' ? merchant : displayCategory(tx.category));
                const date = Number.isFinite(tx.timestampMs) ? formatDateDefault(tx.timestampMs, dateFormat) : '';
                return (
                  <PressableScale
                    key={tx.id}
                    hitSlop={0}
                    onPress={() => handleRowPress(tx.id)}
                    accessibilityRole="button"
                    accessibilityLabel={`Edit ${primary}${aliasedMerchant && aliasedMerchant !== merchant ? `, ${merchant}` : ''}, ${date}, ${stealth ? 'hidden amount' : formatPaise(tx.amountPaise)}`}
                    style={[
                      styles.row,
                      idx > 0 && { borderTopWidth: StyleSheet.hairlineWidth, borderTopColor: theme.hairline },
                    ]}
                  >
                    <View style={styles.rowInfo}>
                      <Text numberOfLines={1} ellipsizeMode="middle" style={[Type.rowTitle, { color: theme.ink }]}>
                        {primary}
                      </Text>
                      <Text numberOfLines={1} style={[Type.rowSub, { color: theme.ink2 }]}>
                        {date}
                      </Text>
                    </View>
                    <Text style={[Type.amount, styles.rowAmount, { color: theme.ink }]}>{masked(tx.amountPaise)}</Text>
                  </PressableScale>
                );
              })}
            </ScrollView>
          )}
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdropWrap: {
    flex: 1,
    justifyContent: 'flex-end',
  },
  sheet: {
    maxHeight: '85%',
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
    alignItems: 'flex-start',
    gap: 12,
    marginBottom: 10,
  },
  headerInfo: {
    flex: 1,
  },
  headerMeta: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
    marginTop: 2,
  },
  closeBtn: {
    width: 40,
    height: 40,
    borderRadius: 20,
    alignItems: 'center',
    justifyContent: 'center',
  },
  empty: {
    textAlign: 'center',
    paddingVertical: 24,
  },
  listContent: {
    paddingBottom: Space[2],
  },
  row: {
    minHeight: 44,
    paddingVertical: 10,
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: 12,
  },
  rowInfo: {
    flex: 1,
  },
  rowAmount: {
    textAlign: 'right',
  },
});
