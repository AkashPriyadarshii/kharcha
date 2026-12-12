import test from 'node:test';
import assert from 'node:assert/strict';
import { SETTINGS_REGISTRY, searchSettings } from './settingsSearch.ts';

const entry = (id, title, keywords = [], section = 'App') => ({
  id,
  title,
  keywords,
  section,
  action: { type: 'none' },
});

test('empty query returns all entries in registry order', () => {
  const entries = [entry('a', 'Alpha'), entry('b', 'Beta')];
  assert.deepEqual(searchSettings(entries, '').map((e) => e.id), ['a', 'b']);
  assert.deepEqual(searchSettings(entries, '   ').map((e) => e.id), ['a', 'b']);
  assert.deepEqual(searchSettings(SETTINGS_REGISTRY, '').map((e) => e.id), SETTINGS_REGISTRY.map((e) => e.id));
});

test('prefix outranks contains, then registry order within rank', () => {
  const entries = [
    entry('contains', 'Monthly Budget'),
    entry('prefix-b', 'Budget Plan'),
    entry('prefix-a', 'Budget Settings'),
    entry('keyword', 'Other', ['budget']),
    entry('section', 'Other Thing', [], 'Budget stuff'),
  ];
  assert.deepEqual(
    searchSettings(entries, 'budget').map((e) => e.id),
    ['prefix-b', 'prefix-a', 'contains', 'keyword', 'section'],
  );
});

test('keyword-only match found and outranks section-only match', () => {
  const entries = [
    entry('section', 'Plain', [], 'Privacy'),
    entry('keyword', 'Lock', ['fingerprint']),
  ];
  assert.deepEqual(searchSettings(entries, 'fingerprint').map((e) => e.id), ['keyword']);
  assert.deepEqual(searchSettings(entries, 'lock').map((e) => e.id), ['keyword']);
});

test('multi-token AND: every token must match somewhere combined', () => {
  const entries = [
    entry('both', 'Export CSV', ['download']),
    entry('one', 'Export JSON', []),
    entry('split-match', 'Export', ['csv'], 'Data'),
  ];
  assert.deepEqual(
    searchSettings(entries, 'export csv').map((e) => e.id),
    ['both', 'split-match'],
  );
  assert.deepEqual(searchSettings(entries, 'export download').map((e) => e.id), ['both']);
  assert.deepEqual(searchSettings(entries, 'csv missing'), []);
});

test('no match returns []', () => {
  assert.deepEqual(searchSettings(SETTINGS_REGISTRY, 'zzzqqq'), []);
});

test('case and whitespace insensitivity', () => {
  const a = searchSettings(SETTINGS_REGISTRY, '  BiOmEtRiC   LOCK ');
  assert.deepEqual(a.map((e) => e.id), ['biometric-app-lock']);
  assert.deepEqual(searchSettings(SETTINGS_REGISTRY, 'stealth').map((e) => e.id), ['stealth-mode']);
});

test('registry contains every modal-derived exact title', () => {
  const titles = new Set(SETTINGS_REGISTRY.map((e) => e.title));
  const expected = [
    'Notification Listener',
    'Scan SMS inbox',
    'Unrecognized messages',
    'Monthly Budget',
    'Appearance',
    'Stealth Mode',
    'Haptic Feedback',
    'Biometric App Lock',
    'Export transactions',
    'Backup JSON',
    'Restore JSON',
    'Import CSV',
    'Privacy & Data Policy',
    'Wipe Local Data',
    'Copy diagnostics',
    'Built by',
    'Report an issue',
    'Email the developer',
    'Support this project',
    'Website',
    'Source code',
    'Open-source licenses',
    'Last backup',
  ];
  for (const title of expected) assert.ok(titles.has(title), `missing title: ${title}`);
});

test('registry contains route entries for existing screens', () => {
  const byId = new Map(SETTINGS_REGISTRY.map((e) => [e.id, e]));
  assert.deepEqual(byId.get('accounts')?.action, { type: 'route', route: '/accounts' });
  assert.deepEqual(byId.get('accounts')?.title, 'Accounts');
  assert.deepEqual(byId.get('period-reviews')?.action, { type: 'route', route: '/reviews' });
  assert.deepEqual(byId.get('spending-calendar')?.action, { type: 'route', route: '/calendar' });
  assert.equal(byId.get('split')?.action.type, 'route');
  assert.equal(byId.get('insights')?.action.type, 'route');
  assert.equal(byId.get('period-reviews')?.title, 'Period reviews');
  assert.equal(byId.get('spending-calendar')?.title, 'Spending calendar');
});

test('v1.0.2 navigation targets are correct and complete', () => {
  const titles = SETTINGS_REGISTRY.map((e) => e.title);
  assert.ok(titles.includes('Unrecognized messages'));
  assert.ok(!titles.includes('Unrecognized SMS'));
  assert.equal(titles.filter((t) => t === 'Unrecognized messages').length, 1);
  assert.ok(titles.includes('Export transactions'));
  assert.ok(!titles.includes('Export CSV'));
  assert.ok(titles.includes('Restore encrypted backup'));

  const byId = new Map(SETTINGS_REGISTRY.map((e) => [e.id, e]));
  assert.deepEqual(byId.get('restore-encrypted-backup')?.action, settingsActionForTest('data'));
});

function settingsActionForTest(sectionId) {
  return { type: 'open-settings-section', sectionId };
}

test('ids are unique and kebab-case', () => {
  const ids = SETTINGS_REGISTRY.map((e) => e.id);
  assert.equal(new Set(ids).size, ids.length);
  for (const id of ids) assert.match(id, /^[a-z0-9]+(-[a-z0-9]+)*$/);
});

test('every open-settings-section target is a registered anchor on the merged profile screen', () => {
  // Anchor ids registered on the single /profile ScrollView. Registration
  // sites: app/profile.tsx (identity card, appearance-relative +
  // preferences-card -> computed 'appearance', alerts/formats/progress
  // titles, accounts-categories/planning link groups) and
  // src/components/ProfileSettingsSections.tsx (capture, preferences,
  // data, about labels). Keep this list in sync with those call sites.
  const registeredAnchors = new Set([
    'identity',
    'capture',
    'preferences',
    'appearance',
    'alerts',
    'formats',
    'data',
    'progress',
    'about',
    'danger-zone',
    'accounts-categories',
    'planning',
  ]);
  for (const e of SETTINGS_REGISTRY) {
    if (e.action.type === 'open-settings-section') {
      assert.ok(
        registeredAnchors.has(e.action.sectionId),
        `${e.id} targets unregistered anchor ${e.action.sectionId}`,
      );
    }
  }
  const byId = new Map(SETTINGS_REGISTRY.map((e) => [e.id, e]));
  // Appearance entry now targets the preferences section with the
  // 'appearance' row anchor (rowId), per the merged-profile contract.
  assert.deepEqual(byId.get('appearance')?.action, settingsActionForTest('preferences'));
  assert.equal(byId.get('appearance')?.rowId, 'appearance');
});

test('every entry has keywords array and string section', () => {
  for (const e of SETTINGS_REGISTRY) {
    assert.ok(Array.isArray(e.keywords));
    assert.equal(typeof e.section, 'string');
    assert.ok(e.section.length > 0);
  }
});

test('merged profile: new entries are findable with exact visible titles', () => {
  const byId = new Map(SETTINGS_REGISTRY.map((e) => [e.id, e]));
  assert.equal(byId.get('burst-alerts')?.title, 'Burst alerts');
  assert.equal(byId.get('late-night-alerts')?.title, 'Late-night alerts');
  assert.equal(byId.get('weekly-spike-alerts')?.title, 'Weekly spike alerts');
  assert.equal(byId.get('number-format')?.title, 'Number format');
  assert.equal(byId.get('date-format')?.title, 'Date format');
  assert.equal(byId.get('app-lock-timeout')?.title, 'App lock timeout');
  assert.equal(byId.get('edit-name')?.title, 'Edit name');
  const ids = (q) => searchSettings(SETTINGS_REGISTRY, q).map((e) => e.id);
  assert.ok(ids('burst').includes('burst-alerts'));
  assert.ok(ids('purchase spree').includes('burst-alerts'));
  assert.ok(ids('late night').includes('late-night-alerts'));
  assert.ok(ids('weekly spike').includes('weekly-spike-alerts'));
  assert.ok(ids('currency').includes('number-format'));
  assert.ok(ids('rupee').includes('number-format'));
  assert.ok(ids('number locale').includes('number-format'));
  assert.ok(ids('dmy').includes('date-format'));
  assert.ok(ids('date order').includes('date-format'));
  assert.ok(ids('auto lock').includes('app-lock-timeout'));
  assert.ok(ids('lock timeout').includes('app-lock-timeout'));
  assert.ok(ids('edit name').includes('edit-name'));
  assert.equal(SETTINGS_REGISTRY.length, 49);
});

test('every open-settings-section entry carries a rowId', () => {
  for (const e of SETTINGS_REGISTRY) {
    if (e.action.type === 'open-settings-section') {
      assert.equal(typeof e.rowId, 'string', `${e.id} missing rowId`);
      assert.ok(e.rowId.length > 0, `${e.id} empty rowId`);
    }
  }
});

test('consolidated rowId aliases land on the single browse rows', () => {
  const byId = new Map(SETTINGS_REGISTRY.map((e) => [e.id, e]));
  for (const id of ['export-csv', 'backup-json', 'encrypted-backup', 'backup-reminder']) {
    assert.equal(byId.get(id)?.rowId, 'data-export', id);
  }
  for (const id of ['restore-json', 'restore-encrypted-backup', 'import-csv']) {
    assert.equal(byId.get(id)?.rowId, 'data-restore', id);
  }
  for (const id of [
    'copy-diagnostics',
    'built-by',
    'report-an-issue',
    'email-the-developer',
    'support-this-project',
    'website',
    'source-code',
    'open-source-licenses',
    'last-backup',
  ]) {
    assert.equal(byId.get(id)?.rowId, 'about', id);
  }
  assert.equal(byId.get('privacy-data-policy')?.rowId, 'data-privacy');
  assert.deepEqual(byId.get('wipe-local-data')?.action, settingsActionForTest('danger-zone'));
  assert.equal(byId.get('wipe-local-data')?.rowId, 'wipe-local-data');
  assert.deepEqual(byId.get('appearance')?.action, settingsActionForTest('preferences'));
  assert.equal(byId.get('appearance')?.rowId, 'appearance');
  assert.equal(byId.get('app-lock-timeout')?.rowId, 'app-lock-timeout');
  assert.deepEqual(byId.get('app-lock-timeout')?.action, settingsActionForTest('preferences'));
  assert.equal(byId.get('edit-name')?.rowId, 'edit-name');
  assert.deepEqual(byId.get('edit-name')?.action, settingsActionForTest('identity'));
  assert.equal(byId.get('burst-alerts')?.rowId, 'burst-alerts');
  assert.deepEqual(byId.get('burst-alerts')?.action, settingsActionForTest('alerts'));
  assert.equal(byId.get('number-format')?.rowId, 'number-format');
  assert.deepEqual(byId.get('number-format')?.action, settingsActionForTest('formats'));
  assert.equal(byId.get('import-statement')?.action.type, 'route');
});
