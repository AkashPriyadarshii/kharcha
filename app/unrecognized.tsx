import React, { useCallback, useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useFocusEffect } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { ArrowLeft, ChatText } from 'phosphor-react-native';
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
  const theme = Palette[themeMode];

  const [items, setItems] = useState<UnrecognizedInboxItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [chip, setChip] = useState<InboxStatus>('pending');
  const [teachItem, setTeachItem] = useState<UnrecognizedInboxItem | null>(null);

  const load = useCallback(async () => {
    try {
      const rows = await KharchaEngine.getUnrecognizedInbox(FETCH_LIMIT);
      setItems(rows);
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

  const counts = useMemo(() => {
    const next: Record<InboxStatus, number> = { pending: 0, taught: 0, dismissed: 0 };
    for (const row of items) next[row.status] += 1;
    return next;
  }, [items]);

  const visibleItems = useMemo(() => items.filter((row) => row.status === chip), [items, chip]);

  const handleQuickDismiss = async (id: number) => {
    tick();
    setActionError(null);
    try {
      await KharchaEngine.setUnrecognizedStatus(id, 'dismissed');
      setItems((prev) => prev.map((row) => (row.id === id ? { ...row, status: 'dismissed' as InboxStatus } : row)));
    } catch {
      setActionError('Could not dismiss. Please try again.');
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
        <ExpressiveEmptyState
          theme={theme}
          icon={<ChatText size={36} color={theme.ink3} weight="duotone" />}
          title="Inbox zero"
          subtitle="Messages the parser doesn't recognise will appear here instead of vanishing."
        />
      ) : visibleItems.length === 0 ? (
        <Text style={[styles.plainEmpty, { color: theme.ink2 }]}>Nothing here yet.</Text>
      ) : (
        <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
          {visibleItems.map((row, idx) => (
            <View
              key={row.id}
              style={[
                styles.card,
                { backgroundColor: theme.surface1, borderColor: theme.hairline },
                idx > 0 ? styles.cardSpaced : null,
              ]}
            >
              <PressableScale
                onPress={() => {
                  if (row.status !== 'pending') return;
                  tick();
                  setTeachItem(row);
                }}
                disabled={row.status !== 'pending'}
                accessibilityRole="button"
                accessibilityLabel={`${row.sender || 'Unknown sender'}, ${relativeTime(row.receivedMs)}${row.status !== 'pending' ? `, ${row.status}` : ''}`}
                accessibilityState={{ disabled: row.status !== 'pending' }}
                hitSlop={0}
                style={styles.cardTap}
              >
                <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                  {row.sender || 'Unknown sender'}
                </Text>
                <Text style={[Type.rowSub, styles.metaLine, { color: theme.ink3 }]}>
                  {relativeTime(row.receivedMs)}
                  {row.status !== 'pending' ? ` · ${row.status === 'taught' ? 'Taught' : 'Dismissed'}` : ''}
                </Text>
                <Text numberOfLines={2} style={[Type.body, styles.bodyPreview, { color: theme.ink2 }]}>
                  {row.body}
                </Text>
              </PressableScale>
              {row.status === 'pending' ? (
                <PressableScale
                  onPress={() => void handleQuickDismiss(row.id)}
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
        </ScrollView>
      )}

      <TeachMessageSheet
        visible={teachItem !== null}
        item={teachItem}
        onClose={() => setTeachItem(null)}
        onTaught={() => void load()}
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
    width: 38,
    height: 38,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { flex: 1, fontSize: 28, fontFamily: AlloFont.bold, letterSpacing: -0.6 },
  countLine: { fontSize: 12, fontFamily: AlloFont.semiBold, paddingHorizontal: Space[5], marginBottom: Space[3] },
  chipsRow: { flexDirection: 'row', flexWrap: 'wrap', gap: 8, paddingHorizontal: Space[5], marginBottom: Space[3] },
  chip: { minHeight: 44, paddingHorizontal: 14, borderRadius: Radius.pill, borderWidth: 1, justifyContent: 'center' },
  chipText: { fontSize: 12, fontFamily: AlloFont.semiBold },
  actionError: { fontSize: 12, fontFamily: AlloFont.semiBold, paddingHorizontal: Space[5], marginBottom: Space[2] },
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
});
