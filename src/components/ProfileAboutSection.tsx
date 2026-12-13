import React, { useEffect, useRef, useState } from 'react';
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
import { Bug } from 'phosphor-react-native/src/icons/Bug';
import { Copy } from 'phosphor-react-native/src/icons/Copy';
import { EnvelopeSimple } from 'phosphor-react-native/src/icons/EnvelopeSimple';
import { GithubLogo } from 'phosphor-react-native/src/icons/GithubLogo';
import { Globe } from 'phosphor-react-native/src/icons/Globe';
import { Heart } from 'phosphor-react-native/src/icons/Heart';
import { Info } from 'phosphor-react-native/src/icons/Info';
import { KharchaEngine } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { Type, type ThemeTokens } from '../theme/tokens';
import { formatDateDefault, type DateFormatPref } from '../utils/dateFormat';
import { formatDiagnostics } from '../utils/diagnostics';
import {
  buildIssueUrl,
  buildMailto,
  REPO_URL,
  SUPPORT_PROJECT_URL,
  WEBSITE_URL,
} from '../utils/supportLinks';
import { SettingsRow } from './SettingsRow';
import { SettingsSection } from './SettingsSection';

interface Props {
  theme: ThemeTokens;
  listenerEnabled: boolean;
  listenerBound: boolean;
  transactionCount: number;
  lastBackupAtMs: number | null;
  hapticsEnabled: boolean;
  onOpenLicenses: () => void;
}

export function formatLastBackup(ms: number | null, dateFormat: DateFormatPref): string {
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
}: Props) {
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const [smsAccess, setSmsAccess] = useState(false);
  const [smsReceiveAccess, setSmsReceiveAccess] = useState(false);
  const [copied, setCopied] = useState(false);
  const copiedTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    return () => {
      if (copiedTimerRef.current) clearTimeout(copiedTimerRef.current);
    };
  }, []);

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

  const version = Application.nativeApplicationVersion ?? '1.0.5';
  const build = Application.nativeBuildVersion ?? '4';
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

  const openExternal = async (buildUrl: () => string) => {
    try {
      await Linking.openURL(buildUrl());
    } catch {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      Alert.alert('Could not open link', 'No app on this device can open that link.');
    }
  };

  const copyDiagnostics = async () => {
    try {
      await Clipboard.setStringAsync(buildDiagnostics());
      setCopied(true);
      if (copiedTimerRef.current) clearTimeout(copiedTimerRef.current);
      copiedTimerRef.current = setTimeout(() => setCopied(false), 3000);
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
    } catch {
      if (copiedTimerRef.current) clearTimeout(copiedTimerRef.current);
      setCopied(false);
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      Alert.alert('Copy Failed', 'Could not copy diagnostics to the clipboard — tap the row again to retry.');
    }
  };

  return (
    <View>
      <SettingsSection title="ABOUT">
        <SettingsRow
          icon={<Copy size={18} color={theme.ink2} weight="regular" />}
          title="Copy diagnostics"
          value={`v${version} (${build})`}
          onPress={copyDiagnostics}
          accessibilityLabel={`Copy diagnostics, version ${version} build ${build}`}
          accessibilityHint="Copies version, device and capture status to the clipboard"
        />
        {copied ? (
          <Text
            accessibilityLiveRegion="polite"
            style={[Type.caption, styles.copiedStatus, { color: theme.accent }]}
          >
            Copied
          </Text>
        ) : null}

        <SettingsRow
          title="Built by"
          value="Akash Priyadarshi"
          accessibilityLabel="Built by, Akash Priyadarshi"
        />

        <SettingsRow
          icon={<Bug size={18} color={theme.ink2} weight="regular" />}
          title="Report an issue"
          chevron
          onPress={() => openExternal(() => buildIssueUrl(versionLabel, buildDiagnostics()))}
          accessibilityLabel="Report an issue on GitHub"
          accessibilityHint="Opens browser"
        />

        <SettingsRow
          icon={<EnvelopeSimple size={18} color={theme.ink2} weight="regular" />}
          title="Email the developer"
          chevron
          onPress={() => openExternal(() => buildMailto(versionLabel, buildDiagnostics()))}
          accessibilityLabel="Email the developer"
          accessibilityHint="Opens your email app"
        />

        <SettingsRow
          icon={<Heart size={18} color={theme.ink2} weight="regular" />}
          title="Support this project"
          chevron
          onPress={() => openExternal(() => SUPPORT_PROJECT_URL)}
          accessibilityLabel="Support this project"
          accessibilityHint="Opens browser"
        />

        <SettingsRow
          icon={<Globe size={18} color={theme.ink2} weight="regular" />}
          title="Website"
          chevron
          onPress={() => openExternal(() => WEBSITE_URL)}
          accessibilityLabel="Website"
          accessibilityHint="Opens browser"
        />

        <SettingsRow
          icon={<GithubLogo size={18} color={theme.ink2} weight="regular" />}
          title="Source code"
          chevron
          onPress={() => openExternal(() => REPO_URL)}
          accessibilityLabel="Source code on GitHub"
          accessibilityHint="Opens browser"
        />

        <SettingsRow
          icon={<Info size={18} color={theme.ink2} weight="regular" />}
          title="Open-source licenses"
          chevron
          onPress={() => {
            onOpenLicenses();
          }}
          accessibilityLabel="Open-source licenses"
        />

        <SettingsRow
          title="Last backup"
          value={formatLastBackup(lastBackupAtMs, dateFormat)}
          accessibilityLabel={`Last backup, ${formatLastBackup(lastBackupAtMs, dateFormat)}`}
        />
      </SettingsSection>
      <Text style={[Type.caption, styles.caption, { color: theme.ink3 }]}>
        Made with care in India · © 2026 Akash Priyadarshi
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  caption: {
    marginTop: 6,
    marginLeft: 4,
  },
  copiedStatus: {
    marginLeft: 16,
    marginTop: 4,
    marginBottom: 4,
  },
});
