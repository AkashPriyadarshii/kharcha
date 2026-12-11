import React, { useCallback, useEffect, useState } from 'react';
import {
  Alert,
  AppState,
  BackHandler,
  KeyboardAvoidingView,
  Modal,
  PermissionsAndroid,
  Platform,
  Pressable,
  ScrollView,
  Share,
  StyleSheet,
  Switch,
  Text,
  TextInput,
  View,
} from 'react-native';
import { router } from 'expo-router';
import * as Clipboard from 'expo-clipboard';
import * as Haptics from 'expo-haptics';
import {
  ArrowCounterClockwise,
  Bell,
  CaretRight,
  ChatText,
  DownloadSimple,
  Export,
  Eye,
  EyeSlash,
  FunnelSimple,
  Heartbeat,
  Info,
  Lock,
  MagnifyingGlass,
  Receipt,
  ShieldCheck,
  Trash,
  Vibrate,
  Wallet,
} from 'phosphor-react-native';
import { KharchaEngine } from '../../modules/kharcha-engine';
import { UnrecognizedSmsModal } from './UnrecognizedSmsModal';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import {
  canUseBiometrics,
  disableBiometricLock,
  enableBiometricLock,
} from '../utils/biometric';
import { summarizeBackupJson } from '../utils/backupPreview';
import { OSS_NOTICES } from '../generated/notices';
import { ExportDialog } from './ExportDialog';
import { EncryptedBackupSheet } from './EncryptedBackupSheet';
import { formatCsvErrorReport, parseTransactionsCsv, type CsvParseError } from '../utils/csvImport';
import {
  applyRowFixAndReparse,
  csvFileNameLabel,
  pickCsvText,
  splitCsvPhysicalLines,
} from '../utils/csvFileImport';
import { formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';
import { ProfileAboutSection } from './ProfileAboutSection';

interface Props {
  onOpenBudget: () => void;
  /** Called after a successful wipe (profile screen navigates back). */
  onClose?: () => void;
  /** Reports section layout offsets to the host screen's single ScrollView. */
  onRegisterSectionOffset?: (id: string, y: number) => void;
  /** Richer Appearance picker, rendered inside Preferences (see app/profile.tsx). */
  renderAppearance?: React.ReactNode;
  /** Rendered between Preferences and Data (Alerts + Formats on the merged screen). */
  renderAfterPreferences?: React.ReactNode;
  /** Rendered right after the Biometric App Lock row (App lock timeout). */
  renderAfterBiometric?: React.ReactNode;
  /** Rendered between Data and About (Progress on the merged screen). */
  renderAfterData?: React.ReactNode;
  /** Row anchor highlighted after a search tap lands (host-owned state). */
  highlightedRowId?: string;
  /** Hides the browse rows (display:none) while searching; component stays mounted so transient state (typed CSV/restore text) survives. Modals render outside the hidden wrapper. */
  browseHidden?: boolean;
  /** Scroll-content ancestor that row/section anchors are measured against for absolute offsets. */
  scrollContentRef?: React.RefObject<React.ElementRef<typeof View> | null>;
  /** Registers a row node for best-effort accessibility focus after a search landing. */
  onRegisterRowRef?: (rowId: string, node: unknown) => void;
  /** Bumped by the host (identity Back up pill) to open the export sheet. */
  openExportSheetNonce?: number;
  /** Reports listener status up to the host (identity status line). */
  onListenerStatusChange?: (active: boolean, bound: boolean) => void;
}

export function ProfileSettingsSections({
  onOpenBudget,
  onClose,
  onRegisterSectionOffset,
  renderAppearance,
  renderAfterPreferences,
  renderAfterBiometric,
  renderAfterData,
  highlightedRowId,
  browseHidden,
  scrollContentRef,
  onRegisterRowRef,
  openExportSheetNonce,
  onListenerStatusChange,
}: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const biometricEnabled = useKharchaStore((s) => s.biometricEnabled);
  const monthlyLimitPaise = useKharchaStore((s) => s.monthlyLimitPaise);
  const transactions = useKharchaStore((s) => s.transactions);
  const toggleStealth = useKharchaStore((s) => s.toggleStealth);
  const toggleHaptics = useKharchaStore((s) => s.toggleHaptics);
  const setBiometricEnabled = useKharchaStore((s) => s.setBiometricEnabled);
  const drainSms = useKharchaStore((s) => s.drainSms);
  const exportJsonBackup = useKharchaStore((s) => s.exportJsonBackup);
  const markBackupExported = useKharchaStore((s) => s.markBackupExported);
  const lastBackupAtMs = useKharchaStore((s) => s.lastBackupAtMs);
  const restoreFromJson = useKharchaStore((s) => s.restoreFromJson);
  const addManual = useKharchaStore((s) => s.addManual);
  const addManualBatch = useKharchaStore((s) => s.addManualBatch);
  const wipeAllData = useKharchaStore((s) => s.wipeAllData);

  const theme = Palette[themeMode];
  const switchThumbColor = themeMode === 'dark' ? theme.ink : theme.surface1;
  const registerSectionOffset = useCallback(
    (id: string, y: number) => {
      onRegisterSectionOffset?.(id, y);
    },
    [onRegisterSectionOffset],
  );

  // Absolute offset of a node within the host ScrollView content: layout.y
  // alone is relative to the nearest wrapper, so rows nested in cards are
  // measured against the content ancestor the host passes down. Falls back
  // to the relative layout.y when measurement is unavailable.
  const measureContentY = (
    node: unknown,
    fallbackY: number,
    cb: (y: number) => void,
  ) => {
    const ancestor = scrollContentRef?.current ?? null;
    const target = node as {
      measureLayout?: (
        relativeTo: unknown,
        onSuccess: (x: number, y: number) => void,
        onFail: () => void,
      ) => void;
    } | null;
    if (target && typeof target.measureLayout === 'function' && ancestor) {
      target.measureLayout(ancestor, (_x, y) => cb(y), () => cb(fallbackY));
    } else {
      cb(fallbackY);
    }
  };

  const [listenerActive, setListenerActive] = useState(false);
  const [listenerBound, setListenerBound] = useState(false);
  const [scanning, setScanning] = useState(false);
  const [scanResult, setScanResult] = useState<string | null>(null);
  const [showRestore, setShowRestore] = useState(false);
  const [restoreText, setRestoreText] = useState('');
  const [restoreStatus, setRestoreStatus] = useState<string | null>(null);
  const [restoreError, setRestoreError] = useState<string | null>(null);
  const [restoring, setRestoring] = useState(false);
  const [biometricBusy, setBiometricBusy] = useState(false);
  const [showCsvImport, setShowCsvImport] = useState(false);
  const [csvText, setCsvText] = useState('');
  const [csvRejectedRows, setCsvRejectedRows] = useState<CsvParseError[]>([]);
  const [csvRejectedSource, setCsvRejectedSource] = useState('');
  const [csvStatus, setCsvStatus] = useState<string | null>(null);
  const [csvError, setCsvError] = useState<string | null>(null);
  const [csvBusy, setCsvBusy] = useState(false);
  const [csvCopyFeedback, setCsvCopyFeedback] = useState<string | null>(null);
  const [csvPickedFileName, setCsvPickedFileName] = useState<string | null>(null);
  const [csvFixLine, setCsvFixLine] = useState<number | null>(null);
  const [csvFixDraft, setCsvFixDraft] = useState('');
  const [showExport, setShowExport] = useState(false);
  const [encryptedMode, setEncryptedMode] = useState<'export' | 'import' | null>(null);
  const [showExportSheet, setShowExportSheet] = useState(false);
  const [showRestoreSheet, setShowRestoreSheet] = useState(false);
  const [showAboutSheet, setShowAboutSheet] = useState(false);

  // Host identity "Back up" pill bumps a nonce to open the export sheet.
  // Render-adjust pattern (React docs): reacting to a prop change during
  // render avoids an effect-driven cascading render.
  const [handledExportNonce, setHandledExportNonce] = useState(0);
  if (openExportSheetNonce !== handledExportNonce) {
    setHandledExportNonce(openExportSheetNonce ?? 0);
    if (openExportSheetNonce) setShowExportSheet(true);
  }

  // Host identity status line reads listener state from here.
  useEffect(() => {
    onListenerStatusChange?.(listenerActive, listenerBound);
  }, [listenerActive, listenerBound, onListenerStatusChange]);

  const csvPreview = React.useMemo(
    () => (showCsvImport && csvText.trim().length > 0 ? parseTransactionsCsv(csvText) : { rows: [], errors: [] }),
    [showCsvImport, csvText]
  );

  const handleImportCsv = async () => {
    if (csvBusy || csvPreview.rows.length === 0) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    const source = csvText;
    const rejectedRows = [...csvPreview.errors];
    setCsvBusy(true);
    setCsvStatus(null);
    setCsvError(null);
    setCsvCopyFeedback(null);
    try {
      if (typeof addManualBatch === 'function') {
        await addManualBatch(
          csvPreview.rows.map((row) => ({
            amountPaise: row.amountPaise,
            merchant: row.merchant,
            category: row.category,
            note: row.note,
            isIncome: row.isIncome,
            timestampMs: row.timestampMs,
            paymentMethod: row.paymentMethod,
            upiRef: row.upiRef,
            sender: 'CSV_IMPORT',
          }))
        );
      } else {
        await Promise.all(
          csvPreview.rows.map((row) =>
            addManual(row.amountPaise, row.merchant, row.category, row.note, {
              isIncome: row.isIncome,
            })
          )
        );
      }
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      const skipped = rejectedRows.length;
      setCsvStatus(
        skipped > 0
          ? `Imported ${csvPreview.rows.length} transactions; ${skipped} rejected row${skipped === 1 ? '' : 's'} can be corrected.`
          : `Imported ${csvPreview.rows.length} transactions.`
      );
      setCsvRejectedRows(rejectedRows);
      setCsvRejectedSource(skipped > 0 ? source : '');
      setCsvText('');
      setCsvPickedFileName(null);
      setCsvFixLine(null);
      setCsvFixDraft('');
    } catch (err) {
      setCsvError(err instanceof Error ? err.message : 'Failed to import CSV.');
    } finally {
      setCsvBusy(false);
    }
  };
  const [confirmWipe, setConfirmWipe] = useState(false);
  const [wipeInput, setWipeInput] = useState('');
  const [wiping, setWiping] = useState(false);
  const [confirmRestore, setConfirmRestore] = useState(false);
  const [confirmRestoreError, setConfirmRestoreError] = useState<string | null>(null);
  const [showLicenses, setShowLicenses] = useState(false);
  const [confirmSmsDisclosure, setConfirmSmsDisclosure] = useState(false);
  const [showPrivacyPolicy, setShowPrivacyPolicy] = useState(false);
  const [showUnrecognizedSms, setShowUnrecognizedSms] = useState(false);

  useEffect(() => {
    const boundTimers: ReturnType<typeof setTimeout>[] = [];
    const refreshBoundAndRetry = (enabled: boolean) => {
      setListenerActive(enabled);
      setListenerBound(KharchaEngine.isNotificationListenerBound());
      if (enabled && !KharchaEngine.isNotificationListenerBound()) {
        KharchaEngine.rebindNotificationListener();
        // Binding completes asynchronously; re-read after the native retry window.
        // Keep observing until bound: the native toggle fallback fires at
        // ~1500ms and the bind can land after any finite retry reads.
        boundTimers.forEach(clearTimeout);
        boundTimers.length = 0;
        const pollBound = () => {
          const boundNow = KharchaEngine.isNotificationListenerBound();
          setListenerBound(boundNow);
          if (!boundNow) {
            boundTimers.push(setTimeout(pollBound, 2500));
          }
        };
        boundTimers.push(setTimeout(pollBound, 600));
      }
    };
    const enabledOnOpen = KharchaEngine.isNotificationListenerEnabled();
    refreshBoundAndRetry(enabledOnOpen);
    const sub = AppState.addEventListener('change', (nextState) => {
      if (nextState === 'active') {
        const enabledNow = KharchaEngine.isNotificationListenerEnabled();
        setListenerActive(enabledNow);
        refreshBoundAndRetry(enabledNow);
      }
    });

    return () => {
      sub.remove();
      boundTimers.forEach(clearTimeout);
    };
  }, []);

  const runSmsScan = async () => {
    if (scanning) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    setScanning(true);
    setScanResult(null);
    try {
      const count = await drainSms();
      if (count === 0 && Platform.OS === 'android') {
        // Report the two grants separately: inbox read can be on while
        // realtime capture is off (and vice versa).
        const readGranted = await PermissionsAndroid.check(
          PermissionsAndroid.PERMISSIONS.READ_SMS
        );
        const receiveGranted = await PermissionsAndroid.check(
          PermissionsAndroid.PERMISSIONS.RECEIVE_SMS
        );
        if (!readGranted) {
          if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
          setScanResult(
            receiveGranted ? 'Inbox access off · realtime on' : 'Permission denied'
          );
          return;
        }
        if (!receiveGranted) {
          setScanResult('Up to date · realtime SMS off');
          return;
        }
      }
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      setScanResult(count > 0 ? `Imported ${count} new` : 'Up to date');
    } catch (err) {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      Alert.alert('SMS Scan Failed', err instanceof Error ? err.message : 'Could not scan SMS inbox.');
    } finally {
      setScanning(false);
    }
  };

  const handleScanSms = async () => {
    if (scanning) return;
    if (Platform.OS === 'android') {
      // Gate on BOTH permissions: the scan also requests RECEIVE_SMS for
      // ongoing realtime capture, which needs its own disclosure (below)
      // even for users who previously granted inbox read access.
      const readGranted = await PermissionsAndroid.check(PermissionsAndroid.PERMISSIONS.READ_SMS);
      const receiveGranted = await PermissionsAndroid.check(
        PermissionsAndroid.PERMISSIONS.RECEIVE_SMS
      );
      if (!readGranted || !receiveGranted) {
        if (hapticsEnabled) Haptics.selectionAsync();
        setConfirmSmsDisclosure(true);
        return;
      }
    }
    await runSmsScan();
  };

  // The Export CSV entry now opens the export dialog (CSV/JSON + date range,
  // written to a file and shared) instead of sharing raw CSV text. Exporting
  // intentionally does not advance "Last backup": an export cannot be restored
  // via Restore JSON, so only the JSON backup handler records that time.
  const handleExportCsv = () => {
    if (hapticsEnabled) Haptics.selectionAsync();
    setShowExport(true);
  };

  const handleBackupJson = async () => {
    if (hapticsEnabled) Haptics.selectionAsync();
    try {
      const json = exportJsonBackup();
      const jsonResult = await Share.share({
        message: json,
        title: 'kharcha-backup.json',
      });
      // See CSV handler: sharedAction is "chooser launched" on Android.
      if (jsonResult.action === Share.sharedAction) {
        markBackupExported();
      }
    } catch (err) {
      Alert.alert('Backup Failed', err instanceof Error ? err.message : 'Could not export JSON backup.');
    }
  };

  const handleOpenRestore = () => {
    if (restoring || restoreText.trim().length === 0) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    const preview = summarizeBackupJson(restoreText);
    if ('error' in preview) {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      setRestoreError(preview.error);
      return;
    }
    setRestoreError(null);
    setConfirmRestoreError(null);
    setConfirmRestore(true);
  };

  const handleCancelRestore = useCallback(() => {
    if (restoring) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    setConfirmRestore(false);
    setConfirmRestoreError(null);
  }, [hapticsEnabled, restoring]);

  const handleConfirmRestore = async () => {
    if (restoring || restoreText.trim().length === 0) return;
    setRestoring(true);
    setRestoreStatus(null);
    setRestoreError(null);
    setConfirmRestoreError(null);
    try {
      const count = await restoreFromJson(restoreText);
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      setRestoreStatus(`Restored ${count} transactions`);
      setRestoreText('');
      setConfirmRestore(false);
    } catch (err) {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      setConfirmRestoreError(err instanceof Error ? err.message : 'Invalid JSON');
    } finally {
      setRestoring(false);
    }
  };

  const handleOpenWipeDialog = () => {
    if (hapticsEnabled) Haptics.selectionAsync();
    setWipeInput('');
    setConfirmWipe(true);
  };

  const handleCancelWipe = useCallback(() => {
    if (wiping) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    setConfirmWipe(false);
    setWipeInput('');
  }, [hapticsEnabled, wiping]);

  const handleConfirmWipe = async () => {
    if (wipeInput !== 'DELETE' || wiping) return;
    setWiping(true);
    try {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Warning);
      await wipeAllData();
      setConfirmWipe(false);
      setWipeInput('');
      onClose?.();
    } catch (err) {
      Alert.alert('Wipe Failed', err instanceof Error ? err.message : 'Could not wipe local data.');
    } finally {
      setWiping(false);
    }
  };

  // Hardware Back dismisses only the top inner dialog, and never while a
  // destructive commit is in flight; with no dialog open it falls through
  // to the host screen's own back handling.
  const handleDismissTopDialog = useCallback((): boolean => {
    if (restoring || wiping || csvBusy || biometricBusy) return true;
    if (confirmRestore) {
      handleCancelRestore();
      return true;
    }
    if (confirmWipe) {
      handleCancelWipe();
      return true;
    }
    if (showLicenses) {
      setShowLicenses(false);
      return true;
    }
    if (showPrivacyPolicy) {
      setShowPrivacyPolicy(false);
      return true;
    }
    if (confirmSmsDisclosure) {
      setConfirmSmsDisclosure(false);
      return true;
    }
    if (showExportSheet) {
      setShowExportSheet(false);
      return true;
    }
    if (showRestoreSheet) {
      setShowRestoreSheet(false);
      return true;
    }
    if (showAboutSheet) {
      setShowAboutSheet(false);
      return true;
    }
    return false;
  }, [
    biometricBusy,
    confirmRestore,
    confirmSmsDisclosure,
    confirmWipe,
    csvBusy,
    handleCancelRestore,
    handleCancelWipe,
    restoring,
    showLicenses,
    showPrivacyPolicy,
    showAboutSheet,
    showExportSheet,
    showRestoreSheet,
    wiping,
  ]);

  useEffect(() => {
    const subscription = BackHandler.addEventListener('hardwareBackPress', handleDismissTopDialog);
    return () => subscription.remove();
  }, [handleDismissTopDialog]);

  const handleToggleBiometric = async (next: boolean) => {
    if (biometricBusy) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    setBiometricBusy(true);
    try {
      if (next) {
        const available = await canUseBiometrics();
        if (!available) {
          Alert.alert(
            'Biometrics Unavailable',
            'Biometric hardware is unavailable or no biometrics are enrolled on this device.'
          );
          return;
        }
        const res = await enableBiometricLock();
        if (res.ok) {
          setBiometricEnabled(true);
        }
      } else {
        await disableBiometricLock();
        setBiometricEnabled(false);
      }
    } finally {
      setBiometricBusy(false);
    }
  };

  const restorePreview = confirmRestore ? summarizeBackupJson(restoreText) : null;
  const restoreBackupCount =
    restorePreview && 'count' in restorePreview ? restorePreview.count : null;

  const csvRejectedPreviewRows = csvText.trim().length > 0 ? csvPreview.errors : csvRejectedRows;
  const csvRejectedSourceSnapshot = csvRejectedSource || csvText;

  const handlePickCsvFile = async () => {
    if (csvBusy) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    try {
      const picked = await pickCsvText();
      if (!picked) return;
      const { text, name } = picked;
      setCsvText(text);
      setCsvRejectedRows([]);
      setCsvRejectedSource(text);
      setCsvStatus(null);
      setCsvError(null);
      setCsvCopyFeedback(null);
      setCsvPickedFileName(name);
      setCsvFixLine(null);
      setCsvFixDraft('');
    } catch (err) {
      setCsvError(err instanceof Error ? err.message : 'Could not read that file.');
    }
  };

  const openCsvRowFix = (line: number) => {
    if (csvBusy) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    setCsvFixLine(line);
    setCsvFixDraft(splitCsvPhysicalLines(csvRejectedSourceSnapshot)[line - 1] ?? '');
  };

  const handleSaveCsvRowFix = () => {
    if (csvBusy || csvFixLine === null) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    const { fixed, result } = applyRowFixAndReparse(csvRejectedSourceSnapshot, csvFixLine, csvFixDraft);
    const isPreImport = csvText.trim().length > 0;
    setCsvRejectedSource(fixed);
    setCsvRejectedRows(result.errors);
    setCsvError(null);
    setCsvCopyFeedback(null);
    if (isPreImport) {
      // csvText still holds the source — the preview memo re-parses it.
      setCsvText(fixed);
    } else {
      // Post-import snapshot (csvText cleared): refresh the rejected list
      // and status from the fresh parse only. Fixed rows are NOT imported
      // here — importing stays the existing Import button flow on csvText.
      setCsvStatus(
        result.errors.length > 0
          ? `Row fixed. ${result.errors.length} rejected row${result.errors.length === 1 ? '' : 's'} remain — not imported automatically.`
          : 'All rejected rows now parse — not imported automatically.'
      );
    }
    setCsvFixLine(null);
    setCsvFixDraft('');
  };

  return (
    <>
      <View style={browseHidden ? styles.browseHidden : undefined}>
              <Text
                accessibilityRole="header"
                onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('capture', y))}
                style={[styles.groupLabel, { color: theme.ink3 }]}
              >
                ON-DEVICE CAPTURE
              </Text>
              <View style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                <PressableScale
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('notification-listener', y))}
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    KharchaEngine.openNotificationListenerSettings();
                  }}
                  accessibilityRole="button"
                  accessibilityLabel={`Notification Listener, ${
                    listenerActive ? (listenerBound ? 'Active' : 'Reconnecting') : 'Off'
                  }`}
                  style={[styles.row, highlightedRowId === 'notification-listener' ? { backgroundColor: theme.accentTint } : undefined]}
                >
                  <View style={styles.rowLeft}>
                    <Bell size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Notification Listener</Text>
                  </View>
                  <View style={styles.rowRight}>
                    <Text
                      style={[
                        styles.statusText,
                        {
                          color:
                            listenerActive && listenerBound
                              ? theme.accent
                              : theme.ink3,
                        },
                      ]}
                    >
                      {!listenerActive ? 'Off' : listenerBound ? 'Active' : 'Reconnecting…'}
                    </Text>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>

                <Text style={[styles.troubleText, { color: theme.ink3 }]}>
                  Toggle greyed out? On Android 13+ with a sideloaded install: try enabling once,
                  then App info → ⋮ → Allow restricted settings, then come back here.
                </Text>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('scan-30d-sms', y))}
                  onPress={handleScanSms}
                  disabled={scanning}
                  accessibilityRole="button"
                  accessibilityLabel="Scan 30d SMS"
                  accessibilityState={{ disabled: scanning, busy: scanning }}
                  style={[styles.row, highlightedRowId === 'scan-30d-sms' ? { backgroundColor: theme.accentTint } : undefined]}
                >
                  <View style={styles.rowLeft}>
                    <MagnifyingGlass size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>
                      {scanning ? 'Scanning SMS…' : 'Scan 30d SMS'}
                    </Text>
                  </View>
                  <View style={styles.rowRight}>
                    {scanResult ? (
                      <Text
                        accessibilityLiveRegion="polite"
                        style={[styles.statusText, { color: theme.accent }]}
                      >
                        {scanResult}
                      </Text>
                    ) : null}
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setShowUnrecognizedSms(true);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Unrecognized messages"
                  style={styles.row}
                >
                  <View style={styles.rowLeft}>
                    <ChatText size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Unrecognized messages</Text>
                  </View>
                  <View style={styles.rowRight}>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    router.push('/review-inbox' as Parameters<typeof router.push>[0]);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Review inbox, balance checks, unsure entries and unrecognized messages"
                  style={styles.row}
                >
                  <View style={styles.rowLeft}>
                    <Receipt size={18} color={theme.ink2} weight="regular" />
                    <View style={{ flex: 1 }}>
                      <Text style={[styles.rowTitle, { color: theme.ink }]}>Review inbox</Text>
                      <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                        Balance checks, unsure entries and unrecognized messages
                      </Text>
                    </View>
                  </View>
                  <View style={styles.rowRight}>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    router.push('/settings-sms-checkup' as Parameters<typeof router.push>[0]);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="SMS check-up"
                  style={styles.row}
                >
                  <View style={styles.rowLeft}>
                    <Heartbeat size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>SMS check-up</Text>
                  </View>
                  <View style={styles.rowRight}>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    router.push('/settings-tracking' as Parameters<typeof router.push>[0]);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Capture status"
                  style={styles.row}
                >
                  <View style={styles.rowLeft}>
                    <ShieldCheck size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Capture status</Text>
                  </View>
                  <View style={styles.rowRight}>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    router.push('/rules' as Parameters<typeof router.push>[0]);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Smart rules"
                  style={styles.row}
                >
                  <View style={styles.rowLeft}>
                    <FunnelSimple size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Smart rules</Text>
                  </View>
                  <View style={styles.rowRight}>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>
              </View>
              <Text style={[styles.trustNote, { color: theme.ink3 }]}>
                100% on-device · only leaves your phone if you export
              </Text>

              <Text
                accessibilityRole="header"
                onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('preferences', y))}
                style={[styles.groupLabel, { color: theme.ink3 }]}
              >
                PREFERENCES
              </Text>
              <View
                onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('preferences-card', y))}
                style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
              >
                <PressableScale
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('monthly-budget', y))}
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    onOpenBudget();
                  }}
                  accessibilityRole="button"
                  accessibilityLabel={`Monthly Budget, ${stealth ? 'hidden' : formatPaise(monthlyLimitPaise)}`}
                  style={[styles.row, highlightedRowId === 'monthly-budget' ? { backgroundColor: theme.accentTint } : undefined]}
                >
                  <View style={styles.rowLeft}>
                    <Wallet size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Monthly Budget</Text>
                  </View>
                  <View style={styles.rowRight}>
                    <Text style={[styles.statusText, { color: theme.ink2 }]}>
                      {stealth ? '••••' : formatPaise(monthlyLimitPaise)}
                    </Text>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                {renderAppearance}

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <Pressable
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('stealth-mode', y))}
                  ref={(node) => onRegisterRowRef?.('stealth-mode', node)}
                  accessibilityRole="switch"
                  accessibilityState={{ checked: stealth }}
                  accessibilityLabel="Toggle stealth mode"
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    toggleStealth();
                  }}
                  style={[styles.row, highlightedRowId === 'stealth-mode' ? { backgroundColor: theme.accentTint } : undefined]}
                >
                  <View style={styles.rowLeft}>
                    {stealth ? (
                      <EyeSlash size={18} color={theme.ink2} weight="regular" />
                    ) : (
                      <Eye size={18} color={theme.ink2} weight="regular" />
                    )}
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Stealth Mode</Text>
                  </View>
                  <Switch
                    value={stealth}
                    onValueChange={() => {
                      if (hapticsEnabled) Haptics.selectionAsync();
                      toggleStealth();
                    }}
                    pointerEvents="none"
                    importantForAccessibility="no-hide-descendants"
                    accessibilityLabel="Stealth Mode"
                    trackColor={{ false: theme.surface3, true: theme.accent }}
                    thumbColor={switchThumbColor}
                  />
                </Pressable>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <Pressable
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('haptic-feedback', y))}
                  ref={(node) => onRegisterRowRef?.('haptic-feedback', node)}
                  accessibilityRole="switch"
                  accessibilityState={{ checked: hapticsEnabled }}
                  accessibilityLabel="Toggle haptic feedback"
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    toggleHaptics();
                  }}
                  style={[styles.row, highlightedRowId === 'haptic-feedback' ? { backgroundColor: theme.accentTint } : undefined]}
                >
                  <View style={styles.rowLeft}>
                    <Vibrate size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Haptic Feedback</Text>
                  </View>
                  <Switch
                    value={hapticsEnabled}
                    onValueChange={() => {
                      if (!hapticsEnabled) Haptics.selectionAsync();
                      toggleHaptics();
                    }}
                    pointerEvents="none"
                    importantForAccessibility="no-hide-descendants"
                    accessibilityLabel="Haptic Feedback"
                    trackColor={{ false: theme.surface3, true: theme.accent }}
                    thumbColor={switchThumbColor}
                  />
                </Pressable>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <Pressable
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('biometric-app-lock', y))}
                  ref={(node) => onRegisterRowRef?.('biometric-app-lock', node)}
                  accessibilityRole="switch"
                  accessibilityLabel="Toggle biometric app lock"
                  accessibilityState={{ checked: biometricEnabled, disabled: biometricBusy, busy: biometricBusy }}
                  disabled={biometricBusy}
                  onPress={() => handleToggleBiometric(!biometricEnabled)}
                  style={[styles.row, highlightedRowId === 'biometric-app-lock' ? { backgroundColor: theme.accentTint } : undefined]}
                >
                  <View style={styles.rowLeft}>
                    <Lock size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Biometric App Lock</Text>
                  </View>
                  <Switch
                    value={biometricEnabled}
                    disabled={biometricBusy}
                    onValueChange={handleToggleBiometric}
                    pointerEvents="none"
                    importantForAccessibility="no-hide-descendants"
                    accessibilityLabel="Biometric App Lock"
                    accessibilityState={{ disabled: biometricBusy, busy: biometricBusy }}
                    trackColor={{ false: theme.surface3, true: theme.accent }}
                    thumbColor={switchThumbColor}
                  />
                </Pressable>
                {renderAfterBiometric}
              </View>
              {renderAfterPreferences}

              <Text
                accessibilityRole="header"
                onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('data', y))}
                style={[styles.groupLabel, { color: theme.ink3 }]}
              >
                DATA
              </Text>
              <View style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setShowExportSheet(true);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Export / backup"
                  accessibilityHint="Choose CSV export, plain JSON backup or encrypted backup"
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('data-export', y))}
                  style={[styles.row, highlightedRowId === 'data-export' ? { backgroundColor: theme.accentTint } : undefined]}
                >
                  <View style={styles.rowLeft}>
                    <Export size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Export / backup</Text>
                  </View>
                  <View style={styles.rowRight}>
                    <Text style={[styles.statusText, { color: theme.ink3 }]}>
                      {transactions.length} rows
                    </Text>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setShowRestoreSheet(true);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Restore / import"
                  accessibilityHint="Restore an encrypted or plain backup, or import CSV"
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('data-restore', y))}
                  style={[styles.row, highlightedRowId === 'data-restore' ? { backgroundColor: theme.accentTint } : undefined]}
                >
                  <View style={styles.rowLeft}>
                    <ArrowCounterClockwise size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Restore / import</Text>
                  </View>
                  <CaretRight size={15} color={theme.ink3} weight="bold" />
                </PressableScale>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setShowPrivacyPolicy(true);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Privacy and Data Policy"
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('data-privacy', y))}
                  style={[styles.row, highlightedRowId === 'data-privacy' ? { backgroundColor: theme.accentTint } : undefined]}
                >
                  <View style={styles.rowLeft}>
                    <ShieldCheck size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Privacy &amp; Data Policy</Text>
                  </View>
                  <CaretRight size={15} color={theme.ink3} weight="bold" />
                </PressableScale>
              </View>

              {renderAfterData}
              <View
                onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('about', y))}
              >
                <Text accessibilityRole="header" style={[styles.groupLabel, { color: theme.ink3 }]}>
                  ABOUT
                </Text>
                <View style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                  <PressableScale
                    onPress={() => {
                      if (hapticsEnabled) Haptics.selectionAsync();
                      setShowAboutSheet(true);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="About Kharcha"
                    style={[styles.row, highlightedRowId === 'about' ? { backgroundColor: theme.accentTint } : undefined]}
                  >
                    <View style={styles.rowLeft}>
                      <Info size={18} color={theme.ink2} weight="regular" />
                      <Text style={[styles.rowTitle, { color: theme.ink }]}>About Kharcha</Text>
                    </View>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </PressableScale>
                </View>
              </View>

              <View
                onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('danger-zone', y))}
              >
                <Text accessibilityRole="header" style={[styles.groupLabel, { color: theme.ink3 }]}>
                  Danger zone
                </Text>
                <View style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                  <Text style={[styles.troubleText, { color: theme.ink3 }]}>
                    Deletes all local transactions. Cannot be undone.
                  </Text>
                  <PressableScale
                    onPress={handleOpenWipeDialog}
                    accessibilityRole="button"
                    accessibilityLabel="Wipe Local Data"
                    onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('wipe-local-data', y))}
                    style={[styles.row, highlightedRowId === 'wipe-local-data' ? { backgroundColor: theme.accentTint } : undefined]}
                  >
                    <View style={styles.rowLeft}>
                      <Trash size={18} color={theme.spendOver} weight="regular" />
                      <Text style={[styles.rowTitle, { color: theme.spendOver }]}>
                        Wipe Local Data
                      </Text>
                    </View>
                    <CaretRight size={15} color={theme.spendOver} weight="bold" />
                  </PressableScale>
                </View>
              </View>
      </View>

          <DialogModal visible={confirmSmsDisclosure} onRequestClose={() => setConfirmSmsDisclosure(false)}>
            <View style={styles.wipeDialogWrap} accessibilityViewIsModal>
              <Pressable
                style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
                onPress={() => setConfirmSmsDisclosure(false)}
                accessibilityRole="button"
                accessibilityLabel="Dismiss SMS disclosure"
              />
              <View
                style={[
                  styles.wipeDialogCard,
                  {
                    backgroundColor: theme.surface2,
                    borderColor: theme.hairlineStrong,
                    borderTopColor: theme.specularTop,
                  },
                ]}
              >
                <Text
                  accessibilityRole="header"
                  style={[styles.wipeDialogTitle, { color: theme.ink }]}
                >
                  SMS Access Disclosure
                </Text>
                <Text style={[styles.wipeDialogBody, { color: theme.ink2 }]}>
                  Prominent Disclosure: Kharcha requests SMS access (READ_SMS) to scan your last
                  30 days of bank &amp; UPI transaction alerts locally on your device, and
                  RECEIVE_SMS so new alerts can be captured automatically as they arrive.
                  Personal messages and OTPs are ignored, and no SMS data is ever uploaded or
                  shared.
                </Text>
                <View style={styles.wipeActions}>
                  <PressableScale
                    onPress={() => {
                      if (hapticsEnabled) Haptics.selectionAsync();
                      setConfirmSmsDisclosure(false);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Not Now"
                    style={[styles.wipeActionBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <Text style={[styles.wipeActionText, { color: theme.ink }]}>Not Now</Text>
                  </PressableScale>
                  <PressableScale
                    onPress={() => {
                      setConfirmSmsDisclosure(false);
                      void runSmsScan();
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Allow and Scan"
                    style={[styles.wipeActionBtn, { backgroundColor: theme.accent }]}
                  >
                    <Text style={[styles.wipeActionText, { color: theme.accentInk }]}>
                      Allow &amp; Scan
                    </Text>
                  </PressableScale>
                </View>
              </View>
            </View>
          </DialogModal>

          <UnrecognizedSmsModal
            visible={showUnrecognizedSms}
            onClose={() => setShowUnrecognizedSms(false)}
            theme={theme}
          />

          <ExportDialog
            visible={showExport}
            transactions={transactions}
            onClose={() => setShowExport(false)}
          />

          <EncryptedBackupSheet
            visible={encryptedMode !== null}
            mode={encryptedMode ?? 'export'}
            onClose={() => setEncryptedMode(null)}
          />

          <DialogModal visible={showPrivacyPolicy} onRequestClose={() => setShowPrivacyPolicy(false)}>
            <View style={styles.wipeDialogWrap} accessibilityViewIsModal>
              <Pressable
                style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
                onPress={() => setShowPrivacyPolicy(false)}
                accessibilityRole="button"
                accessibilityLabel="Dismiss privacy policy"
              />
              <View
                style={[
                  styles.wipeDialogCard,
                  {
                    backgroundColor: theme.surface2,
                    borderColor: theme.hairlineStrong,
                    borderTopColor: theme.specularTop,
                  },
                ]}
              >
                <Text
                  accessibilityRole="header"
                  style={[styles.wipeDialogTitle, { color: theme.ink }]}
                >
                  Privacy &amp; Data Policy
                </Text>
                <ScrollView overScrollMode="never" style={styles.licensesScroll} showsVerticalScrollIndicator>
                <Text style={[styles.wipeDialogBody, { color: theme.ink2 }]}>
                  Kharcha operates 100% on-device with no cloud servers, analytics, or ad SDKs.
                  {'\n\n'}• Notifications &amp; SMS: Notification Listener and optional 30-day SMS
                  scan parse bank/UPI payment alerts locally. Messages the parser can’t recognise
                  are kept — newest 200, on this device only — in your Unrecognized messages inbox.
                  Teaching or dismissing changes only the message status; the body stays on this device
                  until the 200-message cap evicts it or you wipe the inbox/local data. OTPs are never kept. Recognised (booked)
                  transactions may also keep a short one-line excerpt of the SMS — at most 120 characters, on this device only —
                  alongside their structured fields (amount, merchant, category); the full message text is never stored on a
                  booked transaction. Excerpts stay on this device with the transaction — including
                  soft-deleted or hidden ones — until you wipe all local data.
                  {'\n'}• Storage &amp; Security: Transactions and preferences stay on your phone;
                  biometric lock protects a hardware-keystore token requiring OS biometric
                  authentication.
                  {'\n'}• Backups &amp; exports: Excerpts above are included only in backup files you
                  export yourself — plain or encrypted JSON backup files (which you may share via
                  the system sheet yourself). Parsed card-bill details (issuer, total,
                  minimum due, due date, card mask) are stored only on this device, are NOT
                  included in any backup, carry no message excerpt, and are deleted when you
                  wipe local data.
                  Excerpts are excluded from CSV exports and share-card/share-text exports.
                  {'\n'}• Your Control: Data leaves your phone only when you export CSV/JSON, open
                  an external link, or send a report you start yourself. Reports carry only
                  version, device and capture status — never amounts, merchants or message
                  contents. You can erase everything anytime via Wipe Local Data — inbox messages,
                  excerpts and card bills included.
                </Text>
                </ScrollView>
                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setShowPrivacyPolicy(false);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Close Privacy Policy"
                  style={[
                    styles.wipeActionBtn,
                    { backgroundColor: theme.accent, flex: 0, width: '100%' },
                  ]}
                >
                  <Text style={[styles.wipeActionText, { color: theme.accentInk }]}>Close</Text>
                </PressableScale>
              </View>
            </View>
          </DialogModal>

          <DialogModal visible={showLicenses} onRequestClose={() => setShowLicenses(false)}>
            <View style={styles.wipeDialogWrap} accessibilityViewIsModal>
              <Pressable
                style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
                onPress={() => setShowLicenses(false)}
                accessibilityRole="button"
                accessibilityLabel="Dismiss open-source licenses"
              />
              <View
                style={[
                  styles.wipeDialogCard,
                  {
                    backgroundColor: theme.surface2,
                    borderColor: theme.hairlineStrong,
                    borderTopColor: theme.specularTop,
                  },
                ]}
              >
                <Text
                  accessibilityRole="header"
                  style={[styles.wipeDialogTitle, { color: theme.ink }]}
                >
                  Open-Source Licenses
                </Text>
                <ScrollView overScrollMode="never" style={styles.licensesScroll} showsVerticalScrollIndicator={false}>
                  {OSS_NOTICES.map((notice) => (
                    <View key={notice.name} style={styles.licenseEntry}>
                      <Text style={[styles.licenseName, { color: theme.ink }]}>
                        {notice.name} {notice.version} · {notice.license}
                      </Text>
                      {notice.text ? (
                        <Text style={[styles.licenseText, { color: theme.ink2 }]} selectable>
                          {notice.text}
                        </Text>
                      ) : null}
                    </View>
                  ))}
                </ScrollView>
                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setShowLicenses(false);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Close Licenses"
                  style={[
                    styles.wipeActionBtn,
                    { backgroundColor: theme.accent, flex: 0, width: '100%' },
                  ]}
                >
                  <Text style={[styles.wipeActionText, { color: theme.accentInk }]}>Close</Text>
                </PressableScale>
              </View>
            </View>
          </DialogModal>

          <DialogModal visible={confirmWipe} onRequestClose={handleCancelWipe}>
            <View style={styles.wipeDialogWrap} accessibilityViewIsModal>
              <Pressable
                style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
                onPress={handleCancelWipe}
                accessibilityRole="button"
                accessibilityLabel="Dismiss wipe confirmation"
              />
              <View
                style={[
                  styles.wipeDialogCard,
                  {
                    backgroundColor: theme.surface2,
                    borderColor: theme.hairlineStrong,
                    borderTopColor: theme.specularTop,
                  },
                ]}
              >
                <Text
                  accessibilityRole="header"
                  style={[styles.wipeDialogTitle, { color: theme.ink }]}
                >
                  Wipe Local Data?
                </Text>
                <Text style={[styles.wipeDialogBody, { color: theme.ink2 }]}>
                  This will permanently delete all {transactions.length}{' '}
                  {transactions.length === 1 ? 'transaction' : 'transactions'} stored on this
                  device and reset your settings.
                </Text>

                <PressableScale
                  onPress={handleBackupJson}
                  disabled={wiping}
                  accessibilityRole="button"
                  accessibilityLabel="Export JSON first"
                  style={[
                    styles.wipeExportBtn,
                    { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong },
                  ]}
                >
                  <Export size={16} color={theme.ink} weight="regular" />
                  <Text style={[styles.wipeExportBtnText, { color: theme.ink }]}>
                    Export JSON first
                  </Text>
                </PressableScale>

                <Text style={[styles.wipePromptLabel, { color: theme.ink3 }]}>
                  Type DELETE to confirm
                </Text>
                <TextInput
                  value={wipeInput}
                  onChangeText={setWipeInput}
                  placeholder="DELETE"
                  placeholderTextColor={theme.ink3}
                  autoCapitalize="characters"
                  autoCorrect={false}
                  editable={!wiping}
                  accessibilityLabel="Type DELETE to confirm"
                  style={[
                    styles.wipeInput,
                    {
                      color: theme.ink,
                      backgroundColor: theme.surface1,
                      borderColor:
                        wipeInput === 'DELETE' ? theme.spendOver : theme.hairlineStrong,
                    },
                  ]}
                />

                <View style={styles.wipeActions}>
                  <PressableScale
                    onPress={handleCancelWipe}
                    disabled={wiping}
                    accessibilityRole="button"
                    accessibilityLabel="Cancel"
                    style={[
                      styles.wipeActionBtn,
                      { backgroundColor: theme.surface3 },
                      wiping && { opacity: 0.45 },
                    ]}
                  >
                    <Text style={[styles.wipeActionText, { color: theme.ink }]}>Cancel</Text>
                  </PressableScale>
                  <PressableScale
                    onPress={handleConfirmWipe}
                    disabled={wipeInput !== 'DELETE' || wiping}
                    accessibilityRole="button"
                    accessibilityLabel="Wipe Everything"
                    accessibilityHint={
                      wipeInput !== 'DELETE' && !wiping
                        ? 'Type DELETE above to enable'
                        : undefined
                    }
                    accessibilityState={{
                      disabled: wipeInput !== 'DELETE' || wiping,
                      busy: wiping,
                    }}
                    style={[
                      styles.wipeActionBtn,
                      { backgroundColor: theme.spendOver },
                      (wipeInput !== 'DELETE' || wiping) && { opacity: 0.45 },
                    ]}
                  >
                    <Text style={[styles.wipeActionText, { color: theme.spendOverInk }]}>
                      {wiping ? 'Wiping…' : 'Wipe Everything'}
                    </Text>
                  </PressableScale>
                </View>
              </View>
            </View>
          </DialogModal>
          <DialogModal visible={confirmRestore} onRequestClose={handleCancelRestore}>
            <View style={styles.wipeDialogWrap} accessibilityViewIsModal>
              <Pressable
                style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
                onPress={handleCancelRestore}
                accessibilityRole="button"
                accessibilityLabel="Dismiss restore confirmation"
              />
              <View
                style={[
                  styles.wipeDialogCard,
                  {
                    backgroundColor: theme.surface2,
                    borderColor: theme.hairlineStrong,
                    borderTopColor: theme.specularTop,
                  },
                ]}
              >
                <Text
                  accessibilityRole="header"
                  style={[styles.wipeDialogTitle, { color: theme.ink }]}
                >
                  {transactions.length === 0 ? 'Restore Ledger?' : 'Replace Ledger?'}
                </Text>
                <Text style={[styles.wipeDialogBody, { color: theme.ink2 }]}>
                  {restoreBackupCount !== null
                    ? `This backup contains ${restoreBackupCount} transaction ${
                        restoreBackupCount === 1 ? 'entry' : 'entries'
                      }. Valid entries replace the current ${transactions.length} ${
                        transactions.length === 1 ? 'transaction' : 'transactions'
                      }; invalid entries are skipped. Matching settings in the backup are restored.`
                    : 'This backup could not be read.'}
                </Text>

                <PressableScale
                  onPress={handleBackupJson}
                  disabled={restoring}
                  accessibilityRole="button"
                  accessibilityLabel="Export current ledger first"
                  style={[
                    styles.wipeExportBtn,
                    { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong },
                  ]}
                >
                  <Export size={16} color={theme.ink} weight="regular" />
                  <Text style={[styles.wipeExportBtnText, { color: theme.ink }]}>
                    Export current first
                  </Text>
                </PressableScale>

                {confirmRestoreError && (
                  <Text
                    accessibilityLiveRegion="polite"
                    style={[styles.statusText, { color: theme.spendOver }]}
                  >
                    {confirmRestoreError}
                  </Text>
                )}

                <View style={styles.wipeActions}>
                  <PressableScale
                    onPress={handleCancelRestore}
                    disabled={restoring}
                    accessibilityRole="button"
                    accessibilityLabel="Cancel"
                    style={[
                      styles.wipeActionBtn,
                      { backgroundColor: theme.surface3 },
                      restoring && { opacity: 0.45 },
                    ]}
                  >
                    <Text style={[styles.wipeActionText, { color: theme.ink }]}>Cancel</Text>
                  </PressableScale>
                  <PressableScale
                    onPress={handleConfirmRestore}
                    disabled={restoring || restoreBackupCount === null}
                    accessibilityRole="button"
                    accessibilityLabel="Confirm restore"
                    accessibilityHint={
                      restoreBackupCount === null && !restoring
                        ? 'Backup could not be read'
                        : undefined
                    }
                    accessibilityState={{
                      disabled: restoring || restoreBackupCount === null,
                      busy: restoring,
                    }}
                    style={[
                      styles.wipeActionBtn,
                      { backgroundColor: theme.spendOver },
                      (restoring || restoreBackupCount === null) && { opacity: 0.45 },
                    ]}
                  >
                    <Text style={[styles.wipeActionText, { color: theme.spendOverInk }]}>
                      {restoring ? 'Restoring…' : transactions.length === 0 ? 'Restore backup' : 'Replace ledger'}
                    </Text>
                  </PressableScale>
                </View>
              </View>
            </View>
          </DialogModal>

          <DialogModal visible={showExportSheet} onRequestClose={() => setShowExportSheet(false)}>
            <View style={styles.wipeDialogWrap} accessibilityViewIsModal>
              <Pressable
                style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
                onPress={() => setShowExportSheet(false)}
                accessibilityRole="button"
                accessibilityLabel="Dismiss export options"
              />
              <View
                style={[
                  styles.wipeDialogCard,
                  {
                    backgroundColor: theme.surface2,
                    borderColor: theme.hairlineStrong,
                    borderTopColor: theme.specularTop,
                  },
                ]}
              >
                <Text accessibilityRole="header" style={[styles.wipeDialogTitle, { color: theme.ink }]}>
                  Export / backup
                </Text>
                <ScrollView overScrollMode="never" style={styles.licensesScroll} showsVerticalScrollIndicator={false}>
                  <PressableScale
                    onPress={() => {
                      setShowExportSheet(false);
                      handleExportCsv();
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={`Export transactions, ${transactions.length} rows`}
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <Export size={18} color={theme.ink2} weight="regular" />
                      <Text style={[styles.rowTitle, { color: theme.ink }]}>Export transactions</Text>
                    </View>
                    <View style={styles.rowRight}>
                      <Text style={[styles.statusText, { color: theme.ink3 }]}>{transactions.length} rows</Text>
                      <CaretRight size={15} color={theme.ink3} weight="bold" />
                    </View>
                  </PressableScale>

                  <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                  <PressableScale
                    onPress={() => {
                      setShowExportSheet(false);
                      void handleBackupJson();
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={`Backup JSON, ${transactions.length} transactions`}
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <Export size={18} color={theme.ink2} weight="regular" />
                      <Text style={[styles.rowTitle, { color: theme.ink }]}>Backup JSON</Text>
                    </View>
                    <View style={styles.rowRight}>
                      <Text style={[styles.statusText, { color: theme.ink3 }]}>{transactions.length} tx</Text>
                      <CaretRight size={15} color={theme.ink3} weight="bold" />
                    </View>
                  </PressableScale>

                  <Text style={[styles.troubleText, styles.sheetMenuRow, { color: theme.ink3 }]}>
                    Plain backup is unencrypted — anyone with the file can read every transaction,
                    its message excerpt (up to 120 characters), merchant names and notes,
                    tracked-bill amounts, and credit limits. Use Export encrypted backup to protect
                    it.
                  </Text>

                  <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                  <PressableScale
                    onPress={() => {
                      setShowExportSheet(false);
                      setEncryptedMode('export');
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Export encrypted backup"
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <Lock size={18} color={theme.ink2} weight="regular" />
                      <Text style={[styles.rowTitle, { color: theme.ink }]}>Export encrypted backup</Text>
                    </View>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </PressableScale>
                </ScrollView>
                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setShowExportSheet(false);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Close export options"
                  style={[styles.wipeActionBtn, { backgroundColor: theme.surface3, flex: 0, width: '100%' }]}
                >
                  <Text style={[styles.wipeActionText, { color: theme.ink }]}>Close</Text>
                </PressableScale>
              </View>
            </View>
          </DialogModal>

          <DialogModal visible={showRestoreSheet} onRequestClose={() => setShowRestoreSheet(false)}>
            <View style={styles.wipeDialogWrap} accessibilityViewIsModal>
              <Pressable
                style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
                onPress={() => setShowRestoreSheet(false)}
                accessibilityRole="button"
                accessibilityLabel="Dismiss restore options"
              />
              <View
                style={[
                  styles.wipeDialogCard,
                  {
                    backgroundColor: theme.surface2,
                    borderColor: theme.hairlineStrong,
                    borderTopColor: theme.specularTop,
                  },
                ]}
              >
                <Text accessibilityRole="header" style={[styles.wipeDialogTitle, { color: theme.ink }]}>
                  Restore / import
                </Text>
                <ScrollView overScrollMode="never" style={styles.licensesScroll} showsVerticalScrollIndicator={false}>
                  <PressableScale
                    onPress={() => {
                      setShowRestoreSheet(false);
                      setEncryptedMode('import');
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Restore encrypted backup"
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <Lock size={18} color={theme.ink2} weight="regular" />
                      <Text style={[styles.rowTitle, { color: theme.ink }]}>Restore encrypted backup</Text>
                    </View>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </PressableScale>

                  <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                  <PressableScale
                    onPress={() => {
                      if (hapticsEnabled) Haptics.selectionAsync();
                      setShowRestore((v) => !v);
                      setRestoreStatus(null);
                      setRestoreError(null);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Restore JSON"
                    accessibilityState={{ expanded: showRestore }}
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <ArrowCounterClockwise size={18} color={theme.ink2} weight="regular" />
                      <Text style={[styles.rowTitle, { color: theme.ink }]}>Restore JSON</Text>
                    </View>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </PressableScale>

                  {showRestore && (
                  <View style={[styles.restoreBox, { borderTopColor: theme.hairline }]}>
                    <TextInput
                      value={restoreText}
                      onChangeText={setRestoreText}
                      placeholder="Paste backup JSON here"
                      placeholderTextColor={theme.ink3}
                      editable={!restoring}
                      accessibilityLabel="Backup JSON input"
                      multiline
                      style={[
                        styles.restoreInput,
                        {
                          color: theme.ink,
                          backgroundColor: theme.surface2,
                          borderColor: theme.hairline,
                        },
                      ]}
                    />
                    <View style={styles.restoreFooter}>
                      <View style={styles.restoreFeedback}>
                        {restoreStatus && (
                          <Text
                            accessibilityLiveRegion="polite"
                            style={[styles.statusText, { color: theme.accent }]}
                          >
                            {restoreStatus}
                          </Text>
                        )}
                        {restoreError && (
                          <Text
                            accessibilityLiveRegion="polite"
                            style={[styles.statusText, { color: theme.spendOver }]}
                          >
                            {restoreError}
                          </Text>
                        )}
                      </View>
                      <PressableScale
                        onPress={handleOpenRestore}
                        disabled={restoring || restoreText.trim().length === 0}
                        accessibilityRole="button"
                        accessibilityLabel="Restore backup"
                        accessibilityHint={
                          restoreText.trim().length === 0 && !restoring
                            ? 'Paste backup JSON to enable restore'
                            : 'Review backup before replacing the ledger'
                        }
                        accessibilityState={{
                          disabled: restoring || restoreText.trim().length === 0,
                          busy: restoring,
                        }}
                        style={[
                          styles.restoreBtn,
                          { backgroundColor: theme.accent },
                          (restoring || restoreText.trim().length === 0) && { opacity: 0.45 },
                        ]}
                      >
                        <Text style={[styles.restoreBtnText, { color: theme.accentInk }]}>
                          {restoring ? 'Restoring…' : 'Restore'}
                        </Text>
                      </PressableScale>
                    </View>
                  </View>
                )}

                  <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                  <PressableScale
                    onPress={() => {
                      if (hapticsEnabled) Haptics.selectionAsync();
                      setShowCsvImport((v) => !v);
                      setCsvStatus(null);
                      setCsvError(null);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Import CSV"
                    accessibilityState={{ expanded: showCsvImport }}
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <DownloadSimple size={18} color={theme.ink2} weight="regular" />
                      <Text style={[styles.rowTitle, { color: theme.ink }]}>Import CSV</Text>
                    </View>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </PressableScale>

                  {showCsvImport && (
                  <View style={[styles.restoreBox, { borderTopColor: theme.hairline }]}>
                    <PressableScale
                      onPress={handlePickCsvFile}
                      disabled={csvBusy}
                      accessibilityRole="button"
                      accessibilityLabel="Choose CSV file"
                      accessibilityState={{ disabled: csvBusy }}
                      style={[
                        styles.csvChooseFileBtn,
                        { borderColor: theme.hairline, backgroundColor: theme.surface2 },
                        csvBusy && { opacity: 0.45 },
                      ]}
                    >
                      <Text style={[Type.rowSub, { color: theme.ink }]}>Choose CSV file</Text>
                    </PressableScale>
                    {csvPickedFileName !== null ? (
                      <Text
                        accessibilityLiveRegion="polite"
                        style={[Type.rowSub, { color: theme.ink2 }]}
                      >
                        {csvFileNameLabel(csvPickedFileName)}
                      </Text>
                    ) : null}
                    <TextInput
                      value={csvText}
                      onChangeText={(text) => {
                        setCsvText(text);
                        setCsvRejectedRows([]);
                        setCsvRejectedSource(text);
                        setCsvStatus(null);
                        setCsvError(null);
                        setCsvCopyFeedback(null);
                        setCsvPickedFileName(null);
                        setCsvFixLine(null);
                        setCsvFixDraft('');
                      }}
                      editable={!csvBusy}
                      placeholder="Paste CSV (merchant, category, amount_inr)"
                      placeholderTextColor={theme.ink3}
                      accessibilityLabel="CSV import input"
                      multiline
                      style={[
                        styles.restoreInput,
                        {
                          color: theme.ink,
                          backgroundColor: theme.surface2,
                          borderColor: theme.hairline,
                        },
                      ]}
                    />
                    <View style={styles.restoreFooter}>
                      <View style={styles.restoreFeedback}>
                        {csvText.trim().length > 0 && (
                          <Text style={[styles.statusText, { color: theme.ink2 }]}>
                            {csvPreview.rows.length} valid row{csvPreview.rows.length === 1 ? '' : 's'}
                            {csvPreview.errors.length > 0 ? ` · ${csvPreview.errors.length} error(s)` : ''}
                          </Text>
                        )}
                        {csvStatus && (
                          <Text
                            accessibilityLiveRegion="polite"
                            style={[styles.statusText, { color: theme.accent }]}
                          >
                            {csvStatus}
                          </Text>
                        )}
                        {csvError && (
                          <Text
                            accessibilityLiveRegion="polite"
                            style={[styles.statusText, { color: theme.spendOver }]}
                          >
                            {csvError}
                          </Text>
                        )}
                        {csvRejectedPreviewRows.length > 0 ? (
                          <View style={styles.csvRejectedList}>
                            <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                              Rejected rows · {csvRejectedPreviewRows.length} error
                              {csvRejectedPreviewRows.length === 1 ? '' : 's'}
                            </Text>
                            {csvRejectedPreviewRows.slice(0, 4).map((error) => (
                              <View key={`${error.line}-${error.message}`}>
                                <Text
                                  selectable
                                  style={[Type.rowSub, { color: theme.spendOver }]}
                                >
                                  Line {error.line}: {error.message}
                                </Text>
                                {csvFixLine === error.line ? (
                                  <View style={styles.csvFixEditor}>
                                    <TextInput
                                      value={csvFixDraft}
                                      onChangeText={setCsvFixDraft}
                                      editable={!csvBusy}
                                      accessibilityLabel={`Fix row ${error.line}`}
                                      multiline
                                      style={[
                                        styles.restoreInput,
                                        {
                                          color: theme.ink,
                                          backgroundColor: theme.surface2,
                                          borderColor: theme.hairline,
                                        },
                                      ]}
                                    />
                                    <View style={styles.csvFixActions}>
                                      <PressableScale
                                        onPress={handleSaveCsvRowFix}
                                        disabled={csvBusy}
                                        accessibilityRole="button"
                                        accessibilityLabel={`Save fix for row ${error.line}`}
                                        accessibilityState={{ disabled: csvBusy }}
                                        style={[styles.csvFixBtn, csvBusy && { opacity: 0.45 }]}
                                      >
                                        <Text style={[Type.rowSub, { color: theme.accent }]}>
                                          Save fix
                                        </Text>
                                      </PressableScale>
                                      <PressableScale
                                        onPress={() => {
                                          if (hapticsEnabled) Haptics.selectionAsync();
                                          setCsvFixLine(null);
                                          setCsvFixDraft('');
                                        }}
                                        disabled={csvBusy}
                                        accessibilityRole="button"
                                        accessibilityLabel={`Cancel fix for row ${error.line}`}
                                        accessibilityState={{ disabled: csvBusy }}
                                        style={[styles.csvFixBtn, csvBusy && { opacity: 0.45 }]}
                                      >
                                        <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                                          Cancel
                                        </Text>
                                      </PressableScale>
                                    </View>
                                    <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                                      Replaces only this physical line. Saving updates the error
                                      list — it does not import automatically.
                                    </Text>
                                  </View>
                                ) : (
                                  <PressableScale
                                    onPress={() => openCsvRowFix(error.line)}
                                    disabled={csvBusy}
                                    accessibilityRole="button"
                                    accessibilityLabel={`Fix row ${error.line}`}
                                    accessibilityState={{ disabled: csvBusy }}
                                    style={[styles.csvFixBtn, csvBusy && { opacity: 0.45 }]}
                                  >
                                    <Text style={[Type.rowSub, { color: theme.ink }]}>
                                      Fix
                                    </Text>
                                  </PressableScale>
                                )}
                              </View>
                            ))}
                            {csvRejectedPreviewRows.length > 4 ? (
                              <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                                +{csvRejectedPreviewRows.length - 4} more · copy report for all
                              </Text>
                            ) : null}
                            <PressableScale
                              onPress={() => {
                                void Clipboard.setStringAsync(
                                  formatCsvErrorReport(csvRejectedPreviewRows, csvRejectedSourceSnapshot),
                                )
                                  .then(() => setCsvCopyFeedback('Error report copied.'))
                                  .catch(() => setCsvCopyFeedback('Could not copy error report.'));
                              }}
                              accessibilityRole="button"
                              accessibilityLabel="Copy CSV error report"
                              style={styles.csvCopyReportBtn}
                            >
                              <Text style={[Type.rowSub, { color: theme.ink }]}>Copy error report</Text>
                            </PressableScale>
                            <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                              Copied report includes full row text — it stays in your clipboard history.
                            </Text>
                            {csvCopyFeedback ? (
                              <Text
                                accessibilityLiveRegion="polite"
                                style={[
                                  Type.rowSub,
                                  { color: csvCopyFeedback === 'Error report copied.' ? theme.accent : theme.spendOver },
                                ]}
                              >
                                {csvCopyFeedback}
                              </Text>
                            ) : null}
                          </View>
                        ) : null}
                      </View>
                      <PressableScale
                        onPress={handleImportCsv}
                        disabled={csvBusy || csvPreview.rows.length === 0}
                        accessibilityRole="button"
                        accessibilityLabel="Import CSV rows"
                        accessibilityHint={
                          csvPreview.rows.length === 0 && !csvBusy
                            ? 'Paste valid CSV rows to enable import'
                            : undefined
                        }
                        accessibilityState={{
                          disabled: csvBusy || csvPreview.rows.length === 0,
                          busy: csvBusy,
                        }}
                        style={[
                          styles.restoreBtn,
                          { backgroundColor: theme.accent },
                          (csvBusy || csvPreview.rows.length === 0) && { opacity: 0.45 },
                        ]}
                      >
                        <Text style={[styles.restoreBtnText, { color: theme.accentInk }]}>
                          {csvBusy ? 'Importing…' : 'Import'}
                        </Text>
                      </PressableScale>
                    </View>
                  </View>
                )}
                </ScrollView>
                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setShowRestoreSheet(false);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Close restore options"
                  style={[styles.wipeActionBtn, { backgroundColor: theme.surface3, flex: 0, width: '100%' }]}
                >
                  <Text style={[styles.wipeActionText, { color: theme.ink }]}>Close</Text>
                </PressableScale>
              </View>
            </View>
          </DialogModal>

          <DialogModal visible={showAboutSheet} onRequestClose={() => setShowAboutSheet(false)}>
            <View style={styles.wipeDialogWrap} accessibilityViewIsModal>
              <Pressable
                style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
                onPress={() => setShowAboutSheet(false)}
                accessibilityRole="button"
                accessibilityLabel="Dismiss about"
              />
              <View
                style={[
                  styles.wipeDialogCard,
                  {
                    backgroundColor: theme.surface2,
                    borderColor: theme.hairlineStrong,
                    borderTopColor: theme.specularTop,
                  },
                ]}
              >
                <ScrollView overScrollMode="never" style={styles.licensesScroll} showsVerticalScrollIndicator={false}>
                  <ProfileAboutSection
                    theme={theme}
                    listenerEnabled={listenerActive}
                    listenerBound={listenerBound}
                    transactionCount={transactions.length}
                    lastBackupAtMs={lastBackupAtMs}
                    hapticsEnabled={hapticsEnabled}
                    onOpenLicenses={() => {
                      // One sheet at a time: close About before Licenses opens.
                      setShowAboutSheet(false);
                      setShowLicenses(true);
                    }}
                  />
                </ScrollView>
                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setShowAboutSheet(false);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Close about"
                  style={[styles.wipeActionBtn, { backgroundColor: theme.surface3, flex: 0, width: '100%' }]}
                >
                  <Text style={[styles.wipeActionText, { color: theme.ink }]}>Close</Text>
                </PressableScale>
              </View>
            </View>
          </DialogModal>
    </>
  );
}

function DialogModal({
  visible,
  onRequestClose,
  children,
}: {
  visible: boolean;
  onRequestClose: () => void;
  children: React.ReactNode;
}) {
  return (
    <Modal visible={visible} transparent animationType="fade" onRequestClose={onRequestClose}>
      <KeyboardAvoidingView behavior={Platform.OS === 'ios' ? 'padding' : 'height'} style={{ flex: 1 }}>
        {children}
      </KeyboardAvoidingView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdrop: {
    ...StyleSheet.absoluteFill,
  },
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
    gap: 12,
    paddingRight: Space[2],
  },
  rowRight: {
    flexShrink: 0,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
  },
  rowTitle: {
    fontSize: 15,
    fontFamily: AlloFont.medium,
  },
  statusText: {
    fontSize: 13,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
  },
  troubleText: {
    fontSize: 12,
    lineHeight: 17,
    paddingHorizontal: Space[4],
    paddingTop: Space[2],
    paddingBottom: Space[3],
  },
  licensesScroll: {
    maxHeight: 420,
    marginBottom: Space[3],
  },
  licenseEntry: {
    marginBottom: Space[3],
  },
  licenseName: {
    fontSize: 13,
    fontFamily: AlloFont.bold,
    marginBottom: Space[1],
  },
  licenseText: {
    fontSize: 11,
    lineHeight: 15,
  },
  divider: {
    height: 1,
    marginLeft: 46,
  },
  trustNote: {
    fontSize: 12,
    marginTop: 6,
    marginLeft: 4,
  },
  restoreBox: {
    paddingHorizontal: Space[4],
    paddingVertical: Space[3],
    borderTopWidth: 1,
    gap: Space[2],
  },
  restoreInput: {
    minHeight: 72,
    maxHeight: 140,
    borderWidth: 1,
    borderRadius: Radius.md,
    paddingHorizontal: Space[3],
    paddingVertical: Space[2],
    fontSize: 13,
    textAlignVertical: 'top',
  },
  restoreFooter: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: Space[2],
  },
  restoreFeedback: {
    flex: 1,
  },
  csvRejectedList: { marginTop: Space[1], gap: 2 },
  csvChooseFileBtn: {
    alignSelf: 'flex-start',
    minHeight: 44,
    justifyContent: 'center',
    paddingHorizontal: Space[3],
    borderWidth: 1,
    borderRadius: Radius.md,
  },
  csvFixEditor: { marginTop: Space[1], gap: Space[1] },
  csvFixActions: { flexDirection: 'row', gap: Space[2] },
  csvFixBtn: {
    minHeight: 44,
    justifyContent: 'center',
    paddingHorizontal: Space[2],
  },
  csvCopyReportBtn: {
    alignSelf: 'flex-start',
    minHeight: 44,
    justifyContent: 'center',
    paddingVertical: Space[1],
  },
  restoreBtn: {
    paddingHorizontal: Space[4],
    paddingVertical: Space[2],
    borderRadius: Radius.md,
  },
  restoreBtnText: {
    fontSize: 13,
    lineHeight: 18,
    fontFamily: AlloFont.bold,
  },
  browseHidden: { display: 'none' },
  sheetMenuRow: { paddingHorizontal: 0 },
  wipeDialogWrap: {
    ...StyleSheet.absoluteFill,
    justifyContent: 'center',
    alignItems: 'center',
    paddingHorizontal: Space[5],
  },
  wipeDialogCard: {
    width: '100%',
    maxWidth: 360,
    maxHeight: '90%',
    borderRadius: Radius.xl,
    borderWidth: 1,
    padding: Space[5],
  },
  wipeDialogTitle: {
    fontSize: 18,
    fontFamily: AlloFont.bold,
    letterSpacing: -0.3,
    marginBottom: Space[2],
  },
  wipeDialogBody: {
    fontSize: 13,
    lineHeight: 19,
    marginBottom: Space[4],
  },
  wipeExportBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: Space[2],
    borderRadius: Radius.md,
    borderWidth: 1,
    paddingVertical: Space[3],
    marginBottom: Space[4],
  },
  wipeExportBtnText: {
    fontSize: 14,
    fontFamily: AlloFont.semiBold,
  },
  wipePromptLabel: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
    marginBottom: Space[2],
  },
  wipeInput: {
    borderWidth: 1,
    borderRadius: Radius.md,
    paddingHorizontal: Space[3],
    paddingVertical: Space[3],
    fontSize: 15,
    fontFamily: AlloFont.bold,
    letterSpacing: 1,
    marginBottom: Space[4],
  },
  wipeActions: {
    flexDirection: 'row',
    gap: Space[3],
  },
  wipeActionBtn: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    borderRadius: Radius.pill,
    paddingVertical: Space[3],
    paddingHorizontal: Space[4],
    minHeight: 48,
  },
  wipeActionText: {
    fontSize: 14,
    // Explicit lineHeight: Allo-Bold metrics measure ~0 height at 14px on
    // Android 17, clipping button labels inside the pill.
    lineHeight: 20,
    fontFamily: AlloFont.bold,
  },
});
