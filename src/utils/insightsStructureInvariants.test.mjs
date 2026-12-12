// Structure invariants for Insights (POV2 gaps 2-4 + POV3 M10): screen
// title, explicit period clocks, legend amount+% with selected a11y, polite
// donut centre, scan CTA, canonical Dialog budget editor, stable colours.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const src = R('../../app/(tabs)/insights.tsx');

function slice(from, len) {
  const start = src.indexOf(from);
  assert.ok(start > -1, `anchor not found: ${from}`);
  return src.slice(start, start + len);
}

test('Insights: screen title uses Type.screenTitle + header role above Spend Breakdown', () => {
  const titleAt = src.indexOf('>Insights</Text>');
  assert.ok(titleAt > -1, 'Insights screen title not found');
  const around = src.slice(Math.max(0, titleAt - 220), titleAt);
  assert.match(around, /accessibilityRole="header"/, 'title needs header role');
  assert.match(around, /Type\.screenTitle/, 'title needs Type.screenTitle');
  assert.ok(titleAt < src.indexOf('Spend Breakdown'), 'title must precede the first card');
});

test('Insights: donut card carries a trailing-period clock label from PERIOD_OPTIONS', () => {
  assert.match(src, /const activePeriodOption = PERIOD_OPTIONS\.find\(\(p\) => p\.key === period\)/);
  const donut = slice('Spend Breakdown', 1400);
  assert.match(donut, /Type\.meta/, 'donut clock footnote needs Type.meta');
  assert.ok(
    donut.includes('`Trailing ${activePeriodOption.label} · last ${activePeriodOption.days} days`'),
    'donut clock footnote must use the selected period label/days',
  );
});

test('Insights: Month Outlook header carries a Calendar month Type.meta footnote', () => {
  const region = slice('Month outlook', 500);
  assert.match(region, /Type\.meta/, 'Month Outlook footnote needs Type.meta');
  assert.ok(region.includes('>Calendar month</Text>'), 'Month Outlook footnote text missing');
});

test('Insights: Where-it-went is labelled as calendar month via periodLabel', () => {
  const region = slice('<WhereItWentList', 400);
  assert.ok(
    region.includes('periodLabel={`${calendarMonthLabel} · Calendar month`}'),
    'WhereItWentList periodLabel must carry the Calendar month clock',
  );
});

test('Insights: legend rows show formatPaise amount + % and expose selected state', () => {
  assert.ok(
    src.includes('`${formatPaise(amt)} · ${pct}%`'),
    'legend row must render amount and percent together',
  );
  const legend = slice('displayCategories.map(([cat, amt])', 2400);
  assert.match(legend, /accessibilityState=\{\{ selected: isSelected \}\}/, 'legend row must expose selected state');
  assert.ok(
    legend.includes('`${formatPaise(amt)} · ${pct}%`'),
    'legend amount+% must render inside the legend row',
  );
});

test('Insights: donut centre total sits in a polite live region', () => {
  const centre = slice('styles.donutCenter', 220);
  assert.match(centre, /accessibilityLiveRegion="polite"/);
});

test('Insights: donut empty CTA scans SMS inbox via the checkup route', () => {
  const empty = slice('No expenses logged yet', 700);
  assert.ok(empty.includes('actionLabel="Scan SMS inbox"'), 'empty CTA label must be Scan SMS inbox');
  assert.ok(empty.includes("'/settings-sms-checkup'"), 'empty CTA must route to the SMS checkup');
  assert.ok(!empty.includes('Go to Pulse'), 'empty CTA must not route to Pulse');
});

test('Insights: budget editor uses canonical Dialog, no hand-rolled Modal remains', () => {
  assert.ok(
    src.includes("import { Dialog } from '../../src/components/Dialog';"),
    'Dialog import missing',
  );
  const dialog = slice('<Dialog', 700);
  assert.match(dialog, /visible=\{editingCategory !== null\}/);
  assert.match(dialog, /onRequestClose=\{closeBudgetModal\}/);
  assert.match(dialog, /dismissAccessibilityLabel="Close budget modal"/);
  assert.match(dialog, /title=\{editingCategory \? `\$\{editingCategory\} Budget` : 'Budget'\}/);
  assert.ok(!src.includes('<Modal'), 'hand-rolled <Modal> must be gone');
  assert.ok(!src.includes('styles.modalBackdrop'), 'hand-rolled backdrop styles must be gone');
  assert.ok(!src.includes('styles.modalCard'), 'hand-rolled card styles must be gone');
});

test('Insights: budget editor preserves fields, validation, and handlers inside Dialog', () => {
  const dialog = slice('<Dialog', 2600);
  assert.ok(dialog.includes('accessibilityLabel={`${editingCategory ?? \'Category\'} monthly budget in rupees`}'));
  assert.ok(dialog.includes('placeholder="e.g. 5000"'));
  assert.match(dialog, /accessibilityLiveRegion="polite"[^>]*>\{limitError \?\? ' '\}/);
  assert.ok(dialog.includes('onPress={saveBudgetLimit}'));
  assert.ok(dialog.includes('<Text style={[styles.modalBtnText, { color: theme.accentInk }]}>Save</Text>'));
  assert.ok(dialog.includes('<Text style={[styles.modalBtnText, { color: theme.ink3 }]}>Cancel</Text>'));
  assert.ok(dialog.includes('<Text style={[styles.modalBtnText, { color: theme.spendOver }]}>Clear</Text>'));
});

test('Insights: donut colours derive from category, never rank index', () => {
  assert.ok(!src.includes('theme.ringColors[idx'), 'rank-index ring colour pattern must be gone');
  const uses = src.split('getCategoryColor(cat, theme.ringColors)').length - 1;
  assert.ok(uses >= 2, `expected donut + legend category-colour uses, found ${uses}`);
  assert.ok(
    src.includes("import { getCategoryColor } from '../../src/utils/categoryColors';"),
    'getCategoryColor import missing',
  );
});
