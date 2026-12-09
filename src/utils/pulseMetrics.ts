export interface PulseBudgetMetrics {
  remaining: number;
  pct: number;
  daysLeft: number;
  pacePct: number;
  /** Whole days past even-pace spend (negative = under pace). 0 without a budget. */
  daysOver: number;
  dailySafe: number;
  spentTodayPaise: number;
  todayRemainingPaise: number;
  tomorrowDailySafePaise: number;
}

export function computePulseBudgetMetrics(
  spendPaise: number,
  monthlyLimitPaise: number,
  nowMs: number,
  spentTodayPaise = 0
): PulseBudgetMetrics {
  const remaining = monthlyLimitPaise - spendPaise;
  const pct =
    monthlyLimitPaise > 0
      ? Math.min(100, Math.max(0, Math.round((spendPaise / monthlyLimitPaise) * 100)))
      : spendPaise > 0
        ? 100
        : 0;

  const now = new Date(nowMs);
  const dayOfMonth = now.getDate();
  const daysInMonth = new Date(now.getFullYear(), now.getMonth() + 1, 0).getDate();
  const daysLeft = Math.max(1, daysInMonth - dayOfMonth + 1);
  const pacePct = Math.min(100, Math.max(0, (dayOfMonth / daysInMonth) * 100));
  // Even-pace position: spend as "days of budget" minus days elapsed so far.
  // Truncated, so a fraction of a day over the line doesn't read as a full day.
  const daysOver =
    monthlyLimitPaise > 0
      ? Math.trunc((spendPaise * daysInMonth) / monthlyLimitPaise - dayOfMonth)
      : 0;
  const dailySafe = Math.max(0, Math.floor(remaining / daysLeft));

  const safeSpentToday = Math.max(0, spentTodayPaise);
  const dailyAllowance = Math.max(0, Math.floor((remaining + safeSpentToday) / daysLeft));
  const todayRemainingPaise = dailyAllowance - safeSpentToday;
  const tomorrowDailySafePaise =
    daysLeft > 1 ? Math.max(0, Math.floor(remaining / (daysLeft - 1))) : 0;

  return {
    remaining,
    pct,
    daysLeft,
    pacePct,
    daysOver,
    dailySafe,
    spentTodayPaise: safeSpentToday,
    todayRemainingPaise,
    tomorrowDailySafePaise,
  };
}
