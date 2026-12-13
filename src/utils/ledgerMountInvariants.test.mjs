// Wave C C1 (memo10 P1-4): Ledger sheet/dialog mounts are conditional on
// their open state (Profile PR27 pattern) instead of always-mounted —
// an always-mounted Modal sheet pays mount/render cost on every Ledger
// render and keeps stale internal state alive between opens. Static-scan
// limits: proves the conditional literals exist in ledger.tsx, not the
// runtime mount behaviour (device pass owns that).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const ledger = readFileSync(new URL('../../app/(tabs)/ledger.tsx', import.meta.url), 'utf8');

test('C1: TransactionEditModal mounts only when a tx is selected', () => {
  assert.match(
    ledger,
    /\{selectedTx && \(\s*<TransactionEditModal tx=\{selectedTx\}/,
    'TransactionEditModal is not conditionally mounted on selectedTx (always-mounted regression)',
  );
});

test('C1: UnsortedWalk mounts only when showWalk is true', () => {
  assert.match(
    ledger,
    /\{showWalk && \(?\s*<UnsortedWalk visible=\{showWalk\}/,
    'UnsortedWalk is not conditionally mounted on showWalk',
  );
});

test('C1: TransactionFiltersSheet mounts only when filtersVisible is true', () => {
  assert.match(
    ledger,
    /\{filtersVisible && \(\s*<TransactionFiltersSheet\s+visible=\{filtersVisible\}/,
    'TransactionFiltersSheet is not conditionally mounted on filtersVisible',
  );
});
