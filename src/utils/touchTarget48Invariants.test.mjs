// Wave C C6: 48dp audit census (a11y A4). Android guidance is 48dp;
// the repo floor is a 44dp visual target (WCAG 2.2 AAA 2.5.5), with
// hitSlop lifting compact controls to 44–48dp effective bounds
// (DESIGN.md touch-targets line). This census enumerates every
// icon-only button style dynamically: no site may declare a visual
// dimension below 44, and every sub-48 site must be listed in the
// waiver registry below (44dp visual = deliberate WCAG-AAA floor;
// raising the whole fleet to 48 would churn every header/sheet row
// for no AAA gain). New sub-48 sites fail until waived or raised.
// Static-scan limits: style literals only; padding-derived targets and
// rendered layout are invisible here (device/Scanner pass owns those).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const files = [];
const walk = (dir) => {
  for (const ent of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, ent.name);
    if (ent.isDirectory()) walk(full);
    else if (ent.name.endsWith('.tsx')) files.push(full);
  }
};
walk(path.join(root, 'app'));
walk(path.join(root, 'src'));

const ICON_STYLES = new Set([
  'iconBtn', 'backBtn', 'closeBtn', 'searchClearBtn', 'eyeBtn', 'exportBtn', 'clearBtn',
]);

function styleDim(body, prop) {
  const m = body.match(new RegExp(`\\b${prop}\\s*:\\s*(\\d+(?:\\.\\d+)?)`));
  return m ? Number(m[1]) : null;
}

// Waiver registry: "relative/path.tsx styleName" for every deliberate
// 44dp-visual icon target (WCAG AAA floor). Sites raised to >=48 must
// be removed here (stale entries fail); new sub-48 sites must be added
// here with intent or raised.
const WAIVED_44 = new Set([
  'app/(tabs)/ledger.tsx exportBtn',
  'app/(tabs)/ledger.tsx searchClearBtn',
  'app/(tabs)/split.tsx clearBtn',
  'app/account/[key].tsx backBtn',
  'app/account-add.tsx backBtn',
  'app/accounts.tsx backBtn',
  'app/achievements.tsx backBtn',
  'app/calendar.tsx iconBtn',
  'app/categories.tsx backBtn',
  'app/categories.tsx eyeBtn',
  'app/import-statement.tsx backBtn',
  'app/learned-categories.tsx backBtn',
  'app/networth.tsx backBtn',
  'app/plan.tsx backBtn',
  'app/profile.tsx backBtn',
  'app/profile.tsx searchClearBtn',
  'app/review-inbox.tsx backBtn',
  'app/reviews.tsx iconBtn',
  'app/rule-edit.tsx backBtn',
  'app/rules.tsx backBtn',
  'app/settings-sms-checkup.tsx backBtn',
  'app/settings-tracking.tsx backBtn',
  'app/share-card.tsx iconBtn',
  'app/unrecognized.tsx backBtn',
  'src/components/AddExpenseModal.tsx closeBtn',
  'src/components/AddToGoalSheet.tsx closeBtn',
  'src/components/BillEditSheet.tsx closeBtn',
  'src/components/BudgetEditSheet.tsx closeBtn',
  'src/components/BudgetLimitModal.tsx closeBtn',
  'src/components/CategoryDetailSheet.tsx closeBtn',
  'src/components/CategoryEditSheet.tsx closeBtn',
  'src/components/ChallengeEditSheet.tsx closeBtn',
  'src/components/EditHomeSheet.tsx closeBtn',
  'src/components/EncryptedBackupSheet.tsx closeBtn',
  'src/components/GoalEditSheet.tsx closeBtn',
  'src/components/HomeMoreSheet.tsx closeBtn',
  'src/components/MarkAsPaidSheet.tsx closeBtn',
  'src/components/MergeAccountsSheet.tsx closeBtn',
  'src/components/OnboardingModal.tsx closeBtn',
  'src/components/RuleImportSheet.tsx closeBtn',
  'src/components/SafeToSpendSheet.tsx closeBtn',
  'src/components/TeachMessageSheet.tsx closeBtn',
  'src/components/TrackedAppsDialog.tsx closeBtn',
  'src/components/TransactionFiltersSheet.tsx closeBtn',
  'src/components/UnrecognizedSmsModal.tsx clearBtn',
  'src/components/UnsortedWalk.tsx closeBtn',
]);

function census() {
  const rows = [];
  for (const f of files) {
    const src = readFileSync(f, 'utf8');
    const rel = path.relative(root, f).split(path.sep).join('/');
    for (const m of src.matchAll(/\b([A-Za-z_$][\w$]*)\s*:\s*\{([^{}]*)\}/g)) {
      const name = m[1];
      if (!ICON_STYLES.has(name)) continue;
      const dims = ['width', 'height', 'minWidth', 'minHeight']
        .map((p) => styleDim(m[2], p))
        .filter((v) => v !== null);
      if (dims.length === 0) continue;
      rows.push({ site: `${rel} ${name}`, min: Math.min(...dims) });
    }
  }
  return rows;
}

test('C6 census: enumeration finds the icon-button fleet (scan not broken)', () => {
  const rows = census();
  assert.ok(rows.length >= 40, `expected >=40 icon-button styles, found ${rows.length}`);
});

test('C6 census: no icon-button style declares a visual dimension below 44dp', () => {
  const problems = census().filter((r) => r.min < 44).map((r) => `${r.site} min=${r.min}`);
  assert.deepEqual(problems, [], `sub-44 icon targets:\n${problems.join('\n')}`);
});

test('C6 census: every sub-48 site is waived at the 44 AAA floor; no stale waivers', () => {
  const rows = census();
  const sub48 = new Set(rows.filter((r) => r.min < 48).map((r) => r.site));
  const unwaived = [...sub48].filter((s) => !WAIVED_44.has(s));
  const stale = [...WAIVED_44].filter((s) => !sub48.has(s));
  assert.deepEqual(unwaived, [], `unwaived sub-48 icon targets (raise to 48 or waive with intent):\n${unwaived.join('\n')}`);
  assert.deepEqual(stale, [], `stale 44-waivers (site raised/removed — update registry):\n${stale.join('\n')}`);
});
