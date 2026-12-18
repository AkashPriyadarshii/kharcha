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

// NOTE (doubt review 2026-12-19): listener-bound is NOT a pure function of
// the Settings.Secure string — engine semantics is the live
// KharchaNotificationListenerService.isBound() volatile flag (connected),
// so there is deliberately no pure helper here. See KharchaRepositoryImpl.
