// Scan-receipt invariants: scan success copy must reflect store truth.
// drainSms returns { saved, refreshed, ran }; callers may only claim
// "Synced/Imported" when refreshed, must not claim "Up to date" when the
// scan did not run, and must not promise a 30d window they do not scan.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const store = R('../store/useKharchaStore.ts');
const insights = R('../../app/(tabs)/insights.tsx');
const pss = R('../components/ProfileSettingsSections.tsx');
const checkup = R('../../app/settings-sms-checkup.tsx');

function sliceBetween(src, startMarker, endMarker, label) {
  const start = src.indexOf(startMarker);
  assert.ok(start > -1, `${label}: start marker not found: ${startMarker}`);
  const end = src.indexOf(endMarker, start);
  assert.ok(end > start, `${label}: end marker not found after start: ${endMarker}`);
  return src.slice(start, end);
}

const drainSlice = () =>
  sliceBetween(store, 'drainSms: async', 'exportJsonBackup', 'drainSms');
const insightsScanSlice = () =>
  sliceBetween(insights, 'const handleScanSms', 'const footer', 'insights handleScanSms');
const insightsFooterSlice = () =>
  sliceBetween(insights, 'const footer', 'const keyExtractor', 'insights footer');
const pssScanSlice = () =>
  sliceBetween(pss, 'const runSmsScan', 'const handleExportCsv', 'PSS runSmsScan');
const checkupScanSlice = () =>
  sliceBetween(checkup, 'const onScanAgain', '// A running record', 'checkup onScanAgain');
const checkupCountersSlice = () =>
  sliceBetween(checkup, 'const counts', 'const windowLine', 'checkup counts');

test('store interface: drainSms returns a {saved, refreshed, ran} receipt', () => {
  assert.match(
    store,
    /drainSms: \(\) => Promise<\{ saved: number; refreshed: boolean; ran: boolean \}>/,
    'drainSms interface type must be Promise<{ saved: number; refreshed: boolean; ran: boolean }>',
  );
});

test('drainSms returns the receipt on every path (never a bare count)', () => {
  const slice = drainSlice();
  assert.match(
    slice,
    /return \{ saved: 0, refreshed: false, ran: false \}/,
    'permission-denied early return must be {saved:0, refreshed:false, ran:false}',
  );
  assert.match(
    slice,
    /return \{ saved: count, refreshed, ran: result\.ran \}/,
    'main return must be {saved: count, refreshed, ran: result.ran}',
  );
  assert.match(
    slice,
    /refreshed = result\.ran/,
    'count==0 branch must treat refreshed as result.ran',
  );
  assert.ok(!/return count;/.test(slice), 'drainSms must not return the bare native saved count');
  // Watermark gating from hydrateRefreshInvariants must be preserved.
  assert.ok(slice.includes('refreshed && result.ran'), 'watermark gate must stay refreshed && result.ran');
});

test('insights scan copy is gated on the receipt (ran / refreshed)', () => {
  const slice = insightsScanSlice();
  assert.ok(slice.includes('const { saved, refreshed, ran } = await drainSms();'), 'insights must destructure the receipt');
  assert.ok(
    slice.includes('Scan did not run. Check SMS permission in Settings, then retry.'),
    '!ran copy must be present',
  );
  assert.ok(
    slice.includes('Synced ${saved} new SMS transaction'),
    'Synced copy must be gated on refreshed and use saved',
  );
  assert.ok(
    slice.includes('saved > 0 && refreshed'),
    'Synced branch must be gated on saved>0 && refreshed',
  );
  assert.ok(
    slice.includes('Saved ${saved} on this device — reopen the app to see them.'),
    'saved-but-not-refreshed copy must be present',
  );
  assert.ok(
    slice.includes('No new transactions in recent SMS.'),
    'saved==0 && ran copy must be present',
  );
  assert.ok(!slice.includes('Synced ${count}'), 'no unconditional Synced ${count} may remain');
  assert.ok(!slice.includes('const count = await drainSms();'), 'insights must not read drainSms as a bare count');
});

test('insights footer button does not promise a 30d scan', () => {
  const slice = insightsFooterSlice();
  assert.ok(slice.includes("'Scan SMS inbox'"), 'footer label must be Scan SMS inbox');
  assert.ok(!slice.includes('30d'), 'footer slice must not contain a 30d promise');
});

test('PSS scan copy is gated on the receipt and keeps the READ/RECEIVE split', () => {
  const slice = pssScanSlice();
  assert.ok(slice.includes('const { saved, refreshed, ran } = await drainSms();'), 'PSS must destructure the receipt');
  assert.ok(slice.includes('saved > 0 && !refreshed'), 'PSS saved-but-not-refreshed branch must check !refreshed');
  assert.ok(
    slice.includes('Saved ${saved} on this device — reopen the app to see them.'),
    'PSS saved-but-not-refreshed copy must be present',
  );
  assert.ok(
    slice.includes('Scan did not run. Check SMS permission in Settings, then retry.'),
    'PSS !ran copy must be present',
  );
  assert.ok(slice.includes('Imported ${saved} new'), 'Imported copy must use saved (refreshed-gated below)');
  assert.ok(!slice.includes('Imported ${count} new'), 'no unconditional Imported ${count} may remain');
  assert.ok(!slice.includes('const count = await drainSms();'), 'PSS must not read drainSms as a bare count');
  // Existing split reporting stays intact.
  assert.ok(slice.includes('Inbox access off · realtime on'), 'READ/RECEIVE split (read off) must stay');
  assert.ok(slice.includes('Up to date · realtime SMS off'), 'READ/RECEIVE split (receive off) must stay');
});

test('PSS saved==0 branch checks !ran before claiming up to date', () => {
  const start = pss.indexOf('if (saved === 0');
  assert.ok(start > 0, 'PSS saved==0 block not found');
  const blockEnd = pss.indexOf('if (!ran)', pss.indexOf("'Up to date · realtime SMS off'", start));
  assert.ok(blockEnd > start, 'saved==0 block close (outer !ran) not found after up-to-date copy');
  const block = pss.slice(start, blockEnd);
  const ranIdx = block.indexOf('if (!ran)');
  const upToDateIdx = block.indexOf("'Up to date · realtime SMS off'");
  assert.ok(ranIdx > -1, 'saved==0 block must check !ran');
  assert.ok(upToDateIdx > -1, 'saved==0 block must keep the realtime-off copy');
  assert.ok(ranIdx < upToDateIdx, '!ran must precede the up-to-date copy');
});

test('PSS scan row label does not promise 30 days', () => {
  assert.ok(!pss.includes('Scan 30d SMS'), 'PSS must not render a Scan 30d SMS label');
  assert.ok(pss.includes("'Scan SMS inbox'"), 'PSS scan row title must be Scan SMS inbox');
});

test('checkup scan handler uses the receipt fields', () => {
  const slice = checkupScanSlice();
  assert.ok(slice.includes('const { saved, refreshed, ran } = await drainSms();'), 'checkup must destructure the receipt');
  assert.ok(slice.includes('!ran'), 'checkup must branch on !ran');
  assert.ok(
    slice.includes('Saved ${saved} on this device — reopen the app to see them.'),
    'checkup saved-but-not-refreshed copy must be present',
  );
  assert.ok(!slice.includes('const count = await drainSms();'), 'checkup must not read drainSms as a bare count');
});

test('checkup Parsed/Duplicates counters render — (native values are hard-coded 0s)', () => {
  const slice = checkupCountersSlice();
  assert.ok(slice.includes("{ label: 'Parsed', value: '—' }"), 'Parsed counter must render —');
  assert.ok(slice.includes("{ label: 'Duplicates', value: '—' }"), 'Duplicates counter must render —');
  assert.ok(!slice.includes('latest.parsed'), 'Parsed must not render latest.parsed');
  assert.ok(!slice.includes('latest.duplicates'), 'Duplicates must not render latest.duplicates');
  // Honest counters stay.
  assert.ok(slice.includes('latest.examined'), 'Examined counter must stay');
  assert.ok(slice.includes('latest.saved'), 'Saved counter must stay');
  assert.ok(slice.includes('latest.failed'), 'Failed counter must stay');
});
