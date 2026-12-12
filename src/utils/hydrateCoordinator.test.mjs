// Hydrate coordinator: a run() that joins an in-flight pass must not settle
// with that pass's (pre-write) snapshot — it forces one more pass and every
// joined caller resolves with the last pass's result.
import test from 'node:test';
import assert from 'node:assert/strict';
import { createHydrateCoordinator } from './hydrateCoordinator.ts';

function deferred() {
  let resolve;
  const promise = new Promise((res) => {
    resolve = res;
  });
  return { promise, resolve };
}

function controlledLoadOnce() {
  const calls = [];
  const loadOnce = () => {
    const d = deferred();
    calls.push(d);
    return d.promise;
  };
  return { calls, loadOnce };
}

// Let the coordinator's continuation run after a deferred settles so a
// queued rerun pass starts. Microtask turns only — no timers.
async function flush() {
  await Promise.resolve();
  await Promise.resolve();
  await Promise.resolve();
}

test('single run: loadOnce called once, resolves its boolean', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const p = run();
  assert.equal(calls.length, 1);
  calls[0].resolve(true);
  assert.equal(await p, true);
  assert.equal(calls.length, 1);
});

test('stale-join regression: join during flight forces a second pass, both resolve with it', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const pA = run();
  const pB = run();
  assert.equal(pB, pA, 'joining run returns the in-flight promise');
  assert.equal(calls.length, 1);
  calls[0].resolve(false);
  await flush();
  assert.equal(calls.length, 2, 'join must force a rerun pass');
  calls[1].resolve(true);
  assert.equal(await pA, true);
  assert.equal(await pB, true);
  assert.equal(calls.length, 2);
});

test('coalescing: three joins during one flight produce exactly two passes', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const pA = run();
  const pB = run();
  const pC = run();
  const pD = run();
  assert.equal(calls.length, 1);
  calls[0].resolve(true);
  await flush();
  assert.equal(calls.length, 2);
  calls[1].resolve(true);
  assert.deepEqual(await Promise.all([pA, pB, pC, pD]), [true, true, true, true]);
  assert.equal(calls.length, 2);
});

test('join during the rerun pass forces a third pass', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const pA = run();
  const pB = run();
  calls[0].resolve(false);
  await flush();
  assert.equal(calls.length, 2);
  const pC = run();
  assert.equal(pC, pA);
  calls[1].resolve(false);
  await flush();
  assert.equal(calls.length, 3, 'join during rerun must force another pass');
  calls[2].resolve(true);
  assert.deepEqual(await Promise.all([pA, pB, pC]), [true, true, true]);
  assert.equal(calls.length, 3);
});

test('sequential runs after settle re-execute (no caching)', async () => {
  let count = 0;
  const loadOnce = async () => {
    count += 1;
    return true;
  };
  const { run } = createHydrateCoordinator(loadOnce);
  assert.equal(await run(), true);
  assert.equal(await run(), true);
  assert.equal(count, 2);
});

test('last-result wins: first pass false, rerun true, both resolve true', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const pA = run();
  const pB = run();
  calls[0].resolve(false);
  await flush();
  assert.equal(calls.length, 2);
  calls[1].resolve(true);
  assert.equal(await pA, true);
  assert.equal(await pB, true);
});
