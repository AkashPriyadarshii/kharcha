import React, { useEffect, useState } from 'react';
import {
  Alert,
  AppState,
  Linking,
  PermissionsAndroid,
  Platform,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import * as Application from 'expo-application';
import * as Clipboard from 'expo-clipboard';
import * as Device from 'expo-device';
import * as Haptics from 'expo-haptics';
import {
  ArrowSquareOut,
  Bug,
  CaretRight,
  Copy,
  EnvelopeSimple,
  GithubLogo,
  Globe,
  Heart,
  Info,
} from 'phosphor-react-native';
import { KharchaEngine } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Radius, Space, type ThemeTokens } from '../theme/tokens';
import { formatDateDefault, type DateFormatPref } from '../utils/dateFormat';
import { formatDiagnostics } from '../utils/diagnostics';
import {
  buildIssueUrl,
  buildMailto,
  REPO_URL,
  SUPPORT_PROJECT_URL,
  WEBSITE_URL,
} from '../utils/supportLinks';
import { PressableScale } from './PressableScale';

interface Props {
  theme: ThemeTokens;
  listenerEnabled: boolean;
  listenerBound: boolean;
  transactionCount: number;
  lastBackupAtMs: number | null;
  hapticsEnabled: boolean;
  onOpenLicenses: () => void;
  onBackupNow: () => void;
}

function formatLastBackup(ms: number | null, dateFormat: DateFormatPref): string {
  if (!ms) return 'Never';
  const diff = Date.now() - ms;
  if (diff < 60_000) return 'Just now';
  const minutes = Math.floor(diff / 60_000);
  if (minutes < 60) return `${minutes}m ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}h ago`;
  const days = Math.floor(hours / 24);
  if (days === 1) return 'Yesterday';
  if (days < 30) return `${days} days ago`;
  return formatDateDefault(ms, dateFormat);
}

export function ProfileAboutSection({
  theme,
  listenerEnabled,
  listenerBound,
  transactionCount,
  lastBackupAtMs,
  hapticsEnabled,
  onOpenLicenses,
  onBackupNow,
}: Props) {
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const [smsAccess, setSmsAccess] = useState(false);
  const [smsReceiveAccess, setSmsReceiveAccess] = useState(false);

  useEffect(() => {
    let cancelled = false;
    const checkSmsAccess = () => {
      if (Platform.OS !== 'android') return;
      PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.READ_SMS)
        .then((granted) => {
          if (!cancelled) setSmsAccess(granted);
        })
        .catch(() => {});
      PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.RECEIVE_SMS)
        .then((granted) => {
          if (!cancelled) setSmsReceiveAccess(granted);
        })
        .catch(() => {});
    };
    checkSmsAccess();
    const sub = AppState.addEventListener('change', (nextState) => {
      if (nextState === 'active') checkSmsAccess();
    });
    return () => {
      cancelled = true;
      sub.remove();
    };
  }, []);

  const version = Application.nativeApplicationVersion ?? '1.0.1';
  const build = Application.nativeBuildVersion ?? '2';
  const versionLabel = `Kharcha ${version} (${build})`;

  // Built in press handlers only: getRecentUnrecognized() bridges full SMS
  // bodies, so it must not run during render just to read `.length`.
  const buildDiagnostics = () =>
    formatDiagnostics({
      version,
      build,
      os: Platform.OS === 'android' ? `Android ${Device.osVersion ?? Platform.Version}` : Platform.OS,
      arch: Device.supportedCpuArchitectures?.[0] ?? 'unknown',
      deviceModel: Device.modelName ?? null,
      listenerEnabled,
      listenerBound,
      smsAccess,
      smsRealtimeAccess: smsReceiveAccess,
      transactionCount,
      unrecognizedCount: KharchaEngine.getRecentUnrecognized().length,
    });

  const selectionHaptic = () => {
    if (hapticsEnabled) Haptics.selectionAsync();
  };

  const openExternal = async (buildUrl: () => string) => {
    selectionHaptic();
    try {
      await Linking.openURL(buildUrl());
    } catch {
      Alert.alert('Could not open link', 'No app on this device can open that link.');
    }
  };

  const copyDiagnostics = async () => {
    selectionHaptic();
    try {
      await Clipboard.setStringAsync(buildDiagnostics());
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
    } catch {
      Alert.alert('Copy Failed', 'Could not copy diagnostics to the clipboard.');
    }
  };

  return (
    <View>
      <Text accessibilityRole="header" style={[styles.groupLabel, { color: theme.ink3 }]}>
        ABOUT
      </Text>
      <View
        style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
      >
        <PressableScale
          onPress={copyDiagnostics}
          accessibilityRole="button"
          accessibilityLabel={`Copy diagnostics, version ${version} build ${build}`}
          accessibilityHint="Copies version, device and capture status to the clipboard"
          style={styles.row}
        >
          <View style={styles.rowLeft}>
            <Copy size={18} color={theme.ink2} weight="regular" />
            <Text style={[styles.rowTitle, { color: theme.ink }]}>Copy diagnostics</Text>
          </View>
          <Text style={[styles.valueText, { color: theme.ink3 }]}>
            v{version} ({build})
          </Text>
        </PressableScale>

        <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

        <View style={styles.row}>
          <Text style={[styles.rowTitle, { color: theme.ink }]}>Built by</Text>
          <Text style={[styles.valueText, { color: theme.ink3 }]}>Akash Priyadarshi</Text>
        </View>

        <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

        <PressableScale
          onPress={() => openExternal(() => buildIssueUrl(versionLabel, buildDiagnostics()))}
          accessibilityRole="button"
          accessibilityLabel="Report an issue on GitHub"
          accessibilityHint="Opens browser"
          style={styles.row}
        >
          <View style={styles.rowLeft}>
            <Bug size={18} color={theme.ink2} weight="regular" />
            <Text style={[styles.rowTitle, { color: theme.ink }]}>Report an issue</Text>
          </View>
          <ArrowSquareOut size={15} color={theme.ink3} weight="bold" />
        </PressableScale>

        <PressableScale
          onPress={() => openExternal(() => buildMailto(versionLabel, buildDiagnostics()))}
          accessibilityRole="button"
          accessibilityLabel="Email the developer"
          accessibilityHint="Opens your email app"
          style={styles.row}
        >
          <View style={styles.rowLeft}>
            <EnvelopeSimple size={18} color={theme.ink2} weight="regular" />
            <Text style={[styles.rowTitle, { color: theme.ink }]}>Email the developer</Text>
          </View>
          <ArrowSquareOut size={15} color={theme.ink3} weight="bold" />
        </PressableScale>

        <PressableScale
          onPress={() => openExternal(() => SUPPORT_PROJECT_URL)}
          accessibilityRole="button"
          accessibilityLabel="Support this project"
          accessibilityHint="Opens browser"
          style={styles.row}
        >
          <View style={styles.rowLeft}>
            <Heart size={18} color={theme.ink2} weight="regular" />
            <Text style={[styles.rowTitle, { color: theme.ink }]}>Support this project</Text>
          </View>
          <ArrowSquareOut size={15} color={theme.ink3} weight="bold" />
        </PressableScale>

        <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

        <PressableScale
          onPress={() => openExternal(() => WEBSITE_URL)}
          accessibilityRole="button"
          accessibilityLabel="Website"
          accessibilityHint="Opens browser"
          style={styles.row}
        >
          <View style={styles.rowLeft}>
            <Globe size={18} color={theme.ink2} weight="regular" />
            <Text style={[styles.rowTitle, { color: theme.ink }]}>Website</Text>
          </View>
          <ArrowSquareOut size={15} color={theme.ink3} weight="bold" />
        </PressableScale>

        <PressableScale
          onPress={() => openExternal(() => REPO_URL)}
          accessibilityRole="button"
          accessibilityLabel="Source code on GitHub"
          accessibilityHint="Opens browser"
          style={styles.row}
        >
          <View style={styles.rowLeft}>
            <GithubLogo size={18} color={theme.ink2} weight="regular" />
            <Text style={[styles.rowTitle, { color: theme.ink }]}>Source code</Text>
          </View>
          <ArrowSquareOut size={15} color={theme.ink3} weight="bold" />
        </PressableScale>

        <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

        <PressableScale
          onPress={() => {
            selectionHaptic();
            onOpenLicenses();
          }}
          accessibilityRole="button"
          accessibilityLabel="Open-source licenses"
          style={styles.row}
        >
          <View style={styles.rowLeft}>
            <Info size={18} color={theme.ink2} weight="regular" />
            <Text style={[styles.rowTitle, { color: theme.ink }]}>Open-source licenses</Text>
          </View>
          <CaretRight size={15} color={theme.ink3} weight="bold" />
        </PressableScale>

        <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

        <PressableScale
          onPress={() => {
            selectionHaptic();
            onBackupNow();
          }}
          accessibilityRole="button"
          accessibilityLabel="Last backup"
          accessibilityHint="Runs Backup JSON export"
          style={styles.row}
        >
          <Text style={[styles.rowTitle, { color: theme.ink }]}>Last backup</Text>
          <Text style={[styles.valueText, { color: theme.ink3 }]}>
            {formatLastBackup(lastBackupAtMs, dateFormat)}
          </Text>
        </PressableScale>
      </View>
      <Text style={[styles.caption, { color: theme.ink3 }]}>
        Made with care in India · © 2026 Akash Priyadarshi
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  groupLabel: {
    fontSize: 11,
    fontFamily: AlloFont.bold,
    letterSpacing: 0.8,
    marginTop: Space[4],
    marginBottom: Space[2],
    marginLeft: 4,
  },
  groupCard: {
    borderRadius: Radius.lg,
    borderWidth: 1,
    overflow: 'hidden',
  },
  row: {
    minHeight: 50,
    paddingHorizontal: Space[4],
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  rowLeft: {
    flex: 1,
    flexShrink: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
  },
  rowTitle: {
    fontSize: 15,
    fontFamily: AlloFont.medium,
  },
  valueText: {
    fontSize: 13,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
    flexShrink: 0,
  },
  divider: {
    height: 1,
    marginLeft: 46,
  },
  caption: {
    fontSize: 12,
    marginTop: 6,
    marginLeft: 4,
  },
});
