export type ReclassifyKind = 'OWN_TRANSFER' | 'REFUND' | 'LOAN' | 'SAVING';

export interface ReclassifyOption {
  id: ReclassifyKind;
  label: string;
  description: string;
}

export const RECLASSIFY_OPTIONS: readonly ReclassifyOption[] = [
  {
    id: 'OWN_TRANSFER',
    label: 'Own Transfer',
    description: 'Move between your own accounts (excluded from monthly spend)',
  },
  {
    id: 'REFUND',
    label: 'Refund',
    description: 'Money returned to your account (excluded from monthly spend)',
  },
  {
    id: 'LOAN',
    label: 'Loan',
    description: 'Money lent, borrowed, or EMI repayment',
  },
  {
    id: 'SAVING',
    label: 'Saving',
    description: 'Moved to savings, FD, or investment (excluded from monthly spend)',
  },
] as const;

export interface ReclassifiableTransaction {
  category: string;
  isIncome: boolean;
  note?: string | null;
}

export interface ReclassifiedFields {
  category: string;
  isIncome: boolean;
  note: string;
}

const RECLASSIFY_CONFIG: Record<
  ReclassifyKind,
  { category: string; isIncome?: boolean; tag: string }
> = {
  OWN_TRANSFER: {
    category: 'Transfer',
    isIncome: false,
    tag: '[Own Transfer]',
  },
  REFUND: {
    category: 'Refund',
    isIncome: true,
    tag: '[Refund]',
  },
  LOAN: {
    category: 'Loan',
    tag: '[Loan]',
  },
  SAVING: {
    category: 'Transfer',
    isIncome: false,
    tag: '[Saving]',
  },
};

function appendReclassifyTag(note: string | null | undefined, tag: string): string {
  const trimmed = (note ?? '').trim();
  if (!trimmed) return tag;
  if (trimmed.includes(tag)) return trimmed;
  return `${trimmed} · ${tag}`;
}

/**
 * Computes updated `{ category, isIncome, note }` fields for a transaction
 * reclassified via "What Was This?" so Own Transfers, Refunds, and Savings
 * do not inflate monthly spend.
 */
export function applyReclassification(
  tx: ReclassifiableTransaction,
  kind: ReclassifyKind,
): ReclassifiedFields {
  const cfg = RECLASSIFY_CONFIG[kind];
  return {
    category: cfg.category,
    isIncome: cfg.isIncome ?? tx.isIncome,
    note: appendReclassifyTag(tx.note, cfg.tag),
  };
}
