// Render-perf invariants (v1.6.0 Wave 2): selection toggles must not
// recreate the Ledger renderer (row memo defeated), shared pressable
// must be memoized, uncapped ScrollViews get the established 50-row
// cap, and list keys must not embed the array index.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const R = (rel) => readFileSync(path.join(root, rel), 'utf8');

test('Ledger renderItem is stable across selection toggles', () => {
  const ledger = R('app/(tabs)/ledger.tsx');
  // selectedIds must not invalidate the renderer; selection reaches
  // cells via extraData + the event-synced ref. listRows stays a dep
  // because day-group edge rounding reads sibling rows.
  assert.doesNotMatch(ledger, /selectedIds, listRows\]/);
  assert.doesNotMatch(ledger, /handleSplit, selectedIds\]/);
  assert.match(ledger, /selectedIdsRef\.current\.has\(tx\.id\)/);
  // Clears must sync the ref at event time too: a state-only clear lets
  // the same-commit recall render stale selected styling.
  assert.match(ledger, /const clearSelection = useCallback\(\(\) => \{[\s\S]{0,160}selectedIdsRef\.current = new Set\(\);[\s\S]{0,160}setSelectedIds\(selectedIdsRef\.current\)/);
  assert.doesNotMatch(ledger, /setSelectedIds\(new Set\(\)\)/);
  assert.match(ledger, /getItemType=\{getItemType\}/);
  assert.match(ledger, /drawDistance=\{800\}/);
});

test('PressableScale is memoized', () => {
  const src = R('src/components/PressableScale.tsx');
  assert.match(src, /export const PressableScale = memo\(/);
});

test('Unrecognized list is capped at 50 mounted rows', () => {
  const src = R('app/unrecognized.tsx');
  assert.match(src, /const MAX_VISIBLE_ITEMS = 50;/);
  assert.match(src, /visibleItems\.slice\(0, effectiveVisibleCount\)/);
  // Pagination must keep every fetched message reachable (CodeRabbit #45):
  // footer expands the window; deep-link highlight expands it by derivation.
  assert.match(src, /setVisibleCount\(\(count\) => count \+ MAX_VISIBLE_ITEMS\)/);
  assert.match(src, /Math\.max\(visibleCount, highlightIndex \+ 1\)/);
});

test('Insights recurring keyExtractor does not embed index', () => {
  const src = R('app/(tabs)/insights.tsx');
  assert.doesNotMatch(src, /\$\{sub\.cadence\}-\$\{index\}/);
});
