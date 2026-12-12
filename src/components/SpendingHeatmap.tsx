import React, { useCallback, useMemo, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import * as Haptics from 'expo-haptics';
import type { KharchaTransaction } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Radius, Type, type ThemeTokens } from '../theme/tokens';
import { formatPaise } from '../utils/money';
import { computeSpendingRhythm, intensityToLevel } from '../utils/rhythm';

interface SpendingHeatmapProps {
  transactions: KharchaTransaction[];
  theme: ThemeTokens;
  stealth?: boolean;
}

const INTENSITY_OPACITY = [0.08, 0.25, 0.48, 0.72, 1] as const;

export const SpendingHeatmap = React.memo(function SpendingHeatmap({
  transactions,
  theme,
  stealth = false,
}: SpendingHeatmapProps) {
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const rhythm = useMemo(() => computeSpendingRhythm(transactions), [transactions]);
  const [selectedDateKey, setSelectedDateKey] = useState<string | null>(null);

  const selectedCell = useMemo(
    () => (selectedDateKey ? rhythm.cells.find((c) => c.dateKey === selectedDateKey) ?? null : null),
    [rhythm.cells, selectedDateKey],
  );

  const badgeStyle = useMemo(() => {
    if (rhythm.trend === 'up') {
      return {
        bg: theme.warnTint,
        color: theme.warn,
        label: `↑ ${Math.abs(rhythm.deltaPct)}% 7d vs prior 7d`,
      };
    }
    if (rhythm.trend === 'down') {
      return {
        bg: theme.accentTint,
        color: theme.accent,
        label: `↓ ${Math.abs(rhythm.deltaPct)}% 7d vs prior 7d`,
      };
    }
    return {
      bg: theme.surface2,
      color: theme.ink2,
      label: '• stable 7d vs prior 7d',
    };
  }, [rhythm.trend, rhythm.deltaPct, theme]);

  const handleDayCellPress = useCallback(
    (dateKey: string) => {
      if (hapticsEnabled) Haptics.selectionAsync().catch(() => {});
      setSelectedDateKey((prev) => (prev === dateKey ? null : dateKey));
    },
    [hapticsEnabled],
  );

  const handleDismissSelected = useCallback(() => setSelectedDateKey(null), []);

  return (
    <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
      <View style={styles.cardHead}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
          30-Day Rhythm
        </Text>
        <View style={[styles.badge, { backgroundColor: badgeStyle.bg }]}>
          <Text style={[styles.badgeText, { color: badgeStyle.color }]}>{badgeStyle.label}</Text>
        </View>
      </View>

      <View style={styles.grid} accessibilityLabel="30-day spending rhythm heatmap">
        {[0, 10, 20].map((startIdx) => (
          <View key={startIdx} style={styles.gridRow}>
            {rhythm.cells.slice(startIdx, startIdx + 10).map((day) => {
              const level = intensityToLevel(day.intensity);
              const isSelected = selectedDateKey === day.dateKey;
              return (
                <HeatmapDayCell
                  key={day.dateKey}
                  dateKey={day.dateKey}
                  level={level}
                  selected={isSelected}
                  accessibilityLabel={`${day.dateKey}, ${stealth ? 'hidden amount' : formatPaise(day.totalPaise)} spent`}
                  backgroundColor={level === 0 ? theme.surface2 : theme.accent}
                  borderColor={isSelected ? theme.ink : theme.hairline}
                  onPress={handleDayCellPress}
                />
              );
            })}
          </View>
        ))}
      </View>

      {selectedCell ? (
        <SelectedDayPill
          dateKey={selectedCell.dateKey}
          totalPaise={selectedCell.totalPaise}
          stealth={stealth}
          theme={theme}
          onDismiss={handleDismissSelected}
        />
      ) : null}

      <View style={styles.footer}>
        <Text style={[styles.footerLabel, { color: theme.ink3 }]}>30d ago → Today</Text>
        <View
          style={styles.legend}
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
        >
          <Text style={[styles.footerLabel, { color: theme.ink3 }]}>Less</Text>
          {INTENSITY_OPACITY.map((opacity, level) => (
            <View
              key={level}
              style={[
                styles.legendCell,
                {
                  backgroundColor: level === 0 ? theme.surface2 : theme.accent,
                  opacity: level === 0 ? 1 : opacity,
                  borderColor: theme.hairline,
                },
              ]}
            />
          ))}
          <Text style={[styles.footerLabel, { color: theme.ink3 }]}>More</Text>
        </View>
      </View>
    </View>
  );
});

interface HeatmapDayCellProps {
  dateKey: string;
  level: 0 | 1 | 2 | 3 | 4;
  selected: boolean;
  accessibilityLabel: string;
  backgroundColor: string;
  borderColor: string;
  onPress: (dateKey: string) => void;
}

const HeatmapDayCell = React.memo(function HeatmapDayCell({
  dateKey,
  level,
  selected,
  accessibilityLabel,
  backgroundColor,
  borderColor,
  onPress,
}: HeatmapDayCellProps) {
  return (
    <Pressable
      hitSlop={11}
      onPress={() => onPress(dateKey)}
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      accessibilityState={{ selected }}
      style={[
        styles.cell,
        {
          backgroundColor,
          opacity: level === 0 ? 1 : INTENSITY_OPACITY[level],
          borderColor,
          borderWidth: selected ? 1.5 : StyleSheet.hairlineWidth,
        },
      ]}
    />
  );
});

interface SelectedDayPillProps {
  dateKey: string;
  totalPaise: number;
  stealth: boolean;
  theme: ThemeTokens;
  onDismiss: () => void;
}

function SelectedDayPill({ dateKey, totalPaise, stealth, theme, onDismiss }: SelectedDayPillProps) {
  return (
    <Pressable
      onPress={onDismiss}
      accessibilityRole="button"
      accessibilityLabel="Dismiss selected day summary"
      accessibilityLiveRegion="polite"
      style={[
        styles.selectedPill,
        { backgroundColor: theme.surface2, borderColor: theme.hairline },
      ]}
    >
      <Text style={[styles.selectedPillText, { color: theme.ink }]}>
        {dateKey} · {stealth ? '••••' : formatPaise(totalPaise)} spent
      </Text>
    </Pressable>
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
    flexWrap: 'wrap',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 12,
    gap: 8,
  },
  badge: {
    paddingHorizontal: 8,
    paddingVertical: 4,
    borderRadius: Radius.pill,
  },
  badgeText: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
  },
  grid: {
    gap: 5,
  },
  gridRow: {
    flexDirection: 'row',
    gap: 5,
  },
  cell: {
    flex: 1,
    aspectRatio: 1,
    borderRadius: 4,
    borderWidth: StyleSheet.hairlineWidth,
  },
  footer: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginTop: 10,
  },
  footerLabel: {
    fontSize: 11,
    fontFamily: AlloFont.medium,
  },
  legend: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
  },
  legendCell: {
    width: 10,
    height: 10,
    borderRadius: 2,
    borderWidth: StyleSheet.hairlineWidth,
  },
  selectedPill: {
    alignSelf: 'flex-start',
    marginTop: 10,
    minHeight: 44,
    justifyContent: 'center',
    paddingHorizontal: 10,
    paddingVertical: 5,
    borderRadius: Radius.pill,
    borderWidth: 1,
  },
  selectedPillText: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
  },
});
