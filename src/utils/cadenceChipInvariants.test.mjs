// Cadence chip invariants: the Weekly/Monthly/Yearly pills must never break a
// label mid-word ("Month/ly") at narrow widths. Static source scan — it proves
// the single-line prop and the layout arithmetic exist, not how Android lays
// the row out on a specific device (device check is the visual gate).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');

const FILES = [
  ['BillEditSheet.tsx', R('../components/BillEditSheet.tsx'), 'CADENCES'],
  ['AddExpenseModal.tsx', R('../components/AddExpenseModal.tsx'), 'SUBSCRIPTION_CADENCES'],
];

function styleBlock(src, name) {
  const m = src.match(new RegExp(`\\b${name}:\\s*\\{([^}]*)\\}`));
  return m ? m[1] : null;
}

const SPACE_VALUES = (() => {
  const block = R('../theme/tokens.ts').match(/export const Space = \{([^}]*)\}/)[1];
  return Object.fromEntries([...block.matchAll(/(\d+):\s*(\d+(?:\.\d+)?)/g)].map((m) => [m[1], Number(m[2])]));
})();

function styleNum(src, style, prop) {
  const block = styleBlock(src, style);
  if (!block) return null;
  const m = block.match(new RegExp(`\\b${prop}:\\s*(-?\\d+(?:\\.\\d+)?)`));
  if (m) return Number(m[1]);
  const tok = block.match(new RegExp(`\\b${prop}:\\s*Space\\[(\\d+)\\]`));
  return tok ? (SPACE_VALUES[tok[1]] ?? null) : null;
}

// Narrowest supported phone: 320dp. Sheet inset is Space[5] (20dp) per side,
// asserted below so the arithmetic cannot drift silently.
const SCREEN = 320;
const SHEET_INSET = 20;
const MIN_PILL = 84;
const MIN_TEXT_ROOM = 56;

// The label chunk for a cadence map: from the map call to its closing pill.
function cadenceChunk(src, mapName) {
  const start = src.indexOf(`${mapName}.map((option)`);
  assert.ok(start > 0, `${mapName}.map((option)` + ' not found');
  const end = src.indexOf('</PressableScale>', start);
  assert.ok(end > start, `${mapName}: no closing PressableScale after the map`);
  return src.slice(start, end);
}

for (const [name, src, mapName] of FILES) {
  test(`${name}: cadence labels are single-line`, () => {
    const chunk = cadenceChunk(src, mapName);
    assert.match(
      chunk,
      /<Text\b[^>]*numberOfLines=\{1\}/,
      `${name}: cadence chip label would wrap mid-word without numberOfLines={1}`,
    );
  });

  test(`${name}: cadence chips share the row equally (flexBasis 0 + flexGrow 1)`, () => {
    const chunk = cadenceChunk(src, mapName);
    assert.match(
      chunk,
      /containerStyle=\{styles\.cadenceChipWrap\}/,
      `${name}: cadence pill does not use the cadenceChipWrap container style`,
    );
    const grow = styleNum(src, 'cadenceChipWrap', 'flexGrow');
    const basis = styleNum(src, 'cadenceChipWrap', 'flexBasis');
    assert.equal(grow, 1, `${name}: cadenceChipWrap.flexGrow = ${grow} (expected 1)`);
    assert.equal(basis, 0, `${name}: cadenceChipWrap.flexBasis = ${basis} (expected 0)`);
  });

  test(`${name}: three pills fit 320dp with room for "Monthly"`, () => {
    assert.match(src, /\bsheet:\s*\{[^}]*paddingHorizontal:\s*Space\[5\]/, `${name}: sheet inset is not Space[5]`);
    const gap = styleNum(src, 'chips', 'gap');
    assert.equal(gap, 8, `${name}: chips.gap = ${gap} (expected 8)`);

    const perPill = Math.floor((SCREEN - 2 * SHEET_INSET - 2 * gap) / 3);
    assert.ok(perPill >= MIN_PILL, `${name}: pill floor ${perPill}dp < ${MIN_PILL}dp`);

    const pad = styleNum(src, 'chip', 'paddingHorizontal');
    assert.ok(pad !== null, `${name}: chip.paddingHorizontal missing`);
    const textRoom = perPill - 2 * pad;
    assert.ok(
      textRoom >= MIN_TEXT_ROOM,
      `${name}: text room ${textRoom}dp < ${MIN_TEXT_ROOM}dp for a 12pt "Monthly" label`,
    );
  });
}
