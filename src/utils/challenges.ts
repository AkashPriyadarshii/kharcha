/**
 * Challenge grace-day accounting (grace-only approximation).
 *
 * Every local calendar day in [startMs, endMs] is classified exactly once
 * from daily spend totals; nothing here reads a clock or the network.
 *
 * Approximation (documented): a day can only be proven clean after that
 * day has fully elapsed, because this util has no scan-coverage cursor.
 * So today is always `today-open` — never clean, never spent, and it
 * never consumes grace — and only strictly past days can be `clean`.
 */
export type ChallengeDayKind = 'clean' | 'spent' | 'grace' | 'future' | 'today-open';

export interface ChallengeDay {
  dateKey: string;
  kind: ChallengeDayKind;
}

export interface ClassifiedChallengeDays {
  days: ChallengeDay[];
  cleanDays: number;
  graceUsed: number;
  failed: boolean;
  longestCleanStreak: number;
}

export interface ClassifyChallengeDaysInput {
  startMs: number;
  endMs: number;
  dailySpendPaise: ReadonlyMap<string, number> | Record<string, number>;
  dailyLimitPaise: number;
  graceDaysAllowed: number;
  nowMs: number;
}

const DAY_MS = 86_400_000;

function isValidDateMs(ms: number): boolean {
  return typeof ms === 'number' && Number.isFinite(ms) && !Number.isNaN(new Date(ms).getTime());
}

function dateKeyOf(year: number, monthIndex: number, day: number): string {
  const y = String(year).padStart(4, '0');
  const m = String(monthIndex + 1).padStart(2, '0');
  const d = String(day).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

/** Local-midnight timestamp for the calendar day containing `ms`. */
function startOfLocalDay(ms: number): number {
  const d = new Date(ms);
  return new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
}

type SpendLookup = { found: true; value: unknown } | { found: false };

function lookupSpend(
  source: unknown,
  isMap: boolean,
  dateKey: string,
): SpendLookup {
  if (isMap) {
    const map = source as ReadonlyMap<string, unknown>;
    return map.has(dateKey) ? { found: true, value: map.get(dateKey) } : { found: false };
  }
  const record = source as Record<string, unknown>;
  return Object.prototype.hasOwnProperty.call(record, dateKey)
    ? { found: true, value: record[dateKey] }
    : { found: false };
}

/**
 * Classify every day of a challenge window.
 *
 * Returns null for any invalid input: non-finite or out-of-range dates,
 * endMs < startMs, dailyLimitPaise <= 0 or not a safe integer,
 * graceDaysAllowed negative / non-integer / greater than the total
 * number of days in the window, a missing/invalid spend container, or
 * a spend value on a past day that is not a safe integer >= 0.
 */
export function classifyChallengeDays(
  input: ClassifyChallengeDaysInput,
): ClassifiedChallengeDays | null {
  if (input === null || typeof input !== 'object') return null;

  const { startMs, endMs, dailyLimitPaise, graceDaysAllowed, nowMs } = input;

  // All timestamps must be finite instants a Date can represent.
  if (!isValidDateMs(startMs) || !isValidDateMs(endMs) || !isValidDateMs(nowMs)) return null;
  // Invalid range: the window must not end before it starts.
  if (endMs < startMs) return null;

  // Daily limit must be a positive safe-integer amount of paise.
  if (!Number.isSafeInteger(dailyLimitPaise) || dailyLimitPaise <= 0) return null;
  // Grace count must be a safe integer before the total-days check below.
  if (!Number.isSafeInteger(graceDaysAllowed) || graceDaysAllowed < 0) return null;

  // Spend source must be a Map or a plain record keyed by dateKey.
  const spendSource: unknown = input.dailySpendPaise;
  const isMap = spendSource instanceof Map;
  const isRecord =
    spendSource !== null &&
    typeof spendSource === 'object' &&
    !isMap &&
    !Array.isArray(spendSource);
  if (!isMap && !isRecord) return null;

  const start = new Date(startMs);
  const end = new Date(endMs);
  // Total calendar days via UTC day numbers (DST-free), inclusive both ends.
  const totalDays =
    Math.round(
      (Date.UTC(end.getFullYear(), end.getMonth(), end.getDate()) -
        Date.UTC(start.getFullYear(), start.getMonth(), start.getDate())) /
        DAY_MS,
    ) + 1;
  // Grace days cannot exceed the window itself.
  if (graceDaysAllowed > totalDays) return null;

  const endDayMs = startOfLocalDay(endMs);
  const todayDayMs = startOfLocalDay(nowMs);

  const days: ChallengeDay[] = [];
  let cleanDays = 0;
  let graceUsed = 0;
  let failed = false;
  let longestCleanStreak = 0;
  let currentCleanStreak = 0;

  // Walk local calendar days from start day through end day inclusive;
  // setDate(+1) steps along local dates, so month/leap/DST boundaries
  // are handled by the calendar rather than fixed 24h arithmetic.
  let cursor = new Date(startOfLocalDay(startMs));
  while (cursor.getTime() <= endDayMs) {
    const dateKey = dateKeyOf(cursor.getFullYear(), cursor.getMonth(), cursor.getDate());
    const dayMs = cursor.getTime();
    let kind: ChallengeDayKind;

    if (dayMs > todayDayMs) {
      // Future day: never clean, spend (if any) is ignored entirely.
      kind = 'future';
    } else if (dayMs === todayDayMs) {
      // Today-open: the day has not ended, so it is never counted clean
      // or spent and never consumes grace (grace-only approximation).
      kind = 'today-open';
    } else {
      // Past day: missing spend key means 0 paise spent that day.
      const spend = lookupSpend(spendSource, isMap, dateKey);
      let spendPaise = 0;
      if (spend.found) {
        // A present spend must be a safe-integer paise amount >= 0.
        if (!Number.isSafeInteger(spend.value) || (spend.value as number) < 0) return null;
        spendPaise = spend.value as number;
      }
      if (spendPaise <= dailyLimitPaise) {
        // Spend at or under the daily limit (boundary included) is clean.
        kind = 'clean';
      } else if (graceUsed < graceDaysAllowed) {
        // Overspend absorbed by grace. Allocation is greedy chronological:
        // earliest overspend days consume grace first.
        kind = 'grace';
        graceUsed += 1;
      } else {
        // Overspend with no grace left fails the challenge.
        kind = 'spent';
        failed = true;
      }
    }

    days.push({ dateKey, kind });

    // Streak counts consecutive clean days only: grace, spent, today-open
    // and future days all reset the current run to 0 (grace does not
    // extend a clean streak, it breaks it without failing).
    if (kind === 'clean') {
      cleanDays += 1;
      currentCleanStreak += 1;
      if (currentCleanStreak > longestCleanStreak) longestCleanStreak = currentCleanStreak;
    } else {
      currentCleanStreak = 0;
    }

    // Reconstruct the next local boundary instead of setDate-retaining the
    // clock time: a DST jump over midnight (00:00 -> 01:00) would otherwise
    // leave every later cursor at 01:00, past that day's local boundary.
    cursor = new Date(cursor.getFullYear(), cursor.getMonth(), cursor.getDate() + 1);
  }

  return { days, cleanDays, graceUsed, failed, longestCleanStreak };
}

/**
 * Floored progress percent: floor(cleanDays * 100 / totalDays).
 * Computed with BigInt so cleanDays * 100 cannot overflow a safe integer.
 * Returns null for a missing/invalid classified value, a non-positive or
 * non-integer totalDays, or cleanDays outside [0, totalDays].
 */
export function challengeProgressPct(
  classified: { cleanDays: number } | null | undefined,
  totalDays: number,
): number | null {
  if (classified === null || classified === undefined || typeof classified !== 'object') {
    return null;
  }
  const cleanDays = classified.cleanDays;
  if (!Number.isSafeInteger(cleanDays) || cleanDays < 0) return null;
  if (!Number.isSafeInteger(totalDays) || totalDays <= 0) return null;
  if (cleanDays > totalDays) return null;
  return Number((BigInt(cleanDays) * 100n) / BigInt(totalDays));
}
