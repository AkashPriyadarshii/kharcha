import { AlloFont, MonoFont, alloType, bodyType, monoType } from './typography';

export { AlloFont, MonoFont, alloType, bodyType, monoType };

export type ThemeMode = 'dark' | 'light' | 'system';
export type ResolvedThemeMode = 'light' | 'dark';

export const Palette = {
  dark: {
    bg: '#09090C',
    surface1: '#111115',
    surface2: '#18181F',
    surface3: '#202029',
    hairline: 'rgba(255, 255, 255, 0.075)',
    hairlineStrong: 'rgba(255, 255, 255, 0.14)',
    specularTop: 'rgba(255, 255, 255, 0.14)',
    glassSurface: 'rgba(20, 20, 26, 0.78)',
    glassSurfaceElevated: 'rgba(24, 24, 32, 0.86)',
    glassRim: 'rgba(255, 255, 255, 0.14)',
    glassSpecular: 'rgba(255, 255, 255, 0.20)',
    glassInnerShadow: 'rgba(0, 0, 0, 0.36)',
    glassPillBg: 'rgba(255, 255, 255, 0.10)',
    glassPillRim: 'rgba(255, 255, 255, 0.18)',
    ink: '#F4F4F6',
    ink2: '#A1A1AA',
    ink3: '#8A8A96',
    accent: '#22C58B',
    accentInk: '#032217',
    accentTint: 'rgba(34, 197, 139, 0.12)',
    accentBorder: 'rgba(34, 197, 139, 0.25)',
    income: '#34D399',
    spendOver: '#FB7185',
    spendOverInk: '#111114',
    warn: '#FBBF24',
    warnInk: '#111115',
    warnTint: 'rgba(251, 191, 36, 0.12)',
    backdrop: 'rgba(0, 0, 0, 0.56)',
    tabBarBg: 'rgba(20, 20, 26, 0.97)',
    ringColors: ['#22C58B', '#60A5FA', '#FBBF24', '#FB7185', '#A78BFA'],
  },
  light: {
    bg: '#F6F4EF',
    surface1: '#FFFFFF',
    surface2: '#ECE8DF',
    surface3: '#E2DDD2',
    hairline: 'rgba(17, 17, 20, 0.08)',
    hairlineStrong: 'rgba(17, 17, 20, 0.15)',
    specularTop: 'rgba(255, 255, 255, 0.96)',
    glassSurface: 'rgba(255, 255, 255, 0.82)',
    glassSurfaceElevated: 'rgba(255, 255, 255, 0.90)',
    glassRim: 'rgba(17, 17, 20, 0.10)',
    glassSpecular: 'rgba(255, 255, 255, 0.98)',
    glassInnerShadow: 'rgba(17, 17, 20, 0.06)',
    glassPillBg: 'rgba(11, 110, 79, 0.10)',
    glassPillRim: 'rgba(11, 110, 79, 0.22)',
    ink: '#111114',
    ink2: '#52525B',
    ink3: '#5C5C66',
    accent: '#0B6E4F',
    accentInk: '#FFFFFF',
    accentTint: 'rgba(11, 110, 79, 0.09)',
    accentBorder: 'rgba(11, 110, 79, 0.16)',
    income: '#046C4E',
    spendOver: '#B42318',
    spendOverInk: '#FFFFFF',
    warn: '#92400E',
    warnInk: '#FFFFFF',
    warnTint: 'rgba(180, 83, 9, 0.09)',
    backdrop: 'rgba(0, 0, 0, 0.45)',
    tabBarBg: 'rgba(255, 255, 255, 0.97)',
    ringColors: ['#0B6E4F', '#2563EB', '#D97706', '#DC2626', '#7C3AED'],
  },
} as const;

/** Resolves a user preference against the OS color scheme; null scheme -> light. */
export function resolveThemeMode(
  mode: ThemeMode,
  scheme: 'light' | 'dark' | null | undefined,
): ResolvedThemeMode {
  if (mode === 'system') return scheme === 'dark' ? 'dark' : 'light';
  return mode;
}

export { nextThemeMode } from './themeCycle';

export type ThemeTokens = (typeof Palette)[ResolvedThemeMode];

export const Radius = {
  sm: 10,
  md: 16,
  lg: 22,
  xl: 26,
  pill: 999,
} as const;

export const Space = {
  1: 4,
  2: 8,
  3: 12,
  4: 16,
  5: 20,
  6: 24,
  8: 32,
} as const;

// Single definition shared by rowSub and its caption alias below —
// caption was a second bodyType(12, '400') literal duplicating rowSub
// exactly; both names now resolve to this one object.
const rowSubType = bodyType(12, '400');

export const Type = {
  heroRupees: alloType(44, '700', { letterSpacing: -1.8, tabular: true }),
  heroPaise: alloType(24, '600', { letterSpacing: -0.5, tabular: true }),
  display: alloType(34, '700', { letterSpacing: -0.8, tabular: true }),
  screenTitle: alloType(28, '700', { letterSpacing: -0.6 }),
  sectionTitle: alloType(13, '700', { letterSpacing: -0.1 }),
  rowTitle: alloType(15, '600', { letterSpacing: -0.2 }),
  rowSub: rowSubType,
  amount: alloType(15, '600', { letterSpacing: -0.3, tabular: true }),
  cardTitle: alloType(18, '700', { letterSpacing: -0.3 }),
  avatar: alloType(22, '700'),
  value: alloType(13, '600', { tabular: true }),
  caption: rowSubType,
  inputLarge: bodyType(16, '400'),
  body: bodyType(14, '400'),
  meta: bodyType(12, '500'),
  badge: bodyType(11, '600', { letterSpacing: 0.2 }),
  input: bodyType(14, '400'),
  micro: bodyType(10, '500'),
  mono: monoType(12),
  monoSm: monoType(11),
  // Gap8 (POV2): repeated literal tuples promoted to tokens. No lineHeight is
  // pinned here (typography.ts de-pin rationale); fixed-metric sites keep
  // their lineHeight at the call site.
  sheetTitle: alloType(16, '700', { letterSpacing: -0.1 }),
  chipLabel: alloType(12, '600'),
  buttonLabel: alloType(14, '700'),
  // Gap8 Pulse (wt7): tuples with >=3 verified codebase sites (complete
  // style blocks; see pulseTokenInvariants header for per-tuple counts).
  // No lineHeight pinned (typography.ts de-pin); fixed-metric sites
  // keep their lineHeight at the call site.
  actionLabel: alloType(12, '700'),
  tagLabel: alloType(11, '700'),
  fieldLabel: alloType(11, '600'),
  subLabel: alloType(11, '600', { tabular: true }),
  segmentLabel: alloType(13, '600'),
  hintLabel: alloType(12, '500'),
} as const;
