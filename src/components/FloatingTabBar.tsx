import React, { useEffect, useMemo, useState } from 'react';
import { Platform, Pressable, StyleSheet, Text, View } from 'react-native';
import type { Tabs } from 'expo-router';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
} from 'react-native-reanimated';
import { ChartBar, GitFork, ListBullets, Pulse } from 'phosphor-react-native';
import { SPRING } from '../theme/motion';
import { Palette, Radius } from '../theme/tokens';
import { useKharchaStore } from '../store/useKharchaStore';

export type FloatingTabBarProps = Parameters<
  NonNullable<React.ComponentProps<typeof Tabs>['tabBar']>
>[0];
type TabRoute = FloatingTabBarProps['state']['routes'][number];

const CAPSULE_PADDING = 5;

function TabGlyph({
  name,
  focused,
  color,
}: {
  name: string;
  focused: boolean;
  color: string;
}) {
  const weight = focused ? 'fill' : 'regular';
  const size = 21;
  switch (name) {
    case 'index':
      return <Pulse size={size} color={color} weight={weight} />;
    case 'ledger':
      return <ListBullets size={size} color={color} weight={weight} />;
    case 'insights':
      return <ChartBar size={size} color={color} weight={weight} />;
    case 'split':
      return <GitFork size={size} color={color} weight={weight} />;
    default:
      return <Pulse size={size} color={color} weight={weight} />;
  }
}

export function FloatingTabBar({
  state,
  descriptors,
  emitter,
  navigateToTab,
  insets: tabBarInsets,
}: FloatingTabBarProps) {
  const safeInsets = useSafeAreaInsets();
  const bottomInset = tabBarInsets?.bottom ?? safeInsets.bottom;
  const themeMode = useKharchaStore((s) => s.themeMode);
  const transactions = useKharchaStore((s) => s.transactions);
  const reviewCount = useMemo(
    () => transactions.filter((t) => t.needsReview && !t.isDeleted).length,
    [transactions]
  );
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();

  const [barWidth, setBarWidth] = useState(0);
  const innerWidth = Math.max(0, barWidth - CAPSULE_PADDING * 2);
  const slotWidth = state.routes.length > 0 ? innerWidth / state.routes.length : 0;

  const translateX = useSharedValue(0);

  useEffect(() => {
    if (slotWidth <= 0) return;
    const target = state.index * slotWidth;
    if (reduced) {
      translateX.set(target);
    } else {
      translateX.set(withSpring(target, SPRING.snap));
    }
  }, [state.index, slotWidth, reduced, translateX]);

  const pillAnimStyle = useAnimatedStyle(() => ({
    transform: [{ translateX: translateX.get() }],
  }));

  const isDark = themeMode === 'dark';
  const capsuleBg = theme.tabBarBg;
  const activePillBg = isDark ? theme.surface3 : theme.accentTint;
  const activePillBorder = isDark ? theme.hairlineStrong : theme.accentBorder;

  return (
    <View
      pointerEvents="box-none"
      style={[
        styles.outer,
        {
          bottom: Math.max(bottomInset, 10) + 6,
        },
      ]}
    >
      <View
        onLayout={(e) => setBarWidth(e.nativeEvent.layout.width)}
        style={[
          styles.capsule,
          {
            backgroundColor: capsuleBg,
            borderColor: isDark ? theme.hairlineStrong : theme.hairline,
            shadowColor: '#000000',
          },
        ]}
      >
        <View
          pointerEvents="none"
          style={[styles.specularLine, { backgroundColor: theme.specularTop }]}
        />

        {slotWidth > 0 ? (
          <Animated.View
            pointerEvents="none"
            style={[
              styles.activePill,
              {
                width: slotWidth,
                backgroundColor: activePillBg,
                borderColor: activePillBorder,
              },
              pillAnimStyle,
            ]}
          />
        ) : null}

        {state.routes.map((route: TabRoute, index: number) => {
          const { options } = descriptors[route.key];
          const label =
            typeof options.title === 'string'
              ? options.title
              : route.name;
          const focused = state.index === index;
          const showBadge = route.name === 'ledger' && reviewCount > 0;

          const onPress = () => {
            const event = emitter.emit({
              type: 'tabPress',
              target: route.key,
              canPreventDefault: true,
            });
            if (!focused && !event.defaultPrevented) {
              Haptics.selectionAsync();
              navigateToTab(route.key);
            }
          };

          const onLongPress = () => {
            emitter.emit({
              type: 'tabLongPress',
              target: route.key,
            });
          };

          return (
            <Pressable
              key={route.key}
              onPress={onPress}
              onLongPress={onLongPress}
              accessibilityRole="tab"
              accessibilityState={focused ? { selected: true } : {}}
              accessibilityLabel={
                showBadge
                  ? `${label}, ${reviewCount} needs review`
                  : options.tabBarAccessibilityLabel ?? label
              }
              style={styles.tabBtn}
            >
              <View style={styles.iconWrap}>
                <TabGlyph
                  name={route.name}
                  focused={focused}
                  color={focused ? theme.accent : theme.ink3}
                />
                {showBadge ? (
                  <View
                    style={[
                      styles.badgePill,
                      {
                        backgroundColor: theme.warn,
                        borderColor: theme.surface1,
                      },
                    ]}
                  >
                    <Text style={[styles.badgeText, { color: theme.warnInk }]}>
                      {reviewCount > 9 ? '9+' : reviewCount}
                    </Text>
                  </View>
                ) : null}
              </View>
              <Text
                numberOfLines={1}
                style={[
                  styles.label,
                  {
                    color: focused ? theme.ink : theme.ink3,
                    fontWeight: focused ? '700' : '600',
                  },
                ]}
              >
                {label}
              </Text>
            </Pressable>
          );
        })}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  outer: {
    position: 'absolute',
    left: 16,
    right: 16,
    alignItems: 'center',
  },
  capsule: {
    width: '100%',
    maxWidth: 420,
    height: 62,
    borderRadius: Radius.pill,
    borderWidth: 1,
    padding: CAPSULE_PADDING,
    flexDirection: 'row',
    alignItems: 'center',
    overflow: 'hidden',
    ...Platform.select({
      ios: {
        shadowOffset: { width: 0, height: 10 },
        shadowOpacity: 0.16,
        shadowRadius: 20,
      },
      android: {
        elevation: 10,
      },
      default: {},
    }),
  },
  specularLine: {
    position: 'absolute',
    top: 0,
    left: 28,
    right: 28,
    height: StyleSheet.hairlineWidth,
  },
  activePill: {
    position: 'absolute',
    left: CAPSULE_PADDING,
    top: CAPSULE_PADDING,
    bottom: CAPSULE_PADDING,
    borderRadius: Radius.pill,
    borderWidth: StyleSheet.hairlineWidth,
  },
  tabBtn: {
    flex: 1,
    height: '100%',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 2,
  },
  iconWrap: {
    position: 'relative',
    alignItems: 'center',
    justifyContent: 'center',
  },
  badgePill: {
    position: 'absolute',
    top: -2,
    right: -8,
    minWidth: 15,
    height: 15,
    paddingHorizontal: 3,
    borderRadius: 8,
    borderWidth: 1.5,
    alignItems: 'center',
    justifyContent: 'center',
  },
  badgeText: {
    fontSize: 9,
    fontWeight: '800',
    fontVariant: ['tabular-nums'],
    lineHeight: 11,
  },
  label: {
    fontSize: 10,
    letterSpacing: -0.1,
  },
});
