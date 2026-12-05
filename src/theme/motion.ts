import { Easing } from 'react-native-reanimated';

export const SPRING = {
  snap: { damping: 26, stiffness: 270, mass: 0.9 } as const,
  bloom: { damping: 23, stiffness: 230, mass: 0.9 } as const,
  pressBtn: { stiffness: 520, damping: 30, mass: 0.72 } as const,
};

export const EASE_OUT = Easing.bezier(0.23, 1, 0.32, 1);

export const TIMING = {
  pressMs: 120,
  exitMs: 170,
  enterMs: 260,
} as const;
