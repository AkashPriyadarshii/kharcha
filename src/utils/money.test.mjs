import test from 'node:test';
import assert from 'node:assert/strict';
import {
  formatPaise,
  formatPaiseWhole,
  formatPaiseWithGrouping,
  getNumberGroupingConfig,
  setNumberGroupingConfig,
  subscribeNumberGroupingConfig,
  parseRupeesToPaise,
  parseSignedRupeesToPaise,
  splitRupeeParts,
  CATEGORIES,
} from './money.ts';
import { lerpHex, budgetBarColor } from './colorLerp.ts';
import { escapeCsvCell, buildTransactionsCsv } from './csv.ts';

function splitBill(totalPaise, count) {
  if (!Number.isInteger(totalPaise) || !Number.isInteger(count) || count <= 0 || count > 10000) return [];
  const base = Math.floor(totalPaise / count);
  const rem = totalPaise % count;
  return Array.from({ length: count }, (_, i) => base + (i < rem ? 1 : 0));
}

test('parseRupeesToPaise: exact integer paise without float drift', () => {
  assert.equal(parseRupeesToPaise('0.1') + parseRupeesToPaise('0.2'), 30);
  assert.equal(parseRupeesToPaise('2.34'), 234);
  assert.equal(parseRupeesToPaise('1,25,000.50'), 12500050);
  assert.equal(parseRupeesToPaise('-5'), null);
});

test('parseRupeesToPaise & parseSignedRupeesToPaise: reject >2 decimals and malformed signs/dots', () => {
  assert.equal(parseRupeesToPaise('2.345'), null);
  assert.equal(parseRupeesToPaise('1.999'), null);
  assert.equal(parseRupeesToPaise('-+1'), null);
  assert.equal(parseRupeesToPaise('1.+5'), null);
  assert.equal(parseRupeesToPaise('1.2.3'), null);
  assert.equal(parseSignedRupeesToPaise('-+1'), null);
  assert.equal(parseSignedRupeesToPaise('1.+5'), null);
  assert.equal(parseSignedRupeesToPaise('1.2.3'), null);
  assert.equal(parseSignedRupeesToPaise('-2.345'), null);
});

test('parseRupeesToPaise: rejects safe-integer overflow after x100', () => {
  assert.equal(parseRupeesToPaise('9007199254740991'), null);
  assert.equal(parseRupeesToPaise('90071992547409.91'), 9007199254740991);
  assert.equal(parseRupeesToPaise('90071992547410.00'), null);
});

test('parseSignedRupeesToPaise: signed integer paise without float drift', () => {
  assert.equal(parseSignedRupeesToPaise('1500'), 150000);
  assert.equal(parseSignedRupeesToPaise('+1500'), 150000);
  assert.equal(parseSignedRupeesToPaise('+250.50'), 25050);
  assert.equal(parseSignedRupeesToPaise('-900.25'), -90025);
  assert.equal(parseSignedRupeesToPaise('-1,250.50'), -125050);
  assert.equal(parseSignedRupeesToPaise('-0.00'), 0);
  assert.equal(Object.is(parseSignedRupeesToPaise('-0'), 0), true);
  assert.equal(parseSignedRupeesToPaise(''), null);
  assert.equal(parseSignedRupeesToPaise('--5'), null);
  assert.equal(parseSignedRupeesToPaise('+-5'), null);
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
  assert.equal(formatPaise(Number.NaN), '₹0');
  assert.equal(formatPaise(Number.POSITIVE_INFINITY), '₹0');
  assert.equal(formatPaise(12500050, true), '+₹1,25,000.50');
  assert.equal(formatPaise(-50000), '-₹500');
  assert.deepEqual(splitRupeeParts(125050), { main: '₹1,250', paise: '.50' });
  assert.deepEqual(splitRupeeParts(Number.NaN), { main: '₹0', paise: '.00' });
});

test('formatPaiseWhole: rounds to whole rupees, sign/showPlus/non-finite mirror formatPaise', () => {
  assert.equal(formatPaiseWhole(218650), '₹2,187');
  assert.equal(formatPaiseWhole(218649), '₹2,186');
  assert.equal(formatPaiseWhole(12500050), '₹1,25,001');
  assert.equal(formatPaiseWhole(-50051), '-₹501');
  assert.equal(formatPaiseWhole(50000, true), '+₹500');
  assert.equal(formatPaiseWhole(0, true), '₹0');
  assert.equal(formatPaiseWhole(Number.NaN), '₹0');
  assert.equal(formatPaiseWhole(10000000, false, 'intl'), '₹100,000');
});

test('formatPaiseWithGrouping: Indian lakh/crore vs international thousands', () => {
  // ₹1,00,000 (one lakh) — the two groupings diverge here.
  assert.equal(formatPaiseWithGrouping(10000000, 'in'), '₹1,00,000');
  assert.equal(formatPaiseWithGrouping(10000000, 'intl'), '₹100,000');
  // ₹1,25,000.50 — paise decimals and grouping both.
  assert.equal(formatPaiseWithGrouping(12500050, 'in'), '₹1,25,000.50');
  assert.equal(formatPaiseWithGrouping(12500050, 'intl'), '₹125,000.50');
  // ₹1,00,00,000 (one crore) vs ₹10,000,000.
  assert.equal(formatPaiseWithGrouping(1000000000, 'in'), '₹1,00,00,000');
  assert.equal(formatPaiseWithGrouping(1000000000, 'intl'), '₹10,000,000');
  // Below one thousand both groupings agree.
  assert.equal(formatPaiseWithGrouping(50000, 'in'), '₹500');
  assert.equal(formatPaiseWithGrouping(50000, 'intl'), '₹500');
});

test('formatPaiseWithGrouping: sign/showPlus/non-finite mirror formatPaise', () => {
  assert.equal(formatPaiseWithGrouping(-50000, 'intl'), '-₹500');
  assert.equal(formatPaiseWithGrouping(-0, 'intl'), '₹0');
  assert.equal(formatPaiseWithGrouping(12500050, 'intl', true), '+₹125,000.50');
  assert.equal(formatPaiseWithGrouping(0, 'in', true), '₹0');
  assert.equal(formatPaiseWithGrouping(Number.NaN, 'intl'), '₹0');
  assert.equal(formatPaiseWithGrouping(Number.POSITIVE_INFINITY, 'in'), '₹0');
});

test('formatPaise grouping config: default is in; setter flips every default call', () => {
  // Synchronous body: the module config can never interleave with a
  // neighbouring test, and the finally restores the byte-identical default.
  try {
    assert.equal(getNumberGroupingConfig(), 'in');
    assert.equal(formatPaise(10000000), '₹1,00,000');
    setNumberGroupingConfig('intl');
    assert.equal(getNumberGroupingConfig(), 'intl');
    assert.equal(formatPaise(10000000), '₹100,000');
    assert.equal(formatPaise(12500050, true), '+₹125,000.50');
    assert.deepEqual(splitRupeeParts(10000000), { main: '₹100,000', paise: '.00' });
    // An explicit grouping argument always wins over the module config.
    assert.equal(formatPaise(10000000, false, 'in'), '₹1,00,000');
    assert.equal(formatPaiseWithGrouping(10000000, 'in'), '₹1,00,000');
    assert.deepEqual(splitRupeeParts(10000000, 'in'), { main: '₹1,00,000', paise: '.00' });
    // Unknown runtime values sanitise back to the Indian default.
    setNumberGroupingConfig('bogus');
    assert.equal(getNumberGroupingConfig(), 'in');
    assert.equal(formatPaise(10000000), '₹1,00,000');
  } finally {
    setNumberGroupingConfig('in');
  }
  assert.equal(formatPaise(10000000), '₹1,00,000');
});

test('setNumberGroupingConfig: notifies subscribers on change only; unsubscribe stops notifications', () => {
  const seen = [];
  try {
    const unsubscribe = subscribeNumberGroupingConfig((g) => seen.push(g));
    setNumberGroupingConfig('in'); // already 'in' (default): no change, no notify
    assert.deepEqual(seen, []);
    setNumberGroupingConfig('intl');
    assert.deepEqual(seen, ['intl']);
    setNumberGroupingConfig('intl'); // unchanged: no notify
    assert.deepEqual(seen, ['intl']);
    unsubscribe();
    setNumberGroupingConfig('in');
    assert.deepEqual(seen, ['intl']);
    // Explicit grouping overrides are unaffected by notifications/config.
    assert.equal(formatPaise(10000000, false, 'intl'), '₹100,000');
  } finally {
    setNumberGroupingConfig('in');
  }
});

test('lerpHex: clamping 0, 1, and midpoint', () => {
  assert.equal(lerpHex('#000000', '#FFFFFF', -0.5), '#000000');
  assert.equal(lerpHex('#000000', '#FFFFFF', 1.5), '#ffffff');
  assert.equal(lerpHex('#000000', '#FFFFFF', 0.5), '#808080');
  assert.equal(lerpHex('#000000', '#FFFFFF', Number.NaN), '#000000');
});

test('budgetBarColor: handles NaN/Infinity pct safely', () => {
  const theme = { accent: '#22C58B', warn: '#F59E0B', spendOver: '#EF4444' };
  assert.equal(budgetBarColor(Number.NaN, false, theme), '#22C58B');
  assert.equal(budgetBarColor(Number.POSITIVE_INFINITY, false, theme), '#EF4444');
});

test('budgetBarColor: returns accent <=70%, interpolates 70-100%, and returns spendOver >=100% or overBudget', () => {
  const theme = { accent: '#22c58b', warn: '#fbbf24', spendOver: '#fb7185' };
  assert.equal(budgetBarColor(0, false, theme), theme.accent);
  assert.equal(budgetBarColor(70, false, theme), theme.accent);
  assert.equal(budgetBarColor(80, false, theme), lerpHex(theme.accent, theme.warn, 0.5));
  assert.equal(budgetBarColor(90, false, theme), theme.warn);
  assert.equal(budgetBarColor(95, false, theme), lerpHex(theme.warn, theme.spendOver, 0.5));
  assert.equal(budgetBarColor(100, false, theme), theme.spendOver);
  assert.equal(budgetBarColor(50, true, theme), theme.spendOver);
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
