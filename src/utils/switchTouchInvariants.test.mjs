// Machine-checkable touch-dispatch invariants for display-only Switches
// (node-runnable source scans).
//
// Bug (device, 2026-12-14): tapping a SettingsRow toggle's Switch knob did
// nothing; only taps on the row text worked. Suspected mechanism: the
// Android CompoundButton Switch consumes the touch despite
// pointerEvents="none" on the Switch itself, the controlled `value` snaps
// back, and the owning row Pressable never fires. Fix: wrap the Switch in a
// plain pointerEvents="none" View so touch dispatch skips the Switch
// subtree and the row Pressable is the single touch handler. Display-only
// Switches therefore carry NO onValueChange (single-handler invariant).
//
// Static-scan limits: these prove the wrapper/props exist in source, not
// that Android touch dispatch skips the subtree on a given device/OS — the
// device retest (tap the switch knob) is the runtime gate.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const settingsRow = R('../components/SettingsRow.tsx');
const rules = R('../../app/rules.tsx');
const ruleEdit = R('../../app/rule-edit.tsx');
const budgetEditSheet = R('../components/BudgetEditSheet.tsx');

// Opening <Switch ... /> tag (self-closing at every site).
function switchTag(src, name) {
  const start = src.indexOf('<Switch');
  assert.ok(start >= 0, `${name}: <Switch> not found`);
  const end = src.indexOf('/>', start);
  assert.ok(end > start, `${name}: <Switch> closing '/>' not found`);
  return src.slice(start, end);
}

const WRAPPED = /<View\s+pointerEvents="none"\s*>\s*<Switch\b/;

test('SettingsRow toggle Switch is wrapped in a pointerEvents-none View', () => {
  assert.match(
    settingsRow,
    WRAPPED,
    'SettingsRow Switch must sit inside <View pointerEvents="none"> so Android touch dispatch skips it and the row Pressable fires',
  );
});

test('SettingsRow Switch is display-only: no onValueChange, a11y kept', () => {
  const tag = switchTag(settingsRow, 'SettingsRow');
  assert.doesNotMatch(
    tag,
    /\bonValueChange\b/,
    'SettingsRow Switch must have no onValueChange (row Pressable is the single handler)',
  );
  assert.match(tag, /\bpointerEvents="none"/, 'SettingsRow Switch keeps pointerEvents="none"');
  assert.match(
    tag,
    /\bimportantForAccessibility="no-hide-descendants"/,
    'SettingsRow Switch keeps importantForAccessibility="no-hide-descendants"',
  );
  assert.match(tag, /\bvalue=\{checked\}/, 'SettingsRow Switch stays controlled by checked');
});

test('SettingsRow row keeps switch role + checked/disabled/busy state', () => {
  assert.match(
    settingsRow,
    /\baccessibilityRole=\{toggle \? 'switch' : 'button'\}/,
    'toggle rows keep accessibilityRole "switch"',
  );
  assert.match(
    settingsRow,
    /\{ checked, disabled: switchDisabled, busy: switchBusy \}/,
    'toggle rows keep checked/disabled/busy accessibilityState',
  );
});

test('rules.tsx display-only Switch: wrapped, single Pressable handler', () => {
  assert.match(rules, WRAPPED, 'rules Switch must be wrapped in <View pointerEvents="none">');
  const tag = switchTag(rules, 'rules');
  assert.doesNotMatch(
    tag,
    /\bonValueChange\b/,
    'rules Switch must have no onValueChange (its PressableScale is the single handler)',
  );
  assert.match(
    rules,
    /\bonPress=\{\(\) => handleToggle\(rule, !rule\.enabled\)\}/,
    'rules inner PressableScale still toggles on press',
  );
});

test('rule-edit.tsx display-only Switch: wrapped, single Pressable handler', () => {
  assert.match(ruleEdit, WRAPPED, 'rule-edit Switch must be wrapped in <View pointerEvents="none">');
  const tag = switchTag(ruleEdit, 'rule-edit');
  assert.doesNotMatch(
    tag,
    /\bonValueChange\b/,
    'rule-edit Switch must have no onValueChange (its PressableScale is the single handler)',
  );
  assert.match(
    ruleEdit,
    /\bonPress=\{\(\) => handleEnabledChange\(!switchValue\)\}/,
    'rule-edit PressableScale still toggles on press',
  );
});

test('BudgetEditSheet Switch stays standalone (owns its own onValueChange)', () => {
  const tag = switchTag(budgetEditSheet, 'BudgetEditSheet');
  assert.match(
    tag,
    /\bonValueChange=\{setRollover\}/,
    'BudgetEditSheet Switch keeps onValueChange (no wrapping Pressable owns the tap)',
  );
  assert.doesNotMatch(
    tag,
    /\bpointerEvents="none"/,
    'BudgetEditSheet Switch must stay touchable (no pointerEvents="none")',
  );
  assert.doesNotMatch(
    budgetEditSheet,
    WRAPPED,
    'BudgetEditSheet Switch must not be wrapped in a pointerEvents-none View',
  );
});
