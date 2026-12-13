#!/usr/bin/env node
// Generates src/generated/notices.ts from direct production dependencies.
// Deterministic: sorted names, normalized line endings. No runtime network.
import { readFileSync, writeFileSync, mkdirSync, existsSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = join(dirname(fileURLToPath(import.meta.url)), '..');
const outPath = join(rootDir, 'src/generated/notices.ts');
const checkOnly = process.argv.includes('--check');

function licenseLabel(pkg) {
  const lic = pkg.license;
  if (typeof lic === 'string' && lic.trim()) return lic.trim();
  if (lic && typeof lic === 'object' && typeof lic.type === 'string') return lic.type.trim();
  if (Array.isArray(pkg.licenses) && pkg.licenses.length > 0) {
    return pkg.licenses
      .map((l) => (typeof l === 'string' ? l : l && l.type) || '')
      .filter(Boolean)
      .join(' OR ');
  }
  return 'SEE PACKAGE';
}

// Packages that ship no LICENSE file in the npm tarball: verified upstream text.
const FALLBACK_LICENSE_TEXT = {
  'react-native-quick-crypto': `MIT License

Copyright (c) 2023-present Margelo

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.`,
  'expo-router': `The MIT License (MIT)

Copyright (c) 2015-present 650 Industries, Inc. (aka Expo)

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.`,
};

// Last resort for packages shipping no LICENSE file: synthesize from the
// declared license (string or {type,url} via licenseLabel) + repository URL.
function synthesizedLicenseText(name, pkg, label) {
  if (!label || label === 'SEE PACKAGE') return '';
  const repoRaw =
    typeof pkg.repository === 'string'
      ? pkg.repository
      : pkg.repository && typeof pkg.repository.url === 'string'
        ? pkg.repository.url
        : '';
  const repo = repoRaw.replace(/^git\+/, '').replace(/\.git$/, '');
  const licenseUrl =
    pkg.license && typeof pkg.license === 'object' && typeof pkg.license.url === 'string'
      ? pkg.license.url
      : '';
  const ref = licenseUrl || repo;
  const lines = [
    `${label} License`,
    '',
    `${name} is licensed under ${label}. See the package's LICENSE file / repository for full text.`,
  ];
  if (ref) lines.push('', ref);
  return lines.join('\n');
}

function licenseText(pkgDir) {
  const candidates = readdirSync(pkgDir).filter((f) =>
    /^licen[cs]e(\.(txt|md))?$/i.test(f)
  );
  candidates.sort();
  if (candidates.length === 0) return '';
  return readFileSync(join(pkgDir, candidates[0]), 'utf8').replace(/\r\n/g, '\n').trim();
}

// Non-direct packages that still ship in the production runtime closure
// (their MIT texts must appear in OSS notices):
// - react-native-quick-base64: transitive via react-native-quick-crypto
//   (@craftzdog/react-native-buffer). Was a direct dep until v1.0.6.
const TRANSITIVE_RUNTIME_NOTICES = ['react-native-quick-base64'];

function main() {
  const manifest = JSON.parse(readFileSync(join(rootDir, 'package.json'), 'utf8'));
  const names = [...new Set([...Object.keys(manifest.dependencies || {}), ...TRANSITIVE_RUNTIME_NOTICES])].sort();
  const notices = names.map((name) => {
    const pkgDir = join(rootDir, 'node_modules', name);
    const pkg = JSON.parse(readFileSync(join(pkgDir, 'package.json'), 'utf8'));
    const label = licenseLabel(pkg);
    const text =
      licenseText(pkgDir) ||
      FALLBACK_LICENSE_TEXT[name] ||
      synthesizedLicenseText(name, pkg, label) ||
      '';
    if (!text) {
      throw new Error(
        `No license text found for ${name} and no fallback registered. Add verified upstream text to FALLBACK_LICENSE_TEXT in scripts/generate-notices.mjs.`
      );
    }
    return {
      name,
      version: typeof pkg.version === 'string' ? pkg.version : '',
      license: label,
      text,
    };
  });
  const content =
    '// Generated by scripts/generate-notices.mjs — do not edit by hand.\n' +
    '// Regenerate with: npm run notices\n\n' +
    'export interface OssNotice {\n' +
    '  name: string;\n' +
    '  version: string;\n' +
    '  license: string;\n' +
    '  text: string;\n' +
    '}\n\n' +
    `export const OSS_NOTICES: OssNotice[] = ${JSON.stringify(notices, null, 2)};\n`;

  if (checkOnly) {
    const existing = existsSync(outPath) ? readFileSync(outPath, 'utf8') : null;
    if (existing !== content) {
      console.error('notices.ts is out of date. Run: npm run notices');
      process.exit(1);
    }
    console.log(`notices.ts up to date (${notices.length} packages)`);
    return;
  }
  mkdirSync(dirname(outPath), { recursive: true });
  writeFileSync(outPath, content, 'utf8');
  console.log(`wrote ${outPath} (${notices.length} packages)`);
}

main();
