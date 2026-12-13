import React, { forwardRef, memo, useEffect } from 'react';
import {
  Pressable,
  StyleSheet,
  type PressableProps,
  type StyleProp,
  type ViewStyle,
} from 'react-native';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withTiming,
} from 'react-native-reanimated';
import { EASE_OUT, TIMING } from '../theme/motion';

interface Props extends Omit<PressableProps, 'style'> {
  style?: StyleProp<ViewStyle>;
  containerStyle?: StyleProp<ViewStyle>;
  children: React.ReactNode;
  /**
   * 'scale' (default) shrinks the contained object to 0.97 on press-in.
   * 'tint' (memo 02 P1) is for full-bleed rows: no scale — an absolute-fill
   * tintColor layer fades in on press-in and out on press-out, so the row
   * (and any Switch thumb inside it) never rescales. Opacity only.
   */
  pressFeedback?: 'scale' | 'tint';
  /** Tint layer color for pressFeedback="tint" (theme accentTint at call sites). */
  tintColor?: string;
}

const PressableScaleInner = forwardRef<React.ElementRef<typeof Pressable>, Props>(function PressableScaleInner(
  {
    style,
    containerStyle,
    children,
    pressFeedback = 'scale',
    tintColor,
    onPressIn,
    onPressOut,
    hitSlop = 12,
    ...rest
  }: Props,
  ref,
) {
  const scale = useSharedValue(1);
  const tint = useSharedValue(0);
  const reduced = useReducedMotion();

  useEffect(() => {
    if (reduced) {
      scale.set(1);
      tint.set(0);
    }
  }, [reduced, scale, tint]);

  const animStyle = useAnimatedStyle(() => ({
    transform: [{ scale: scale.get() }],
  }));

  const tintAnimStyle = useAnimatedStyle(() => ({
    opacity: tint.get(),
  }));

  const isTint = pressFeedback === 'tint';

  return (
    <Pressable
      ref={ref}
      hitSlop={hitSlop}
      pressRetentionOffset={16}
      style={containerStyle}
      onPressIn={(e) => {
        if (isTint) {
          tint.set(withTiming(1, { duration: reduced ? 0 : TIMING.tintInMs, easing: EASE_OUT }));
        } else if (!reduced) {
          scale.set(withTiming(0.97, { duration: TIMING.pressMs, easing: EASE_OUT }));
        }
        onPressIn?.(e);
      }}
      onPressOut={(e) => {
        if (isTint) {
          tint.set(withTiming(0, { duration: reduced ? 0 : TIMING.tintOutMs, easing: EASE_OUT }));
        } else if (reduced) {
          scale.set(1);
        } else {
          scale.set(withTiming(1, { duration: TIMING.pressMs, easing: EASE_OUT }));
        }
        onPressOut?.(e);
      }}
      {...rest}
    >
      <Animated.View style={[style, animStyle]}>
        {isTint ? (
          <Animated.View
            pointerEvents="none"
            style={[styles.tintFill, { backgroundColor: tintColor }, tintAnimStyle]}
          />
        ) : null}
        {children}
      </Animated.View>
    </Pressable>
  );
});

// Memoized: this wraps nearly every tappable surface (rows, chips,
// buttons); without it every parent render re-renders all mounted
// pressables. Props are primitives/stable callbacks at call sites.
export const PressableScale = memo(PressableScaleInner);

const styles = StyleSheet.create({
  tintFill: {
    ...StyleSheet.absoluteFill,
  },
});
