import type { ThemeTokens } from '../theme/tokens';

function hexToRgb(hex: string): [number, number, number] {
  const clean = hex.replace('#', '');
  const num = parseInt(clean, 16);
  return [(num >> 16) & 255, (num >> 8) & 255, num & 255];
}

export function lerpHex(a: string, b: string, t: number): string {
  const clamped = Math.max(0, Math.min(1, t));
  const [r1, g1, b1] = hexToRgb(a);
  const [r2, g2, b2] = hexToRgb(b);
  const r = Math.round(r1 + (r2 - r1) * clamped);
  const g = Math.round(g1 + (g2 - g1) * clamped);
  const bl = Math.round(b1 + (b2 - b1) * clamped);
  return `#${((1 << 24) | (r << 16) | (g << 8) | bl).toString(16).slice(1)}`;
}

export function budgetBarColor(pct: number, overBudget: boolean, theme: ThemeTokens): string {
  if (overBudget || pct >= 100) return theme.spendOver;
  if (pct <= 70) return theme.accent;
  if (pct <= 90) return lerpHex(theme.accent, theme.warn, (pct - 70) / 20);
  return lerpHex(theme.warn, theme.spendOver, (pct - 90) / 10);
}

function linearizeSrgb(channel: number): number {
  const c = channel / 255;
  return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
}

export function chipInk(hexBg: string): '#111114' | '#FFFFFF' {
  const [r, g, b] = hexToRgb(hexBg);
  const L =
    0.2126 * linearizeSrgb(r) +
    0.7152 * linearizeSrgb(g) +
    0.0722 * linearizeSrgb(b);
  return L > 0.179 ? '#111114' : '#FFFFFF';
}
