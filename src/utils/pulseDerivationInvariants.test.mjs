// Machine-checkable invariants for the Pulse ledger-derivation
// consolidation (node-runnable source scans).
//
// Baseline census measured pre-change in app/(tabs)/index.tsx
// (transaction-loop heads):
//   - `for (const t of transactions)` x2: main figures memo (~230)
//     and the safe-to-spend per-row fallback (~382).
//   - `transactions.reduce((n, t) => (isUnsortedTx(t) ...` x1:
//     standalone unsortedCount memo (~327).
//   - `samePointLastMonthDelta(transactions, nowMs)` x1: standalone
//     homeDelta memo (~331); the util loops over txs itself.
//   Total baseline = 4 heads over the ledger per transactions change.
// Post-change target = 2: the consolidated main-memo loop plus the
// safe-to-spend fallback loop (left untouched). Strictly less.
//
// Static-scan limits: these prove the loop heads, formulas and
// consumers exist in source, not rendered values on device (the
// numeric formulas are asserted character-for-character against
// the strings in src/utils/homeDelta.ts).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const home = R('../../app/(tabs)/index.tsx');
const tokens = R('../theme/tokens.ts');
const homeDeltaUtil = R('./homeDelta.ts');

function sliceBetween(src, startAnchor, endAnchor) {
  const start = src.indexOf(startAnchor);
  assert.ok(start >= 0, `anchor not found: ${startAnchor}`);
  const end = src.indexOf(endAnchor, start + startAnchor.length);
  assert.ok(end > start, `end anchor not found after: ${startAnchor}`);
  return src.slice(start, end);
}

const count = (src, re) => [...src.matchAll(re)].length;

const mainMemo = () =>
  sliceBetween(
    home,
    'const { spend, spentToday, income, reviewCount, recent, wallets, derivedTotalPaise, accountLines, unsortedCount, homeDelta }',
    '}, [transactions, nowMs, accountRows]);',
  );

test('Pulse derivation census: transaction-loop heads strictly below the pre-change baseline of 4', () => {
  const forOfTx = count(home, /for \(const t of transactions\)/g);
  const reduceTx = count(home, /transactions\.reduce\(\(n, t\)/g);
  const samePointCalls = count(home, /samePointLastMonthDelta\(transactions/g);
  // Baseline (pre-change): for-of 2 + reduce 1 + samePoint call 1 = 4.
  assert.equal(forOfTx, 2, 'only the main-memo loop and the safe-to-spend fallback loop may remain');
  assert.equal(reduceTx, 0, 'standalone unsortedCount reduce pass must be gone');
  assert.equal(samePointCalls, 0, 'standalone homeDelta pass must be gone');
  assert.equal(forOfTx + reduceTx + samePointCalls, 2, 'post-change census must be exactly 2 (< baseline 4)');
});

test('Pulse derivation: unsortedCount + homeDelta come from the consolidated main memo', () => {
  assert.ok(!home.includes('const unsortedCount = useMemo('), 'standalone unsortedCount memo must be deleted');
  assert.ok(!home.includes('const homeDelta = useMemo('), 'standalone homeDelta memo must be deleted');
  assert.ok(
    home.includes(
      'const { spend, spentToday, income, reviewCount, recent, wallets, derivedTotalPaise, accountLines, unsortedCount, homeDelta }',
    ),
    'main memo destructuring must yield unsortedCount + homeDelta',
  );
  const memo = mainMemo();
  assert.ok(memo.includes('unsortedCount: unsorted,'), 'main memo must return unsortedCount');
  assert.ok(memo.includes('homeDelta,'), 'main memo must return homeDelta');
  assert.ok(
    memo.includes('if (isUnsortedTx(t)) unsorted += 1;'),
    'unsorted counting must happen inside the existing main loop',
  );
});

test('Pulse derivation: homeDelta windows + counted-spend guard copied character-for-character from homeDelta.ts', () => {
  const memo = mainMemo();
  for (const formula of [
    'new Date(now.getFullYear(), now.getMonth(), 1).getTime()',
    'new Date(now.getFullYear(), now.getMonth() - 1, 1).getTime()',
    'monthStartMs - 1',
    'Math.min(lastMonthStartMs + elapsedMs, lastMonthEndMs)',
    't.timestampMs >= monthStartMs && t.timestampMs <= nowMs',
    't.timestampMs >= lastMonthStartMs && t.timestampMs <= lastWindowEndMs',
    'deltaPaise: currentPaise - lastMonthPaise',
    'hasLastMonth: lastMonthRows > 0',
    "!Number.isSafeInteger(nowMs)",
    'Number.isNaN(now.getTime())',
  ]) {
    assert.ok(memo.includes(formula), `main memo must contain exact homeDelta formula: ${formula}`);
    // The window formulae must also still exist verbatim in the util.
    // (Boundary comparisons use tx. there vs t. here, so excluded.)
    if (
      !formula.startsWith('t.timestampMs') &&
      (formula.includes('lastMonth') || formula.includes('monthStartMs - 1'))
    ) {
      assert.ok(homeDeltaUtil.includes(formula), `util must still contain: ${formula}`);
    }
  }
  for (const guard of [
    '!t.isIncome',
    '!t.isDeleted',
    "t.category !== 'Transfer'",
    "t.paymentMethod !== 'TRANSFER'",
    'Number.isFinite(t.amountPaise)',
    't.amountPaise > 0',
    'Number.isFinite(t.timestampMs)',
  ]) {
    assert.ok(memo.includes(guard), `main loop counted-spend guard must include: ${guard}`);
  }
});

test('Pulse derivation: consumers unchanged (deltaText + shortcuts tile read the same names)', () => {
  assert.ok(home.includes('homeDelta?.hasLastMonth'), 'deltaText must still gate on homeDelta.hasLastMonth');
  assert.ok(
    home.includes('${formatPaise(homeDelta.deltaPaise)} more than last month'),
    'deltaText must still use homeDelta.deltaPaise verbatim',
  );
  assert.ok(home.includes('unsortedCount={unsortedCount}'), 'shortcuts tile must still receive unsortedCount verbatim');
});

test('Pulse derivation: hero/safe behaviour markers preserved', () => {
  assert.ok(
    home.includes('const heroParts = safeToSpend ? splitRupeeParts(safeToSpend.amountPaise) : parts;'),
    'hero big figure must still derive from safeToSpend',
  );
  assert.ok(home.includes('computeSafeToSpendLite(breakdownInput)'), 'safe lite oracle must still be fed breakdownInput');
  assert.ok(
    home.includes('computeSafeToSpendBreakdown(breakdownInput)'),
    'safe breakdown must still be fed breakdownInput',
  );
  assert.ok(
    home.includes("accessibilityLabel={heroAccessibilityLabel}"),
    'hero accessibility label wiring must be preserved',
  );
});

test('Pulse derivation: only narrow sections memoized (budgets=nowMs, shortcuts=theme+unsortedCount)', () => {
  assert.ok(home.includes('const budgetsSection = useMemo('), 'budgets section must be memoized cheaply');
  const budgetsSlice = sliceBetween(home, 'const budgetsSection = useMemo(', 'const shortcutsSection = useMemo(');
  assert.ok(budgetsSlice.includes('[nowMs]'), 'budgets section deps must be the single narrow value nowMs');
  assert.ok(home.includes('const shortcutsSection = useMemo('), 'shortcuts section must be memoized cheaply');
  const shortcutsSlice = sliceBetween(home, 'const shortcutsSection = useMemo(', 'const renderHomeSection');
  assert.ok(
    shortcutsSlice.includes('[theme, unsortedCount]'),
    'shortcuts section deps must be the narrow values theme + unsortedCount',
  );
  assert.ok(home.includes('case \'budgets\':') && home.includes('case \'shortcuts\':'), 'renderHomeSection switch must remain');
});

test('Pulse brand: no exact-20 Type token exists, so the fontSize 20 literal stays', () => {
  assert.ok(
    !/alloType\(\s*20\s*,/.test(tokens) && !/bodyType\(\s*20\s*,/.test(tokens) && !/monoType\(\s*20\s*,/.test(tokens),
    'tokens.ts must have no exact fontSize-20 Type token (checked pre-change)',
  );
  assert.ok(
    home.includes('brandTitle: { fontSize: 20, fontFamily: AlloFont.bold, letterSpacing: -0.5 }'),
    'brand literal must stay verbatim when no exact token exists',
  );
});
