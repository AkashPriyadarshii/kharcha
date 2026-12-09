/**
 * Monthly savings rate: (income − spent) ÷ income.
 * Policy (clean-room, PennyWise scout memo #5): silent until ≥7 days of the
 * month have elapsed or income is zero — null, never a wild percentage.
 * band 'good' ≥ 20%, 'negative' < 0%, otherwise null (no nagging middle).
 * Note: kharcha has no refund concept — refunds arrive as income and thus
 * inflate this rate slightly. Documented limitation, fine for v1.0.2.
 */
export interface SavingsRate {
  savedPaise: number;
  ratePct: number | null;
  band: 'good' | 'negative' | null;
}

export function computeSavingsRate(
  incomePaise: number,
  spentPaise: number,
  elapsedDays: number,
): SavingsRate {
  const savedPaise = incomePaise - spentPaise;
  if (incomePaise <= 0 || elapsedDays < 7) {
    return { savedPaise, ratePct: null, band: null };
  }
  // round-half-away-from-zero of saved*100/income, integer math.
  const numerator = Math.abs(savedPaise) * 100;
  const rounded = Math.floor((2 * numerator + incomePaise) / (2 * incomePaise));
  const ratePct = savedPaise < 0 ? -rounded : rounded;
  return {
    savedPaise,
    ratePct,
    band: ratePct >= 20 ? 'good' : ratePct < 0 ? 'negative' : null,
  };
}
