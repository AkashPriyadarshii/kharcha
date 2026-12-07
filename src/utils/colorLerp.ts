import type { ThemeTokens } from '../theme/tokens';

function hexToRgb(hex: string): [number, number, number] {
  const clean = hex.replace('#', '');
  const num = parseInt(clean, 16);
  return [(num >> 16) & 255, (num >> 8) & 255, num & 255];
}

export function lerpHex(a: string, b: string, t: number): string {
  const safeT = Number.isNaN(t) ? 0 : t;
  const clamped = Math.max(0, Math.min(1, safeT));
  const [r1, g1, b1] = hexToRgb(a);
  const [r2, g2, b2] = hexToRgb(b);
  const r = Math.round(r1 + (r2 - r1) * clamped);
  const g = Math.round(g1 + (g2 - g1) * clamped);
  const bl = Math.round(b1 + (b2 - b1) * clamped);
  return `#${((1 << 24) | (r << 16) | (g << 8) | bl).toString(16).slice(1)}`;
}

export function budgetBarColor(pct: number, overBudget: boolean, theme: ThemeTokens): string {
  if (overBudget || pct >= 100) return theme.spendOver;
  const safePct = Number.isFinite(pct) ? pct : 0;
  if (safePct <= 70) return theme.accent;
  if (safePct <= 90) return lerpHex(theme.accent, theme.warn, (safePct - 70) / 20);
  return lerpHex(theme.warn, theme.spendOver, (safePct - 90) / 10);
}
