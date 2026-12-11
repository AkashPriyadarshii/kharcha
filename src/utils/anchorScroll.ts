/**
 * Pure offset decision for the merged /profile screen's pending-anchor
 * scroll. `offsets` holds layout measurements registered by onLayout
 * sites; `sectionId` is the requested anchor (already kebab-normalized by
 * the caller, but re-validated here — untrusted route params degrade to
 * null = no scroll). 'appearance' is nested inside the Preferences card,
 * so it resolves only when both the card base ('preferences-card') and
 * the picker's relative offset ('appearance-relative') have landed;
 * until then it stays pending (null) and registration re-asks.
 */
export function resolveAnchorOffset(
  offsets: ReadonlyMap<string, number>,
  sectionId: unknown,
): number | null {
  if (typeof sectionId !== 'string' || sectionId.trim() === '') return null;
  const id = sectionId.trim().toLowerCase();
  if (id === 'appearance') {
    const base = offsets.get('preferences-card');
    const relative = offsets.get('appearance-relative');
    return base === undefined || relative === undefined ? null : base + relative;
  }
  return offsets.get(id) ?? null;
}
