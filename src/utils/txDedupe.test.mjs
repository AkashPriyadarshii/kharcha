import test from 'node:test';
import assert from 'node:assert/strict';
import {
  isSameUpiTransaction,
  isSameCharge,
  isParseArtifact,
  dedupeTransactions,
} from './txDedupe.ts';

const BASE_TIME = 1_700_000_000_000;
const MINUTE = 60_000;
const HOUR = 3_600_000;

function makeTx(overrides = {}) {
  return {
    id: 1,
    amountPaise: 34000,
    merchant: 'Zomato',
    category: 'Food',
    isIncome: false,
    upiRef: '623829102812',
    balancePaise: 1240000,
    accountMask: '1234',
    bankName: 'HDFC',
    needsReview: false,
    paymentMethod: 'UPI',
    note: null,
    sender: 'AD-HDFCBK-S',
    timestampMs: BASE_TIME,
    contentHash: 'hash-1',
    isDeleted: false,
    ...overrides,
  };
}

test('isSameUpiTransaction: matches identical 12-digit upiRef within 24h, same amount, isIncome, compatible accountMask', () => {
  const a = makeTx({ sender: 'AD-HDFCBK-S', accountMask: '1234', timestampMs: BASE_TIME });
  const b = makeTx({ id: 2, sender: 'com.phonepe.app', accountMask: null, timestampMs: BASE_TIME + 2 * HOUR });
  assert.equal(isSameUpiTransaction(a, b), true);

  const c = makeTx({ id: 3, accountMask: 'XX1234', timestampMs: BASE_TIME + 24 * HOUR });
  assert.equal(isSameUpiTransaction(a, c), true);
});

test('isSameUpiTransaction: rejects non-12-digit or mismatched upiRef, >24h, amount, isIncome, or conflicting accountMask', () => {
  const a = makeTx();
  assert.equal(isSameUpiTransaction(a, makeTx({ upiRef: null })), false);
  assert.equal(isSameUpiTransaction(a, makeTx({ upiRef: '123456' })), false);
  assert.equal(isSameUpiTransaction(a, makeTx({ upiRef: '623829102813' })), false);
  assert.equal(isSameUpiTransaction(a, makeTx({ timestampMs: BASE_TIME + 24 * HOUR + 1 })), false);
  assert.equal(isSameUpiTransaction(a, makeTx({ amountPaise: 34100 })), false);
  assert.equal(isSameUpiTransaction(a, makeTx({ isIncome: true })), false);
  assert.equal(isSameUpiTransaction(a, makeTx({ accountMask: '5678' })), false);
});

test('isSameCharge: matches cross-channel Notification vs SMS on normalized bankName, merchant, amountPaise within 10 min', () => {
  const sms = makeTx({
    upiRef: null,
    sender: 'AD-HDFCBK-S',
    bankName: 'HDFC Bank',
    merchant: 'Zomato Pvt Ltd',
    amountPaise: 45000,
    timestampMs: BASE_TIME,
  });
  const notif = makeTx({
    id: 2,
    upiRef: null,
    sender: 'com.google.android.apps.nbu.paisa.user',
    bankName: 'hdfc',
    merchant: 'ZOMATO',
    amountPaise: 45000,
    timestampMs: BASE_TIME + 5 * MINUTE,
  });
  assert.equal(isSameCharge(sms, notif), true);
  assert.equal(isSameCharge(notif, sms), true);
});

test('isSameCharge: rejects same-channel, >10 min window, or mismatched bank/merchant/amount/isIncome', () => {
  const sms1 = makeTx({ upiRef: null, sender: 'AD-HDFCBK-S', bankName: 'HDFC', merchant: 'Starbucks' });
  const sms2 = makeTx({ id: 2, upiRef: null, sender: 'VM-HDFCBK-T', bankName: 'HDFC', merchant: 'Starbucks', timestampMs: BASE_TIME + 2 * MINUTE });
  assert.equal(isSameCharge(sms1, sms2), false);

  const notifTooLate = makeTx({ id: 3, upiRef: null, sender: 'com.phonepe.app', bankName: 'HDFC', merchant: 'Starbucks', timestampMs: BASE_TIME + 11 * MINUTE });
  assert.equal(isSameCharge(sms1, notifTooLate), false);

  const notifDiffBank = makeTx({ id: 4, upiRef: null, sender: 'com.phonepe.app', bankName: 'ICICI', merchant: 'Starbucks', timestampMs: BASE_TIME + MINUTE });
  assert.equal(isSameCharge(sms1, notifDiffBank), false);

  const notifDiffMerchant = makeTx({ id: 5, upiRef: null, sender: 'com.phonepe.app', bankName: 'HDFC', merchant: 'Blue Tokai', timestampMs: BASE_TIME + MINUTE });
  assert.equal(isSameCharge(sms1, notifDiffMerchant), false);

  const notifDiffAmount = makeTx({ id: 6, upiRef: null, sender: 'com.phonepe.app', bankName: 'HDFC', merchant: 'Starbucks', amountPaise: 25000, timestampMs: BASE_TIME + MINUTE });
  assert.equal(isSameCharge(sms1, notifDiffAmount), false);
});

test('isParseArtifact: detects Avl Limit capture and dropped decimal, and respects userEdited', () => {
  const avlArtifact = makeTx({
    id: 10,
    amountPaise: 5000000,
    merchant: 'Avl Limit Rs 50000',
    needsReview: true,
    upiRef: '623829102812',
  });
  const cleanTx = makeTx({
    id: 11,
    amountPaise: 34000,
    merchant: 'Zomato',
    balancePaise: 5000000,
    needsReview: false,
    upiRef: '623829102812',
  });
  assert.equal(isParseArtifact(avlArtifact, cleanTx), true);

  // User-edited transaction must never be overwritten
  const userEditedArtifact = makeTx({
    ...avlArtifact,
    userEdited: true,
  });
  assert.equal(isParseArtifact(userEditedArtifact, cleanTx), false);

  // Dropped decimal: 340.50 parsed as 34050 rupees (3405000 paise) vs 34050 paise
  const droppedDecimal = makeTx({
    id: 12,
    amountPaise: 3405000,
    merchant: 'Swiggy',
    upiRef: '529018471234',
  });
  const accurateDecimal = makeTx({
    id: 13,
    amountPaise: 34050,
    merchant: 'Swiggy',
    upiRef: '529018471234',
  });
  assert.equal(isParseArtifact(droppedDecimal, accurateDecimal), true);
  assert.equal(isParseArtifact(accurateDecimal, droppedDecimal), false);

  // Truncated decimal: 340.50 parsed as 340.00 (34000 paise) vs 34050 paise
  const truncatedDecimal = makeTx({
    id: 14,
    amountPaise: 34000,
    merchant: 'Swiggy',
    upiRef: '529018471234',
  });
  assert.equal(isParseArtifact(truncatedDecimal, accurateDecimal), true);
});

test('dedupeTransactions: removes cross-channel and UPI duplicates, repairs artifacts, and preserves distinct txs', () => {
  const txs = [
    makeTx({ id: 1, upiRef: '111122223333', amountPaise: 50000, merchant: 'Swiggy', sender: 'AD-HDFCBK-S', timestampMs: BASE_TIME }),
    // UPI duplicate from notification
    makeTx({ id: 2, upiRef: '111122223333', amountPaise: 50000, merchant: 'SWIGGY', sender: 'com.phonepe.app', accountMask: null, timestampMs: BASE_TIME + 30_000 }),
    // Cross-channel duplicate without upiRef
    makeTx({ id: 3, upiRef: null, amountPaise: 25000, merchant: 'Uber India', bankName: 'ICICI Bank', sender: 'VM-ICICIB-T', timestampMs: BASE_TIME + MINUTE }),
    makeTx({ id: 4, upiRef: null, amountPaise: 25000, merchant: 'Uber', bankName: 'ICICI', sender: 'com.google.android.apps.nbu.paisa.user', timestampMs: BASE_TIME + 3 * MINUTE }),
    // Parse artifact followed by clean parse
    makeTx({ id: 5, upiRef: '999988887777', amountPaise: 3405000, merchant: 'Zomato', sender: 'AD-HDFCBK-S', timestampMs: BASE_TIME + 5 * MINUTE }),
    makeTx({ id: 6, upiRef: '999988887777', amountPaise: 34050, merchant: 'Zomato', sender: 'com.phonepe.app', timestampMs: BASE_TIME + 5 * MINUTE + 5000 }),
    // Distinct SMS charge at same merchant/amount (no upiRef, same channel)
    makeTx({ id: 7, upiRef: null, amountPaise: 25000, merchant: 'Uber India', bankName: 'ICICI Bank', sender: 'VM-ICICIB-T', timestampMs: BASE_TIME + 4 * MINUTE }),
  ];

  const result = dedupeTransactions(txs);
  assert.equal(result.duplicatesRemoved, 2);
  assert.equal(result.repaired, 1);
  assert.equal(result.unique.length, 4);

  const repairedTx = result.unique.find((t) => t.id === 5);
  assert.ok(repairedTx);
  assert.equal(repairedTx.amountPaise, 34050);
});

test('dedupeTransactions: symmetric artifact check drops incoming artifact when clean tx came first', () => {
  const cleanFirst = makeTx({
    id: 20,
    upiRef: '777766665555',
    amountPaise: 34050,
    merchant: 'Swiggy',
    sender: 'com.phonepe.app',
    timestampMs: BASE_TIME,
  });
  const artifactLater = makeTx({
    id: 21,
    upiRef: '777766665555',
    amountPaise: 3405000,
    merchant: 'Swiggy',
    sender: 'AD-HDFCBK-S',
    timestampMs: BASE_TIME + 10_000,
  });

  const result = dedupeTransactions([cleanFirst, artifactLater]);
  assert.equal(result.unique.length, 1);
  assert.equal(result.unique[0].id, 20);
  assert.equal(result.unique[0].amountPaise, 34050);
  assert.equal(result.duplicatesRemoved, 1);
});

test('dedupeTransactions: preserves existing metadata fields when repairing artifact', () => {
  const artifact = makeTx({
    id: 30,
    upiRef: '888877776666',
    amountPaise: 5000000,
    merchant: 'Avl Limit Rs 50000',
    category: 'Food',
    accountMask: '1234',
    bankName: 'HDFC',
    paymentMethod: 'UPI',
    note: 'original note',
    sender: 'AD-HDFCBK-S',
    timestampMs: BASE_TIME,
    contentHash: 'orig-hash',
  });
  const cleaner = makeTx({
    id: 31,
    upiRef: '888877776666',
    amountPaise: 34000,
    merchant: 'Zomato',
    category: 'Other',
    accountMask: null,
    bankName: null,
    paymentMethod: null,
    balancePaise: 5000000,
    note: null,
    sender: 'com.phonepe.app',
    timestampMs: BASE_TIME + 60_000,
    contentHash: 'new-hash',
  });

  const result = dedupeTransactions([artifact, cleaner]);
  assert.equal(result.repaired, 1);
  assert.equal(result.unique.length, 1);
  const repaired = result.unique[0];
  assert.equal(repaired.id, 30);
  assert.equal(repaired.amountPaise, 34000);
  assert.equal(repaired.merchant, 'Zomato');
  assert.equal(repaired.category, 'Food');
  assert.equal(repaired.accountMask, '1234');
  assert.equal(repaired.bankName, 'HDFC');
  assert.equal(repaired.paymentMethod, 'UPI');
  assert.equal(repaired.note, 'original note');
  assert.equal(repaired.timestampMs, BASE_TIME);
  assert.equal(repaired.contentHash, 'orig-hash');
});

test('isParseArtifact: guards empty normalized merchant on incoming', () => {
  const existing = makeTx({ id: 40, merchant: 'Avl Limit Rs 500', upiRef: '123456789012' });
  const emptyNormIncoming = makeTx({ id: 41, merchant: 'Pvt Ltd', upiRef: '123456789012' });
  assert.equal(isParseArtifact(existing, emptyNormIncoming), false);
});

test('isSameCharge: rejects mismatched accountMask and distinct valid 12-digit upiRefs', () => {
  const sms = makeTx({
    id: 50,
    upiRef: null,
    sender: 'AD-HDFCBK-S',
    bankName: 'HDFC',
    merchant: 'Zomato',
    accountMask: '1234',
    timestampMs: BASE_TIME,
  });
  const notifDiffMask = makeTx({
    id: 51,
    upiRef: null,
    sender: 'com.phonepe.app',
    bankName: 'HDFC',
    merchant: 'Zomato',
    accountMask: '5678',
    timestampMs: BASE_TIME + MINUTE,
  });
  assert.equal(isSameCharge(sms, notifDiffMask), false);

  const smsWithRef = makeTx({
    id: 52,
    upiRef: '111122223333',
    sender: 'AD-HDFCBK-S',
    bankName: 'HDFC',
    merchant: 'Zomato',
    accountMask: '1234',
    timestampMs: BASE_TIME,
  });
  const notifDiffRef = makeTx({
    id: 53,
    upiRef: '444455556666',
    sender: 'com.phonepe.app',
    bankName: 'HDFC',
    merchant: 'Zomato',
    accountMask: '1234',
    timestampMs: BASE_TIME + MINUTE,
  });
  assert.equal(isSameCharge(smsWithRef, notifDiffRef), false);
});

test('isParseArtifact: blocks repair when distinct valid 12-digit upiRefs exist', () => {
  const existing = makeTx({
    id: 60,
    upiRef: '111122223333',
    amountPaise: 3405000,
    merchant: 'Swiggy',
    bankName: 'HDFC',
    sender: 'AD-HDFCBK-S',
    timestampMs: BASE_TIME,
  });
  const incoming = makeTx({
    id: 61,
    upiRef: '444455556666',
    amountPaise: 34050,
    merchant: 'Swiggy',
    bankName: 'HDFC',
    sender: 'com.phonepe.app',
    timestampMs: BASE_TIME + MINUTE,
  });
  assert.equal(isParseArtifact(existing, incoming), false);
});

test('dedupeTransactions: enforces 1-to-1 cross-channel pairing and preserves userEdited on merge', () => {
  const notif = makeTx({
    id: 70,
    upiRef: null,
    amountPaise: 25000,
    merchant: 'Zomato',
    bankName: 'HDFC',
    sender: 'com.phonepe.app',
    timestampMs: BASE_TIME,
  });
  const sms1 = makeTx({
    id: 71,
    upiRef: null,
    amountPaise: 25000,
    merchant: 'Zomato',
    bankName: 'HDFC',
    sender: 'AD-HDFCBK-S',
    timestampMs: BASE_TIME + MINUTE,
  });
  const sms2 = makeTx({
    id: 72,
    upiRef: null,
    amountPaise: 25000,
    merchant: 'Zomato',
    bankName: 'HDFC',
    sender: 'AD-HDFCBK-S',
    timestampMs: BASE_TIME + 2 * MINUTE,
  });
  const paired = dedupeTransactions([notif, sms1, sms2]);
  assert.equal(paired.unique.length, 2);
  assert.equal(paired.duplicatesRemoved, 1);

  const artifact = makeTx({
    id: 73,
    upiRef: '777788889999',
    amountPaise: 5000000,
    merchant: 'Avl Limit Rs 50000',
    needsReview: true,
    timestampMs: BASE_TIME,
  });
  const editedClean = makeTx({
    id: 74,
    upiRef: '777788889999',
    amountPaise: 50000,
    merchant: 'Uber',
    needsReview: false,
    userEdited: true,
    timestampMs: BASE_TIME + MINUTE,
  });
  const merged = dedupeTransactions([artifact, editedClean]);
  assert.equal(merged.repaired, 1);
  assert.equal(merged.unique[0].userEdited, true);
});

test('isParseArtifact: enforces accountMask compatibility on sameUpi and rejects null-UPI 10x/100x without needsReview', () => {
  const existingMask = makeTx({
    id: 80,
    upiRef: '123456789012',
    accountMask: '1111',
    amountPaise: 3405000,
    merchant: 'Swiggy',
    timestampMs: BASE_TIME,
  });
  const incomingMask = makeTx({
    id: 81,
    upiRef: '123456789012',
    accountMask: '2222',
    amountPaise: 34050,
    merchant: 'Swiggy',
    timestampMs: BASE_TIME + MINUTE,
  });
  assert.equal(isParseArtifact(existingMask, incomingMask), false);

  const smsA = makeTx({
    id: 82,
    upiRef: null,
    amountPaise: 500000,
    merchant: 'Swiggy',
    bankName: 'HDFC',
    sender: 'AD-HDFCBK-S',
    needsReview: false,
    timestampMs: BASE_TIME,
  });
  const smsB = makeTx({
    id: 83,
    upiRef: null,
    amountPaise: 50000,
    merchant: 'Swiggy',
    bankName: 'HDFC',
    sender: 'AD-HDFCBK-S',
    needsReview: false,
    timestampMs: BASE_TIME + MINUTE,
  });
  assert.equal(isParseArtifact(smsA, smsB), false);
});

test('amount-edited row (userEdited) is never repaired back to the parsed amount', () => {
  // B4 identity contract: an amount edit keeps the capture contentHash and
  // sets userEdited, so a later re-scan of the same SMS must neither
  // overwrite the edited amount (parse-artifact repair) nor drop the row.
  const edited = makeTx({
    id: 90,
    amountPaise: 99900,
    userEdited: true,
    needsReview: false,
    contentHash: 'orig-hash',
  });
  const rescan = makeTx({
    id: 91,
    amountPaise: 34000,
    needsReview: true,
    contentHash: 'orig-hash',
    timestampMs: BASE_TIME + 5 * MINUTE,
  });
  assert.equal(isParseArtifact(edited, rescan), false);
  const { unique } = dedupeTransactions([edited, rescan]);
  const kept = unique.find((t) => t.id === 90);
  assert.ok(kept, 'edited row survives dedupe');
  assert.equal(kept.amountPaise, 99900);
  assert.equal(kept.contentHash, 'orig-hash');
});
