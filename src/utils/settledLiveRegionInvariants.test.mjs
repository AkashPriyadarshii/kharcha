// Wave C C5 (a11y A2): ONE polite settled-value live region each on
// Pulse (safe-to-spend settled amount) and Ledger (visible count),
// Text-form (RN 0.88 View-flattening #59329 — View-form regions can be
// flattened away and never announce). No rolling-digit chatter: the
// Pulse region binds the settled paise value, never RollingCurrencyText.
// Static-scan limits: proves props/bindings exist, not TalkBack audibility.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const pulse = R('../../app/(tabs)/index.tsx');
const ledger = R('../../app/(tabs)/ledger.tsx');

test('C5: Pulse has a Text-form polite live region bound to the settled amount', () => {
  const m = pulse.match(/<Text[\s\S]{0,400}?accessibilityLiveRegion="polite"[\s\S]{0,400}?>/);
  assert.ok(m, 'Pulse has no Text-form polite live region');
  const windowText = pulse.slice(Math.max(0, pulse.indexOf('accessibilityLiveRegion="polite"') - 200), pulse.indexOf('accessibilityLiveRegion="polite"') + 600);
  assert.match(windowText, /heroAmountPaise|safeToSpend/, 'Pulse live region is not bound to the settled safe-to-spend value');
  assert.doesNotMatch(windowText, /RollingCurrencyText/, 'Pulse live region wraps the rolling text (digit chatter)');
});

test('C5: Ledger visible count Text is a polite live region (settled per commit)', () => {
  const i = ledger.indexOf('transaction${filtered.length === 1');
  assert.ok(i > 0, 'Ledger count text not found');
  const windowText = ledger.slice(Math.max(0, i - 500), i + 200);
  assert.match(windowText, /accessibilityLiveRegion="polite"/, 'Ledger count Text has no polite live region');
});

test('C5: no assertive live regions on Pulse/Ledger (polite only)', () => {
  assert.doesNotMatch(pulse, /accessibilityLiveRegion="assertive"/, 'Pulse gained an assertive region');
  assert.doesNotMatch(ledger, /accessibilityLiveRegion="assertive"/, 'Ledger gained an assertive region');
});
