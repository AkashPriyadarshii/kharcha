import type { ThemeMode } from './tokens';

/**
 * Next preference in the home button's 3-way cycle:
 * light -> dark -> system -> light.
 *
 * Pure and RN-free so node:test can import it directly; tokens.ts
 * re-exports it for app code. The type-only import above is erased at
 * runtime, so there is no runtime cycle back into tokens.ts.
 */
export function nextThemeMode(mode: ThemeMode): ThemeMode {
  return mode === 'light' ? 'dark' : mode === 'dark' ? 'system' : 'light';
}
