import React, { useEffect, useState } from 'react';
import { Modal, Pressable, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { ChartLine } from 'phosphor-react-native/src/icons/ChartLine';
import { ChatText } from 'phosphor-react-native/src/icons/ChatText';
import { PencilSimple } from 'phosphor-react-native/src/icons/PencilSimple';
import { Receipt } from 'phosphor-react-native/src/icons/Receipt';
import { Trophy } from 'phosphor-react-native/src/icons/Trophy';
import { Wallet } from 'phosphor-react-native/src/icons/Wallet';
import { X } from 'phosphor-react-native/src/icons/X';
import { KharchaEngine } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../theme/tokens';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
  /** Opens the edit-home sheet; the row renders only when wired by the caller. */
  onEditHome?: () => void;
}

// Mirrors the SMS check-up screen's runningFresh gate: a scan record in
// status 'running' started within the last 10 minutes blocks a new drain.
const RUNNING_WINDOW_MS = 10 * 60_000;

type RescanGate = 'checking' | 'running' | 'ready';

/**
 * Home "…" more-options sheet.
 *
 * Rows: "Read messages again" (drains the SMS inbox via the store's
 * drainSms action, gated while a recent scan is still running or while
 * the latest scan record is being fetched), "Edit home screen" (caller
 * callback opening EditHomeSheet; rendered only when wired), "Money
 * insights" (Insights tab), "Reviews" (the home review banner's target:
 * Ledger filtered to needs-review rows), "Achievements".
 */
export function HomeMoreSheet({ visible, onClose, onEditHome }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const drainSms = useKharchaStore((s) => s.drainSms);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  const [gate, setGate] = useState<RescanGate>('checking');
  const [scanning, setScanning] = useState(false);
  const [scanError, setScanError] = useState<string | null>(null);

  // Render adjustment: reset the gate on the rising edge of `visible`.
  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setGate('checking');
      setScanError(null);
    }
  }

  useEffect(() => {
    if (!visible) return;
    let cancelled = false;
    KharchaEngine.getLatestScanRecord()
      .then((latest) => {
        if (cancelled) return;
        const runningFresh =
          latest !== null &&
          latest.status === 'running' &&
          Date.now() - latest.startedMs < RUNNING_WINDOW_MS;
        setGate(runningFresh ? 'running' : 'ready');
      })
      .catch(() => {
        if (!cancelled) setGate('ready');
      });
    return () => {
      cancelled = true;
    };
  }, [visible]);

  const rescanDisabled = gate !== 'ready' || scanning;
  const rescanReason =
    gate === 'running'
      ? 'A scan is already running. Try again in a few minutes.'
      : scanning
        ? 'Reading messages…'
        : null;

  const close = () => {
    if (scanning) return;
    onClose();
  };

  const go = (action: () => void) => {
    if (hapticsEnabled) Haptics.selectionAsync().catch(() => {});
    onClose();
    action();
  };

  const onRescan = async () => {
    if (rescanDisabled) return;
    setScanning(true);
    setScanError(null);
    try {
      await drainSms();
      setScanning(false);
      onClose();
    } catch (e) {
      setScanning(false);
      setScanError(e instanceof Error ? e.message : 'Could not read messages. Try again.');
    }
  };

  const rows: {
    key: string;
    label: string;
    hint: string;
    icon: React.ReactNode;
    onPress: () => void;
  }[] = [
    {
      key: 'rescan',
      label: 'Read messages again',
      hint:
        gate === 'running'
          ? 'Read messages again, unavailable while a scan is running'
          : scanning
            ? 'Reading messages'
            : 'Read messages again',
      icon: <ChatText size={18} color={rescanDisabled ? theme.ink3 : theme.ink2} />,
      onPress: () => void onRescan(),
    },
    ...(onEditHome
      ? [
          {
            key: 'editHome',
            label: 'Edit home screen',
            hint: 'Edit home screen layout',
            icon: <PencilSimple size={18} color={theme.ink2} />,
            onPress: () => go(onEditHome),
          },
        ]
      : []),
    {
      key: 'insights',
      label: 'Money insights',
      hint: 'Open money insights',
      icon: <ChartLine size={18} color={theme.ink2} />,
      onPress: () => go(() => router.push('/(tabs)/insights')),
    },
    {
      key: 'reviews',
      label: 'Needs review',
      hint: 'Open transactions needing review',
      icon: <Receipt size={18} color={theme.ink2} />,
      onPress: () =>
        go(() => router.push({ pathname: '/(tabs)/ledger', params: { filter: 'review' } })),
    },
    {
      key: 'plan',
      label: 'Plan',
      hint: 'Open bills, budgets, goals and challenges',
      icon: <Wallet size={18} color={theme.ink2} />,
      onPress: () => go(() => router.push('/plan')),
    },
    {
      key: 'achievements',
      label: 'Achievements',
      hint: 'Open achievements',
      icon: <Trophy size={18} color={theme.ink2} />,
      onPress: () => go(() => router.push('/achievements')),
    },
  ];

  return (
    <Modal visible={visible} transparent animationType="fade" statusBarTranslucent onRequestClose={close}>
      <View style={styles.backdropWrap}>
        <Pressable
          style={[StyleSheet.absoluteFill, { backgroundColor: theme.backdrop }]}
          onPress={close}
          accessibilityRole="button"
          accessibilityLabel="Dismiss more options"
        />
        <View
          accessibilityViewIsModal
          style={[
            styles.sheet,
            {
              backgroundColor: theme.surface2,
              borderColor: theme.hairlineStrong,
              borderTopColor: theme.specularTop,
              paddingBottom: Math.max(insets.bottom, 16) + Space[4],
            },
          ]}
        >
          <View style={[styles.grabber, { backgroundColor: theme.hairlineStrong }]} />
          <View style={styles.header}>
            <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink }]}>
              More
            </Text>
            <PressableScale
              onPress={close}
              disabled={scanning}
              hitSlop={6}
              accessibilityRole="button"
              accessibilityLabel="Close more options"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>
          {rows.map((row) => {
            const isRescan = row.key === 'rescan';
            return (
              <View key={row.key}>
                <PressableScale
                  onPress={row.onPress}
                  disabled={isRescan ? rescanDisabled : false}
                  accessibilityRole="button"
                  accessibilityLabel={row.hint}
                  accessibilityState={isRescan ? { disabled: rescanDisabled, busy: scanning } : undefined}
                  hitSlop={0}
                  style={styles.row}
                >
                  <View style={[styles.tile, { backgroundColor: theme.surface3 }]}>{row.icon}</View>
                  <Text
                    style={[
                      Type.rowTitle,
                      styles.flex,
                      { color: isRescan && rescanDisabled ? theme.ink3 : theme.ink },
                    ]}
                  >
                    {row.label}
                  </Text>
                </PressableScale>
                {isRescan && rescanReason ? (
                  <Text style={[Type.rowSub, styles.reason, { color: theme.ink3 }]}>{rescanReason}</Text>
                ) : null}
                {isRescan && scanError ? (
                  <Text
                    accessibilityLiveRegion="polite"
                    style={[Type.rowSub, styles.reason, { color: theme.spendOver }]}
                  >
                    {scanError}
                  </Text>
                ) : null}
              </View>
            );
          })}
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdropWrap: { flex: 1, justifyContent: 'flex-end' },
  sheet: {
    borderTopLeftRadius: Radius.xl,
    borderTopRightRadius: Radius.xl,
    borderTopWidth: 1,
    borderLeftWidth: 1,
    borderRightWidth: 1,
    paddingHorizontal: Space[5],
    paddingTop: 10,
  },
  grabber: {
    alignSelf: 'center',
    width: 36,
    height: 4,
    borderRadius: 2,
    marginBottom: 14,
  },
  header: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 8,
  },
  closeBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  row: {
    minHeight: 48,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingVertical: 6,
  },
  tile: {
    width: 36,
    height: 36,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  flex: { flex: 1 },
  reason: { marginLeft: 48, marginBottom: 6 },
});
