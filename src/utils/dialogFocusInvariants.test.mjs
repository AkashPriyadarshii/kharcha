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

// Wave C2 C4-call-sites: the bounded trigger-ref wiring. Static half only
// — proves each named Dialog/opener passes a captured trigger ref; device
// TalkBack landing remains unverified (P2-1 caveat above stays).
const pss = R('../components/ProfileSettingsSections.tsx');
const ebs = R('../components/EncryptedBackupSheet.tsx');
const exportDialog = R('../components/ExportDialog.tsx');
const unrecognized = R('../../app/unrecognized.tsx');
const pulse = R('../../app/(tabs)/index.tsx');
const ledger = R('../../app/(tabs)/ledger.tsx');
const shareRoute = R('../../app/share-intake.tsx');

function tagChunk(src, marker, span = 500) {
  const i = src.indexOf(marker);
  assert.ok(i >= 0, `marker ${marker} missing`);
  return src.slice(i, i + span);
}

test('C4-call-sites: every direct PSS Dialog passes restoreFocusTo', () => {
  const tags = [...pss.matchAll(/<Dialog\s/g)].map((m) => m.index);
  assert.ok(tags.length >= 8, `expected >=8 PSS Dialog usages, found ${tags.length}`);
  for (const i of tags) {
    assert.match(pss.slice(i, i + 500), /restoreFocusTo=\{/, 'a PSS Dialog usage passes no restoreFocusTo');
  }
});

test('C4-call-sites: PSS captures trigger refs via callback refs on the opening rows', () => {
  for (const name of [
    'smsDisclosureTriggerRef',
    'exportSheetTriggerRef',
    'restoreSheetTriggerRef',
    'privacyTriggerRef',
    'aboutTriggerRef',
    'wipeTriggerRef',
    'confirmRestoreTriggerRef',
  ]) {
    assert.match(pss, new RegExp(`const ${name} = useRef`), `${name} is not a useRef in PSS`);
    assert.match(pss, new RegExp(`${name}\\.current = node`), `${name} is never assigned from a callback ref`);
  }
  assert.match(tagChunk(pss, '<ExportDialog'), /restoreFocusTo=\{exportSheetTriggerRef\}/, 'ExportDialog usage not wired to the export row ref');
  assert.match(tagChunk(pss, '<EncryptedBackupSheet'), /restoreFocusTo=\{encryptedMode === 'export'/, 'EncryptedBackupSheet usage not wired by mode');
});

test('C4-call-sites: EncryptedBackupSheet forwards restoreFocusTo and captures its Decrypt trigger', () => {
  assert.match(ebs, /restoreFocusTo\?:/, 'EncryptedBackupSheet has no restoreFocusTo prop');
  assert.match(ebs, /restoreFocusTo=\{restoreFocusTo\}/, 'EncryptedBackupSheet main Dialog does not forward restoreFocusTo');
  assert.match(ebs, /decryptTriggerRef\.current = node/, 'Decrypt trigger ref never captured');
  assert.match(ebs, /restoreFocusTo=\{decryptTriggerRef\}/, 'pending-restore dialog not wired to the Decrypt trigger');
});

test('C4-call-sites: ExportDialog forwards restoreFocusTo to its Dialog', () => {
  assert.match(exportDialog, /restoreFocusTo\?:/, 'ExportDialog has no restoreFocusTo prop');
  assert.match(exportDialog, /restoreFocusTo=\{restoreFocusTo\}/, 'ExportDialog Dialog does not forward restoreFocusTo');
});

test('C4-call-sites: Teach/Add/TxEdit openers pass captured trigger refs', () => {
  assert.match(unrecognized, /teachTriggerRef\.current =/, 'unrecognized never captures the Teach trigger');
  assert.match(unrecognized, /restoreFocusTo=\{teachTriggerRef\}/, 'TeachMessageSheet opener not wired');
  assert.match(pulse, /fabTriggerRef\.current =/, 'Pulse FAB trigger ref never captured');
  assert.match(pulse, /restoreFocusTo=\{fabTriggerRef\}/, 'Pulse AddExpenseModal opener not wired');
  assert.match(pulse, /restoreFocusTo=\{editTriggerRef\}/, 'Pulse TransactionEditModal opener not wired');
  assert.match(ledger, /restoreFocusTo=\{editTriggerRef\}/, 'Ledger TransactionEditModal opener not wired');
  assert.match(shareRoute, /reviewTriggerRef\.current =/, 'share-intake Review trigger ref never captured');
  assert.match(shareRoute, /restoreFocusTo=\{reviewTriggerRef\}/, 'share-intake AddExpenseModal opener not wired');
});

test('C4-call-sites: TransactionRow forwards its ref to the row PressableScale', () => {
  const row = R('../components/TransactionRow.tsx');
  assert.match(row, /forwardRef/, 'TransactionRow does not forward refs');
  assert.match(row, /ref=\{ref\}/, 'TransactionRow root PressableScale carries no ref={ref}');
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
