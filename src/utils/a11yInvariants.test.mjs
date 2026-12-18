// Machine-checkable accessibility invariants (memo 06 §7 subset, node-runnable
// source scans). Gating specs fail the suite; deferred specs are test.skip
// with the reason (memo §9 defer list / §7 gating column) — never a red suite
// for a decision that has not been taken.
//
// Static-scan limits: these prove the props/literals exist in source, not
// that TalkBack/VoiceOver lands focus or announces exactly as hoped on a
// device (memo §8 protocol is the device gate).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const profile = R('../../app/profile.tsx');
const pss = R('../components/ProfileSettingsSections.tsx');
const pabout = R('../components/ProfileAboutSection.tsx');
const ap = R('../components/AppearancePicker.tsx');
const sr = R('../components/SettingsRow.tsx');
const ebs = R('../components/EncryptedBackupSheet.tsx');
const ss = R('../components/SettingsSection.tsx');
const dlg = R('../components/Dialog.tsx');
const splitScreen = R('../../app/(tabs)/split.tsx');
const importStatement = R('../../app/import-statement.tsx');
const ledgerScreen = R('../../app/(tabs)/ledger.tsx');
const reg = R('./settingsSearch.ts');
const scoped = { profile, pss, pabout, ap, sr, ebs, ss, dlg };

const count = (s, re) => (s.match(re) || []).length;

// Spec B (gating): no font-scaling opt-out anywhere in scope.
test('B: no allowFontScaling/maxFontSizeMultiplier opt-out in scoped files', () => {
  for (const [name, src] of Object.entries(scoped)) {
    assert.equal(
      count(src, /allowFontScaling|maxFontSizeMultiplier/g),
      0,
      `${name}: scaling opt-out present (memo spec B)`,
    );
  }
});

// Spec C (gating after fix): no explicit lineHeight literals in PSS styles —
// RN scales fontSize but not lineHeight, so a pinned lineHeight clips glyphs
// at 200% font scale (memo P1-2, 5 sites at audit HEAD). EBS (same sheet
// family) joined the gate in the v1.0.8 pass (any placement, not just
// line-anchored); the de-pinned wrapping-text styles elsewhere are guarded
// by fontScaleLineHeightInvariants (allowlist scope, not repo-wide).
test('C: ProfileSettingsSections declares no explicit lineHeight', () => {
  assert.equal(count(pss, /lineHeight\s*:/g), 0, 'PSS still pins lineHeight (memo P1-2)');
  assert.equal(count(ebs, /lineHeight\s*:/g), 0, 'EBS still pins lineHeight (font-scale gate)');
});

// Spec D (gating): every TextInput chunk carries an accessibilityLabel.
test('D: every TextInput in profile/PSS/EBS is labelled', () => {
  const problems = [];
  for (const [name, src] of [
    ['app/profile.tsx', profile],
    ['ProfileSettingsSections.tsx', pss],
    ['EncryptedBackupSheet.tsx', ebs],
  ]) {
    const starts = [...src.matchAll(/<TextInput\b/g)].map((m) => m.index);
    assert.ok(starts.length > 0, `${name}: expected TextInputs to scan`);
    starts.forEach((start, i) => {
      const end = starts[i + 1] ?? Math.min(src.length, start + 3000);
      const chunk = src.slice(start, Math.min(end, start + 1500));
      if (!/accessibilityLabel\s*=/.test(chunk)) {
        problems.push(`${name}: TextInput #${i + 1} has no accessibilityLabel within 1500 chars`);
      }
    });
  }
  assert.deepEqual(problems, [], problems.join('\n'));
});

// Spec E (gating after fix): every distinct same-screen rowId from the search
// registry has a host-ref registration literal in profile/PSS/AP sources, so
// setAccessibilityFocus can land on the row after a search landing
// (memo P1-3: 13/19 missing at audit HEAD). Mapped rows (the alert switches)
// register via registerRowRef(row.rowId, ...) with the id declared as a
// `rowId: '<id>'` literal in the same sources — the settingsCoverage pattern.
test('E: search-landing host refs registered for all 19 rowIds', () => {
  const rowIds = [...new Set([...reg.matchAll(/rowId:\s*'([\w-]+)'/g)].map((m) => m[1]))].sort();
  assert.equal(rowIds.length, 19, `expected 19 distinct rowIds, got ${rowIds.length}: ${rowIds.join(',')}`);
  const hostSources = `${profile}\n${pss}\n${ap}`;
  const dynamicRef = /\bregisterRowRef\(\s*[A-Za-z_$][\w$]*\.rowId\b/.test(hostSources);
  const problems = [];
  for (const id of rowIds) {
    const literal = new RegExp(`(registerRowRef|onRegisterRowRef)[^\\n]{0,40}['"]${id}['"]`).test(hostSources);
    const mapped = dynamicRef && hostSources.includes(`rowId: '${id}'`);
    if (!literal && !mapped) problems.push(id);
  }
  assert.deepEqual(problems, [], `rowIds with no registered host ref: ${problems.join(', ')}`);
});

// Spec F (gating after fix): the three silent statuses announce politely
// (memo P1-4).
test('F1: CSV preview count Text is a polite live region', () => {
  const i = pss.indexOf('valid row');
  assert.ok(i > 0, 'CSV preview valid-row text not found');
  const windowText = pss.slice(Math.max(0, i - 400), i + 200);
  assert.match(windowText, /accessibilityLiveRegion="polite"/, 'preview count chunk has no polite live region');
});

test('F2: CSV fix-save sets status before the pre-import branch (announces in both branches)', () => {
  const start = pss.indexOf('const handleSaveCsvRowFix');
  assert.ok(start > 0, 'handleSaveCsvRowFix not found');
  const body = pss.slice(start, pss.indexOf('setCsvFixLine(null)', start));
  const statusAt = body.indexOf('setCsvStatus(');
  const branchAt = body.indexOf('if (isPreImport)');
  assert.ok(statusAt >= 0, 'handleSaveCsvRowFix never sets csvStatus');
  assert.ok(
    branchAt < 0 || statusAt < branchAt,
    'setCsvStatus only runs in the post-import branch; pre-import fix-save stays silent',
  );
});

test('F3: Copy diagnostics has visible Copied feedback in a polite live region', () => {
  assert.match(pabout, /accessibilityLiveRegion="polite"/, 'ProfileAboutSection has no polite live region');
  assert.match(pabout, /Copied/, 'ProfileAboutSection renders no Copied confirmation');
});

// Live-region census (memo §1.5/§7F): polish count may grow, never shrink
// below the post-fix floor. Pre-fix scoped polite literals: 10
// (profile 1 + PSS 7 + EBS 2); the fix adds CSV-preview + diagnostics = 12.
test('F4: polite live-region literals in scoped files >= 12', () => {
  let total = 0;
  for (const src of [profile, pss, pabout, ap, sr, ebs, ss, dlg]) {
    total += count(src, /accessibilityLiveRegion="polite"/g);
  }
  assert.ok(total >= 12, `expected >=12 polite live regions in scope, found ${total}`);
});

// Spec G (gating after fix): style-level touch floor. Extracts `name: { ... }`
// blocks and reads numeric minHeight/minWidth/width/height (memo §2.1, P2-2,
// P3-4). optionSolid already declares minHeight 48 (follow-up) — asserted so
// it cannot regress silently.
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

test('G: known controls declare >=44 visual targets (not hitSlop-only)', () => {
  const cases = [
    // [file, source, style, prop]
    ['SettingsRow.tsx', sr, 'row', 'minHeight'],
    ['AppearancePicker.tsx', ap, 'option', 'minHeight'],
    ['AppearancePicker.tsx', ap, 'optionSolid', 'minHeight'],
    ['ProfileSettingsSections.tsx', pss, 'wipeActionBtn', 'minHeight'],
    ['ProfileSettingsSections.tsx', pss, 'csvFixBtn', 'minHeight'],
    ['ProfileSettingsSections.tsx', pss, 'csvFixBtn', 'minWidth'],
    ['ProfileSettingsSections.tsx', pss, 'csvChooseFileBtn', 'minHeight'],
    ['ProfileSettingsSections.tsx', pss, 'restoreBtn', 'minHeight'],
    ['ProfileSettingsSections.tsx', pss, 'csvCopyReportBtn', 'minHeight'],
    ['EncryptedBackupSheet.tsx', ebs, 'actionBtn', 'minHeight'],
    ['EncryptedBackupSheet.tsx', ebs, 'input', 'minHeight'],
    ['EncryptedBackupSheet.tsx', ebs, 'closeBtn', 'width'],
    ['EncryptedBackupSheet.tsx', ebs, 'closeBtn', 'height'],
    ['app/profile.tsx', profile, 'nameEditBtn', 'minHeight'],
    ['app/profile.tsx', profile, 'backBtn', 'width'],
    ['app/profile.tsx', profile, 'backBtn', 'height'],
    ['app/profile.tsx', profile, 'searchClearBtn', 'width'],
    ['app/profile.tsx', profile, 'searchClearBtn', 'height'],
  ];
  const problems = [];
  for (const [file, src, style, prop] of cases) {
    const v = styleNum(src, style, prop);
    if (v === null || v < 44) problems.push(`${file}: ${style}.${prop} = ${v} (< 44 or missing)`);
  }
  assert.deepEqual(problems, [], problems.join('\n'));
});

// Spec I (gating, EBS half): encrypted-sheet title is a header like every
// Dialog title (memo P2-5). The About-dialog title half needs a visible
// string change (content wave owns copy) — skipped below.
test('I: EncryptedBackupSheet title Text carries header role', () => {
  assert.match(
    ebs,
    /accessibilityRole="header"[\s\S]{0,300}Export encrypted backup/,
    'EBS title Text near "Export encrypted backup" has no header role',
  );
});

// Spec K (gating after fix): labels carry the visible helper/value (memo
// P2-6). Alert switches interpolate row.helper; export row interpolates the
// row count; scan row interpolates the scan result.
test('K: label-truth — alert helper, export count and scan result reach the a11y labels', () => {
  const problems = [];
  if (!/accessibilityLabel=\{`[^`]*row\.title[^`]*row\.helper/.test(profile)) {
    problems.push('profile alert switches: label does not interpolate row.helper');
  }
  if (!/accessibilityLabel=\{`Export \/ backup, \$\{transactionCount\}/.test(pss)) {
    problems.push('PSS export row: label does not interpolate transactionCount');
  }
  const scanLabel = pss.match(/accessibilityLabel=\{[^}]*Scan SMS inbox[^}]*\}/);
  if (!scanLabel || !scanLabel[0].includes('scanResult')) {
    problems.push('PSS scan row: label does not interpolate scanResult');
  }
  assert.deepEqual(problems, [], problems.join('\n'));
});

// P3-2 (gating after fix): switch a11y labels equal the visible titles — no
// "Toggle …" verb prefix (the switch role already announces the action).
test('K2: toggle rows use visible-title labels (no Toggle prefix)', () => {
  const problems = [];
  for (const title of ['Stealth Mode', 'Haptic Feedback', 'Biometric App Lock']) {
    if (!pss.includes(`accessibilityLabel="${title}"`)) {
      problems.push(`PSS: no accessibilityLabel="${title}" (visible-title form)`);
    }
  }
  if (/accessibilityLabel="Toggle (stealth|haptic|biometric)/i.test(pss)) {
    problems.push('PSS: a Toggle-prefixed switch label remains');
  }
  assert.deepEqual(problems, [], problems.join('\n'));
});

// Item: Edit name announces the current value, like Monthly Budget does
// (label interpolates profileName, falling back to the visible placeholder).
test('Edit name label includes the current profile name', () => {
  assert.match(
    profile,
    /accessibilityLabel=\{`Edit name,[^`]*profileName/,
    'Edit name accessibilityLabel does not interpolate profileName',
  );
});

// Item: app-lock-timeout radio group announces group label + per-option
// radio semantics. The shared OptionRadioGroup supplies role/state/label;
// assert the lock-timeout call site passes its label and the header Text
// exists (the search-landing target registered in spec E).
test('Lock-timeout radios: group label + header present at the call site', () => {
  const i = profile.indexOf("'app-lock-timeout'");
  assert.ok(i > 0, 'app-lock-timeout registration not found in profile');
  const windowText = profile.slice(i, i + 1500);
  assert.match(windowText, /accessibilityRole="header"/, 'lock-timeout header Text missing');
  assert.match(windowText, /accessibilityLabel="App lock timeout"/, 'lock-timeout radiogroup label missing');
});

// P3-1 (gating after fix): drop the redundant "Selected" hint — the checked
// state already announces (memo P3-1).
test('Radio hint: no redundant Selected accessibilityHint in AppearancePicker', () => {
  assert.doesNotMatch(ap, /accessibilityHint=\{selected/, 'OptionRadioGroup still sets the Selected hint');
});

// Spec H (literal half, gating): option labels are not pinned to one line —
// the micro wave already wraps to 2 lines (AppearancePicker numberOfLines={2}),
// so labels wrap instead of truncating. The column-width half is gating in
// H-width below (wrap + >=64dp lock-preset chips, memo P1-1).
test('H: radio option labels are not single-line truncated', () => {
  assert.doesNotMatch(ap, /numberOfLines=\{1\}/, 'AppearancePicker still truncates option labels to 1 line');
});

// Spec H-width (gating, memo P1-1): the 5 lock-timeout presets no longer
// squeeze into one row at ~43.2dp each — the row wraps (flexWrap) and each
// chip keeps a >=64dp minWidth, so narrow widths/font scale get a second row
// instead of sub-44dp columns.
test('H-width: lock-timeout column >=44dp at 320dp width', () => {
  const group = styleBlock(profile, 'lockPresetOptions');
  assert.ok(group, 'profile.tsx: lockPresetOptions style block missing');
  assert.match(group, /flexWrap:\s*'wrap'/, 'profile.tsx lock-preset row does not wrap');
  const chipMinWidth = styleNum(profile, 'lockPresetOption', 'minWidth');
  assert.ok(chipMinWidth !== null && chipMinWidth >= 64, `profile.tsx lock-preset chip minWidth = ${chipMinWidth} (< 64 or missing)`);
});

// Spec J (gating after fix, memo P2-3): no whole-control disabled opacity in
// scope — the control surface takes a muted bg token instead and label text
// stays at full ink. Sites that already carried an SR-only disabled-reason
// hint render that same string as visible Text (count >= 2 in source: the
// accessibilityHint plus the visible node). Sites with no pre-existing hint
// string keep full-ink labels only (no invented copy).
test('J: no whole-button disabled opacity (bg-mute + visible hints)', () => {
  const problems = [];
  for (const [name, src] of [
    ['ProfileSettingsSections.tsx', pss],
    ['AppearancePicker.tsx', ap],
    ['EncryptedBackupSheet.tsx', ebs],
    ['app/(tabs)/split.tsx', splitScreen],
    ['app/import-statement.tsx', importStatement],
    ['app/(tabs)/ledger.tsx', ledgerScreen],
  ]) {
    const n = count(src, /opacity:\s*[^\n,}]*\b0\.(?:45|5)\b/g);
    if (n > 0) problems.push(`${name}: ${n} disabled-opacity site(s) remain`);
  }
  for (const hint of [
    'Type DELETE above to enable',
    'Backup could not be read',
    'Choose or paste a backup JSON file to enable restore',
    'Paste valid CSV rows to enable import',
  ]) {
    const n = pss.split(hint).length - 1;
    if (n < 2) problems.push(`PSS: hint "${hint}" appears ${n}x (expected SR hint + visible Text)`);
  }
  assert.deepEqual(problems, [], problems.join('\n'));
});

test('I2: About dialog carries a Dialog title prop', () => {
  assert.match(
    pss,
    /<Dialog visible=\{showAboutSheet\}[\s\S]{0,200}title="About Kharcha"/,
    'About Dialog has no title="About Kharcha" prop (memo P2-5 second half)',
  );
});

// C8 (memo12 P2-1 verify): PSS settings list rows live in
// SettingsSection/SettingsRow (5 sections, 16 rows at audit). Remaining
// PressableScale sites in PSS are in-sheet actions (export/restore/dialog
// buttons), not settings rows — converting those is out of scope.
test('C8: PSS sections/rows adopted (5 sections, >=16 SettingsRows)', () => {
  assert.equal(count(pss, /<SettingsSection\b/g), 5, 'PSS SettingsSection count drifted from 5');
  assert.ok(count(pss, /<SettingsRow\b/g) >= 16, 'PSS SettingsRow adoption regressed below 16');
  for (const title of ['ON-DEVICE CAPTURE', 'PREFERENCES', 'DATA', 'ABOUT', 'Danger zone']) {
    assert.ok(pss.includes(`title="${title}"`), `PSS section "${title}" missing`);
  }
});

// P2-1 (static half, Wave C C4): focus-in ships in Dialog (titleRef
// effect) and return-focus is implemented via restoreFocusTo +
// useRestoreFocusOnClose (close edge + unmount cleanup) in Dialog and
// the major sheets. Static assertions only: TalkBack landing on device
// remains unverified until the §8 protocol walk (see dialogFocusInvariants).
test('P2-1: dialog focus in/out management (static half)', () => {
  assert.match(dlg, /restoreFocusTo\?:/, 'Dialog has no restoreFocusTo prop');
  assert.match(dlg, /useRestoreFocusOnClose\(visible, restoreFocusTo\)/, 'Dialog does not wire return-focus on close');
  assert.match(dlg, /AccessibilityInfo\.setAccessibilityFocus\(tag\)/, 'return-focus never calls setAccessibilityFocus');
});
