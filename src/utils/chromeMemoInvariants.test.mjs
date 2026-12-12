// POV3-M5 chrome memo invariants (bounded): FloatingTabBar must not scan
// the whole transactions array itself (reviewCount arrives as a prop from
// app/(tabs)/_layout.tsx, which owns the subscription + useMemo reduce),
// and SpendingHeatmap must be React.memo with a separately memoized
// HeatmapDayCell whose props are narrow primitives + a stable onPress.
// These are node-runnable source scans: they pin prop/memo shapes and
// prove behaviour strings (tab roles/labels, cell a11y, hitSlop) survive.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const tabBar = R('../components/FloatingTabBar.tsx');
const heatmap = R('../components/SpendingHeatmap.tsx');
const layout = R('../../app/(tabs)/_layout.tsx');

// --- FloatingTabBar: no transactions subscription / reduce of its own ---
test('FloatingTabBar: no s.transactions subscription remains', () => {
  assert.doesNotMatch(tabBar, /s\.transactions/, 'FloatingTabBar still subscribes to s.transactions');
  assert.doesNotMatch(tabBar, /transactions\.reduce/, 'FloatingTabBar still reduces transactions itself');
});

test('FloatingTabBar: receives reviewCount via props (default 0) and uses it', () => {
  assert.match(tabBar, /reviewCount\?: number/, 'FloatingTabBarProps should declare reviewCount?: number');
  assert.match(tabBar, /reviewCount = 0/, 'FloatingTabBar should destructure reviewCount with default 0');
  assert.match(tabBar, /reviewCount > 0/, 'FloatingTabBar should gate the badge on reviewCount > 0');
  assert.match(tabBar, /\$\{label\}, \$\{reviewCount\} needs review/, 'badge a11y label should still interpolate reviewCount');
});

test('FloatingTabBar: export is React.memo-wrapped', () => {
  assert.match(tabBar, /export const FloatingTabBar = React\.memo\(/);
});

// --- _layout mount site passes the derived count ---
test('_layout: subscribes transactions and derives reviewCount with useMemo reduce', () => {
  assert.match(layout, /const transactions = useKharchaStore\(\(s\) => s\.transactions\);/);
  assert.match(
    layout,
    /transactions\.reduce\(\(n, t\) => n \+ \(t\.needsReview && !t\.isDeleted \? 1 : 0\), 0\)/,
    '_layout should reduce needsReview && !isDeleted into reviewCount',
  );
  assert.match(layout, /useMemo\(/, '_layout should memoize the reviewCount reduce');
});

test('_layout: passes reviewCount to FloatingTabBar and keeps renderTabBar stable per count', () => {
  assert.match(layout, /reviewCount=\{reviewCount\}/, '_layout should pass reviewCount={reviewCount}');
  assert.match(layout, /\[reviewCount\]/, 'renderTabBar useCallback deps should be [reviewCount]');
});

// --- FloatingTabBar behaviour strings preserved ---
test('FloatingTabBar: tab labels/a11y roles still present', () => {
  assert.match(tabBar, /accessibilityRole="tablist"/);
  assert.match(tabBar, /accessibilityRole="tab"/);
  assert.match(tabBar, /accessibilityState=\{\{ selected: focused \}\}/);
  assert.match(tabBar, /needs review/);
  assert.match(tabBar, /\{reviewCount > 9 \? '9\+' : reviewCount\}/);
});

// --- SpendingHeatmap: memoized component + memoized day cell ---
test('SpendingHeatmap: exported component is React.memo', () => {
  assert.match(heatmap, /export const SpendingHeatmap = React\.memo\(/);
});

test('SpendingHeatmap: day cell is a separate memoized HeatmapDayCell with narrow props', () => {
  assert.match(heatmap, /interface HeatmapDayCellProps \{/);
  assert.match(heatmap, /const HeatmapDayCell = React\.memo\(/);
  for (const snippet of [
    'dateKey: string',
    'level: 0 | 1 | 2 | 3 | 4',
    'selected: boolean',
    'accessibilityLabel: string',
    'backgroundColor: string',
    'borderColor: string',
    'onPress: (dateKey: string) => void',
  ]) {
    assert.ok(heatmap.includes(snippet), `HeatmapDayCellProps missing narrow prop: ${snippet}`);
  }
  assert.match(heatmap, /<HeatmapDayCell\b/, 'SpendingHeatmap should render HeatmapDayCell');
  assert.match(heatmap, /key=\{day\.dateKey\}/, 'cells should stay keyed by dateKey');
});

test('SpendingHeatmap: parent press handler is a stable useCallback', () => {
  assert.match(heatmap, /const handleDayCellPress = useCallback\(/);
  assert.match(heatmap, /const handleDismissSelected = useCallback\(/);
});

test('SpendingHeatmap: hitSlop={11} preserved inside HeatmapDayCell', () => {
  const cellIdx = heatmap.indexOf('const HeatmapDayCell = React.memo(');
  assert.ok(cellIdx >= 0, 'HeatmapDayCell definition not found');
  const hitIdx = heatmap.indexOf('hitSlop={11}', cellIdx);
  assert.ok(hitIdx > cellIdx, 'hitSlop={11} should appear inside HeatmapDayCell (after its definition)');
});

test('SpendingHeatmap: cell a11y labels/states unchanged', () => {
  // Sample label string built by the parent (stealth masking preserved).
  assert.ok(
    heatmap.includes("`${day.dateKey}, ${stealth ? 'hidden amount' : formatPaise(day.totalPaise)} spent`"),
    'cell accessibilityLabel template should be unchanged',
  );
  const cellIdx = heatmap.indexOf('const HeatmapDayCell = React.memo(');
  const cellSource = heatmap.slice(cellIdx);
  assert.match(cellSource, /accessibilityRole="button"/);
  assert.match(cellSource, /accessibilityLabel=\{accessibilityLabel\}/);
  assert.match(cellSource, /accessibilityState=\{\{ selected \}\}/);
  assert.match(heatmap, /accessibilityLabel="30-day spending rhythm heatmap"/);
  assert.match(heatmap, /accessibilityLabel="Dismiss selected day summary"/);
});

test('SpendingHeatmap: wave-3 selected pill minHeight 44 preserved', () => {
  const m = heatmap.match(/\bselectedPill:\s*\{([^}]*)\}/);
  assert.ok(m, 'selectedPill style not found');
  assert.match(m[1], /minHeight:\s*44/);
});
