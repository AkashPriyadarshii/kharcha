// Gap8 residue (POV2) exact-tuple codemod invariants for Pulse
// (app/(tabs)/index.tsx) — fontSize literals -> Type tokens. Method
// mirrors literalBudget.test.mjs: comments stripped before counting.
// Run: node --test src/utils/pulseTokenInvariants.test.mjs
// Baseline measured 2026-12-12 on commit a0bf6d3 (branch
// fix/uiux7-pulse, comment-stripped source), before this change:
//   app/(tabs)/index.tsx fontSize numeric literals = 22
//     8:1, 9:1, 11:7, 12:10, 13:1, 16:1, 20:1
//   sites: loadingText 13/SemiBold, errorBannerText 12/SemiBold LH16,
//   errorRetryText 12/Bold LH16, brandTitle 20/Bold ls-0.5,
//   setupPillText 11/Bold LH15, safePillText 12/SemiBold LH16,
//   safePillSubtext 11/Medium LH15, stealthMiniLabel 8/Bold LH10,
//   heroKicker 12/SemiBold, budgetEditHint 11/SemiBold tabular,
//   pacingHint 12/Medium tabular, pacingDot 12/Medium,
//   paceTodayLabel 9/SemiBold LH12, footLabel 12 bare,
//   metalBank 11/SemiBold, metalMask 11 tabular bare,
//   metalBal 16/Bold tabular, deltaPillText 11/SemiBold LH15,
//   reviewTag 11/Bold LH15, reviewSub 12/SemiBold,
//   reviewAction 12/Bold LH16, seeAll 12/SemiBold.
// Census command (PowerShell, repo root):
//   Select-String -Path 'app/(tabs)/index.tsx' -Pattern 'fontSize:\s*\d'
// Tuple proofs from typography.ts (fontForWeight: 500->AlloFont.medium,
// 600->semiBold, 700->bold; alloType sets {fontFamily,fontSize} + opts
// letterSpacing/tabular/lineHeight; NO default lineHeight pinned):
//   chipLabel alloType(12,'600')={SemiBold,12} == 12/SemiBold sites
//     (errorBannerText/safePillText keep lineHeight 16 at call site).
//   actionLabel alloType(12,'700')={Bold,12} == errorRetryText/
//     reviewAction (keep LH16). Codebase plain Bold12 LH16 one-liners:
//     ledger batchBtnText+errorRetryText, insights errorRetryText,
//     split clearBtnText+logBtnText, HomeBudgetsPreview emptyAction
//     = 6 outside Pulse; total 8 >= 3.
//   tagLabel alloType(11,'700')={Bold,11} == setupPillText/reviewTag
//     (keep LH15). Codebase: review-inbox badgeText = 1 outside;
//     total 3 >= 3.
//   fieldLabel alloType(11,'600')={SemiBold,11} == metalBank,
//     deltaPillText (keep LH15). Codebase: reviews statLabel, profile
//     resultCount, split label, TransactionFiltersSheet label,
//     TeachMessageSheet privacyNote+label, HomeShortcutTiles label
//     = 7 outside; total 9 >= 3.
//   subLabel alloType(11,'600',{tabular:true})={SemiBold,11,tabular}
//     == budgetEditHint. Codebase: subLabel in insights,
//     InsightsDonutCard, InsightsConsistencyCard,
//     InsightsCategoryBudgets = 4 outside; total 5 >= 3.
//   segmentLabel alloType(13,'600')={SemiBold,13} == loadingText
//     (existing value=alloType(13,'600',{tabular}) differs: tabular).
//     Codebase plain Semi13 one-liners: unrecognized dismissText,
//     UnsortedWalk chipText, TransactionEditModal inline, reviews
//     segmentText+deltaText, split settleText, learned-categories
//     forgetText, HomeBudgetsPreview emptyTitle, donut segmentText
//     = 9 outside; total 10 >= 3.
//   hintLabel alloType(12,'500')={Medium,12} == pacingDot. Codebase:
//     UnsortedWalk meta, ChallengeEditSheet hintText+helperText,
//     BudgetLimitModal hintText (complete multiline blocks, no
//     ls/tabular) = 4 outside; total 5 >= 3.
// Post-change census: 8 = 8:1, 9:1, 11:2, 12:2, 16:1, 20:1 (< 22).
// brandTitle 20/Bold ls-0.5 IS provably alloType(20,'700',
// {letterSpacing:-0.5}), but no token is added this wave: two
// read-only pins (pulseDerivationInvariants 'no exact-20 Type token
// exists', pulseSafeDerivationInvariants 'brand literal pinned')
// assert no 20 token + the verbatim literal, and STEP 4 requires
// them green. Deferred to the pin-lifting wave; stays counted.
// Justified residuals (8 stay literal — no exact token exists):
//   stealthMiniLabel 8/Bold LH10 + paceTodayLabel 9/SemiBold LH12:
//     sole sites found; < 3 codebase sites, no token.
//   safePillSubtext 11/Medium LH15: verified sites = Pulse +
//     TransactionEditModal medium-11 = 2 < 3 (badge is system-font
//     11/600 ls 0.2 — family/ls differ).
//   metalMask 11 tabular, NO fontFamily: monoSm adds SpaceMono
//     family — undefined vs explicit differs (insights bare rule).
//   pacingHint 12/Medium tabular: hintLabel is non-tabular; tabular
//     Medium12 verified sites = 1 (Pulse) < 3.
//   footLabel 12 bare, NO fontFamily: every Type token sets a
//     family — tuple cannot be equal.
//   metalBal 16/Bold tabular: sheetTitle={Bold,16,ls-0.1} no tabular
//     (ls+tabular both differ); verified Bold16-tabular sites = 1.
//   brandTitle 20/Bold ls-0.5: see blocker note above.
// Ratchet down only.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

function stripComments(source) {
  return source.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/[^\n]*/g, '');
}
const readClean = (url) => stripComments(readFileSync(new URL(url, import.meta.url), 'utf8'));
const home = readClean('../../app/(tabs)/index.tsx');
const tokens = readClean('../theme/tokens.ts');
const count = (src, re) => [...src.matchAll(re)].length;

test('Pulse fontSize census: 8 numeric literals post-codemod (< baseline 22 @ a0bf6d3)', () => {
  const values = [...home.matchAll(/fontSize:\s*(\d+(?:\.\d+)?)/g)].map((m) => m[1]);
  const byValue = {};
  for (const v of values) byValue[v] = (byValue[v] ?? 0) + 1;
  assert.deepEqual(byValue, { 8: 1, 9: 1, 11: 2, 12: 2, 16: 1, 20: 1 }, 'Pulse fontSize census changed');
  assert.ok(values.length < 22, `post-change census ${values.length} must be < baseline 22`);
  assert.doesNotMatch(home, /fontSize:\s*[^0-9\s]/, 'non-numeric fontSize appeared');
});

test('Pulse chipLabel swaps x5 (existing token): errorBanner/safePill/heroKicker/reviewSub/seeAll', () => {
  assert.equal(count(home, /\bType\.chipLabel\b/g), 5, 'chipLabel uses in Pulse must be 5');
  for (const style of ['errorBannerText', 'safePillText', 'heroKicker', 'reviewSub', 'seeAll']) {
    assert.match(home, new RegExp(`${style}:\\s*\\{[^}]*\\.\\.\\.Type\\.chipLabel\\b`), `${style} must spread Type.chipLabel`);
  }
  // Fixed-metric LH stays at the call site (typography.ts de-pin).
  assert.match(home, /errorBannerText:[^}]*lineHeight: 16/, 'errorBannerText keeps LH16');
  assert.match(home, /safePillText:[^}]*lineHeight: 16/, 'safePillText keeps LH16');
});

test('Pulse new-token swaps: actionLabel x2, tagLabel x2, fieldLabel x2, subLabel/segmentLabel/hintLabel x1', () => {
  for (const [tok, n] of [
    ['actionLabel', 2],
    ['tagLabel', 2],
    ['fieldLabel', 2],
    ['subLabel', 1],
    ['segmentLabel', 1],
    ['hintLabel', 1],
  ]) {
    assert.equal(count(home, new RegExp(`\\bType\\.${tok}\\b`, 'g')), n, `Type.${tok} uses in Pulse must be ${n}`);
  }
  for (const [style, tok] of [
    ['errorRetryText', 'actionLabel'],
    ['reviewAction', 'actionLabel'],
    ['setupPillText', 'tagLabel'],
    ['reviewTag', 'tagLabel'],
    ['metalBank', 'fieldLabel'],
    ['deltaPillText', 'fieldLabel'],
    ['budgetEditHint', 'subLabel'],
    ['loadingText', 'segmentLabel'],
    ['pacingDot', 'hintLabel'],
  ]) {
    assert.match(home, new RegExp(`${style}:\\s*\\{[^}]*\\.\\.\\.Type\\.${tok}\\b`), `${style} must spread Type.${tok}`);
  }
  assert.match(home, /errorRetryText:[^}]*lineHeight: 16/, 'errorRetryText keeps LH16');
  assert.match(home, /reviewAction:[^}]*lineHeight: 16/, 'reviewAction keeps LH16');
  assert.match(home, /setupPillText:[^}]*lineHeight: 15/, 'setupPillText keeps LH15');
  assert.match(home, /reviewTag:[^}]*lineHeight: 15/, 'reviewTag keeps LH15');
  assert.match(home, /deltaPillText:[^}]*lineHeight: 15/, 'deltaPillText keeps LH15');
});

test('Pulse new Type tokens exact + no pinned lineHeight; existing tokens unchanged; no brandTitle yet', () => {
  assert.match(tokens, /actionLabel:\s*alloType\(12, '700'\)/, 'actionLabel = alloType(12,700) {Bold,12}');
  assert.match(tokens, /tagLabel:\s*alloType\(11, '700'\)/, 'tagLabel = alloType(11,700) {Bold,11}');
  assert.match(tokens, /fieldLabel:\s*alloType\(11, '600'\)/, 'fieldLabel = alloType(11,600) {SemiBold,11}');
  assert.match(tokens, /subLabel:\s*alloType\(11, '600', \{ tabular: true \}\)/, 'subLabel = alloType(11,600,tabular)');
  assert.match(tokens, /segmentLabel:\s*alloType\(13, '600'\)/, 'segmentLabel = alloType(13,600) {SemiBold,13}');
  assert.match(tokens, /hintLabel:\s*alloType\(12, '500'\)/, 'hintLabel = alloType(12,500) {Medium,12}');
  for (const name of ['actionLabel', 'tagLabel', 'fieldLabel', 'subLabel', 'segmentLabel', 'hintLabel']) {
    const def = tokens.match(new RegExp(`${name}:[^,\\n]*(?:\\{[^}]*\\})?`))?.[0] ?? '';
    assert.ok(!/lineHeight/.test(def), `${name} must not pin lineHeight (typography.ts de-pin rationale)`);
  }
  assert.match(tokens, /chipLabel:\s*alloType\(12, '600'\)/, 'chipLabel unchanged');
  assert.match(tokens, /value:\s*alloType\(13, '600', \{ tabular: true \}\)/, 'value unchanged (tabular sibling of segmentLabel)');
  assert.match(tokens, /sheetTitle:\s*alloType\(16, '700', \{ letterSpacing: -0\.1 \}\)/, 'sheetTitle unchanged');
  assert.match(tokens, /badge:\s*bodyType\(11, '600', \{ letterSpacing: 0\.2 \}\)/, 'badge unchanged');
  assert.doesNotMatch(tokens, /brandTitle:/, 'brandTitle token deferred: read-only derivation pins forbid a 20 token this wave');
});

test('Pulse justified residuals stay verbatim (no rounding to nearest token)', () => {
  for (const lit of [
    'stealthMiniLabel: { fontSize: 8, lineHeight: 10, fontFamily: AlloFont.bold }',
    'paceTodayLabel: { position: \'absolute\', bottom: 0, marginLeft: -14, fontSize: 9, lineHeight: 12, fontFamily: AlloFont.semiBold }',
    'safePillSubtext: { fontSize: 11, fontFamily: AlloFont.medium, lineHeight: 15, marginTop: 2 }',
    'metalMask: { fontSize: 11, fontVariant: [\'tabular-nums\'] }',
    'pacingHint: { fontSize: 12, fontFamily: AlloFont.medium, fontVariant: [\'tabular-nums\'], flexShrink: 1 }',
    'footLabel: { fontSize: 12 }',
    'metalBal: { fontSize: 16, fontFamily: AlloFont.bold, marginTop: 10, fontVariant: [\'tabular-nums\'] }',
    'brandTitle: { fontSize: 20, fontFamily: AlloFont.bold, letterSpacing: -0.5 }',
  ]) {
    assert.ok(home.includes(lit), `residual must stay verbatim: ${lit}`);
  }
});
