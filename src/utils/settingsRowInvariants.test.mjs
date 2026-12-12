// Machine-checkable layout invariants for SettingsRow (node-runnable source
// scans). Guards the "Export / backup" overlap: a long trailing value must
// yield space to the title column instead of painting over it on narrow
// widths / large font scale.
//
// Static-scan limits: these prove the props/styles exist in source, not that
// the rendered row wraps exactly so on device.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const sr = readFileSync(new URL('../components/SettingsRow.tsx', import.meta.url), 'utf8');
const pss = readFileSync(
  new URL('../components/ProfileSettingsSections.tsx', import.meta.url),
  'utf8',
);

// Export-sheet rows in PSS are custom (not SettingsRow): slice one
// PressableScale row by an anchor literal inside it.
function pssRowChunk(anchor) {
  const i = pss.indexOf(anchor);
  assert.ok(i > 0, `PSS export-sheet anchor not found: ${anchor}`);
  const start = pss.lastIndexOf('<PressableScale', i);
  const end = pss.indexOf('</PressableScale>', i);
  assert.ok(start > 0 && end > i, `PSS export-sheet row bounds not found: ${anchor}`);
  return pss.slice(start, end);
}
const pssRows = {
  exportTransactions: pssRowChunk('Export transactions, ${transactionCount}'),
  backupJson: pssRowChunk('Backup JSON, ${transactionCount}'),
  encrypted: pssRowChunk('accessibilityLabel="Export encrypted backup"'),
};

// Value Text JSX block: from the `value !== undefined` guard to its closing tag.
const valueBlockStart = sr.indexOf('{value !== undefined ? (');
const valueBlockEnd = valueBlockStart >= 0 ? sr.indexOf('</Text>', valueBlockStart) : -1;
assert.ok(
  valueBlockStart >= 0 && valueBlockEnd > valueBlockStart,
  'SettingsRow value Text block not found',
);
const valueBlock = sr.slice(valueBlockStart, valueBlockEnd);
const valueTag = valueBlock.match(/<Text\b[^>]*>/)?.[0] ?? '';

function styleBlock(src, name) {
  const m = src.match(new RegExp(`\\b${name}:\\s*\\{([^}]*)\\}`));
  return m ? m[1] : null;
}

// Value truncation: a single-line value with a tail ellipsis cannot grow past
// its column and push the title.
test('SettingsRow value Text truncates to one line with a tail ellipsis', () => {
  assert.ok(valueTag, 'value <Text> opening tag not found');
  assert.match(valueTag, /\bnumberOfLines=\{1\}/, 'value Text has no numberOfLines={1}');
  assert.match(valueTag, /\bellipsizeMode="tail"/, 'value Text has no ellipsizeMode="tail"');
});

// The right column itself must be able to give space back to the title. A
// shrinkable value Text alone is not enough: the column keeps its intrinsic
// width and still overflows, so assert the column's own flexShrink > 0.
test('SettingsRow right column can shrink (no overlap)', () => {
  const block = styleBlock(sr, 'right');
  assert.ok(block, 'right style block not found');
  const rightShrink = Number(/\bflexShrink:\s*(\d+(?:\.\d+)?)/.exec(block)?.[1]);
  assert.ok(
    Number.isFinite(rightShrink) && rightShrink > 0,
    `right column cannot shrink (flexShrink: ${rightShrink}); title and value overlap`,
  );
});

// The chevron is a fixed glyph: shrinking the right column must not squeeze it.
test('SettingsRow chevron keeps its size when the right column shrinks', () => {
  const block = styleBlock(sr, 'chevronWrap');
  assert.ok(block, 'chevron wrapper style not found');
  assert.match(block, /\bflexShrink:\s*0\b/, 'chevron wrapper can shrink (flexShrink is not 0)');
});

// --- PSS export sheet ("Export / backup" dialog) ---------------------------
// Custom rows: same overlap on narrow widths / large font scale
// ("Export transactions15 transactions"), fixed at the row level.

test('PSS export-sheet rows: titles and values truncate to one line', () => {
  const problems = [];
  for (const [name, chunk] of Object.entries(pssRows)) {
    const tags = [...chunk.matchAll(/<Text\b[^>]*>/g)].map((m) => m[0]);
    const titleTag = tags.find((t) => /Type\.rowTitle/.test(t));
    if (!titleTag) {
      problems.push(`${name}: title Text not found`);
    } else {
      if (!/\bnumberOfLines=\{1\}/.test(titleTag)) problems.push(`${name}: title has no numberOfLines={1}`);
      if (!/\bellipsizeMode="tail"/.test(titleTag)) problems.push(`${name}: title has no ellipsizeMode="tail"`);
    }
    if (name === 'encrypted') continue;
    const valueTag = tags.find((t) => /Type\.value/.test(t));
    if (!valueTag) {
      problems.push(`${name}: value Text not found`);
    } else {
      if (!/\bnumberOfLines=\{1\}/.test(valueTag)) problems.push(`${name}: value has no numberOfLines={1}`);
      if (!/\bellipsizeMode="tail"/.test(valueTag)) problems.push(`${name}: value has no ellipsizeMode="tail"`);
      if (!/\bflexShrink:\s*[1-9]/.test(valueTag) && !/maxWidth/.test(valueTag)) {
        problems.push(`${name}: value cannot shrink (no flexShrink/maxWidth)`);
      }
    }
  }
  assert.deepEqual(problems, [], problems.join('\n'));
});

test('PSS export-sheet row styles: left column shrinks, right gives space, chevron fixed', () => {
  const left = styleBlock(pss, 'rowLeft');
  assert.ok(left, 'rowLeft style block not found');
  assert.match(left, /\bflexShrink:\s*[1-9]/, 'rowLeft cannot shrink (flexShrink not > 0)');
  assert.match(left, /\bminWidth:\s*0\b/, 'rowLeft has no minWidth: 0');

  const row = styleBlock(pss, 'row');
  assert.ok(row, 'row style block not found');
  assert.match(row, /\bgap:\s*Space\[2\]/, 'row has no Space[2] gap between left and right');
  assert.match(row, /\bminHeight:\s*(4[4-9]|[5-9]\d)\b/, 'row tap target dropped below 44dp');

  const chevron = styleBlock(pss, 'rowChevron');
  assert.ok(chevron, 'rowChevron style block not found');
  assert.match(chevron, /\bflexShrink:\s*0\b/, 'rowChevron can shrink (flexShrink is not 0)');
  for (const name of ['exportTransactions', 'backupJson']) {
    assert.match(pssRows[name], /styles\.rowChevron/, `${name}: chevron is not the fixed-size wrapper`);
  }
});
