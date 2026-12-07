import React, { useEffect } from 'react';
import { Pressable, type PressableProps, type StyleProp, type ViewStyle } from 'react-native';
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
}

export function PressableScale({
  style,
  containerStyle,
  children,
  onPressIn,
  onPressOut,
  hitSlop = 12,
  ...rest
}: Props) {
  const scale = useSharedValue(1);
  const reduced = useReducedMotion();

  useEffect(() => {
    if (reduced) {
      scale.set(1);
    }
  }, [reduced, scale]);

  const animStyle = useAnimatedStyle(() => ({
    transform: [{ scale: scale.get() }],
  }));

  return (
    <Pressable
      hitSlop={hitSlop}
      pressRetentionOffset={16}
      style={containerStyle}
      onPressIn={(e) => {
        if (!reduced) scale.set(withTiming(0.97, { duration: TIMING.pressMs, easing: EASE_OUT }));
        onPressIn?.(e);
      }}
      onPressOut={(e) => {
        if (reduced) {
          scale.set(1);
        } else {
          scale.set(withTiming(1, { duration: TIMING.pressMs, easing: EASE_OUT }));
        }
        onPressOut?.(e);
      }}
      {...rest}
    >
      <Animated.View style={[style, animStyle]}>{children}</Animated.View>
    </Pressable>
  );
}
