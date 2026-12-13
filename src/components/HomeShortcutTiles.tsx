import React from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { CalendarBlank } from 'phosphor-react-native/src/icons/CalendarBlank';
import { ChartLine } from 'phosphor-react-native/src/icons/ChartLine';
import { MagnifyingGlass } from 'phosphor-react-native/src/icons/MagnifyingGlass';
import { Tag } from 'phosphor-react-native/src/icons/Tag';
import { PressableScale } from './PressableScale';
import { AlloFont, Radius, type ThemeTokens } from '../theme/tokens';

interface Props {
  theme: ThemeTokens;
  unsortedCount: number;
  onUnsorted: () => void;
  onSearch: () => void;
  onReviews: () => void;
  onCalendar: () => void;
}

export function HomeShortcutTiles({ theme, unsortedCount, onUnsorted, onSearch, onReviews, onCalendar }: Props) {
  const tiles = [
    {
      key: 'unsorted',
      label: 'Unsorted',
      accessibilityLabel: unsortedCount > 0 ? `Unsorted, ${unsortedCount} transactions need sorting` : 'Unsorted',
      onPress: onUnsorted,
      icon: <Tag size={20} color={theme.ink} />,
      badge: unsortedCount > 0 ? unsortedCount : null,
    },
    {
      key: 'search',
      label: 'Search',
      accessibilityLabel: 'Search transactions',
      onPress: onSearch,
      icon: <MagnifyingGlass size={20} color={theme.ink} />,
      badge: null,
    },
    {
      key: 'reviews',
      label: 'Reviews',
      accessibilityLabel: 'Open reviews',
      onPress: onReviews,
      icon: <ChartLine size={20} color={theme.ink} />,
      badge: null,
    },
    {
      key: 'calendar',
      label: 'Calendar',
      accessibilityLabel: 'Open calendar',
      onPress: onCalendar,
      icon: <CalendarBlank size={20} color={theme.ink} />,
      badge: null,
    },
  ] as const;

  return (
    <View style={styles.row} accessibilityRole="toolbar">
      {tiles.map((tile) => (
        <PressableScale
          key={tile.key}
          onPress={tile.onPress}
          accessibilityRole="button"
          accessibilityLabel={tile.accessibilityLabel}
          containerStyle={styles.tileWrap}
          style={[styles.tile, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
        >
          <View style={styles.iconWrap}>
            {tile.icon}
            {tile.badge != null ? (
              <View
                accessibilityElementsHidden
                importantForAccessibility="no-hide-descendants"
                style={[styles.badge, { backgroundColor: theme.warn }]}
              >
                <Text style={[styles.badgeText, { color: theme.warnInk }]}>{tile.badge > 99 ? '99+' : tile.badge}</Text>
              </View>
            ) : null}
          </View>
          <Text numberOfLines={1} style={[styles.label, { color: theme.ink2 }]}>
            {tile.label}
          </Text>
        </PressableScale>
      ))}
    </View>
  );
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row', gap: 10, marginBottom: 20 },
  tileWrap: { flex: 1 },
  tile: {
    minHeight: 64,
    borderRadius: Radius.md,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
    paddingVertical: 10,
    paddingHorizontal: 4,
    gap: 6,
  },
  iconWrap: { position: 'relative' },
  badge: {
    position: 'absolute',
    top: -8,
    right: -14,
    minWidth: 18,
    height: 18,
    paddingHorizontal: 5,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  badgeText: { fontSize: 10, fontFamily: AlloFont.bold, fontVariant: ['tabular-nums'], lineHeight: 13 },
  label: { fontSize: 11, fontFamily: AlloFont.semiBold, lineHeight: 14 },
});
