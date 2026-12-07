/**
 * Masks sensitive tokens in raw bank/UPI SMS messages before generating a
 * support or teach report: OTPs, UPI/UTR/RRN refs, card masks, and 4+ digit
 * account numbers, while preserving currency amounts and dates.
 */
export function redactSensitiveSms(rawBody: string): string {
  const trimmed = rawBody.trim();
  if (!trimmed) return '';

  let out = trimmed;

  // 1. Mask OTPs (4-8 digits following OTP / verification code keywords)
  out = out.replace(
    /\b(otp|one[\s-]*time[\s-]*password|verification\s*code|passcode)\b(\s*(?:is|:|-))?\s*\d{4,8}\b/gi,
    (_m, kw: string, sep?: string) => `${kw}${sep ?? ' '}[OTP]`,
  );

  // 2. Mask UPI VPAs (e.g. zomato@okaxis, 9876543210@ybl)
  out = out.replace(/[a-z0-9._%+-]+@[a-z0-9.-]+/gi, '[VPA]');

  // 3. Mask UPI refs / UTR / RRN / Ref No / Txn ID (including hyphenated IDs)
  out = out.replace(
    /\b(upi\s*ref(?:\s*no\.?)?|utr(?:\s*no\.?)?|rrn|ref(?:\s*no\.?)?|txn\s*id)\b(\s*(?:is|:|-|\.))?\s*[A-Z0-9][A-Z0-9-]{4,28}[A-Z0-9]\b/gi,
    (_m, label: string, sep?: string) => `${label}${sep ?? ' '}[UPI_REF]`,
  );
  out = out.replace(/\bUPI\/[A-Z0-9][A-Z0-9-]{4,28}[A-Z0-9]\b/gi, 'UPI/[UPI_REF]');

  // 4. Mask card numbers / card masks (e.g. "Card ending 9876", "Card XXXX5512", "XX1234", "****1234")
  out = out.replace(
    /\b(card(?:\s+(?:ending(?:\s+in)?|no\.?|number))?)\s*(?:[xX*]+\s*-?\s*)?\d{3,4}\b/gi,
    (_m, prefix: string) => `${prefix} [CARD]`,
  );
  out = out.replace(/(?<![A-Za-z0-9])[xX*]{2,}\s*-?\s*\d{4}\b/g, '[CARD]');

  // 5. Mask account numbers with A/c / Ac / Acct / Account prefix (including X123)
  out = out.replace(
    /\b(a\/c|acct|account|ac)(\s*(?:no\.?|number))?(\s*(?:is|:|-))?\s*(?:[xX*]+\s*-?\s*\d{3,18}|\d{4,18})\b/gi,
    (_m, prefix: string, noPart?: string, sep?: string) =>
      `${prefix}${noPart ?? ''}${sep ?? ' '}[ACCOUNT]`,
  );

  // 6. Mask Avl Bal / Available Balance / Avl Limit / Credit Limit amounts
  out = out.replace(
    /\b((?:avl\.?|available)\s*(?:bal(?:ance)?|limit)|credit\s*limit)\b(\s*(?:is|:|-))?\s*(?:(?:Rs\.?|INR|₹)\s*)?[\d,]+(?:\.\d{1,2})?/gi,
    (_m, label: string, sep?: string) => `${label}${sep ?? ' '}[BALANCE]`,
  );

  // 7. Mask any remaining standalone 4+ digit numbers while preserving currency amounts and dates
  out = out.replace(
    /(?:(?:Rs\.?|INR|₹)\s*[\d,]+(?:\.\d{1,2})?|\b\d{1,2}[-/]\d{1,2}[-/]\d{2,4}\b|\b\d{4}[-/]\d{1,2}[-/]\d{1,2}\b)|(\b\d{4,}\b)/gi,
    (fullMatch: string, bareDigits?: string) =>
      bareDigits ? '[REDACTED]' : fullMatch,
  );

  return out;
}
