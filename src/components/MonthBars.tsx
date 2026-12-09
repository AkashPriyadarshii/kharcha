import React from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Type } from '../theme/tokens';
import { formatPaise } from '../utils/money';
import { isChartableSeries, type PeriodSeriesEntry } from '../utils/periodSeries';

export interface MonthBarsProps {
  series: PeriodSeriesEntry[];
}

const CHART_HEIGHT = 120;
const PARTIAL_OPACITY = 0.45;
const STEALTH_MASK = '••••';

/**
 * Monthly spend bars, gated by isChartableSeries: fewer than two complete
 * periods with data renders a values table instead of chart theatre over a
 * fake axis. Bar heights are linear in spendPaise from a zero baseline
 * (0 spend = 0 height; the 2px floor only keeps a nonzero month visible).
 * No month is highlighted — bars carry no extra semantics. The incomplete
 * current month is dimmed and marked so it never reads as a full period.
 */
export function MonthBars({ series }: MonthBarsProps) {
  const stealth = useKharchaStore((s) => s.stealth);
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];
  const masked = (paise: number) => (stealth ? STEALTH_MASK : formatPaise(paise));
  const hasPartial = series.some((entry) => !entry.complete);

  if (!isChartableSeries(series)) {
    return (
      <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
        <View style={styles.cardHead}>
          <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
            Monthly spend
          </Text>
        </View>
        {series.length === 0 ? (
          <Text style={[Type.rowSub, { color: theme.ink3 }]}>No monthly data yet</Text>
        ) : (
          <>
            {series.map((entry, idx) => (
              <View
                key={entry.key}
                accessibilityLabel={`${entry.label}, ${stealth ? 'hidden amount' : formatPaise(entry.spendPaise)}${entry.complete ? '' : ', this month so far'}`}
                style={[
                  styles.tableRow,
                  idx > 0 && { borderTopWidth: StyleSheet.hairlineWidth, borderTopColor: theme.hairline },
                ]}
              >
                <Text numberOfLines={1} style={[styles.tableLabel, { color: theme.ink2 }]}>
                  {entry.label}
                  {entry.complete ? '' : ' (partial)'}
                </Text>
                <Text style={[styles.tableValue, { color: theme.ink }]}>{masked(entry.spendPaise)}</Text>
              </View>
            ))}
            {hasPartial ? (
              <Text style={[Type.rowSub, styles.footnote, { color: theme.ink3 }]}>This month so far</Text>
            ) : null}
          </>
        )}
      </View>
    );
  }

  const maxSpendPaise = Math.max(...series.map((entry) => entry.spendPaise), 0);
  const barHeight = (spendPaise: number) => {
    if (spendPaise <= 0 || maxSpendPaise <= 0) return 0;
    return Math.max(2, Math.round((spendPaise / maxSpendPaise) * CHART_HEIGHT));
  };

  return (
    <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
      <View style={styles.cardHead}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
          Monthly spend
        </Text>
      </View>
      <View style={styles.barsRow} accessibilityLabel={`Monthly spend chart, ${series.length} months`}>
        {series.map((entry) => (
          <View
            key={entry.key}
            accessible
            accessibilityLabel={`${entry.label}, ${stealth ? 'hidden amount' : formatPaise(entry.spendPaise)}${entry.complete ? '' : ', this month so far'}`}
            style={styles.column}
          >
            <Text
              numberOfLines={1}
              adjustsFontSizeToFit
              minimumFontScale={0.7}
              style={[styles.valueLabel, { color: theme.ink2 }]}
            >
              {masked(entry.spendPaise)}
            </Text>
            <View style={styles.barArea}>
              <View
                style={[
                  styles.bar,
                  {
                    height: barHeight(entry.spendPaise),
                    backgroundColor: theme.accent,
                    opacity: entry.complete ? 1 : PARTIAL_OPACITY,
                  },
                ]}
              />
            </View>
            <Text numberOfLines={1} style={[styles.monthLabel, { color: theme.ink3 }]}>
              {entry.complete ? entry.label : `${entry.label} *`}
            </Text>
          </View>
        ))}
      </View>
      {hasPartial ? (
        <Text style={[Type.rowSub, styles.footnote, { color: theme.ink3 }]}>This month so far</Text>
      ) : null}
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
    marginBottom: 12,
  },
  tableRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'baseline',
    paddingVertical: 8,
    gap: 12,
  },
  tableLabel: {
    fontSize: 13,
    fontFamily: AlloFont.medium,
    flexShrink: 1,
  },
  tableValue: {
    fontSize: 13,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
  },
  barsRow: {
    flexDirection: 'row',
    gap: 6,
  },
  column: {
    flex: 1,
    alignItems: 'center',
  },
  valueLabel: {
    fontSize: 10,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
    textAlign: 'center',
    marginBottom: 4,
  },
  barArea: {
    height: CHART_HEIGHT,
    width: '100%',
    alignItems: 'center',
    justifyContent: 'flex-end',
  },
  bar: {
    width: '72%',
    maxWidth: 40,
    borderTopLeftRadius: 4,
    borderTopRightRadius: 4,
  },
  monthLabel: {
    fontSize: 10,
    fontFamily: AlloFont.medium,
    textAlign: 'center',
    marginTop: 6,
  },
  footnote: {
    marginTop: 8,
  },
});
