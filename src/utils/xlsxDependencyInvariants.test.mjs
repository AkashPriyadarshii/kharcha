// xlsx dependency invariants (CVE-2023-30533 + CVE-2024-22363) — the npm
// registry build is frozen at vulnerable 0.18.5, so the fixed SheetJS CDN
// tarball is pinned by URL and integrity in the lockfile.
// Run: node --test src/utils/xlsxDependencyInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';

const npmrcPath = new URL('../../.npmrc', import.meta.url);
const pkg = JSON.parse(readFileSync(new URL('../../package.json', import.meta.url), 'utf8'));
const lock = JSON.parse(readFileSync(new URL('../../package-lock.json', import.meta.url), 'utf8'));

test('xlsx: repo .npmrc allows the root remote tarball so plain npm ci works on npm 12', () => {
  assert.ok(existsSync(npmrcPath), 'repo .npmrc missing: plain npm ci fails EALLOWREMOTE on npm 12 deny-default');
  assert.match(readFileSync(npmrcPath, 'utf8'), /^allow-remote=root\s*$/m);
});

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

// Wave A pinned the two @react-native peer entries after a manual npm
// prune dropped them. Wave C's mandated `npx expo install
// expo-share-intent` re-resolved the tree: the current lock carries NO
// dependents on the scoped @react-native/metro-config /
// @react-native/babel-preset packages (verified: zero dependents, npm ls
// empty, `npx expo config` exit 0), so the placeholders legitimately
// vanished instead of being pruned from a dependent. The guard now
// asserts the underlying invariant — no dangling RN metro/babel deps —
// which fails if a future prune drops a package something depends on.
test('xlsx: lockfile has no dangling @react-native metro/babel deps (npm-prune guard)', () => {
  for (const name of ['@react-native/metro-config', '@react-native/babel-preset']) {
    const dependents = Object.entries(lock.packages)
      .filter(([, v]) => v.dependencies && Object.hasOwn(v.dependencies, name))
      .map(([k]) => k);
    for (const dep of dependents) {
      assert.ok(
        lock.packages[`node_modules/${name}`],
        `${dep} depends on ${name} but the lock lacks it (pruned)`,
      );
    }
  }
});
