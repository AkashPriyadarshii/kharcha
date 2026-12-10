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
    'Scan 30d SMS',
    'Unrecognized SMS',
    'Monthly Budget',
    'Appearance',
    'Stealth Mode',
    'Haptic Feedback',
    'Biometric App Lock',
    'Export CSV',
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

test('ids are unique and kebab-case', () => {
  const ids = SETTINGS_REGISTRY.map((e) => e.id);
  assert.equal(new Set(ids).size, ids.length);
  for (const id of ids) assert.match(id, /^[a-z0-9]+(-[a-z0-9]+)*$/);
});

test('every entry has keywords array and string section', () => {
  for (const e of SETTINGS_REGISTRY) {
    assert.ok(Array.isArray(e.keywords));
    assert.equal(typeof e.section, 'string');
    assert.ok(e.section.length > 0);
  }
});
