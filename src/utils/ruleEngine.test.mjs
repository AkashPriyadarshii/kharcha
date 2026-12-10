import test from 'node:test';
import assert from 'node:assert/strict';
import {
  FIELD_SPECS,
  applyRules,
  canDeleteRule,
  normalizeRuleText,
  validateRule,
} from './ruleEngine.ts';

const tx = (overrides = {}) => ({
  amountPaise: 50000,
  isIncome: false,
  merchant: 'Zomato',
  category: 'Food',
  bank: 'HDFC',
  mask: '1234',
  ...overrides,
});

const cond = (overrides = {}) => ({
  field: 'merchant',
  op: 'contains',
  value: 'zom',
  ...overrides,
});

const rule = (overrides = {}) => ({
  id: 'r1',
  name: 'Rule one',
  enabled: true,
  priority: 1,
  createdAtMs: 1000,
  conditions: [cond()],
  actions: [{ type: 'setCategory', value: 'Dining' }],
  ...overrides,
});

const deepFreeze = (v) => {
  if (v && typeof v === 'object') {
    for (const child of Object.values(v)) deepFreeze(child);
    Object.freeze(v);
  }
  return v;
};

test('FIELD_SPECS covers all six fields with their ops and value kinds', () => {
  assert.deepEqual(Object.keys(FIELD_SPECS).sort(), [
    'amountPaise',
    'bank',
    'category',
    'isIncome',
    'mask',
    'merchant',
  ]);
  assert.deepEqual(FIELD_SPECS.amountPaise.ops, ['eq', 'gt', 'gte', 'lt', 'lte', 'between']);
  assert.equal(FIELD_SPECS.amountPaise.valueKind, 'paise');
  assert.deepEqual(FIELD_SPECS.isIncome.ops, ['eq']);
  assert.equal(FIELD_SPECS.isIncome.valueKind, 'boolean');
  assert.deepEqual(FIELD_SPECS.merchant.ops, ['contains', 'eq', 'startsWith']);
  assert.deepEqual(FIELD_SPECS.category.ops, ['eq', 'contains']);
  assert.deepEqual(FIELD_SPECS.bank.ops, ['eq', 'contains']);
  assert.deepEqual(FIELD_SPECS.mask.ops, ['eq', 'contains']);
});

test('normalizeRuleText trims and lowercases', () => {
  assert.equal(normalizeRuleText('  ZoMaTo '), 'zomato');
  assert.equal(normalizeRuleText('HDFC'), 'hdfc');
});

test('validateRule accepts a minimal valid rule and normalizes it', () => {
  const res = validateRule(
    rule({
      name: '  My rule  ',
      conditions: [cond({ value: '  ZOM ', connector: 'OR' })],
      actions: [{ type: 'setCategory', value: '  Dining ' }],
    }),
  );
  assert.equal(res.ok, true);
  assert.equal(res.rule.name, 'My rule');
  assert.equal(res.rule.conditions[0].value, 'ZOM');
  assert.equal(res.rule.conditions[0].connector, undefined);
  assert.equal(res.rule.actions[0].value, 'Dining');
});

test('validateRule rejects non-objects', () => {
  for (const bad of [null, undefined, 42, 'x', []]) {
    const res = validateRule(bad);
    assert.equal(res.ok, false);
    assert.ok(res.errors.length >= 1);
  }
});

test('validateRule checks id, name, priority, createdAtMs, enabled', () => {
  assert.equal(validateRule(rule({ id: '  ' })).ok, false);
  assert.equal(validateRule(rule({ id: 7 })).ok, false);
  assert.equal(validateRule(rule({ name: '' })).ok, false);
  assert.equal(validateRule(rule({ name: 'x'.repeat(61) })).ok, false);
  assert.equal(validateRule(rule({ name: 'x'.repeat(60) })).ok, true);
  assert.equal(validateRule(rule({ priority: 1.5 })).ok, false);
  assert.equal(validateRule(rule({ priority: '1' })).ok, false);
  assert.equal(validateRule(rule({ createdAtMs: -1 })).ok, false);
  assert.equal(validateRule(rule({ createdAtMs: 1.2 })).ok, false);
  const noEnabled = rule();
  delete noEnabled.enabled;
  assert.equal(validateRule(noEnabled).ok, false);
  assert.equal(validateRule(rule({ enabled: 'yes' })).ok, false);
  assert.equal(validateRule(rule({ system: 'yes' })).ok, false);
  assert.equal(validateRule(rule({ system: true })).ok, true);
});

test('validateRule enforces conditions 1..10 and actions 1..5', () => {
  assert.equal(validateRule(rule({ conditions: [] })).ok, false);
  assert.equal(
    validateRule(rule({ conditions: Array.from({ length: 11 }, () => cond()) })).ok,
    false,
  );
  assert.equal(validateRule(rule({ conditions: 'x' })).ok, false);
  assert.equal(validateRule(rule({ actions: [] })).ok, false);
  assert.equal(
    validateRule(
      rule({
        actions: Array.from({ length: 6 }, () => ({ type: 'setCategory', value: 'Food' })),
      }),
    ).ok,
    false,
  );
});

test('validateRule rejects unknown fields at rule, condition, and action level', () => {
  assert.equal(validateRule(rule({ bogus: 1 })).ok, false);
  assert.equal(validateRule(rule({ conditions: [cond({ bogus: 1 })] })).ok, false);
  assert.equal(
    validateRule(rule({ actions: [{ type: 'setCategory', value: 'Food', bogus: 1 }] })).ok,
    false,
  );
});

test('validateRule rejects unknown fields and ops outside the field spec', () => {
  assert.equal(validateRule(rule({ conditions: [cond({ field: 'note' })] })).ok, false);
  assert.equal(
    validateRule(rule({ conditions: [cond({ field: 'amountPaise', op: 'contains', value: 5 })] })).ok,
    false,
  );
  assert.equal(validateRule(rule({ conditions: [cond({ op: 'regex' })] })).ok, false);
});

test('validateRule rejects inherited properties as condition fields', () => {
  // 'toString'/'constructor'/'__proto__' are inherited on FIELD_SPECS via
  // Object.prototype; `in` would wrongly accept them (and crash on .ops).
  for (const field of ['toString', 'constructor', '__proto__', 'hasOwnProperty']) {
    assert.equal(
      validateRule(rule({ conditions: [cond({ field })] })).ok,
      false,
      `field ${field} must be rejected`,
    );
  }
  // A field inherited from the condition object's own prototype is not an
  // own property of the condition and must be rejected too.
  const inheritedCond = Object.create({ field: 'merchant' });
  inheritedCond.op = 'contains';
  inheritedCond.value = 'zom';
  assert.equal(validateRule(rule({ conditions: [inheritedCond] })).ok, false);
});

test('validateRule paise values must be safe integers >= 0', () => {
  const amt = (value, op = 'eq') => rule({ conditions: [{ field: 'amountPaise', op, value }] });
  assert.equal(validateRule(amt(-1)).ok, false);
  assert.equal(validateRule(amt(1.5)).ok, false);
  assert.equal(validateRule(amt('100')).ok, false);
  assert.equal(validateRule(amt(Number.MAX_SAFE_INTEGER + 1)).ok, false);
  assert.equal(validateRule(amt(0)).ok, true);
});

test('validateRule between must be [min,max] with min <= max (never-fire rejected)', () => {
  const between = (value) =>
    rule({ conditions: [{ field: 'amountPaise', op: 'between', value }] });
  assert.equal(validateRule(between([100, 200])).ok, true);
  assert.equal(validateRule(between([200, 100])).ok, false);
  assert.equal(validateRule(between([100])).ok, false);
  assert.equal(validateRule(between([100, 200, 300])).ok, false);
  assert.equal(validateRule(between(100)).ok, false);
  assert.equal(validateRule(between([-1, 200])).ok, false);
});

test('validateRule isIncome value must be boolean', () => {
  const inc = (value) => rule({ conditions: [{ field: 'isIncome', op: 'eq', value }] });
  assert.equal(validateRule(inc(true)).ok, true);
  assert.equal(validateRule(inc(false)).ok, true);
  assert.equal(validateRule(inc('true')).ok, false);
  assert.equal(validateRule(inc(1)).ok, false);
});

test('validateRule string values must be non-empty trimmed, capped at 120', () => {
  assert.equal(validateRule(rule({ conditions: [cond({ value: '   ' })] })).ok, false);
  assert.equal(validateRule(rule({ conditions: [cond({ value: 'x'.repeat(121) })] })).ok, false);
  assert.equal(validateRule(rule({ conditions: [cond({ value: 'x'.repeat(120) })] })).ok, true);
  assert.equal(validateRule(rule({ conditions: [cond({ value: 42 })] })).ok, false);
});

test("validateRule allows bank eq '' but rejects bank contains ''", () => {
  const bankEq = rule({ conditions: [{ field: 'bank', op: 'eq', value: '' }] });
  const res = validateRule(bankEq);
  assert.equal(res.ok, true);
  assert.equal(res.rule.conditions[0].value, '');
  assert.equal(
    validateRule(rule({ conditions: [{ field: 'bank', op: 'contains', value: '' }] })).ok,
    false,
  );
});

test('validateRule rejects exact duplicate conditions', () => {
  const dup = rule({
    conditions: [cond(), cond({ connector: 'AND' })],
  });
  const res = validateRule(dup);
  assert.equal(res.ok, false);
  assert.ok(res.errors.some((e) => e.includes('duplicate')), res.errors.join('; '));
});

test('validateRule allows same condition with different connectors', () => {
  const ok = rule({
    conditions: [cond({ value: 'a' }), cond({ value: 'a', connector: 'OR' })],
  });
  assert.equal(validateRule(ok).ok, true);
});

test('validateRule rejects invalid connectors', () => {
  assert.equal(validateRule(rule({ conditions: [cond({ connector: 'XOR' })] })).ok, false);
  assert.equal(validateRule(rule({ conditions: [cond({ connector: 'and' })] })).ok, false);
});

test('validateRule action value rules', () => {
  const withAction = (a) => rule({ actions: [a] });
  assert.equal(validateRule(withAction({ type: 'setCategory', value: '' })).ok, false);
  assert.equal(validateRule(withAction({ type: 'setCategory', value: 'x'.repeat(61) })).ok, false);
  assert.equal(validateRule(withAction({ type: 'setCategory' })).ok, false);
  assert.equal(validateRule(withAction({ type: 'renameMerchant', value: '  ' })).ok, false);
  assert.equal(validateRule(withAction({ type: 'renameMerchant', value: 'x'.repeat(61) })).ok, false);
  assert.equal(validateRule(withAction({ type: 'renameMerchant', value: 'New Name' })).ok, true);
  assert.equal(validateRule(withAction({ type: 'blockSave', value: 'x' })).ok, false);
  assert.equal(validateRule(withAction({ type: 'blockSave', value: null })).ok, false);
  assert.equal(validateRule(withAction({ type: 'blockSave' })).ok, true);
  assert.equal(validateRule(withAction({ type: 'deleteTx' })).ok, false);
});

test('validateRule accumulates errors and caps them at 20', () => {
  const bad = {
    id: '',
    name: '',
    enabled: 'no',
    priority: 1.5,
    createdAtMs: -5,
    conditions: Array.from({ length: 10 }, () => ({ field: 'nope', op: 'eq', value: 1 })),
    actions: [{ type: 'nope' }, { type: 'setCategory', value: '' }],
    extra: 1,
  };
  const res = validateRule(bad);
  assert.equal(res.ok, false);
  assert.ok(res.errors.length >= 5, `expected accumulation, got ${res.errors.length}`);
  assert.ok(res.errors.length <= 20);
});

test('validateRule does not mutate a frozen input', () => {
  const input = deepFreeze(rule({ name: '  Pad  ' }));
  const res = validateRule(input);
  assert.equal(res.ok, true);
  assert.equal(input.name, '  Pad  ');
  assert.notEqual(res.rule, input);
  assert.notEqual(res.rule.conditions, input.conditions);
});

const amtRule = (op, value, id = 'a') =>
  rule({ id, conditions: [{ field: 'amountPaise', op, value }] });

test('engine amount ops eq/gt/gte/lt/lte true and false edges', () => {
  const t = tx({ amountPaise: 500 });
  assert.equal(applyRules([amtRule('eq', 500)], t).matchedRuleId, 'a');
  assert.equal(applyRules([amtRule('eq', 501)], t).matchedRuleId, null);
  assert.equal(applyRules([amtRule('gt', 499)], t).matchedRuleId, 'a');
  assert.equal(applyRules([amtRule('gt', 500)], t).matchedRuleId, null);
  assert.equal(applyRules([amtRule('gte', 500)], t).matchedRuleId, 'a');
  assert.equal(applyRules([amtRule('gte', 501)], t).matchedRuleId, null);
  assert.equal(applyRules([amtRule('lt', 501)], t).matchedRuleId, 'a');
  assert.equal(applyRules([amtRule('lt', 500)], t).matchedRuleId, null);
  assert.equal(applyRules([amtRule('lte', 500)], t).matchedRuleId, 'a');
  assert.equal(applyRules([amtRule('lte', 499)], t).matchedRuleId, null);
});

test('engine between is inclusive on both bounds', () => {
  const r = [amtRule('between', [100, 200])];
  assert.equal(applyRules(r, tx({ amountPaise: 100 })).matchedRuleId, 'a');
  assert.equal(applyRules(r, tx({ amountPaise: 200 })).matchedRuleId, 'a');
  assert.equal(applyRules(r, tx({ amountPaise: 99 })).matchedRuleId, null);
  assert.equal(applyRules(r, tx({ amountPaise: 201 })).matchedRuleId, null);
});

test('engine isIncome eq', () => {
  const r = [rule({ conditions: [{ field: 'isIncome', op: 'eq', value: true }] })];
  assert.equal(applyRules(r, tx({ isIncome: true })).matchedRuleId, 'r1');
  assert.equal(applyRules(r, tx({ isIncome: false })).matchedRuleId, null);
});

test('engine merchant contains/eq/startsWith are case-and-space normalized', () => {
  const t = tx({ merchant: '  ZOMATO Ltd ' });
  const contains = [rule({ conditions: [cond({ op: 'contains', value: 'zomato' })] })];
  assert.equal(applyRules(contains, t).matchedRuleId, 'r1');
  const eq = [rule({ conditions: [cond({ op: 'eq', value: ' zomato ltd ' })] })];
  assert.equal(applyRules(eq, t).matchedRuleId, 'r1');
  const eqMiss = [rule({ conditions: [cond({ op: 'eq', value: 'zomato' })] })];
  assert.equal(applyRules(eqMiss, t).matchedRuleId, null);
  const starts = [rule({ conditions: [cond({ op: 'startsWith', value: 'ZOM' })] })];
  assert.equal(applyRules(starts, t).matchedRuleId, 'r1');
  const startsMiss = [rule({ conditions: [cond({ op: 'startsWith', value: 'mato' })] })];
  assert.equal(applyRules(startsMiss, t).matchedRuleId, null);
});

test('engine category eq/contains normalized', () => {
  const t = tx({ category: 'Food & Dining' });
  const eq = [rule({ conditions: [{ field: 'category', op: 'eq', value: 'food & dining' }] })];
  assert.equal(applyRules(eq, t).matchedRuleId, 'r1');
  const contains = [rule({ conditions: [{ field: 'category', op: 'contains', value: 'DINING' }] })];
  assert.equal(applyRules(contains, t).matchedRuleId, 'r1');
  const miss = [rule({ conditions: [{ field: 'category', op: 'contains', value: 'travel' }] })];
  assert.equal(applyRules(miss, t).matchedRuleId, null);
});

test("engine bank eq '' matches empty and missing bank, not a real bank", () => {
  const r = [rule({ conditions: [{ field: 'bank', op: 'eq', value: '' }] })];
  assert.equal(applyRules(r, tx({ bank: '' })).matchedRuleId, 'r1');
  const noBank = tx();
  delete noBank.bank;
  assert.equal(applyRules(r, noBank).matchedRuleId, 'r1');
  assert.equal(applyRules(r, tx({ bank: 'HDFC' })).matchedRuleId, null);
});

test('engine bank/mask contains and mask eq are raw case-insensitive compares', () => {
  const bank = [rule({ conditions: [{ field: 'bank', op: 'contains', value: 'hdf' }] })];
  assert.equal(applyRules(bank, tx({ bank: 'HDFC Bank' })).matchedRuleId, 'r1');
  const maskEq = [rule({ conditions: [{ field: 'mask', op: 'eq', value: '1234' }] })];
  assert.equal(applyRules(maskEq, tx({ mask: '1234' })).matchedRuleId, 'r1');
  assert.equal(applyRules(maskEq, tx({ mask: '9999' })).matchedRuleId, null);
  const maskContains = [rule({ conditions: [{ field: 'mask', op: 'contains', value: '23' }] })];
  assert.equal(applyRules(maskContains, tx({ mask: '1234' })).matchedRuleId, 'r1');
  const noMask = tx();
  delete noMask.mask;
  assert.equal(applyRules(maskEq, noMask).matchedRuleId, null);
});

test('engine connectors fold strictly left-to-right (no precedence)', () => {
  // A=true, B=false, C=false. L2R: ((A||B)&&C)=false. Precedence (AND first): A||(B&&C)=true.
  const r = [
    rule({
      conditions: [
        { field: 'amountPaise', op: 'gt', value: 0 },
        { field: 'merchant', op: 'contains', value: 'zzz', connector: 'OR' },
        { field: 'isIncome', op: 'eq', value: true, connector: 'AND' },
      ],
    }),
  ];
  assert.equal(applyRules(r, tx({ isIncome: false })).matchedRuleId, null);
  assert.equal(applyRules(r, tx({ isIncome: true })).matchedRuleId, 'r1');
});

test('engine missing connector defaults to AND', () => {
  const r = [
    rule({
      conditions: [
        { field: 'amountPaise', op: 'gt', value: 0 },
        { field: 'merchant', op: 'contains', value: 'zzz' },
      ],
    }),
  ];
  assert.equal(applyRules(r, tx()).matchedRuleId, null);
});

test("engine ignores the first condition's connector", () => {
  const r = [
    rule({
      conditions: [
        { field: 'merchant', op: 'contains', value: 'zzz', connector: 'OR' },
        { field: 'amountPaise', op: 'gt', value: 0, connector: 'AND' },
      ],
    }),
  ];
  assert.equal(applyRules(r, tx()).matchedRuleId, null);
});

test('engine first match wins by priority ascending', () => {
  const later = rule({ id: 'p2', priority: 2, actions: [{ type: 'setCategory', value: 'Second' }] });
  const first = rule({ id: 'p1', priority: 1, actions: [{ type: 'setCategory', value: 'First' }] });
  const res = applyRules([later, first], tx());
  assert.equal(res.matchedRuleId, 'p1');
  assert.equal(res.category, 'First');
});

test('engine priority tie: newest createdAtMs wins', () => {
  const older = rule({ id: 'old', priority: 1, createdAtMs: 100 });
  const newer = rule({ id: 'new', priority: 1, createdAtMs: 200 });
  assert.equal(applyRules([older, newer], tx()).matchedRuleId, 'new');
  assert.equal(applyRules([newer, older], tx()).matchedRuleId, 'new');
});

test('engine priority+createdAt tie: id ascending wins (deterministic)', () => {
  const b = rule({ id: 'b-rule', priority: 1, createdAtMs: 100 });
  const a = rule({ id: 'a-rule', priority: 1, createdAtMs: 100 });
  assert.equal(applyRules([b, a], tx()).matchedRuleId, 'a-rule');
});

test('engine skips disabled rules', () => {
  const disabled = rule({ id: 'off', priority: 1, enabled: false });
  const enabled = rule({ id: 'on', priority: 2 });
  assert.equal(applyRules([disabled, enabled], tx()).matchedRuleId, 'on');
  assert.equal(applyRules([disabled], tx()).matchedRuleId, null);
});

test('engine skips invalid rules that validateRule rejects', () => {
  const invalid = rule({
    id: 'bad',
    priority: 1,
    conditions: [{ field: 'amountPaise', op: 'between', value: [500, 100] }],
  });
  const valid = rule({ id: 'good', priority: 2 });
  assert.equal(validateRule(invalid).ok, false);
  assert.equal(applyRules([invalid, valid], tx()).matchedRuleId, 'good');
});

test('engine blockSave blocks pre-save: nulls category/merchant, later rules not consulted', () => {
  const blocker = rule({
    id: 'blocker',
    priority: 1,
    actions: [
      { type: 'setCategory', value: 'Nope' },
      { type: 'renameMerchant', value: 'Nope' },
      { type: 'blockSave' },
    ],
  });
  const later = rule({ id: 'later', priority: 2 });
  const res = applyRules([blocker, later], tx());
  assert.deepEqual(res, {
    matchedRuleId: 'blocker',
    blocked: true,
    category: null,
    merchant: null,
  });
});

test('engine last setCategory / renameMerchant action wins within a rule', () => {
  const r = [
    rule({
      actions: [
        { type: 'setCategory', value: 'First' },
        { type: 'renameMerchant', value: 'Alpha' },
        { type: 'setCategory', value: 'Second' },
        { type: 'renameMerchant', value: 'Beta' },
      ],
    }),
  ];
  const res = applyRules(r, tx());
  assert.equal(res.category, 'Second');
  assert.equal(res.merchant, 'Beta');
  assert.equal(res.blocked, false);
});

test('engine matched rule without set actions yields nulls but reports the match', () => {
  const r = [rule({ actions: [{ type: 'renameMerchant', value: 'Renamed' }] })];
  const res = applyRules(r, tx());
  assert.equal(res.matchedRuleId, 'r1');
  assert.equal(res.category, null);
  assert.equal(res.merchant, 'Renamed');
});

test('engine no match and empty rule list yield all nulls', () => {
  assert.deepEqual(applyRules([], tx()), {
    matchedRuleId: null,
    blocked: false,
    category: null,
    merchant: null,
  });
  const miss = [rule({ conditions: [cond({ value: 'zzz' })] })];
  assert.deepEqual(applyRules(miss, tx()), {
    matchedRuleId: null,
    blocked: false,
    category: null,
    merchant: null,
  });
});

test('engine never mutates frozen tx or frozen rules (incl. sort order)', () => {
  const rules = deepFreeze([
    rule({ id: 'second', priority: 2, createdAtMs: 5 }),
    rule({ id: 'first', priority: 1, createdAtMs: 5 }),
  ]);
  const frozenTx = deepFreeze(tx());
  const rulesBefore = JSON.stringify(rules);
  const txBefore = JSON.stringify(frozenTx);
  const res = applyRules(rules, frozenTx);
  assert.equal(res.matchedRuleId, 'first');
  assert.equal(JSON.stringify(rules), rulesBefore);
  assert.equal(rules[0].id, 'second');
  assert.equal(JSON.stringify(frozenTx), txBefore);
});

test('canDeleteRule is false only for system rules', () => {
  assert.equal(canDeleteRule(rule({ system: true })), false);
  assert.equal(canDeleteRule(rule({ system: false })), true);
  assert.equal(canDeleteRule(rule()), true);
});
