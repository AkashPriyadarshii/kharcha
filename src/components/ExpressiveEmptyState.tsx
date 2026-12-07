import React, { useEffect } from 'react';
import { StyleSheet, Text, View, type StyleProp, type ViewStyle } from 'react-native';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withTiming,
} from 'react-native-reanimated';
import { PressableScale } from './PressableScale';
import { EASE_OUT, TIMING } from '../theme/motion';
import { AlloFont, Radius, Space, type ThemeTokens } from '../theme/tokens';

export interface ExpressiveEmptyStateProps {
  title: string;
  subtitle?: string;
  icon?: React.ReactNode;
  actionLabel?: string;
  onAction?: () => void;
  theme: ThemeTokens;
  style?: StyleProp<ViewStyle>;
}

/**
 * PennyWise expressive empty state with one-shot entrance fade/scale
 * (respecting `useReducedMotion`), uneven vertical spacing, `maxWidth: 280`
 * (~40-char measure), and an optional CTA button.
 */
export function ExpressiveEmptyState({
  title,
  subtitle,
  icon,
  actionLabel,
  onAction,
  theme,
  style,
}: ExpressiveEmptyStateProps) {
  const reduced = useReducedMotion();
  const opacity = useSharedValue(reduced ? 1 : 0);
  const scale = useSharedValue(reduced ? 1 : 0.94);

  useEffect(() => {
    if (reduced) {
      opacity.set(1);
      scale.set(1);
      return;
    }
    opacity.set(withTiming(1, { duration: TIMING.enterMs, easing: EASE_OUT }));
    scale.set(withTiming(1, { duration: TIMING.enterMs, easing: EASE_OUT }));
  }, [opacity, reduced, scale]);

  const animStyle = useAnimatedStyle(() => ({
    opacity: opacity.get(),
    transform: [{ scale: scale.get() }],
  }));

  return (
    <Animated.View style={[styles.root, animStyle, style]}>
      <View style={styles.measure}>
        {icon ? <View style={styles.iconWrap}>{icon}</View> : null}

        <Text
          accessibilityRole="header"
          style={[
            styles.title,
            { color: theme.ink, marginTop: icon ? Space[5] : 0 },
          ]}
        >
          {title}
        </Text>

        {subtitle ? (
          <Text style={[styles.subtitle, { color: theme.ink2 }]}>{subtitle}</Text>
        ) : null}

        {actionLabel && onAction ? (
          <PressableScale
            accessibilityRole="button"
            accessibilityLabel={actionLabel}
            onPress={onAction}
            containerStyle={styles.ctaWrap}
            style={[styles.cta, { backgroundColor: theme.accent }]}
          >
            <Text style={[styles.ctaText, { color: theme.accentInk }]}>{actionLabel}</Text>
          </PressableScale>
        ) : null}
      </View>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  root: {
    alignItems: 'center',
    justifyContent: 'center',
    paddingVertical: Space[8],
    paddingHorizontal: Space[4],
  },
  measure: {
    width: '100%',
    maxWidth: 280,
    alignItems: 'center',
  },
  iconWrap: {
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: {
    fontSize: 17,
    fontFamily: AlloFont.bold,
    letterSpacing: -0.3,
    textAlign: 'center',
  },
  subtitle: {
    marginTop: Space[2],
    fontSize: 14,
    lineHeight: 20,
    textAlign: 'center',
  },
  ctaWrap: {
    marginTop: Space[6],
  },
  cta: {
    paddingHorizontal: Space[5],
    paddingVertical: Space[3],
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  ctaText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    letterSpacing: -0.1,
  },
});
