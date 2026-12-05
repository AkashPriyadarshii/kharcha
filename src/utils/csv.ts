import type { KharchaTransaction } from '../../modules/kharcha-engine';

export function escapeCsvCell(value: unknown, alwaysQuote = false): string {
  const raw = String(value ?? '');
  const safe = /^[\s\t\r\n]*[=+\-@]|^[\t\r\n]/.test(raw) ? `'${raw}` : raw;
  if (alwaysQuote || /[",\n\r]/.test(safe)) {
    return `"${safe.replace(/"/g, '""')}"`;
  }
  return safe;
}

export function buildTransactionsCsv(transactions: readonly KharchaTransaction[]): string {
  const header = 'id,date,merchant,category,type,amount_inr,payment_method,upi_ref,note';
  const rows = transactions.map((t) => {
    const date = new Date(t.timestampMs).toISOString();
    const merchant = escapeCsvCell(t.merchant, true);
    const category = escapeCsvCell(t.category, true);
    const type = t.isIncome ? 'income' : 'debit';
    const amount = (t.amountPaise / 100).toFixed(2);
    const method = escapeCsvCell(t.paymentMethod);
    const ref = escapeCsvCell(t.upiRef);
    const note = escapeCsvCell(t.note, true);
    return [escapeCsvCell(t.id), date, merchant, category, type, amount, method, ref, note].join(',');
  });
  return [header, ...rows].join('\n');
}
