export function createSubmissionDeduper(ttlMs = 5000) {
  const lastSeen = new Map<string, number>();

  function pruneExpired(nowMs: number): void {
    for (const [k, ts] of lastSeen) {
      if (nowMs - ts >= ttlMs) {
        lastSeen.delete(k);
      }
    }
  }

  return {
    shouldAllow(key: string, nowMs: number = Date.now()): boolean {
      pruneExpired(nowMs);
      const prev = lastSeen.get(key);
      if (prev !== undefined && nowMs - prev < ttlMs) {
        return false;
      }
      lastSeen.set(key, nowMs);
      return true;
    },
    release(key: string): void {
      lastSeen.delete(key);
    },
    _size(): number {
      return lastSeen.size;
    },
  };
}
