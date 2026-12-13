import React, { useCallback, useState } from 'react';
import { AppState, Linking, ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useFocusEffect } from 'expo-router';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { CaretRight } from 'phosphor-react-native/src/icons/CaretRight';
import { CheckCircle } from 'phosphor-react-native/src/icons/CheckCircle';
import { Warning } from 'phosphor-react-native/src/icons/Warning';
import { PressableScale } from '../src/components/PressableScale';
import { TrackedAppsDialog } from '../src/components/TrackedAppsDialog';
import { KharchaEngine, type CaptureHealth, type ScanRecord } from '../modules/kharcha-engine';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type, type ThemeTokens } from '../src/theme/tokens';

const SHORT_DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });
const DATE_TIME_FMT = new Intl.DateTimeFormat('en-IN', {
  day: 'numeric',
  month: 'short',
  hour: 'numeric',
  minute: '2-digit',
});
const CHECKUP_ROUTE = '/settings-sms-checkup';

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

function lastScanLine(record: ScanRecord | null): string {
  if (record === null) return 'No scan recorded yet';
  if (record.status === 'running') {
    return `Running since ${DATE_TIME_FMT.format(new Date(record.startedMs))} · ${record.saved} saved so far`;
  }
  if (record.status === 'failed') {
    return `Failed · ${relativeTime(record.endedMs ?? record.startedMs)} · ${record.saved} saved`;
  }
  if (record.endedMs != null) {
    return `Finished ${relativeTime(record.endedMs)} · ${record.saved} saved`;
  }
  return `${record.status} · ${relativeTime(record.startedMs)} · ${record.saved} saved`;
}

function HealthRow({
  theme,
  label,
  text,
  tone,
}: {
  theme: ThemeTokens;
  label: string;
  text: string;
  tone: 'ok' | 'warn' | 'unknown';
}) {
  const color = tone === 'ok' ? theme.accent : tone === 'warn' ? theme.warn : theme.ink3;
  return (
    <View style={styles.healthRow}>
      <Text style={[Type.rowSub, styles.healthLabel, { color: theme.ink2 }]}>{label}</Text>
      {tone === 'ok' ? (
        <CheckCircle size={16} color={color} weight="fill" />
      ) : (
        <Warning size={16} color={color} weight="bold" />
      )}
      <Text style={[Type.rowTitle, { color }]}>{text}</Text>
    </View>
  );
}

export default function CaptureStatusScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [health, setHealth] = useState<CaptureHealth | null>(null);
  const [latest, setLatest] = useState<ScanRecord | null>(null);
  const [trackedAppsVisible, setTrackedAppsVisible] = useState(false);

  const load = useCallback(async () => {
    try {
      const [healthRes, latestRes] = await Promise.all([
        KharchaEngine.getCaptureHealth(),
        KharchaEngine.getLatestScanRecord(),
      ]);
      setHealth(healthRes);
      setLatest(latestRes);
      setError(null);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not load capture status.');
    } finally {
      setLoading(false);
    }
  }, []);

  useFocusEffect(
    useCallback(() => {
      void load();
      // Returning from system settings (e.g. notification access) does not
      // refocus this screen, so also refresh when the app comes back to
      // the foreground instead of showing the pre-trip listener status.
      const sub = AppState.addEventListener('change', (nextState) => {
        if (nextState === 'active') void load();
      });
      return () => {
        sub.remove();
      };
    }, [load]),
  );

  const listenerOff = health !== null && !health.listenerRunning;
  const batteryRestricted = health !== null && !health.batteryExempt;
  const summary = lastScanLine(latest);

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
          Capture status
        </Text>
      </View>

      {loading ? (
        <View style={styles.loadingBox} accessible accessibilityLabel="Loading capture status">
          <Text style={[Type.body, { color: theme.ink2 }]}>Loading capture status…</Text>
        </View>
      ) : (
        <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
          {error ? (
            <View
              accessible
              accessibilityLabel={`Couldn't load capture status. ${error}`}
              style={[styles.errorCard, { backgroundColor: theme.warnTint, borderColor: theme.warn }]}
            >
              <View style={styles.errorHeader}>
                <Warning size={18} color={theme.warn} weight="bold" />
                <Text style={[Type.rowTitle, { color: theme.ink }]}>Couldn&apos;t load capture status</Text>
              </View>
              <Text style={[Type.rowSub, { color: theme.ink2 }]}>{error}</Text>
              <PressableScale
                onPress={() => void load()}
                accessibilityRole="button"
                accessibilityLabel="Retry loading capture status"
                hitSlop={8}
                style={[styles.retryBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
              >
                <Text style={[Type.rowTitle, { color: theme.ink }]}>Retry</Text>
              </PressableScale>
            </View>
          ) : null}

          <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
            Capture health
          </Text>
          <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <HealthRow
              theme={theme}
              label="Listener"
              text={health === null ? 'Unavailable' : health.listenerRunning ? 'On' : 'Off'}
              tone={health === null ? 'unknown' : health.listenerRunning ? 'ok' : 'warn'}
            />
            {listenerOff ? (
              <>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                  Enable notification access in Android Settings so new alerts are captured as they arrive.
                </Text>
                <PressableScale
                  onPress={() => KharchaEngine.openNotificationListenerSettings()}
                  accessibilityRole="button"
                  accessibilityLabel="Open notification access settings"
                  hitSlop={8}
                  style={[styles.actionBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
                >
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>Open notification access settings</Text>
                </PressableScale>
              </>
            ) : null}
            <HealthRow
              theme={theme}
              label="Battery"
              text={health === null ? 'Unavailable' : health.batteryExempt ? 'Unrestricted' : 'Restricted'}
              tone={health === null ? 'unknown' : health.batteryExempt ? 'ok' : 'warn'}
            />
            {batteryRestricted ? (
              <>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                  Allow unrestricted battery use in Android Settings so capture is not delayed in the background.
                </Text>
                <PressableScale
                  onPress={() => void Linking.openSettings().catch(() => {})}
                  accessibilityRole="button"
                  accessibilityLabel="Open battery settings"
                  hitSlop={8}
                  style={[styles.actionBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
                >
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>Open battery settings</Text>
                </PressableScale>
              </>
            ) : null}
          </View>

          <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
            Last scan
          </Text>
          <View
            accessible
            accessibilityLabel={`Last scan. ${summary}`}
            style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
          >
            <Text style={[Type.rowTitle, { color: theme.ink }]}>{summary}</Text>
          </View>

          <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <PressableScale
              onPress={() => setTrackedAppsVisible(true)}
              accessibilityRole="button"
              accessibilityLabel="Tracked apps. How payment alerts are picked up. Tap for details."
              hitSlop={8}
              style={styles.trackedRow}
            >
              <View style={styles.trackedText}>
                <Text style={[Type.rowTitle, { color: theme.ink }]}>Tracked apps</Text>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>How payment alerts are picked up</Text>
              </View>
              <CaretRight size={15} color={theme.ink3} weight="bold" />
            </PressableScale>
          </View>

          <PressableScale
            onPress={() => router.push(CHECKUP_ROUTE as Parameters<typeof router.push>[0])}
            accessibilityRole="button"
            accessibilityLabel="Open SMS check-up"
            hitSlop={8}
            style={[styles.checkupBtn, { backgroundColor: theme.accent }]}
          >
            <Text style={[styles.checkupBtnText, { color: theme.accentInk }]}>Open SMS check-up</Text>
          </PressableScale>
        </ScrollView>
      )}

      <TrackedAppsDialog visible={trackedAppsVisible} onClose={() => setTrackedAppsVisible(false)} />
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
  title: { ...Type.screenTitle },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[4] },
  loadingBox: { flex: 1, alignItems: 'center', justifyContent: 'center', paddingVertical: Space[8] },
  card: { borderWidth: 1, borderRadius: Radius.lg, padding: Space[4], gap: Space[2] },
  errorCard: { borderWidth: 1, borderRadius: Radius.lg, padding: Space[4], gap: Space[2] },
  errorHeader: { flexDirection: 'row', alignItems: 'center', gap: Space[2] },
  retryBtn: {
    alignSelf: 'flex-start',
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[4],
    paddingVertical: Space[2],
    marginTop: Space[1],
  },
  sectionTitle: { marginTop: Space[2], textTransform: 'uppercase' },
  healthRow: { flexDirection: 'row', alignItems: 'center', gap: Space[2] },
  healthLabel: { width: 72 },
  actionBtn: {
    alignSelf: 'flex-start',
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[4],
    paddingVertical: Space[2],
  },
  checkupBtn: {
    borderRadius: Radius.pill,
    paddingVertical: Space[3],
    alignItems: 'center',
    justifyContent: 'center',
  },
  checkupBtnText: { fontSize: 15, fontFamily: AlloFont.bold, letterSpacing: -0.2 },
  trackedRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    minHeight: 44,
  },
  trackedText: { flex: 1, gap: Space[1] },
});
