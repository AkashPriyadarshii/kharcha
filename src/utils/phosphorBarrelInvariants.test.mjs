// Phosphor barrel ban (v1.6.0 perf Wave 1): value imports must come
// from per-icon deep paths (phosphor-react-native/src/icons/<Name>),
// never the package barrel, which re-exports all 1,512 icons and
// inflates Hermes parse/bundle. Type-only imports from the barrel
// are erased at runtime and stay allowed.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));

function* walk(dir) {
  for (const ent of readdirSync(dir, { withFileTypes: true })) {
    if (ent.name === 'node_modules' || ent.name === 'generated') continue;
    const full = path.join(dir, ent.name);
    if (ent.isDirectory()) yield* walk(full);
    else if (ent.name.endsWith('.ts') || ent.name.endsWith('.tsx')) yield full;
  }
}

test('no phosphor barrel value imports', () => {
  const offenders = [];
  for (const dir of ['app', 'src']) {
    for (const full of walk(path.join(root, dir))) {
      const src = readFileSync(full, 'utf8');
      const stripped = src.replace(/import\s+type\s*\{[^}]*\}\s*from\s*['"]phosphor-react-native['"];?/g, '');
      if (/from\s*['"]phosphor-react-native['"]/.test(stripped)) {
        offenders.push(path.relative(root, full));
      }
    }
  }
  assert.deepEqual(offenders, []);
});
