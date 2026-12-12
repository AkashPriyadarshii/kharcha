// Merge-by-id union for a hydrate set: local adds/deletes made while the
// native read was in flight must not be clobbered. Native rows win (in
// native order) except ids present at pass start but absent from the
// current local rows (deleted during flight), which drop out; local rows
// added during flight (absent from both the pass-start ids and the native
// snapshot) survive appended in local order. When localStartRows is
// provided, an id present in both lists whose localNow row is a different
// object than the pass-start row (edited during flight) resolves to the
// localNow version at the native position; untouched rows (reference-
// equal, or absent from localStartRows) keep the native version. The
// deleted-during-flight rule is applied first, so an edited-then-deleted
// row still drops out. Add-then-delete / delete-then-restore inside one
// flight can stray until the next hydrate self-heals, as can wholesale
// replacements (restore/reconcile) whose new row objects read as edits.
// Pure: inputs are never mutated and the result is a new array.
export function mergeHydratedTransactions<T extends { id: number }>(
  nativeRows: readonly T[],
  localStartIds: ReadonlySet<number>,
  localNowRows: readonly T[],
  localStartRows?: ReadonlyMap<number, T>,
): T[] {
  const localNowIds = new Set(localNowRows.map((t) => t.id));
  const nativeIds = new Set(nativeRows.map((t) => t.id));
  const localNowById = localStartRows
    ? new Map(localNowRows.map((t) => [t.id, t] as const))
    : null;
  const keptNative = nativeRows
    .filter((t) => !(localStartIds.has(t.id) && !localNowIds.has(t.id)))
    .map((t) => {
      if (!localStartRows || !localNowById || !localStartRows.has(t.id)) return t;
      const localNow = localNowById.get(t.id);
      if (localNow === undefined || localNow === t) return t;
      return localNow !== localStartRows.get(t.id) ? localNow : t;
    });
  const addedLocal = localNowRows.filter(
    (t) => !nativeIds.has(t.id) && !localStartIds.has(t.id),
  );
  return [...keptNative, ...addedLocal];
}
