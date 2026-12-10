import test from 'node:test';
import assert from 'node:assert/strict';
import { applyRulesToPast, parseRulesImport, serializeRulesExport } from './ruleApplyPast.ts';
import { applyRules, validateRule } from './ruleEngine.ts';

const cond = (overrides = {}) => ({ field: 'merchant', op: 'contains', value: 'zom', ...overrides });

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

// Past-transaction shape the store carries: bankName/accountMask, not bank/mask.
const pastTx = (overrides = {}) => ({
  id: 't0',
  amountPaise: 50000,
  isIncome: false,
  merchant: 'Zomato',
  category: 'Food',
  bankName: 'HDFC',
  accountMask: '1234',
  isDeleted: false,
  ...overrides,
});

const deepFreeze = (v) => {
  if (v && typeof v === 'object') {
    for (const child of Object.values(v)) deepFreeze(child);
    Object.freeze(v);
  }
  return v;
};

const likeTx = (t) => ({
  amountPaise: t.amountPaise,
  isIncome: t.isIncome,
  merchant: t.merchant,
  category: t.category,
  bank: t.bankName ?? '',
  mask: t.accountMask ?? '',
});

test('apply-to-past: category override matches live applyRules parity', () => {
  const rules = [rule()];
  const t = pastTx();
  const live = applyRules(rules, likeTx(t));
  const out = applyRulesToPast(rules, [t]);
  assert.equal(out.txs[0].category, live.category);
  assert.equal(out.txs[0].category, 'Dining');
  assert.equal(out.txs[0].merchant, 'Zomato');
  assert.equal(out.changedCount, 1);
  assert.equal(out.blockedCount, 0);
  assert.deepEqual(out.perRule, [{ ruleId: 'r1', matched: 1, changed: 1 }]);
});

test('apply-to-past: renameMerchant parity, other fields preserved on the copy', () => {
  const rules = [rule({ actions: [{ type: 'renameMerchant', value: 'Zomato Ltd' }] })];
  const t = pastTx({ note: 'keep me' });
  const live = applyRules(rules, likeTx(t));
  const out = applyRulesToPast(rules, [t]);
  assert.equal(out.txs[0].merchant, live.merchant);
  assert.equal(out.txs[0].category, 'Food');
  assert.equal(out.txs[0].bankName, 'HDFC');
  assert.equal(out.txs[0].accountMask, '1234');
  assert.equal(out.txs[0].note, 'keep me');
  assert.equal(out.txs[0].id, 't0');
  assert.notEqual(out.txs[0], t);
  assert.equal(t.merchant, 'Zomato');
});

test('apply-to-past: combined setCategory + renameMerchant in one rule', () => {
  const rules = [
    rule({
      actions: [
        { type: 'setCategory', value: 'Dining Out' },
        { type: 'renameMerchant', value: 'Zomato India' },
      ],
    }),
  ];
  const out = applyRulesToPast(rules, [pastTx()]);
  assert.equal(out.txs[0].category, 'Dining Out');
  assert.equal(out.txs[0].merchant, 'Zomato India');
  assert.equal(out.changedCount, 1);
});

test('apply-to-past: first match wins by engine order (priority asc)', () => {
  const rules = [
    rule({ id: 'second', priority: 2, actions: [{ type: 'setCategory', value: 'Second' }] }),
    rule({ id: 'first', priority: 1, actions: [{ type: 'setCategory', value: 'First' }] }),
  ];
  const out = applyRulesToPast(rules, [pastTx()]);
  assert.equal(out.txs[0].category, 'First');
  assert.deepEqual(out.perRule, [{ ruleId: 'first', matched: 1, changed: 1 }]);
});

test('apply-to-past: blockSave counts blocked but never deletes or rewrites the row', () => {
  const rules = [
    rule({
      id: 'blocker',
      priority: 1,
      actions: [
        { type: 'setCategory', value: 'Nope' },
        { type: 'blockSave' },
      ],
    }),
    rule({ id: 'later', priority: 2 }),
  ];
  const t1 = pastTx({ id: 't1' });
  const t2 = pastTx({ id: 't2', merchant: 'zomato again' });
  const out = applyRulesToPast(rules, [t1, t2]);
  assert.equal(out.txs.length, 2);
  assert.equal(out.txs[0], t1);
  assert.equal(out.txs[1], t2);
  assert.equal(out.blockedCount, 2);
  assert.equal(out.changedCount, 0);
  assert.deepEqual(out.perRule, [{ ruleId: 'blocker', matched: 2, changed: 0 }]);
});

test('apply-to-past: deleted rows are skipped entirely (same ref, never counted, never resurrected)', () => {
  const rules = [
    rule({ id: 'changer', priority: 1 }),
    rule({
      id: 'blocker',
      priority: 2,
      conditions: [cond({ value: 'zom' })],
      actions: [{ type: 'blockSave' }],
    }),
  ];
  const dead = pastTx({ id: 'dead', isDeleted: true });
  const live = pastTx({ id: 'live' });
  const out = applyRulesToPast(rules, [dead, live]);
  assert.equal(out.txs[0], dead);
  assert.equal(out.txs[0].isDeleted, true);
  assert.equal(out.txs[0].category, 'Food');
  assert.equal(out.changedCount, 1);
  assert.equal(out.blockedCount, 0);
  assert.deepEqual(out.perRule, [{ ruleId: 'changer', matched: 1, changed: 1 }]);
});

test('apply-to-past: userEdited rows are skipped entirely (never overwritten by rules)', () => {
  const rules = [rule({ id: 'changer', priority: 1 })];
  const manual = pastTx({ id: 'manual', userEdited: true });
  const auto = pastTx({ id: 'auto' });
  const out = applyRulesToPast(rules, [manual, auto]);
  assert.equal(out.txs[0], manual);
  assert.equal(out.txs[0].category, 'Food');
  assert.equal(out.txs[1].category, 'Dining');
  assert.equal(out.changedCount, 1);
  assert.deepEqual(out.perRule, [{ ruleId: 'changer', matched: 1, changed: 1 }]);
});

test('apply-to-past: deletedStack-shaped rows (no isDeleted flag) transform; its userEdited rows skip', () => {
  // The store's deletedStack holds the original live objects (isDeleted
  // untouched), so the apply path passes that array separately and the
  // transform must reach those rows; userEdited deleted rows still skip.
  const rules = [rule({ id: 'changer', priority: 1 })];
  const dead = pastTx({ id: 'dead', note: 'keep me' });
  delete dead.isDeleted;
  const deadManual = pastTx({ id: 'dead-manual', userEdited: true });
  delete deadManual.isDeleted;
  const out = applyRulesToPast(rules, [dead, deadManual]);
  assert.equal(out.txs[0].category, 'Dining');
  assert.equal(out.txs[0].note, 'keep me');
  assert.notEqual(out.txs[0], dead);
  assert.equal(out.txs[1], deadManual);
  assert.equal(out.changedCount, 1);
});

test('apply-to-past: no-match rows keep identity; result array is always new', () => {
  const rules = [rule({ conditions: [cond({ value: 'zzz' })] })];
  const t = pastTx();
  const input = [t];
  const out = applyRulesToPast(rules, input);
  assert.notEqual(out.txs, input);
  assert.equal(out.txs[0], t);
  assert.equal(out.changedCount, 0);
  assert.deepEqual(out.perRule, []);
});

test('apply-to-past: match whose outcome equals current values counts matched, not changed', () => {
  const rules = [
    rule({
      actions: [
        { type: 'setCategory', value: 'Food' },
        { type: 'renameMerchant', value: 'Zomato' },
      ],
    }),
  ];
  const t = pastTx();
  const out = applyRulesToPast(rules, [t]);
  assert.equal(out.txs[0], t);
  assert.equal(out.changedCount, 0);
  assert.deepEqual(out.perRule, [{ ruleId: 'r1', matched: 1, changed: 0 }]);
});

test('apply-to-past: bank/mask mapping bankName ?? "" and accountMask ?? ""', () => {
  const noBankRule = rule({
    id: 'nobank',
    priority: 1,
    conditions: [{ field: 'bank', op: 'eq', value: '' }],
    actions: [{ type: 'setCategory', value: 'NoBank' }],
  });
  const hdfcRule = rule({
    id: 'hdfc',
    priority: 2,
    conditions: [{ field: 'bank', op: 'eq', value: 'hdfc' }],
    actions: [{ type: 'setCategory', value: 'HdfcCat' }],
  });
  const maskRule = rule({
    id: 'mask1234',
    priority: 3,
    conditions: [{ field: 'mask', op: 'eq', value: '1234' }],
    actions: [{ type: 'setCategory', value: 'MaskCat' }],
  });
  const rules = [maskRule, hdfcRule, noBankRule];
  const noBank = pastTx({ id: 'a', bankName: null, accountMask: null });
  const withBank = pastTx({ id: 'b', bankName: 'HDFC', accountMask: '1234' });
  const out = applyRulesToPast(rules, [noBank, withBank]);
  assert.equal(out.txs[0].category, 'NoBank');
  assert.equal(out.txs[1].category, 'HdfcCat');
  assert.deepEqual(out.perRule, [
    { ruleId: 'nobank', matched: 1, changed: 1 },
    { ruleId: 'hdfc', matched: 1, changed: 1 },
  ]);
});

test('apply-to-past: perRule counts exact and ordered priority asc, createdAtMs desc, id asc', () => {
  const mk = (id, priority, createdAtMs, needle) =>
    rule({
      id,
      priority,
      createdAtMs,
      conditions: [cond({ value: needle })],
      actions: [{ type: 'setCategory', value: `Cat-${id}` }],
    });
  const rules = [
    mk('b-id', 1, 100, 'beta'),
    mk('a-id', 1, 100, 'alpha'),
    mk('new-rule', 1, 200, 'gamma'),
    mk('p0-rule', 0, 50, 'delta'),
  ];
  // Encounter order is the reverse of engine order on purpose.
  const txs = [
    pastTx({ id: '1', merchant: 'beta store' }),
    pastTx({ id: '2', merchant: 'alpha store' }),
    pastTx({ id: '3', merchant: 'gamma store' }),
    pastTx({ id: '4', merchant: 'delta store' }),
    pastTx({ id: '5', merchant: 'beta again' }),
  ];
  const out = applyRulesToPast(rules, txs);
  assert.deepEqual(out.perRule, [
    { ruleId: 'p0-rule', matched: 1, changed: 1 },
    { ruleId: 'new-rule', matched: 1, changed: 1 },
    { ruleId: 'a-id', matched: 1, changed: 1 },
    { ruleId: 'b-id', matched: 2, changed: 2 },
  ]);
  assert.equal(out.changedCount, 5);
});

test('apply-to-past: invalid and disabled rules are skipped by the engine, valid fallback fires', () => {
  const invalid = rule({
    id: 'bad',
    priority: 1,
    conditions: [{ field: 'amountPaise', op: 'between', value: [500, 100] }],
  });
  const disabled = rule({ id: 'off', priority: 1, enabled: false });
  const valid = rule({ id: 'good', priority: 2, actions: [{ type: 'setCategory', value: 'Good' }] });
  assert.equal(validateRule(invalid).ok, false);
  const out = applyRulesToPast([invalid, disabled, valid], [pastTx()]);
  assert.equal(out.txs[0].category, 'Good');
  assert.deepEqual(out.perRule, [{ ruleId: 'good', matched: 1, changed: 1 }]);
});

test('apply-to-past: frozen rules and frozen txs are never mutated', () => {
  const rules = deepFreeze([
    rule({ id: 'second', priority: 2, actions: [{ type: 'setCategory', value: 'Second' }] }),
    rule({ id: 'first', priority: 1, actions: [{ type: 'setCategory', value: 'First' }] }),
  ]);
  const t = deepFreeze(pastTx());
  const input = deepFreeze([t]);
  const before = JSON.stringify({ rules, t });
  const out = applyRulesToPast(rules, input);
  assert.equal(out.txs[0].category, 'First');
  assert.notEqual(out.txs[0], t);
  assert.equal(JSON.stringify({ rules, t }), before);
  assert.equal(rules[0].id, 'second');
});

test('apply-to-past: empty rules and empty history yield zero counts and a fresh array', () => {
  const t = pastTx();
  const out = applyRulesToPast([], [t]);
  assert.equal(out.txs[0], t);
  assert.equal(out.changedCount, 0);
  assert.equal(out.blockedCount, 0);
  assert.deepEqual(out.perRule, []);
  const empty = applyRulesToPast([rule()], []);
  assert.deepEqual(empty.txs, []);
  assert.equal(empty.changedCount, 0);
});

// ---- parseRulesImport ----

const okRule = (id, overrides = {}) => rule({ id, ...overrides });

test('parseRulesImport: accepts a bare array root', () => {
  const res = parseRulesImport(JSON.stringify([okRule('a'), okRule('b')]));
  assert.deepEqual(res.rules.map((r) => r.id), ['a', 'b']);
  assert.equal(res.skipped, 0);
  assert.deepEqual(res.errors, []);
});

test('parseRulesImport: accepts an object root with a rules array', () => {
  const text = JSON.stringify({ app: 'kharcha-rules', version: 1, rules: [okRule('x')] });
  const res = parseRulesImport(text);
  assert.deepEqual(res.rules.map((r) => r.id), ['x']);
  assert.equal(res.skipped, 0);
  assert.deepEqual(res.errors, []);
});

test('parseRulesImport: not-json input yields the not-json error and no skips', () => {
  assert.deepEqual(parseRulesImport('this is not json'), {
    rules: [],
    skipped: 0,
    errors: ['not-json'],
  });
  assert.deepEqual(parseRulesImport(''), { rules: [], skipped: 0, errors: ['not-json'] });
});

test('parseRulesImport: valid JSON with the wrong root shape is invalid-root', () => {
  for (const text of ['42', '"hi"', 'null', '{"foo":1}', '{"rules":42}', '{"rules":null}']) {
    assert.deepEqual(parseRulesImport(text), { rules: [], skipped: 0, errors: ['invalid-root'] }, text);
  }
});

test('parseRulesImport: mixed valid/invalid rows are skipped and counted, never partial-validated', () => {
  const bad = rule({
    id: 'bad',
    conditions: [{ field: 'amountPaise', op: 'between', value: [500, 100] }],
  });
  const rows = [okRule('keep-1'), null, 42, bad, okRule('keep-2')];
  const res = parseRulesImport(JSON.stringify(rows));
  assert.deepEqual(res.rules.map((r) => r.id), ['keep-1', 'keep-2']);
  assert.equal(res.skipped, 3);
  assert.equal(res.errors.length, 3);
  assert.match(res.errors[0], /^row 1: /);
  assert.match(res.errors[1], /^row 2: /);
  assert.match(res.errors[2], /^row 3: /);
  for (const r of res.rules) assert.equal(validateRule(r).ok, true);
});

test('parseRulesImport: duplicate id within file is first-wins, rest skipped as duplicate-id', () => {
  const rows = [okRule('dup', { name: 'First' }), okRule('dup', { name: 'Second' }), okRule('other')];
  const res = parseRulesImport(JSON.stringify(rows));
  assert.deepEqual(res.rules.map((r) => r.id), ['dup', 'other']);
  assert.equal(res.rules[0].name, 'First');
  assert.equal(res.skipped, 1);
  assert.deepEqual(res.errors, ['row 1: duplicate-id']);
});

test('parseRulesImport: caps accepted rules at 100, rest skipped and counted', () => {
  const rows = Array.from({ length: 105 }, (_, i) => okRule(`r-${i}`));
  const res = parseRulesImport(JSON.stringify(rows));
  assert.equal(res.rules.length, 100);
  assert.equal(res.rules[0].id, 'r-0');
  assert.equal(res.rules[99].id, 'r-99');
  assert.equal(res.skipped, 5);
});

test('parseRulesImport: errors are capped at 20 while skipped keeps counting', () => {
  const rows = Array.from({ length: 30 }, () => null);
  const res = parseRulesImport(JSON.stringify(rows));
  assert.equal(res.rules.length, 0);
  assert.equal(res.skipped, 30);
  assert.equal(res.errors.length, 20);
  assert.match(res.errors[0], /^row 0: /);
  assert.match(res.errors[19], /^row 19: /);
});

test('parseRulesImport: accepted rules are the validateRule-normalized forms (ids kept as-is)', () => {
  const res = parseRulesImport(JSON.stringify([okRule('  spaced  ', { name: '  Padded  ' })]));
  assert.equal(res.rules.length, 1);
  assert.equal(res.rules[0].id, 'spaced');
  assert.equal(res.rules[0].name, 'Padded');
});

// ---- serializeRulesExport ----

test('serializeRulesExport: envelope, pretty 2-space, system flag exported when present', () => {
  const text = serializeRulesExport([okRule('sys', { system: true }), okRule('plain')]);
  assert.ok(text.startsWith('{\n  "app": "kharcha-rules"'));
  const parsed = JSON.parse(text);
  assert.equal(parsed.app, 'kharcha-rules');
  assert.equal(parsed.version, 1);
  assert.equal(parsed.rules[0].system, true);
  assert.equal('system' in parsed.rules[1], false);
});

test('serializeRulesExport: usageCount (store-only) is stripped', () => {
  const stored = { ...okRule('stored'), usageCount: 7 };
  const text = serializeRulesExport([stored]);
  const parsed = JSON.parse(text);
  assert.equal(parsed.rules.length, 1);
  assert.equal('usageCount' in parsed.rules[0], false);
  assert.equal(validateRule(parsed.rules[0]).ok, true);
});

test('serializeRulesExport: invalid rules are omitted so the export re-imports cleanly', () => {
  const bad = rule({
    id: 'bad',
    conditions: [{ field: 'amountPaise', op: 'between', value: [500, 100] }],
  });
  const parsed = JSON.parse(serializeRulesExport([okRule('good'), bad]));
  assert.deepEqual(parsed.rules.map((r) => r.id), ['good']);
});

test('export round-trip: parse(serialize(rules)) equals the validate-ok set', () => {
  const rules = [
    okRule('one', {
      system: true,
      actions: [
        { type: 'setCategory', value: 'Dining' },
        { type: 'renameMerchant', value: 'Zomato' },
      ],
    }),
    okRule('two', {
      priority: 5,
      createdAtMs: 42,
      conditions: [{ field: 'amountPaise', op: 'between', value: [100, 200] }],
      actions: [{ type: 'blockSave' }],
    }),
    { ...okRule('three'), usageCount: 3 },
  ];
  const res = parseRulesImport(serializeRulesExport(rules));
  assert.equal(res.skipped, 0);
  assert.deepEqual(res.errors, []);
  const expected = rules
    .map((r) => {
      const { usageCount, ...rest } = r;
      void usageCount;
      const v = validateRule(rest);
      return v.ok ? v.rule : null;
    })
    .filter((r) => r !== null);
  assert.deepEqual(res.rules, expected);
});
