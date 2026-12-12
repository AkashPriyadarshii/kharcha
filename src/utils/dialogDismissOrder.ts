/**
 * Hardware-BACK precedence for the dialogs owned by ProfileSettingsSections.
 *
 * Every dialog in that component is a React Native `Modal`, and on Android a
 * Modal window handles BACK itself via `onRequestClose`, so this order only
 * matters for the JS `BackHandler` fallback (and for any future non-Modal
 * overlay). It is still the single source of truth so the two paths cannot
 * drift apart.
 *
 * Top-most first. Keys follow the dialogs' visual stacking: a confirm opened
 * from a sheet sits above it, and sheets stack in render order (later sibling
 * mounts on top).
 */

export type DialogKey =
  | 'confirmRestore'
  | 'confirmWipe'
  | 'aboutSheet'
  | 'restoreSheet'
  | 'exportSheet'
  | 'licenses'
  | 'privacyPolicy'
  | 'confirmSmsDisclosure';

export interface OpenDialogs {
  aboutSheet?: boolean;
  restoreSheet?: boolean;
  exportSheet?: boolean;
  confirmRestore?: boolean;
  confirmWipe?: boolean;
  licenses?: boolean;
  privacyPolicy?: boolean;
  confirmSmsDisclosure?: boolean;
}

export interface DismissState extends OpenDialogs {
  restoring?: boolean;
  wiping?: boolean;
  csvBusy?: boolean;
  biometricBusy?: boolean;
}

export type DismissDecision =
  | { action: 'consume' }
  | { action: 'dismiss'; dialog: DialogKey }
  | { action: 'passThrough' };

// Confirms are hoisted above the sheets that spawn them only because they are
// the one nesting that co-occurs. If a future dialog can open on top of a
// sheet that is not its spawner, add the pair to the test matrix before
// relying on this list.
const TOP_FIRST: readonly DialogKey[] = [
  'confirmRestore',
  'confirmWipe',
  'aboutSheet',
  'restoreSheet',
  'exportSheet',
  'licenses',
  'privacyPolicy',
  'confirmSmsDisclosure',
];

export function topDialog(open: OpenDialogs): DialogKey | null {
  return TOP_FIRST.find((key) => open[key] === true) ?? null;
}

export function dialogDismissDecision(state: DismissState): DismissDecision {
  if (state.restoring || state.wiping || state.csvBusy || state.biometricBusy) {
    return { action: 'consume' };
  }
  const dialog = topDialog(state);
  return dialog ? { action: 'dismiss', dialog } : { action: 'passThrough' };
}
