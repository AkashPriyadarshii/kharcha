// G4 hardcoded fontSize literal budget (memo 05-measurement-proof.md §4 G4).
// Sanctioned path for text sizes is the typography tokens (src/theme/
// typography) — numeric literals bypass the token system and drift silently,
// so the count may only ratchet DOWN (visual wave replaces literals with
// tokens and lowers the budget in the same PR). Raising it needs an
// exceptions row (owner + expiry, memo 05 guard-the-bar rule).
//
// Run: node --test src/utils/literalBudget.test.mjs
// Budget measured 2026-12-11 on commit 7fc723c (comment-stripped source):
//   app/profile.tsx                                  7 fontSize literals
//   src/components/ProfileSettingsSections.tsx      15 fontSize literals
//   total                                           22  <=  BUDGET
// (Matches memo 05's snapshot census 7 + 15 = 22 on this tree.)
// Census command (PowerShell, repo root):
//   Select-String -Path app/profile.tsx,src/components/ProfileSettingsSections.tsx -Pattern 'fontSize:\s*\d'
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
];
// Measured @ 7fc723c (see header). Ratchet down when the visual wave lands.
const FONT_SIZE_LITERAL_BUDGET = 22;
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

test('G4 fontSize literal budget: numeric fontSize literals in app/profile.tsx + ProfileSettingsSections.tsx <= 22 (measured @ 7fc723c)', () => {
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

test('G4 anti-laundering: numeric consts named /font.?size/i in the same files <= 0 (budget 0, measured @ 7fc723c)', () => {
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
      'budget is 0, measured clean @ 7fc723c.',
  );
});
