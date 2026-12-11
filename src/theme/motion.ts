import { Easing } from 'react-native-reanimated';

export const SPRING = {
  snap: { damping: 26, stiffness: 270, mass: 0.9 } as const,
  bloom: { damping: 23, stiffness: 230, mass: 0.9 } as const,
  pressBtn: { stiffness: 520, damping: 30, mass: 0.72 } as const,
};

export const EASE_OUT = Easing.bezier(0.23, 1, 0.32, 1);

export const TIMING = {
  pressMs: 90,
  exitMs: 170,
  enterMs: 260,
  // Row press tint (memo 02 P1): fast in on touch-down, slightly slower out.
  tintInMs: 60,
  tintOutMs: 90,
} as const;

// Dialog entrance (memo 02 P2). Exit is instant at the conditional-mount
// call sites (perf wave), so no exit token is consumed yet.
export const DIALOG = {
  backdropMs: 150,
  enterMs: 200,
  destructiveEnterMs: 120,
  reducedEnterMs: 150,
} as const;

// Search-landing highlight (memo 02 P3): hold, then fade the tint out.
export const HIGHLIGHT = {
  holdMs: 400,
  fadeMs: 300,
} as const;

// Inline expansions (memo 02 P4): the one justified layout-animation site.
export const EXPANSION = {
  enterMs: 220,
  exitMs: 170,
  chevronMs: 180,
} as const;
