package io.kharcha.logic

/**
 * Structural bound of the JS port's `T extends { id: number }` (PORTING_RULES §4:
 * JS safe-int `number` -> `Long`; transaction ids are `Long` in `:data`).
 */
interface MergeRow {
    val id: Long
}

/**
 * Port of `mergeHydratedTransactions` (kharcha `src/utils/transactionMerge.ts`).
 *
 * Merge-by-id union for a hydrate set: local adds/deletes made while the native read
 * was in flight must not be clobbered. Native rows win (in native order) except ids
 * present at pass start but absent from the current local rows (deleted during flight),
 * which drop out; local rows added during flight (absent from both the pass-start ids
 * and the native snapshot) survive appended in local order. When [localStartRows] is
 * provided, an id present in both lists whose localNow row is a different object than
 * the pass-start row (edited during flight) resolves to the localNow version at the
 * native position; untouched rows (reference-equal, or absent from [localStartRows])
 * keep the native version. The deleted-during-flight rule is applied first, so an
 * edited-then-deleted row still drops out. Add-then-delete / delete-then-restore inside
 * one flight can stray until the next hydrate self-heals, as can wholesale replacements
 * (restore/reconcile) whose new row objects read as edits.
 *
 * Behavioural traps preserved from the JS (mechanical parity, never silently fixed):
 * - Reference identity, not equality: `localNow === nativeRow` and
 *   `localNow !== startRow` use Kotlin `===` / `!==`. A data-class `==` here would
 *   treat a content-identical new object as untouched.
 * - Last-wins key collisions: `new Map`/`new Set` over the row arrays keep the last
 *   duplicate id, matched by `associateBy` / `mapTo(HashSet())`.
 * - Empty [localStartRows] is not the same as `null`: JS only checks truthiness, so
 *   an empty map still enables the edit-preference branch.
 * - Order is native order then local-added order; filters are stable and nothing sorts.
 * - Deleted-during-flight filter runs before the edit preference.
 *
 * Pure: inputs are never mutated and the result is a new list.
 */
fun <T : MergeRow> mergeHydratedTransactions(
    nativeRows: List<T>,
    localStartIds: Set<Long>,
    localNowRows: List<T>,
    localStartRows: Map<Long, T>? = null,
): List<T> {
    val localNowIds = localNowRows.mapTo(HashSet()) { it.id }
    val nativeIds = nativeRows.mapTo(HashSet()) { it.id }
    val localNowById: Map<Long, T>? =
        if (localStartRows != null) localNowRows.associateBy { it.id } else null
    val keptNative = nativeRows
        .filter { t -> !(localStartIds.contains(t.id) && !localNowIds.contains(t.id)) }
        .map { t ->
            if (localStartRows == null || localNowById == null || !localStartRows.containsKey(t.id)) {
                t
            } else {
                val localNow = localNowById[t.id]
                when {
                    localNow == null -> t
                    localNow === t -> t
                    localNow !== localStartRows[t.id] -> localNow
                    else -> t
                }
            }
        }
    val addedLocal = localNowRows.filter { t ->
        !nativeIds.contains(t.id) && !localStartIds.contains(t.id)
    }
    return keptNative + addedLocal
}
