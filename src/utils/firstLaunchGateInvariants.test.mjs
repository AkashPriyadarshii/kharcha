// Machine-checkable first-launch gate invariants for Pulse (Home), node-runnable
// source scans. Home must not paint the empty ledger or auto-open onboarding
// before the boot transaction hydrate lands: both are gated on the store's
// `hydrated` flag, not settingsHydrated alone.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const home = R('../../app/(tabs)/index.tsx');

function onboardingEffect(src) {
  const condStart = src.indexOf('settingsHydrated &&');
  assert.ok(condStart > 0, 'onboarding auto-open condition not found');
  const condEnd = src.indexOf(') {', condStart);
  assert.ok(condEnd > condStart, 'onboarding auto-open condition end not found');
  const depsStart = src.indexOf('}, [', condEnd);
  assert.ok(depsStart > condEnd, 'onboarding auto-open dependency array not found');
  const depsEnd = src.indexOf(']);', depsStart);
  assert.ok(depsEnd > depsStart, 'onboarding auto-open dependency array end not found');
  return {
    condition: src.slice(condStart, condEnd),
    deps: src.slice(depsStart, depsEnd),
  };
}

function recentEmptySlice(src) {
  const start = src.indexOf('recent.length === 0');
  assert.ok(start > 0, 'recent.length === 0 empty branch not found');
  const end = src.indexOf('<GroupedList', start);
  assert.ok(end > start, 'GroupedList usage after empty branch not found');
  return src.slice(start, end);
}

test('Pulse: hydrated selector exists', () => {
  assert.match(home, /useKharchaStore\(\(s\) => s\.hydrated\)/);
});

test('Pulse: onboarding auto-open effect requires hydrated in condition and deps', () => {
  const { condition, deps } = onboardingEffect(home);
  assert.match(condition, /\bsettingsHydrated\b/, 'condition lost settingsHydrated');
  assert.match(condition, /!onboardingDismissed/, 'condition lost !onboardingDismissed');
  assert.match(condition, /!listenerOn/, 'condition lost !listenerOn');
  assert.match(condition, /\bhydrated\b/, 'condition does not require hydrated');
  assert.match(deps, /\bhydrated\b/, 'dependency array does not include hydrated');
});

test('Pulse: recent-activity empty state is guarded by !hydrated', () => {
  const slice = recentEmptySlice(home);
  const guard = slice.indexOf('!hydrated');
  const emptyState = slice.indexOf('<ExpressiveEmptyState');
  assert.ok(emptyState > 0, 'ExpressiveEmptyState not found in empty branch slice');
  assert.ok(guard >= 0, '!hydrated not found in empty branch slice');
  assert.ok(guard < emptyState, '!hydrated must appear before <ExpressiveEmptyState');
});
