import React, { useEffect, useRef, useState } from 'react';
import { Keyboard, Platform, StyleSheet, Text, View } from 'react-native';
import type { Tabs } from 'expo-router';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
} from 'react-native-reanimated';
import { ChartBar } from 'phosphor-react-native/src/icons/ChartBar';
import { GitFork } from 'phosphor-react-native/src/icons/GitFork';
import { ListBullets } from 'phosphor-react-native/src/icons/ListBullets';
import { Pulse } from 'phosphor-react-native/src/icons/Pulse';
import Svg, { Defs, LinearGradient, Rect, Stop } from 'react-native-svg';
import { PressableScale } from './PressableScale';
import { SPRING_DURATION } from '../theme/motion';
import { AlloFont, Palette, Radius } from '../theme/tokens';
import { useKharchaStore } from '../store/useKharchaStore';

export type FloatingTabBarProps = Parameters<
  NonNullable<React.ComponentProps<typeof Tabs>['tabBar']>
>[0] & {
  reviewCount?: number;
};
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

export const FloatingTabBar = React.memo(function FloatingTabBar({
  state,
  descriptors,
  emitter,
  navigateToTab,
  insets: tabBarInsets,
  reviewCount = 0,
}: FloatingTabBarProps) {
  const safeInsets = useSafeAreaInsets();
  const bottomInset = tabBarInsets?.bottom ?? safeInsets.bottom;
  const themeMode = useKharchaStore((s) => s.themeMode);
  // reviewCount is derived by the mounting _layout; this bar never scans the ledger itself.
  // No haptics here by design (v1.0.7 M4): tab switch is navigation, the
  // pill animation is the feedback (hapticTaxonomy scope, budget 0).
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();

  const [barWidth, setBarWidth] = useState(0);
  const [keyboardVisible, setKeyboardVisible] = useState(false);

  useEffect(() => {
    const showEvent = Platform.OS === 'ios' ? 'keyboardWillShow' : 'keyboardDidShow';
    const hideEvent = Platform.OS === 'ios' ? 'keyboardWillHide' : 'keyboardDidHide';
    const showSub = Keyboard.addListener(showEvent, () => setKeyboardVisible(true));
    const hideSub = Keyboard.addListener(hideEvent, () => setKeyboardVisible(false));
    return () => {
      showSub.remove();
      hideSub.remove();
    };
  }, []);
  const innerWidth = Math.max(0, barWidth - CAPSULE_PADDING * 2);
  const slotWidth = state.routes.length > 0 ? innerWidth / state.routes.length : 0;

  const translateX = useSharedValue(0);
  const hasMeasuredRef = useRef(false);

  useEffect(() => {
    if (slotWidth <= 0) return;
    const target = state.index * slotWidth;
    if (reduced || !hasMeasuredRef.current) {
      hasMeasuredRef.current = true;
      translateX.set(target);
    } else {
      translateX.set(withSpring(target, SPRING_DURATION.tabPill));
    }
  }, [state.index, slotWidth, reduced, translateX]);

  const pillAnimStyle = useAnimatedStyle(() => ({
    transform: [{ translateX: translateX.get() }],
  }));

  const capsuleBg = theme.tabBarBg;
  const activePillBg = theme.glassPillBg;
  const activePillBorder = theme.glassPillRim;

  return (
    <View
      pointerEvents={keyboardVisible ? 'none' : 'box-none'}
      style={[
        styles.outer,
        {
          bottom: Math.max(bottomInset, 10) + 6,
          // Keep the bar mounted while the keyboard is open. Unmounting reset
          // the active-pill transform, so it flew in from x=0 on dismiss.
          opacity: keyboardVisible ? 0 : 1,
        },
      ]}
    >
      {/* Scroll-edge fade: content dissolves into the background above the
          capsule instead of hard-clipping behind the floating chrome. */}
      <View pointerEvents="none" style={styles.scrollEdgeFade}>
        <Svg width="100%" height="100%">
          <Defs>
            <LinearGradient id="kharchaTabFade" x1="0" y1="0" x2="0" y2="1">
              <Stop offset="0" stopColor={theme.bg} stopOpacity={0} />
              <Stop offset="1" stopColor={theme.bg} stopOpacity={1} />
            </LinearGradient>
          </Defs>
          <Rect x="0" y="0" width="100%" height="100%" fill="url(#kharchaTabFade)" />
        </Svg>
      </View>
      <View
        accessibilityRole="tablist"
        onLayout={(e) => {
          const nextWidth = e.nativeEvent.layout.width;
          setBarWidth((prev) => (prev === nextWidth ? prev : nextWidth));
        }}
        style={[
          styles.capsule,
          {
            backgroundColor: capsuleBg,
            borderColor: theme.glassRim,
            shadowColor: '#000000',
          },
        ]}
      >
        <View
          pointerEvents="none"
          style={[styles.specularLine, { backgroundColor: theme.glassSpecular }]}
        />
        <View
          pointerEvents="none"
          style={[styles.innerBottomRim, { backgroundColor: theme.glassInnerShadow }]}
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
                borderTopColor: theme.glassSpecular,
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
            <PressableScale
              key={route.key}
              pressFeedback="tint"
              tintColor={theme.accentTint}
              hitSlop={0}
              onPress={onPress}
              onLongPress={onLongPress}
              accessibilityRole="tab"
              accessibilityState={{ selected: focused }}
              accessibilityLabel={
                showBadge
                  ? `${label}, ${reviewCount} needs review`
                  : options.tabBarAccessibilityLabel ?? label
              }
              containerStyle={styles.tabBtn}
              style={styles.tabBtnInner}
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
                maxFontSizeMultiplier={1.3}
                style={[
                  styles.label,
                  {
                    color: focused ? theme.ink : theme.ink3,
                    fontFamily: AlloFont.semiBold,
                  },
                ]}
              >
                {label}
              </Text>
            </PressableScale>
          );
        })}
      </View>
    </View>
  );
});

const styles = StyleSheet.create({
  outer: {
    position: 'absolute',
    left: 16,
    right: 16,
    alignItems: 'center',
  },
  scrollEdgeFade: {
    position: 'absolute',
    left: -16,
    right: -16,
    bottom: 58,
    height: 30,
  },
  capsule: {
    width: '100%',
    maxWidth: 420,
    minHeight: 62,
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
  innerBottomRim: {
    position: 'absolute',
    bottom: 0,
    left: 24,
    right: 24,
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
  },
  tabBtnInner: {
    flex: 1,
    width: '100%',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 2,
    borderRadius: Radius.pill,
    overflow: 'hidden',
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
    minHeight: 15,
    paddingHorizontal: 3,
    borderRadius: 8,
    borderWidth: 1.5,
    alignItems: 'center',
    justifyContent: 'center',
  },
  badgeText: {
    fontSize: 9,
    fontFamily: AlloFont.extraBold,
    fontVariant: ['tabular-nums'],
    lineHeight: 11,
  },
  label: {
    fontSize: 10,
    lineHeight: 13,
    fontFamily: AlloFont.semiBold,
    letterSpacing: -0.1,
  },
});
