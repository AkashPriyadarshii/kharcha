import test from 'node:test';
import assert from 'node:assert/strict';
import { computeSavingsRate } from './savingsRate.ts';

test('savingsRate: good band at >=20%', () => {
  const r = computeSavingsRate(100000, 75000, 15);
  assert.equal(r.savedPaise, 25000);
  assert.equal(r.ratePct, 25);
  assert.equal(r.band, 'good');
});

test('savingsRate: negative band below zero', () => {
  const r = computeSavingsRate(50000, 60000, 20);
  assert.equal(r.ratePct, -20);
  assert.equal(r.band, 'negative');
});

test('savingsRate: null before day 7 or with zero income', () => {
  assert.equal(computeSavingsRate(100000, 10000, 3).ratePct, null);
  assert.equal(computeSavingsRate(0, 10000, 20).ratePct, null);
  assert.equal(computeSavingsRate(0, 10000, 20).band, null);
});

test('savingsRate: middle band is silent, half rounds away from zero', () => {
  const mid = computeSavingsRate(100000, 90000, 20);
  assert.equal(mid.ratePct, 10);
  assert.equal(mid.band, null);
  const halfNeg = computeSavingsRate(20000, 21000, 20); // -5.0 exactly
  assert.equal(halfNeg.ratePct, -5);
});
