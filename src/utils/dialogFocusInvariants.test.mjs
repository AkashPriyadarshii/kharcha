// Dialog focus-in/return-focus + categories eyeBtn invariants (POV3-M2
// static half + wave-3 census leftover + Wave C C4, node-runnable source
// scans). Static-scan limits: these prove the guarded setAccessibilityFocus
// calls and the ref wiring exist in source, not that TalkBack/VoiceOver
// lands focus inside the dialog or back on the trigger on a device —
// device behaviour stays unverified pending the §8 protocol walk.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const dlg = R('../components/Dialog.tsx');
const categories = R('../../app/categories.tsx');
const a11y = R('./a11yInvariants.test.mjs');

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

// Repo pattern (app/profile.tsx:2-4,199-204): AccessibilityInfo +
// findNodeHandle imported from react-native; focus moves via
// AccessibilityInfo.setAccessibilityFocus(tag) on the resolved node.
test('Dialog imports AccessibilityInfo/findNodeHandle from react-native (profile.tsx pattern)', () => {
  assert.match(
    dlg,
    /import \{[^}]*AccessibilityInfo[^}]*findNodeHandle[^}]*\} from 'react-native';/,
    'Dialog does not import AccessibilityInfo/findNodeHandle from react-native',
  );
  assert.match(dlg, /AccessibilityInfo\.setAccessibilityFocus\(tag\)/, 'Dialog never calls AccessibilityInfo.setAccessibilityFocus(tag)');
  assert.match(dlg, /accessibilityViewIsModal/, 'Dialog lost accessibilityViewIsModal');
});

test('Dialog focuses title on open: visible effect targets titleRef via findNodeHandle, deps [visible]', () => {
  assert.match(dlg, /import React, \{ useEffect, useRef \} from 'react';/, 'Dialog does not import useRef from react');
  assert.match(
    dlg,
    /const titleRef = useRef<React\.ElementRef<typeof Text>>\(null\);/,
    'Dialog declares no titleRef (React.ElementRef<typeof Text>)',
  );
  const i = dlg.indexOf('titleRef.current');
  assert.ok(i > 0, 'Dialog effect never reads titleRef.current');
  const chunk = dlg.slice(Math.max(0, i - 300), i + 700);
  assert.match(chunk, /if \(!visible\) return;/, 'focus effect does not guard on visible');
  assert.match(chunk, /const node = titleRef\.current;/, 'focus effect does not resolve titleRef.current');
  assert.match(
    chunk,
    /findNodeHandle\(node as React\.ComponentRef<typeof View>\)/,
    'focus effect does not resolve the node via findNodeHandle (profile.tsx pattern)',
  );
  assert.match(chunk, /AccessibilityInfo\.setAccessibilityFocus\(tag\)/, 'focus effect does not call setAccessibilityFocus');
  assert.match(chunk, /\}, \[visible\]\);/, 'focus effect deps do not include visible');
});

test('Dialog title Text carries ref={titleRef}', () => {
  assert.match(
    dlg,
    /<Text\s+ref=\{titleRef\}\s+accessibilityRole="header"/,
    'Dialog title Text has no ref={titleRef}',
  );
});

// Guard (profile.tsx:199-204): the focus call is try/catch-wrapped and
// null-tag-checked, so a missing/unresolvable node cannot break the dialog.
test('Dialog focus call is guarded (try/catch + tag != null, mirroring profile.tsx)', () => {
  assert.match(
    dlg,
    /try \{\s+const tag = findNodeHandle\(node as React\.ComponentRef<typeof View>\);\s+if \(tag != null\) AccessibilityInfo\.setAccessibilityFocus\(tag\);\s+\} catch \{/,
    'Dialog focus call is not wrapped in the profile.tsx try/catch + tag guard',
  );
});

// Wave-3 census leftover: categories eyeBtn was 38x38; style block parsed
// dynamically (touchTargetInvariants pattern) so literals cannot drift.
test('categories eyeBtn declares width/height >= 44', () => {
  for (const prop of ['width', 'height']) {
    const v = styleNum(categories, 'eyeBtn', prop);
    assert.ok(v !== null && v >= 44, `categories.tsx eyeBtn.${prop} = ${v} (< 44 or missing)`);
  }
});

// Wave C C4: return-focus implemented statically (close-edge + unmount
// cleanup restore to the captured trigger ref). Device TalkBack landing
// is still unverified — the §8 protocol walk owns that verdict; this
// un-skips P2-1's static half only.
test('Dialog return-focus: restoreFocusTo prop + useRestoreFocusOnClose hook', () => {
  assert.match(dlg, /restoreFocusTo\?:\s*\{ current: unknown \}/, 'Dialog restoreFocusTo prop missing');
  assert.match(dlg, /export function useRestoreFocusOnClose\(/, 'useRestoreFocusOnClose hook missing');
  assert.match(dlg, /useRestoreFocusOnClose\(visible, restoreFocusTo\)/, 'Dialog does not call the hook');
  // Capture on open, restore on close edge and on unmount cleanup.
  assert.match(dlg, /capturedRef\.current = restoreFocusTo\?\.current/, 'hook never captures the trigger ref on open');
  assert.match(dlg, /if \(wasActiveRef\.current\)/, 'hook has no was-active guard for restore');
});

test('major sheets accept restoreFocusTo (Teach/AddExpense/TxEdit)', () => {
  for (const [name, rel] of [
    ['TeachMessageSheet', '../components/TeachMessageSheet.tsx'],
    ['AddExpenseModal', '../components/AddExpenseModal.tsx'],
    ['TransactionEditModal', '../components/TransactionEditModal.tsx'],
  ]) {
    const src = R(rel);
    assert.match(src, /restoreFocusTo\?:/, `${name} has no restoreFocusTo prop`);
    assert.match(src, /useRestoreFocusOnClose\(/, `${name} does not call useRestoreFocusOnClose`);
  }
});

test('a11yInvariants P2-1 is un-skipped (static half) with device caveat', () => {
  assert.match(
    a11y,
    /test\('P2-1: dialog focus in\/out management \(static half\)'/,
    'a11yInvariants P2-1 gating spec missing',
  );
  assert.doesNotMatch(a11y, /test\.skip\('P2-1:/, 'a11yInvariants P2-1 still skipped');
  assert.match(a11y, /remains unverified/, 'P2-1 device-unverified caveat missing');
});
