// Characterization lock for the Pulse safe-to-spend pill cap
// (POV3-M5 leftover), updated for the wave-6 redesign: the safe memo
// no longer scans the ledger per row. It aggregates once (replacing
// the old per-row fallback loop head 1:1, so the transaction-loop
// census stays 2 and the wave-4 main memo is untouched) and feeds
// each row to computeEffectiveBudget via the additive `precomputed`
// overload in budgetRollover.ts.
//
// Equivalence mapping (util buckets replicate countedSpendPaise):
// bucket by cycleStartDay x trimmedCategory with
// {cur, curPoison, prev, prevPoison} accumulated in ledger order;
// a running sum that is not a safe integer poisons its bucket
// permanently (currentPaise/previousPaise null), exactly as the
// util's prefix-poison scan returns null. Previous is consulted
// only under the util's rollover gate, so a poisoned prev bucket
// with rollover off (or a row created this window) stays harmless.
// Parallel fallback buckets replicate the old fallback loop
// exactly: Number.isSafeInteger(amount) per-row skip (util:
// Number.isFinite), [start, endExclusive) bound plus <= nowMs,
// no overflow check on the running sum, non-string category
// coerced to '', and wanted = row.category.trim() unguarded in
// the fallback branch (including its throw on a non-string
// category). Summing a fallback bucket in ledger order therefore
// reproduces the old loop's windowSpentPaise for every row.
// Static scans only for the memo shape; values are pinned by
// budgetPrecompute.test.mjs (overload + test-side aggregation).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const home = R('../../app/(tabs)/index.tsx');
const rollover = R('./budgetRollover.ts');
const windows = R('./budgetWindows.ts');
const rolloverTest = R('./budgetRollover.test.mjs');
const tokens = R('../theme/tokens.ts');
const insights = R('../../app/(tabs)/insights.tsx');
const plan = R('../../app/plan.tsx');
const homePreview = R('../components/HomeBudgetsPreview.tsx');

const count = (src, re) => [...src.matchAll(re)].length;

function sliceBetween(src, startAnchor, endAnchor) {
  const start = src.indexOf(startAnchor);
  assert.ok(start >= 0, `anchor not found: ${startAnchor}`);
  const end = src.indexOf(endAnchor, start + startAnchor.length);
  assert.ok(end > start, `end anchor not found after: ${startAnchor}`);
  return src.slice(start, end);
}

test('Pulse safe census (post-redesign lock): aggregation pass, precomputed 4th arg, no per-row scan', () => {
  // Per-row 3-arg util scan is gone from Pulse; the single remaining
  // call passes the precomputed bucket object as the 4th argument.
  assert.equal(count(home, /computeEffectiveBudget\(row, transactions, nowMs\)/g), 0, 'no 3-arg per-row scan left in index');
  assert.equal(count(home, /computeEffectiveBudget\(row, transactions, nowMs, precomputed\)/g), 1);
  // Two row loops remain: distinct-cycle window build + per-row apply.
  assert.equal(count(home, /for \(const row of limitRows\)/g), 2, 'cycle-windows loop + per-row apply loop');
  // Ledger census unchanged: main-memo loop + the one aggregation pass
  // (which replaced the fallback loop head 1:1).
  assert.equal(count(home, /for \(const t of transactions\)/g), 2, 'main loop + aggregation pass (wave-4 census)');
  const safeMemo = sliceBetween(
    home,
    'const { safeToSpend, safeToSpendBreakdown } = useMemo(',
    '}, [derivedTotalPaise, transactions, trackedBills, categoryLimitsPaise, budgets, nowMs, accountLines]);',
  );
  assert.ok(safeMemo.includes('const eff = computeEffectiveBudget(row, transactions, nowMs, precomputed);'));
  assert.ok(safeMemo.includes('currentPaise: spendBucket?.curPoison ? null : (spendBucket?.cur ?? 0)'));
  assert.ok(safeMemo.includes('previousPaise: spendBucket?.prevPoison ? null : (spendBucket?.prev ?? 0)'));
  // Aggregation runs before the per-row apply loop, and the per-row
  // loop contains no transaction loop (the fallback loop is gone).
  const aggAt = safeMemo.indexOf('for (const t of transactions)');
  const applyAt = safeMemo.indexOf('for (const row of limitRows)', aggAt);
  assert.ok(aggAt >= 0 && applyAt > aggAt, 'aggregation pass must precede the per-row apply loop');
  const applySlice = safeMemo.slice(applyAt);
  assert.ok(!applySlice.includes('for (const t of transactions)'), 'per-row apply loop must not scan transactions');
  assert.ok(!applySlice.includes('windowSpentPaise += t.amountPaise'), 'fallback loop body must be gone');
});

test('Pulse safe fallback bucket divergence pinned: safe-int guard + end-exclusive bound + unguarded trim', () => {
  const safeMemo = sliceBetween(
    home,
    'const { safeToSpend, safeToSpendBreakdown } = useMemo(',
    '}, [derivedTotalPaise, transactions, trackedBills, categoryLimitsPaise, budgets, nowMs, accountLines]);',
  );
  for (const s of [
    'budgetWindowFor(nowMs, row.cycleStartDay)',
    'const wanted = row.category.trim();',
    '!Number.isSafeInteger(t.amountPaise)',
    't.timestampMs >= cycleWindow.endMsExclusive',
    't.timestampMs > nowMs',
    'totalRemainingPaise += Math.max(0, row.basePaise - windowSpentPaise);',
    // Bucket form of the old fallback loop (category coerced, keyed lookup):
    "const fallbackCat = typeof t.category === 'string' ? t.category.trim() : '';",
    "fallbackCat === 'Transfer'",
    'windowSpentPaise = fallbackBuckets.get(row.cycleStartDay)?.get(wanted) ?? 0;',
    // Util-bucket form (ledger-order prefix poison, both windows):
    'bucket = { cur: 0, curPoison: false, prev: 0, prevPoison: false };',
    'if (!Number.isSafeInteger(bucket.cur)) bucket.curPoison = true;',
    'if (!Number.isSafeInteger(bucket.prev)) bucket.prevPoison = true;',
    'cycleWindows.has(row.cycleStartDay)',
  ]) {
    assert.ok(safeMemo.includes(s), `safe memo must contain fallback-bucket fragment: ${s}`);
  }
});

test('computeEffectiveBudget counted-spend oracle pinned: guards, bounds, prefix poison', () => {
  const counted = sliceBetween(rollover, 'function countedSpendPaise(', 'export function computeEffectiveBudget(');
  for (const s of [
    'if (!tx || typeof tx !== \'object\') continue;',
    'if (tx.isIncome || tx.isDeleted) continue;',
    'const txCategory = tx.category.trim();',
    "if (txCategory === 'Transfer' || tx.paymentMethod === 'TRANSFER') continue;",
    'if (!Number.isFinite(tx.amountPaise) || tx.amountPaise <= 0) continue;',
    'if (!Number.isFinite(tx.timestampMs)) continue;',
    'inclusiveEnd ? tx.timestampMs > endMs : tx.timestampMs >= endMs',
    'if (!Number.isSafeInteger(sum)) return null;',
  ]) {
    assert.ok(counted.includes(s), `countedSpendPaise must contain: ${s}`);
  }
  assert.equal(count(rollover, /countedSpendPaise\(txs, category, window\.startMs, nowMs, true\)/g), 1, 'current window is [start, nowMs] inclusive');
  // Precomputed overload: both scans are replaceable, null poisons, and
  // absent precomputed keeps the legacy scans above as the fallback.
  for (const s of [
    'precomputed?: { currentPaise: number | null; previousPaise: number | null }',
    '? precomputed.currentPaise',
    ': countedSpendPaise(txs, category, window.startMs, nowMs, true);',
    'precomputed ? precomputed.previousPaise : countedSpendPaise(',
  ]) {
    assert.ok(rollover.includes(s), `budgetRollover precomputed form must contain: ${s}`);
  }
});

test('computeEffectiveBudget validation + carry gate pinned (per-row inputs an aggregation must replicate)', () => {
  for (const s of [
    "if (typeof row.rolloverEnabled !== 'boolean') return null;",
    'if (!isSafeInt(row.createdAtMs)) return null;',
    'if (!Array.isArray(txs)) return null;',
    'if (row.rolloverEnabled && row.createdAtMs < window.startMs) {',
    'budgetWindowFor(window.startMs - 1, row.cycleStartDay)',
    'const carry = rolloverCarryPaise({ basePaise: row.basePaise, spentPaise: prevSpentPaise });',
    'const effectivePaise = effectiveLimitPaise(row.basePaise, carryPaise);',
    // Validation order is unchanged with precomputed: the Array check
    // and window derivation still precede any use of the supplied sums.
    'const spentPaise = precomputed',
  ]) {
    assert.ok(rollover.includes(s), `budgetRollover must contain: ${s}`);
  }
});

test('per-row cycle variance pinned: cycleStartDay 1..28, non-1 cycle + overflow cases exist in util tests', () => {
  assert.ok(windows.includes('if (cycleStartDay < 1 || cycleStartDay > 28) return null;'));
  assert.ok(rolloverTest.includes('non-1 cycleStartDay uses that cycle window for current and prev spend'));
  assert.ok(rolloverTest.includes('spend overflow and effective-limit overflow -> null'));
  assert.ok(rolloverTest.includes('invalid row / now / txs -> null'));
});

test('main-memo lock pinned: wave-4 destructuring + deps leave no budgets/cycle knowledge in the main loop', () => {
  assert.ok(
    home.includes(
      'const { spend, spentToday, income, reviewCount, recent, wallets, derivedTotalPaise, accountLines, unsortedCount, homeDelta }',
    ),
  );
  assert.ok(home.includes('}, [transactions, nowMs, accountRows]);'));
  assert.ok(
    home.includes('derivedBalancesByAccount(transactions, nowMs)'),
    'residual ledger pass inside the main memo stays (see report)',
  );
});

test('single-source census: Plan, Insights and Home preview call the same computeEffectiveBudget', () => {
  for (const [name, src] of [['insights', insights], ['plan', plan], ['homePreview', homePreview]]) {
    assert.ok(
      src.includes('computeEffectiveBudget(budget, transactions, nowMs)'),
      `${name} must still consume computeEffectiveBudget (Pulse must not fork the oracle)`,
    );
  }
});

test('Pulse brand literal pinned: no exact-20 Type token in tokens.ts, so fontSize 20 stays', () => {
  assert.ok(!/alloType\(\s*20\s*,/.test(tokens) && !/bodyType\(\s*20\s*,/.test(tokens) && !/monoType\(\s*20\s*,/.test(tokens));
  assert.ok(home.includes('brandTitle: { fontSize: 20, fontFamily: AlloFont.bold, letterSpacing: -0.5 }'));
});
