// Modal classification census (POV2 Gap4 residual): every raw <Modal> in
// app/** + src/** must be classified. Centered confirmation/info cards are
// 'dialog-migrated' (canonical Dialog) or 'dialog-exception' (documented
// reason); bottom-anchored / pageSheet task surfaces stay 'sheet'.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const R = (rel) => readFileSync(path.join(root, rel), 'utf8');

// Census @ ec0e55b (26 files with '<Modal'): flex-end backdropWrap +
// borderTopRadius sheet = sheet; centered card = dialog-class;
// pageSheet = sheet; opaque non-dismissible lock gate = dialog-exception.
const CLASSIFIED = new Map([
  ['src/components/Dialog.tsx', 'canonical'],
  ['src/components/ExportDialog.tsx', 'dialog-migrated'],
  ['src/components/TrackedAppsDialog.tsx', 'dialog-migrated'],
  // Opaque (transparent={false}), onRequestClose noop: a dismissible
  // Dialog backdrop would advertise a close affordance the lock forbids.
  ['src/components/BiometricGate.tsx', 'dialog-exception'],
  ['src/components/AddExpenseModal.tsx', 'sheet'],
  ['src/components/AddToGoalSheet.tsx', 'sheet'],
  ['src/components/BillEditSheet.tsx', 'sheet'],
  ['src/components/BudgetEditSheet.tsx', 'sheet'],
  ['src/components/BudgetLimitModal.tsx', 'sheet'],
  ['src/components/CategoryDetailSheet.tsx', 'sheet'],
  ['src/components/CategoryEditSheet.tsx', 'sheet'],
  ['src/components/ChallengeEditSheet.tsx', 'sheet'],
  ['src/components/EditHomeSheet.tsx', 'sheet'],
  ['src/components/GoalEditSheet.tsx', 'sheet'],
  ['src/components/HomeMoreSheet.tsx', 'sheet'],
  ['src/components/MarkAsPaidSheet.tsx', 'sheet'],
  ['src/components/MergeAccountsSheet.tsx', 'sheet'],
  ['src/components/OnboardingModal.tsx', 'sheet'],
  ['src/components/QuickAddSheet.tsx', 'sheet'],
  ['src/components/RuleImportSheet.tsx', 'sheet'],
  ['src/components/SafeToSpendSheet.tsx', 'sheet'],
  ['src/components/TeachMessageSheet.tsx', 'sheet'],
  ['src/components/TransactionEditModal.tsx', 'sheet'],
  ['src/components/TransactionFiltersSheet.tsx', 'sheet'],
  ['src/components/UnsortedWalk.tsx', 'sheet'],
  // Native pageSheet full-height list, not a centered card.
  ['src/components/UnrecognizedSmsModal.tsx', 'sheet'],
]);

function modalFiles() {
  const found = [];
  const walk = (dir) => {
    for (const ent of readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, ent.name);
      if (ent.isDirectory()) walk(full);
      else if (ent.isFile() && ent.name.endsWith('.tsx') && /<Modal[\s>/]/.test(readFileSync(full, 'utf8'))) {
        found.push(path.relative(root, full).split(path.sep).join('/'));
      }
    }
  };
  walk(path.join(root, 'app'));
  walk(path.join(root, 'src'));
  return found.sort();
}

test('modal census: every file with <Modal is classified; migrated files no longer contain <Modal', () => {
  const found = modalFiles();
  const unclassified = found.filter((f) => !CLASSIFIED.has(f));
  assert.deepEqual(unclassified, [], `unclassified <Modal> site(s) — classify in modalClassificationInvariants: ${unclassified.join(', ')}`);
  const migratedStillRaw = found.filter((f) => CLASSIFIED.get(f) === 'dialog-migrated');
  assert.deepEqual(migratedStillRaw, [], `dialog-migrated site(s) still hand-roll <Modal: ${migratedStillRaw.join(', ')}`);
  for (const [rel, cls] of CLASSIFIED) {
    if (cls === 'dialog-migrated') assert.ok(!found.includes(rel), `${rel} migrated but still in census`);
    else assert.ok(found.includes(rel), `${rel} classified ${cls} but no <Modal> found — census drift`);
  }
});

test('ExportDialog: migrated to Dialog, copy/handlers/a11y preserved', () => {
  const src = R('src/components/ExportDialog.tsx');
  assert.doesNotMatch(src, /<Modal[\s>/]/);
  assert.match(src, /import \{ Dialog \} from '\.\/Dialog';/);
  assert.match(src, /<Dialog\b/);
  assert.match(src, /visible=\{visible\}/);
  assert.match(src, /onRequestClose=\{busy \? \(\) => undefined : onClose\}/, 'busy guard must survive migration');
  assert.match(src, /dismissAccessibilityLabel="Close export dialog"/);
  assert.match(src, /Export transactions/);
  assert.match(src, /accessibilityLabel="Cancel export"/);
  assert.match(src, /accessibilityLabel=\{`Export \$\{countLabel\.toLowerCase\(\)\} as \$\{format\.toUpperCase\(\)\}`\}/);
  assert.match(src, /accessibilityLabel="Close"/);
});

test('TrackedAppsDialog: migrated to Dialog, copy/handlers/a11y preserved', () => {
  const src = R('src/components/TrackedAppsDialog.tsx');
  assert.doesNotMatch(src, /<Modal[\s>/]/);
  assert.match(src, /import \{ Dialog \} from '\.\/Dialog';/);
  assert.match(src, /<Dialog\b/);
  assert.match(src, /visible=\{visible\}/);
  assert.match(src, /onRequestClose=\{onClose\}/);
  assert.match(src, /dismissAccessibilityLabel="Close tracked apps dialog"/);
  assert.match(src, /Tracked apps/);
  assert.match(src, /\{HOW_LINES\.map\(/);
  assert.match(src, /\{REVIEW_STEPS\.map\(/);
  assert.match(src, /<ScrollView/);
});

test('sheet sites unchanged: bottom-anchored flex-end + top-radius sheet (pageSheet for UnrecognizedSms)', () => {
  const problems = [];
  for (const [rel, cls] of CLASSIFIED) {
    if (cls !== 'sheet') continue;
    const src = R(rel);
    if (rel.endsWith('UnrecognizedSmsModal.tsx')) {
      if (!/presentationStyle="pageSheet"/.test(src)) problems.push(`${rel}: pageSheet rationale gone`);
      continue;
    }
    if (!/<Modal[\s>/]/.test(src)) problems.push(`${rel}: sheet lost its <Modal`);
    if (!/justifyContent:\s*'flex-end'/.test(src)) problems.push(`${rel}: flex-end backdropWrap gone`);
    if (!/borderTopLeftRadius/.test(src)) problems.push(`${rel}: borderTopLeftRadius sheet gone`);
  }
  assert.deepEqual(problems, [], problems.join('\n'));
});

test('BiometricGate: dialog-exception stays opaque and non-dismissible', () => {
  const src = R('src/components/BiometricGate.tsx');
  assert.match(src, /<Modal[\s>/]/);
  assert.match(src, /transparent=\{false\}/);
  assert.match(src, /onRequestClose=\{\(\) => \{\}\}/);
  assert.match(src, /Kharcha Locked/);
  assert.doesNotMatch(src, /import \{ Dialog \}/);
});

test('canonical Dialog: the one allowed raw <Modal> implementation (centered, maxWidth 360)', () => {
  const src = R('src/components/Dialog.tsx');
  assert.match(src, /<Modal visible=\{visible\} transparent animationType="none"/);
  assert.match(src, /justifyContent:\s*'center'/);
  assert.match(src, /maxWidth:\s*360/);
});
