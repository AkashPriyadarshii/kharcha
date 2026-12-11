// G5 haptic taxonomy static guardrails (memo 05-measurement-proof.md §4 G5;
// taxonomy detail in memo 03-haptics-feedback.md §2/§5) — static source scan
// only, no device. Three ratchets measured on THIS tree; the taxonomy target
// state (0 navigation haptics) is recorded as an explicit skip blocked on
// the haptics wave, never as a failing test in this slice.
//
// Run: node --test src/utils/hapticTaxonomy.test.mjs
// Budgets measured 2026-12-11 on commit d85511f (post-visual tree,
// comment-stripped source).
// Census commands (PowerShell, repo root):
//   Select-String -Path app/profile.tsx,src/components/ProfileSettingsSections.tsx -Pattern 'Haptics\.\w+Async'
//   Select-String -Path app/profile.tsx,src/components/ProfileSettingsSections.tsx,src/components/ProfileAboutSection.tsx,src/components/AppearancePicker.tsx,src/components/EncryptedBackupSheet.tsx -Pattern 'Haptics\.\w+Async'
// Drift note: memo 05's snapshot counted 51 Haptics.* sites in
// profile+sections and memo 03 counted 67 in the 5-file scope; the
// pre-visual recount @ 7fc723c was 55 / 71. On d85511f the recount is
// 50 / 66 respectively — budgets below use the re-measured counts, and
// the 5-file per-type split is selection 50, notification 16, impact 0
// = 66 (profile+sections alone: selection 42, notification 8 = 50).
//
// Heuristic limits (documented per memo 05 G5 false-positive column):
// - Gating is a line-window proxy: a call counts as gated if `hapticsEnabled`
//   appears on its own line or within the previous 4 lines. Block gates and
//   same-line ternaries resolve; early-return guards at a function top,
//   guards >4 lines above, and helper wrappers are NOT understood — a future
//   legitimate pattern of those shapes will loud-fail here and must be added
//   to the allowlist in this test (reviewed), not worked around silently.
// - Wrapper calls (e.g. ProfileAboutSection's selectionHaptic()) are not
//   Haptics.* callsites at the call line; the wrapper definition itself is
//   gated and is what this scan sees. Resolving one level of indirection
//   needs an AST pass (memo 03 R1/R2 production spec) — deferred.
// - Navigation detection is line proximity (±6 lines), not same-handler
//   brace matching: a selectionAsync near an unrelated router.push in a
//   neighbouring handler can false-count, and a split-line call can be
//   missed. Budget-count only; it flags volume, it does not prove taxonomy.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// Memo 05 G5 scope (profile + sections) and memo 03 5-file scope.
const PROFILE_SECTIONS_FILES = [
  ['app/profile.tsx', '../../app/profile.tsx'],
  ['src/components/ProfileSettingsSections.tsx', '../components/ProfileSettingsSections.tsx'],
];
const SCOPE5_FILES = [
  ...PROFILE_SECTIONS_FILES,
  ['src/components/ProfileAboutSection.tsx', '../components/ProfileAboutSection.tsx'],
  ['src/components/AppearancePicker.tsx', '../components/AppearancePicker.tsx'],
  ['src/components/EncryptedBackupSheet.tsx', '../components/EncryptedBackupSheet.tsx'],
];
// Measured @ d85511f: profile 7 (7 sel) + sections 43 (35 sel, 8 notif) = 50;
// scope5 adds About 2 (1 sel, 1 notif) + AppearancePicker 1 (1 sel) +
// EncryptedBackupSheet 13 (6 sel, 7 notif) = 66.
const PROFILE_SECTIONS_HAPTIC_BUDGET = 50;
const SCOPE5_HAPTIC_BUDGET = 66;
// Ungated (no hapticsEnabled in line window): measured 0 — budget is the floor.
const UNGATED_BUDGET = 0;
// selectionAsync within ±6 lines of a navigation call: measured 8
// (profile 2, sections 5, About 1 — memo 03's "8 hard-navigation callsites").
// NOT zero-forced: deleting navigation haptics is the haptics wave's job
// (memo 03 move 2); this budget only stops the count growing meanwhile.
const NAV_PROXIMITY_BUDGET = 8;

function stripComments(source) {
  return source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/[^\n]*/g, '');
}

function readCleanLines(url) {
  return stripComments(readFileSync(new URL(url, import.meta.url), 'utf8')).split('\n');
}

function hapticCallCount(lines) {
  return lines.reduce(
    (sum, line) => sum + [...line.matchAll(/Haptics\.\w+Async/g)].length,
    0,
  );
}

test('G5 haptic census ratchet: Haptics.*Async in app/profile.tsx + ProfileSettingsSections.tsx <= 50 (measured @ d85511f)', () => {
  const perFile = PROFILE_SECTIONS_FILES.map(([label, url]) => [
    label,
    hapticCallCount(readCleanLines(url)),
  ]);
  const total = perFile.reduce((sum, [, n]) => sum + n, 0);
  assert.ok(
    total <= PROFILE_SECTIONS_HAPTIC_BUDGET,
    `Haptics.*Async callsites = ${total} (${perFile.map(([f, n]) => `${f}: ${n}`).join(', ')}) ` +
      `> budget ${PROFILE_SECTIONS_HAPTIC_BUDGET}. New haptics must follow the memo 03 taxonomy ` +
      'and lower another budget (or carry an exceptions row) — net-new sites are not free.',
  );
});

test('G5 haptic census ratchet: Haptics.*Async across the memo-03 5-file scope <= 66 (measured @ d85511f)', () => {
  const perFile = SCOPE5_FILES.map(([label, url]) => [
    label,
    hapticCallCount(readCleanLines(url)),
  ]);
  const total = perFile.reduce((sum, [, n]) => sum + n, 0);
  assert.ok(
    total <= SCOPE5_HAPTIC_BUDGET,
    `Haptics.*Async callsites (5-file scope) = ${total} (${perFile.map(([f, n]) => `${f}: ${n}`).join(', ')}) ` +
      `> budget ${SCOPE5_HAPTIC_BUDGET}. See the profile+sections ratchet above.`,
  );
});

test('G5 gating: every Haptics.*Async callsite has hapticsEnabled on its line or within previous 4 lines (budget 0 ungated, re-measured @ d85511f)', () => {
  const ungated = [];
  for (const [label, url] of SCOPE5_FILES) {
    const lines = readCleanLines(url);
    lines.forEach((line, i) => {
      if (!/Haptics\.\w+Async/.test(line)) return;
      const window = lines.slice(Math.max(0, i - 4), i + 1).join('\n');
      if (!window.includes('hapticsEnabled')) {
        ungated.push(`${label}:${i + 1}: ${line.trim().slice(0, 120)}`);
      }
    });
  }
  assert.ok(
    ungated.length <= UNGATED_BUDGET,
    `ungated Haptics.*Async callsites (> budget ${UNGATED_BUDGET}):\n${ungated.join('\n')}\n` +
      'hapticsEnabled=false must silence ALL haptics (memo 03 §3). Gate inline/block in the ' +
      'prev-4-lines window, or extend the allowlist in this test with review.',
  );
});

test('G5/memo-03 navigation proximity: selectionAsync within ±6 lines of router.push/replace, Linking.openURL or openNotificationListenerSettings <= 8 (re-measured @ d85511f)', () => {
  const navPattern = /router\.(?:push|replace)\b|Linking\.openURL\b|openNotificationListenerSettings\b/;
  let total = 0;
  const perFile = [];
  for (const [label, url] of SCOPE5_FILES) {
    const lines = readCleanLines(url);
    const navLines = lines
      .map((line, i) => (navPattern.test(line) ? i : -1))
      .filter((i) => i >= 0);
    let count = 0;
    lines.forEach((line, i) => {
      if (!line.includes('selectionAsync')) return;
      if (navLines.some((n) => Math.abs(n - i) <= 6)) count += 1;
    });
    perFile.push([label, count]);
    total += count;
  }
  assert.ok(
    total <= NAV_PROXIMITY_BUDGET,
    `navigation-proximate selectionAsync callsites = ${total} (${perFile.map(([f, n]) => `${f}: ${n}`).join(', ')}) ` +
      `> budget ${NAV_PROXIMITY_BUDGET}. selectionAsync asserts "a value just changed"; on navigation ` +
      'rows it teaches the wrong meaning (memo 03 taxonomy row 9). New navigation haptics need an exceptions row.',
  );
});

// BLOCKED on the haptics wave (memo 03 move 2: delete navigation noise), not
// this slice. Target state per memo 03 §2 row 9 / §5 metric (iii): navigation
// rows fire NO haptic. Recorded as an explicit skip — never failing — with
// the exact proximity rule asserted above; when the haptics wave lands,
// delete `.skip` and ratchet NAV_PROXIMITY_BUDGET to 0.
test.skip('strict (blocked: haptics wave, memo 03 move 2): zero navigation-proximate selectionAsync callsites', () => {
  const navPattern = /router\.(?:push|replace)\b|Linking\.openURL\b|openNotificationListenerSettings\b/;
  let total = 0;
  for (const [, url] of SCOPE5_FILES) {
    const lines = readCleanLines(url);
    const navLines = lines
      .map((line, i) => (navPattern.test(line) ? i : -1))
      .filter((i) => i >= 0);
    lines.forEach((line, i) => {
      if (line.includes('selectionAsync') && navLines.some((n) => Math.abs(n - i) <= 6)) {
        total += 1;
      }
    });
  }
  assert.equal(total, 0, `navigation-proximate selectionAsync = ${total}, expected 0 (memo 03 row 9).`);
});
