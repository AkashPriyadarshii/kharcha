import React, { useMemo } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import Svg, { Circle } from 'react-native-svg';
import { ShareNetwork } from 'phosphor-react-native';
import { ExpressiveEmptyState } from './ExpressiveEmptyState';
import { PressableScale } from './PressableScale';
import { AlloFont, Radius, Type, type ThemeTokens } from '../theme/tokens';
import { formatPaise, formatPaiseWhole } from '../utils/money';

/** One donut slice, precomputed by the caller (amount, share %, colour). */
export interface InsightsDonutRow {
  category: string;
  amountPaise: number;
  pct: number;
  color: string;
}

export type InsightsDonutPeriodKey = '7d' | '30d' | '1y';

export interface InsightsDonutPeriodOption {
  key: InsightsDonutPeriodKey;
  label: string;
}

/**
 * Spend Breakdown donut card, extracted from the insights header so the
 * 400-line header memo no longer rebuilds this subtree on unrelated
 * state changes. Presentational only: rows arrive precomputed (share %
 * and ring colour resolved by the caller) and every action is a stable
 * callback, so React.memo skips re-renders when nothing here changed.
 * `theme` is the palette subset this card reads; callers pass the full
 * (stable-identity) ThemeTokens object.
 */
export interface InsightsDonutCardProps {
  rows: InsightsDonutRow[];
  grandTotalPaise: number;
  selectedCategory: string | null;
  onSelectCategory: (category: string) => void;
  stealth: boolean;
  theme: Pick<
    ThemeTokens,
    | 'surface1'
    | 'surface2'
    | 'hairline'
    | 'ink'
    | 'ink2'
    | 'ink3'
    | 'accent'
    | 'accentInk'
    | 'accentTint'
    | 'accentBorder'
  >;
  /** Trailing-window label, e.g. 'Last 30 days · 10 Nov – 10 Dec 2026'. */
  periodLabel: string;
  /** Footnote under the title, e.g. 'Trailing Month · last 30 days'. */
  trailingLabel: string;
  period: InsightsDonutPeriodKey;
  periodOptions: readonly InsightsDonutPeriodOption[];
  onPeriodChange: (key: InsightsDonutPeriodKey) => void;
  shareCardAvailable: boolean;
  shareCardLabel: string;
  onSharePress: () => void;
  onScanPress: () => void;
}

const DONUT_RADIUS = 42;
const DONUT_CIRC = 2 * Math.PI * DONUT_RADIUS;

export const InsightsDonutCard = React.memo(function InsightsDonutCard({
  rows,
  grandTotalPaise,
  selectedCategory,
  onSelectCategory,
  stealth,
  theme,
  periodLabel,
  trailingLabel,
  period,
  periodOptions,
  onPeriodChange,
  shareCardAvailable,
  shareCardLabel,
  onSharePress,
  onScanPress,
}: InsightsDonutCardProps) {
  const donutSegments = useMemo(
    () =>
      rows.reduce<{ cat: string; dash: number; offset: number }[]>((acc, row) => {
        const frac = grandTotalPaise > 0 ? row.amountPaise / grandTotalPaise : 0;
        const dash = frac * DONUT_CIRC;
        const prev = acc[acc.length - 1];
        const segOffset = prev ? prev.offset + prev.dash : 0;
        return [...acc, { cat: row.category, dash, offset: segOffset }];
      }, []),
    [rows, grandTotalPaise],
  );

  const donutA11yLabel = `Spend breakdown chart, ${periodLabel}: ${rows
    .map((row) =>
      stealth
        ? `${row.category} ••••`
        : `${row.category} ${formatPaiseWhole(row.amountPaise)} (${row.pct}%)`,
    )
    .join(', ')}`;

  const hasSelection =
    selectedCategory !== null && rows.some((row) => row.category === selectedCategory);
  const selectedEntry = rows.find((row) => row.category === selectedCategory) ?? null;
  const centerAmount = selectedEntry ? selectedEntry.amountPaise : grandTotalPaise;

  return (
    <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
      <View style={styles.cardHead}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
          Spend Breakdown
        </Text>
        <Text style={[styles.subLabel, { color: theme.ink3 }]}>
          {stealth ? '••••' : formatPaise(grandTotalPaise)}
        </Text>
        {shareCardAvailable ? (
          <PressableScale
            accessibilityRole="button"
            accessibilityLabel={shareCardLabel}
            onPress={onSharePress}
            hitSlop={8}
            style={[styles.shareCardBtn, { backgroundColor: theme.accentTint, borderColor: theme.accentBorder }]}
          >
            <ShareNetwork size={17} color={theme.accent} weight="regular" />
          </PressableScale>
        ) : null}
      </View>
      <Text style={[Type.meta, { color: theme.ink3, marginBottom: 8 }]}>{trailingLabel}</Text>
      <View accessibilityRole="tablist" style={[styles.segmented, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}>
        {periodOptions.map((opt) => {
          const active = period === opt.key;
          return (
            <PressableScale
              key={opt.key}
              accessibilityRole="tab"
              accessibilityLabel={`${opt.label} period`}
              accessibilityState={{ selected: active }}
              onPress={() => onPeriodChange(opt.key)}
              hitSlop={0}
              containerStyle={styles.flex}
              style={[
                styles.segmentBtn,
                active && { backgroundColor: theme.surface1, borderColor: theme.hairline },
              ]}
            >
              <Text style={[styles.segmentText, { color: active ? theme.ink : theme.ink3 }]}>
                {opt.label}
              </Text>
            </PressableScale>
          );
        })}
      </View>
      {rows.length === 0 ? (
        <ExpressiveEmptyState
          title="No expenses logged yet"
          subtitle="Add an expense or scan your SMS inbox to see your category breakdown."
          // Caller passes full ThemeTokens (stable Palette identity); this
          // subset type only documents what the card reads, and the empty
          // state reads just ink/ink2/accent/accentInk (all in the subset).
          theme={theme as ThemeTokens}
          actionLabel="Scan SMS inbox"
          onAction={onScanPress}
          style={styles.emptyDonutState}
        />
      ) : (
        <View style={styles.ringRow}>
          <View style={styles.donutWrap}>
            <Svg width={116} height={116} viewBox="0 0 116 116" accessibilityLabel={donutA11yLabel}>
              <Circle cx={58} cy={58} r={DONUT_RADIUS} fill="none" stroke={theme.surface2} strokeWidth={11} />
              {donutSegments.map(({ cat, dash, offset: currentOffset }) => {
                const isSelected = selectedCategory === cat;
                const row = rows.find((r) => r.category === cat);
                return (
                  <Circle
                    key={cat}
                    cx={58}
                    cy={58}
                    r={DONUT_RADIUS}
                    fill="none"
                    stroke={row?.color ?? theme.surface2}
                    strokeWidth={isSelected ? 13 : 11}
                    opacity={hasSelection && !isSelected ? 0.35 : 1}
                    strokeDasharray={`${dash} ${DONUT_CIRC - dash}`}
                    strokeDashoffset={-currentOffset}
                    rotation={-90}
                    origin="58, 58"
                    onPress={() => onSelectCategory(cat)}
                  />
                );
              })}
            </Svg>
            <View style={styles.donutCenter} pointerEvents="none" accessibilityLiveRegion="polite">
              <Text numberOfLines={1} ellipsizeMode="tail" style={[styles.donutTotal, { color: theme.ink }]}>
                {stealth ? '••••' : formatPaise(centerAmount)}
              </Text>
              <Text numberOfLines={1} style={[styles.donutPeriod, { color: theme.ink3 }]}>
                {selectedEntry ? `${selectedEntry.category} · ${selectedEntry.pct}%` : periodLabel}
              </Text>
            </View>
          </View>
          <View style={styles.legend}>
            {rows.map((row) => {
              const isSelected = selectedCategory === row.category;
              return (
                <PressableScale
                  key={row.category}
                  hitSlop={0}
                  onPress={() => onSelectCategory(row.category)}
                  accessibilityRole="button"
                  accessibilityLabel={`${row.category}, ${stealth ? 'hidden amount' : formatPaise(row.amountPaise)}, ${row.pct} percent${isSelected ? ', selected' : ''}. Select ${row.category} category.`}
                  accessibilityState={{ selected: isSelected }}
                  style={[styles.legendRow, hasSelection && !isSelected && { opacity: 0.5 }]}
                >
                  <View style={styles.legendLeft}>
                    <View style={[styles.swatch, { backgroundColor: row.color }]} />
                    <Text
                      numberOfLines={1}
                      style={[
                        styles.legendCat,
                        { color: theme.ink, flexShrink: 1 },
                        isSelected && { fontFamily: AlloFont.bold },
                      ]}
                    >
                      {row.category}
                    </Text>
                  </View>
                  <Text style={[styles.legendPct, { color: isSelected ? theme.ink : theme.ink2 }]}>
                    {stealth ? '••••' : `${formatPaise(row.amountPaise)} · ${row.pct}%`}
                  </Text>
                </PressableScale>
              );
            })}
          </View>
        </View>
      )}
    </View>
  );
});

const styles = StyleSheet.create({
  flex: { flex: 1 },
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: 16, marginBottom: 18, overflow: 'hidden' },
  cardHead: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 14 },
  shareCardBtn: { width: 32, height: 32, borderRadius: Radius.sm, borderWidth: 1, alignItems: 'center', justifyContent: 'center', alignSelf: 'center' },
  segmented: { flexDirection: 'row', borderRadius: Radius.pill, borderWidth: 1, padding: 3, marginBottom: 12, gap: 4 },
  segmentBtn: { minHeight: 44, paddingVertical: 10, justifyContent: 'center', borderRadius: Radius.pill, alignItems: 'center', borderWidth: StyleSheet.hairlineWidth, borderColor: 'transparent' },
  segmentText: { fontSize: 13, fontFamily: AlloFont.semiBold },
  subLabel: { fontSize: 11, fontFamily: AlloFont.semiBold, fontVariant: ['tabular-nums'] },
  emptyDonutState: { paddingVertical: 20, alignItems: 'center', justifyContent: 'center' },
  ringRow: { flexDirection: 'row', alignItems: 'center', gap: 18 },
  donutWrap: { width: 116, height: 116, alignItems: 'center', justifyContent: 'center' },
  donutCenter: { position: 'absolute', width: 72, alignItems: 'center', justifyContent: 'center' },
  donutTotal: { fontSize: 13, fontFamily: AlloFont.bold, lineHeight: 16, fontVariant: ['tabular-nums'] },
  donutPeriod: { fontSize: 10, fontFamily: AlloFont.semiBold, marginTop: 1 },
  legend: { flex: 1, gap: 8 },
  legendRow: { minHeight: 44, paddingVertical: 10, flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  legendLeft: { flexDirection: 'row', alignItems: 'center', gap: 8, flex: 1, minWidth: 0, marginRight: 8 },
  swatch: { width: 12, height: 4, borderRadius: 2 },
  legendCat: { fontSize: 13, fontFamily: AlloFont.medium },
  legendPct: { fontSize: 12, fontFamily: AlloFont.bold, lineHeight: 16, fontVariant: ['tabular-nums'] },
});
