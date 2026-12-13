/**
 * Snapshot outcome counters over current transaction / inbox rows (pure).
 *
 * This counts record STATES as they exist now; it is not an event log.
 * `corrected` is a snapshot bucket, not a fix count: live, non-pending rows
 * with `userEdited === true`. The store's `updateTx` sets
 * `needsReview:false, userEdited:true` on ANY edit/approve, so approve-as-is
 * lands in `corrected` indistinguishable from a fix, and edits to
 * never-reviewed rows also count as corrected. `editedAmongReviewed` is
 * therefore the userEdited share of the reviewed pool
 * (corrected + still-pending), not a correction/fix rate; `editedAmongLive`
 * is the same bucket over all live rows. True fix-history now lives in the
 * store's persisted correctionEventCounters (approve-as-is vs fix-fields vs
 * edit-never-reviewed, incremented at edit time in updateTx); this snapshot
 * util remains for state-shaped queries only.
 *
 * Flags are read strictly (`=== true`), matching the booleans the store
 * writes; truthy non-boolean values do not count.
 *
 * Precedence (partition — every well-formed row lands in exactly one tx class):
 * deleted > pendingReview > corrected > untouched.
 * Null/non-object rows are ignored defensively (unreachable under the TS
 * types); the partition claim applies to well-formed rows.
 * Inbox rows use their existing status field; unknown statuses count only
 * toward the inbox total. Rates are null when their denominator is 0.
 */

export interface ReviewOutcomeTxLike {
  needsReview: boolean;
  userEdited?: boolean;
  isDeleted?: boolean;
}

export interface ReviewOutcomeInboxLike {
  status: string;
}

export interface ReviewOutcomes {
  total: number;
  live: number;
  deleted: number;
  pendingReview: number;
  /** Snapshot bucket: live, non-pending rows with userEdited (approved-or-fixed). */
  corrected: number;
  untouched: number;
  /** corrected / (corrected + pendingReview); userEdited share of reviewed pool, or null when empty. */
  editedAmongReviewed: number | null;
  /** corrected / live; userEdited share of live rows, or null when there are no live rows. */
  editedAmongLive: number | null;
  inboxTotal: number;
  inboxPending: number;
  inboxTaught: number;
  inboxDismissed: number;
  /** taught / (taught + dismissed), or null when nothing is resolved. */
  inboxTeachRate: number | null;
}

export function countReviewOutcomes(
  txs: readonly ReviewOutcomeTxLike[],
  inbox: readonly ReviewOutcomeInboxLike[] = [],
): ReviewOutcomes {
  const rows = Array.isArray(txs) ? txs : [];
  const inboxRows = Array.isArray(inbox) ? inbox : [];

  let deleted = 0;
  let pendingReview = 0;
  let corrected = 0;
  let untouched = 0;
  for (const tx of rows) {
    if (!tx || typeof tx !== 'object') continue;
    if (tx.isDeleted === true) deleted += 1;
    else if (tx.needsReview === true) pendingReview += 1;
    else if (tx.userEdited === true) corrected += 1;
    else untouched += 1;
  }
  const counted = deleted + pendingReview + corrected + untouched;
  const live = pendingReview + corrected + untouched;

  let inboxTotal = 0;
  let inboxPending = 0;
  let inboxTaught = 0;
  let inboxDismissed = 0;
  for (const item of inboxRows) {
    if (!item || typeof item !== 'object') continue;
    inboxTotal += 1;
    if (item.status === 'pending') inboxPending += 1;
    else if (item.status === 'taught') inboxTaught += 1;
    else if (item.status === 'dismissed') inboxDismissed += 1;
  }

  const reviewedPool = corrected + pendingReview;
  const resolvedInbox = inboxTaught + inboxDismissed;

  return {
    total: counted,
    live,
    deleted,
    pendingReview,
    corrected,
    untouched,
    editedAmongReviewed: reviewedPool > 0 ? corrected / reviewedPool : null,
    editedAmongLive: live > 0 ? corrected / live : null,
    inboxTotal,
    inboxPending,
    inboxTaught,
    inboxDismissed,
    inboxTeachRate: resolvedInbox > 0 ? inboxTaught / resolvedInbox : null,
  };
}
