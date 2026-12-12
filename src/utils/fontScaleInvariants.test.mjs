// Font-scaling invariants (POV3-H4/M1, POV1-P9/P16): RN Text must not opt out
// of system font scaling via adjustsFontSizeToFit/minimumFontScale — at large
// font scale those props shrink glyphs instead of letting layout wrap/truncate.
// Scans every app/**/*.tsx + src/**/*.tsx (recursive walk) so a 0-hit claim is
// earned, not scoped to a hand-picked file list.
// Lock presets: the 5-up lock-timeout row rendered in profile.tsx through the
// shared OptionRadioGroup (AppearancePicker.tsx) must wrap instead of squeezing
// columns (~43dp at 320dp): profile passes flexWrap:'wrap' + a >=64dp chip
// minWidth, and OptionRadioGroup applies both props to its row/chip styles.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));

function walkTsx(dir, out = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    if (entry.isDirectory()) walkTsx(full, out);
    else if (entry.isFile() && entry.name.endsWith('.tsx')) out.push(full);
  }
  return out;
}

const tsxFiles = [...walkTsx(join(root, 'app')), ...walkTsx(join(root, 'src'))].sort();
const rel = (p) => relative(root, p).split('\\').join('/');

function occurrences(needle) {
  const hits = [];
  for (const file of tsxFiles) {
    const lines = readFileSync(file, 'utf8').split(/\r?\n/);
    lines.forEach((line, i) => {
      if (line.includes(needle)) hits.push(`${rel(file)}:${i + 1}: ${needle}`);
    });
  }
  return hits;
}

test('font-scale: zero adjustsFontSizeToFit in app/src tsx', () => {
  assert.ok(tsxFiles.length > 0, 'no tsx files scanned — walk is broken');
  const hits = occurrences('adjustsFontSizeToFit');
  assert.deepEqual(hits, [], `adjustsFontSizeToFit opt-outs remain:\n${hits.join('\n')}`);
});

test('font-scale: zero minimumFontScale in app/src tsx', () => {
  const hits = occurrences('minimumFontScale');
  assert.deepEqual(hits, [], `minimumFontScale opt-outs remain:\n${hits.join('\n')}`);
});

const profile = readFileSync(join(root, 'app/profile.tsx'), 'utf8');
const ap = readFileSync(join(root, 'src/components/AppearancePicker.tsx'), 'utf8');

function styleBlock(src, name) {
  const m = src.match(new RegExp(`\\b${name}:\\s*\\{([^}]*)\\}`));
  return m ? m[1] : null;
}

test('font-scale: lock-preset row wraps with >=64dp chips (profile -> OptionRadioGroup)', () => {
  const group = styleBlock(profile, 'lockPresetOptions');
  assert.ok(group, 'profile.tsx: lockPresetOptions style block missing');
  assert.match(group, /flexWrap:\s*'wrap'/, 'profile.tsx lock-preset row does not wrap (flexWrap: wrap missing)');

  const chip = styleBlock(profile, 'lockPresetOption');
  assert.ok(chip, 'profile.tsx: lockPresetOption style block missing');
  const minWidth = chip.match(/\bminWidth:\s*(\d+(?:\.\d+)?)/);
  assert.ok(minWidth, 'profile.tsx lock-preset chip has no minWidth');
  assert.ok(Number(minWidth[1]) >= 64, `profile.tsx lock-preset chip minWidth ${minWidth[1]} < 64`);

  // The lock-timeout call site (not just some style block) passes both props.
  const i = profile.indexOf('LOCK_TIMEOUT_PRESETS.map');
  assert.ok(i > 0, 'profile.tsx: lock-timeout OptionRadioGroup call site not found');
  const callSite = profile.slice(i, i + 600);
  assert.match(callSite, /style=\{styles\.lockPresetOptions\}/, 'lock-timeout call site does not pass the wrap style');
  assert.match(
    callSite,
    /optionWrapStyle=\{styles\.lockPresetOption\}/,
    'lock-timeout call site does not pass the chip minWidth style',
  );

  // OptionRadioGroup merges both props onto the shared row/chip styles.
  assert.match(ap, /style=\{\[styles\.options,\s*style\]\}/, 'AppearancePicker: radiogroup View does not merge the style prop');
  assert.match(
    ap,
    /containerStyle=\{\[styles\.optionWrap,\s*optionWrapStyle\]\}/,
    'AppearancePicker: chip wrapper does not merge optionWrapStyle',
  );
});
