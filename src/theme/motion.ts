import { Easing } from 'react-native-reanimated';

export const SPRING = {
  snap: { damping: 26, stiffness: 270, mass: 0.9 } as const,
};

// Duration-form springs (v1.0.7 velocity continuity): callers spread the
// token and inject gesture velocity, clamped to +/-2000 px/s at the call
// site, so a flick carries into the settle instead of dying at a threshold.
// Two dead physics tokens (scout-verified zero callsites) deleted in v1.0.7.
export const SPRING_DURATION = {
  sheet: { duration: 300, dampingRatio: 0.8 } as const,
  row: { duration: 400, dampingRatio: 1, overshootClamping: true } as const,
  tabPill: { duration: 400, dampingRatio: 1 } as const,
} as const;

// List policy (v1.0.7): Ledger rows MUST NOT use entering/exiting or
// itemLayoutAnimation/LinearTransition -- rows recycle, so enter/leave
// animations replay on scroll. Deletes stay instant behind UndoToast.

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
