// Machine-checkable layout invariants for ExportDialog's action row, node-runnable
// source scans. PressableScale puts `containerStyle` on the outer Pressable and
// `style` on the inner Animated.View, so a flex child passed via `style` sits in
// an auto-sized wrapper and its label collapses (blank pill on device).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const dlg = R('../components/ExportDialog.tsx');

// Scope to the actions row only: it holds no nested <View>, so the first
// closing tag after the opening line ends the block.
function actionsBlock(src) {
  const start = src.indexOf('<View style={styles.actions}>');
  assert.ok(start > 0, 'styles.actions row not found');
  const end = src.indexOf('</View>', start);
  assert.ok(end > start, 'actions row closing tag not found');
  return src.slice(start, end);
}

function actionChunks(src) {
  const block = actionsBlock(src);
  const starts = [...block.matchAll(/<PressableScale\b/g)].map((m) => m.index);
  assert.equal(starts.length, 2, `expected 2 action buttons, found ${starts.length}`);
  return starts.map((start, i) => block.slice(start, starts[i + 1] ?? block.length));
}

const styleBlock = (src, name) => {
  const m = src.match(new RegExp(`\\b${name}:\\s*\\{([^}]*)\\}`));
  return m ? m[1] : null;
};

const NAMES = ['Cancel', 'Export'];

// The flex slot must reach the outer Pressable, so it travels through
// containerStyle — never `style` (which lands on the inner Animated.View).
test('ExportDialog: action buttons pass their flex slot through containerStyle', () => {
  const problems = [];
  actionChunks(dlg).forEach((chunk, i) => {
    if (!/containerStyle=\{styles\.actionSlot\}/.test(chunk)) {
      problems.push(`${NAMES[i]}: no containerStyle={styles.actionSlot}`);
    }
  });
  const slot = styleBlock(dlg, 'actionSlot');
  if (!slot) {
    problems.push('actionSlot style block missing');
  } else if (!/\bflex:\s*1\b/.test(slot)) {
    problems.push('actionSlot does not declare flex: 1');
  }
  assert.deepEqual(problems, [], problems.join('\n'));
});

// A collapsed pill and a wrapped label both read as broken; pin the label to
// one line in both buttons.
test('ExportDialog: action labels are single-line', () => {
  const problems = [];
  actionChunks(dlg).forEach((chunk, i) => {
    if (!/<Text\b[^>]*numberOfLines=\{1\}/.test(chunk)) {
      problems.push(`${NAMES[i]}: label Text has no numberOfLines={1}`);
    }
  });
  assert.deepEqual(problems, [], problems.join('\n'));
});

// Style-level touch floor on the button surface, centered content so the label
// sits inside the pill rather than pinned to one edge.
test('ExportDialog: actionBtn declares a 44dp minimum height and centered label', () => {
  const block = styleBlock(dlg, 'actionBtn');
  assert.ok(block, 'actionBtn style block not found');
  const height = block.match(/\bminHeight:\s*(\d+(?:\.\d+)?)/);
  assert.ok(height, 'actionBtn declares no minHeight');
  assert.ok(Number(height[1]) >= 44, `actionBtn.minHeight = ${height[1]} (< 44)`);
  assert.match(block, /\balignItems:\s*'center'/, 'actionBtn does not center its label');
  assert.match(block, /\bjustifyContent:\s*'center'/, 'actionBtn does not center its label');
});

test('ExportDialog: action row still holds exactly two buttons', () => {
  const starts = [...actionsBlock(dlg).matchAll(/<PressableScale\b/g)];
  assert.equal(starts.length, 2, 'expected exactly two action buttons');
});
