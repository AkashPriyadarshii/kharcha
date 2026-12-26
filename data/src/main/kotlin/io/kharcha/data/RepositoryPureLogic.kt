package io.kharcha.data

import io.kharcha.engine.StoredTransaction

/**
 * Pure helpers behind [KharchaRepositoryImpl] (no Android types, JVM-testable).
 *
 * contentHash convention (KharchaDb.kt:549-568,664-682): the DB does NOT
 * compute a hash on insert — it stores `tx.contentHash` verbatim and treats
 * "" / "0" as placeholder (exempt from disambiguation/dedupe). Manual/unsourced
 * rows therefore carry "0"; a blank hash normalizes to "0" here, a real
 * capture hash passes through untouched.
 */
fun StoredTransaction.normalizedForInsert(): StoredTransaction =
    if (contentHash.isBlank()) copy(contentHash = "0") else this

/** Defensive live filter; `KharchaDb.getAllLive()` already excludes deleted rows. */
fun liveOnly(rows: List<StoredTransaction>): List<StoredTransaction> =
    rows.filter { !it.isDeleted }

/** Live rows flagged for review. */
fun needsReviewCountOf(rows: List<StoredTransaction>): Int =
    rows.count { !it.isDeleted && it.needsReview }

/**
 * JS updateTx `fieldChanged` (useKharchaStore.ts:3346-3352), minus amount:
 * this seam's update carries no `amountPaise` (`KharchaDb.updateTransaction`
 * has none), so an amount-only correction cannot register as changed here.
 * `isIncome == null` means "leave unchanged" (JS `nextIsIncome !== undefined`)
 * and never itself counts as a change. `note` compares against the stored
 * value as-is (JS `currentTx.note ?? null`): a stored null vs "" differ,
 * so null -> "" IS a change.
 */
fun transactionFieldChanged(
    current: StoredTransaction,
    merchant: String,
    category: String,
    note: String?,
    isIncome: Boolean?,
): Boolean =
    merchant != current.merchant ||
        category != current.category ||
        note != current.note ||
        (isIncome != null && isIncome != current.isIncome)

/**
 * Correction classification for one repository `updateTransaction` save
 * (useKharchaStore.ts:3358-3360): null when the row is absent from the
 * pre-read live list (unknown or soft-deleted id — JS `currentTx` is
 * undefined there), else [classifyCorrectionEvent] over the pre-save
 * `needsReview` flag.
 */
fun correctionKindForUpdate(
    current: StoredTransaction?,
    merchant: String,
    category: String,
    note: String?,
    isIncome: Boolean?,
): CorrectionEventKind? =
    if (current == null) {
        null
    } else {
        classifyCorrectionEvent(
            wasNeedsReview = current.needsReview,
            fieldChanged = transactionFieldChanged(current, merchant, category, note, isIncome),
        )
    }

// NOTE (doubt review 2026-12-19): listener-bound is NOT a pure function of
// the Settings.Secure string — engine semantics is the live
// KharchaNotificationListenerService.isBound() volatile flag (connected),
// so there is deliberately no pure helper here. See KharchaRepositoryImpl.
