// Structure invariants for Insights (POV2 gaps 2-4 + POV3 M10): screen
// title, explicit period clocks, legend amount+% with selected a11y, polite
// donut centre, scan CTA, canonical Dialog budget editor, stable colours.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const src = R('../../app/(tabs)/insights.tsx');
const donutSrc = R('../../src/components/InsightsDonutCard.tsx').replace(/\r\n/g, '\n');
const outlookSrc = R('../../src/components/InsightsMonthOutlook.tsx').replace(/\r\n/g, '\n');

function donutSlice(from, len) {
  const start = donutSrc.indexOf(from);
  assert.ok(start > -1, `anchor not found in InsightsDonutCard: ${from}`);
  return donutSrc.slice(start, start + len);
}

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
  assert.ok(titleAt < src.indexOf('<InsightsDonutCard'), 'title must precede the first card (donut card component)');
});

test('Insights: donut card carries a trailing-period clock label from PERIOD_OPTIONS', () => {
  assert.match(src, /const activePeriodOption = PERIOD_OPTIONS\.find\(\(p\) => p\.key === period\)/);
  assert.ok(
    src.includes('trailingLabel={`Trailing ${activePeriodOption.label} · last ${activePeriodOption.days} days`}'),
    'parent must pass the trailing-period label into the donut card',
  );
  const clock = donutSlice('Spend Breakdown\n', 1400);
  assert.match(clock, /Type\.meta/, 'donut clock footnote needs Type.meta');
  assert.ok(clock.includes('>{trailingLabel}</Text>'), 'donut card must render the trailingLabel footnote');
});

test('Insights: Month Outlook header carries a Calendar month Type.meta footnote', () => {
  const at = outlookSrc.indexOf('Month outlook ·');
  assert.ok(at > -1, 'Month outlook title not found in InsightsMonthOutlook.tsx');
  const region = outlookSrc.slice(at, at + 500);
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
  const legend = donutSlice('rows.map((row)', 2600);
  assert.match(legend, /accessibilityState=\{\{ selected: isSelected \}\}/, 'legend row must expose selected state');
  assert.ok(
    legend.includes('`${formatPaise(row.amountPaise)} · ${row.pct}%`'),
    'legend amount+% must render inside the legend row',
  );
});

test('Insights: donut centre total sits in a polite live region', () => {
  const centre = donutSlice('styles.donutCenter', 220);
  assert.match(centre, /accessibilityLiveRegion="polite"/);
});

test('Insights: donut empty CTA scans SMS inbox via the checkup route', () => {
  const empty = donutSlice('No expenses logged yet', 700);
  assert.ok(empty.includes('actionLabel="Scan SMS inbox"'), 'empty CTA label must be Scan SMS inbox');
  assert.ok(empty.includes('onAction={onScanPress}'), 'empty CTA must delegate to the parent scan handler');
  assert.ok(!empty.includes('Go to Pulse'), 'empty CTA must not route to Pulse');
  assert.ok(src.includes("'/settings-sms-checkup'"), 'parent scan handler must route to the SMS checkup');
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
  assert.ok(!donutSrc.includes('theme.ringColors'), 'donut card must not read ringColors by rank');
  const uses = src.split('getCategoryColor(cat, theme.ringColors)').length - 1;
  assert.ok(uses >= 1, `expected parent donut-row category-colour use, found ${uses}`);
  assert.ok(
    src.includes("import { getCategoryColor } from '../../src/utils/categoryColors';"),
    'getCategoryColor import missing',
  );
  assert.ok(donutSrc.includes('row.color'), 'donut card must paint slices/legend from precomputed row colours');
});
