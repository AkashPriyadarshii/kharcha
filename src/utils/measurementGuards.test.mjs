// Measurement guardrails (memo 05-measurement-proof.md §4/§7), node-runnable
// today — no device, no new deps. These lock CURRENT state as ratchets
// (constraint-driven-development: "measure and hold" over invented targets):
// they pass on the tree they were measured on and fail only on regression.
// Tightening a budget is silent-OK; raising one needs an exceptions row
// (owner + expiry), per memo 05 "guard-the-bar" rule.
//
// Run: node --test src/utils/measurementGuards.test.mjs
// Budgets measured 2026-12-11 on commit 7fc723c (feat/100x-measurement-guards).
//
// G6 (bundle-size) is deliberately NOT a test here: it needs an export build
// (minutes) and belongs in a nightly/manual CI job, not the fast matrix.
// Baseline command (first run establishes B; no MB number is claimed until
// it has run — memo 05 G6):
//   npx expo export --platform android --output-dir $env:RUNNER_TEMP\dist
// then sum bytes of dist/**/*.js + *.hbc; thereafter FAIL if bundle > B.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { SETTINGS_REGISTRY } from './settingsSearch.ts';

// --- G1: feature-preservation floor (memo 05 §4 G1, §6 anti-gaming) --------
// Blocking invariant against winning task-time metrics by deleting features:
// the registry may only grow. A legitimate rename must update the frozen
// list below in the same PR (loud, intended). Note: settingsSearch.test.mjs
// currently asserts length === 49; that assert must be relaxed to >= 49 in
// the same PR as the first legitimate registry addition, or it (not this
// test) will false-fail on the add. Not edited here — out of slice scope.
const FROZEN_REGISTRY_IDS = [
  'edit-name', 'notification-listener', 'scan-30d-sms', 'sms-checkup',
  'capture-status', 'unrecognized-messages', 'smart-rules', 'monthly-budget',
  'appearance', 'stealth-mode', 'haptic-feedback', 'biometric-app-lock',
  'burst-alerts', 'late-night-alerts', 'weekly-spike-alerts', 'number-format',
  'date-format', 'app-lock-timeout', 'export-csv', 'backup-json',
  'encrypted-backup', 'restore-encrypted-backup', 'backup-reminder',
  'restore-json', 'import-csv', 'import-statement', 'privacy-data-policy',
  'wipe-local-data', 'copy-diagnostics', 'built-by', 'report-an-issue',
  'email-the-developer', 'support-this-project', 'website', 'source-code',
  'open-source-licenses', 'last-backup', 'accounts', 'net-worth', 'categories',
  'learned-categories', 'review-inbox', 'period-reviews', 'share-card',
  'spending-calendar', 'plan', 'split', 'insights', 'achievements',
];
// Measured 2026-12-11 @ 7fc723c: SETTINGS_REGISTRY.length === 49, and the
// 49 `id:` literals in settingsSearch.ts are exactly the frozen list above.

test('G1 registry preservation: SETTINGS_REGISTRY keeps >= 49 entries (additions allowed)', () => {
  assert.ok(
    SETTINGS_REGISTRY.length >= 49,
    `SETTINGS_REGISTRY.length = ${SETTINGS_REGISTRY.length} (< 49 floor). ` +
      'A feature was deleted or the registry shrank; restoring entries is the fix, ' +
      'raising this floor needs an exceptions row (owner+expiry, memo 05 G1).',
  );
});

test('G1 registry preservation: all 49 frozen ids still present (no delete+add swap)', () => {
  const present = new Set(SETTINGS_REGISTRY.map((e) => e.id));
  const missing = FROZEN_REGISTRY_IDS.filter((id) => !present.has(id));
  assert.deepEqual(
    missing,
    [],
    `frozen registry ids missing: ${missing.join(', ')}. ` +
      'Delete+add swaps are gaming (memo 05 §6); an intentional rename updates FROZEN_REGISTRY_IDS in the same PR.',
  );
});

// --- Selector ratchet (memo 01 guardrail 3 / lever L2; task item 1) --------
// Whole-array subscription `useKharchaStore((s) => s.transactions)` re-renders
// the subscriber on every transactions-array identity change even when only
// `.length` is read. Comment-stripped source scan.
// Scope: the two files memo 01 L2 names. Measured 2026-12-11 @ 7fc723c:
//   ProfileSettingsSections.tsx:114  1 site (uses .length only)
//   EncryptedBackupSheet.tsx:67      1 site (uses .length only)
// Budget 2 locks today; the performance wave (L2: `(s) => s.transactions.length`)
// must ratchet this to 0 when it lands — see the skipped strict test below.
// Census command (PowerShell, repo root):
//   Select-String -Path src/components/ProfileSettingsSections.tsx,src/components/EncryptedBackupSheet.tsx -Pattern 'useKharchaStore\(\(s\) => s\.transactions\)'
const WHOLE_TRANSACTIONS_FILES = [
  ['src/components/ProfileSettingsSections.tsx', '../components/ProfileSettingsSections.tsx'],
  ['src/components/EncryptedBackupSheet.tsx', '../components/EncryptedBackupSheet.tsx'],
];
const WHOLE_TRANSACTIONS_BUDGET = 2;

function stripComments(source) {
  return source
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/[^\n]*/g, '');
}

function wholeTransactionsSelectorCount(source) {
  const clean = stripComments(source);
  const pattern =
    /useKharchaStore\s*\(\s*\(?\s*[A-Za-z_$][\w$]*\s*\)?\s*=>\s*[A-Za-z_$][\w$]*\.transactions\b/g;
  return [...clean.matchAll(pattern)].length;
}

test('selector ratchet: whole-array transactions selectors in ProfileSettingsSections + EncryptedBackupSheet <= 2 (measured @ 7fc723c)', () => {
  const perFile = WHOLE_TRANSACTIONS_FILES.map(([label, url]) => {
    const source = readFileSync(new URL(url, import.meta.url), 'utf8');
    return [label, wholeTransactionsSelectorCount(source)];
  });
  const total = perFile.reduce((sum, [, n]) => sum + n, 0);
  assert.ok(
    total <= WHOLE_TRANSACTIONS_BUDGET,
    `whole-array transactions selectors = ${total} (${perFile.map(([f, n]) => `${f}: ${n}`).join(', ')}) ` +
      `> budget ${WHOLE_TRANSACTIONS_BUDGET}. New whole-array subscriptions re-render the subtree on every ` +
      'transactions identity change; subscribe to .length (memo 01 L2) or get an exceptions row.',
  );
});

// BLOCKED on the performance wave (memo 01 lever L2), not this slice: the
// strict zero rule below is RED today (1 site in ProfileSettingsSections.tsx
// @ :114, reading only .length). It is recorded as an explicit skip — never a
// failing test — naming the exact pattern to assert. When L2 lands
// (`(s) => s.transactions.length` in ProfileSettingsSections + Encrypted),
// delete `.skip`, and ratchet WHOLE_TRANSACTIONS_BUDGET above to 0.
test.skip('strict (blocked: performance wave L2): ProfileSettingsSections subscribes no whole transactions array', () => {
  const source = readFileSync(
    new URL('../components/ProfileSettingsSections.tsx', import.meta.url),
    'utf8',
  );
  assert.equal(
    wholeTransactionsSelectorCount(source),
    0,
    'ProfileSettingsSections.tsx must not match useKharchaStore((s) => s.transactions); ' +
      'use (s) => s.transactions.length when only the count is read (memo 01 L2).',
  );
});

// Bare whole-store subscription (no selector) re-renders on ANY store change.
// Measured 2026-12-11 @ 7fc723c: 0 in every Profile-scope file below (and 0
// repo-wide in app/+src). Budget 0 — clean today, so the ratchet is the floor.
const PROFILE_SCOPE_FILES = [
  ['app/profile.tsx', '../../app/profile.tsx'],
  ['src/components/ProfileSettingsSections.tsx', '../components/ProfileSettingsSections.tsx'],
  ['src/components/EncryptedBackupSheet.tsx', '../components/EncryptedBackupSheet.tsx'],
  ['src/components/ExportDialog.tsx', '../components/ExportDialog.tsx'],
  ['src/components/AppearancePicker.tsx', '../components/AppearancePicker.tsx'],
  ['src/components/ProfileAboutSection.tsx', '../components/ProfileAboutSection.tsx'],
];

test('selector ratchet: no bare useKharchaStore() whole-store subscriptions in Profile scope (budget 0, measured @ 7fc723c)', () => {
  const problems = [];
  for (const [label, url] of PROFILE_SCOPE_FILES) {
    const clean = stripComments(readFileSync(new URL(url, import.meta.url), 'utf8'));
    const hits = [...clean.matchAll(/useKharchaStore\s*\(\s*\)/g)];
    if (hits.length > 0) {
      problems.push(`${label}: ${hits.length} bare useKharchaStore() subscription(s)`);
    }
  }
  assert.deepEqual(
    problems,
    [],
    `bare whole-store subscriptions found:\n${problems.join('\n')}\n` +
      'Subscribe with a granular selector (memo 01 selector audit); budget is 0, measured clean @ 7fc723c.',
  );
});
