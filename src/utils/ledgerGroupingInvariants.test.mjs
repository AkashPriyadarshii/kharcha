// Machine-checkable ledger grouping / Dialog / empty-state invariants
// (node-runnable source scans). When the ledger is sorted newest-first it
// groups rows under per-day headers with a day spend total; the sort and
// batch-delete confirmations use the canonical Dialog component (no raw
// RN Modal left in the screen); and the empty-ledger CTA honestly routes
// to the SMS checkup it promises instead of Pulse.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const ledger = R('../../app/(tabs)/ledger.tsx');

test('Ledger grouping: FlashList data is buildDayRows gated on newest sort', () => {
  assert.match(ledger, /import \{ buildDayRows[^}]*\} from '\.\.\/\.\.\/src\/utils\/ledgerDays'/);
  assert.ok(ledger.includes("sortKey === 'newest'"), 'grouping gate on newest sort not found');
  assert.ok(ledger.includes('buildDayRows(sortedFiltered)'), 'buildDayRows(sortedFiltered) call not found');
  assert.ok(ledger.includes('data={listRows}'), 'FlashList must render the grouped listRows');
});

test('Ledger grouping: non-newest sorts fall back to plain tx rows in the same shape', () => {
  assert.ok(
    ledger.includes("type: 'tx'") && ledger.includes('tx'),
    'plain {type:tx} fallback mapping not found',
  );
  // M5: fallback rows carry precomputed edges (first/last of the flat list).
  assert.match(ledger, /map\(\(tx, idx\) => \(\{ type: 'tx', tx, isFirstInGroup: idx === 0, isLastInGroup: idx === sortedFiltered\.length - 1 \}\)\)/);
});

test('M5 Ledger: renderItem reads precomputed edges, listRows dropped from deps', () => {
  assert.ok(ledger.includes('item.isFirstInGroup'), 'renderItem must read item.isFirstInGroup');
  assert.ok(ledger.includes('item.isLastInGroup'), 'renderItem must read item.isLastInGroup');
  assert.ok(!ledger.includes('listRows[index'), 'renderItem must not index listRows for edges');
  const depsIdx = ledger.indexOf('handleSplit, listRows]');
  assert.ok(depsIdx === -1, 'listRows must be dropped from renderItem deps (M5)');
  // No entering/layout animations on Ledger rows (list policy).
  assert.ok(!ledger.includes('entering='), 'Ledger rows must not use entering animations');
  assert.ok(!ledger.includes('itemLayoutAnimation'), 'Ledger must not use itemLayoutAnimation');
});

test('Ledger grouping: keyExtractor distinguishes header and tx rows', () => {
  assert.ok(ledger.includes('item.key'), 'keyExtractor must return the header row key');
  assert.ok(ledger.includes('`tx:${item.tx.id}`'), 'keyExtractor must prefix tx rows with tx:');
});

test('Ledger grouping: header row renders date label + day total, not pressable/selectable', () => {
  const branchIdx = ledger.indexOf("item.type === 'header'");
  assert.ok(branchIdx > 0, 'renderItem header branch not found');
  const endIdx = ledger.indexOf('const tx = item.tx', branchIdx);
  assert.ok(endIdx > branchIdx, 'header branch end (tx unwrap) not found');
  const branch = ledger.slice(branchIdx, endIdx);
  assert.ok(
    branch.includes('formatDateDefault(item.dateMs, dateFormat)'),
    'header must render its date via the app date formatter + preference',
  );
  assert.ok(
    branch.includes('formatPaise(item.daySpendPaise)'),
    'header must render the day total via formatPaise',
  );
  assert.ok(branch.includes('Type.value'), 'day total must use Type.value (tabular)');
  assert.ok(!branch.includes('Pressable'), 'day header must not be pressable');
  assert.ok(!branch.includes('onPress'), 'day header must have no press handler');
  assert.ok(!branch.includes('TransactionRow'), 'day header must not render a transaction row');
});

test('Ledger modals: sort + batch delete use canonical Dialog, zero raw <Modal', () => {
  assert.match(ledger, /import \{ Dialog \} from '\.\.\/\.\.\/src\/components\/Dialog'/);
  const dialogCount = ledger.split('<Dialog').length - 1;
  assert.ok(dialogCount >= 2, `expected >= 2 <Dialog usages (sort + delete), found ${dialogCount}`);
  assert.equal(ledger.split('<Modal').length - 1, 0, 'ledger.tsx must contain zero raw <Modal elements');
  assert.ok(ledger.includes('title="Sort transactions"'), 'sort Dialog title not found');
  assert.ok(ledger.includes('title="Delete transactions?"'), 'delete Dialog title not found');
  // destructive must sit on the same <Dialog tag as the title (the tag
  // contains `=>` in onRequestClose, so slice rather than [^>]*).
  const titleIdx = ledger.indexOf('title="Delete transactions?"');
  const tagStart = ledger.lastIndexOf('<Dialog', titleIdx);
  assert.ok(tagStart > 0, 'delete <Dialog tag not found');
  assert.ok(
    ledger.slice(tagStart, titleIdx).includes('destructive'),
    'delete Dialog must carry the destructive prop',
  );
});

test('Ledger empty state: CTA promises and routes to SMS checkup', () => {
  assert.ok(ledger.includes("'Scan SMS inbox'"), 'empty CTA label "Scan SMS inbox" not found');
  assert.ok(ledger.includes("'/settings-sms-checkup'"), 'empty CTA route /settings-sms-checkup not found');
  assert.ok(!ledger.includes("'Go to Pulse'"), 'stale Go to Pulse CTA must be gone');
  const ctaIdx = ledger.indexOf("'Scan SMS inbox'");
  const routeIdx = ledger.indexOf("'/settings-sms-checkup'", ctaIdx);
  assert.ok(routeIdx > ctaIdx, 'SMS checkup route must follow the Scan SMS inbox label');
});
