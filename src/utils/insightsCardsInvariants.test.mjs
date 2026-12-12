// Invariants for the Category Budgets + Consistency card extractions
// (POV3-M4 continued). Both cards used to live inline in the header memo
// in app/(tabs)/insights.tsx; they now live in memoized presentational
// components with precomputed props, mirroring InsightsDonutCard. The
// budget Dialog editor stays in insights.tsx (wave-2 invariant).
import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';

const budgetsUrl = new URL('../components/InsightsCategoryBudgets.tsx', import.meta.url);
const consistencyUrl = new URL('../components/InsightsConsistencyCard.tsx', import.meta.url);
const insightsUrl = new URL('../../app/(tabs)/insights.tsx', import.meta.url);

const budgetsExists = existsSync(budgetsUrl);
const consistencyExists = existsSync(consistencyUrl);
const budgetsSource = budgetsExists ? readFileSync(budgetsUrl, 'utf8').replace(/\r\n/g, '\n') : '';
const consistencySource = consistencyExists ? readFileSync(consistencyUrl, 'utf8').replace(/\r\n/g, '\n') : '';
const insightsSource = readFileSync(insightsUrl, 'utf8').replace(/\r\n/g, '\n');

test('InsightsCategoryBudgets.tsx and InsightsConsistencyCard.tsx exist and export React.memo components', () => {
  assert.ok(budgetsExists, 'src/components/InsightsCategoryBudgets.tsx should exist');
  assert.ok(consistencyExists, 'src/components/InsightsConsistencyCard.tsx should exist');
  assert.match(budgetsSource, /export const InsightsCategoryBudgets = React\.memo\(/);
  assert.match(consistencySource, /export const InsightsConsistencyCard = React\.memo\(/);
});

test('neither card component imports useKharchaStore (presentational)', () => {
  assert.doesNotMatch(budgetsSource, /useKharchaStore/);
  assert.doesNotMatch(consistencySource, /useKharchaStore/);
});

test('insights.tsx imports and renders both cards inside the header', () => {
  assert.match(
    insightsSource,
    /import \{ InsightsCategoryBudgets(?:, type InsightsCategoryBudgetRow)? \} from '\.\.\/\.\.\/src\/components\/InsightsCategoryBudgets';/,
  );
  assert.match(
    insightsSource,
    /import \{ InsightsConsistencyCard \} from '\.\.\/\.\.\/src\/components\/InsightsConsistencyCard';/,
  );
  const budgetsAt = insightsSource.indexOf('<InsightsCategoryBudgets');
  const consistencyAt = insightsSource.indexOf('<InsightsConsistencyCard');
  const donutAt = insightsSource.indexOf('<InsightsDonutCard');
  assert.ok(budgetsAt > donutAt && donutAt > -1, 'budgets card must render in header after donut card');
  assert.ok(consistencyAt > budgetsAt, 'consistency card must render in header after budgets card');
});

test('inline budget card body is gone from insights.tsx', () => {
  assert.doesNotMatch(insightsSource, /categoryBudgets\.map\(\(b\) => \{/);
  assert.doesNotMatch(insightsSource, /styles\.budgetRow/);
  assert.doesNotMatch(insightsSource, /styles\.progressTrack/);
  assert.doesNotMatch(insightsSource, /styles\.budgetList/);
  assert.doesNotMatch(insightsSource, /Set a monthly limit per category to track traffic-light alerts\./);
});

test('inline consistency card body is gone from insights.tsx', () => {
  assert.doesNotMatch(insightsSource, /<WavyMeter\b/);
  assert.doesNotMatch(insightsSource, />Consistency<\/Text>/);
  assert.doesNotMatch(insightsSource, /Consistency \$\{consistency\.scorePct\} percent/);
  assert.doesNotMatch(insightsSource, /Spending calendar ›/);
});

test('budgets props are precomputed rows/values with stable callbacks', () => {
  assert.match(budgetsSource, /export interface InsightsCategoryBudgetRow \{/);
  assert.match(budgetsSource, /export interface InsightsCategoryBudgetsProps \{/);
  for (const prop of ['rows:', 'unbudgetedCategories:', 'stealth:', 'theme:', 'onOpenBudget:', 'onApplyTemplate:']) {
    assert.ok(budgetsSource.includes(prop), `InsightsCategoryBudgetsProps should declare ${prop}`);
  }
  for (const field of ['category:', 'spendPaise:', 'limitPaise:', 'pct:', 'barPct:', 'daysOverPace:', 'color:']) {
    assert.ok(budgetsSource.includes(field), `InsightsCategoryBudgetRow should declare ${field}`);
  }
  assert.ok(budgetsSource.includes('Category Budgets'), 'budgets card must render its title');
  assert.ok(budgetsSource.includes('d over pace'), 'budget rows must keep the over-pace suffix');
});

test('consistency props are precomputed values with a stable callback', () => {
  assert.match(consistencySource, /export interface InsightsConsistencyCardProps \{/);
  for (const prop of ['scorePct:', 'label:', 'activeDays:', 'windowDays:', 'theme:', 'onOpenCalendar:']) {
    assert.ok(consistencySource.includes(prop), `InsightsConsistencyCardProps should declare ${prop}`);
  }
  assert.ok(consistencySource.includes('<WavyMeter'), 'consistency card must render WavyMeter');
  assert.ok(consistencySource.includes('days logged'), 'consistency card must keep the days-logged line');
  assert.ok(consistencySource.includes('Spending calendar ›'), 'consistency card must keep the calendar link');
});

test('wave-2 budget Dialog editor remains in insights.tsx', () => {
  assert.ok(insightsSource.includes('<Dialog'), 'budget Dialog must stay in insights.tsx');
  assert.match(insightsSource, /visible=\{editingCategory !== null\}/);
  assert.match(insightsSource, /onRequestClose=\{closeBudgetModal\}/);
  assert.match(insightsSource, /title=\{editingCategory \? `\$\{editingCategory\} Budget` : 'Budget'\}/);
  assert.ok(insightsSource.includes('onPress={saveBudgetLimit}'), 'Dialog save handler must stay wired');
});
