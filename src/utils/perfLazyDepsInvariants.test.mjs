// Perf Wave 1b invariants: heavy deps stay lazily evaluated and the
// release Gradle props are set via config plugin (never hand-edited
// generated android/). SheetJS xlsx (~882KB) must not be a top-level
// import in statementSheetPick; shrinkResources/GIF/WebP props must be
// applied idempotently by plugins/withPerfGradleProps.js.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';

const root = fileURLToPath(new URL('../../', import.meta.url));
const R = (rel) => readFileSync(path.join(root, rel), 'utf8');

test('xlsx is lazily imported, not top-level imported', () => {
  const src = R('src/utils/statementSheetPick.ts');
  assert.doesNotMatch(src, /^\s*import\s+\*\s+as\s+XLSX\s+from\s+'xlsx';/m);
  assert.match(src, /await import\('xlsx'\)/);
  assert.match(src, /export async function listXlsxSheetCandidates/);
});

test('perf gradle props plugin replaces + appends idempotently', () => {
  const require = createRequire(import.meta.url);
  const plugin = require(path.join(root, 'plugins/withPerfGradleProps.js'));
  assert.equal(typeof plugin, 'function');
  const before = 'expo.gif.enabled=true\nexpo.webp.enabled=true\norg.gradle.jvmargs=-Xmx2048m\n';
  const once = plugin.applyPerfGradleProps(before);
  assert.match(once, /^expo\.gif\.enabled=false$/m);
  assert.match(once, /^expo\.webp\.enabled=false$/m);
  assert.match(once, /^android\.enableShrinkResourcesInReleaseBuilds=true$/m);
  assert.match(once, /^org\.gradle\.jvmargs=-Xmx2048m$/m);
  assert.equal((once.match(/expo\.gif\.enabled=/g) || []).length, 1);
  assert.equal(plugin.applyPerfGradleProps(once), once);
});

test('app.json registers the perf gradle props plugin', () => {
  const appJson = JSON.parse(R('app.json'));
  assert.ok(appJson.expo.plugins.includes('./plugins/withPerfGradleProps'));
});
