import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';

let mockOs = 'ios';
globalThis.__typoTest = {
  select(spec) {
    return Object.hasOwn(spec, mockOs) ? spec[mockOs] : spec.default;
  },
};

registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier === 'react-native') {
      return { shortCircuit: true, url: 'mock://react-native' };
    }
    return nextResolve(specifier, context);
  },
  load(url, context, nextLoad) {
    if (url === 'mock://react-native') {
      return {
        shortCircuit: true,
        format: 'module',
        source: `export const Platform = { select: (spec) => globalThis.__typoTest.select(spec) };`,
      };
    }
    return nextLoad(url, context);
  },
});

const {
  AlloFont,
  MonoFont,
  fontForWeight,
  alloType,
  bodyType,
  monoType,
} = await import('./typography.ts');

test('AlloFont: exposes expected static Allo family names', () => {
  assert.equal(AlloFont.regular, 'Allo-Regular');
  assert.equal(AlloFont.medium, 'Allo-Medium');
  assert.equal(AlloFont.semiBold, 'Allo-SemiBold');
  assert.equal(AlloFont.bold, 'Allo-Bold');
  assert.equal(AlloFont.extraBold, 'Allo-ExtraBold');
});

test('fontForWeight: maps string and numeric weights to Allo families', () => {
  assert.equal(fontForWeight(), AlloFont.regular);
  assert.equal(fontForWeight('normal'), AlloFont.regular);
  assert.equal(fontForWeight('400'), AlloFont.regular);
  assert.equal(fontForWeight(400), AlloFont.regular);
  assert.equal(fontForWeight('500'), AlloFont.medium);
  assert.equal(fontForWeight(500), AlloFont.medium);
  assert.equal(fontForWeight('600'), AlloFont.semiBold);
  assert.equal(fontForWeight('700'), AlloFont.bold);
  assert.equal(fontForWeight('bold'), AlloFont.bold);
  assert.equal(fontForWeight('800'), AlloFont.extraBold);
  assert.equal(fontForWeight('900'), AlloFont.extraBold);
});

test('alloType: builds RN text style with fontFamily and no conflicting fontWeight', () => {
  const s = alloType(44, '700', { letterSpacing: -1.8, tabular: true });
  assert.equal(s.fontFamily, AlloFont.bold);
  assert.equal(s.fontSize, 44);
  assert.equal(s.letterSpacing, -1.8);
  assert.deepEqual(s.fontVariant, ['tabular-nums']);
  assert.equal('fontWeight' in s, false);

  const plain = alloType(12);
  assert.equal(plain.fontFamily, AlloFont.regular);
  assert.equal(plain.fontSize, 12);
  assert.equal('fontVariant' in plain, false);
});

test('MonoFont: exposes SpaceMono family name', () => {
  assert.equal(MonoFont, 'SpaceMono');
});

test('bodyType: builds system sans RN text style with platform sans-serif fontFamily and fontWeight', () => {
  mockOs = 'ios';
  const meta = bodyType(12, '500', { letterSpacing: 0.1, lineHeight: 16 });
  assert.equal(meta.fontFamily, 'System');
  assert.equal(meta.fontSize, 12);
  assert.equal(meta.fontWeight, '500');
  assert.equal(meta.letterSpacing, 0.1);
  assert.equal(meta.lineHeight, 16);
  assert.equal('fontVariant' in meta, false);

  mockOs = 'android';
  const badge = bodyType(11, 600, { tabular: true });
  assert.equal(badge.fontFamily, 'sans-serif');
  assert.equal(badge.fontSize, 11);
  assert.equal(badge.fontWeight, '600');
  assert.deepEqual(badge.fontVariant, ['tabular-nums']);

  mockOs = 'web';
  const plain = bodyType(13);
  assert.equal(plain.fontFamily, 'System');
  assert.equal(plain.fontSize, 13);
  assert.equal(plain.fontWeight, '400');
});

test('monoType: builds SpaceMono RN text style with tabular-nums by default', () => {
  const m = monoType(12);
  assert.equal(m.fontFamily, MonoFont);
  assert.equal(m.fontSize, 12);
  assert.deepEqual(m.fontVariant, ['tabular-nums']);
  assert.equal('fontWeight' in m, false);

  const custom = monoType(11, { letterSpacing: 0.2, lineHeight: 15, tabular: false });
  assert.equal(custom.fontFamily, MonoFont);
  assert.equal(custom.fontSize, 11);
  assert.equal(custom.letterSpacing, 0.2);
  assert.equal(custom.lineHeight, 15);
  assert.equal('fontVariant' in custom, false);
});
