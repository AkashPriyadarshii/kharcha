// Touch-target / disabled-contrast invariants (POV3-M6/M7, node-runnable
// source scans). Static-scan limits: these prove the style literals/props
// exist in source, not that a device renders them at the expected size —
// the device screenshots are the visual gate.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const heatmap = R('../components/SpendingHeatmap.tsx');
const split = R('../../app/(tabs)/split.tsx');
const imp = R('../../app/import-statement.tsx');
const ledger = R('../../app/(tabs)/ledger.tsx');

function styleBlock(src, name) {
  const m = src.match(new RegExp(`\\b${name}:\\s*\\{([^}]*)\\}`));
  return m ? m[1] : null;
}
function styleNum(src, style, prop) {
  const block = styleBlock(src, style);
  if (!block) return null;
  const m = block.match(new RegExp(`\\b${prop}:\\s*(\\d+(?:\\.\\d+)?)`));
  return m ? Number(m[1]) : null;
}
function sliceFrom(src, marker, endMarker = '</PressableScale>') {
  const i = src.indexOf(marker);
  assert.ok(i >= 0, `marker not found: ${marker}`);
  const j = src.indexOf(endMarker, i);
  assert.ok(j > i, `end marker not found after: ${marker}`);
  return src.slice(i, j + endMarker.length);
}

// M6: heatmap day cells are ~23dp visual; hitSlop 8 gave ~39dp effective
// (23 + 2*8). The exact fix value is hitSlop 11 -> 23 + 2*11 = 45dp.
test('M6 heatmap: day-cell Pressable hitSlop is exactly 11 (effective >=45dp)', () => {
  const cellSlice = sliceFrom(heatmap, 'rhythm.cells.slice', '</Pressable>');
  const m = cellSlice.match(/hitSlop=\{(\d+)\}/);
  assert.ok(m, 'heatmap day cell has no numeric hitSlop');
  assert.equal(Number(m[1]), 11, `heatmap day-cell hitSlop = ${m[1]}, expected exactly 11`);
  assert.ok(23 + 2 * Number(m[1]) >= 45, 'effective target at 23dp cell is < 45dp');
});

// M6: selected-day pill was ~27dp; exact fix is style minHeight 44.
test('M6 heatmap: selected pill style minHeight is exactly 44', () => {
  const v = styleNum(heatmap, 'selectedPill', 'minHeight');
  assert.equal(v, 44, `selectedPill.minHeight = ${v}, expected exactly 44`);
});

// M6: every backBtn style definition in app/**/*.tsx declares a >=44
// visual target (hitSlop alone does not satisfy visual/target guidance).
// Enumerated dynamically so new screens with a backBtn are covered.
test('M6 backBtn: every backBtn style in app/**/*.tsx has width/height >= 44', () => {
  const appDir = fileURLToPath(new URL('../../app/', import.meta.url));
  const files = [];
  const walk = (dir) => {
    for (const ent of readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, ent.name);
      if (ent.isDirectory()) walk(full);
      else if (ent.isFile() && ent.name.endsWith('.tsx')) files.push(full);
    }
  };
  walk(appDir);
  const withBackBtn = files.filter((f) => /\bbackBtn:\s*\{/.test(readFileSync(f, 'utf8')));
  assert.ok(
    withBackBtn.length >= 15,
    `expected >=15 files defining backBtn, found ${withBackBtn.length} (scan enumeration broken?)`,
  );
  const problems = [];
  for (const f of withBackBtn) {
    const rel = path.relative(appDir, f).split(path.sep).join('/');
    const src = readFileSync(f, 'utf8');
    const blocks = [...src.matchAll(/\bbackBtn:\s*\{([^}]*)\}/g)].map((m) => m[1]);
    if (blocks.length === 0) problems.push(`${rel}: backBtn block not extractable`);
    for (const block of blocks) {
      for (const prop of ['width', 'height']) {
        const m = block.match(new RegExp(`\\b${prop}:\\s*(\\d+(?:\\.\\d+)?)`));
        const v = m ? Number(m[1]) : null;
        if (v === null || v < 44) problems.push(`${rel}: backBtn.${prop} = ${v} (< 44 or missing)`);
      }
    }
  }
  assert.deepEqual(problems, [], problems.join('\n'));
});

// M7: split steppers must not use whole-control opacity; disabled state
// takes surface3 bg + ink3 glyph (text stays >=4.5:1 on surface3).
test('M7 split: stepper disabled styles use surface3/ink3 with no opacity', () => {
  const starts = [...split.matchAll(/styles\.stepperBtn\b/g)].map((m) => m.index);
  assert.equal(starts.length, 2, `expected 2 stepperBtn usages, found ${starts.length}`);
  for (const [i, start] of starts.entries()) {
    const chunk = split.slice(start, start + 700);
    assert.doesNotMatch(chunk, /opacity:/, `split stepper #${i + 1}: opacity still present`);
    assert.match(chunk, /theme\.surface3/, `split stepper #${i + 1}: no theme.surface3 token`);
    assert.match(chunk, /theme\.ink3/, `split stepper #${i + 1}: no theme.ink3 token`);
  }
});

// M7: import-statement primary buttons (picking / column mapping / commit)
// must not use whole-control opacity 0.5; disabled bg is surface3 and the
// label switches accentInk -> ink (Spec-J precedent, full ink on surface3).
test('M7 import-statement: primary disabled styles use surface3/ink with no opacity', () => {
  const markers = [
    ['picking', 'disabled={picking}'],
    ['column-mapping', 'disabled={!columnValidation?.ok}'],
    ['commit', 'disabled={tickedNewCount === 0 || committing}'],
  ];
  for (const [label, marker] of markers) {
    const chunk = sliceFrom(imp, marker);
    assert.doesNotMatch(chunk, /opacity:/, `import primary (${label}): opacity still present`);
    assert.match(chunk, /theme\.surface3/, `import primary (${label}): no theme.surface3 token`);
    assert.match(chunk, /theme\.ink\b/, `import primary (${label}): no theme.ink disabled text token`);
  }
});

// M7: ledger export button must not use whole-control opacity 0.4; disabled
// bg is surface3, icon mutes to ink3, and a11yState disabled is retained.
test('M7 ledger: export disabled style uses surface3/ink3, no opacity 0.4, retains a11yState', () => {
  const chunk = sliceFrom(ledger, 'accessibilityState={{ disabled: filtered.length === 0 }}');
  assert.doesNotMatch(chunk, /opacity:\s*0\.4\b/, 'ledger export: opacity 0.4 still present');
  assert.doesNotMatch(chunk, /opacity:/, 'ledger export: opacity still present in chunk');
  assert.match(chunk, /theme\.surface3/, 'ledger export: no theme.surface3 token');
  assert.match(chunk, /theme\.ink3/, 'ledger export: no theme.ink3 token');
  assert.match(chunk, /<Export\b/, 'ledger export: Export icon not found in chunk');
});
