import React, { useMemo } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Type } from '../theme/tokens';
import { formatDateDefault } from '../utils/dateFormat';
import { PressableScale } from './PressableScale';
import { formatPaise } from '../utils/money';
import { projectMonthEndBalance, type PaydayCommitmentLike } from '../utils/paydayProjection';
import type { PaydayTimelineEvent } from '../utils/paydayTimeline';

export interface PaydayCardProps {
  derivedTotalPaise: number | null;
  commitments: PaydayCommitmentLike[];
  nowMs: number;
  timeline?: PaydayTimelineEvent[];
  /** When set, timeline rows and the overflow row open the calendar. */
  onPress?: () => void;
}

const STEALTH_MASK = '••••';
const TIMELINE_PREVIEW_COUNT = 6;

/**
 * Month-end projection (lite): derived balance minus dated commitment
 * dues strictly after now inside the current month. The store holds no
 * dated income events yet, so none are booked. A null projection (no
 * balance truth) hides only the projection — never a guessed ₹0 — and
 * any timeline events still render below.
 *
 * The optional 45-day timeline (built by the caller from the same
 * combined obligations as the projection dues) renders below the
 * subline: first 6 events, bill rows with their amount, card-statement
 * rows with text only ('Statement closes' — no invented settlement).
 * An empty timeline renders no section at all.
 */
export function PaydayCard({ derivedTotalPaise, commitments, nowMs, timeline = [], onPress }: PaydayCardProps) {
  const stealth = useKharchaStore((s) => s.stealth);
  const themeMode = useKharchaStore((s) => s.themeMode);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const theme = Palette[themeMode];

  const projection = useMemo(
    () => projectMonthEndBalance({ derivedTotalPaise, commitments, nowMs }),
    [derivedTotalPaise, commitments, nowMs],
  );

  const timelineEvents = timeline;
  // No balance truth hides only the projection; scheduled bills/statements
  // in the timeline still render. Null only when neither section has data.
  if (projection === null && timelineEvents.length === 0) return null;

  const masked = (paise: number) => (stealth ? STEALTH_MASK : formatPaise(paise));
  const timelineOverflow = timelineEvents.length - TIMELINE_PREVIEW_COUNT;
  const projectedPaise = projection?.projectedPaise ?? 0;
  const duesPaise = projection?.duesPaise ?? 0;
  const partial = projection?.partial ?? false;
  const occurrenceCount = projection?.occurrenceCount ?? 0;
  const estSuffix = partial ? ' · est.' : '';
  const paymentLabel = occurrenceCount === 1 ? 'payment' : 'payments';
  const subline =
    duesPaise > 0
      ? `after ${masked(duesPaise)} bills due (${occurrenceCount} ${paymentLabel})${estSuffix}`
      : `No bills due before month-end${estSuffix}`;
  const accessibilityLabel = projection
    ? `Month-end projection ${stealth ? 'hidden amount' : formatPaise(projectedPaise)}` +
      (duesPaise > 0
        ? `, after ${stealth ? 'hidden amount' : formatPaise(duesPaise)} bills due, ${occurrenceCount} ${paymentLabel}`
        : ', no bills due before month-end') +
      (partial ? ', estimate' : '') +
      (timelineEvents.length > 0 ? `, ${timelineEvents.length} upcoming in next 45 days` : '')
    : `Upcoming bills and statement dates, ${timelineEvents.length} upcoming in next 45 days`;

  return (
    <View
      accessible
      accessibilityLabel={accessibilityLabel}
      style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
    >
      <View style={styles.cardHead}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
          {projection ? 'Month-end projection' : 'Upcoming bills & statements'}
        </Text>
      </View>
      {projection ? (
        <>
          <Text
            numberOfLines={1}
            adjustsFontSizeToFit
            minimumFontScale={0.7}
            style={[styles.projectedAmount, { color: theme.ink }]}
          >
            {masked(projectedPaise)}
          </Text>
          <Text style={[Type.rowSub, { color: theme.ink3 }]}>{subline}</Text>
        </>
      ) : null}
      {timelineEvents.length > 0 ? (
        <View style={styles.timeline}>
          <View style={[styles.timelineDivider, { backgroundColor: theme.hairline }]} />
          {timelineEvents.slice(0, TIMELINE_PREVIEW_COUNT).map((event, idx) => {
            const dateLabel = formatDateDefault(event.dateMs, dateFormat);
            const rowA11y =
              event.kind === 'bill'
                ? `${event.label}, payment due ${dateLabel}, ${stealth ? 'hidden amount' : formatPaise(event.amountPaise)}` +
                  (onPress ? '. Open calendar.' : '')
                : `${event.label}, statement closes ${dateLabel}` + (onPress ? '. Open calendar.' : '');
            return (
              <PressableScale
                key={`${event.kind}-${event.sourceId}-${event.dateMs}-${idx}`}
                hitSlop={0}
                disabled={!onPress}
                onPress={onPress}
                accessibilityRole={onPress ? 'button' : undefined}
                accessibilityLabel={onPress ? rowA11y : undefined}
                style={styles.timelineRow}
              >
                <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                  {dateLabel}
                </Text>
                <Text
                  numberOfLines={1}
                  ellipsizeMode="middle"
                  style={[Type.rowSub, { color: theme.ink2, flexShrink: 1 }]}
                >
                  {event.label}
                </Text>
                {event.kind === 'bill' ? (
                  <Text numberOfLines={1} style={[Type.rowSub, { color: theme.ink }]}>
                    {`${masked(event.amountPaise)} due`}
                  </Text>
                ) : (
                  <Text numberOfLines={1} style={[Type.rowSub, { color: theme.ink3 }]}>
                    Statement closes
                  </Text>
                )}
              </PressableScale>
            );
          })}
          {timelineOverflow > 0 ? (
            onPress ? (
              <PressableScale
                hitSlop={0}
                onPress={onPress}
                accessibilityRole="button"
                accessibilityLabel={`+${timelineOverflow} more in next 45 days. Open calendar.`}
              >
                <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                  +{timelineOverflow} more in next 45 days
                </Text>
              </PressableScale>
            ) : (
              <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                +{timelineOverflow} more in next 45 days
              </Text>
            )
          ) : null}
        </View>
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    borderRadius: Radius.lg,
    borderWidth: 1,
    padding: 16,
    marginBottom: 18,
    overflow: 'hidden',
  },
  cardHead: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'baseline',
    marginBottom: 8,
  },
  projectedAmount: {
    fontSize: 28,
    fontFamily: AlloFont.bold,
    letterSpacing: -0.5,
    fontVariant: ['tabular-nums'],
    marginBottom: 4,
  },
  timeline: {
    marginTop: 12,
  },
  timelineDivider: {
    height: StyleSheet.hairlineWidth,
    marginBottom: 10,
  },
  timelineRow: {
    flexDirection: 'row',
    alignItems: 'baseline',
    gap: 10,
    marginBottom: 6,
  },
});
