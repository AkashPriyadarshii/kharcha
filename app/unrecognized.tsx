import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useFocusEffect, useLocalSearchParams } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { ChatText } from 'phosphor-react-native/src/icons/ChatText';
import { X } from 'phosphor-react-native/src/icons/X';
import { KharchaEngine, type InboxStatus, type UnrecognizedInboxItem } from '../modules/kharcha-engine';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { PressableScale } from '../src/components/PressableScale';
import { TeachMessageSheet } from '../src/components/TeachMessageSheet';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';

// Single fetch of the newest 200 inbox rows (all statuses); chips filter
// client-side. The native queue keeps only the newest 200 overall, so older
// taught/dismissed rows can crowd out older pending ones at the cap.
const FETCH_LIMIT = 200;

// Bounds PressableScale/card mounts per chip (established cap pattern:
// CategoryDetailSheet MAX_VISIBLE_ROWS). Full set stays in state.
const MAX_VISIBLE_ITEMS = 50;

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

const CHIPS: { id: InboxStatus; label: string }[] = [
  { id: 'pending', label: 'Waiting' },
  { id: 'taught', label: 'Taught' },
  { id: 'dismissed', label: 'Dismissed' },
];

export default function UnrecognizedScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const transactions = useKharchaStore((s) => s.transactions);
  const theme = Palette[themeMode];

  const [items, setItems] = useState<UnrecognizedInboxItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [chip, setChip] = useState<InboxStatus>('pending');
  // Pagination window: at most MAX_VISIBLE_ITEMS cards mount initially;
  // the footer expands the window so every fetched message stays reachable.
  const [visibleCount, setVisibleCount] = useState(MAX_VISIBLE_ITEMS);
  const [prevChip, setPrevChip] = useState(chip);
  if (chip !== prevChip) {
    setPrevChip(chip);
    setVisibleCount(MAX_VISIBLE_ITEMS);
  }
  const [teachItem, setTeachItem] = useState<UnrecognizedInboxItem | null>(null);
  const [undoInfo, setUndoInfo] = useState<{ item: UnrecognizedInboxItem; kind: 'taught' | 'dismissed' } | null>(null);
  const [undoBusy, setUndoBusy] = useState(false);
  const [undoError, setUndoError] = useState<string | null>(null);

  // Deep-link target from review-inbox: only a plain positive integer id
  // highlights; anything else (absent, non-numeric, array at runtime) is ignored.
  const params = useLocalSearchParams<{ id?: string }>();
  const highlightId = ((): number | null => {
    const raw = typeof params.id === 'string' ? params.id.trim() : '';
    const parsed = Number(raw);
    return raw !== '' && Number.isInteger(parsed) && parsed > 0 ? parsed : null;
  })();
  const scrollViewRef = useRef<React.ComponentRef<typeof ScrollView>>(null);
  const cardOffsetsRef = useRef(new Map<number, number>());
  // Wave C2 C4-call-sites: Teach return-focus. Card nodes register per
  // row id; the tapped card's node is copied into teachTriggerRef at
  // press time (a shared callback ref alone would end on the last card).
  const teachTriggerRef = useRef<unknown>(null);
  const teachRowNodesRef = useRef(new Map<number, unknown>());
  const scrolledHighlightRef = useRef<number | null>(null);

  const load = useCallback(async () => {
    try {
      const rows = await KharchaEngine.getUnrecognizedInbox(FETCH_LIMIT);
      setItems(rows);
      if (highlightId !== null && scrolledHighlightRef.current !== highlightId) {
        const target = rows.find((row) => row.id === highlightId);
        if (target) setChip(target.status);
      }
      setLoadError(false);
    } catch {
      // A bridge throw is an error state, never an empty inbox.
      setLoadError(true);
    } finally {
      setLoading(false);
    }
  }, [highlightId]);

  useFocusEffect(
    useCallback(() => {
      void load();
    }, [load]),
  );

  const tick = () => {
    if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
  };

  const counts = useMemo(() => {
    const next: Record<InboxStatus, number> = { pending: 0, taught: 0, dismissed: 0 };
    for (const row of items) next[row.status] += 1;
    return next;
  }, [items]);

  const visibleItems = useMemo(() => items.filter((row) => row.status === chip), [items, chip]);
  // Deep-link guarantee: a highlighted card beyond the window expands it
  // (derived during render) so the target always mounts.
  const highlightIndex =
    highlightId === null ? -1 : visibleItems.findIndex((row) => row.id === highlightId);
  const effectiveVisibleCount =
    highlightIndex >= 0 ? Math.max(visibleCount, highlightIndex + 1) : visibleCount;
  const cappedVisibleItems = useMemo(
    () => visibleItems.slice(0, effectiveVisibleCount),
    [visibleItems, effectiveVisibleCount]
  );

  // Land on the deep-linked card once: switch to its tab if needed, then
  // scroll to its measured offset (double rAF, after layout settles).
  useEffect(() => {
    if (highlightId === null || loading || loadError) return;
    const row = items.find((r) => r.id === highlightId);
    if (!row) return;
    if (chip !== row.status) return;
    if (scrolledHighlightRef.current === highlightId) return;
    let innerFrame = 0;
    const outerFrame = requestAnimationFrame(() => {
      innerFrame = requestAnimationFrame(() => {
        const y = cardOffsetsRef.current.get(highlightId);
        if (y !== undefined) {
          scrollViewRef.current?.scrollTo({ y: Math.max(0, y - Space[3]), animated: false });
          // Mark handled only once the card actually mounted + measured;
          // otherwise a later layout pass must retry the scroll.
          scrolledHighlightRef.current = highlightId;
        }
      });
    });
    return () => {
      cancelAnimationFrame(outerFrame);
      if (innerFrame) cancelAnimationFrame(innerFrame);
    };
  }, [highlightId, loading, loadError, items, chip]);

  const handleQuickDismiss = async (item: UnrecognizedInboxItem) => {
    tick();
    setActionError(null);
    try {
      await KharchaEngine.setUnrecognizedStatus(item.id, 'dismissed');
      setItems((prev) => prev.map((row) => (row.id === item.id ? { ...row, status: 'dismissed' as InboxStatus } : row)));
      setUndoInfo({ item, kind: 'dismissed' });
      setUndoError(null);
    } catch {
      setActionError('Could not dismiss. Please try again.');
    }
  };

  const handleTaught = (info: { item: UnrecognizedInboxItem; kind: 'taught' | 'dismissed' }) => {
    setActionError(null);
    setUndoInfo(info);
    setUndoError(null);
    void load();
  };

  const handleUndo = async () => {
    if (!undoInfo || undoBusy) return;
    const target = undoInfo;
    tick();
    setUndoBusy(true);
    setUndoError(null);
    try {
      await KharchaEngine.setUnrecognizedStatus(target.item.id, 'pending');
      setItems((prev) => prev.map((row) => (row.id === target.item.id ? { ...row, status: 'pending' as InboxStatus } : row)));
      setChip('pending');
      setUndoInfo(null);
      if (target.kind === 'taught') {
        setTeachItem({ ...target.item, status: 'pending' });
      }
    } catch {
      setUndoError('Undo failed. Please try again.');
    } finally {
      setUndoBusy(false);
    }
  };

  const handleMoveBackToWaiting = async (item: UnrecognizedInboxItem) => {
    tick();
    setActionError(null);
    try {
      await KharchaEngine.setUnrecognizedStatus(item.id, 'pending');
      setItems((prev) => prev.map((row) => (row.id === item.id ? { ...row, status: 'pending' as InboxStatus } : row)));
      setUndoInfo(null);
      setUndoError(null);
      setChip('pending');
    } catch {
      setActionError('Could not move back to Waiting. Please try again.');
    }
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
          Unrecognized messages
        </Text>
      </View>

      <Text style={[styles.countLine, { color: theme.ink2 }]}>
        {counts.pending} waiting · keeps newest 200 on this device
      </Text>
      <Text style={[styles.retentionLine, { color: theme.ink3 }]}>
        Taught and dismissed messages stay on this device until only the newest 200 remain, or you wipe your data.
      </Text>

      <View style={styles.chipsRow}>
        {CHIPS.map((c) => {
          const selectedChip = chip === c.id;
          return (
            <PressableScale
              key={c.id}
              hitSlop={6}
              onPress={() => {
                tick();
                setChip(c.id);
              }}
              accessibilityRole="button"
              accessibilityLabel={`${c.label}, ${counts[c.id]}`}
              accessibilityState={{ selected: selectedChip }}
              style={[
                styles.chip,
                {
                  backgroundColor: selectedChip ? theme.ink : theme.surface1,
                  borderColor: selectedChip ? theme.ink : theme.hairline,
                },
              ]}
            >
              <Text style={[styles.chipText, { color: selectedChip ? theme.bg : theme.ink2 }]}>
                {c.label} · {counts[c.id]}
              </Text>
            </PressableScale>
          );
        })}
      </View>

      {actionError ? (
        <Text accessibilityLiveRegion="polite" style={[styles.actionError, { color: theme.ink2 }]}>
          {actionError}
        </Text>
      ) : null}

      {undoInfo ? (
        <View
          accessible
          accessibilityLabel={`${undoInfo.kind === 'taught' ? 'Message taught' : 'Message dismissed'}. Undo available.`}
          style={[styles.undoCard, { backgroundColor: theme.surface2, borderColor: theme.hairlineStrong }]}
        >
          <View style={styles.flex}>
            <Text style={[Type.rowTitle, { color: theme.ink }]}>
              {undoInfo.kind === 'taught' ? 'Message taught' : 'Message dismissed'}
            </Text>
            <Text style={[Type.rowSub, { color: theme.ink2 }]}>Moved out of Waiting</Text>
            {undoError ? (
              <Text accessibilityLiveRegion="polite" style={[Type.rowSub, styles.undoError, { color: theme.warn }]}>
                {undoError}
              </Text>
            ) : null}
          </View>
          <PressableScale
            disabled={undoBusy}
            onPress={() => void handleUndo()}
            accessibilityRole="button"
            accessibilityLabel="Undo"
            accessibilityState={{ disabled: undoBusy }}
            hitSlop={12}
            style={styles.undoBtn}
          >
            <Text style={[styles.undoText, { color: theme.accent }]}>{undoBusy ? 'Undoing…' : 'Undo'}</Text>
          </PressableScale>
          <PressableScale
            disabled={undoBusy}
            onPress={() => {
              setUndoInfo(null);
              setUndoError(null);
            }}
            accessibilityRole="button"
            accessibilityLabel="Dismiss undo"
            accessibilityState={{ disabled: undoBusy }}
            hitSlop={8}
            style={styles.undoDismiss}
          >
            <X size={16} color={theme.ink2} />
          </PressableScale>
        </View>
      ) : null}

      {loading ? (
        <Text style={[styles.plainEmpty, { color: theme.ink2 }]}>Loading messages…</Text>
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
            icon={<ChatText size={36} color={theme.ink3} weight="duotone" />}
            title="Nothing captured yet"
            subtitle="Scan your SMS inbox to capture messages."
            actionLabel="Scan SMS inbox"
            onAction={() => router.push('/settings-sms-checkup' as Parameters<typeof router.push>[0])}
          />
        ) : (
          <ExpressiveEmptyState
            theme={theme}
            icon={<ChatText size={36} color={theme.ink3} weight="duotone" />}
            title="Inbox zero"
            subtitle="Messages the parser doesn't recognise will appear here instead of vanishing."
            actionLabel="Open Review inbox"
            onAction={() => router.push('/review-inbox' as Parameters<typeof router.push>[0])}
          />
        )
      ) : visibleItems.length === 0 ? (
        <Text style={[styles.plainEmpty, { color: theme.ink2 }]}>Nothing here yet.</Text>
      ) : (
        <ScrollView ref={scrollViewRef} showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
          {cappedVisibleItems.map((row, idx) => (
            <View
              key={row.id}
              onLayout={(e) => {
                cardOffsetsRef.current.set(row.id, e.nativeEvent.layout.y);
              }}
              style={[
                styles.card,
                { backgroundColor: theme.surface1, borderColor: theme.hairline },
                row.id === highlightId ? { borderColor: theme.accent, borderWidth: 2 } : null,
                idx > 0 ? styles.cardSpaced : null,
              ]}
            >
              <PressableScale
                ref={(node) => {
                  if (node) teachRowNodesRef.current.set(row.id, node);
                  else teachRowNodesRef.current.delete(row.id);
                }}
                onPress={() => {
                  if (row.status === 'pending') {
                    teachTriggerRef.current = teachRowNodesRef.current.get(row.id) ?? null;
                    tick();
                    setTeachItem(row);
                  } else {
                    void handleMoveBackToWaiting(row);
                  }
                }}
                accessibilityRole="button"
                accessibilityLabel={`${row.sender || 'Unknown sender'}, ${relativeTime(row.receivedMs)}${row.status !== 'pending' ? `, ${row.status}, tap to move back to Waiting` : ''}`}
                hitSlop={0}
                style={styles.cardTap}
              >
                <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                  {row.sender || 'Unknown sender'}
                </Text>
                <Text style={[Type.rowSub, styles.metaLine, { color: theme.ink3 }]}>
                  {relativeTime(row.receivedMs)}
                  {row.status !== 'pending'
                    ? ` · ${row.status === 'taught' ? 'Taught' : 'Dismissed'} · Tap to move back to Waiting`
                    : ''}
                </Text>
                <Text numberOfLines={2} style={[Type.body, styles.bodyPreview, { color: theme.ink2 }]}>
                  {row.body}
                </Text>
              </PressableScale>
              {row.status === 'pending' ? (
                <PressableScale
                  onPress={() => void handleQuickDismiss(row)}
                  accessibilityRole="button"
                  accessibilityLabel={`Dismiss message from ${row.sender || 'unknown sender'}`}
                  hitSlop={8}
                  style={[styles.dismissBtn, { borderColor: theme.hairline }]}
                >
                  <Text style={[styles.dismissText, { color: theme.ink2 }]}>Dismiss</Text>
                </PressableScale>
              ) : null}
            </View>
          ))}
          {visibleItems.length > cappedVisibleItems.length ? (
            <PressableScale
              onPress={() => {
                tick();
                setVisibleCount((count) => count + MAX_VISIBLE_ITEMS);
              }}
              accessibilityRole="button"
              accessibilityLabel={`Show older messages, ${visibleItems.length - cappedVisibleItems.length} remaining`}
              style={styles.showMore}
            >
              <Text style={[styles.plainEmpty, { color: theme.ink3 }]}>
                Showing {cappedVisibleItems.length} of {visibleItems.length} — show older messages
              </Text>
            </PressableScale>
          ) : null}
        </ScrollView>
      )}

      <TeachMessageSheet
        visible={teachItem !== null}
        item={teachItem}
        onClose={() => setTeachItem(null)}
        onTaught={handleTaught}
        restoreFocusTo={teachTriggerRef}
      />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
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
  chipsRow: { flexDirection: 'row', flexWrap: 'wrap', gap: 8, paddingHorizontal: Space[5], marginBottom: Space[3] },
  chip: { minHeight: 44, paddingHorizontal: 14, borderRadius: Radius.pill, borderWidth: 1, justifyContent: 'center' },
  chipText: { fontSize: 12, fontFamily: AlloFont.semiBold },
  actionError: { fontSize: 12, fontFamily: AlloFont.semiBold, paddingHorizontal: Space[5], marginBottom: Space[2] },
  plainEmpty: { textAlign: 'center', paddingVertical: Space[8] },
  showMore: { alignItems: 'center', paddingVertical: Space[2] },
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
  card: { borderRadius: Radius.lg, borderWidth: 1, padding: Space[4] },
  cardSpaced: { marginTop: Space[3] },
  cardTap: { width: '100%' },
  metaLine: { marginTop: 2 },
  bodyPreview: { marginTop: Space[2] },
  dismissBtn: {
    alignSelf: 'flex-start',
    minHeight: 38,
    paddingHorizontal: Space[3],
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: Space[3],
  },
  dismissText: { fontSize: 13, fontFamily: AlloFont.semiBold },
  flex: { flex: 1 },
  retentionLine: { fontSize: 12, lineHeight: 17, paddingHorizontal: Space[5], marginBottom: Space[3] },
  undoCard: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    marginHorizontal: Space[5],
    marginBottom: Space[3],
  },
  undoBtn: { paddingHorizontal: Space[2], paddingVertical: Space[2] },
  undoDismiss: { width: 36, height: 36, alignItems: 'center', justifyContent: 'center' },
  undoText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
  undoError: { marginTop: Space[1] },
});
