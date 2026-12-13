// Wave M motion invariants (v1.0.7 scout-motion P0): duration-form spring
// velocity injection for pan sheets / TransactionRow / tab pill, dead
// bloom/pressBtn tokens removed, and drag-coupled sheet backdrops.
// Static source scans only -- feel is device-verified, never claimed here.
// Run: node --test src/utils/waveMotionInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const motion = R('../theme/motion.ts');
const row = R('../components/TransactionRow.tsx');
const tabBar = R('../components/FloatingTabBar.tsx');

const SHEETS = [
  'AddExpenseModal',
  'BudgetLimitModal',
  'QuickAddSheet',
  'TransactionEditModal',
  'OnboardingModal',
  'UnsortedWalk',
];

test('M2 tokens: SPRING_DURATION sheet/row/tabPill with ticket values; List policy documented', () => {
  assert.match(motion, /SPRING_DURATION/);
  assert.match(motion, /sheet:\s*\{ duration: 300, dampingRatio: 0\.8 \}/);
  assert.match(motion, /row:\s*\{ duration: 400, dampingRatio: 1, overshootClamping: true \}/);
  assert.match(motion, /tabPill:\s*\{ duration: 400, dampingRatio: 1 \}/);
  // M5 list policy lives in motion.ts (scout: document there).
  assert.match(motion, /MUST NOT.*entering|no entering/i);
});

test('M2 tokens: dead bloom/pressBtn removed (scout-verified zero callsites)', () => {
  assert.ok(!motion.includes('bloom'), 'bloom token must be deleted');
  assert.ok(!motion.includes('pressBtn'), 'pressBtn token must be deleted');
});

for (const name of SHEETS) {
  test(`M2 ${name}: pan settle injects clamped velocityY into duration spring`, () => {
    const src = R(`../components/${name}.tsx`);
    assert.ok(src.includes('SPRING_DURATION.sheet'), `${name} must use SPRING_DURATION.sheet`);
    assert.ok(src.includes('velocity:'), `${name} must pass velocity to withSpring`);
    assert.ok(
      src.includes('Math.max(-2000, Math.min(2000, e.velocityY))'),
      `${name} must clamp e.velocityY to +/-2000`,
    );
    // Dismiss thresholds unchanged: translationY>90 or velocityY>600 dismiss.
    assert.ok(src.includes('e.translationY > 90 || e.velocityY > 600'), `${name} dismiss threshold changed`);
  });

  test(`M3 ${name}: backdrop opacity interpolates on translateY`, () => {
    const src = R(`../components/${name}.tsx`);
    assert.ok(src.includes('interpolate('), `${name} backdrop must use interpolate`);
    assert.ok(src.includes('backdropAnimStyle'), `${name} must define backdropAnimStyle`);
    const idx = src.indexOf('backdropAnimStyle');
    const slice = src.slice(idx, idx + 600);
    assert.ok(slice.includes('translateY'), 'backdrop opacity must derive from translateY shared value');
  });
}

test('M2 TransactionRow: settle springs inject clamped velocityX (onEnd + onFinalize)', () => {
  assert.ok(row.includes('SPRING_DURATION.row'), 'row settle must use SPRING_DURATION.row');
  const hits = row.split('Math.max(-2000, Math.min(2000, e.velocityX))').length - 1;
  assert.ok(hits >= 2, `expected >=2 clamped velocityX injections (onEnd/onFinalize), found ${hits}`);
  assert.ok(!row.includes('withSpring(-OPEN_WIDTH, SPRING.snap)') && !row.includes('withSpring(OPEN_WIDTH, SPRING.snap)'), 'gesture settle must not use physics SPRING.snap');
});

test('M2 FloatingTabBar: pill uses SPRING_DURATION.tabPill', () => {
  assert.ok(tabBar.includes('SPRING_DURATION.tabPill'), 'pill must use tabPill token');
  assert.ok(!tabBar.includes('withSpring(target, SPRING.snap)'), 'pill must not use SPRING.snap');
});
