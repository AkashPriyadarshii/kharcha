// Joined callers never settle with a pass that started before their join:
// any run() during a flight queues exactly one rerun pass, looping until a
// pass completes with no joins, and all joined callers get that last result.
export function createHydrateCoordinator(loadOnce: () => Promise<boolean>): {
  run: () => Promise<boolean>;
} {
  let inFlight: Promise<boolean> | null = null;
  let rerunRequested = false;

  const run = (): Promise<boolean> => {
    if (inFlight) {
      rerunRequested = true;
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
