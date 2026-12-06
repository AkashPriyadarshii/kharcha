export type ThemeMode = 'dark' | 'light';

export const Palette = {
  dark: {
    bg: '#09090C',
    surface1: '#111115',
    surface2: '#18181F',
    surface3: '#202029',
    hairline: 'rgba(255, 255, 255, 0.075)',
    hairlineStrong: 'rgba(255, 255, 255, 0.14)',
    specularTop: 'rgba(255, 255, 255, 0.09)',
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
    tabBarBg: 'rgba(20, 20, 26, 0.94)',
    ringColors: ['#22C58B', '#60A5FA', '#FBBF24', '#FB7185', '#A78BFA'],
  },
  light: {
    bg: '#F6F4EF',
    surface1: '#FFFFFF',
    surface2: '#ECE8DF',
    surface3: '#E2DDD2',
    hairline: 'rgba(17, 17, 20, 0.08)',
    hairlineStrong: 'rgba(17, 17, 20, 0.15)',
    specularTop: 'rgba(255, 255, 255, 0.95)',
    ink: '#111114',
    ink2: '#52525B',
    ink3: '#676771',
    accent: '#0B6E4F',
    accentInk: '#FFFFFF',
    accentTint: 'rgba(11, 110, 79, 0.09)',
    accentBorder: 'rgba(11, 110, 79, 0.16)',
    income: '#047857',
    spendOver: '#D92D20',
    spendOverInk: '#FFFFFF',
    warn: '#92400E',
    warnInk: '#FFFFFF',
    warnTint: 'rgba(180, 83, 9, 0.09)',
    backdrop: 'rgba(0, 0, 0, 0.45)',
    tabBarBg: 'rgba(255, 255, 255, 0.95)',
    ringColors: ['#0B6E4F', '#2563EB', '#D97706', '#DC2626', '#7C3AED'],
  },
} as const;

export type ThemeTokens = (typeof Palette)[ThemeMode];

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

export const Type = {
  heroRupees: {
    fontSize: 44,
    fontWeight: '700' as const,
    letterSpacing: -1.8,
    fontVariant: ['tabular-nums'] as const,
  },
  heroPaise: {
    fontSize: 24,
    fontWeight: '600' as const,
    letterSpacing: -0.5,
    fontVariant: ['tabular-nums'] as const,
  },
  sectionTitle: { fontSize: 13, fontWeight: '700' as const, letterSpacing: -0.1 },
  rowTitle: { fontSize: 15, fontWeight: '600' as const, letterSpacing: -0.2 },
  rowSub: { fontSize: 12, fontWeight: '400' as const },
  amount: {
    fontSize: 15,
    fontWeight: '600' as const,
    letterSpacing: -0.3,
    fontVariant: ['tabular-nums'] as const,
  },
} as const;
