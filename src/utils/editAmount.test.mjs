import test from 'node:test';
import assert from 'node:assert/strict';
import { parseEditAmountPaise, formatEditAmountPaise } from './editAmount.ts';

test('parseEditAmountPaise: valid amounts parse to paise', () => {
  assert.equal(parseEditAmountPaise('420'), 42000);
  assert.equal(parseEditAmountPaise('420.5'), 42050);
  assert.equal(parseEditAmountPaise('420.50'), 42050);
  assert.equal(parseEditAmountPaise(' 1,200.75 '), 120075);
  assert.equal(parseEditAmountPaise('0.01'), 1);
});

test('parseEditAmountPaise: zero/negative/garbage/unsafe rejected inline (null)', () => {
  for (const bad of ['', ' ', '0', '0.00', '-5', 'abc', '12.345', '1e3', '.5', '999999999999999999']) {
    assert.equal(parseEditAmountPaise(bad), null, `input=${JSON.stringify(bad)}`);
  }
  assert.equal(parseEditAmountPaise(null), null);
  assert.equal(parseEditAmountPaise(undefined), null);
  assert.equal(parseEditAmountPaise(420), null);
});

test('formatEditAmountPaise seeds the editor and round-trips through the parser', () => {
  assert.equal(formatEditAmountPaise(42000), '420');
  assert.equal(formatEditAmountPaise(42050), '420.5');
  assert.equal(formatEditAmountPaise(42005), '420.05');
  assert.equal(formatEditAmountPaise(1), '0.01');
  for (const paise of [1, 99, 100, 101, 42000, 42050, 99999999]) {
    assert.equal(parseEditAmountPaise(formatEditAmountPaise(paise)), paise, `paise=${paise}`);
  }
  assert.equal(formatEditAmountPaise(0), '');
  assert.equal(formatEditAmountPaise(-5), '');
  assert.equal(formatEditAmountPaise(Number.NaN), '');
});
