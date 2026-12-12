// Plain joiners share the in-flight pass and settle with its result (boot
// must not pay a second full read). Only forceRerun joiners (post-write
// callers) queue exactly one rerun pass, looping until a pass completes
// with no NEW force joins during it; every joined caller then resolves
// with that last pass's result. Invariant: at most 4 passes per cycle
// (1 initial + 3 reruns) — force joins beyond the cap settle with the
// current/last pass instead of queueing more, so a realtime insert storm
// cannot starve awaiters. When idle, run() always starts pass 1.
const MAX_PASSES_PER_CYCLE = 4;
export function createHydrateCoordinator(loadOnce: () => Promise<boolean>): {
  run: (opts?: { forceRerun?: boolean }) => Promise<boolean>;
} {
  let inFlight: Promise<boolean> | null = null;
  let rerunRequested = false;
  let passCount = 0;

  const run = (opts?: { forceRerun?: boolean }): Promise<boolean> => {
    if (inFlight) {
      if (opts?.forceRerun && passCount < MAX_PASSES_PER_CYCLE) rerunRequested = true;
      return inFlight;
    }
    inFlight = (async () => {
      let result: boolean;
      do {
        rerunRequested = false;
        passCount += 1;
        result = await loadOnce();
      } while (rerunRequested && passCount < MAX_PASSES_PER_CYCLE);
      return result;
    })().finally(() => {
      inFlight = null;
      rerunRequested = false;
      passCount = 0;
    });
    return inFlight;
  };

  return { run };
}
