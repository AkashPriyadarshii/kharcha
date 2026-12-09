import test from 'node:test';
import assert from 'node:assert/strict';
import { formatDateDefault } from './dateFormat.ts';

// Local-time construction keeps every expectation timezone-independent:
// the util must read the same wall-clock fields back out.
test('formatDateDefault: same timestamp across DMY/MDY/ISO', () => {
  const ms = new Date(2026, 0, 5, 12, 30, 0).getTime();
  assert.equal(formatDateDefault(ms, 'DMY'), '05/01/2026');
  assert.equal(formatDateDefault(ms, 'MDY'), '01/05/2026');
  assert.equal(formatDateDefault(ms, 'ISO'), '2026-01-05');
});

test('formatDateDefault: zero-pads single-digit day and month', () => {
  const ms = new Date(2026, 10, 9, 8, 0, 0).getTime();
  assert.equal(formatDateDefault(ms, 'DMY'), '09/11/2026');
  assert.equal(formatDateDefault(ms, 'MDY'), '11/09/2026');
  assert.equal(formatDateDefault(ms, 'ISO'), '2026-11-09');
});

test('formatDateDefault: midnight and year-end edges stay on the local day', () => {
  const midnight = new Date(2026, 0, 1, 0, 0, 0).getTime();
  assert.equal(formatDateDefault(midnight, 'DMY'), '01/01/2026');
  assert.equal(formatDateDefault(midnight, 'ISO'), '2026-01-01');
  const yearEnd = new Date(2026, 11, 31, 23, 59, 59).getTime();
  assert.equal(formatDateDefault(yearEnd, 'DMY'), '31/12/2026');
  assert.equal(formatDateDefault(yearEnd, 'MDY'), '12/31/2026');
  assert.equal(formatDateDefault(yearEnd, 'ISO'), '2026-12-31');
});

test('formatDateDefault: leap day renders in every pref', () => {
  const ms = new Date(2024, 1, 29, 12, 0, 0).getTime();
  assert.equal(formatDateDefault(ms, 'DMY'), '29/02/2024');
  assert.equal(formatDateDefault(ms, 'MDY'), '02/29/2024');
  assert.equal(formatDateDefault(ms, 'ISO'), '2024-02-29');
});

test('formatDateDefault: invalid ms -> empty string in every pref', () => {
  for (const pref of ['DMY', 'MDY', 'ISO']) {
    assert.equal(formatDateDefault(Number.NaN, pref), '');
    assert.equal(formatDateDefault(Number.POSITIVE_INFINITY, pref), '');
    assert.equal(formatDateDefault(Number.NEGATIVE_INFINITY, pref), '');
    // Finite but outside the representable Date range -> Invalid Date.
    assert.equal(formatDateDefault(1e20, pref), '');
  }
});

test('formatDateDefault: unknown pref falls back to DMY (documented)', () => {
  const ms = new Date(2026, 0, 5, 12, 0, 0).getTime();
  assert.equal(formatDateDefault(ms, 'XYZ'), '05/01/2026');
  assert.equal(formatDateDefault(ms, undefined), '05/01/2026');
});
