// 200% font-scale lineHeight de-pin invariants — static source scan only.
// RN scales fontSize but not an explicit lineHeight, so a pinned lineHeight
// clips glyphs at large text sizes (WCAG 1.4.4; typography.ts de-pin note).
// Wrapping-text styles de-pinned in the v1.0.8 pass must not regress.
// Single-line pill/button/label pins (fixed metrics, tokens.ts) are the
// documented exception and are not scanned here. Scope is the de-pinned
// list below (allowlist), not every style in the repo.
// Run: node --test src/utils/fontScaleLineHeightInvariants.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');

// [file, styleName] — wrapping/body/header text that must let the platform
// compute the line box. EVERY definition of the name in the file is checked.
const WRAPPING_STYLES = [
  ['../components/ExpressiveEmptyState.tsx', 'subtitle'],
  ['../components/OnboardingModal.tsx', 'desc'],
  ['../components/RuleConditionEditor.tsx', 'previewText'],
  ['../components/RuleImportSheet.tsx', 'summaryText'],
  ['../components/MergeAccountsSheet.tsx', 'summaryText'],
  ['../components/AddToGoalSheet.tsx', 'headerTitle'],
  ['../components/TeachMessageSheet.tsx', 'headerTitle'],
  ['../components/TeachMessageSheet.tsx', 'ruleLabel'],
  ['../components/TeachMessageSheet.tsx', 'ruleMicrocopy'],
  ['../components/TeachMessageSheet.tsx', 'note'],
  ['../components/TransactionFiltersSheet.tsx', 'headerTitle'],
  ['../components/TransactionEditModal.tsx', 'confirmBody'],
  ['../components/TransactionEditModal.tsx', 'approveHint'],
  ['../../app/rule-edit.tsx', 'confirmBody'],
  ['../../app/share-card.tsx', 'emptySubtitle'],
  ['../../app/share-card.tsx', 'footnote'],
  ['../../app/share-card.tsx', 'error'],
  ['../components/ShareCard.tsx', 'note'],
  ['../components/ShareCard.tsx', 'statLabel'],
  ['../../app/review-inbox.tsx', 'evidenceNote'],
  ['../../app/reviews.tsx', 'disclaimer'],
];

// All `name: { ... }` blocks in the file (global; a duplicate definition
// must not evade the check). RN style values are flat (no nested object
// literals in these styles), so capture to the first closing brace.
function styleBlocks(src, name) {
  const re = new RegExp(`\\b${name}:\\s*\\{([^{}]*)\\}`, 'g');
  return [...src.matchAll(re)].map((m) => m[1]);
}

test('font-scale: wrapping-text styles pin no lineHeight (every definition)', () => {
  for (const [rel, name] of WRAPPING_STYLES) {
    const src = R(rel);
    const blocks = styleBlocks(src, name);
    assert.ok(blocks.length > 0, `${rel}: ${name} style block missing`);
    for (const block of blocks) {
      assert.doesNotMatch(
        block,
        /lineHeight\s*:/,
        `${rel}: ${name} pins lineHeight (clips at 200% font scale): {${block.trim()}}`,
      );
    }
  }
});

// Usage-site inline overrides on wrapping text (e.g. warn sentence in
// TransactionEditModal) must not re-pin either.
test('font-scale: no inline style={{...lineHeight}} overrides remain', () => {
  const src = R('../components/TransactionEditModal.tsx');
  assert.doesNotMatch(src, /style=\{\{[^}]*lineHeight\s*:/, 'TransactionEditModal re-pins lineHeight inline');
});

// Sheet headers override Type.sectionTitle with fontSize 16 + a pinned
// lineHeight 22 — the override object must stay lineHeight-free regardless
// of property order or spacing.
const SECTION_TITLE_FILES = [
  '../components/SafeToSpendSheet.tsx',
  '../components/CategoryEditSheet.tsx',
  '../components/RuleImportSheet.tsx',
  '../components/BillEditSheet.tsx',
  '../components/GoalEditSheet.tsx',
  '../components/BudgetLimitModal.tsx',
  '../components/BudgetEditSheet.tsx',
  '../components/ChallengeEditSheet.tsx',
  '../components/QuickAddSheet.tsx',
  '../components/MergeAccountsSheet.tsx',
  '../components/MarkAsPaidSheet.tsx',
];

test('font-scale: sectionTitle override objects pin no lineHeight', () => {
  for (const rel of SECTION_TITLE_FILES) {
    const src = R(rel);
    const overrides = [...src.matchAll(/Type\.sectionTitle,\s*\{([^}]*)\}/g)].map((m) => m[1]);
    assert.ok(overrides.length > 0, `${rel}: no Type.sectionTitle override found (scan drift?)`);
    for (const block of overrides) {
      assert.doesNotMatch(
        block,
        /lineHeight\s*:/,
        `${rel}: sectionTitle override pins lineHeight (clips at 200% font scale): {${block}}`,
      );
    }
  }
});
