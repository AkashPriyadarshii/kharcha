import test from 'node:test';
import assert from 'node:assert/strict';
import { parseAmountExpression } from './amountExpr.ts';

test('parseAmountExpression: plain and comma amounts to paise', () => {
  assert.equal(parseAmountExpression('120'), 12000);
  assert.equal(parseAmountExpression('1,200'), 120000);
  assert.equal(parseAmountExpression('1,25,000.50'), 12500050);
  assert.equal(parseAmountExpression(' 120 '), 12000);
});

test('parseAmountExpression: rupee prefix stripped', () => {
  assert.equal(parseAmountExpression('₹499.50'), 49950);
  assert.equal(parseAmountExpression('Rs499'), 49900);
  assert.equal(parseAmountExpression('Rs 250'), 25000);
  assert.equal(parseAmountExpression('₹ 1,200'), 120000);
});

test('parseAmountExpression: exact decimal addition without float drift', () => {
  assert.equal(parseAmountExpression('120+35'), 15500);
  assert.equal(parseAmountExpression('0.1+0.2'), 30);
  assert.equal(parseAmountExpression('499.50+0.50'), 50000);
  assert.equal(parseAmountExpression('100 - 20'), 8000);
});

test('parseAmountExpression: precedence and parentheses', () => {
  assert.equal(parseAmountExpression('10+20*3'), 7000);
  assert.equal(parseAmountExpression('(120+30)*2'), 30000);
  assert.equal(parseAmountExpression('2*(3+4)'), 1400);
  assert.equal(parseAmountExpression('((50))'), 5000);
});

test('parseAmountExpression: multiplication spellings', () => {
  assert.equal(parseAmountExpression('100*3'), 30000);
  assert.equal(parseAmountExpression('100x3'), 30000);
  assert.equal(parseAmountExpression('100X3'), 30000);
  assert.equal(parseAmountExpression('100×3'), 30000);
  assert.equal(parseAmountExpression('10.50*2'), 2100);
});

test('parseAmountExpression: division rounds half-up only at the end', () => {
  assert.equal(parseAmountExpression('1000/4'), 25000);
  assert.equal(parseAmountExpression('10/3'), 333);
  assert.equal(parseAmountExpression('10÷4'), 250);
  assert.equal(parseAmountExpression('1/2'), 50);
  assert.equal(parseAmountExpression('0.01/2'), 1);
});

test('parseAmountExpression: half-paise ties round half-up through division (0.29/2 -> 15)', () => {
  assert.equal(parseAmountExpression('0.29/2'), 15); // 14.5 paise exactly, half-up
  assert.equal(parseAmountExpression('0.27/2'), 14); // 13.5 paise exactly, half-up
});

test('parseAmountExpression: unary minus inside a positive result', () => {
  assert.equal(parseAmountExpression('100+-20'), 8000);
  assert.equal(parseAmountExpression('100--20'), 12000);
  assert.equal(parseAmountExpression('-(20)+100'), 8000);
  assert.equal(parseAmountExpression('+50'), 5000);
});

test('parseAmountExpression: decimal literals keep precision to the final rounding', () => {
  assert.equal(parseAmountExpression('1.005'), 101);
  assert.equal(parseAmountExpression('.5'), 50);
  assert.equal(parseAmountExpression('5.'), 500);
  assert.equal(parseAmountExpression('2.345'), 235);
});

test('parseAmountExpression: rejects empty and garbage', () => {
  assert.equal(parseAmountExpression(''), null);
  assert.equal(parseAmountExpression('   '), null);
  assert.equal(parseAmountExpression('abc'), null);
  assert.equal(parseAmountExpression('₹'), null);
  assert.equal(parseAmountExpression('.'), null);
  assert.equal(parseAmountExpression('12a34'), null);
  assert.equal(parseAmountExpression('1e3'), null);
  assert.equal(parseAmountExpression(null), null);
  assert.equal(parseAmountExpression(undefined), null);
});

test('parseAmountExpression: rejects malformed structure', () => {
  assert.equal(parseAmountExpression('50+'), null);
  assert.equal(parseAmountExpression('*50'), null);
  assert.equal(parseAmountExpression('(120+30'), null);
  assert.equal(parseAmountExpression('120+30)'), null);
  assert.equal(parseAmountExpression('()'), null);
  assert.equal(parseAmountExpression('1.2.3'), null);
  assert.equal(parseAmountExpression('120 35'), 1203500);
  assert.equal(parseAmountExpression('2(3+4)'), null);
  assert.equal(parseAmountExpression('(2)(3)'), null);
});

test('parseAmountExpression: rejects division by zero and non-positive results', () => {
  assert.equal(parseAmountExpression('10/0'), null);
  assert.equal(parseAmountExpression('10/(5-5)'), null);
  assert.equal(parseAmountExpression('-20'), null);
  assert.equal(parseAmountExpression('0'), null);
  assert.equal(parseAmountExpression('0.00'), null);
  assert.equal(parseAmountExpression('10-20'), null);
  assert.equal(parseAmountExpression('10-10'), null);
  assert.equal(parseAmountExpression('0.001'), null);
});

test('parseAmountExpression: rejects overflow beyond safe-integer paise', () => {
  assert.equal(parseAmountExpression('9007199254740991'), null);
  assert.equal(parseAmountExpression('999999999999*999999999999'), null);
  assert.equal(parseAmountExpression('99999999999999999999'), null);
  assert.equal(parseAmountExpression('90071992547409.92'), null);
});
