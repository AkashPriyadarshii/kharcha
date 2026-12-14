// Guardrail tests for theme contrast and known touch targets. These pin
// invariants that already hold today, so they are expected GREEN on first
// run (unlike the RED-first settings-coverage contract in the sibling
// file): their job is to fail loudly if a future token/style edit drops
// below the 4.5:1 / 44pt bars, not to prove new behavior.
//
// Palette values are parsed from src/theme/tokens.ts source text rather
// than imported: tokens.ts imports ./typography (React Native font
// objects), so node cannot import it. The parse is scoped to the
// Palette.dark / Palette.light blocks by locating 'dark:' then 'light:'
// and cutting the light block at the closing '} as const'.
//
// Touch-target audit limits (static, best-effort):
// - Only styles declaring a numeric minHeight are audited; heights
//   derived from padding alone are invisible to this scan.
// - hitSlop compensation only understands the scalar form hitSlop={n}
//   found in the same opening JSX tag (heuristic window: from the last
//   '<Pressable' before the styles.<name> reference to shortly after
//   it). Object/array hitSlop forms read as "no hitSlop" and fail
//   loudly rather than passing silently.
// - PressableScale internals and runtime layout are not inspected.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const tokensSource = readFileSync(new URL('../theme/tokens.ts', import.meta.url), 'utf8');
const profileSource = readFileSync(new URL('../../app/profile.tsx', import.meta.url), 'utf8');
const sectionsSource = readFileSync(
  new URL('../components/ProfileSettingsSections.tsx', import.meta.url),
  'utf8',
);
const pickerSource = readFileSync(
  new URL('../components/AppearancePicker.tsx', import.meta.url),
  'utf8',
);
const settingsRowSource = readFileSync(
  new URL('../components/SettingsRow.tsx', import.meta.url),
  'utf8',
);

const AUDITED_KEYS = [
  'bg',
  'surface1',
  'surface2',
  'surface3',
  'ink',
  'ink2',
  'ink3',
  'accent',
  'accentInk',
  'spendOver',
  'warn',
  'income',
];
const FOREGROUND_KEYS = ['ink', 'ink2', 'ink3', 'accent', 'spendOver', 'warn', 'income'];
const SURFACE_KEYS = ['bg', 'surface1', 'surface2', 'surface3'];

function parsePalette(source) {
  const darkStart = source.indexOf('dark:');
  const lightStart = darkStart >= 0 ? source.indexOf('light:', darkStart) : -1;
  assert.ok(darkStart >= 0 && lightStart > darkStart, 'could not locate Palette dark/light blocks in tokens.ts');
  const lightEndMarker = source.indexOf('} as const', lightStart);
  const segments = {
    dark: source.slice(darkStart, lightStart),
    light: source.slice(lightStart, lightEndMarker >= 0 ? lightEndMarker : undefined),
  };

  const palettes = {};
  for (const [mode, segment] of Object.entries(segments)) {
    palettes[mode] = {};
    for (const key of AUDITED_KEYS) {
      const match = segment.match(new RegExp(`\\b${key}\\s*:\\s*(['"])(#[0-9a-fA-F]{6})\\1`));
      if (match) palettes[mode][key] = match[2];
    }
  }
  return palettes;
}

function relativeLuminance(hex) {
  const channel = (offset) => {
    const c = parseInt(hex.slice(offset, offset + 2), 16) / 255;
    return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  };
  return 0.2126 * channel(1) + 0.7152 * channel(3) + 0.0722 * channel(5);
}

function contrastRatio(hexA, hexB) {
  const lumA = relativeLuminance(hexA);
  const lumB = relativeLuminance(hexB);
  const lighter = Math.max(lumA, lumB);
  const darker = Math.min(lumA, lumB);
  return (lighter + 0.05) / (darker + 0.05);
}

const palettes = parsePalette(tokensSource);

test('Palette hexes parse from tokens.ts for dark and light for every audited key', () => {
  const missing = [];
  for (const mode of ['dark', 'light']) {
    for (const key of AUDITED_KEYS) {
      if (!palettes[mode]?.[key]) missing.push(`${mode}.${key}`);
    }
  }
  assert.deepEqual(missing, [], `missing Palette hex values parsed from tokens.ts: ${missing.join(', ')}`);
});

function contrastTable(mode) {
  const palette = palettes[mode];
  const lines = [];
  const failures = [];
  const check = (fgKey, bgKey) => {
    const fg = palette[fgKey];
    const bg = palette[bgKey];
    const ratio = contrastRatio(fg, bg);
    lines.push(`${mode} ${fgKey} ${fg} on ${bgKey} ${bg} = ${ratio.toFixed(2)}`);
    if (ratio < 4.5) failures.push(`${fgKey} on ${bgKey} = ${ratio.toFixed(2)} (< 4.5)`);
  };
  for (const fgKey of FOREGROUND_KEYS) {
    for (const bgKey of SURFACE_KEYS) check(fgKey, bgKey);
  }
  check('accentInk', 'accent');
  return { lines, failures };
}

test('dark Palette text colors meet WCAG 4.5:1 on bg/surface1/surface2/surface3; accentInk on accent', () => {
  const { lines, failures } = contrastTable('dark');
  assert.deepEqual(
    failures,
    [],
    `dark contrast failures (< 4.5:1):\n${failures.join('\n')}\nfull table:\n${lines.join('\n')}`,
  );
});

test('light Palette text colors meet WCAG 4.5:1 on bg/surface1/surface2/surface3; accentInk on accent', () => {
  const { lines, failures } = contrastTable('light');
  assert.deepEqual(
    failures,
    [],
    `light contrast failures (< 4.5:1):\n${failures.join('\n')}\nfull table:\n${lines.join('\n')}`,
  );
});

// --- Wave C C7 extension: fills, rings, placeholders, glass surfaces -----
// Parses the extra tokens from the same Palette segments: ringColors hex
// list, spendOverInk/warnInk fills, and rgba glass/tint tokens composited
// (alpha-over) the surfaces they actually render on.

function paletteSegment(mode) {
  const darkStart = tokensSource.indexOf('dark:');
  const lightStart = tokensSource.indexOf('light:', darkStart);
  return mode === 'dark'
    ? tokensSource.slice(darkStart, lightStart)
    : tokensSource.slice(lightStart, tokensSource.indexOf('} as const', lightStart));
}

function hexOf(segment, key) {
  const m = segment.match(new RegExp(`\\b${key}\\s*:\\s*(['"])(#[0-9a-fA-F]{6})\\1`));
  assert.ok(m, `token ${key} not found`);
  return m[2];
}

function rgbaOf(segment, key) {
  const m = segment.match(new RegExp(`\\b${key}\\s*:\\s*'rgba\\((\\d+), (\\d+), (\\d+), ([\\d.]+)\\)'`));
  assert.ok(m, `rgba token ${key} not found`);
  return [Number(m[1]), Number(m[2]), Number(m[3]), Number(m[4])];
}

function hexToRgb(hex) {
  return [parseInt(hex.slice(1, 3), 16), parseInt(hex.slice(3, 5), 16), parseInt(hex.slice(5, 7), 16)];
}

function rgbContrast(rgbA, rgbB) {
  const lum = (rgb) => {
    const ch = (v) => {
      const c = v / 255;
      return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    };
    return 0.2126 * ch(rgb[0]) + 0.7152 * ch(rgb[1]) + 0.0722 * ch(rgb[2]);
  };
  const [hi, lo] = [lum(rgbA), lum(rgbB)].sort((a, b) => b - a);
  return (hi + 0.05) / (lo + 0.05);
}

function compositeOver(rgba, bgRgb) {
  return rgba.slice(0, 3).map((v, i) => Math.round(v * rgba[3] + bgRgb[i] * (1 - rgba[3])));
}

test('C7: warnInk on warn and spendOverInk on spendOver fills meet 4.5:1 (both modes)', () => {
  const failures = [];
  for (const mode of ['dark', 'light']) {
    const seg = paletteSegment(mode);
    for (const [inkKey, fillKey] of [['warnInk', 'warn'], ['spendOverInk', 'spendOver']]) {
      const ratio = contrastRatio(hexOf(seg, inkKey), hexOf(seg, fillKey));
      if (ratio < 4.5) failures.push(`${mode} ${inkKey} on ${fillKey} = ${ratio.toFixed(2)}`);
    }
  }
  assert.deepEqual(failures, [], `fill-ink contrast failures:\n${failures.join('\n')}`);
});

test('C7: ring/category colors meet 3:1 non-text on bg/surface1/surface3 (both modes)', () => {
  const failures = [];
  for (const mode of ['dark', 'light']) {
    const seg = paletteSegment(mode);
    const rings = seg.match(/ringColors: \[([^\]]+)\]/)[1].match(/#[0-9a-fA-F]{6}/g);
    assert.ok(rings && rings.length === 5, `${mode} ringColors parse failed`);
    for (const ring of rings) {
      for (const surfKey of ['bg', 'surface1', 'surface3']) {
        const ratio = contrastRatio(ring, hexOf(seg, surfKey));
        if (ratio < 3) failures.push(`${mode} ring ${ring} on ${surfKey} = ${ratio.toFixed(2)}`);
      }
    }
  }
  assert.deepEqual(failures, [], `ring non-text contrast failures (< 3:1):\n${failures.join('\n')}`);
});

test('C7: placeholder ink (ink3) meets 4.5:1 on input surfaces (both modes)', () => {
  const failures = [];
  for (const mode of ['dark', 'light']) {
    const seg = paletteSegment(mode);
    for (const surfKey of ['surface1', 'surface2', 'surface3']) {
      const ratio = contrastRatio(hexOf(seg, 'ink3'), hexOf(seg, surfKey));
      if (ratio < 4.5) failures.push(`${mode} ink3 placeholder on ${surfKey} = ${ratio.toFixed(2)}`);
    }
  }
  assert.deepEqual(failures, [], `placeholder contrast failures:\n${failures.join('\n')}`);
});

test('C7: ink/ink2/ink3 on glass surfaces (composited over bg/surface1) meet 4.5:1', () => {
  const failures = [];
  for (const mode of ['dark', 'light']) {
    const seg = paletteSegment(mode);
    for (const glassKey of ['glassPillBg', 'glassSurface', 'glassSurfaceElevated']) {
      const glass = rgbaOf(seg, glassKey);
      for (const underKey of ['bg', 'surface1']) {
        const comp = compositeOver(glass, hexToRgb(hexOf(seg, underKey)));
        for (const inkKey of ['ink', 'ink2', 'ink3']) {
          const ratio = rgbContrast(hexToRgb(hexOf(seg, inkKey)), comp);
          if (ratio < 4.5) failures.push(`${mode} ${inkKey} on ${glassKey}@${underKey} = ${ratio.toFixed(2)}`);
        }
      }
    }
  }
  assert.deepEqual(failures, [], `glass-surface text contrast failures:\n${failures.join('\n')}`);
});

// --- Touch targets -------------------------------------------------------

function parseStyles(source) {
  const stylesStart = source.indexOf('StyleSheet.create(');
  const block = stylesStart >= 0 ? source.slice(stylesStart) : '';
  const styles = new Map();
  for (const m of block.matchAll(/([A-Za-z_$][\w$]*)\s*:\s*\{([^{}]*)\}/g)) {
    const body = m[2];
    const minHeight = body.match(/\bminHeight\s*:\s*(\d+(?:\.\d+)?)/);
    styles.set(m[1], minHeight ? Number(minHeight[1]) : null);
  }
  return styles;
}

// Scalar hitSlop values on the opening JSX tag that uses styles.<name>.
// Returns one entry per usage; null when no scalar hitSlop={n} is found.
function hitSlopsForStyle(source, styleName) {
  const usages = [];
  for (const m of source.matchAll(new RegExp(`styles\\.${styleName}\\b`, 'g'))) {
    const tagStart = source.lastIndexOf('<Pressable', m.index);
    if (tagStart < 0 || m.index - tagStart > 1200) {
      usages.push(null);
      continue;
    }
    const windowText = source.slice(tagStart, m.index + styleName.length + 250);
    const hitSlop = windowText.match(/\bhitSlop\s*=\s*\{\s*(\d+(?:\.\d+)?)\s*\}/);
    usages.push(hitSlop ? Number(hitSlop[1]) : null);
  }
  return usages;
}

const profileStyles = parseStyles(profileSource);
const sectionStyles = parseStyles(sectionsSource);
const pickerStyles = parseStyles(pickerSource);
const settingsRowStyles = parseStyles(settingsRowSource);

test('known sub-44 touch targets reach >=44 effective via hitSlop (name-edit buttons)', () => {
  const problems = [];

  // Known list (per brief fallback): the name-edit Save/Cancel buttons
  // declare minHeight 40 in app/profile.tsx and compensate with
  // hitSlop, so effective height is minHeight + 2 * hitSlop.
  const knownEffective = [{ source: profileSource, styles: profileStyles, name: 'nameEditBtn', file: 'app/profile.tsx' }];
  // Conservative generalisation: audit every other style in either file
  // that declares minHeight < 44 the same way.
  for (const [styles, source, file] of [
    [profileStyles, profileSource, 'app/profile.tsx'],
    [sectionStyles, sectionsSource, 'src/components/ProfileSettingsSections.tsx'],
  ]) {
    for (const [name, minHeight] of styles) {
      if (minHeight !== null && minHeight < 44 && !knownEffective.some((k) => k.name === name && k.file === file)) {
        knownEffective.push({ source, styles, name, file });
      }
    }
  }

  for (const { source, styles, name, file } of knownEffective) {
    const minHeight = styles.get(name);
    if (minHeight === null || minHeight === undefined) {
      problems.push(`${file}: style '${name}' not found or declares no numeric minHeight`);
      continue;
    }
    const hitSlops = hitSlopsForStyle(source, name);
    if (hitSlops.length === 0) {
      problems.push(`${file}: style '${name}' (minHeight ${minHeight}) has no Pressable usage found`);
      continue;
    }
    hitSlops.forEach((hitSlop, i) => {
      if (hitSlop === null) {
        problems.push(
          `${file}: '${name}' usage ${i + 1} (minHeight ${minHeight}) has no scalar hitSlop={n} in its opening tag; effective target cannot be shown >= 44`,
        );
        return;
      }
      const effective = minHeight + 2 * hitSlop;
      if (effective < 44) {
        problems.push(
          `${file}: '${name}' usage ${i + 1} effective height ${minHeight} + 2*${hitSlop} = ${effective} (< 44)`,
        );
      }
    });
  }

  assert.deepEqual(problems, [], `touch-target problems:\n${problems.join('\n')}`);
});

test('known row/button styles declare minHeight >= 44', () => {
  const knownRows = [
    { styles: profileStyles, name: 'row', file: 'app/profile.tsx' },
    // Radio option minHeight now lives in the shared OptionRadioGroup
    // (formerly app/profile.tsx 'themeOption', deleted in the same change).
    { styles: pickerStyles, name: 'option', file: 'src/components/AppearancePicker.tsx' },
    { styles: sectionStyles, name: 'row', file: 'src/components/ProfileSettingsSections.tsx' },
    { styles: sectionStyles, name: 'wipeActionBtn', file: 'src/components/ProfileSettingsSections.tsx' },
    { styles: sectionStyles, name: 'csvCopyReportBtn', file: 'src/components/ProfileSettingsSections.tsx' },
    // Canonical shared row (Wave 1): its row style is the minHeight the
    // settings screens actually render through now, so audit it directly
    // instead of only the legacy per-file `row` styles above.
    { styles: settingsRowStyles, name: 'row', file: 'src/components/SettingsRow.tsx' },
    // NOT audited here: AppearancePicker 'optionSolid' (the solid radio
    // variant) declares NO minHeight — it is padding-based
    // (paddingVertical Space[3]). Pre-existing from the earlier
    // scheduleBtn-shaped style, not a Wave 1 regression; flagged for a
    // micro wave rather than inventing a minHeight change in this slice.
    // Because it declares no numeric minHeight this scan cannot assert
    // >= 44 for it (see header audit limits).
  ];

  const problems = [];
  for (const { styles, name, file } of knownRows) {
    const minHeight = styles.get(name);
    if (minHeight === null || minHeight === undefined) {
      problems.push(`${file}: style '${name}' not found or declares no numeric minHeight`);
    } else if (minHeight < 44) {
      problems.push(`${file}: style '${name}' minHeight ${minHeight} (< 44)`);
    }
  }

  assert.deepEqual(problems, [], `row/button minHeight problems:\n${problems.join('\n')}`);
});
