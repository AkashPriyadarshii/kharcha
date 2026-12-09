import test from 'node:test';
import assert from 'node:assert/strict';
import {
  normalizeBankName,
  normalizeMask,
  accountKeyFor,
  parseAccountKey,
  accountHintsFromTxs,
} from './accountKey.ts';

test('normalizeBankName lowercases, trims, collapses whitespace, strips controls', () => {
  assert.equal(normalizeBankName('  HDFC   Bank '), 'hdfc bank');
  assert.equal(normalizeBankName('A\tB\nC'), 'a b c');
  assert.equal(
    normalizeBankName('A' + String.fromCharCode(1) + 'B' + String.fromCharCode(127) + 'C'),
    'abc',
  );
  assert.equal(normalizeBankName('State Bank of India'), 'state bank of india');
  assert.equal(normalizeBankName('A|B%C'), 'a|b%c');
});

test('normalizeBankName empty-ish inputs yield empty string', () => {
  assert.equal(normalizeBankName(null), '');
  assert.equal(normalizeBankName(undefined), '');
  assert.equal(normalizeBankName(''), '');
  assert.equal(normalizeBankName('   '), '');
});

test('normalizeMask keeps digits only and the last 4', () => {
  assert.equal(normalizeMask('1234'), '1234');
  assert.equal(normalizeMask('001234'), '1234');
  assert.equal(normalizeMask('12345'), '2345');
  assert.equal(normalizeMask('12-34'), '1234');
  assert.equal(normalizeMask('xx 1234'), '1234');
  assert.equal(normalizeMask(' 1 2 '), '12');
  assert.equal(normalizeMask('001'), '001');
});

test('normalizeMask empty-ish inputs yield empty string', () => {
  assert.equal(normalizeMask(null), '');
  assert.equal(normalizeMask(undefined), '');
  assert.equal(normalizeMask(''), '');
  assert.equal(normalizeMask('--'), '');
  assert.equal(normalizeMask('abcd'), '');
});

test('accountKeyFor canonical literal key regardless of case/space/mask separators', () => {
  assert.equal(accountKeyFor({ bank: ' HDFC ', mask: '1234' }), 'hdfc|1234');
  assert.equal(accountKeyFor({ bank: 'hdfc', mask: '1-234' }), 'hdfc|1234');
  assert.equal(accountKeyFor({ bank: 'HDFC  BANK', mask: '001234' }), 'hdfc bank|1234');
});

test('accountKeyFor different banks same mask differ; bank-only differs from masked', () => {
  assert.equal(accountKeyFor({ bank: 'ICICI', mask: '1234' }), 'icici|1234');
  assert.notEqual(
    accountKeyFor({ bank: 'HDFC', mask: '1234' }),
    accountKeyFor({ bank: 'ICICI', mask: '1234' }),
  );
  assert.equal(accountKeyFor({ bank: 'HDFC' }), 'hdfc|');
  assert.notEqual(accountKeyFor({ bank: 'HDFC' }), accountKeyFor({ bank: 'HDFC', mask: '1234' }));
});

test('accountKeyFor mask-only identity is keyed, distinct from bank-only', () => {
  assert.equal(accountKeyFor({ mask: '1234' }), '|1234');
  assert.notEqual(accountKeyFor({ mask: '1234' }), accountKeyFor({ bank: 'HDFC' }));
});

test('accountKeyFor escapes % then | so separator collisions are impossible', () => {
  assert.equal(accountKeyFor({ bank: 'A|B', mask: '1234' }), 'a%7Cb|1234');
  assert.equal(accountKeyFor({ bank: 'A%B', mask: '1' }), 'a%25b|1');
  // A bank literally containing the escape text must not alias the escaped form.
  assert.equal(accountKeyFor({ bank: 'a%7Cb', mask: '12' }), 'a%257cb|12');
  assert.notEqual(
    accountKeyFor({ bank: 'a|b', mask: '12' }),
    accountKeyFor({ bank: 'a%7Cb', mask: '12' }),
  );
  // Naive-concat collision pair: bank "a" + mask junk vs bank "a|b" masked.
  assert.notEqual(
    accountKeyFor({ bank: 'a', mask: 'b|1234' }),
    accountKeyFor({ bank: 'a|b', mask: '1234' }),
  );
});

test('accountKeyFor no bank and no mask yields null, never an empty/unknown bucket', () => {
  assert.equal(accountKeyFor({}), null);
  assert.equal(accountKeyFor({ bank: null, mask: null }), null);
  assert.equal(accountKeyFor({ bank: undefined, mask: undefined }), null);
  assert.equal(accountKeyFor({ bank: '   ', mask: '--' }), null);
  assert.equal(accountKeyFor({ bank: '', mask: '' }), null);
});

test('parseAccountKey is the exact inverse of accountKeyFor', () => {
  assert.deepEqual(parseAccountKey('hdfc|1234'), { bank: 'hdfc', mask: '1234' });
  assert.deepEqual(parseAccountKey(accountKeyFor({ bank: ' HDFC ', mask: '1-234' })), {
    bank: 'hdfc',
    mask: '1234',
  });
  assert.deepEqual(parseAccountKey(accountKeyFor({ bank: 'HDFC' })), { bank: 'hdfc', mask: '' });
  assert.deepEqual(parseAccountKey(accountKeyFor({ mask: '1234' })), { bank: '', mask: '1234' });
  assert.deepEqual(parseAccountKey(accountKeyFor({ bank: 'A|B%C', mask: '12' })), {
    bank: 'a|b%c',
    mask: '12',
  });
  assert.deepEqual(parseAccountKey(accountKeyFor({ bank: 'a%7Cb', mask: '12' })), {
    bank: 'a%7cb',
    mask: '12',
  });
});

test('parseAccountKey normalizes legacy bank casing/whitespace on read', () => {
  assert.deepEqual(parseAccountKey('HDFC|1234'), { bank: 'hdfc', mask: '1234' });
  assert.deepEqual(parseAccountKey('Bank A|'), { bank: 'bank a', mask: '' });
});

test('parseAccountKey malformed keys yield null', () => {
  for (const bad of [
    '',
    'hdfc',
    '|',
    'a|b|c',
    'hdfc|12345',
    'hdfc|12a4',
    'hdfc%|1',
    'hdfc%2|1',
    'hdfc%zz|1',
    'hdfc%7d|1',
  ]) {
    assert.equal(parseAccountKey(bad), null, `expected null for ${JSON.stringify(bad)}`);
  }
  assert.equal(parseAccountKey(null), null);
});

test('accountHintsFromTxs groups variants, counts, skips deleted and null-identity rows', () => {
  const hints = accountHintsFromTxs([
    { bank: ' HDFC ', mask: '1234', timestampMs: 1000 },
    { bank: 'hdfc', mask: '1-234', timestampMs: 3000 },
    { bank: 'ICICI', mask: '1234', timestampMs: 2000 },
    { bank: 'HDFC', mask: '1234', timestampMs: 9999, isDeleted: true },
    { bank: null, mask: null, timestampMs: 5000 },
    { bank: '', mask: '--', timestampMs: 6000 },
    { mask: '9912', timestampMs: 500 },
  ]);
  assert.deepEqual(hints, [
    { key: 'hdfc|1234', bank: 'hdfc', mask: '1234', txCount: 2, lastSeenMs: 3000 },
    { key: 'icici|1234', bank: 'icici', mask: '1234', txCount: 1, lastSeenMs: 2000 },
    { key: '|9912', bank: '', mask: '9912', txCount: 1, lastSeenMs: 500 },
  ]);
});

test('accountHintsFromTxs missing/invalid timestamps still count, contribute 0', () => {
  const hints = accountHintsFromTxs([
    { bank: 'HDFC', mask: '1' },
    { bank: 'HDFC', mask: '1', timestampMs: Number.NaN },
    { bank: 'HDFC', mask: '1', timestampMs: Number.POSITIVE_INFINITY },
    { bank: 'HDFC', mask: '1', timestampMs: -5 },
    { bank: 'Axis', mask: '2', timestampMs: 42 },
    { bank: 'Axis', mask: '2' },
  ]);
  assert.deepEqual(hints, [
    { key: 'axis|2', bank: 'axis', mask: '2', txCount: 2, lastSeenMs: 42 },
    { key: 'hdfc|1', bank: 'hdfc', mask: '1', txCount: 4, lastSeenMs: 0 },
  ]);
});

test('accountHintsFromTxs sorts lastSeenMs desc then key asc', () => {
  const hints = accountHintsFromTxs([
    { bank: 'B', mask: '1', timestampMs: 100 },
    { bank: 'A', mask: '1', timestampMs: 100 },
    { bank: 'C', mask: '1', timestampMs: 300 },
  ]);
  assert.deepEqual(
    hints.map((h) => h.key),
    ['c|1', 'a|1', 'b|1'],
  );
});

test('accountHintsFromTxs does not mutate frozen inputs; empty input yields []', () => {
  const rows = Object.freeze([
    Object.freeze({ bank: ' HDFC ', mask: '1234', timestampMs: 7 }),
    Object.freeze({ bank: 'hdfc', mask: '1234', timestampMs: 9 }),
  ]);
  const snapshot = JSON.stringify(rows);
  assert.deepEqual(accountHintsFromTxs(rows), [
    { key: 'hdfc|1234', bank: 'hdfc', mask: '1234', txCount: 2, lastSeenMs: 9 },
  ]);
  assert.equal(JSON.stringify(rows), snapshot);
  assert.deepEqual(accountHintsFromTxs([]), []);
});
