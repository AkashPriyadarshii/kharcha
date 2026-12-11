// Contract tests for settings-search coverage (RED-first; builder briefed
// on the same contract). These tests pin the target state, not the current
// snapshot: most should FAIL until the builder lands rowId on
// SettingsEntry, the seven new registry entries, row-level
// registerSectionOffset calls, the danger-zone anchor for wipe, and the
// removal of the Planning browse link group.
//
// Contract interpretations (documented because the brief leaves them open):
// - rowId lives on the SettingsEntry itself ("SettingsEntry gains optional
//   rowId"). rowIdOf() also accepts action.rowId as a fallback so a builder
//   placement choice does not produce a false RED here, but entry-level is
//   the expected shape (existing tests deep-equal the action objects).
// - For the seven new entries the brief gives the registry `section`
//   label (Alerts/Formats/Preferences/Identity). Their sectionId anchors
//   are inferred from the already-registered anchors on the merged screen:
//   alerts, formats, preferences, identity.
// - 'appearance' is a composite anchor today: 'appearance-relative' +
//   'preferences-card' are registered and summed. A direct 'appearance'
//   registration OR that composite pair both count as registering the
//   rowId 'appearance'. Its sectionId is not asserted (contract silent;
//   the existing anchor test in settingsSearch.test.mjs pins it).
// - "All About entries" is the explicit id list below (the sectionId
//   'about' entries in the registry), not a dynamic section-name match.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { SETTINGS_REGISTRY, searchSettings } from './settingsSearch.ts';

const byId = new Map(SETTINGS_REGISTRY.map((e) => [e.id, e]));
const rowIdOf = (entry) => entry?.rowId ?? entry?.action?.rowId;

const profileSource = readFileSync(new URL('../../app/profile.tsx', import.meta.url), 'utf8');
const sectionsSource = readFileSync(
  new URL('../components/ProfileSettingsSections.tsx', import.meta.url),
  'utf8',
);
const profileSources = `${profileSource}\n${sectionsSource}`;

// Ids whose registerSectionOffset() argument can be resolved statically:
// a string literal, a scalar literal const, a const object member, a
// const array index, or a const object/array indexed by a dynamic key
// (all quoted values of that const are credited). This matches the
// contract's "literal rowId strings appear in registerSectionOffset(...)
// calls (or a literal constant)". Additionally, a rowId declared as a
// `rowId: '<id>'` property literal in these sources counts as registered
// when a registerSectionOffset(... .rowId ...) call exists (the mapped-row
// shape: rows rendered from a data array register their declared rowId).
// Limit: that last check is a static proxy — it cannot prove every
// declared row is actually rendered/measured at runtime.
function registeredOffsetIds(source) {
  const scalarConsts = new Map();
  for (const m of source.matchAll(
    /\b(?:const|let|var)\s+([A-Za-z_$][\w$]*)\s*(?::[^=;]+)?=\s*(['"])([^'"]+)\2/g,
  )) {
    scalarConsts.set(m[1], m[3]);
  }

  const constDeclBody = (name) => {
    const decl = source.match(
      new RegExp(`\\b(?:const|let|var)\\s+${name}\\s*(?::[^=;]+)?=([\\s\\S]*?);`),
    );
    return decl ? decl[1] : null;
  };

  const ids = new Set();
  const callPattern = /\b(?:onRegisterSectionOffset|registerSectionOffset)(?:\?\.)?\s*\(\s*([^,\n)]+)/g;
  for (const m of source.matchAll(callPattern)) {
    const arg = m[1].trim();
    const literal = arg.match(/^(['"])([^'"]+)\1/);
    if (literal) {
      ids.add(literal[2]);
      continue;
    }
    const member = arg.match(/^([A-Za-z_$][\w$]*)\.([A-Za-z_$][\w$]*)/);
    if (member) {
      const body = constDeclBody(member[1]);
      const prop = body?.match(new RegExp(`\\b${member[2]}\\s*:\\s*(['"])([^'"]+)\\1`));
      if (prop) ids.add(prop[2]);
      continue;
    }
    const indexed = arg.match(/^([A-Za-z_$][\w$]*)\[(\d+)\]/);
    if (indexed) {
      const body = constDeclBody(indexed[1]);
      const values = body ? [...body.matchAll(/(['"])([^'"]+)\1/g)].map((v) => v[2]) : [];
      const value = values[Number(indexed[2])];
      if (value) ids.add(value);
      continue;
    }
    const bracketed = arg.match(/^([A-Za-z_$][\w$]*)\[/);
    if (bracketed) {
      const body = constDeclBody(bracketed[1]);
      if (body) {
        for (const v of body.matchAll(/(['"])([^'"]+)\1/g)) ids.add(v[2]);
      }
      continue;
    }
    const ident = arg.match(/^([A-Za-z_$][\w$]*)/);
    if (ident && scalarConsts.has(ident[1])) ids.add(scalarConsts.get(ident[1]));
  }
  return ids;
}

const registeredIds = registeredOffsetIds(profileSources);

function hasRegistration(id) {
  if (id === 'appearance') {
    return (
      registeredIds.has('appearance') ||
      (registeredIds.has('appearance-relative') && registeredIds.has('preferences-card'))
    );
  }
  return registeredIds.has(id);
}

// Mapped-row shape: a row declared with a `rowId: '<id>'` property in a
// data array and registered via registerSectionOffset(... .rowId ...) in a
// .map render. Static proxy only (see the resolver comment above).
const declaredRowIds = new Set(
  [...profileSources.matchAll(/\browId\s*:\s*(['"])([^'"]+)\1/g)].map((m) => m[2]),
);
const hasMappedRowRegistration = /registerSectionOffset(?:\?\.)?\s*\([^)]*\.rowId\b/.test(
  profileSources,
);
function hasRowRegistration(rowId) {
  return (
    hasRegistration(rowId) || (hasMappedRowRegistration && declaredRowIds.has(rowId))
  );
}

test('registry completeness: every entry titled, every open-settings-section entry has a string rowId', () => {
  const problems = [];
  for (const entry of SETTINGS_REGISTRY) {
    if (typeof entry.title !== 'string' || entry.title.trim().length === 0) {
      problems.push(`${entry.id}: missing/empty title`);
    }
    if (entry.action?.type === 'open-settings-section') {
      const rowId = rowIdOf(entry);
      if (typeof rowId !== 'string' || rowId.trim().length === 0) {
        problems.push(
          `${entry.id}: open-settings-section '${entry.action.sectionId}' has no rowId`,
        );
      }
    }
  }
  assert.deepEqual(
    problems,
    [],
    `registry completeness problems:\n${problems.join('\n')}`,
  );
});

test('contract alias rowIds: export/restore groups, appearance, privacy, wipe/danger-zone, About', () => {
  const expectedRowIds = new Map([
    // Export aliases share the one physical Export row.
    ['export-csv', 'data-export'],
    ['backup-json', 'data-export'],
    ['encrypted-backup', 'data-export'],
    ['backup-reminder', 'data-export'],
    // Restore aliases share the one physical Restore row.
    ['restore-json', 'data-restore'],
    ['restore-encrypted-backup', 'data-restore'],
    ['import-csv', 'data-restore'],
    ['appearance', 'appearance'],
    ['privacy-data-policy', 'data-privacy'],
    ['wipe-local-data', 'wipe-local-data'],
    // Every About entry lands on the single About anchor/row.
    ['copy-diagnostics', 'about'],
    ['built-by', 'about'],
    ['report-an-issue', 'about'],
    ['email-the-developer', 'about'],
    ['support-this-project', 'about'],
    ['website', 'about'],
    ['source-code', 'about'],
    ['open-source-licenses', 'about'],
    ['last-backup', 'about'],
  ]);

  const problems = [];
  for (const [id, expectedRowId] of expectedRowIds) {
    const entry = byId.get(id);
    if (!entry) {
      problems.push(`${id}: registry entry missing (expected rowId '${expectedRowId}')`);
      continue;
    }
    const actual = rowIdOf(entry);
    if (actual !== expectedRowId) {
      problems.push(`${id}: expected rowId '${expectedRowId}', got ${JSON.stringify(actual)}`);
    }
  }

  const wipe = byId.get('wipe-local-data');
  if (wipe && wipe.action?.sectionId !== 'danger-zone') {
    problems.push(
      `wipe-local-data: expected sectionId 'danger-zone', got ${JSON.stringify(wipe.action?.sectionId)}`,
    );
  }
  // appearance sectionId is deliberately NOT asserted here: the contract
  // specifies only its rowId ('appearance' above). The existing anchor
  // test in settingsSearch.test.mjs pins its sectionId separately.

  assert.deepEqual(problems, [], `alias rowId contract mismatches:\n${problems.join('\n')}`);
});

test('new controls registered with exact titles, sections, rowIds and section anchors', () => {
  const expectedNewEntries = [
    { id: 'burst-alerts', title: 'Burst alerts', section: 'Alerts', rowId: 'burst-alerts', sectionId: 'alerts' },
    { id: 'late-night-alerts', title: 'Late-night alerts', section: 'Alerts', rowId: 'late-night-alerts', sectionId: 'alerts' },
    { id: 'weekly-spike-alerts', title: 'Weekly spike alerts', section: 'Alerts', rowId: 'weekly-spike-alerts', sectionId: 'alerts' },
    { id: 'number-format', title: 'Number format', section: 'Formats', rowId: 'number-format', sectionId: 'formats' },
    { id: 'date-format', title: 'Date format', section: 'Formats', rowId: 'date-format', sectionId: 'formats' },
    { id: 'app-lock-timeout', title: 'App lock timeout', section: 'Preferences', rowId: 'app-lock-timeout', sectionId: 'preferences' },
    { id: 'edit-name', title: 'Edit name', section: 'Identity', rowId: 'edit-name', sectionId: 'identity' },
  ];

  const problems = [];
  for (const expected of expectedNewEntries) {
    const entry = byId.get(expected.id);
    if (!entry) {
      problems.push(
        `${expected.id}: missing (expected title '${expected.title}', section '${expected.section}', rowId '${expected.rowId}', sectionId '${expected.sectionId}')`,
      );
      continue;
    }
    if (entry.title !== expected.title) {
      problems.push(`${expected.id}: expected title '${expected.title}', got ${JSON.stringify(entry.title)}`);
    }
    if (entry.section !== expected.section) {
      problems.push(`${expected.id}: expected section '${expected.section}', got ${JSON.stringify(entry.section)}`);
    }
    if (entry.action?.type !== 'open-settings-section') {
      problems.push(`${expected.id}: expected open-settings-section action, got ${JSON.stringify(entry.action)}`);
    } else if (entry.action.sectionId !== expected.sectionId) {
      problems.push(`${expected.id}: expected sectionId '${expected.sectionId}', got ${JSON.stringify(entry.action.sectionId)}`);
    }
    const actualRowId = rowIdOf(entry);
    if (actualRowId !== expected.rowId) {
      problems.push(`${expected.id}: expected rowId '${expected.rowId}', got ${JSON.stringify(actualRowId)}`);
    }
  }

  assert.deepEqual(problems, [], `new-entry contract mismatches:\n${problems.join('\n')}`);
});

test('new controls are searchable by visible-title queries and the lock-timeout synonym query', () => {
  const cases = [
    ['Burst', 'burst-alerts'],
    ['Late-night', 'late-night-alerts'],
    ['Weekly spike', 'weekly-spike-alerts'],
    ['Number format', 'number-format'],
    ['Date format', 'date-format'],
    ['lock timeout', 'app-lock-timeout'],
    ['Edit name', 'edit-name'],
  ];

  const problems = [];
  for (const [query, expectedId] of cases) {
    const foundIds = searchSettings(SETTINGS_REGISTRY, query).map((e) => e.id);
    if (!foundIds.includes(expectedId)) {
      problems.push(
        `search '${query}': expected '${expectedId}' in results, got [${foundIds.join(', ')}]`,
      );
    }
  }
  assert.deepEqual(problems, [], `searchability problems:\n${problems.join('\n')}`);
});

test('existing synonym spot-check still resolves: buzz -> Haptic Feedback', () => {
  const foundIds = searchSettings(SETTINGS_REGISTRY, 'buzz').map((e) => e.id);
  assert.ok(
    foundIds.includes('haptic-feedback'),
    `search 'buzz': expected 'haptic-feedback' in results, got [${foundIds.join(', ')}]`,
  );
});

test('source scan: every open-settings-section entry has a registered section anchor and rowId in the profile sources', () => {
  const problems = [];
  for (const entry of SETTINGS_REGISTRY) {
    if (entry.action?.type !== 'open-settings-section') continue;
    const { sectionId } = entry.action;
    if (!hasRegistration(sectionId)) {
      problems.push(
        `${entry.id}: section anchor '${sectionId}' not registered via registerSectionOffset('...') (or literal const) in app/profile.tsx / ProfileSettingsSections.tsx`,
      );
    }
    const rowId = rowIdOf(entry);
    if (typeof rowId !== 'string' || rowId.trim().length === 0) {
      problems.push(`${entry.id}: no rowId to source-scan (section anchor '${sectionId}')`);
    } else if (!hasRowRegistration(rowId)) {
      problems.push(
        `${entry.id}: rowId '${rowId}' not registered via registerSectionOffset('...') (or literal const) in app/profile.tsx / ProfileSettingsSections.tsx`,
      );
    }
  }
  assert.deepEqual(
    problems,
    [],
    `profile source registration problems (registered ids: ${[...registeredIds].sort().join(', ')}):\n${problems.join('\n')}`,
  );
});

test('phantom check: backup-reminder aliases to the shared data-export row; import-statement remains a route', () => {
  const backupReminder = byId.get('backup-reminder');
  assert.ok(backupReminder, 'backup-reminder registry entry missing');
  assert.equal(
    rowIdOf(backupReminder),
    'data-export',
    `backup-reminder: expected rowId 'data-export' (shared export row, no phantom row), got ${JSON.stringify(rowIdOf(backupReminder))}`,
  );
  assert.ok(
    !registeredIds.has('backup-reminder'),
    "profile sources register a phantom 'backup-reminder' row; the contract lands it on 'data-export'",
  );

  const importStatement = byId.get('import-statement');
  assert.ok(importStatement, 'import-statement registry entry missing');
  assert.deepEqual(importStatement.action, { type: 'route', route: '/import-statement' });
});

test('browse de-duplication: Achievements renders once explicitly and the Planning link-group browse is gone', () => {
  // Heuristic limit: this tracks the current LINK_GROUP_SECTIONS browse
  // mechanism in app/profile.tsx. It catches 'Planning' left in any
  // string-array literal on that screen (the link-group sections list),
  // but a future mechanism that derives the Planning browse group from
  // the registry without a 'Planning' literal would evade the scan;
  // the Achievements count asserts below would then need revisiting.
  const achievementsLabelCount = (profileSource.match(/accessibilityLabel="Achievements"/g) ?? []).length;
  assert.equal(
    achievementsLabelCount,
    1,
    `expected exactly one explicit Achievements browse row (accessibilityLabel="Achievements") in app/profile.tsx, found ${achievementsLabelCount}`,
  );
  const achievementsRouteCount = (profileSource.match(/['"]\/achievements['"]/g) ?? []).length;
  assert.equal(
    achievementsRouteCount,
    1,
    `expected exactly one '/achievements' route push in app/profile.tsx, found ${achievementsRouteCount}`,
  );

  const problems = [];

  const linkGroupMatch = profileSource.match(/LINK_GROUP_SECTIONS\s*=\s*\[([^\]]*)\]/);
  if (linkGroupMatch) {
    const items = [...linkGroupMatch[1].matchAll(/(['"])([^'"]+)\1/g)].map((m) => m[2]);
    if (items.includes('Planning')) {
      problems.push(
        `LINK_GROUP_SECTIONS still contains 'Planning' ([${items.join(', ')}]); Achievements then renders both in the Planning browse group and in the explicit Progress row`,
      );
    }
  }

  const planningArrays = [...profileSource.matchAll(/\[[^\]]*['"]Planning['"][^\]]*\]/g)].map(
    (m) => m[0].replace(/\s+/g, ' '),
  );
  for (const arrayLiteral of planningArrays) {
    problems.push(`app/profile.tsx still has a section-list array containing 'Planning': ${arrayLiteral}`);
  }

  assert.deepEqual(problems, [], `Planning browse-group problems:\n${problems.join('\n')}`);
});
