// G7 animation-property guard (memo 05-measurement-proof.md §4 G7) +
// task item 3. Animation-performance skill rule: transform/opacity are
// composite-tier; width/height/margin/padding/flex/top/left are layout-tier
// (layout+paint+composite per frame) and must not be animated. Frame budget
// is 16.7ms @60Hz / ~8.3ms @120Hz — a layout animation spends it on re-measure
// of the whole subtree, which is exactly the F1/F2 risk in memo 05 §3.
//
// Run: node --test src/utils/motionGuard.test.mjs
// Budgets measured 2026-12-11 on commit d85511f (post-visual tree; both
// budgets re-verified 0): the scanned files are clean today (PressableScale
// animates transform:[{scale}] only; no onScroll handlers in scope), so the
// ratchet is the floor, not a headroom number. Census: run this file; a
// failure prints file:line sites.
// Heuristic limits (memo 05 G7) — stated exactly, both directions:
// - Animated-style window: a layout-prop key within 500 chars after a
//   withTiming/withSpring/useAnimatedStyle token. ESCAPES (silent pass):
//   a layout key MORE than 500 chars after its token, and an animation
//   built indirectly (shared value fed into width: sv.value far from the
//   token). False-trips (loud fail, acceptable): a layout key in nearby
//   STATIC style text after such a token.
// - onScroll: brace-aware extraction (findMatchingBraceEnd counts nested
//   braces to the matching close of the JSX expression). This fixes the
//   former escape where a regex truncated at the first `}` and missed a
//   set[A-Z] setter placed after a nested object argument. Remaining
//   ESCAPES (silent pass): a handler referenced by name
//   (onScroll={handleScroll}) whose body lives elsewhere is not inspected;
//   braces inside string literals are counted naively, so a `}`/`{` in a
//   string can truncate/desync the block. Comments are stripped before
//   scanning; strings are not.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// Memo 05 G7 scope.
const MOTION_FILES = [
  ['app/profile.tsx', '../../app/profile.tsx'],
  ['src/components/ProfileSettingsSections.tsx', '../components/ProfileSettingsSections.tsx'],
  ['src/components/PressableScale.tsx', '../components/PressableScale.tsx'],
  ['src/theme/motion.ts', '../theme/motion.ts'],
];
// Layout-tier properties that must never appear as animated style keys.
const LAYOUT_PROP = /\b(width|height|margin|marginTop|marginBottom|marginLeft|marginRight|padding|paddingTop|paddingBottom|paddingLeft|paddingRight|flex|top|left)\s*:/g;
// How far after an animation token to look for the animated style keys.
const ANIMATED_WINDOW_CHARS = 500;
// Measured @ d85511f: 0 layout-prop keys in any animated window; 0 onScroll
// handlers containing a set[A-Z] state setter.
const LAYOUT_ANIMATION_BUDGET = 0;
const SCROLL_SETSTATE_BUDGET = 0;

function stripComments(source) {
  return source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/[^\n]*/g, '');
}

function readClean(url) {
  return stripComments(readFileSync(new URL(url, import.meta.url), 'utf8'));
}

function lineAt(source, index) {
  return source.slice(0, index).split('\n').length;
}

// Index of the `}` matching the `{` at openIndex, counting nested braces.
// Returns -1 when the braces never balance. Braces inside string literals
// are counted naively (documented escape in the header).
function findMatchingBraceEnd(source, openIndex) {
  let depth = 0;
  for (let i = openIndex; i < source.length; i++) {
    if (source[i] === '{') depth++;
    else if (source[i] === '}') {
      depth--;
      if (depth === 0) return i;
    }
  }
  return -1;
}

test('G7 animation-property guard: no layout-tier props (width/height/margin/padding/flex/top/left) inside withTiming/withSpring/useAnimatedStyle windows (budget 0, measured @ d85511f)', () => {
  const hits = [];
  for (const [label, url] of MOTION_FILES) {
    const clean = readClean(url);
    for (const m of clean.matchAll(/\b(?:withTiming|withSpring|useAnimatedStyle)\b/g)) {
      const windowText = clean.slice(m.index, m.index + ANIMATED_WINDOW_CHARS);
      for (const p of windowText.matchAll(LAYOUT_PROP)) {
        hits.push(
          `${label}:${lineAt(clean, m.index + p.index)}: '${p[1]}:' within ${ANIMATED_WINDOW_CHARS} chars of '${m[0]}' (line ${lineAt(clean, m.index)})`,
        );
      }
    }
  }
  assert.ok(
    hits.length <= LAYOUT_ANIMATION_BUDGET,
    `animated layout-prop sites (> budget ${LAYOUT_ANIMATION_BUDGET}):\n${hits.join('\n')}\n` +
      'Animate transform/opacity instead (composite-tier); layout props re-measure the ' +
      'subtree every frame (memo 05 G7, animation-performance frame budget).',
  );
});

test('G7 scroll guard: no onScroll handler calls a set[A-Z] state setter (budget 0, measured @ d85511f)', () => {
  const hits = [];
  for (const [label, url] of MOTION_FILES) {
    const clean = readClean(url);
    for (const m of clean.matchAll(/\bonScroll\s*=\s*\{/g)) {
      const openIndex = m.index + m[0].length - 1;
      const closeIndex = findMatchingBraceEnd(clean, openIndex);
      // Unbalanced braces: scan to EOF rather than silently pass.
      const block = clean.slice(openIndex + 1, closeIndex >= 0 ? closeIndex : undefined);
      if (/\bset[A-Z][\w$]*\s*\(/.test(block)) {
        hits.push(`${label}:${lineAt(clean, m.index)}: onScroll={...} contains a set[A-Z] setter`);
      }
    }
  }
  assert.ok(
    hits.length <= SCROLL_SETSTATE_BUDGET,
    `onScroll state-setter sites (> budget ${SCROLL_SETSTATE_BUDGET}):\n${hits.join('\n')}\n` +
      'setState per scroll frame re-renders per frame and blows the frame budget; ' +
      'keep scroll handlers setter-free (memo 05 G7).',
  );
});
