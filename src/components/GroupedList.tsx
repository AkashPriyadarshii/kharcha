import React from 'react';
import { StyleSheet, View, type StyleProp, type ViewStyle } from 'react-native';
import { Radius, type ThemeTokens } from '../theme/tokens';
import {
  GROUPED_GUTTER,
  GROUPED_INNER_RADIUS,
  getGroupedItemRadii,
} from '../utils/groupedList';

export interface GroupedListProps {
  children: React.ReactNode;
  theme?: ThemeTokens;
  surfaceColor?: string;
  outerRadius?: number;
  innerRadius?: number;
  gutter?: number;
  style?: StyleProp<ViewStyle>;
  itemStyle?: StyleProp<ViewStyle>;
}

/**
 * PennyWise / Material 3 Expressive shape-based grouped list.
 * Groups items with outer `Radius.lg` corners, `8` inner corners,
 * a `2dp` gutter, and no hairline dividers.
 */
export function GroupedList({
  children,
  theme,
  surfaceColor,
  outerRadius = Radius.lg,
  innerRadius = GROUPED_INNER_RADIUS,
  gutter = GROUPED_GUTTER,
  style,
  itemStyle,
}: GroupedListProps) {
  const items = React.Children.toArray(children);
  if (items.length === 0) return null;

  const resolvedBg = surfaceColor ?? theme?.surface1;

  return (
    <View style={[styles.container, { gap: gutter }, style]}>
      {items.map((child, index) => {
        const radii = getGroupedItemRadii(index, items.length, outerRadius, innerRadius);
        const key = React.isValidElement(child) && child.key != null ? child.key : index;
        return (
          <View
            key={key}
            style={[
              styles.item,
              radii,
              resolvedBg ? { backgroundColor: resolvedBg } : undefined,
              itemStyle,
            ]}
          >
            {child}
          </View>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flexDirection: 'column',
  },
  item: {
    overflow: 'hidden',
  },
});
