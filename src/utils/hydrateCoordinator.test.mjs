// Hydrate coordinator: plain joiners share the in-flight pass (no rerun,
// so boot does not pay a second full read); only forceRerun joiners queue
// exactly one more pass, looping until a pass completes with no NEW force
// joins during it. All joined callers resolve with the final pass result.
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
  for (let i = 0; i < 5; i += 1) await Promise.resolve();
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

test('plain join during flight shares the pass (no rerun, second result ignored)', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const pA = run();
  const pB = run();
  const pC = run({});
  assert.equal(pB, pA, 'plain joiner returns the in-flight promise');
  assert.equal(pC, pA, 'empty-opts joiner returns the in-flight promise');
  assert.equal(calls.length, 1);
  calls[0].resolve(false);
  await flush();
  assert.equal(calls.length, 1, 'plain join must not force a rerun pass');
  assert.equal(await pA, false);
  assert.equal(await pB, false);
  assert.equal(await pC, false);
  assert.equal(calls.length, 1);
});

test('force join during flight reruns once, all joined callers resolve with the final pass', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const pA = run();
  const pPlain = run();
  const pForce = run({ forceRerun: true });
  assert.equal(pForce, pA);
  assert.equal(pPlain, pA);
  assert.equal(calls.length, 1);
  calls[0].resolve(false);
  await flush();
  assert.equal(calls.length, 2, 'force join must force a rerun pass');
  calls[1].resolve(true);
  assert.equal(await pA, true, 'starter resolves with the final pass result');
  assert.equal(await pPlain, true, 'plain joiner resolves with the final pass result');
  assert.equal(await pForce, true);
  assert.equal(calls.length, 2);
});

test('coalesced force joins during one flight produce exactly two passes', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const pA = run();
  const pB = run({ forceRerun: true });
  const pC = run({ forceRerun: true });
  const pD = run({ forceRerun: true });
  const pE = run();
  assert.equal(calls.length, 1);
  calls[0].resolve(true);
  await flush();
  assert.equal(calls.length, 2);
  calls[1].resolve(true);
  assert.deepEqual(await Promise.all([pA, pB, pC, pD, pE]), [true, true, true, true, true]);
  assert.equal(calls.length, 2);
});

test('force join during the rerun pass forces a third pass', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const pA = run();
  const pB = run({ forceRerun: true });
  calls[0].resolve(false);
  await flush();
  assert.equal(calls.length, 2);
  const pC = run({ forceRerun: true });
  const pPlain = run();
  assert.equal(pC, pA);
  assert.equal(pPlain, pA);
  calls[1].resolve(false);
  await flush();
  assert.equal(calls.length, 3, 'force join during rerun must force another pass');
  calls[2].resolve(true);
  assert.deepEqual(await Promise.all([pA, pB, pC, pPlain]), [true, true, true, true]);
  assert.equal(calls.length, 3);
});

test('plain joins during a rerun pass never queue another pass', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const pA = run();
  const pForce = run({ forceRerun: true });
  calls[0].resolve(false);
  await flush();
  assert.equal(calls.length, 2);
  const pPlain1 = run();
  const pPlain2 = run({});
  calls[1].resolve(true);
  await flush();
  assert.equal(calls.length, 2, 'plain joins during rerun must not queue a third pass');
  assert.deepEqual(await Promise.all([pA, pForce, pPlain1, pPlain2]), [true, true, true, true]);
  assert.equal(calls.length, 2);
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

test('idle forceRerun run starts exactly one pass', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const p = run({ forceRerun: true });
  assert.equal(calls.length, 1, 'idle force run starts pass 1, no immediate rerun');
  calls[0].resolve(true);
  assert.equal(await p, true);
  assert.equal(calls.length, 1);
  // And a later idle plain run likewise starts a fresh single pass.
  const p2 = run();
  assert.equal(calls.length, 2);
  calls[1].resolve(false);
  assert.equal(await p2, false);
  assert.equal(calls.length, 2);
});

// Force storm: a force join on every pass (bounded to passes 1-6 so an
// uncapped loop terminates at 7 calls instead of hanging) must terminate
// at the 4-pass cap; joins beyond the cap settle with the pass-4 result.
test('force storm: continuous force joins during every pass terminate at the cap', async () => {
  let calls = 0;
  let plainJoinDuringPass4;
  let forceJoinDuringPass4;
  let coord;
  const loadOnce = () => {
    calls += 1;
    const pass = calls;
    const d = deferred();
    if (pass <= 6) {
      // Deferred to a microtask: coordinator's inFlight is assigned before
      // microtasks run, and this runs before the deferred resolves below.
      queueMicrotask(() => {
        const pForce = coord.run({ forceRerun: true });
        if (pass === 4) {
          forceJoinDuringPass4 = pForce;
          plainJoinDuringPass4 = coord.run();
        }
      });
    }
    d.resolve(pass === 4);
    return d.promise;
  };
  coord = createHydrateCoordinator(loadOnce);
  const outer = coord.run();
  const result = await outer;
  assert.equal(calls, 4, 'force storm must terminate at 4 passes (1 initial + 3 reruns)');
  assert.equal(result, true, 'outer run resolves with the pass-4 result');
  assert.ok(plainJoinDuringPass4, 'plain join during pass 4 must be captured');
  assert.equal(await plainJoinDuringPass4, true, 'plain join during pass 4 resolves with pass 4');
  assert.ok(forceJoinDuringPass4, 'force join during pass 4 must be captured');
  assert.equal(await forceJoinDuringPass4, true, 'force join beyond cap settles with pass 4');
  assert.equal(calls, 4);
});

test('last-result wins with force join: first pass false, rerun true, both resolve true', async () => {
  const { calls, loadOnce } = controlledLoadOnce();
  const { run } = createHydrateCoordinator(loadOnce);
  const pA = run();
  const pB = run({ forceRerun: true });
  calls[0].resolve(false);
  await flush();
  assert.equal(calls.length, 2);
  calls[1].resolve(true);
  assert.equal(await pA, true);
  assert.equal(await pB, true);
});
