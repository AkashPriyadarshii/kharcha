import test from 'node:test';
import assert from 'node:assert/strict';
import { formatDiagnostics, transactionCountBucket } from './diagnostics.ts';

const BASE = {
  version: '1.0.1',
  build: '2',
  os: 'Android 14',
  arch: 'arm64-v8a',
  deviceModel: 'Xiaomi 22111317PI',
  listenerEnabled: true,
  listenerBound: true,
  smsAccess: true,
  transactionCount: 412,
  unrecognizedCount: 3,
};

test('formatDiagnostics produces whitelisted support block', () => {
  const out = formatDiagnostics(BASE);
  assert.equal(
    out,
    [
      'Kharcha 1.0.1 (2) · Android 14 · arm64-v8a',
      'Device: Xiaomi 22111317PI',
      'Capture: notification listener on, SMS access on',
      'Ledger: 100–500 transactions · 3 unrecognized SMS',
    ].join('\n')
  );
});

test('formatDiagnostics omits device line when model is null', () => {
  const out = formatDiagnostics({ ...BASE, deviceModel: null });
  assert.ok(!out.includes('Device:'));
});

test('formatDiagnostics reports reconnecting and disabled capture states', () => {
  assert.ok(
    formatDiagnostics({ ...BASE, listenerBound: false }).includes(
      'notification listener reconnecting'
    )
  );
  assert.ok(
    formatDiagnostics({ ...BASE, listenerEnabled: false, smsAccess: false }).includes(
      'notification listener off, SMS access off'
    )
  );
});

test('formatDiagnostics reports inbox and realtime SMS grants separately', () => {
  assert.ok(
    formatDiagnostics({ ...BASE, smsRealtimeAccess: false }).includes(
      'SMS inbox on, realtime off'
    )
  );
  assert.ok(
    formatDiagnostics({ ...BASE, smsAccess: false, smsRealtimeAccess: true }).includes(
      'realtime SMS on, inbox off'
    )
  );
});

test('transactionCountBucket buckets without exact counts', () => {
  assert.equal(transactionCountBucket(0), '0 transactions');
  assert.equal(transactionCountBucket(1), '1 transaction');
  assert.equal(transactionCountBucket(7), '7 transactions');
  assert.equal(transactionCountBucket(42), '10–100 transactions');
  assert.equal(transactionCountBucket(412), '100–500 transactions');
  assert.equal(transactionCountBucket(5000), '500+ transactions');
});
