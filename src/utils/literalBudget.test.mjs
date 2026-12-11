// G4 hardcoded fontSize literal budget (memo 05-measurement-proof.md §4 G4).
// Sanctioned path for text sizes is the typography tokens (src/theme/
// typography) — numeric literals bypass the token system and drift silently,
// so the count may only ratchet DOWN (visual wave replaces literals with
// tokens and lowers the budget in the same PR). Raising it needs an
// exceptions row (owner + expiry, memo 05 guard-the-bar rule).
//
// Run: node --test src/utils/literalBudget.test.mjs
// Budget measured 2026-12-11 on commit d85511f (post-visual tree,
// comment-stripped source), expanded scope (5 screen files + the shared
// SettingsRow/SettingsSection/Dialog components):
//   app/profile.tsx                                  3 fontSize literals
//   src/components/ProfileSettingsSections.tsx       9 fontSize literals
//   src/components/ProfileAboutSection.tsx           0 fontSize literals
//   src/components/AppearancePicker.tsx              0 fontSize literals
//   src/components/EncryptedBackupSheet.tsx          0 fontSize literals
//   src/components/SettingsRow.tsx                   0 fontSize literals
//   src/components/SettingsSection.tsx               0 fontSize literals
//   src/components/Dialog.tsx                        0 fontSize literals
//   total                                           12  <=  BUDGET
// History: the pre-visual 2-file budget was 22 @ 7fc723c (7 + 15). The
// visual wave brought profile+sections to 3 + 9 = 12; expanding the scan
// to the other 6 files added 0, so the full-scope budget is also 12 and
// now locks the whole settings surface, not just those 2 files (a
// fontSize literal in e.g. ProfileAboutSection previously passed).
// Census command (PowerShell, repo root):
//   Select-String -Path app/profile.tsx,src/components/ProfileSettingsSections.tsx,src/components/ProfileAboutSection.tsx,src/components/AppearancePicker.tsx,src/components/EncryptedBackupSheet.tsx,src/components/SettingsRow.tsx,src/components/SettingsSection.tsx,src/components/Dialog.tsx -Pattern 'fontSize:\s*\d'
// Heuristic limits: comments are stripped before counting, strings are not
// (a literal 'fontSize: 13' inside a string would false-count — loud fail,
// acceptable). `fontSize: someVar` passes this scan but is the laundering
// escape hatch memo 05 §6 names; the named-const test below closes the
// numeric form of it. Dynamic/computed sizes are invisible to a static scan.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const FONT_FILES = [
  ['app/profile.tsx', '../../app/profile.tsx'],
  ['src/components/ProfileSettingsSections.tsx', '../components/ProfileSettingsSections.tsx'],
  ['src/components/ProfileAboutSection.tsx', '../components/ProfileAboutSection.tsx'],
  ['src/components/AppearancePicker.tsx', '../components/AppearancePicker.tsx'],
  ['src/components/EncryptedBackupSheet.tsx', '../components/EncryptedBackupSheet.tsx'],
  ['src/components/SettingsRow.tsx', '../components/SettingsRow.tsx'],
  ['src/components/SettingsSection.tsx', '../components/SettingsSection.tsx'],
  ['src/components/Dialog.tsx', '../components/Dialog.tsx'],
];
// Measured @ d85511f over the expanded 8-file scope (see header): 12 total.
// Ratchet down only; raising needs an exceptions row.
const FONT_SIZE_LITERAL_BUDGET = 12;
// Laundering guard: numeric consts named like a font size (memo 05 G4 spec:
// also count numeric consts whose name matches /font.?size/i). Measured 0.
const NAMED_FONT_SIZE_CONST_BUDGET = 0;

function stripComments(source) {
  return source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/[^\n]*/g, '');
}

function readClean(url) {
  return stripComments(readFileSync(new URL(url, import.meta.url), 'utf8'));
}

test('G4 fontSize literal budget: numeric fontSize literals across the 5 screen files + SettingsRow/SettingsSection/Dialog <= 12 (measured @ d85511f)', () => {
  const perFile = FONT_FILES.map(([label, url]) => {
    const clean = readClean(url);
    const count = [...clean.matchAll(/\bfontSize\s*:\s*\d/g)].length;
    return [label, count];
  });
  const total = perFile.reduce((sum, [, n]) => sum + n, 0);
  assert.ok(
    total <= FONT_SIZE_LITERAL_BUDGET,
    `hardcoded fontSize literals = ${total} (${perFile.map(([f, n]) => `${f}: ${n}`).join(', ')}) ` +
      `> budget ${FONT_SIZE_LITERAL_BUDGET}. Use typography tokens instead of new literals ` +
      '(src/theme/typography); raising this budget needs an exceptions row (memo 05 G4).',
  );
});

test('G4 anti-laundering: numeric consts named /font.?size/i in the same files <= 0 (budget 0, measured @ d85511f)', () => {
  const problems = [];
  for (const [label, url] of FONT_FILES) {
    const clean = readClean(url);
    for (const m of clean.matchAll(/\b(?:const|let|var)\s+([A-Za-z_$][\w$]*)\b[^=;\n]*=\s*\d/g)) {
      if (/font.?size/i.test(m[1])) {
        const line = clean.slice(0, m.index).split('\n').length;
        problems.push(`${label}:${line}: ${m[1]} = <numeric literal>`);
      }
    }
  }
  assert.ok(
    problems.length <= NAMED_FONT_SIZE_CONST_BUDGET,
    `font-size-named numeric consts found:\n${problems.join('\n')}\n` +
      'Laundering fontSize: 13 into a named const still bypasses the tokens (memo 05 §6); ' +
      'budget is 0, measured clean @ d85511f.',
  );
});
