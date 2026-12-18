import React, { useCallback, useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useFocusEffect } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { CheckCircle } from 'phosphor-react-native/src/icons/CheckCircle';
import { KharchaEngine, type UnrecognizedInboxItem } from '../modules/kharcha-engine';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { formatPaise } from '../src/utils/money';
import { derivedBalancesByAccount } from '../src/utils/accountBalance';
import { balanceGapDismissalKey, findBalanceGaps } from '../src/utils/balanceGaps';
import { correctionFixRate, isInsightDismissed } from '../src/utils/storeHelpers';
import {
  mergeReviewInbox,
  type ReviewInboxItem,
  type ReviewInboxSource,
} from '../src/utils/reviewInbox';

// Unified Review inbox v0: balance mismatches, needs-review transactions,
// and pending unrecognized messages in one list (read-only merge; taps
// deep-link into the existing ledger / unrecognized flows).
const FETCH_LIMIT = 200;

// Bounds PressableScale mounts per section; the remainder stays reachable
// via the section footer (Ledger for balance/review, Unrecognized for
// unparsed) — CategoryDetailSheet wave-2 pattern.
const MAX_VISIBLE_ROWS_PER_SECTION = 50;

const SHORT_DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });

function relativeTime(ts: number): string {
  const diffMs = Date.now() - ts;
  if (diffMs < 60_000) return 'Just now';
  const mins = Math.floor(diffMs / 60_000);
  if (mins < 60) return `${mins}m ago`;
  const hrs = Math.floor(diffMs / 3_600_000);
  if (hrs < 24) return `${hrs}h ago`;
  const days = Math.floor(diffMs / 86_400_000);
  if (days === 1) return 'Yesterday';
  return SHORT_DATE_FMT.format(new Date(ts));
}

const SECTIONS: { source: ReviewInboxSource; title: string; reason: string }[] = [
  { source: 'balance', title: 'Balance mismatch', reason: 'Balance doesn’t match' },
  { source: 'review', title: 'Needs a look', reason: 'Not sure' },
  { source: 'unparsed', title: 'Unrecognized messages', reason: 'Message not recognized' },
];

// Plain-words labels for the parser's machine review-reason codes
// (kharcha-core outcome.rs). Raw codes/scores are never shown; unknown
// codes simply omit the label.
const REVIEW_REASON_LABELS: Record<string, string> = {
  uncorroborated: 'Couldn’t confirm the amount',
  fallback_merchant: 'Merchant name was unclear',
  contextual_amount: 'Amount needed a second look',
};

const REASON_BY_SOURCE: Record<ReviewInboxSource, string> = {
  balance: 'Balance doesn’t match',
  review: 'Not sure',
  unparsed: 'Message not recognized',
};

export default function ReviewInboxScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const transactions = useKharchaStore((s) => s.transactions);
  const balanceDiscrepancies = useKharchaStore((s) => s.balanceDiscrepancies);
  const correctionEventCounters = useKharchaStore((s) => s.correctionEventCounters);
  const insightDismissals = useKharchaStore((s) => s.insightDismissals);
  const dismissInsight = useKharchaStore((s) => s.dismissInsight);
  const theme = Palette[themeMode];

  const [inboxRows, setInboxRows] = useState<UnrecognizedInboxItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(false);

  const load = useCallback(async () => {
    try {
      const rows = await KharchaEngine.getUnrecognizedInbox(FETCH_LIMIT);
      setInboxRows(rows);
      setLoadError(false);
    } catch {
      // A bridge throw is an error state, never an empty inbox.
      setLoadError(true);
    } finally {
      setLoading(false);
    }
  }, []);

  useFocusEffect(
    useCallback(() => {
      void load();
    }, [load]),
  );

  const tick = () => {
    if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
  };

  const items = useMemo(
    () => mergeReviewInbox({ transactions, balanceDiscrepancies, unrecognized: inboxRows }),
    [transactions, balanceDiscrepancies, inboxRows],
  );

  // Persistent-delta balance gaps: one dismissible card per collapsed run.
  // Dismissals ride the sanitized insightDismissals record; gaps are
  // flag-only and never auto-booked.
  const balanceGaps = useMemo(
    () =>
      findBalanceGaps(balanceDiscrepancies, {
        // As-of the newest transaction (pure; no clock read in render).
        balancePaiseByKey: derivedBalancesByAccount(
          transactions,
          transactions.reduce((max, t) => Math.max(max, t.timestampMs), 0),
        ),
      }).filter((gap) => {
        const key = balanceGapDismissalKey(gap);
        return key !== null && !isInsightDismissed(insightDismissals, key);
      }),
    [balanceDiscrepancies, transactions, insightDismissals],
  );

  // Honest EVENT counts (persisted at each editor save), not the old
  // conflated snapshot share that merged approve-as-is with fixes.
  // Shown only once any event has been recorded.
  const correctionFix = correctionFixRate(correctionEventCounters);
  const correctionParts = [
    correctionEventCounters.approveAsIs > 0
      ? `${correctionEventCounters.approveAsIs} approved as-is`
      : null,
    correctionEventCounters.fixFields > 0 ? `${correctionEventCounters.fixFields} fixed` : null,
    correctionEventCounters.editNeverReviewed > 0
      ? `${correctionEventCounters.editNeverReviewed} edited (wasn’t flagged)`
      : null,
    // Bar calibration readout (v1.1.0 plan item 13): only once enough
    // reviewed saves exist for a share to mean anything.
    correctionFix.rate !== null && correctionFix.reviewedEvents >= 5
      ? `${Math.round(correctionFix.rate * 100)}% needed a fix`
      : null,
  ].filter((part): part is string => part !== null);

  const balanceCount = items.filter((item) => item.source === 'balance').length;
  const reviewCount = items.filter((item) => item.source === 'review').length;
  const unparsedCount = items.filter((item) => item.source === 'unparsed').length;
  const queueParts = [
    balanceCount > 0 ? `${balanceCount} balance ${balanceCount === 1 ? 'check' : 'checks'}` : null,
    reviewCount > 0 ? `${reviewCount} needs a look` : null,
    unparsedCount > 0 ? `${unparsedCount} unrecognized` : null,
  ].filter((part): part is string => part !== null);

  // Stealth-aware money: masked under stealth, real otherwise (sibling pattern).
  const money = (paise: number | null): string | null =>
    paise === null ? null : stealth ? '••••' : formatPaise(paise);
  const signedMoney = (item: ReviewInboxItem): string | null =>
    item.amountPaise === null
      ? null
      : stealth
        ? '••••'
        : formatPaise(item.amountPaise, item.isIncome === true);

  const openItem = (item: ReviewInboxItem) => {
    tick();
    if (item.source === 'review') {
      router.push({ pathname: '/(tabs)/ledger', params: { filter: 'review' } });
    } else if (item.source === 'balance') {
      router.push('/(tabs)/ledger');
    } else {
      router.push({ pathname: '/unrecognized', params: { id: item.refId } });
    }
  };

  const rowDetail = (item: ReviewInboxItem): string | null => {
    if (item.source === 'balance') {
      const expected = money(item.expectedPaise);
      const reported = money(item.reportedPaise);
      return expected !== null && reported !== null
        ? `Expected ${expected} · Recorded ${reported}`
        : null;
    }
    if (item.source === 'review') {
      const amount = signedMoney(item);
      const reasonLabel = item.reviewReason ? REVIEW_REASON_LABELS[item.reviewReason] : undefined;
      return [item.category, amount, reasonLabel].filter(Boolean).join(' · ') || null;
    }
    return null;
  };

  const rowLabel = (item: ReviewInboxItem): string => {
    const amountLabel =
      item.amountPaise !== null
        ? stealth
          ? 'amount hidden'
          : formatPaise(item.amountPaise, item.isIncome === true)
        : item.source === 'balance' && !stealth && item.expectedPaise !== null
          ? `expected ${formatPaise(item.expectedPaise)}`
          : '';
    return [item.title, REASON_BY_SOURCE[item.source], amountLabel, relativeTime(item.timestampMs)]
      .filter(Boolean)
      .join(', ');
  };

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top', 'bottom']}>
      <View style={styles.header}>
        <PressableScale
          onPress={() => router.back()}
          accessibilityRole="button"
          accessibilityLabel="Go back"
          hitSlop={12}
          style={[styles.backBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
        >
          <ArrowLeft size={18} color={theme.ink} />
        </PressableScale>
        <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
          Review inbox
        </Text>
      </View>

      <Text style={[styles.countLine, { color: theme.ink2 }]}>
        {items.length} to review{queueParts.length > 0 ? `: ${queueParts.join(' · ')}` : ''}
        {correctionParts.length > 0 ? ` · ${correctionParts.join(' · ')}` : ''}
      </Text>

      {loading ? (
        <Text style={[styles.plainEmpty, { color: theme.ink2 }]}>Loading inbox…</Text>
      ) : loadError ? (
        <View style={styles.plainEmptyWrap}>
          <Text style={[Type.body, { color: theme.ink2 }]}>Couldn’t load your inbox.</Text>
          <PressableScale
            onPress={() => {
              tick();
              setLoading(true);
              void load();
            }}
            accessibilityRole="button"
            accessibilityLabel="Retry loading inbox"
            hitSlop={8}
            style={[styles.retryBtn, { backgroundColor: theme.accent }]}
          >
            <Text style={[styles.retryText, { color: theme.accentInk }]}>Retry</Text>
          </PressableScale>
        </View>
      ) : items.length === 0 ? (
        transactions.length === 0 ? (
          <ExpressiveEmptyState
            theme={theme}
            icon={<CheckCircle size={36} color={theme.ink3} weight="duotone" />}
            title="Nothing captured yet"
            subtitle="Scan your SMS inbox to pull in transactions to review."
            actionLabel="Scan SMS inbox"
            onAction={() => router.push('/settings-sms-checkup' as Parameters<typeof router.push>[0])}
          />
        ) : (
          <ExpressiveEmptyState
            theme={theme}
            icon={<CheckCircle size={36} color={theme.ink3} weight="duotone" />}
            title="Inbox zero"
            subtitle="Balance mismatches, unsure transactions, and unrecognized messages will appear here."
          />
        )
      ) : (
        <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
          <Text style={[styles.evidenceNote, { color: theme.ink3 }]}>
            Saved entries show the details we worked out. Full message text is shown only for
            unrecognized messages.
          </Text>
          {SECTIONS.map((section) => {
            const rows = items.filter((item) => item.source === section.source);
            if (rows.length === 0) return null;
            const visibleRows = rows.slice(0, MAX_VISIBLE_ROWS_PER_SECTION);
            const openSectionAll = () => {
              tick();
              if (section.source === 'unparsed') {
                router.push({ pathname: '/unrecognized' });
              } else if (section.source === 'review') {
                router.push({ pathname: '/(tabs)/ledger', params: { filter: 'review' } });
              } else {
                router.push('/(tabs)/ledger');
              }
            };
            return (
              <View key={section.source} style={styles.section}>
                <View style={styles.sectionHeader}>
                  <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
                    {section.title}
                  </Text>
                  <View
                    style={[
                      styles.badge,
                      { backgroundColor: theme.surface2, borderColor: theme.hairline },
                    ]}
                  >
                    <Text style={[styles.badgeText, { color: theme.ink2 }]}>{rows.length}</Text>
                  </View>
                </View>
                {section.source === 'balance'
                  ? balanceGaps.map((gap) => {
                      const gapKey = balanceGapDismissalKey(gap);
                      const absPaise = Math.abs(gap.deltaPaise);
                      const amountText = stealth ? '••••' : formatPaise(absPaise);
                      const headline =
                        gap.deltaPaise < 0
                          ? `${amountText} missing — likely a ≤₹500 no-SMS txn`
                          : `${amountText} unmatched — likely a ≤₹500 no-SMS txn`;
                      return (
                        <View
                          key={gapKey ?? `${gap.key}:${gap.fromMs}:${gap.deltaPaise}`}
                          style={[styles.card, styles.gapCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
                        >
                          <Text style={[Type.rowTitle, { color: theme.ink }]}>{headline}</Text>
                          <Text style={[Type.rowSub, styles.metaLine, { color: theme.ink3 }]}>
                            Same difference at {gap.anchorCount} balance reports ·{' '}
                            {relativeTime(gap.fromMs)} – {relativeTime(gap.toMs)}
                          </Text>
                          {gapKey ? (
                            <PressableScale
                              onPress={() => {
                                tick();
                                dismissInsight(gapKey);
                              }}
                              accessibilityRole="button"
                              accessibilityLabel="Dismiss this balance gap"
                              hitSlop={8}
                              style={styles.dismissGapBtn}
                            >
                              <Text style={[Type.rowTitle, { color: theme.accent }]}>Dismiss</Text>
                            </PressableScale>
                          ) : null}
                        </View>
                      );
                    })
                  : null}
                {visibleRows.map((item, idx) => {
                  const detail = rowDetail(item);
                  const amount = item.source === 'balance' ? null : signedMoney(item);
                  return (
                    <PressableScale
                      key={item.id}
                      onPress={() => openItem(item)}
                      accessibilityRole="button"
                      accessibilityLabel={rowLabel(item)}
                      hitSlop={0}
                      style={[
                        styles.card,
                        { backgroundColor: theme.surface1, borderColor: theme.hairline },
                        idx > 0 ? styles.cardSpaced : null,
                      ]}
                    >
                      <View style={styles.cardTop}>
                        <Text numberOfLines={1} style={[Type.rowTitle, styles.flex, { color: theme.ink }]}>
                          {item.title}
                        </Text>
                        {amount ? (
                          <Text style={[Type.amount, { color: theme.ink }]}>{amount}</Text>
                        ) : null}
                      </View>
                      <Text style={[Type.rowSub, styles.metaLine, { color: theme.ink3 }]}>
                        {section.reason} · {relativeTime(item.timestampMs)}
                      </Text>
                      {detail ? (
                        <Text numberOfLines={1} style={[Type.rowSub, styles.metaLine, { color: theme.ink2 }]}>
                          {detail}
                        </Text>
                      ) : null}
                      {item.source === 'unparsed' && item.body ? (
                        <Text numberOfLines={2} style={[Type.body, styles.bodyPreview, { color: theme.ink2 }]}>
                          {item.body}
                        </Text>
                      ) : null}
                    </PressableScale>
                  );
                })}
                {rows.length > MAX_VISIBLE_ROWS_PER_SECTION ? (
                  <>
                    <Text style={[styles.cappedNote, { color: theme.ink3 }]}>
                      Showing {MAX_VISIBLE_ROWS_PER_SECTION} of {rows.length} in this group
                    </Text>
                    <PressableScale
                      onPress={openSectionAll}
                      accessibilityRole="button"
                      accessibilityLabel={`See all ${rows.length} — ${section.title}`}
                      hitSlop={8}
                      style={styles.seeAllBtn}
                    >
                      <Text style={[Type.rowTitle, { color: theme.accent }]}>See all ›</Text>
                    </PressableScale>
                  </>
                ) : null}
              </View>
            );
          })}
        </ScrollView>
      )}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  flex: { flex: 1 },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    paddingHorizontal: Space[5],
    paddingTop: Space[3],
    paddingBottom: Space[4],
  },
  backBtn: {
    width: 44,
    height: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { flex: 1, ...Type.screenTitle },
  countLine: { fontSize: 12, fontFamily: AlloFont.semiBold, paddingHorizontal: Space[5], marginBottom: Space[3] },
  plainEmpty: { textAlign: 'center', paddingVertical: Space[8] },
  plainEmptyWrap: { alignItems: 'center', gap: Space[4], paddingVertical: Space[8] },
  retryBtn: {
    minHeight: 48,
    paddingHorizontal: 24,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  retryText: { fontSize: 14, fontFamily: AlloFont.bold },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8] },
  evidenceNote: { fontSize: 12, marginBottom: Space[4] },
  section: { marginBottom: Space[5] },
  sectionHeader: { flexDirection: 'row', alignItems: 'center', gap: 8, marginBottom: Space[3] },
  badge: {
    minWidth: 24,
    height: 20,
    paddingHorizontal: 6,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  badgeText: { fontSize: 11, fontFamily: AlloFont.bold },
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: Space[4] },
  gapCard: { marginBottom: Space[3] },
  dismissGapBtn: { minHeight: 44, justifyContent: 'center', alignSelf: 'flex-start', marginTop: Space[1] },
  cardSpaced: { marginTop: Space[3] },
  cardTop: { flexDirection: 'row', alignItems: 'center', gap: Space[3] },
  metaLine: { marginTop: 2 },
  bodyPreview: { marginTop: Space[2] },
  cappedNote: { fontSize: 12, lineHeight: 17, marginTop: Space[3] },
  seeAllBtn: { minHeight: 44, justifyContent: 'center', alignSelf: 'flex-start' },
});
