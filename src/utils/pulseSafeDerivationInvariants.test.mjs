// Characterization lock for the Pulse safe-to-spend pill cap
// (POV3-M5 leftover): BLOCKED branch. No production code changed in
// this wave; these invariants pin the measured baseline so a future
// wave cannot silently half-replace the per-row derivation.
//
// Why blocked (equivalence analysis, see wave report):
// - computeEffectiveBudget (budgetRollover.ts) is windowed per row by
//   cycleStartDay (1..28), so one aggregation pass must bucket by
//   (trimmedCategory x cycleStartDay x {current, previous}) with
//   per-bucket prefix-poison (countedSpendPaise returns null the
//   moment a running sum is not a safe integer: fractional amounts,
//   or a sum past MAX_SAFE_INTEGER).
// - The Pulse fallback loop (eff === null) deliberately diverges:
//   Number.isSafeInteger(amount) guard (util: Number.isFinite),
//   [start, endExclusive) upper bound (util current: <= nowMs),
//   no overflow check, wanted = row.category.trim() unguarded.
//   Replacing it needs parallel fallback buckets whose float sums
//   are only order-identical if accumulated in ledger order, and
//   whose behaviour on overflow rows is exactly where they differ.
// - The wave-4 read-only invariants pin the main memo's exact
//   destructuring line, its deps array ([transactions, nowMs,
//   accountRows] — no budgets, so relevant cycle days are unknown
//   there), and a total of exactly 2 `for (const t of transactions)`
//   heads. An in-main-memo aggregation therefore requires either
//   budgets deps + a new destructured return field (both break the
//   wave-4 anchors) or a ref/WeakMap side channel set during render
//   (unsafe under concurrent discarded renders), or generic buckets
//   for all 28 cycle days on every ledger change even with zero
//   LIMIT rows.
// Clean redesign for a future wave: a batch/overload API in
// budgetRollover.ts (single source for Plan/Insights/Home preview
// too), one ledger pass there, wave-4 invariants updated by their
// owning wave. Static scans only: they pin source shape, not values.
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

test('Pulse safe census (baseline lock): one per-row computeEffectiveBudget call over LIMIT rows', () => {
  assert.equal(count(home, /computeEffectiveBudget\(row, transactions, nowMs\)/g), 1);
  assert.equal(count(home, /for \(const row of limitRows\)/g), 1);
  assert.equal(count(home, /for \(const t of transactions\)/g), 2, 'main loop + fallback loop (wave-4 census)');
  const safeMemo = sliceBetween(
    home,
    'const { safeToSpend, safeToSpendBreakdown } = useMemo(',
    '}, [derivedTotalPaise, transactions, trackedBills, categoryLimitsPaise, budgets, nowMs, accountLines]);',
  );
  assert.ok(safeMemo.includes('const eff = computeEffectiveBudget(row, transactions, nowMs);'));
});

test('Pulse safe fallback divergence pinned: safe-int guard + end-exclusive bound + unguarded trim', () => {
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
  ]) {
    assert.ok(safeMemo.includes(s), `safe memo must contain fallback fragment: ${s}`);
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
});

test('computeEffectiveBudget validation + carry gate pinned (per-row inputs an aggregation must replicate)', () => {
  for (const s of [
    "if (typeof row.rolloverEnabled !== 'boolean') return null;",
    'if (!isSafeInt(row.createdAtMs)) return null;',
    'if (row.rolloverEnabled && row.createdAtMs < window.startMs) {',
    'budgetWindowFor(window.startMs - 1, row.cycleStartDay)',
    'const carry = rolloverCarryPaise({ basePaise: row.basePaise, spentPaise: prevSpentPaise });',
    'const effectivePaise = effectiveLimitPaise(row.basePaise, carryPaise);',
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
