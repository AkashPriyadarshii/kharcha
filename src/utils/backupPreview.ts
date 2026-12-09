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
    return { error: 'Invalid JSON' };
  }
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    return { error: 'Invalid backup JSON: missing transactions array' };
  }
  const transactions = (parsed as { transactions?: unknown }).transactions;
  if (!Array.isArray(transactions)) {
    return { error: 'Invalid backup JSON: missing transactions array' };
  }
  return { count: transactions.length };
}
