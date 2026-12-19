package io.kharcha.nativeapp.ui

import io.kharcha.engine.InboxItem
import io.kharcha.engine.api.KharchaRepository

/**
 * TEMPORARY BRIDGE to the seam-v2 contract (parallel agent, not yet on this
 * branch). These are exactly the four methods seam-v2 adds to
 * [KharchaRepository]; they live here because the real interface + data impl
 * land outside `app/` and cannot be edited from this wave.
 *
 * TODO(port): at seam-v2 merge, DELETE this interface, drop the cast in
 * [asRepositoryActions], and call the same signatures directly on
 * [KharchaRepository] (the real impl will then satisfy them via the seam).
 * Until then: DEBUG fake implements this interface (preview actions work);
 * the release impl does not, so the cast returns null and call sites disable
 * themselves with honest "not available yet" text instead of failing to
 * compile or silently no-opping.
 */
interface RepositoryActions {
    fun updateTransaction(id: Long, merchant: String, category: String, note: String?, isIncome: Boolean?): Boolean

    fun updateTransactionPreservingReview(id: Long, merchant: String, category: String, note: String?, isIncome: Boolean?): Boolean

    fun unrecognizedInbox(limit: Int): List<InboxItem>

    fun setInboxOutcome(id: Long, kind: String?, reason: String?)
}

/** Null when the seam-v2 methods are not on this repository build yet. */
internal fun KharchaRepository.asRepositoryActions(): RepositoryActions? =
    this as? RepositoryActions
