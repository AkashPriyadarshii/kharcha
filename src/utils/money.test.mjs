import test from 'node:test';
import assert from 'node:assert/strict';
import {
  formatPaise,
  parseRupeesToPaise,
  parseSignedRupeesToPaise,
  splitRupeeParts,
  CATEGORIES,
} from './money.ts';
import { lerpHex, chipInk } from './colorLerp.ts';
import { escapeCsvCell, buildTransactionsCsv } from './csv.ts';

function splitBill(totalPaise, count) {
  if (!Number.isInteger(totalPaise) || !Number.isInteger(count) || count <= 0 || count > 10000) return [];
  const base = Math.floor(totalPaise / count);
  const rem = totalPaise % count;
  return Array.from({ length: count }, (_, i) => base + (i < rem ? 1 : 0));
}

test('parseRupeesToPaise: exact integer paise without float drift', () => {
  assert.equal(parseRupeesToPaise('0.1') + parseRupeesToPaise('0.2'), 30);
  assert.equal(parseRupeesToPaise('2.345'), 235);
  assert.equal(parseRupeesToPaise('1,25,000.50'), 12500050);
  assert.equal(parseRupeesToPaise('-5'), null);
});

test('parseRupeesToPaise: rejects safe-integer overflow after x100', () => {
  assert.equal(parseRupeesToPaise('9007199254740991'), null);
  assert.equal(parseRupeesToPaise('90071992547409.91'), 9007199254740991);
  assert.equal(parseRupeesToPaise('90071992547410.00'), null);
});

test('parseSignedRupeesToPaise: signed integer paise without float drift', () => {
  assert.equal(parseSignedRupeesToPaise('1500'), 150000);
  assert.equal(parseSignedRupeesToPaise('-900.25'), -90025);
  assert.equal(parseSignedRupeesToPaise('-1,250.50'), -125050);
  assert.equal(parseSignedRupeesToPaise('-0.00'), 0);
  assert.equal(Object.is(parseSignedRupeesToPaise('-0'), 0), true);
  assert.equal(parseSignedRupeesToPaise(''), null);
  assert.equal(parseSignedRupeesToPaise('--5'), null);
});

test('CATEGORIES: includes Transport, Bills, and Health', () => {
  assert.ok(CATEGORIES.includes('Transport'));
  assert.ok(CATEGORIES.includes('Bills'));
  assert.ok(CATEGORIES.includes('Health'));
});

test('splitBill: remainder-preserving exact paise sum', () => {
  const parts = splitBill(10000, 3);
  assert.deepEqual(parts, [3334, 3333, 3333]);
  assert.equal(parts.reduce((a, b) => a + b, 0), 10000);
  assert.deepEqual(splitBill(10000, 3.5), []);
});

test('formatPaise & splitRupeeParts: -0 -> ₹0, showPlus, and en-IN formatting', () => {
  assert.equal(formatPaise(-0), '₹0');
  assert.equal(formatPaise(0, true), '₹0');
  assert.equal(formatPaise(12500050, true), '+₹1,25,000.50');
  assert.equal(formatPaise(-50000), '-₹500');
  assert.deepEqual(splitRupeeParts(125050), { main: '₹1,250', paise: '.50' });
});

test('lerpHex: clamping 0, 1, and midpoint', () => {
  assert.equal(lerpHex('#000000', '#FFFFFF', -0.5), '#000000');
  assert.equal(lerpHex('#000000', '#FFFFFF', 1.5), '#ffffff');
  assert.equal(lerpHex('#000000', '#FFFFFF', 0.5), '#808080');
});

test('chipInk: contrast selection on dark and light backgrounds', () => {
  assert.equal(chipInk('#22C58B'), '#111114');
  assert.equal(chipInk('#0B6E4F'), '#FFFFFF');
});

test('escapeCsvCell: formula-injection escaping including leading whitespace', () => {
  assert.equal(escapeCsvCell('=SUM(A1:A2)'), "'=SUM(A1:A2)");
  assert.equal(escapeCsvCell('  =SUM(A1:A2)'), "'  =SUM(A1:A2)");
  assert.equal(escapeCsvCell('\n+cmd'), '"\'\n+cmd"');
  assert.equal(escapeCsvCell('+cmd|"/C calc"!A0'), '"\'+cmd|""/C calc""!A0"');
  assert.equal(escapeCsvCell('-100'), "'-100");
  assert.equal(escapeCsvCell('@evil'), "'@evil");
  assert.equal(escapeCsvCell('\t123'), "'\t123");
  assert.equal(escapeCsvCell('Coffee, Tea'), '"Coffee, Tea"');
});

test('buildTransactionsCsv: formats header and escaped rows', () => {
  const csv = buildTransactionsCsv([
    {
      id: 1,
      amountPaise: 34050,
      merchant: '=Zomato',
      category: 'Food',
      isIncome: false,
      upiRef: '123456',
      balancePaise: null,
      accountMask: null,
      bankName: null,
      needsReview: false,
      paymentMethod: 'UPI',
      note: 'lunch, team',
      sender: 'HDFC',
      timestampMs: 1700000000000,
      contentHash: '1',
      isDeleted: false,
    },
  ]);
  const lines = csv.split('\n');
  assert.equal(lines.length, 2);
  assert.equal(lines[0], 'id,date,merchant,category,type,amount_inr,payment_method,upi_ref,note');
  assert.ok(lines[1].includes('"\'=Zomato"'));
  assert.ok(lines[1].includes('340.50'));
  assert.ok(lines[1].includes('"lunch, team"'));
});
