// Keyboard-avoidance invariants for form screens (node-runnable source scans).
// account-add, account/[key] and rule-edit each render a bare ScrollView as
// the screen scroll root (under SafeAreaView) with the Save/CTA inside the
// scroll content. On iOS the keyboard can cover lower inputs/Save, so the
// main ScrollView must carry automaticallyAdjustKeyboardInsets (RN built-in;
// lets iOS inset the scroll view for the keyboard). No KeyboardAvoidingView
// wrapper: no pinned CTA sits outside the ScrollView in these screens, and
// content paddingBottom (Space[8]) already exists. The prop must never be
// explicitly disabled.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const accountAdd = R('../../app/account-add.tsx');
const accountKey = R('../../app/account/[key].tsx');
const ruleEdit = R('../../app/rule-edit.tsx');

const FORMS = [
  {
    name: 'account-add',
    src: accountAdd,
    snippet:
      '      <ScrollView\n        automaticallyAdjustKeyboardInsets\n        showsVerticalScrollIndicator={false}',
  },
  {
    name: 'account/[key]',
    src: accountKey,
    snippet:
      '        <ScrollView\n          automaticallyAdjustKeyboardInsets\n          showsVerticalScrollIndicator={false}',
  },
  {
    name: 'rule-edit',
    src: ruleEdit,
    snippet:
      '      <ScrollView\n        automaticallyAdjustKeyboardInsets\n        showsVerticalScrollIndicator={false}',
  },
];

for (const { name, src, snippet } of FORMS) {
  test(`Keyboard: ${name} main ScrollView has automaticallyAdjustKeyboardInsets`, () => {
    assert.ok(src.includes(snippet), `${name}: main ScrollView must open with automaticallyAdjustKeyboardInsets`);
    assert.equal(
      src.split('<ScrollView').length - 1,
      1,
      `${name}: expected exactly one <ScrollView (the screen scroll root)`,
    );
    assert.equal(
      src.split('automaticallyAdjustKeyboardInsets').length - 1,
      1,
      `${name}: expected exactly one automaticallyAdjustKeyboardInsets (on the main ScrollView)`,
    );
  });

  test(`Keyboard: ${name} never disables automaticallyAdjustKeyboardInsets`, () => {
    assert.ok(
      !/automaticallyAdjustKeyboardInsets\s*=\s*\{\s*false\s*\}/.test(src),
      `${name}: automaticallyAdjustKeyboardInsets must not be set to false`,
    );
  });
}
