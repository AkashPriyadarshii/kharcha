// xlsx dependency invariants (CVE-2023-30533 + CVE-2024-22363) — the npm
// registry build is frozen at vulnerable 0.18.5, so the fixed SheetJS CDN
// tarball is pinned by URL and integrity in the lockfile.
// Run: node --test src/utils/xlsxDependencyInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const pkg = JSON.parse(readFileSync(new URL('../../package.json', import.meta.url), 'utf8'));
const lock = JSON.parse(readFileSync(new URL('../../package-lock.json', import.meta.url), 'utf8'));

test('xlsx: package.json pins the fixed SheetJS CDN tarball', () => {
  assert.equal(pkg.dependencies.xlsx, 'https://cdn.sheetjs.com/xlsx-0.20.2/xlsx-0.20.2.tgz');
});

test('xlsx: lockfile resolves the CDN tarball with integrity and a fixed version', () => {
  const entry = lock.packages['node_modules/xlsx'];
  assert.ok(entry, 'lockfile must contain node_modules/xlsx');
  assert.equal(entry.resolved, 'https://cdn.sheetjs.com/xlsx-0.20.2/xlsx-0.20.2.tgz');
  assert.match(entry.integrity ?? '', /^sha512-/);
  const [major, minor] = String(entry.version).split('.').map(Number);
  assert.ok(major > 0 || minor >= 20, `xlsx ${entry.version} must be >= 0.20.2 (CVE-fixed)`);
});

test('xlsx: lockfile still carries @react-native metro/babel peer entries (npm-prune guard)', () => {
  assert.ok(lock.packages['node_modules/@react-native/metro-config'], 'lock missing @react-native/metro-config');
  assert.ok(lock.packages['node_modules/@react-native/babel-preset'], 'lock missing @react-native/babel-preset');
});
