export interface RhythmTx {
  timestampMs: number;
  amountPaise: number;
  isIncome: boolean;
}

export interface RhythmCell {
  dateKey: string;
  totalPaise: number;
  intensity: number;
}

export interface SpendingRhythm {
  cells: RhythmCell[];
  last7Paise: number;
  prior7Paise: number;
  deltaPct: number;
  trend: 'up' | 'down' | 'stable';
}

function toDateKey(ms: number): string {
  const d = new Date(ms);
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

export function computeSpendingRhythm(
  transactions: readonly RhythmTx[],
  days = 30,
  nowMs = Date.now()
): SpendingRhythm {
  const totalsByDay = new Map<string, number>();

  for (const tx of transactions) {
    if (tx.isIncome || tx.amountPaise <= 0 || !Number.isFinite(tx.timestampMs)) continue;
    const key = toDateKey(tx.timestampMs);
    totalsByDay.set(key, (totalsByDay.get(key) ?? 0) + tx.amountPaise);
  }

  const safeDays = Number.isFinite(days) && days > 0 ? Math.floor(days) : 0;
  const safeNow = Number.isFinite(nowMs) ? nowMs : Date.now();
  const now = new Date(safeNow);
  const year = now.getFullYear();
  const month = now.getMonth();
  const day = now.getDate();

  const rawCells: { dateKey: string; totalPaise: number }[] = [];
  let maxPaise = 0;

  for (let i = safeDays - 1; i >= 0; i--) {
    const key = toDateKey(new Date(year, month, day - i).getTime());
    const totalPaise = totalsByDay.get(key) ?? 0;
    if (totalPaise > maxPaise) maxPaise = totalPaise;
    rawCells.push({ dateKey: key, totalPaise });
  }

  const cells: RhythmCell[] = rawCells.map((c) => ({
    dateKey: c.dateKey,
    totalPaise: c.totalPaise,
    intensity: maxPaise > 0 ? c.totalPaise / maxPaise : 0,
  }));

  const last7Paise = cells.slice(-7).reduce((sum, c) => sum + c.totalPaise, 0);
  const prior7Paise = cells.slice(-14, -7).reduce((sum, c) => sum + c.totalPaise, 0);

  const deltaPct =
    prior7Paise === 0
      ? last7Paise > 0
        ? 100
        : 0
      : Math.round(((last7Paise - prior7Paise) / prior7Paise) * 100);

  const trend: SpendingRhythm['trend'] =
    Math.abs(deltaPct) < 10 ? 'stable' : deltaPct > 0 ? 'up' : 'down';

  return { cells, last7Paise, prior7Paise, deltaPct, trend };
}

/** Maps a normalized [0, 1] intensity to a discrete 0..4 heatmap level. */
export function intensityToLevel(intensity: number): 0 | 1 | 2 | 3 | 4 {
  if (!Number.isFinite(intensity) || intensity <= 0) return 0;
  const scaled = Math.ceil(intensity * 4);
  if (scaled <= 1) return 1;
  if (scaled === 2) return 2;
  if (scaled === 3) return 3;
  return 4;
}
