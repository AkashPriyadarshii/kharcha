export type BackupPreview = { count: number } | { error: string };

/**
 * Enumeration-only preview of a backup JSON payload for the restore
 * confirmation card. Full entry validation stays in `restoreFromJson`.
 */
export function summarizeBackupJson(raw: string): BackupPreview {
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch {
    return { error: 'Invalid JSON — paste the complete backup, then tap Restore again.' };
  }
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    return { error: 'Invalid backup JSON — choose a Kharcha backup file, then try again.' };
  }
  const transactions = (parsed as { transactions?: unknown }).transactions;
  if (!Array.isArray(transactions)) {
    return { error: 'Invalid backup JSON — choose a Kharcha backup file, then try again.' };
  }
  return { count: transactions.length };
}
