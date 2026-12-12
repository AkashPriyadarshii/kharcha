// Invariants for the Month Outlook + Worth-noting extractions (POV3-M4
// continued) and the insights.tsx fontSize literal sweep. Both cards used
// to live inline in the header memo in app/(tabs)/insights.tsx; they now
// live in memoized presentational components with precomputed props,
// mirroring InsightsDonutCard / InsightsCategoryBudgets.
//
// Run: node --test src/utils/insightsRestInvariants.test.mjs
// Baseline measured 2026-12-12 on commit c9ba9f6 (branch fix/uiux5-insights,
// comment-stripped source), before this change:
//   app/(tabs)/insights.tsx fontSize numeric literals = 11, all in the
//   bottom StyleSheet: errorBannerText 1393, errorRetryText 1395,
//   subLabel 1399, emptyLegend 1400, emptyTitle 1411, emptySub 1412,
//   syncBtnText 1415, syncMsg 1416, modalInput 1417, modalError 1418,
//   modalBtnText 1422 (line numbers @ c9ba9f6).
// Census command (PowerShell, repo root):
//   Select-String -Path 'app/(tabs)/insights.tsx' -Pattern 'fontSize:\s*\d'
//   (comment-stripped count in this file strips /* */ and // comments first)
// Post-change budget: fontSize literals <= 7 (< baseline 11).
// Every swap is numerically identical — the effective (fontSize,
// fontFamily, letterSpacing, fontVariant) tuple is provably unchanged
// from typography.ts definitions (alloType: fontForWeight maps
// '600'->AlloFont.semiBold, '700'->AlloFont.bold; no letterSpacing /
// tabular / lineHeight unless passed in opts):
//   errorBannerText / modalError: {12, AlloFont.semiBold, lineHeight 16}
//     == Type.chipLabel alloType(12, '600') spread + kept lineHeight 16.
//   syncBtnText / modalBtnText: {14, AlloFont.bold, lineHeight 18}
//     == Type.buttonLabel alloType(14, '700') spread + kept lineHeight 18.
// No new token is added: no family-bearing tuple repeats >= 3 times in
// insights.tsx (the two tuples above repeat x2 each and already are
// tokens). The bare {fontSize: 12} tuple repeats x3 (emptyLegend,
// emptySub, syncMsg) but has NO fontFamily/weight — every Type token is
// built via alloType/bodyType/monoType and always sets a family (and
// usually a weight), so a typography token cannot be tuple-equal to it
// (undefined vs explicit differs; same rationale as the wave-4 bare
// input-14 residual).
// Justified residuals (7 fontSize literals stay — no existing token has
// the identical tuple, and swapping would change rendering):
//   errorRetryText 12/Bold LH16 (chipLabel is 600, not 700)
//   subLabel 11/SemiBold tabular (no allo 11/600 tabular token; badge is
//     system-font bodyType(11,'600',{letterSpacing:0.2}) — different
//     family field and letterSpacing; value is 13/600 tabular)
//   emptyLegend / emptySub / syncMsg 12 with NO fontFamily/weight
//     (rowSub/caption/meta all add a family + weight — tuple differs)
//   emptyTitle 14/SemiBold (buttonLabel is 700; body is system 14/400)
//   modalInput 16 bare + tabular-nums (inputLarge is bodyType(16,'400')
//     system font with no tabular — family and fontVariant both differ)
// Ratchet down only.
import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';

const outlookUrl = new URL('../components/InsightsMonthOutlook.tsx', import.meta.url);
const worthUrl = new URL('../components/InsightsWorthNoting.tsx', import.meta.url);
const insightsUrl = new URL('../../app/(tabs)/insights.tsx', import.meta.url);
const tokensUrl = new URL('../theme/tokens.ts', import.meta.url);

const outlookExists = existsSync(outlookUrl);
const worthExists = existsSync(worthUrl);
const outlookSource = outlookExists ? readFileSync(outlookUrl, 'utf8').replace(/\r\n/g, '\n') : '';
const worthSource = worthExists ? readFileSync(worthUrl, 'utf8').replace(/\r\n/g, '\n') : '';
const insightsSource = readFileSync(insightsUrl, 'utf8').replace(/\r\n/g, '\n');
const tokensSource = readFileSync(tokensUrl, 'utf8').replace(/\r\n/g, '\n');

function stripComments(source) {
  return source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/[^\n]*/g, '');
}
const insightsClean = stripComments(insightsSource);

const FONT_SIZE_BUDGET = 7; // baseline 11 @ c9ba9f6

test('InsightsMonthOutlook.tsx and InsightsWorthNoting.tsx exist and export React.memo components', () => {
  assert.ok(outlookExists, 'src/components/InsightsMonthOutlook.tsx should exist');
  assert.ok(worthExists, 'src/components/InsightsWorthNoting.tsx should exist');
  assert.match(outlookSource, /export const InsightsMonthOutlook = React\.memo\(/);
  assert.match(worthSource, /export const InsightsWorthNoting = React\.memo\(/);
});

test('neither new component reads the store or the clock (presentational, precomputed props)', () => {
  for (const [name, source] of [['InsightsMonthOutlook', outlookSource], ['InsightsWorthNoting', worthSource]]) {
    assert.doesNotMatch(source, /useKharchaStore/, `${name} must not import the store hook`);
    assert.doesNotMatch(source, /Date\.now\(\)/, `${name} must not read the clock`);
    assert.doesNotMatch(source, /new Date\(/, `${name} must not construct dates`);
  }
});

test('insights.tsx imports and renders both cards inside the header in order', () => {
  assert.match(
    insightsSource,
    /import \{ InsightsMonthOutlook \} from '\.\.\/\.\.\/src\/components\/InsightsMonthOutlook';/,
  );
  assert.match(
    insightsSource,
    /import \{ InsightsWorthNoting \} from '\.\.\/\.\.\/src\/components\/InsightsWorthNoting';/,
  );
  const order = [
    '<InsightsDonutCard',
    '<InsightsCategoryBudgets',
    '<InsightsMonthOutlook',
    '<MonthBars',
    '<WhereItWentList',
    '<InsightsWorthNoting',
    '<PaydayCard',
    '<SpendingHeatmap',
    '<InsightsConsistencyCard',
    '>Recurring</Text>',
  ];
  let prev = -1;
  for (const anchor of order) {
    const at = insightsSource.indexOf(anchor);
    assert.ok(at > prev, `${anchor} must render in header order after the previous card (at ${at}, prev ${prev})`);
    prev = at;
  }
});

test('inline Month Outlook card body is gone from insights.tsx', () => {
  assert.doesNotMatch(insightsSource, /Month outlook ·/);
  assert.doesNotMatch(insightsSource, />Projection<\/Text>/);
  assert.doesNotMatch(insightsSource, /over your usual/);
  assert.doesNotMatch(insightsSource, /Above 20% — nice/);
  assert.doesNotMatch(insightsSource, /6\+ months covered/);
  assert.doesNotMatch(insightsSource, /at this month's pace/);
});

test('inline Worth-noting card body is gone from insights.tsx', () => {
  assert.doesNotMatch(insightsSource, />Worth noting<\/Text>/);
  assert.doesNotMatch(insightsSource, /styles\.factRow/);
  assert.doesNotMatch(insightsSource, /styles\.factTextWrap/);
});

test('outlook props are precomputed primitives passed by the parent', () => {
  assert.match(outlookSource, /export interface InsightsMonthOutlookProps \{/);
  for (const prop of [
    'calendarMonthLabel:',
    'stealth:',
    'theme:',
    'projectedPaise:',
    'usualPaise:',
    'overUsualPaise:',
    'dailyToStayAtUsualPaise:',
    'savingsRatePct:',
    'savingsBand:',
    'runwayMonths:',
  ]) {
    assert.ok(outlookSource.includes(prop), `InsightsMonthOutlookProps should declare ${prop}`);
  }
  for (const pass of [
    'calendarMonthLabel={calendarMonthLabel}',
    'projectedPaise={monthOutlook.forecast.projectedPaise}',
    'usualPaise={monthOutlook.forecast.usualPaise}',
    'overUsualPaise={monthOutlook.forecast.overUsualPaise}',
    'dailyToStayAtUsualPaise={monthOutlook.forecast.dailyToStayAtUsualPaise}',
    'savingsRatePct={monthOutlook.savings.ratePct}',
    'savingsBand={monthOutlook.savings.band}',
    'runwayMonths={monthOutlook.runwayMonths}',
  ]) {
    assert.ok(insightsSource.includes(pass), `parent must pass precomputed outlook prop: ${pass}`);
  }
  // Verbatim behaviour survives inside the component.
  assert.ok(outlookSource.includes('Month outlook ·'), 'outlook card must render its title');
  assert.ok(outlookSource.includes('>Calendar month</Text>'), 'outlook card must keep the Calendar month footnote');
  assert.match(outlookSource, /Type\.meta/, 'outlook footnote needs Type.meta');
});

test('worth-noting props are precomputed rows with a stable dismiss callback', () => {
  assert.match(worthSource, /export interface InsightsWorthNotingRow \{/);
  assert.match(worthSource, /export interface InsightsWorthNotingProps \{/);
  for (const field of ['reactKey:', 'label:', 'dismissKey:']) {
    assert.ok(worthSource.includes(field), `InsightsWorthNotingRow should declare ${field}`);
  }
  for (const prop of ['rows:', 'theme:', 'onDismiss:']) {
    assert.ok(worthSource.includes(prop), `InsightsWorthNotingProps should declare ${prop}`);
  }
  assert.ok(insightsSource.includes('rows={insightFactRows}'), 'parent must pass the precomputed fact rows');
  assert.ok(insightsSource.includes('onDismiss={handleDismissInsightFact}'), 'parent must pass the stable dismiss handler');
  const handlerAt = insightsSource.indexOf('const handleDismissInsightFact = useCallback');
  assert.ok(handlerAt > -1, 'handleDismissInsightFact must be a useCallback in the parent');
  const handlerSlice = insightsSource.slice(handlerAt, handlerAt + 300);
  assert.ok(handlerSlice.includes('Haptics.selectionAsync()'), 'dismiss handler must keep the haptic');
  assert.ok(handlerSlice.includes('dismissInsight(dismissKey)'), 'dismiss handler must dismiss by key');
  // Verbatim behaviour survives inside the component.
  assert.ok(worthSource.includes('>Worth noting</Text>'), 'worth-noting card must render its title');
  assert.ok(worthSource.includes('accessibilityLabel="Dismiss"'), 'dismiss button must keep its label');
  assert.ok(worthSource.includes('row.label'), 'fact rows must render row.label');
});

test('insights.tsx fontSize literals <= 7 (baseline 11 @ c9ba9f6)', () => {
  const n = [...insightsClean.matchAll(/\bfontSize\s*:\s*\d/g)].length;
  assert.ok(n <= FONT_SIZE_BUDGET, `fontSize literals = ${n} > budget ${FONT_SIZE_BUDGET} (baseline 11)`);
  assert.ok(n < 11, `fontSize literals = ${n} not below baseline 11`);
});

test('exact-tuple token swaps: chipLabel x2 + buttonLabel x2 in insights.tsx', () => {
  // chipLabel = alloType(12,'600') == {Allo-SemiBold,12} (typography.ts:
  // fontForWeight('600') is AlloFont.semiBold; no ls/tabular/lineHeight).
  // buttonLabel = alloType(14,'700') == {Allo-Bold,14}.
  assert.equal([...insightsClean.matchAll(/\.\.\.Type\.chipLabel\b/g)].length, 2, 'errorBannerText + modalError must spread Type.chipLabel');
  assert.equal([...insightsClean.matchAll(/\.\.\.Type\.buttonLabel\b/g)].length, 2, 'syncBtnText + modalBtnText must spread Type.buttonLabel');
  for (const [style, tok] of [
    ['errorBannerText', 'chipLabel'],
    ['modalError', 'chipLabel'],
    ['syncBtnText', 'buttonLabel'],
    ['modalBtnText', 'buttonLabel'],
  ]) {
    assert.match(insightsClean, new RegExp(`${style}:\\s*\\{[^}]*\\.\\.\\.Type\\.${tok}\\b`), `${style} must spread Type.${tok}`);
  }
  // Fixed-metric lineHeights stay at the call sites (tokens pin none).
  assert.match(insightsClean, /errorBannerText:[^}]*lineHeight: 16/, 'errorBannerText keeps lineHeight 16');
  assert.match(insightsClean, /modalError:[^}]*lineHeight: 16/, 'modalError keeps lineHeight 16');
  assert.match(insightsClean, /syncBtnText:[^}]*lineHeight: 18/, 'syncBtnText keeps lineHeight 18');
  assert.match(insightsClean, /modalBtnText:[^}]*lineHeight: 18/, 'modalBtnText keeps lineHeight 18');
});

test('chipLabel/buttonLabel token definitions are exact and unchanged (no new token needed)', () => {
  assert.match(tokensSource, /chipLabel:\s*alloType\(12, '600'\)/, 'chipLabel = alloType(12,600) verbatim');
  assert.match(tokensSource, /buttonLabel:\s*alloType\(14, '700'\)/, 'buttonLabel = alloType(14,700) verbatim');
  for (const name of ['chipLabel', 'buttonLabel']) {
    const def = tokensSource.match(new RegExp(`${name}:[^,\\n]*(?:\\{[^}]*\\})?`))?.[0] ?? '';
    assert.ok(!/lineHeight/.test(def), `${name} must not pin lineHeight (typography.ts de-pin rationale)`);
  }
});
