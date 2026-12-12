// Plain joiners share the in-flight pass and settle with its result (boot
// must not pay a second full read). Only forceRerun joiners (post-write
// callers) queue exactly one rerun pass, looping until a pass completes
// with no NEW force joins during it; every joined caller then resolves
// with that last pass's result. When idle, run() always starts pass 1.
export function createHydrateCoordinator(loadOnce: () => Promise<boolean>): {
  run: (opts?: { forceRerun?: boolean }) => Promise<boolean>;
} {
  let inFlight: Promise<boolean> | null = null;
  let rerunRequested = false;

  const run = (opts?: { forceRerun?: boolean }): Promise<boolean> => {
    if (inFlight) {
      if (opts?.forceRerun) rerunRequested = true;
      return inFlight;
    }
    inFlight = (async () => {
      let result = await loadOnce();
      while (rerunRequested) {
        rerunRequested = false;
        result = await loadOnce();
      }
      return result;
    })().finally(() => {
      inFlight = null;
      rerunRequested = false;
    });
    return inFlight;
  };

  return { run };
}
