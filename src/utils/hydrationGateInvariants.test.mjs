// Machine-checkable hydration-gate invariants for Pulse, Ledger, Split and
// Insights (node-runnable source scans). Pre-hydrate screens must not paint
// zeroed figures from empty transactions, and a failed hydrate (which sets
// hydrated:true plus errorMsg) must surface a visible Retry banner instead
// of presenting as a genuine empty ledger.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const home = R('../../app/(tabs)/index.tsx');
const ledger = R('../../app/(tabs)/ledger.tsx');
const split = R('../../app/(tabs)/split.tsx');
const insights = R('../../app/(tabs)/insights.tsx');

function bannerSlice(src, label) {
  const start = src.indexOf('hydrated && errorMsg');
  assert.ok(start > 0, `${label}: hydrated && errorMsg banner not found`);
  const end = src.indexOf(') : null}', start);
  assert.ok(end > start, `${label}: banner slice end not found`);
  return src.slice(start, end);
}

test('Pulse: !hydrated early-return spinner gate before main return', () => {
  const gate = home.indexOf('if (!hydrated)');
  assert.ok(gate > 0, 'Pulse: if (!hydrated) gate not found');
  const slice = home.slice(gate, gate + 800);
  assert.match(slice, /ActivityIndicator accessibilityLabel="Loading transactions"/);
  assert.ok(slice.includes('Loading your ledger'), 'Pulse: loading copy not in gate slice');
  const mainMatch = home.slice(gate).match(/\n {2}return \(\r?\n {4}<SafeAreaView/);
  assert.ok(mainMatch && mainMatch.index > 0, 'Pulse: main return not found after gate');
  assert.match(home, /ActivityIndicator,|,\s*ActivityIndicator|import \{[^}]*ActivityIndicator/);
});

test('Pulse: errorMsg banner with Retry calling hydrate', () => {
  assert.match(home, /useKharchaStore\(\(s\) => s\.errorMsg\)/);
  assert.match(home, /useKharchaStore\(\(s\) => s\.hydrate\)/);
  const slice = bannerSlice(home, 'Pulse');
  assert.ok(slice.includes('{errorMsg}'), 'Pulse: banner does not render {errorMsg}');
  assert.ok(slice.includes('accessibilityRole="alert"'), 'Pulse: banner missing alert role');
  assert.ok(slice.includes('Retry'), 'Pulse: banner missing Retry');
  assert.ok(slice.includes('void hydrate()'), 'Pulse: Retry does not call void hydrate()');
});

test('Ledger: transaction count is gated on hydrated', () => {
  const snippet = "? `${filtered.length} transaction${filtered.length === 1 ? '' : 's'}`";
  assert.ok(ledger.includes(snippet), 'Ledger: exact gated count snippet not found');
  assert.ok(ledger.includes(": 'Loading…'"), 'Ledger: Loading… fallback not found');
  const countIdx = ledger.indexOf(snippet);
  const hydratedIdx = ledger.lastIndexOf('{hydrated', countIdx);
  assert.ok(hydratedIdx > 0 && hydratedIdx < countIdx, 'Ledger: hydrated ternary must precede count');
});

test('Ledger: errorMsg banner with Retry calling hydrate', () => {
  assert.match(ledger, /useKharchaStore\(\(s\) => s\.errorMsg\)/);
  assert.match(ledger, /useKharchaStore\(\(s\) => s\.hydrate\)/);
  const slice = bannerSlice(ledger, 'Ledger');
  assert.ok(slice.includes('{errorMsg}'), 'Ledger: banner does not render {errorMsg}');
  assert.ok(slice.includes('accessibilityRole="alert"'), 'Ledger: banner missing alert role');
  assert.ok(slice.includes('Retry'), 'Ledger: banner missing Retry');
  assert.ok(slice.includes('void hydrate()'), 'Ledger: Retry does not call void hydrate()');
});

test('Split: hydrated selector gates the empty settlements state', () => {
  assert.match(split, /useKharchaStore\(\(s\) => s\.hydrated\)/);
  const gate = ') : !hydrated ? null : settlements.length === 0 ? (';
  assert.ok(split.includes(gate), `Split: exact gate snippet not found: ${gate}`);
  const gateIdx = split.indexOf(gate);
  const mapIdx = split.indexOf('settlements.map', gateIdx);
  assert.ok(mapIdx > gateIdx, 'Split: settlements.map not found after gate');
  const slice = split.slice(gateIdx, mapIdx);
  assert.ok(slice.includes("Enter each person's net balance"), 'Split: empty copy not after gate');
});

test('Insights: errorMsg banner sits in the header fragment before handleScanSms', () => {
  assert.match(insights, /useKharchaStore\(\(s\) => s\.errorMsg\)/);
  assert.match(insights, /useKharchaStore\(\(s\) => s\.hydrate\)/);
  const headerIdx = insights.indexOf('const header = useMemo');
  const scanIdx = insights.indexOf('const handleScanSms');
  const bannerIdx = insights.indexOf('hydrated && errorMsg');
  assert.ok(headerIdx > 0 && bannerIdx > headerIdx, 'Insights: banner not inside header');
  assert.ok(scanIdx > bannerIdx, 'Insights: banner must precede handleScanSms/footer region');
  const slice = bannerSlice(insights, 'Insights');
  assert.ok(slice.includes('{errorMsg}'), 'Insights: banner does not render {errorMsg}');
  assert.ok(slice.includes('accessibilityRole="alert"'), 'Insights: banner missing alert role');
  assert.ok(slice.includes('Retry'), 'Insights: banner missing Retry');
  assert.ok(slice.includes('void hydrate()'), 'Insights: Retry does not call void hydrate()');
  assert.ok(insights.includes('if (!hydrated)'), 'Insights: existing !hydrated gate lost');
});
