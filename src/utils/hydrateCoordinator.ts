// Plain joiners share the in-flight pass and settle with its result (boot
// must not pay a second full read). Only forceRerun joiners (post-write
// callers) queue exactly one rerun pass, looping until a pass completes
// with no NEW force joins during it; every joined caller then resolves
// with that last pass's result. Invariant: at most 4 passes per cycle
// (1 initial + 3 reruns) — a force join arriving at the cap (or in the
// settle window after the loop exits) is never settled with a pass that
// started before its join: it is parked and resolved by a follow-up
// cycle, so awaited post-write callers (drain watermark) can never
// advance on a stale snapshot. Under a perpetual join storm the
// follow-up chain settles only when a cycle ends quiet; finite bursts
// drain in one extra cycle. When idle, run() always starts pass 1.
const MAX_PASSES_PER_CYCLE = 4;

export function createHydrateCoordinator(loadOnce: () => Promise<boolean>): {
  run: (opts?: { forceRerun?: boolean }) => Promise<boolean>;
} {
  let tail: Promise<boolean> | null = null;
  let rerunRequested = false;
  let passCount = 0;
  let droppedForce: {
    resolve: (value: boolean) => void;
    reject: (err: unknown) => void;
  }[] = [];

  async function cycle(): Promise<boolean> {
    passCount = 0;
    let result = false;
    try {
      do {
        rerunRequested = false;
        passCount += 1;
        result = await loadOnce();
      } while (rerunRequested && passCount < MAX_PASSES_PER_CYCLE);
    } catch (err) {
      const pending = droppedForce;
      droppedForce = [];
      tail = null;
      rerunRequested = false;
      passCount = 0;
      for (const p of pending) p.reject(err);
      throw err;
    }
    // Settle window: force joins queued at the cap, or after the loop
    // exited but before this continuation ran, must resolve from a pass
    // that started after their join — one follow-up cycle covers both.
    const pending = droppedForce;
    droppedForce = [];
    const needsFollowUp = pending.length > 0 || rerunRequested;
    rerunRequested = false;
    tail = null;
    if (!needsFollowUp) return result;
    const next = startCycle();
    for (const p of pending) next.then(p.resolve, p.reject);
    return next;
  }

  // Tail is assigned BEFORE cycle()'s synchronous prefix runs, so a
  // sync-throwing or re-entrant loadOnce joins this cycle instead of
  // starting a concurrent one or bricking the coordinator.
  const startCycle = (): Promise<boolean> => {
    let resolveTail!: (value: boolean) => void;
    let rejectTail!: (err: unknown) => void;
    const p = new Promise<boolean>((resolve, reject) => {
      resolveTail = resolve;
      rejectTail = reject;
    });
    tail = p;
    cycle().then(resolveTail, rejectTail);
    return p;
  };

  const run = (opts?: { forceRerun?: boolean }): Promise<boolean> => {
    if (!tail) {
      return startCycle();
    }
    if (opts?.forceRerun) {
      if (passCount < MAX_PASSES_PER_CYCLE) {
        rerunRequested = true;
        return tail;
      }
      return new Promise<boolean>((resolve, reject) => {
        droppedForce.push({ resolve, reject });
      });
    }
    return tail;
  };

  return { run };
}
