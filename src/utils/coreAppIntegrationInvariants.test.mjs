// Core-App integration invariants (v1.0.7 K1-K7): Kotlin has no JVM test
// harness in this repo, so — like startupGateInvariants — these pin the
// load-bearing source shapes: parse-once rules cache, unchanged-sync skip,
// batch outcomes drain with per-item fallback, chunked dedupe/inserts,
// realtime FFI guards, atomic wipe, and pinned core + bindgen-diff CI.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const R = (rel) => readFileSync(path.join(root, rel), 'utf8');

const ruleEngine = R('modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/RuleEngineNative.kt');
const pipeline = R('modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaCapturePipeline.kt');
const db = R('modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaDb.kt');
const moduleKt = R('modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaEngineModule.kt');
const smsReceiver = R('modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaSmsReceiver.kt');
const notifListener = R('modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaNotificationListenerService.kt');
const store = R('src/store/useKharchaStore.ts');
const workflow = R('.github/workflows/native-sync.yml');

test('K1: RuleEngineNative caches parsed+sorted rules keyed by rulesJson (bounded)', () => {
  assert.match(ruleEngine, /parsedRulesCache/);
  assert.match(ruleEngine, /MAX_CACHED_RULE_SETS\s*=\s*4/);
  assert.match(ruleEngine, /removeEldestEntry/);
  // evaluate() must not re-parse per call: JSONArray construction lives in
  // the cache-fill helper, evaluate reads through it.
  const evalStart = ruleEngine.indexOf('fun evaluate(');
  const helperStart = ruleEngine.indexOf('private fun parsedRulesFor(');
  assert.ok(evalStart > 0 && helperStart > evalStart, 'evaluate + cache helper present');
  const evalBody = ruleEngine.slice(evalStart, helperStart);
  assert.match(evalBody, /parsedRulesFor\(/);
  assert.doesNotMatch(evalBody, /JSONArray\(/);
  const helperBody = ruleEngine.slice(helperStart);
  assert.match(helperBody, /JSONArray\(/);
  assert.match(helperBody, /sorted/);
});

test('K1: pipeline caches redacted markers + sender trust', () => {
  assert.match(pipeline, /cachedRedactedMarkers/);
  assert.match(pipeline, /private fun redactedMarkers\(\)/);
  assert.match(pipeline, /senderTrustCache/);
  assert.match(pipeline, /MAX_CACHED_SENDER_TRUST\s*=\s*256/);
  assert.match(pipeline, /private fun trustClassCached\(/);
  assert.match(pipeline, /trustClassCached\(sender\)/);
});

test('K2: syncNativeRules skips unchanged rules JSON + builtin toggles', () => {
  assert.match(store, /lastSyncedNativeRulesJson/);
  assert.match(store, /lastSyncedSystemRuleSignature/);
  const start = store.indexOf('function syncNativeRules');
  assert.ok(start > 0, 'syncNativeRules found');
  const body = store.slice(start, store.indexOf('\n/**', start));
  assert.match(body, /if \(rulesJson !== lastSyncedNativeRulesJson\)/);
  assert.match(body, /lastSyncedNativeRulesJson = rulesJson/);
  assert.match(body, /systemSignature !== lastSyncedSystemRuleSignature/);
  assert.match(body, /lastSyncedSystemRuleSignature = systemSignature/);
  // Deferred-after-frames hydration behaviour stays intact (also pinned by
  // startupGateInvariants, restated here so K2 cannot regress it silently).
  assert.match(store, /deferAfterFrames\(\(\) => syncNativeRules\(get\(\)\)\)/);
});

test('K3: batch drain uses parseCaptureOutcomes chunked, kind-routed, with per-item fallback', () => {
  assert.match(pipeline, /parseCaptureOutcomes/);
  assert.match(pipeline, /DRAIN_CHUNK_SIZE\s*=\s*250/);
  assert.match(pipeline, /fun ingestBatch\(/);
  const batchStart = pipeline.indexOf('fun ingestBatch(');
  assert.ok(batchStart > 0, 'ingestBatch found');
  const batchBody = pipeline.slice(batchStart);
  assert.match(batchBody, /CaptureInput\(/);
  assert.match(batchBody, /chunked\(DRAIN_CHUNK_SIZE\)/);
  assert.match(batchBody, /"card_bill"/);
  assert.match(batchBody, /"financial_unparsed"/);
  assert.match(batchBody, /"non_financial"/);
  assert.match(batchBody, /"upcoming"/);
  // sender_trust gate preserved in batch path (untrusted never books).
  assert.match(batchBody, /passesSenderTrust\(/);
  // Chunk failure falls back per-item to the existing single-parse path.
  assert.match(batchBody, /catch \(_: Exception\) \{[\s\S]{0,400}ingest\(/);
  // Drain module drives the batch, not per-row ingest.
  assert.match(moduleKt, /ingestBatch\(/);
});

test('K3: batch routing table parity with ingest() -- upcoming queues, non_financial drops', () => {
  const batchStart = pipeline.indexOf('fun ingestBatch(');
  assert.ok(batchStart > 0, 'ingestBatch found');
  const batchBody = pipeline.slice(batchStart);
  const ingestStart = pipeline.indexOf('fun ingest(');
  const ingestBody = pipeline.slice(ingestStart, pipeline.indexOf('private data class PaymentProcessingResult', ingestStart));
  // Routing table covers every closed outcome kind in the batch when.
  for (const kind of ['"debit"', '"credit"', '"card_bill"', '"upcoming"', '"financial_unparsed"', '"non_financial"']) {
    assert.ok(batchBody.includes(kind), `batch must route ${kind}`);
  }
  // upcoming shares the financial_unparsed queue branch in batch, exactly
  // as ingest() queues both; non_financial is the only drop in batch.
  const upcomingIdx = batchBody.indexOf('"upcoming"');
  const nonFinIdx = batchBody.indexOf('"non_financial"', upcomingIdx);
  assert.ok(upcomingIdx > -1 && nonFinIdx > upcomingIdx, 'batch upcoming/non_financial branches found in order');
  const upcomingBranch = batchBody.slice(upcomingIdx, nonFinIdx);
  assert.ok(upcomingBranch.includes('"financial_unparsed"'), 'batch upcoming must share the financial_unparsed branch');
  assert.ok(upcomingBranch.includes('queueUnrecognized('), 'batch upcoming must queueUnrecognized (parity with ingest)');
  const nonFinBranch = batchBody.slice(nonFinIdx, batchBody.indexOf('"debit"', nonFinIdx));
  assert.ok(nonFinBranch.includes('recordCapturedSms('), 'batch non_financial must keep the realtime record');
  assert.ok(!nonFinBranch.includes('queueUnrecognized('), 'batch non_financial must drop, not queue');
  // card_bill and debit/credit keep their existing batch arms.
  const cardBranch = batchBody.slice(batchBody.indexOf('"card_bill"'), upcomingIdx);
  assert.ok(cardBranch.includes('insertCardBillGuarded('), 'batch card_bill must insertCardBillGuarded');
  const debitBranch = batchBody.slice(batchBody.indexOf('"debit"'), batchBody.indexOf('else ->', batchBody.indexOf('"debit"')));
  assert.ok(debitBranch.includes('processPayment('), 'batch debit/credit must go through processPayment');
  // Reason shape parity: ingest() and the batch upcoming branch derive the
  // same primary reason and queue with the same template/kind.
  for (const [label, body] of [['ingest', ingestBody], ['batch upcoming', upcomingBranch]]) {
    assert.ok(body.includes('outcome.reviewReasons.firstOrNull()'), `${label}: primary must prefer reviewReasons`);
    assert.ok(body.includes('outcome.infoReasons.firstOrNull()'), `${label}: primary must fall back to infoReasons`);
    assert.ok(body.includes('?: "unknown"'), `${label}: primary must fall back to "unknown"`);
    assert.ok(body.includes('"parse_outcome:${outcome.kind}:$primary"'), `${label}: queue reason template must match`);
    assert.ok(body.includes('kind = outcome.kind'), `${label}: queue kind must be outcome.kind`);
  }
});

test('K4: chunked writes + dedupe prefetch once per chunk, recency-ordered', () => {
  assert.match(pipeline, /queryRowsForDedupeWindow\(/);
  assert.match(pipeline, /insertTransactionsBatch\(/);
  const fnStart = db.indexOf('fun queryRowsForDedupeWindow(');
  assert.ok(fnStart > 0, 'queryRowsForDedupeWindow in KharchaDb');
  const fnBody = db.slice(fnStart, db.indexOf('\n    private fun toContentValues', fnStart));
  assert.match(fnBody, /ORDER BY timestamp_ms DESC/);
  assert.match(fnBody, /BETWEEN \? AND \?/);
});

test('K5: realtime FFI calls wrapped to error queue; executors catch without logging bodies', () => {
  for (const token of ['parse_error:card_bill', 'parse_error:dedupe_query', 'parse_error:check_capture', 'parse_error:smart_rules']) {
    assert.ok(pipeline.includes(token), `pipeline queues ${token}`);
  }
  assert.match(pipeline, /fun queueRealtimeError\(/);
  assert.match(smsReceiver, /catch \(_: Exception\)/);
  assert.match(smsReceiver, /queueRealtimeError\(/);
  assert.doesNotMatch(smsReceiver, /Log\./);
  assert.match(notifListener, /queueRealtimeError\(/);
  // The ingestLive call inside the listener is try-wrapped.
  const liveIdx = notifListener.indexOf('KharchaCapturePipeline.ingestLive(applicationContext, combined');
  assert.ok(liveIdx > 0, 'listener ingestLive found');
  assert.match(notifListener.slice(Math.max(0, liveIdx - 200), liveIdx), /try \{/);
});

test('K6: wipeAllTransactions deletes atomically, VACUUM outside the transaction', () => {
  const start = db.indexOf('fun wipeAllTransactions(');
  assert.ok(start > 0, 'wipeAllTransactions found');
  const body = db.slice(start, db.indexOf('\n    fun softDelete', start));
  const begin = body.indexOf('beginTransaction()');
  const successful = body.indexOf('setTransactionSuccessful()');
  const end = body.indexOf('endTransaction()');
  const vacuum = body.indexOf('execSQL("VACUUM")');
  assert.ok(begin > 0 && successful > begin && end > successful, 'DELETEs in one transaction');
  assert.ok(vacuum > end, 'VACUUM after endTransaction (cannot run inside a tx)');
});

test('K7: native-sync pins CORE_PIN SHA, keeps hash gate, adds bindgen-diff gate', () => {
  assert.match(workflow, /CORE_PIN:\s*86354f0d5278ca109356104650e5bee3698633bb/);
  assert.match(workflow, /ref:\s*\$\{\{\s*env\.CORE_PIN\s*\}\}/);
  assert.match(workflow, /verify_so_sync\.py/);
  assert.match(workflow, /cargo install uniffi --features cli --bin uniffi-bindgen --version 0\.33\.0/);
  assert.match(workflow, /uniffi-bindgen generate --library/);
  assert.match(workflow, /--language kotlin/);
  assert.match(workflow, /diff [^\n]*kharcha_core\.kt/, 'bindgen-diff gate must diff regenerated bindings against committed kharcha_core.kt');
  // Bindgen emits trailing whitespace; the gate must ignore whitespace-amount
  // changes (-b) so a regen that differs only in trailing space still passes,
  // while the committed file itself stays clean for `git diff --check`.
  assert.match(workflow, /diff [^\n]*(?:-b\b|--ignore-space-change)[^\n]*kharcha_core\.kt/, 'bindgen-diff gate must be whitespace-insensitive');
});

test('K7: committed generated bindings carry no trailing whitespace (git diff --check)', () => {
  const bindings = R('modules/kharcha-engine/android/src/main/java/uniffi/kharcha_core/kharcha_core.kt');
  assert.ok(!/[ \t]+(\r\n|\n|$)/.test(bindings), 'kharcha_core.kt must not contain trailing whitespace');
});
