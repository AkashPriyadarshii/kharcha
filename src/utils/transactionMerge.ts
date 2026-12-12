// Merge-by-id union for a hydrate set: the native snapshot must not
// clobber local mutations made while the read was in flight. Native rows
// win (in native order) except ids present at pass start but absent from
// the current local rows (deleted during flight), which drop out; local
// rows added during flight (absent from both the pass-start ids and the
// native snapshot) survive appended in local order. Pure: inputs are
// never mutated and the result is a new array.
export function mergeHydratedTransactions<T extends { id: number }>(
  nativeRows: readonly T[],
  localStartIds: ReadonlySet<number>,
  localNowRows: readonly T[],
): T[] {
  const localNowIds = new Set(localNowRows.map((t) => t.id));
  const nativeIds = new Set(nativeRows.map((t) => t.id));
  const keptNative = nativeRows.filter(
    (t) => !(localStartIds.has(t.id) && !localNowIds.has(t.id)),
  );
  const addedLocal = localNowRows.filter(
    (t) => !nativeIds.has(t.id) && !localStartIds.has(t.id),
  );
  return [...keptNative, ...addedLocal];
}
