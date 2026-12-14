// Residual sweep invariants (wave-5 census, node-runnable source scans).
// Static-scan limits: these prove style literals/props/templates exist in
// source, not device rendering — screenshots remain the visual gate.
//
// Census at c9ba9f6 (grep `opacity:` in app/**/*.tsx + src/**/*.tsx =
// 33 sites: app 11, src 22). Classification rule for FIX: a control whose
// `disabled` prop / a11yState is tied to the same condition as an
// opacity <1 literal. Those 14 sites move to the wave-3 token pattern
// (disabled bg surface3, disabled text/icon ink3, no opacity). Everything
// else stays: inactive/locked ROW dimming where the row stays operable,
// selection dimming, data-viz intensity, scroll-hint fade, layout-reserved
// error text, and animated `.get()` values (19 sites, locked by the census
// test below with an allowed-site list — file:line are pre-fix lines in
// files this sweep does not touch).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const count = (s, re) => (s.match(re) || []).length;

function sliceFrom(src, marker, endMarker = '</PressableScale>') {
  const i = src.indexOf(marker);
  assert.ok(i >= 0, `marker not found: ${marker}`);
  const j = src.indexOf(endMarker, i);
  assert.ok(j > i, `end marker not found after: ${marker}`);
  return src.slice(i, j + endMarker.length);
}

// --- Disabled-control opacity fixes (exact post-fix snippets) ---

test('share-card: Share primary disabled uses surface3/ink3, no disabledBtn opacity', () => {
  const src = R('../../app/share-card.tsx');
  const chunk = sliceFrom(src, 'accessibilityState={{ disabled: sharing || !ready }}');
  assert.doesNotMatch(chunk, /opacity:/, 'share-card Share: opacity still present');
  assert.match(chunk, /backgroundColor: sharing \|\| !ready \? theme\.surface3 : theme\.accent/);
  assert.match(chunk, /\{ color: sharing \|\| !ready \? theme\.ink3 : theme\.accentInk \}/);
  assert.doesNotMatch(src, /disabledBtn/, 'share-card: disabledBtn style not removed');
});

test('import-statement: locked rows drop rowLocked opacity, locked text mutes to ink3', () => {
  const src = R('../../app/import-statement.tsx');
  assert.doesNotMatch(src, /rowLocked/, 'import-statement: rowLocked style/usages not removed');
  const sheetChunk = sliceFrom(src, 'disabled={!manuallyMappable}');
  assert.doesNotMatch(sheetChunk, /opacity:/, 'import sheet candidate: opacity present');
  assert.match(sheetChunk, /color=\{!manuallyMappable \? theme\.ink3 : theme\.accent\}/, 'sheet check icon not muted when locked');
  assert.match(sheetChunk, /\{ color: !manuallyMappable \? theme\.ink3 : theme\.ink \}/, 'sheet title not muted when locked');
  assert.match(sheetChunk, /\{ color: !manuallyMappable \? theme\.ink3 : theme\.ink2 \}/, 'sheet sub not muted when locked');
  const rowChunk = sliceFrom(src, 'disabled={!isNew}');
  assert.doesNotMatch(rowChunk, /opacity:/, 'import tx row: opacity present');
  assert.match(rowChunk, /\{ color: locked \? theme\.ink3 : theme\.ink2 \}/, 'tx row sub not muted when locked');
});

test('settings-sms-checkup: retry + scan disabled use surface3/ink3, no opacity', () => {
  const src = R('../../app/settings-sms-checkup.tsx');
  const retry = sliceFrom(src, 'accessibilityLabel="Retry loading scan records"');
  assert.doesNotMatch(retry, /opacity:/, 'retryBtn: opacity still present');
  assert.match(retry, /backgroundColor: scanDisabled \? theme\.surface3 : theme\.surface2/);
  assert.match(retry, /\{ color: scanDisabled \? theme\.ink3 : theme\.ink \}/);
  const scan = sliceFrom(src, 'accessibilityLabel={scanLabel}');
  assert.doesNotMatch(scan, /opacity:/, 'scanBtn: opacity still present');
  assert.match(scan, /backgroundColor: scanDisabled \? theme\.surface3 : theme\.accent/);
  assert.match(scan, /\{ color: scanDisabled \? theme\.ink3 : theme\.accentInk \}/);
});

test('reviews: next-period icon button disabled uses surface3/ink3, no opacity', () => {
  const src = R('../../app/reviews.tsx');
  const chunk = sliceFrom(src, 'accessibilityLabel="Next period"');
  assert.doesNotMatch(chunk, /opacity:/, 'reviews next: opacity still present');
  assert.match(chunk, /backgroundColor: offset >= 0 \? theme\.surface3 : theme\.surface2/);
  assert.match(chunk, /color=\{offset >= 0 \? theme\.ink3 : theme\.ink\}/);
});

test('ExportDialog: export primary disabled uses surface3/ink3, no opacity', () => {
  const src = R('../components/ExportDialog.tsx');
  const chunk = sliceFrom(src, 'accessibilityLabel={`Export ${countLabel.toLowerCase()} as ${format.toUpperCase()}`}');
  assert.doesNotMatch(chunk, /opacity:/, 'ExportDialog export: opacity still present');
  assert.match(chunk, /backgroundColor: busy \|\| count === 0 \? theme\.surface3 : theme\.accent/);
  assert.match(chunk, /color=\{busy \|\| count === 0 \? theme\.ink3 : theme\.accentInk\}/, 'spinner not muted when disabled');
  assert.match(chunk, /\{ color: busy \|\| count === 0 \? theme\.ink3 : theme\.accentInk \}/, 'label not muted when disabled');
});

test('QuickAddSheet: full-form link disabled drops opacity (text already ink3)', () => {
  const src = R('../components/QuickAddSheet.tsx');
  const chunk = sliceFrom(src, 'accessibilityLabel="Open full add form"');
  assert.doesNotMatch(chunk, /opacity:/, 'QuickAdd full-form: opacity still present');
  assert.match(chunk, /\{ color: saving \? theme\.ink3 : theme\.accent \}/);
});

test('EditHomeSheet: btnDisabled opacity gone; both eye states mute to ink3 when locked', () => {
  const src = R('../components/EditHomeSheet.tsx');
  assert.doesNotMatch(src, /btnDisabled/, 'EditHomeSheet: btnDisabled style/usages not removed');
  const move = sliceFrom(src, 'accessibilityLabel={`Move ${label} ${direction}`}');
  assert.doesNotMatch(move, /opacity:/, 'move button: opacity present');
  assert.match(move, /backgroundColor: theme\.surface3/, 'move button bg is not already surface3');
  // Pre-fix only the Eye (visible) branch carried locked->ink3; EyeSlash was ink2.
  assert.ok(
    count(src, /color=\{locked \? theme\.ink3 : theme\.ink2\}/g) >= 2,
    'EditHomeSheet: eye + eye-slash both need locked->ink3',
  );
});

test('TeachMessageSheet: save primary disabled uses surface3/ink3, no opacity', () => {
  const src = R('../components/TeachMessageSheet.tsx');
  const chunk = sliceFrom(src, 'accessibilityLabel="Save category"');
  assert.doesNotMatch(chunk, /opacity:/, 'Teach save: opacity still present');
  assert.match(chunk, /backgroundColor: busy \|\| !selected \? theme\.surface3 : theme\.accent/);
  assert.match(chunk, /\{ color: busy \|\| !selected \? theme\.ink3 : theme\.accentInk \}/);
});

test('BiometricGate: unlock + reset disabled (verifying) use surface3/ink3, no opacity', () => {
  const src = R('../components/BiometricGate.tsx');
  const primary = sliceFrom(src, 'accessibilityLabel="Unlock"');
  assert.doesNotMatch(primary, /opacity:/, 'BiometricGate unlock: opacity still present');
  assert.match(primary, /backgroundColor: verifying \? theme\.surface3 : theme\.accent/);
  assert.match(primary, /\{ color: verifying \? theme\.ink3 : theme\.accentInk \}/);
  const secondary = sliceFrom(src, 'accessibilityLabel="Reset Lock"');
  assert.doesNotMatch(secondary, /opacity:/, 'BiometricGate reset: opacity still present');
  assert.match(secondary, /backgroundColor: verifying \? theme\.surface3 : theme\.surface2/);
  assert.match(secondary, /\{ color: verifying \? theme\.ink3 : theme\.spendOver \}/);
});

test('HomeMoreSheet: rowDisabled opacity gone; rescan icon + label mute to ink3 when disabled', () => {
  const src = R('../components/HomeMoreSheet.tsx');
  assert.doesNotMatch(src, /rowDisabled/, 'HomeMoreSheet: rowDisabled style/usage not removed');
  const chunk = sliceFrom(src, 'accessibilityLabel={row.hint}');
  assert.doesNotMatch(chunk, /opacity:/, 'HomeMore row: opacity present');
  assert.match(chunk, /color: isRescan && rescanDisabled \? theme\.ink3 : theme\.ink/);
  assert.match(src, /color=\{rescanDisabled \? theme\.ink3 : theme\.ink2\}/, 'rescan icon not muted when disabled');
});

test('OnboardingModal: scan primary + back ghost disabled use surface3/ink3, no opacity', () => {
  const src = R('../components/OnboardingModal.tsx');
  const scan = sliceFrom(src, 'onPress={() => void handleScan()}');
  assert.doesNotMatch(scan, /opacity:/, 'Onboarding scan: opacity still present');
  assert.match(scan, /backgroundColor: scanDisabled \? theme\.surface3 : theme\.accent/);
  assert.match(scan, /\{ color: scanDisabled \? theme\.ink3 : theme\.accentInk \}/);
  const back = sliceFrom(src, 'accessibilityLabel="Back to capture access"');
  assert.doesNotMatch(back, /opacity:/, 'Onboarding back: opacity still present');
  assert.match(back, /backgroundColor: scanning \? theme\.surface3 : 'transparent'/);
  assert.match(back, /\{ color: scanning \? theme\.ink3 : theme\.ink2 \}/);
});

// --- Opacity census lock: only the deliberate remainders may keep opacity ---
// Allowed sites (pre-fix line in untouched files; reason in parens):
// app/categories.tsx:202 rowHidden 0.55 (hidden row stays editable)
// app/achievements.tsx:296 rowLocked 0.75 (locked View, not a control)
// app/accounts.tsx:630 accountRowInactive 0.55 (inactive row stays tappable)
// app/rules.tsx:740 ruleCardInactive 0.55 (disabled rule stays editable)
// app/(tabs)/insights.tsx:1351 limitError ? 1 : 0 (layout-reserved error text)
// app/(tabs)/ledger.tsx:693 chipsScrollHint 0.9 (scroll-indicator fade)
// src/components/TransactionRow.tsx:330,333 translateX.get() (swipe reveal)
// src/components/ExpressiveEmptyState.tsx:52 opacity.get() (animated)
// src/components/SettingsRow.tsx:47 opacity.get() (press animation)
// src/components/Dialog.tsx:97 backdropOpacity.get(), :100 cardOpacity.get()
// src/components/RollingCurrencyText.tsx:51 opacity.get() (animated roll)
// src/components/PressableScale.tsx:62 tint.get() (press animation)
// src/components/SpendingHeatmap.tsx:123,166 level intensity (data viz)
// src/components/MonthBars.tsx:103 PARTIAL_OPACITY (partial-month data viz)
// src/components/FloatingTabBar.tsx:115 keyboardVisible ? 0 : 1 (hide chrome)
// src/components/InsightsDonutCard.tsx:200 hasSelection dim (selection state)
// v1.0.7 Wave M M3 exceptions (ratchet raise 19->25, owner: Wave M ticket):
// six pan-sheet backdrop drag-couplings, opacity from translateY interpolate.
// src/components/AddExpenseModal.tsx:263 backdropAnimStyle (drag-coupled)
// src/components/BudgetLimitModal.tsx:143 backdropAnimStyle (drag-coupled)
// src/components/QuickAddSheet.tsx:165 backdropAnimStyle (drag-coupled)
// src/components/TransactionEditModal.tsx:210 backdropAnimStyle (drag-coupled)
// src/components/OnboardingModal.tsx:293 backdropAnimStyle (drag-coupled)
// src/components/UnsortedWalk.tsx:176 backdropAnimStyle (drag-coupled)
const ALLOWED_OPACITY_SITES = [
  ['app/categories.tsx', 'rowHidden: { opacity: 0.55 }'],
  ['app/achievements.tsx', 'rowLocked: { opacity: 0.75 }'],
  ['app/accounts.tsx', 'accountRowInactive: { opacity: 0.55 }'],
  ['app/rules.tsx', 'ruleCardInactive: { opacity: 0.55 }'],
  ['app/(tabs)/insights.tsx', 'opacity: limitError ? 1 : 0'],
  ['app/(tabs)/ledger.tsx', 'opacity: 0.9'],
  // Wave C C5: visually-hidden settled live-region text (not a disabled fade).
  ['app/(tabs)/index.tsx', 'srOnly: { position:'],
  ['src/components/TransactionRow.tsx', 'opacity: translateX.get() > 0 ? 1 : 0'],
  ['src/components/TransactionRow.tsx', 'opacity: translateX.get() < 0 ? 1 : 0'],
  ['src/components/ExpressiveEmptyState.tsx', 'opacity: opacity.get()'],
  ['src/components/SettingsRow.tsx', 'opacity: opacity.get()'],
  ['src/components/Dialog.tsx', 'opacity: backdropOpacity.get()'],
  ['src/components/Dialog.tsx', 'opacity: cardOpacity.get()'],
  ['src/components/RollingCurrencyText.tsx', 'opacity: opacity.get()'],
  ['src/components/PressableScale.tsx', 'opacity: tint.get()'],
  ['src/components/SpendingHeatmap.tsx', 'opacity: level === 0 ? 1 : opacity'],
  ['src/components/SpendingHeatmap.tsx', 'opacity: level === 0 ? 1 : INTENSITY_OPACITY[level]'],
  ['src/components/MonthBars.tsx', 'opacity: entry.complete ? 1 : PARTIAL_OPACITY'],
  ['src/components/FloatingTabBar.tsx', 'opacity: keyboardVisible ? 0 : 1'],
  ['src/components/InsightsDonutCard.tsx', 'hasSelection && !isSelected && { opacity: 0.5 }'],
  ['src/components/AddExpenseModal.tsx', 'opacity: reduced'],
  ['src/components/BudgetLimitModal.tsx', 'opacity: reduced'],
  ['src/components/QuickAddSheet.tsx', 'opacity: reduced'],
  ['src/components/TransactionEditModal.tsx', 'opacity: reduced'],
  ['src/components/OnboardingModal.tsx', 'opacity: reduced'],
  ['src/components/UnsortedWalk.tsx', 'opacity: reduced'],
];

test('opacity census: app+src tsx opacity: total equals the 26 allowed sites (7 app + 19 src)', () => {
  assert.equal(ALLOWED_OPACITY_SITES.length, 26, 'allowed list drift — recount the census before editing this test');
  const root = fileURLToPath(new URL('../../', import.meta.url));
  const files = [];
  const walk = (dir) => {
    for (const ent of readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, ent.name);
      if (ent.isDirectory()) walk(full);
      else if (ent.isFile() && ent.name.endsWith('.tsx')) files.push(full);
    }
  };
  walk(path.join(root, 'app'));
  walk(path.join(root, 'src'));
  let total = 0;
  for (const f of files) total += count(readFileSync(f, 'utf8'), /opacity:/g);
  assert.equal(total, ALLOWED_OPACITY_SITES.length, `opacity: census = ${total}, allowed = ${ALLOWED_OPACITY_SITES.length}`);
  for (const [rel, needle] of ALLOWED_OPACITY_SITES) {
    assert.ok(R(`../../${rel}`).includes(needle), `allowed site moved/changed: ${rel} :: ${needle}`);
  }
});

// --- Unbounded-list census ---

test('review-inbox: each section caps rendered rows at 50 with footer + see-all destination', () => {
  const src = R('../../app/review-inbox.tsx');
  assert.match(src, /const MAX_VISIBLE_ROWS_PER_SECTION = 50;/);
  assert.match(src, /const visibleRows = rows\.slice\(0, MAX_VISIBLE_ROWS_PER_SECTION\);/);
  const chunk = sliceFrom(src, '{SECTIONS.map((section) => {', '</ScrollView>');
  assert.match(chunk, /\{visibleRows\.map\(\(item, idx\) => \{/, 'section must render the capped slice, not all rows');
  assert.match(chunk, /rows\.length > MAX_VISIBLE_ROWS_PER_SECTION/, 'footer condition missing');
  assert.match(chunk, /Showing \{MAX_VISIBLE_ROWS_PER_SECTION\} of \{rows\.length\} in this group/);
  assert.match(chunk, /See all \$\{rows\.length\} — \$\{section\.title\}/, 'see-all a11y label missing');
  assert.match(chunk, /section\.source === 'unparsed'/, 'see-all destination per section missing');
});

test('PSS licenses: OSS_NOTICES is a static generated list (36 entries), rendered uncapped by design', () => {
  const notices = R('../generated/notices.ts');
  // Measured: 36 `"name":` entries. 37 at c9ba9f6, minus expo-symbols
  // (fully dropped for v1.0.6); react-native-quick-base64 stays because it
  // still ships transitively via react-native-quick-crypto (generator's
  // TRANSITIVE_RUNTIME_NOTICES), so its notice must remain.
  assert.equal(count(notices, /"name":/g), 36, 'OSS_NOTICES count changed — re-run the boundedness census');
  assert.match(notices, /"name": "react-native-quick-base64"/, 'transitive runtime notice present');
  const pss = R('../components/ProfileSettingsSections.tsx');
  const chunk = sliceFrom(pss, '{OSS_NOTICES.map((notice) => (', '</ScrollView>');
  assert.match(chunk, /\{OSS_NOTICES\.map\(\(notice\) => \(/);
  assert.doesNotMatch(chunk, /slice\(0,/, 'licenses list must stay uncapped (bounded static data)');
});

test('TrackedAppsDialog: ScrollView maps static copy only (4 how-lines, 3 steps), no user data', () => {
  const src = R('../components/TrackedAppsDialog.tsx');
  const block = (name) => {
    const m = src.match(new RegExp(`${name}[^=]*=\\s*\\[([\\s\\S]*?)\\];`));
    assert.ok(m, `${name} block not found`);
    return count(m[1], /^\s+'/gm);
  };
  assert.equal(block('HOW_LINES'), 4, 'HOW_LINES entry count changed');
  assert.equal(block('REVIEW_STEPS'), 3, 'REVIEW_STEPS entry count changed');
  assert.match(src, /\{HOW_LINES\.map\(/);
  assert.match(src, /\{REVIEW_STEPS\.map\(/);
});

test('unrecognized: 200-row fetch cap + 50 mounted-row cap with queue-drain footer', () => {
  const src = R('../../app/unrecognized.tsx');
  assert.match(src, /const FETCH_LIMIT = 200;/);
  assert.match(src, /getUnrecognizedInbox\(FETCH_LIMIT\)/);
  assert.match(src, /keeps newest 200 on this device/);
  // v1.6.0 perf Wave 2 supersedes the earlier uncapped decision: the
  // 50-row slice is a queue, not a filter — acting on visible rows
  // reveals the next 50, and the footer states the remainder count.
  assert.match(src, /const MAX_VISIBLE_ITEMS = 50;/);
  assert.match(src, /\{cappedVisibleItems\.map\(\(row, idx\) => \(/);
  assert.match(src, /Showing \{cappedVisibleItems\.length\} of \{visibleItems\.length\} — show older messages/);
  assert.match(src, /visibleItems\.length > cappedVisibleItems\.length/);
});

// --- fontSize literal census (Pulse exact-tuple codemod swept in wave 7; Insights wave 5) ---
// Measured at c9ba9f6 with `rg -o "fontSize: [0-9.]+"`: index.tsx was
// 22 = 8:1, 9:1, 11:7, 12:10, 13:1, 16:1, 20:1 (no non-numeric values).
// Wave-7 exact-tuple sweep (pulseTokenInvariants: chipLabel x5 + 6 new
// tokens justified by >=3 verified codebase sites) brought it to
// 8 = 8:1, 9:1, 11:2, 12:2, 16:1, 20:1 measured post-codemod at a0bf6d3+wt7.
// brandTitle 20 stays: provable alloType(20,'700',{ls:-0.5}) but blocked
// by read-only derivation pins (no-20-token) until the pin-lifting wave.
// insights.tsx was 11 = 11:1, 12:6, 14:3, 16:1 at c9ba9f6; wave-5 extraction + exact-match
// sweep (insightsRestInvariants) brought it to 7 = 11:1, 12:4, 14:1, 16:1. This lock
// follows the codemod waves' measured post-states.
test('fontSize census locks: Pulse index.tsx has 8 numeric literals, Insights 7 post-sweep', () => {
  const census = (rel, expectedByValue) => {
    const values = [...R(rel).matchAll(/fontSize:\s*(\d+(?:\.\d+)?)/g)].map((m) => m[1]);
    const byValue = {};
    for (const v of values) byValue[v] = (byValue[v] ?? 0) + 1;
    assert.deepEqual(byValue, expectedByValue, `${rel} fontSize census changed — the codemod wave owns updating this lock`);
    assert.doesNotMatch(R(rel), /fontSize:\s*[^0-9\s]/, `${rel}: non-numeric fontSize appeared`);
  };
  census('../../app/(tabs)/index.tsx', { 8: 1, 9: 1, 11: 2, 12: 2, 16: 1, 20: 1 });
  census('../../app/(tabs)/insights.tsx', { 11: 1, 12: 4, 14: 1, 16: 1 });
});
