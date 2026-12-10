import React, { useMemo } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Type } from '../theme/tokens';
import type { CategoryBreakdownRow } from '../utils/breakdown';
import { formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

export interface WhereItWentListProps {
  rows: CategoryBreakdownRow[];
  totalPaise: number;
  onSelectCategory: (category: string) => void;
  /** Aggregate-row tap receives every remaining category key (rows past the top 6). */
  onSelectOthers?: (categories: string[]) => void;
  /** Explicit calendar-period label (e.g. "December 2026"). */
  periodLabel?: string;
}

const TOP_COUNT = 6;
const STEALTH_MASK = '••••';
const MINOR_BAR_MIN_WIDTH = 2;

/** Floored share via BigInt, mirroring buildCategoryBreakdown (never sums above 100 per row). */
function flooredShare(spendPaise: number, totalPaise: number): number {
  if (!Number.isSafeInteger(spendPaise) || !Number.isSafeInteger(totalPaise) || totalPaise <= 0) return 0;
  return Number((BigInt(spendPaise) * 100n) / BigInt(totalPaise));
}

/**
 * "Where it went" — this-period category spend, largest first.
 * Top 6 rows render individually; any remainder folds into one
 * "Everything else" row whose spend/counts are summed and whose share
 * is recomputed floored from that aggregate (not summed floored shares).
 * The 'Other' bucket is labelled "Uncategorised" — flagged, never hidden.
 * Zero-share (floored) rows with spend > 0 keep a 2px bar so the spend
 * stays visible; the "%" text carries the exact floored share.
 * Empty rows render null — the caller mounts this conditionally by data.
 */
export function WhereItWentList({ rows, totalPaise, onSelectCategory, onSelectOthers, periodLabel }: WhereItWentListProps) {
  const stealth = useKharchaStore((s) => s.stealth);
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];
  const masked = (paise: number) => (stealth ? STEALTH_MASK : formatPaise(paise));

  const displayRows = useMemo(() => {
    const toDisplayRow = (row: CategoryBreakdownRow) => ({
      key: row.category,
      label: row.isUncategorized || row.category === 'Other' ? 'Uncategorised' : row.category,
      spendPaise: row.spendPaise,
      sharePct: Math.min(100, row.sharePctFloored),
      txCount: row.txCount,
      onPress: () => onSelectCategory(row.category),
      tappable: true,
    });
    const top = rows.slice(0, TOP_COUNT);
    // Reserve the uncategorised bucket as its own visible row even when it
    // falls past the top 6; exclude it from the aggregate (no double-count).
    const uncatIndex = rows.findIndex((row) => row.isUncategorized || row.category === 'Other');
    const reservedRow =
      uncatIndex >= TOP_COUNT ? rows[uncatIndex] : undefined;
    const aggregateRows = rows
      .slice(TOP_COUNT)
      .filter((row) => row !== reservedRow);
    const list = top.map(toDisplayRow);
    if (reservedRow) list.push(toDisplayRow(reservedRow));
    if (aggregateRows.length > 0) {
      const spendPaise = aggregateRows.reduce((sum, row) => sum + row.spendPaise, 0);
      const txCount = aggregateRows.reduce((sum, row) => sum + row.txCount, 0);
      const categories = aggregateRows.map((row) => row.category);
      list.push({
        key: '__everything_else__',
        label: 'Everything else',
        spendPaise,
        sharePct: Math.min(100, flooredShare(spendPaise, totalPaise)),
        txCount,
        onPress: () => onSelectOthers?.(categories),
        tappable: onSelectOthers !== undefined,
      });
    }
    return list;
  }, [rows, totalPaise, onSelectCategory, onSelectOthers]);

  if (rows.length === 0) return null;

  const amountForLabel = (paise: number) => (stealth ? 'hidden amount' : formatPaise(paise));

  return (
    <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
      <View style={styles.cardHead}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
          Where it went
        </Text>
        <Text style={[styles.subLabel, { color: theme.ink3 }]}>{masked(totalPaise)}</Text>
      </View>
      {displayRows.map((row, idx) => (
        <PressableScale
          key={row.key}
          hitSlop={0}
          disabled={!row.tappable}
          onPress={row.onPress}
          accessibilityRole="button"
          accessibilityLabel={`${row.label}, ${amountForLabel(row.spendPaise)}, ${row.sharePct} percent, ${row.txCount} transactions. Show transactions.`}
          accessibilityState={{ disabled: !row.tappable }}
          style={[
            styles.row,
            idx > 0 && { borderTopWidth: StyleSheet.hairlineWidth, borderTopColor: theme.hairline },
          ]}
        >
          <View style={styles.rowHead}>
            <Text numberOfLines={1} ellipsizeMode="middle" style={[styles.rowLabel, { color: theme.ink }]}>
              {row.label}
            </Text>
            <Text style={[styles.rowAmount, { color: theme.ink }]}>{masked(row.spendPaise)}</Text>
          </View>
          <View style={styles.barRow}>
            <View style={[styles.track, { backgroundColor: theme.surface2 }]}>
              <View
                style={[
                  styles.fill,
                  {
                    backgroundColor: theme.accent,
                    width: `${row.sharePct}%`,
                    minWidth: row.spendPaise > 0 ? MINOR_BAR_MIN_WIDTH : 0,
                  },
                ]}
              />
            </View>
            <Text style={[styles.pct, { color: theme.ink3 }]}>{row.sharePct}%</Text>
          </View>
        </PressableScale>
      ))}
      <Text style={[Type.rowSub, styles.footnote, { color: theme.ink3 }]}>
        {periodLabel ? `${periodLabel} so far` : 'This month so far'}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    borderRadius: Radius.lg,
    borderWidth: 1,
    padding: 16,
    marginBottom: 18,
  },
  cardHead: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'baseline',
    marginBottom: 6,
  },
  subLabel: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
  },
  row: {
    minHeight: 44,
    paddingVertical: 9,
    justifyContent: 'center',
    gap: 6,
  },
  rowHead: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'baseline',
    gap: 12,
  },
  rowLabel: {
    fontSize: 13,
    fontFamily: AlloFont.medium,
    flexShrink: 1,
  },
  rowAmount: {
    fontSize: 13,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
  },
  barRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
  },
  track: {
    flex: 1,
    height: 6,
    borderRadius: Radius.pill,
    overflow: 'hidden',
  },
  fill: {
    height: '100%',
    borderRadius: Radius.pill,
  },
  pct: {
    width: 36,
    textAlign: 'right',
    fontSize: 12,
    fontFamily: AlloFont.bold,
    lineHeight: 16,
    fontVariant: ['tabular-nums'],
  },
  footnote: {
    marginTop: 8,
  },
});
