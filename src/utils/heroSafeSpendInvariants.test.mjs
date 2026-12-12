// Machine-checkable invariants for the Pulse hero (node-runnable source
// scans). Safe-to-spend is the hero big figure when the oracle has a
// value; remaining/limit stay visible as a sub-line; the standalone pill
// becomes a "Why this amount?" breakdown affordance instead of repeating
// the hero amount; and the Recent empty-state CTA routes to SMS capture
// repair instead of manual add.
//
// Static-scan limits: these prove the copy, derivation and routes exist
// in source, not the rendered layout on device.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const home = R('../../app/(tabs)/index.tsx');

function sliceBetween(src, startAnchor, endAnchor) {
  const start = src.indexOf(startAnchor);
  assert.ok(start >= 0, `anchor not found: ${startAnchor}`);
  const end = src.indexOf(endAnchor, start + startAnchor.length);
  assert.ok(end > start, `end anchor not found after: ${startAnchor}`);
  return src.slice(start, end);
}

const heroCase = () => sliceBetween(home, "case 'hero':", "case 'safeToSpend':");
const safePillCase = () => sliceBetween(home, "case 'safeToSpend':", "case 'reviewBanner':");
const recentCase = () => sliceBetween(home, "case 'recent':", "case 'activity':");
const heroA11y = () =>
  sliceBetween(home, 'const heroAccessibilityLabel', 'const handleEditTx');

test('Pulse hero: big figure is Safe to spend (stealth-masked) when safeToSpend exists', () => {
  const hero = heroCase();
  assert.ok(
    home.includes('const heroParts = safeToSpend ? splitRupeeParts(safeToSpend.amountPaise) : parts;'),
    'hero big figure must derive from safeToSpend.amountPaise via splitRupeeParts, falling back to remaining parts',
  );
  assert.ok(
    hero.includes("{safeToSpend ? 'Safe to spend' : remaining < 0 ? 'Above monthly target' : 'Remaining this month'}"),
    'hero kicker must label the big figure "Safe to spend" when safeToSpend exists',
  );
  assert.ok(
    hero.includes("stealth ? '₹•••••' : heroParts.main"),
    'hero big figure must stay stealth-masked like the old pill/hero',
  );
  assert.ok(hero.includes('{heroParts.paise}'), 'hero big figure must render heroParts.paise');
});

test('Pulse hero: sub-line shows remaining/limit when safe-to-spend leads', () => {
  const hero = heroCase();
  const snippet =
    "{`${remaining < 0 ? 'Above monthly target' : 'Remaining this month'} ${stealth ? '••••' : formatPaise(Math.abs(remaining))} · ${stealth ? '••••' : formatPaise(monthlyLimitPaise)} limit`}";
  assert.ok(hero.includes(snippet), 'hero sub-line must show remaining · limit (stealth-masked)');
  assert.ok(
    hero.includes('{safeToSpend ? ('),
    'hero remaining/limit sub-line must render only when safeToSpend leads the hero',
  );
});

test('Pulse hero: accessibility label announces safe-to-spend AND remaining', () => {
  const a11y = heroA11y();
  assert.ok(
    a11y.includes('Safe to spend ${formatPaise(safeToSpend.amountPaise)}'),
    'hero a11y label must announce the safe-to-spend amount',
  );
  assert.ok(
    a11y.includes("${remaining < 0 ? 'above monthly target' : 'remaining this month'} ${formatPaise(Math.abs(remaining))}"),
    'hero a11y label must announce remaining this month amount',
  );
  assert.ok(
    a11y.includes('of ${formatPaise(monthlyLimitPaise)} limit'),
    'hero a11y label must announce the monthly limit',
  );
});

test('Pulse hero: preserved behaviour (budget tap, meter pct, partial est.)', () => {
  const hero = heroCase();
  assert.ok(hero.includes("setSheet({ kind: 'budget' })"), 'hero tap must still open the budget sheet');
  assert.ok(hero.includes('progress={pct / 100}'), 'hero meter must still use pct of monthly budget');
  assert.ok(
    hero.includes('safeToSpend?.partial') && hero.includes('> est.</Text>'),
    'hero must show the "est." suffix when safeToSpend.partial',
  );
});

test('Pulse safe pill: no longer renders the amount; it is a "Why this amount?" affordance', () => {
  const pill = safePillCase();
  assert.ok(pill.includes('Why this amount?'), 'pill must render "Why this amount?" copy');
  assert.ok(
    !pill.includes('formatPaise(safeToSpend.amountPaise)'),
    'pill must not render/announce the safe-to-spend amount again (hero owns it)',
  );
  assert.ok(pill.includes('setShowSafeSheet(true)'), 'pill must still open the safe-to-spend sheet');
  // Equation/breakdown subtext comes from existing cappedBy only — no invented numbers.
  assert.ok(home.includes("'After bills due this month'"), 'pill subtext must explain the bills cap');
  assert.ok(home.includes("'Limited by your monthly limit'"), 'pill subtext must explain the limit cap');
  assert.ok(home.includes("'Limited by your balance'"), 'pill subtext must explain the balance cap');
});

test('Pulse Recent empty state: CTA routes to SMS check-up, manual add stays in subtitle', () => {
  const recent = recentCase();
  assert.ok(recent.includes('actionLabel="Scan SMS inbox"'), 'Recent empty CTA must be "Scan SMS inbox"');
  assert.ok(
    recent.includes("router.push('/settings-sms-checkup')"),
    'Recent empty CTA must route to /settings-sms-checkup',
  );
  assert.ok(
    recent.includes('tap + to add one manually'),
    'Recent empty subtitle must keep the manual-add mention (no secondary action in ExpressiveEmptyState)',
  );
  assert.ok(!recent.includes('actionLabel="Add expense"'), 'Recent empty primary CTA must no longer be manual Add');
});
