export type ManualEntryMode = 'expense' | 'income' | 'transfer';

export interface ManualEntryModeOption {
  key: ManualEntryMode;
  label: string;
}

export const MANUAL_ENTRY_MODES: ReadonlyArray<ManualEntryModeOption> = [
  { key: 'expense', label: 'Expense' },
  { key: 'income', label: 'Income' },
  { key: 'transfer', label: 'Transfer' },
];

export interface ManualEntryConfig {
  isIncome: boolean;
  category: string;
  defaultMerchant: string;
  title: string;
  submitLabel: string;
}

export function resolveManualEntryConfig(
  mode: ManualEntryMode,
  currentCategory: string,
): ManualEntryConfig {
  if (mode === 'income') {
    return {
      isIncome: true,
      category: 'Income',
      defaultMerchant: 'Income',
      title: 'Add Income',
      submitLabel: 'Add Income',
    };
  }
  if (mode === 'transfer') {
    return {
      isIncome: false,
      category: 'Transfer',
      defaultMerchant: 'Self Transfer',
      title: 'Add Transfer',
      submitLabel: 'Add Transfer',
    };
  }
  const normalizedCategory =
    currentCategory === 'Income' || currentCategory === 'Transfer' || !currentCategory
      ? 'Food'
      : currentCategory;
  return {
    isIncome: false,
    category: normalizedCategory,
    defaultMerchant: 'Cash Expense',
    title: 'Add Expense',
    submitLabel: 'Add Expense',
  };
}
