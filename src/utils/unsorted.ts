export interface UnsortedTxLike {
  id: number;
  category: string;
  isIncome: boolean;
  isDeleted?: boolean;
  needsReview?: boolean;
  timestampMs: number;
  paymentMethod?: string | null;
}

export function isUnsortedTx(tx: UnsortedTxLike): boolean {
  if (tx.isIncome || tx.isDeleted) return false;
  if (tx.category === 'Transfer' || tx.paymentMethod === 'TRANSFER') return false;
  return tx.category === 'Other' || tx.needsReview === true;
}

export function selectUnsortedQueue<T extends UnsortedTxLike>(txs: readonly T[]): T[] {
  return txs.filter(isUnsortedTx).sort((a, b) => a.timestampMs - b.timestampMs);
}
