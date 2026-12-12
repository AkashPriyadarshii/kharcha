// Invariants for the Spend Breakdown donut extraction (POV3-M4 bounded step).
// The donut card used to live inline in the ~400-line header useMemo in
// app/(tabs)/insights.tsx, so any header state change rebuilt its JSX.
// It now lives in src/components/InsightsDonutCard.tsx as a React.memo
// component with narrow, precomputed props. These tests pin that shape:
// component exists + memoised, insights renders it, the old inline SVG /
// centre-total block is gone from insights.tsx, props stay narrow (no
// store / transaction coupling), wave-2 a11y behaviour survives the move,
// and the footer sync button's disabled state uses muted token colours
// instead of an opacity wash.
import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';

const componentUrl = new URL('../components/InsightsDonutCard.tsx', import.meta.url);
const insightsUrl = new URL('../../app/(tabs)/insights.tsx', import.meta.url);

const componentExists = existsSync(componentUrl);
const componentSource = componentExists ? readFileSync(componentUrl, 'utf8') : '';
const insightsSource = readFileSync(insightsUrl, 'utf8');

test('InsightsDonutCard.tsx exists and exports a React.memo component', () => {
  assert.ok(componentExists, 'src/components/InsightsDonutCard.tsx should exist');
  assert.match(componentSource, /export const InsightsDonutCard = React\.memo\(/);
});

test('insights.tsx imports and renders InsightsDonutCard', () => {
  assert.match(
    insightsSource,
    /import \{ InsightsDonutCard \} from '\.\.\/\.\.\/src\/components\/InsightsDonutCard';/,
  );
  assert.match(insightsSource, /<InsightsDonutCard\b/);
});

test('old inline donut SVG and centre-total block are gone from insights.tsx', () => {
  assert.doesNotMatch(insightsSource, /styles\.donutCenter/);
  assert.doesNotMatch(insightsSource, /styles\.donutTotal/);
  assert.doesNotMatch(insightsSource, /donutA11yLabel/);
  assert.doesNotMatch(insightsSource, /<Svg\b/);
});

test('donut props are narrow: precomputed rows, selection, stealth, period label', () => {
  assert.match(componentSource, /export interface InsightsDonutRow \{/);
  assert.match(componentSource, /export interface InsightsDonutCardProps \{/);
  for (const prop of [
    'rows',
    'grandTotalPaise',
    'selectedCategory',
    'onSelectCategory',
    'stealth',
    'theme',
    'periodLabel',
  ]) {
    assert.ok(
      componentSource.includes(`${prop}:`) || componentSource.includes(`${prop}?:`),
      `InsightsDonutCardProps should declare ${prop}`,
    );
  }
  for (const field of ['category', 'amountPaise', 'pct', 'color']) {
    assert.ok(
      componentSource.includes(`${field}:`),
      `InsightsDonutRow should declare ${field}`,
    );
  }
  // Narrow means presentational: no store subscription, no raw transactions.
  assert.doesNotMatch(componentSource, /useKharchaStore/);
  assert.doesNotMatch(componentSource, /KharchaTransaction/);
});

test('wave-2 a11y behaviour is preserved inside the component', () => {
  // Polite centre total (announces selection changes).
  assert.match(componentSource, /accessibilityLiveRegion="polite"/);
  // Chart-level label.
  assert.match(componentSource, /Spend breakdown chart/);
  // Legend rows announce selection state and stealth-masked amounts.
  assert.match(componentSource, /hidden amount/);
  assert.match(componentSource, /', selected'/);
  assert.match(componentSource, /accessibilityState=\{\{ selected: isSelected \}\}/);
});

test('syncBtn disabled state uses muted token colours, not opacity 0.6', () => {
  const btnIdx = insightsSource.indexOf('styles.syncBtn,');
  assert.ok(btnIdx >= 0, 'syncBtn style usage should exist in insights.tsx');
  const btnSlice = insightsSource.slice(btnIdx, btnIdx + 300);
  assert.doesNotMatch(btnSlice, /opacity:/);
  assert.ok(
    btnSlice.includes('scanning ? theme.surface3 : theme.accent'),
    'disabled syncBtn background should be theme.surface3',
  );

  const textIdx = insightsSource.indexOf('styles.syncBtnText');
  assert.ok(textIdx >= 0, 'syncBtnText style usage should exist in insights.tsx');
  const textSlice = insightsSource.slice(textIdx, textIdx + 200);
  assert.ok(
    textSlice.includes('scanning ? theme.ink3 : theme.accentInk'),
    'disabled syncBtn label should be theme.ink3',
  );
});
