// Gap8 (POV2) literal-drift invariants for AddExpenseModal — fontSize + spacing.
// Method mirrors literalBudget.test.mjs: comments stripped before counting,
// strings are not (loud fail, acceptable).
//
// Run: node --test src/utils/addExpenseTokenInvariants.test.mjs
// Baseline measured 2026-12-12 on commit 519ad8d (branch fix/uiux4-tokens,
// comment-stripped source), before this change:
//   src/components/AddExpenseModal.tsx
//     fontSize numeric literals                    11
//     padding/margin numeric literals              15
//     gap numeric literals                          5
//     Space[...] uses                               4
//     real Type.* token uses                        1  (Type.sectionTitle @ header;
//                                                    naive substring count reads 3 incl.
//                                                    2x Haptics.NotificationFeedbackType)
//   fontSize literal sites (line @ 519ad8d, style):
//     501 inline header (Type.sectionTitle + fontSize 16/lineHeight 22 overrides)
//     948 label            11 AlloFont.semiBold
//     963 amountCurrency   20 AlloFont.semiBold
//     968 amountValue      26 AlloFont.bold tabular
//     991 numpadKeyText    19 AlloFont.semiBold tabular
//    1000 input            14 (no fontFamily/fontWeight in style)
//    1023 chipText         12 AlloFont.semiBold
//    1042 saveText         14 AlloFont.bold lineHeight 18
//    1057 loggedPillText   14 AlloFont.bold lineHeight 18 tabular
//    1063 errorText        12 AlloFont.medium
//    1082 segmentedText    12 AlloFont.semiBold
//   padding/margin numeric sites: 809 marginBottom 8 (inline); 924 paddingTop 10;
//     932 marginBottom 14; 938 marginBottom 16; 950 marginBottom 6;
//     956 paddingHorizontal 14; 960 marginBottom 10; 974 marginBottom 16;
//     999 paddingHorizontal 12; 1001 marginBottom 14; 1006 paddingBottom 18;
//     1017 paddingHorizontal 14; 1065 marginBottom 10; 1071 padding 3;
//     1072 marginBottom 14.  gap sites: 959 gap 6; 973/978/1005/1054 gap 8.
// Census command (PowerShell, repo root):
//   Select-String -Path src/components/AddExpenseModal.tsx -Pattern 'fontSize:\s*\d'
//   Select-String -Path src/components/AddExpenseModal.tsx -Pattern '(padding|margin)(Horizontal|Vertical|Top|Bottom|Left|Right)?:\s*\d'
//
// Post-change budgets (this file): fontSize <= 6 (< baseline 11),
// padding/margin numeric <= 11 (< 15), gap numeric <= 1 (< 5).
// Every swap is numerically identical — effective (fontSize, lineHeight,
// fontFamily, weight, letterSpacing, fontVariant) tuple provably unchanged:
//   header: Type.sectionTitle {Allo-Bold,13,ls -0.1} overridden to 16/LH22
//     == Type.sheetTitle {Allo-Bold,16,ls -0.1} + kept lineHeight 22 override.
//     New token alloType(16,'700',{letterSpacing:-0.1}) follows typography.ts:
//     no pinned lineHeight (callers pin LH for fixed-metric titles/buttons).
//     Pattern justified: the identical sectionTitle+16/22 override occurs at
//     12 sheet headers codebase-wide (AddExpenseModal + 11 sibling sheets).
//   chipText/segmentedText: {Allo-SemiBold,12} == Type.chipLabel
//     alloType(12,'600') verbatim (no lh/ls/tabular either side). Repeated
//     exact tuple at 23 sites codebase-wide; 2 here.
//   saveText: {Allo-Bold,14,LH18} == Type.buttonLabel alloType(14,'700')
//     spread + kept lineHeight 18. loggedPillText additionally kept tabular.
//     Repeated at 33 sites codebase-wide w/ LH18; 2 here. No LH pinned in token.
//   Spacing: only exact Space-scale matches replaced (8->Space[2],
//     12->Space[3], 16->Space[4]); values off-scale (3,6,10,14,18) stay literal.
//
// Justified residuals (6 fontSize literals stay — no existing/new token has
// the identical tuple, and swapping would change rendering):
//   label 11/SemiBold (badge is system-font 11/600 ls 0.2 — different family/ls)
//   amountCurrency 20/SemiBold (no 20 token)
//   amountValue 26/Bold tabular (no 26 token; screenTitle 28 ls -0.6 no tabular)
//   numpadKeyText 19/SemiBold tabular (no 19 token)
//   input 14 with NO fontFamily/weight (Type.input/body add Platform family +
//     weight 400 — tuple differs: undefined vs explicit)
//   errorText 12/Medium (meta is system-font 12/500 — different family field)
// Ratchet down only; raising a budget needs an exceptions row (memo 05 G4).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const FONT_SIZE_BUDGET = 6; // baseline 11 @ 519ad8d
const PADDING_MARGIN_BUDGET = 11; // baseline 15 @ 519ad8d
const GAP_BUDGET = 1; // baseline 5 @ 519ad8d

function stripComments(source) {
  return source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/[^\n]*/g, '');
}

function readClean(url) {
  return stripComments(readFileSync(new URL(url, import.meta.url), 'utf8'));
}

const modal = readClean('../components/AddExpenseModal.tsx');
const tokens = readClean('../theme/tokens.ts');

function count(re) {
  return [...modal.matchAll(re)].length;
}

test('Gap8 fontSize literals in AddExpenseModal <= 6 (baseline 11 @ 519ad8d)', () => {
  const n = count(/\bfontSize\s*:\s*\d/g);
  assert.ok(n <= FONT_SIZE_BUDGET, `fontSize literals = ${n} > budget ${FONT_SIZE_BUDGET} (baseline 11)`);
  assert.ok(n < 11, `fontSize literals = ${n} not below baseline 11`);
});

test('Gap8 padding/margin numeric literals <= 11 and gap numeric <= 1 (baselines 15 / 5 @ 519ad8d)', () => {
  const pm = count(/\b(?:padding|margin)(?:Horizontal|Vertical|Top|Bottom|Left|Right)?\s*:\s*\d/g);
  const gap = count(/\bgap\s*:\s*\d/g);
  assert.ok(pm <= PADDING_MARGIN_BUDGET, `padding/margin numeric literals = ${pm} > budget ${PADDING_MARGIN_BUDGET} (baseline 15)`);
  assert.ok(gap <= GAP_BUDGET, `gap numeric literals = ${gap} > budget ${GAP_BUDGET} (baseline 5)`);
});

test('Gap8 new tokens used at exact-tuple sites: sheetTitle x1, chipLabel x2, buttonLabel x1', () => {
  assert.equal(count(/\bType\.sheetTitle\b/g), 1, 'header must use Type.sheetTitle');
  assert.equal(count(/\bType\.chipLabel\b/g), 2, 'chipText + segmentedText must use Type.chipLabel');
  // x1 since Wave B B3 removed the logged pill (instant close on save);
  // saveText is now the only buttonLabel site.
  assert.equal(count(/\bType\.buttonLabel\b/g), 1, 'saveText must use Type.buttonLabel');
  // Named styles carry the token (spread replaces the whole text-style entry):
  for (const [style, tok] of [
    ['chipText', 'chipLabel'],
    ['segmentedText', 'chipLabel'],
    ['saveText', 'buttonLabel'],
  ]) {
    assert.match(modal, new RegExp(`${style}:\\s*\\{\\s*\\.\\.\\.Type\\.${tok}\\b`), `${style} must spread Type.${tok}`);
  }
  // Header keeps its fixed lineHeight 22 at the call site (typography.ts:
  // callers pin lineHeight for fixed metrics; the token itself must not).
  assert.match(modal, /Type\.sheetTitle,\s*\{\s*color: theme\.ink, lineHeight: 22 \}/, 'header keeps lineHeight 22 override');
});

test('Gap8 new Type tokens in tokens.ts follow typography conventions (no pinned lineHeight, exact tuples)', () => {
  assert.match(tokens, /sheetTitle:\s*alloType\(16, '700', \{ letterSpacing: -0\.1 \}\)/, 'sheetTitle = alloType(16,700,ls -0.1) — sectionTitle ls preserved, LH unpinned');
  assert.match(tokens, /chipLabel:\s*alloType\(12, '600'\)/, 'chipLabel = alloType(12,600) verbatim {Allo-SemiBold,12}');
  assert.match(tokens, /buttonLabel:\s*alloType\(14, '700'\)/, 'buttonLabel = alloType(14,700) verbatim {Allo-Bold,14}, LH kept at call sites');
  for (const name of ['sheetTitle', 'chipLabel', 'buttonLabel']) {
    const def = tokens.match(new RegExp(`${name}:[^,\\n]*(?:\\{[^}]*\\})?`))?.[0] ?? '';
    assert.ok(!/lineHeight/.test(def), `${name} must not pin lineHeight (typography.ts de-pin rationale)`);
  }
  // Existing tokens untouched (guard against silent value drift):
  assert.match(tokens, /sectionTitle:\s*alloType\(13, '700', \{ letterSpacing: -0\.1 \}\)/, 'sectionTitle unchanged');
  assert.match(tokens, /heroRupees:\s*alloType\(44, '700', \{ letterSpacing: -1\.8, tabular: true \}\)/, 'heroRupees unchanged');
});

test('Gap8 exact Space swaps only: Space[...] uses rise 4 -> 12, off-scale literals remain', () => {
  const n = count(/\bSpace\[/g);
  // >=11 since Wave B B3 removed the logged pill (one Space[2] gap swap
  // with it); the ratchet still guards the remaining exact swaps.
  assert.ok(n >= 11, `Space[...] uses = ${n}, expected >= 11 (baseline 4 + 4 padding/margin + 3 gap exact swaps)`);
  // Off-scale values have no Space entry and must stay literal (no rounding):
  assert.match(modal, /paddingTop: 10,/, 'paddingTop 10 has no Space entry — stays literal');
  assert.match(modal, /paddingHorizontal: 14,/, 'paddingHorizontal 14 has no Space entry — stays literal');
  assert.match(modal, /gap: 6,/, 'gap 6 has no Space entry — stays literal');
});
