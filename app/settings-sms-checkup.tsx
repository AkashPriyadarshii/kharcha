import React, { useCallback, useEffect, useRef, useState } from 'react';
import { PermissionsAndroid, Platform, ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useFocusEffect } from 'expo-router';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { ChatText } from 'phosphor-react-native/src/icons/ChatText';
import { CheckCircle } from 'phosphor-react-native/src/icons/CheckCircle';
import { Warning } from 'phosphor-react-native/src/icons/Warning';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { PressableScale } from '../src/components/PressableScale';
import { KharchaEngine, type CaptureHealth, type ScanRecord } from '../modules/kharcha-engine';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type, type ThemeTokens } from '../src/theme/tokens';

const RUNNING_WINDOW_MS = 10 * 60_000;
const SHORT_DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });
const DATE_TIME_FMT = new Intl.DateTimeFormat('en-IN', {
  day: 'numeric',
  month: 'short',
  hour: 'numeric',
  minute: '2-digit',
});
const DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });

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

function statusLine(record: ScanRecord): string {
  if (record.status === 'running') {
    return `Running since ${DATE_TIME_FMT.format(new Date(record.startedMs))}`;
  }
  if (record.status === 'failed') {
    return `Failed · ${relativeTime(record.endedMs ?? record.startedMs)}`;
  }
  if (record.status === 'cancelled') {
    return `Cancelled · ${relativeTime(record.endedMs ?? record.startedMs)}`;
  }
  if (record.endedMs != null) {
    return `Finished ${relativeTime(record.endedMs)}`;
  }
  return `${record.status.charAt(0).toUpperCase()}${record.status.slice(1)} · ${relativeTime(record.startedMs)}`;
}

function statusColor(record: ScanRecord, theme: ThemeTokens): string {
  if (record.status === 'running') return theme.warn;
  if (record.status === 'failed') return theme.spendOver;
  if (record.status === 'cancelled') return theme.ink3;
  return theme.accent;
}

function statusWord(record: ScanRecord): string {
  return `${record.status.charAt(0).toUpperCase()}${record.status.slice(1)}`;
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

export default function SmsCheckupScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const drainSms = useKharchaStore((s) => s.drainSms);
  const theme = Palette[themeMode];

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [latest, setLatest] = useState<ScanRecord | null>(null);
  const [history, setHistory] = useState<ScanRecord[]>([]);
  const [health, setHealth] = useState<CaptureHealth | null>(null);
  const [unusedRestrictionsStatus, setUnusedRestrictionsStatus] = useState(-1);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [scanning, setScanning] = useState(false);
  const [scanProgressExamined, setScanProgressExamined] = useState(0);

  useEffect(() => {
    if (!scanning) return;
    const subscription = KharchaEngine.addSmsScanProgressListener((event) => {
      setScanProgressExamined(event.examined);
    });
    return () => subscription.remove();
  }, [scanning]);
  const [scanError, setScanError] = useState<string | null>(null);

  // Coalesce overlapping refreshes (focus + retry + post-scan reload) so
  // no two loads run concurrently and a slower stale response cannot
  // overwrite a fresher one.
  const loadInFlight = useRef<Promise<void> | null>(null);
  const load = useCallback((): Promise<void> => {
    if (loadInFlight.current) return loadInFlight.current;
    const run = (async () => {
      try {
        const [latestRes, historyRes, healthRes, unusedStatusRes] = await Promise.all([
          KharchaEngine.getLatestScanRecord(),
          KharchaEngine.getScanHistory(5),
          KharchaEngine.getCaptureHealth(),
          KharchaEngine.getUnusedAppRestrictionsStatus(),
        ]);
        setLatest(latestRes);
        setHistory(historyRes);
        setHealth(healthRes);
        setUnusedRestrictionsStatus(unusedStatusRes);
        setError(null);
        setNowMs(Date.now());
      } catch (e) {
        setError(e instanceof Error ? e.message : 'Could not load scan records.');
      } finally {
        setLoading(false);
        loadInFlight.current = null;
      }
    })();
    loadInFlight.current = run;
    return run;
  }, []);

  useFocusEffect(
    useCallback(() => {
      void load();
    }, [load]),
  );

  const runningFresh =
    latest !== null && latest.status === 'running' && nowMs - latest.startedMs < RUNNING_WINDOW_MS;
  const scanDisabled = runningFresh || scanning;
  const scanLabel = runningFresh ? 'Scan in progress…' : scanning ? 'Scanning…' : 'Scan again';

  const onScanAgain = async () => {
    if (scanDisabled) return;
    setScanning(true);
    setScanProgressExamined(0);
    setScanError(null);
    try {
      const { saved, refreshed, ran } = await drainSms();
      if (!ran) {
        if (Platform.OS === 'android' && KharchaEngine.isNativeAvailable()) {
          const readGranted = await PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.READ_SMS);
          setScanError(
            readGranted
              ? 'Scan did not run. Check SMS permission in Settings, then retry.'
              : 'SMS permission not granted. Allow SMS access, then scan again.',
          );
        } else {
          setScanError(
            Platform.OS === 'android'
              ? 'Scan did not run. Check SMS permission in Settings, then retry.'
              : 'SMS scan is not available on this device',
          );
        }
      } else if (saved > 0 && !refreshed) {
        setScanError(`Saved ${saved} on this device — reopen the app to see them.`);
      }
    } catch (e) {
      setScanError(e instanceof Error ? e.message : 'Scan failed. Try again.');
    } finally {
      setScanning(false);
    }
    await load();
  };

  // A running record is inserted with placeholder zero counters that are
  // only filled at scan end, so while running they are unavailable, not 0.
  const countersAvailable = latest !== null && latest.status !== 'running';
  const counts = latest
    ? [
        { label: 'Examined', value: countersAvailable ? latest.examined : '—' },
        { label: 'Parsed', value: '—' },
        { label: 'Saved', value: countersAvailable ? latest.saved : '—' },
        { label: 'Duplicates', value: '—' },
        { label: 'Failed', value: countersAvailable ? latest.failed : '—' },
      ]
    : [];

  const windowLine =
    latest && latest.windowStartMs != null && latest.windowEndMs != null
      ? `Scanned ${DATE_FMT.format(new Date(latest.windowStartMs))} … ${DATE_FMT.format(new Date(latest.windowEndMs))}`
      : 'Scanned recent messages';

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
          SMS check-up
        </Text>
      </View>

      {loading ? (
        <View style={styles.loadingBox} accessible accessibilityLabel="Loading scan records">
          <Text style={[Type.body, { color: theme.ink2 }]}>Loading scan records…</Text>
        </View>
      ) : (
        <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
          {error ? (
            <View
              accessible
              accessibilityLabel={`Couldn't load scan records. ${error}`}
              style={[styles.errorCard, { backgroundColor: theme.warnTint, borderColor: theme.warn }]}
            >
              <View style={styles.errorHeader}>
                <Warning size={18} color={theme.warn} weight="bold" />
                <Text style={[Type.rowTitle, { color: theme.ink }]}>Couldn&apos;t load scan records</Text>
              </View>
              <Text style={[Type.rowSub, { color: theme.ink2 }]}>{error}</Text>
              <PressableScale
                onPress={() => {
                  if (scanDisabled) return;
                  void load();
                }}
                disabled={scanDisabled}
                accessibilityRole="button"
                accessibilityLabel="Retry loading scan records"
                accessibilityState={{ disabled: scanDisabled }}
                hitSlop={8}
                style={[styles.retryBtn, { backgroundColor: scanDisabled ? theme.surface3 : theme.surface2, borderColor: theme.hairline }]}
              >
                <Text style={[Type.rowTitle, { color: scanDisabled ? theme.ink3 : theme.ink }]}>Retry</Text>
              </PressableScale>
            </View>
          ) : null}

          {!error && latest === null ? (
            <ExpressiveEmptyState
              theme={theme}
              icon={<ChatText size={36} color={theme.ink3} weight="duotone" />}
              title="No scan recorded yet"
              subtitle="Scan your SMS inbox to see the first result here."
            />
          ) : latest !== null ? (
            <View
              accessible
              accessibilityLabel={`Latest scan. ${statusLine(latest)}. ${countersAvailable ? latest.saved : '—'} saved.`}
              style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
            >
              <Text style={[Type.sectionTitle, { color: theme.ink2 }]}>LATEST SCAN</Text>
              <View style={styles.statusRow}>
                {latest.status === 'failed' || latest.status === 'running' ? (
                  <Warning size={18} color={statusColor(latest, theme)} weight="bold" />
                ) : (
                  <CheckCircle size={18} color={statusColor(latest, theme)} weight="fill" />
                )}
                <Text style={[Type.rowTitle, { color: statusColor(latest, theme) }]}>
                  {statusLine(latest)}
                </Text>
              </View>
              <Text style={[Type.rowSub, { color: theme.ink2 }]}>{windowLine}</Text>
              <View style={styles.countsGrid}>
                {counts.map((c) => (
                  <View key={c.label} style={styles.countCell}>
                    <Text style={[styles.countValue, { color: theme.ink }]}>{c.value}</Text>
                    <Text style={[Type.rowSub, { color: theme.ink2 }]}>{c.label}</Text>
                  </View>
                ))}
              </View>
              <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                per-scan counts from the capture engine
              </Text>
            </View>
          ) : null}

          <PressableScale
            onPress={() => void onScanAgain()}
            disabled={scanDisabled}
            accessibilityRole="button"
            accessibilityLabel={scanLabel}
            accessibilityState={{ disabled: scanDisabled }}
            hitSlop={8}
            style={[
              styles.scanBtn,
              { backgroundColor: scanDisabled ? theme.surface3 : theme.accent },
            ]}
          >
            <Text style={[styles.scanBtnText, { color: scanDisabled ? theme.ink3 : theme.accentInk }]}>{scanLabel}</Text>
          </PressableScale>
          {scanning ? (
            <PressableScale
              onPress={() => KharchaEngine.cancelSmsScan()}
              accessibilityRole="button"
              accessibilityLabel="Cancel SMS scan"
              hitSlop={8}
              style={[styles.scanBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline, borderWidth: 1 }]}
            >
              <Text style={[styles.scanBtnText, { color: theme.ink2 }]}>Cancel scan</Text>
            </PressableScale>
          ) : null}
          {scanning && scanProgressExamined > 0 ? (
            <Text style={[Type.meta, { color: theme.ink3 }]}>{`Checked ${scanProgressExamined} messages…`}</Text>
          ) : null}
          {scanError ? (
            <Text accessible accessibilityLabel={`Scan error. ${scanError}`} style={[Type.rowSub, { color: theme.spendOver }]}>
              {scanError}
            </Text>
          ) : null}

          {history.length > 0 ? (
            <>
              <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
                Recent scans
              </Text>
              <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                {history.map((record, idx) => (
                  <View
                    key={record.id}
                    accessible
                    accessibilityLabel={`${DATE_TIME_FMT.format(new Date(record.startedMs))}, ${statusWord(record)}, ${record.status !== 'running' ? `${record.saved} saved` : 'saved count unavailable'}`}
                    style={[styles.historyRow, idx > 0 ? styles.historyRowSpaced : null]}
                  >
                    <Text style={[Type.rowTitle, styles.flex, { color: theme.ink }]}>
                      {DATE_TIME_FMT.format(new Date(record.startedMs))}
                    </Text>
                    <Text style={[Type.rowSub, { color: statusColor(record, theme) }]}>
                      {statusWord(record)}
                    </Text>
                    <Text style={[Type.amount, { color: theme.ink2 }]}>
                      {record.status !== 'running' ? `${record.saved} saved` : '—'}
                    </Text>
                  </View>
                ))}
              </View>
            </>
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
            <HealthRow
              theme={theme}
              label="Battery"
              text={health === null ? 'Unavailable' : health.batteryExempt ? 'Unrestricted' : 'Restricted'}
              tone={health === null ? 'unknown' : health.batteryExempt ? 'ok' : 'warn'}
            />
            {/* UnusedAppRestrictionsConstants: 2 DISABLED = exempt; 1 FEATURE_NOT_AVAILABLE; 3/4/5 enabled (API 30 backport/30/31); anything else unknown. */}
            <HealthRow
              theme={theme}
              label="Hibernation"
              text={
                unusedRestrictionsStatus === 2
                  ? 'Exempt'
                  : unusedRestrictionsStatus === 1
                    ? 'Not applicable'
                    : unusedRestrictionsStatus === 3 || unusedRestrictionsStatus === 4 || unusedRestrictionsStatus === 5
                      ? 'Applicable'
                      : 'Unknown'
              }
              tone={
                unusedRestrictionsStatus === 2
                  ? 'ok'
                  : unusedRestrictionsStatus === 3 || unusedRestrictionsStatus === 4 || unusedRestrictionsStatus === 5
                    ? 'warn'
                    : 'unknown'
              }
            />
            {unusedRestrictionsStatus === 3 || unusedRestrictionsStatus === 4 || unusedRestrictionsStatus === 5 ? (
              <>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                  Android can hibernate unused apps and remove permissions. Turn that off for Kharcha in Settings so capture keeps working.
                </Text>
                <PressableScale
                  onPress={() => KharchaEngine.openUnusedAppRestrictionsSettings()}
                  accessibilityRole="button"
                  accessibilityLabel="Open unused app restrictions settings"
                  hitSlop={8}
                  style={[styles.actionBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
                >
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>Open unused app settings</Text>
                </PressableScale>
              </>
            ) : null}
            {health !== null && !health.batteryExempt ? (
              <>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                  Allow unrestricted battery use in Android Settings so capture is not delayed in the background.
                </Text>
                <PressableScale
                  onPress={() => KharchaEngine.openBatteryOptimizationSettings()}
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
        </ScrollView>
      )}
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
  statusRow: { flexDirection: 'row', alignItems: 'center', gap: Space[2] },
  countsGrid: { flexDirection: 'row', flexWrap: 'wrap', marginTop: Space[2] },
  countCell: { width: '33.333%', paddingVertical: Space[1] },
  countValue: { fontSize: 22, fontFamily: AlloFont.bold, letterSpacing: -0.4 },
  scanBtn: {
    borderRadius: Radius.pill,
    paddingVertical: Space[3],
    alignItems: 'center',
    justifyContent: 'center',
  },
  scanBtnText: { fontSize: 15, fontFamily: AlloFont.bold, letterSpacing: -0.2 },
  sectionTitle: { marginTop: Space[2], textTransform: 'uppercase' },
  historyRow: { flexDirection: 'row', alignItems: 'center', gap: Space[3] },
  historyRowSpaced: { marginTop: Space[3] },
  healthRow: { flexDirection: 'row', alignItems: 'center', gap: Space[2] },
  healthLabel: { width: 72 },
  actionBtn: {
    alignSelf: 'flex-start',
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[4],
    paddingVertical: Space[2],
  },
  flex: { flex: 1 },
});
