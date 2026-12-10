import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { applyRules } from './ruleEngine.ts';
import { buildBackupPayload, extractBackupSettingsPatch, sanitizeRules } from './storeHelpers.ts';

const vectors = JSON.parse(
  readFileSync(new URL('../../test-data/rules-golden.json', import.meta.url), 'utf8'),
);

test('shared rules-golden vectors: JS applyRules parity', async (t) => {
  for (const vector of vectors) {
    await t.test(vector.name, () => {
      const before = JSON.stringify(vector);
      const rules = sanitizeRules(vector.rules).map(({ usageCount, ...rule }) => {
        void usageCount;
        return rule;
      });
      // Invalid-rule vectors must reach applyRules too; it revalidates defensively.
      const inputRules = vector.name.startsWith('invalid rules skipped') ? vector.rules : rules;
      assert.deepEqual(applyRules(inputRules, vector.tx), vector.expected);
      assert.equal(JSON.stringify(vector), before, 'inputs are not mutated');
    });
  }
});

test('system + ids survive sanitizeRules and backup merge round-trip', () => {
  const source = vectors[0].rules[0];
  const systemRules = [
    source,
    { ...source, id: 'system-builtin-b2', name: 'Zepto', conditions: [{ field: 'merchant', op: 'contains', value: 'zepto' }], actions: [{ type: 'setCategory', value: 'Groceries' }], priority: 1 },
  ].map((rule) => ({ ...rule, usageCount: 3 }));
  const clean = sanitizeRules(systemRules);
  assert.deepEqual(clean.map((rule) => rule.id), ['system-builtin-b1', 'system-builtin-b2']);
  assert.ok(clean.every((rule) => rule.system === true));
  assert.ok(clean.every((rule) => rule.createdAtMs === 0));

  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    rules: [],
  };
  const payload = buildBackupPayload({ ...current, rules: clean, transactions: [] });
  const restored = extractBackupSettingsPatch(payload, current).rules ?? [];
  assert.deepEqual(restored.map((rule) => rule.id), clean.map((rule) => rule.id));
  assert.ok(restored.every((rule) => rule.system === true));
  assert.ok(restored.every((rule) => rule.createdAtMs === 0));
});
