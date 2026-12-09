import test from 'node:test';
import assert from 'node:assert/strict';
import { buildMonthlySeries, isChartableSeries, seriesDeltaPct } from './periodSeries.ts';

const d = (y, m, day) => new Date(y, m, day, 12, 0, 0).getTime();
const exp = (ms, paise) => ({ amountPaise: paise, isIncome: false, category: 'Food', timestampMs: ms });
const inc = (ms, paise) => ({ amountPaise: paise, isIncome: true, category: 'Income', timestampMs: ms });
const entry = (complete, countedRows) => ({
  key: '2026-01',
  label: 'Jan 26',
  spendPaise: 0,
  incomePaise: 0,
  countedRows,
  complete,
});

test('series: empty dataset -> empty series (never zero-filled fake months)', () => {
  assert.deepEqual(buildMonthlySeries([], d(2026, 2, 15), 6), []);
});

test('series: invalid monthCount (0, negative, >24, fractional, NaN, infinite) -> []', () => {
  const txs = [exp(d(2026, 2, 2), 1000)];
  for (const bad of [0, -1, 25, 1.5, Number.NaN, Number.POSITIVE_INFINITY]) {
    assert.deepEqual(buildMonthlySeries(txs, d(2026, 2, 15), bad), [], `monthCount=${bad}`);
  }
});

test('series: invalid nowMs -> []', () => {
  const txs = [exp(d(2026, 2, 2), 1000)];
  assert.deepEqual(buildMonthlySeries(txs, Number.NaN, 6), []);
  assert.deepEqual(buildMonthlySeries(txs, Number.POSITIVE_INFINITY, 6), []);
});

test('series: single current month -> 1 entry, current month incomplete', () => {
  const series = buildMonthlySeries([exp(d(2026, 2, 2), 15000)], d(2026, 2, 15), 6);
  assert.deepEqual(series, [
    { key: '2026-03', label: 'Mar 26', spendPaise: 15000, incomePaise: 0, countedRows: 1, complete: false },
  ]);
});

test('series: leading empty months trimmed; real gaps after first data month zero-filled', () => {
  const now = d(2026, 2, 15); // Mar 2026, window Oct 2025..Mar 2026
  const series = buildMonthlySeries([exp(d(2026, 0, 5), 1000), exp(d(2026, 2, 2), 2000)], now, 6);
  assert.deepEqual(series, [
    { key: '2026-01', label: 'Jan 26', spendPaise: 1000, incomePaise: 0, countedRows: 1, complete: true },
    { key: '2026-02', label: 'Feb 26', spendPaise: 0, incomePaise: 0, countedRows: 0, complete: true },
    { key: '2026-03', label: 'Mar 26', spendPaise: 2000, incomePaise: 0, countedRows: 1, complete: false },
  ]);
});

test('series: trailing current month with no rows still emitted (incomplete, zero) after first data month', () => {
  const series = buildMonthlySeries([exp(d(2026, 0, 5), 1000)], d(2026, 2, 15), 6);
  assert.equal(series.length, 3);
  assert.deepEqual(series[2], {
    key: '2026-03', label: 'Mar 26', spendPaise: 0, incomePaise: 0, countedRows: 0, complete: false,
  });
});

test('series: rows before the window are excluded; monthCount=1 windows only the current month', () => {
  const now = d(2026, 2, 15);
  assert.deepEqual(buildMonthlySeries([exp(d(2026, 0, 5), 1000)], now, 2), []);
  const one = buildMonthlySeries([exp(d(2026, 1, 5), 1000), exp(d(2026, 2, 2), 2000)], now, 1);
  assert.deepEqual(one, [
    { key: '2026-03', label: 'Mar 26', spendPaise: 2000, incomePaise: 0, countedRows: 1, complete: false },
  ]);
});

test('series: deleted / Transfer-category / TRANSFER-payment / future rows excluded on both sides', () => {
  const now = d(2026, 2, 15);
  const validExp = exp(d(2026, 2, 2), 1000);
  const validInc = inc(d(2026, 2, 3), 5000);
  const excluded = [
    { ...exp(d(2026, 2, 2), 111), isDeleted: true },
    { ...exp(d(2026, 2, 2), 222), category: 'Transfer' },
    { ...exp(d(2026, 2, 2), 333), paymentMethod: 'TRANSFER' },
    exp(d(2026, 2, 20), 444), // future-dated within current month
    exp(d(2026, 3, 1), 555), // future month
    { ...inc(d(2026, 2, 2), 111), isDeleted: true },
    { ...inc(d(2026, 2, 2), 222), category: 'Transfer' },
    { ...inc(d(2026, 2, 2), 333), paymentMethod: 'TRANSFER' },
    inc(d(2026, 2, 20), 444),
    exp(d(2026, 2, 2), 0),
    exp(d(2026, 2, 2), -500),
    exp(d(2026, 2, 2), Number.NaN),
    exp(d(2026, 2, 2), Number.POSITIVE_INFINITY),
    inc(d(2026, 2, 2), 0),
  ];
  const series = buildMonthlySeries([validExp, validInc, ...excluded], now, 3);
  assert.deepEqual(series, [
    { key: '2026-03', label: 'Mar 26', spendPaise: 1000, incomePaise: 5000, countedRows: 2, complete: false },
  ]);
  // A month whose only rows are excluded yields no series at all.
  assert.deepEqual(buildMonthlySeries(excluded, now, 3), []);
});

test('series: income side summed separately; income-only month starts the series', () => {
  const now = d(2026, 2, 15);
  const series = buildMonthlySeries([
    inc(d(2026, 0, 5), 9000),
    exp(d(2026, 1, 5), 1000),
    inc(d(2026, 2, 2), 7000),
    exp(d(2026, 2, 3), 2000),
  ], now, 6);
  assert.deepEqual(series, [
    { key: '2026-01', label: 'Jan 26', spendPaise: 0, incomePaise: 9000, countedRows: 1, complete: true },
    { key: '2026-02', label: 'Feb 26', spendPaise: 1000, incomePaise: 0, countedRows: 1, complete: true },
    { key: '2026-03', label: 'Mar 26', spendPaise: 2000, incomePaise: 7000, countedRows: 2, complete: false },
  ]);
});

test('series: Dec -> Jan year boundary keys and labels', () => {
  const now = d(2026, 0, 15);
  const series = buildMonthlySeries([exp(d(2025, 11, 5), 1000), exp(d(2026, 0, 2), 2000)], now, 4);
  assert.deepEqual(series, [
    { key: '2025-12', label: 'Dec 25', spendPaise: 1000, incomePaise: 0, countedRows: 1, complete: true },
    { key: '2026-01', label: 'Jan 26', spendPaise: 2000, incomePaise: 0, countedRows: 1, complete: false },
  ]);
});

test('chartable: synthetic matrix (>=2 entries AND >=2 complete entries with counted rows)', () => {
  assert.equal(isChartableSeries([]), false);
  assert.equal(isChartableSeries([entry(false, 5)]), false); // 1 month of data
  assert.equal(isChartableSeries([entry(true, 1), entry(true, 2)]), true); // 2 months, both data
  assert.equal(isChartableSeries([entry(true, 1), entry(true, 0), entry(false, 0)]), false); // 3 months, 1 with data
  assert.equal(isChartableSeries([entry(true, 0), entry(true, 0)]), false); // no data at all
  assert.equal(isChartableSeries([entry(true, 1), entry(false, 3)]), false); // complete + partial only
});

test('chartable: builder integration — two complete data months chart; past+current only does not', () => {
  const now = d(2026, 2, 15);
  const twoComplete = buildMonthlySeries([
    exp(d(2026, 0, 5), 1000),
    exp(d(2026, 1, 5), 1000),
  ], now, 6); // Jan, Feb complete with data; Mar current incomplete/empty
  assert.equal(isChartableSeries(twoComplete), true);
  const pastPlusCurrent = buildMonthlySeries([
    exp(d(2026, 1, 5), 1000),
    exp(d(2026, 2, 2), 1000),
  ], now, 6); // only 1 complete data month
  assert.equal(isChartableSeries(pastPlusCurrent), false);
  const singleMonth = buildMonthlySeries([exp(d(2026, 2, 2), 1000)], now, 6);
  assert.equal(isChartableSeries(singleMonth), false);
});

test('delta: signed percent, -50% case, exact .5 rounds half-up on magnitude', () => {
  assert.equal(seriesDeltaPct(15000, 10000), 50);
  assert.equal(seriesDeltaPct(5000, 10000), -50);
  assert.equal(seriesDeltaPct(10000, 10000), 0);
  assert.equal(seriesDeltaPct(203, 200), 2); // +1.5% -> 2
  assert.equal(seriesDeltaPct(197, 200), -2); // -1.5% -> -2 (magnitude half-up, sign reapplied)
  assert.equal(seriesDeltaPct(101, 200), -50); // -49.5% -> -50
  assert.equal(seriesDeltaPct(199, 200), -1); // -0.5% -> magnitude .5 rounds up -> -1
  assert.equal(seriesDeltaPct(399, 400), 0); // -0.25% -> 0, never -0
});

test('delta: null when previous <= 0 or either side invalid (never Infinity%)', () => {
  assert.equal(seriesDeltaPct(1000, 0), null);
  assert.equal(seriesDeltaPct(1000, -500), null);
  assert.equal(seriesDeltaPct(1000, Number.NaN), null);
  assert.equal(seriesDeltaPct(Number.NaN, 1000), null);
  assert.equal(seriesDeltaPct(Number.POSITIVE_INFINITY, 1000), null);
  assert.equal(seriesDeltaPct(1000, Number.POSITIVE_INFINITY), null);
});
