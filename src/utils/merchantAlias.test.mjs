import test from 'node:test';
import assert from 'node:assert/strict';
import {
  learnAlias,
  normalizeMerchantKey,
  pruneAliases,
  resolveAlias,
  sanitizeAliasMap,
} from './merchantAlias.ts';

test('learn + resolve round-trip', () => {
  const m = learnAlias({}, 'AMZN MKTPL*IN MK', 'Amazon Marketplace');
  assert.equal(resolveAlias(m, 'AMZN MKTPL*IN MK'), 'Amazon Marketplace');
  assert.equal(resolveAlias(m, 'amzn mktpl in mk'), 'Amazon Marketplace');
  assert.equal(resolveAlias(m, 'Zomato'), null);
});

test('normalization equivalence: case, space, punctuation variants hit same key', () => {
  assert.equal(normalizeMerchantKey('  SwIgGy   Ltd. '), 'swiggy ltd');
  assert.equal(normalizeMerchantKey('swiggy-ltd'), 'swiggy ltd');
  assert.equal(normalizeMerchantKey('SWIGGY/LTD!!'), 'swiggy ltd');
  assert.equal(normalizeMerchantKey("McDonald's"), 'mcdonalds');
  assert.equal(normalizeMerchantKey('McDonalds'), 'mcdonalds');
  assert.equal(normalizeMerchantKey('UPI  Payment'), 'upi payment');

  const m = learnAlias({}, 'SWIGGY/LTD!!', 'Swiggy');
  assert.equal(resolveAlias(m, ' swiggy ltd '), 'Swiggy');
  assert.equal(resolveAlias(m, "swiggy-ltd"), 'Swiggy');
});

test('blank and punctuation-only keys normalize to empty, resolve to null', () => {
  assert.equal(normalizeMerchantKey(''), '');
  assert.equal(normalizeMerchantKey('   '), '');
  assert.equal(normalizeMerchantKey('!!!'), '');
  assert.equal(resolveAlias({ a: 'A' }, ''), null);
  assert.equal(resolveAlias({ a: 'A' }, '  '), null);
  assert.equal(resolveAlias({ a: 'A' }, '!!!'), null);
});

test('blank raw/clean and self-alias are ignored', () => {
  assert.deepEqual(learnAlias({}, '', 'Clean'), {});
  assert.deepEqual(learnAlias({}, '   ', 'Clean'), {});
  assert.deepEqual(learnAlias({}, 'Raw Merchant', ''), {});
  assert.deepEqual(learnAlias({}, 'Raw Merchant', '   '), {});
  assert.deepEqual(learnAlias({}, 'Zomato', ' zomato '), {});
  assert.deepEqual(learnAlias({}, 'Zomato Ltd.', 'zomato ltd'), {});
  assert.deepEqual(learnAlias({}, 'Zomato!', 'zomato'), {});
});

test('clean name is trimmed and whitespace-collapsed for storage', () => {
  const m = learnAlias({}, 'raw merchant', '  Clean   Name ');
  assert.equal(resolveAlias(m, 'RAW  MERCHANT'), 'Clean Name');
});

test('re-learning a key overwrites the clean name without duplicating', () => {
  let m = learnAlias({}, 'Raw Merchant', 'First');
  m = learnAlias(m, 'raw-merchant', 'Second');
  assert.deepEqual(m, { 'raw merchant': 'Second' });
});

test('immutability: frozen input is never mutated', () => {
  const frozen = Object.freeze({ 'raw a': 'A' });
  const learned = learnAlias(frozen, 'Raw B', 'B');
  assert.notEqual(learned, frozen);
  assert.deepEqual(frozen, { 'raw a': 'A' });
  assert.deepEqual(learned, { 'raw a': 'A', 'raw b': 'B' });

  const overwritten = learnAlias(frozen, 'raw a', 'A2');
  assert.notEqual(overwritten, frozen);
  assert.deepEqual(frozen, { 'raw a': 'A' });
  assert.equal(resolveAlias(overwritten, 'raw a'), 'A2');

  const pruned = pruneAliases(frozen, []);
  assert.notEqual(pruned, frozen);
  assert.deepEqual(frozen, { 'raw a': 'A' });
  assert.deepEqual(pruned, {});
});

test('cap rule: adding a new key past 500 evicts the lexicographically smallest key', () => {
  const big = {};
  for (let i = 0; i < 500; i += 1) big[`merchant ${i}`] = `Clean ${i}`;

  const out = learnAlias(big, 'merchant 500', 'Clean 500');
  assert.equal(Object.keys(out).length, 500);
  assert.equal(resolveAlias(out, 'merchant 0'), null);
  assert.equal(resolveAlias(out, 'merchant 1'), 'Clean 1');
  assert.equal(resolveAlias(out, 'merchant 500'), 'Clean 500');
  assert.equal(Object.keys(big).length, 500);

  const out2 = learnAlias(out, 'merchant 501', 'Clean 501');
  assert.equal(Object.keys(out2).length, 500);
  assert.equal(resolveAlias(out2, 'merchant 1'), null);
  assert.equal(resolveAlias(out2, 'merchant 501'), 'Clean 501');
});

test('cap rule: updating an existing key at cap evicts nothing', () => {
  const big = {};
  for (let i = 0; i < 500; i += 1) big[`merchant ${i}`] = `Clean ${i}`;

  const updated = learnAlias(big, 'merchant 0', 'Clean Zero');
  assert.equal(Object.keys(updated).length, 500);
  assert.equal(resolveAlias(updated, 'merchant 0'), 'Clean Zero');
  assert.equal(resolveAlias(updated, 'merchant 1'), 'Clean 1');

  const next = learnAlias(updated, 'merchant 500', 'Clean 500');
  assert.equal(resolveAlias(next, 'merchant 0'), null);
  assert.equal(resolveAlias(next, 'merchant 500'), 'Clean 500');
});

test('prune drops clean names outside the valid set, case-sensitively', () => {
  const m = { a: 'Alpha', b: 'Beta', c: 'Gamma' };
  assert.deepEqual(pruneAliases(m, ['Alpha', 'Gamma']), { a: 'Alpha', c: 'Gamma' });
  assert.deepEqual(pruneAliases(m, ['alpha']), {});
  assert.deepEqual(pruneAliases(m, []), {});
  assert.deepEqual(m, { a: 'Alpha', b: 'Beta', c: 'Gamma' });
});

test('prune without a valid set returns an unchanged copy', () => {
  const m = { a: 'Alpha', b: 'Beta' };
  const out = pruneAliases(m);
  assert.deepEqual(out, m);
  assert.notEqual(out, m);
});

test('JSON round-trip preserves aliases', () => {
  let m = learnAlias({}, 'AMZN MKTPL*IN', 'Amazon');
  m = learnAlias(m, 'zomato ltd', 'Zomato');
  const parsed = JSON.parse(JSON.stringify(m));
  assert.deepEqual(parsed, m);
  assert.equal(resolveAlias(parsed, 'amzn mktpl in'), 'Amazon');
  assert.equal(resolveAlias(parsed, 'ZOMATO LTD.'), 'Zomato');
});

test('sanitizeAliasMap returns {} for non-object, null, and array inputs', () => {
  assert.deepEqual(sanitizeAliasMap(null), {});
  assert.deepEqual(sanitizeAliasMap(undefined), {});
  assert.deepEqual(sanitizeAliasMap(123), {});
  assert.deepEqual(sanitizeAliasMap('aliases'), {});
  assert.deepEqual(sanitizeAliasMap(true), {});
  assert.deepEqual(sanitizeAliasMap([]), {});
  assert.deepEqual(sanitizeAliasMap(['a']), {});
});

test('sanitizeAliasMap drops garbage values, blank/self-alias values, and non-normalized keys', () => {
  const crafted = JSON.parse(
    '{"__proto__":"Polluted","a":123,"b":null,"c":"   ","d":"Alpha","e":{},"f":[],"constructor":"Ctor Clean",'
      + '"Bad Key":"Nope","UPPER":"Nope","double  space":"Nope","trailing ":"Nope","zomato":"zomato",'
      + '"hello world":"  Hello World "}',
  );
  const out = sanitizeAliasMap(crafted);
  assert.equal(Object.prototype.hasOwnProperty.call(out, '__proto__'), false);
  assert.equal({}.polluted, undefined);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'a'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'b'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'c'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'e'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'f'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'Bad Key'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'UPPER'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'double  space'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'trailing '), false);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'zomato'), false);
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'hello world'), false);
  assert.equal(out.d, 'Alpha');
  assert.equal(Object.prototype.hasOwnProperty.call(out, 'constructor'), true);
  assert.equal(out.constructor, 'Ctor Clean');
  assert.equal(Object.getPrototypeOf(out), Object.prototype);
});

test('pruneAliases never throws on persisted garbage values', () => {
  const garbage = { a: 123, b: null, c: {}, d: [], e: 'Alpha', f: '   ', g: 'zomato', zomato: 'zomato' };
  assert.deepEqual(pruneAliases(garbage, ['Alpha']), { e: 'Alpha' });
  assert.deepEqual(pruneAliases(garbage), { e: 'Alpha', g: 'zomato' });
  assert.deepEqual(pruneAliases(null, ['Alpha']), {});
  assert.deepEqual(pruneAliases(undefined), {});
});

test('cap eviction is lexicographic, not numeric Object.keys order (integer-like keys)', () => {
  const big = { 2: 'Clean 2', 10: 'Clean 10' };
  for (let i = 0; i < 498; i += 1) big[`merchant ${i}`] = `Clean ${i}`;
  assert.equal(Object.keys(big).length, 500);

  // Lexicographically "10" < "2" < "merchant ..."; Object.keys numeric
  // order would instead evict "2" first.
  const out = learnAlias(big, 'new merchant', 'Clean New');
  assert.equal(Object.keys(out).length, 500);
  assert.equal(resolveAlias(out, '10'), null);
  assert.equal(resolveAlias(out, '2'), 'Clean 2');
  assert.equal(resolveAlias(out, 'new merchant'), 'Clean New');

  // Same after a JSON round-trip (key order must not matter).
  const parsed = JSON.parse(JSON.stringify(big));
  const out2 = learnAlias(parsed, 'new merchant', 'Clean New');
  assert.equal(resolveAlias(out2, '10'), null);
  assert.equal(resolveAlias(out2, '2'), 'Clean 2');

  // Next eviction takes "2" (now the lexicographically smallest).
  const out3 = learnAlias(out, 'another merchant', 'Clean Another');
  assert.equal(resolveAlias(out3, '2'), null);
  assert.equal(resolveAlias(out3, 'another merchant'), 'Clean Another');
});
