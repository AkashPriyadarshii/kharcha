export interface ConsistencyResult {
  activeDays: number;
  windowDays: number;
  scorePct: number;
  label: string;
}

function toLocalDateKey(d: Date): string {
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

function getEncouragingLabel(scorePct: number): string {
  if (scorePct >= 75) return 'Steady rhythm';
  if (scorePct >= 40) return 'Building momentum';
  if (scorePct > 0) return 'Warming up';
  return 'Fresh slate';
}

export function computeConsistencyScore(
  transactions: readonly { timestampMs: number }[],
  windowDays = 14,
  nowMs = Date.now(),
): ConsistencyResult {
  if (!Number.isFinite(windowDays) || windowDays <= 0 || !Number.isFinite(nowMs)) {
    const safeWindow = Number.isFinite(windowDays) && windowDays > 0 ? Math.floor(windowDays) : 0;
    return { activeDays: 0, windowDays: safeWindow, scorePct: 0, label: 'Fresh slate' };
  }
  const safeWindowDays = Math.floor(windowDays);
  if (safeWindowDays <= 0) {
    return { activeDays: 0, windowDays: 0, scorePct: 0, label: 'Fresh slate' };
  }

  const now = new Date(nowMs);
  const year = now.getFullYear();
  const month = now.getMonth();
  const day = now.getDate();

  const windowKeys = new Set<string>();
  for (let i = 0; i < safeWindowDays; i++) {
    windowKeys.add(toLocalDateKey(new Date(year, month, day - i)));
  }

  const activeDayKeys = new Set<string>();
  for (const tx of transactions) {
    if (!Number.isFinite(tx.timestampMs)) continue;
    const key = toLocalDateKey(new Date(tx.timestampMs));
    if (windowKeys.has(key)) {
      activeDayKeys.add(key);
    }
  }

  const activeDays = activeDayKeys.size;
  const scorePct = Math.round((activeDays / safeWindowDays) * 100);
  return {
    activeDays,
    windowDays: safeWindowDays,
    scorePct,
    label: getEncouragingLabel(scorePct),
  };
}
