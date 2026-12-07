import React, { useEffect, useRef } from 'react';
import { StyleSheet, type StyleProp, type TextProps, type TextStyle } from 'react-native';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withTiming,
} from 'react-native-reanimated';
import { EASE_OUT, TIMING } from '../theme/motion';

export interface RollingCurrencyTextProps extends Omit<TextProps, 'style' | 'children'> {
  value: string;
  direction?: 'up' | 'down';
  style?: StyleProp<TextStyle>;
}

/**
 * Displays a formatted currency string with `tabular-nums` and a smooth
 * Reanimated opacity/translateY transition whenever `value` changes.
 */
export function RollingCurrencyText({
  value,
  direction = 'up',
  style,
  ...rest
}: RollingCurrencyTextProps) {
  const reduced = useReducedMotion();
  const prevValueRef = useRef(value);
  const opacity = useSharedValue(1);
  const translateY = useSharedValue(0);

  useEffect(() => {
    if (reduced) {
      prevValueRef.current = value;
      opacity.set(1);
      translateY.set(0);
      return;
    }

    if (prevValueRef.current === value) return;
    prevValueRef.current = value;

    const startOffset = direction === 'down' ? -6 : 6;
    opacity.set(0.2);
    translateY.set(startOffset);
    opacity.set(withTiming(1, { duration: TIMING.enterMs, easing: EASE_OUT }));
    translateY.set(withTiming(0, { duration: TIMING.enterMs, easing: EASE_OUT }));
  }, [direction, opacity, reduced, translateY, value]);

  const animStyle = useAnimatedStyle(() => ({
    opacity: opacity.get(),
    transform: [{ translateY: translateY.get() }],
  }));

  return (
    <Animated.Text style={[styles.tabular, style, animStyle]} {...rest}>
      {value}
    </Animated.Text>
  );
}

const styles = StyleSheet.create({
  tabular: {
    fontVariant: ['tabular-nums'],
  },
});
