import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  Alert,
  AppState,
  BackHandler,
  LayoutAnimation,
  PermissionsAndroid,
  Platform,
  ScrollView,
  Share,
  StyleSheet,
  Text,
  TextInput,
  UIManager,
  View,
} from 'react-native';
import { useReducedMotion } from 'react-native-reanimated';
import { router } from 'expo-router';
import * as Clipboard from 'expo-clipboard';
import * as Haptics from 'expo-haptics';
import { ArrowCounterClockwise } from 'phosphor-react-native/src/icons/ArrowCounterClockwise';
import { Bell } from 'phosphor-react-native/src/icons/Bell';
import { CaretRight } from 'phosphor-react-native/src/icons/CaretRight';
import { ChatText } from 'phosphor-react-native/src/icons/ChatText';
import { DownloadSimple } from 'phosphor-react-native/src/icons/DownloadSimple';
import { Export } from 'phosphor-react-native/src/icons/Export';
import { Eye } from 'phosphor-react-native/src/icons/Eye';
import { EyeSlash } from 'phosphor-react-native/src/icons/EyeSlash';
import { FunnelSimple } from 'phosphor-react-native/src/icons/FunnelSimple';
import { Heartbeat } from 'phosphor-react-native/src/icons/Heartbeat';
import { Info } from 'phosphor-react-native/src/icons/Info';
import { Lock } from 'phosphor-react-native/src/icons/Lock';
import { MagnifyingGlass } from 'phosphor-react-native/src/icons/MagnifyingGlass';
import { Receipt } from 'phosphor-react-native/src/icons/Receipt';
import { ShieldCheck } from 'phosphor-react-native/src/icons/ShieldCheck';
import { Trash } from 'phosphor-react-native/src/icons/Trash';
import { Vibrate } from 'phosphor-react-native/src/icons/Vibrate';
import { Wallet } from 'phosphor-react-native/src/icons/Wallet';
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
import { dialogDismissDecision } from '../utils/dialogDismissOrder';
import { OSS_NOTICES } from '../generated/notices';
import { ExportDialog } from './ExportDialog';
import { EncryptedBackupSheet } from './EncryptedBackupSheet';
import {
  formatCsvErrorReport,
  parseTransactionsCsv,
  type CsvParseError,
  type ParsedCsvTransaction,
} from '../utils/csvImport';
import {
  applyRowFixAndReparse,
  csvFileNameLabel,
  newlyValidRowsAfterFix,
  pickCsvText,
  splitCsvPhysicalLines,
} from '../utils/csvFileImport';
import { pickBackupJsonText } from '../utils/backupJsonFileImport';
import { formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';
import { ProfileAboutSection } from './ProfileAboutSection';
import { ExpandingCaret, SettingsRow } from './SettingsRow';
import { SettingsSection } from './SettingsSection';
import { Dialog } from './Dialog';
import { EXPANSION } from '../theme/motion';

// LayoutAnimation on Android requires the experimental UIManager flag
// (React Native docs); nothing else in the app enables it. Scoped use:
// configureNext is called only at the restore/CSV/biometric expansions
// in this file (memo 02 P4 — the one justified layout-animation site).
if (Platform.OS === 'android' && UIManager.setLayoutAnimationEnabledExperimental) {
  UIManager.setLayoutAnimationEnabledExperimental(true);
}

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

export const ProfileSettingsSections = React.memo(function ProfileSettingsSections({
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
  const transactionCount = useKharchaStore((s) => s.transactions.length);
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
  // The capture engine (notification listener, SMS receive/scan) exists
  // only in the Android native module; off-Android its reads stub to
  // false, which rendered as misleading "Off" rows. Gate those rows and
  // show honest copy instead (review/rules rows below still apply).
  const supportsOnDeviceCapture = Platform.OS === 'android';
  const reducedMotion = useReducedMotion();

  // Memo 02 P4: one justified layout animation — accordion expansions
  // inside the restore dialog and the biometric lock-timeout insert.
  // Height/layout animates here only because siblings below must move
  // and no transform equivalent exists. Call BEFORE the state toggle.
  const configureExpansion = (entering: boolean) => {
    if (reducedMotion) return;
    LayoutAnimation.configureNext({
      duration: entering ? EXPANSION.enterMs : EXPANSION.exitMs,
      create: { type: 'easeOut', property: 'opacity' },
      update: { type: 'easeOut' },
      delete: { type: 'easeOut', property: 'opacity' },
    });
  };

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
  const measureContentY = useCallback(
    (node: unknown, fallbackY: number, cb: (y: number) => void) => {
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
    },
    [scrollContentRef],
  );

  // Lazy-init from the synchronous native reads (memo 02 P6a): the first
  // paint must show the real status, never a false "Off" frame. The effect
  // below re-reads on open/AppState-activate exactly as before.
  const [listenerActive, setListenerActive] = useState(() =>
    KharchaEngine.isNotificationListenerEnabled(),
  );
  const [listenerBound, setListenerBound] = useState(() =>
    KharchaEngine.isNotificationListenerBound(),
  );
  const [scanning, setScanning] = useState(false);
  const [scanResult, setScanResult] = useState<string | null>(null);
  const [scanProgressExamined, setScanProgressExamined] = useState(0);

  useEffect(() => {
    if (!scanning) return;
    const subscription = KharchaEngine.addSmsScanProgressListener((event) => {
      setScanProgressExamined(event.examined);
    });
    return () => subscription.remove();
  }, [scanning]);
  const [showRestore, setShowRestore] = useState(false);
  const [restoreText, setRestoreText] = useState('');
  const [restoreFileName, setRestoreFileName] = useState<string | null>(null);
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
  // Post-import row fixes queue here: rows a fix made valid, not yet
  // imported (the rows that parsed originally were imported already).
  const [csvPendingFixedRows, setCsvPendingFixedRows] = useState<ParsedCsvTransaction[]>([]);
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

  const addCsvRows = async (rowsToImport: ParsedCsvTransaction[]) => {
    if (typeof addManualBatch === 'function') {
      await addManualBatch(
        rowsToImport.map((row) => ({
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
        rowsToImport.map((row) =>
          addManual(row.amountPaise, row.merchant, row.category, row.note, {
            isIncome: row.isIncome,
          })
        )
      );
    }
  };

  const handleImportFixedCsv = async () => {
    if (csvBusy || csvPendingFixedRows.length === 0) return;
    const rowsToImport = csvPendingFixedRows;
    setCsvBusy(true);
    setCsvStatus(null);
    setCsvError(null);
    try {
      await addCsvRows(rowsToImport);
      // No haptic here: the haptic census ratchet (hapticTaxonomy) budgets
      // PSS callsites; the polite status text below announces the result.
      setCsvPendingFixedRows([]);
      setCsvStatus(
        `Imported ${rowsToImport.length} fixed row${rowsToImport.length === 1 ? '' : 's'}.`
      );
    } catch (err) {
      setCsvError(err instanceof Error ? err.message : 'Failed to import fixed CSV rows.');
    } finally {
      setCsvBusy(false);
    }
  };

  const handleImportCsv = async () => {
    if (csvBusy || csvPreview.rows.length === 0) return;
    const source = csvText;
    const rejectedRows = [...csvPreview.errors];
    setCsvBusy(true);
    setCsvStatus(null);
    setCsvError(null);
    setCsvCopyFeedback(null);
    try {
      await addCsvRows(csvPreview.rows);
      const skipped = rejectedRows.length;
      if (hapticsEnabled) Haptics.notificationAsync(skipped > 0 ? Haptics.NotificationFeedbackType.Warning : Haptics.NotificationFeedbackType.Success);
      setCsvStatus(
        skipped > 0
          ? `Imported ${csvPreview.rows.length} transaction${csvPreview.rows.length === 1 ? '' : 's'}; ${skipped} rejected row${skipped === 1 ? '' : 's'} can be corrected.`
          : `Imported ${csvPreview.rows.length} transaction${csvPreview.rows.length === 1 ? '' : 's'}.`
      );
      setCsvRejectedRows(rejectedRows);
      setCsvRejectedSource(skipped > 0 ? source : '');
      setCsvPendingFixedRows([]);
      setCsvText('');
      setCsvPickedFileName(null);
      setCsvFixLine(null);
      setCsvFixDraft('');
    } catch (err) {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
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

  // Wave C2 C4-call-sites: return-focus trigger refs for the dialogs
  // below, captured from the opening row/button via callback refs (the
  // SettingsRow refs also keep feeding onRegisterRowRef for search
  // landings). Licenses/ExportDialog/EBS chain-target the surviving
  // About/Export/Restore rows: their direct triggers live inside sheets
  // that close as the next dialog opens, so restoring to them would
  // no-op on an unmounted node.
  const smsDisclosureTriggerRef = useRef<unknown>(null);
  const exportSheetTriggerRef = useRef<unknown>(null);
  const restoreSheetTriggerRef = useRef<unknown>(null);
  const privacyTriggerRef = useRef<unknown>(null);
  const aboutTriggerRef = useRef<unknown>(null);
  const wipeTriggerRef = useRef<unknown>(null);
  const confirmRestoreTriggerRef = useRef<unknown>(null);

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
    setScanning(true);
    setScanProgressExamined(0);
    setScanResult(null);
    try {
      const { saved, refreshed, ran } = await drainSms();
      if (saved === 0 && Platform.OS === 'android') {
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
            receiveGranted ? 'Inbox access off · realtime on' : 'Permission denied — turn on SMS access, then scan again.'
          );
          return;
        }
        if (!ran) {
          setScanResult('Scan did not run. Check SMS permission in Settings, then retry.');
          return;
        }
        if (!receiveGranted) {
          if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Warning);
          setScanResult('Up to date · realtime SMS off');
          return;
        }
      }
      if (!ran) {
        setScanResult(
          Platform.OS === 'android'
            ? 'Scan did not run. Check SMS permission in Settings, then retry.'
            : 'SMS scan is not available on this device',
        );
        return;
      }
      if (saved > 0 && !refreshed) {
        setScanResult(`Saved ${saved} on this device — reopen the app to see them.`);
        return;
      }
      // Success only for an Android outcome (Imported / Up to date); the
      // non-Android result below is "not available", which is not a success.
      if (hapticsEnabled && Platform.OS === 'android') Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      setScanResult(saved > 0 ? `Imported ${saved} new` : Platform.OS === 'android' ? 'Up to date' : 'SMS scan is not available on this device');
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
    setShowExport(true);
  };

  const handleBackupJson = async () => {
    try {
      const json = exportJsonBackup();
      const jsonResult = await Share.share({
        message: json,
        title: 'kharcha-backup.json',
      });
      // See CSV handler: sharedAction is "chooser launched" on Android.
      if (jsonResult.action === Share.sharedAction) {
        if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
        markBackupExported();
      }
    } catch (err) {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      Alert.alert('Backup Failed', err instanceof Error ? err.message : 'Could not export JSON backup.');
    }
  };

  // Picker parity with the encrypted restore: fills restoreText only, so
  // handleOpenRestore's preview + explicit confirmation still guard it.
  const handlePickRestoreFile = async () => {
    if (restoring) return;
    try {
      const picked = await pickBackupJsonText();
      if (!picked) return;
      setRestoreText(picked.text);
      setRestoreFileName(picked.name);
      setRestoreStatus(null);
      setRestoreError(null);
    } catch (err) {
      // No haptic (census ratchet, see handleImportFixedCsv); restoreError
      // is a polite live region.
      setRestoreError(
        err instanceof Error
          ? err.message
          : 'Could not read that file — choose the backup JSON file again, or paste its contents instead.',
      );
    }
  };

  const handleOpenRestore = () => {
    if (restoring || restoreText.trim().length === 0) return;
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
    setConfirmRestore(false);
    setConfirmRestoreError(null);
  }, [restoring]);

  const handleConfirmRestore = async () => {
    if (restoring || restoreText.trim().length === 0) return;
    setRestoring(true);
    setRestoreStatus(null);
    setRestoreError(null);
    setConfirmRestoreError(null);
    try {
      const count = await restoreFromJson(restoreText);
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      setRestoreStatus(`Restored ${count} transaction${count === 1 ? '' : 's'}`);
      setRestoreText('');
      setRestoreFileName(null);
      setConfirmRestore(false);
    } catch (err) {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      setConfirmRestoreError(err instanceof Error ? err.message : 'Invalid JSON — paste the complete backup, then tap Restore again.');
    } finally {
      setRestoring(false);
    }
  };

  const handleOpenWipeDialog = () => {
    setWipeInput('');
    setConfirmWipe(true);
  };

  const handleCancelWipe = useCallback(() => {
    if (wiping) return;
    setConfirmWipe(false);
    setWipeInput('');
  }, [wiping]);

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
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      Alert.alert('Wipe Failed', err instanceof Error ? err.message : 'Could not wipe local data.');
    } finally {
      setWiping(false);
    }
  };

  // Hardware Back dismisses only the top dialog, and never while a
  // destructive commit is in flight; with no dialog open it falls through
  // to the host screen's own back handling. Precedence lives in
  // dialogDismissOrder so it cannot drift from the render stack.
  const handleDismissTopDialog = useCallback((): boolean => {
    const decision = dialogDismissDecision({
      aboutSheet: showAboutSheet,
      restoreSheet: showRestoreSheet,
      exportSheet: showExportSheet,
      confirmRestore,
      confirmWipe,
      licenses: showLicenses,
      privacyPolicy: showPrivacyPolicy,
      confirmSmsDisclosure,
      restoring,
      wiping,
      csvBusy,
      biometricBusy,
    });
    if (decision.action === 'passThrough') return false;
    if (decision.action === 'consume') return true;
    switch (decision.dialog) {
      case 'confirmRestore':
        handleCancelRestore();
        break;
      case 'confirmWipe':
        handleCancelWipe();
        break;
      case 'aboutSheet':
        setShowAboutSheet(false);
        break;
      case 'restoreSheet':
        setShowRestoreSheet(false);
        break;
      case 'exportSheet':
        setShowExportSheet(false);
        break;
      case 'licenses':
        setShowLicenses(false);
        break;
      case 'privacyPolicy':
        setShowPrivacyPolicy(false);
        break;
      case 'confirmSmsDisclosure':
        setConfirmSmsDisclosure(false);
        break;
    }
    return true;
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
    setBiometricBusy(true);
    try {
      if (next) {
        const available = await canUseBiometrics();
        if (!available) {
          if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
          Alert.alert(
            'Biometrics Unavailable',
            'No biometrics are available or enrolled on this device — enrol in your device settings, then turn this on again.'
          );
          return;
        }
        const res = await enableBiometricLock();
        if (res.ok) {
          if (hapticsEnabled) Haptics.selectionAsync();
          configureExpansion(true);
          setBiometricEnabled(true);
        } else {
          if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
        }
      } else {
        await disableBiometricLock();
        if (hapticsEnabled) Haptics.selectionAsync();
        configureExpansion(false);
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
    try {
      const picked = await pickCsvText();
      if (!picked) return;
      const { text, name } = picked;
      setCsvText(text);
      setCsvRejectedRows([]);
      setCsvRejectedSource(text);
      setCsvPendingFixedRows([]);
      setCsvStatus(null);
      setCsvError(null);
      setCsvCopyFeedback(null);
      setCsvPickedFileName(name);
      setCsvFixLine(null);
      setCsvFixDraft('');
    } catch (err) {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      setCsvError(err instanceof Error ? err.message : 'Could not read that file — choose the CSV file again, or paste its rows instead.');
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
    const isPreImport = csvText.trim().length > 0;
    const before = isPreImport ? null : parseTransactionsCsv(csvRejectedSourceSnapshot);
    const { fixed, result } = applyRowFixAndReparse(csvRejectedSourceSnapshot, csvFixLine, csvFixDraft);
    setCsvRejectedSource(fixed);
    setCsvRejectedRows(result.errors);
    setCsvError(null);
    setCsvCopyFeedback(null);
    // Post-import: csvText was cleared after the first import, so the
    // fixed source alone is not importable. Queue exactly the rows this
    // fix made valid for the Import fixed rows CTA — re-importing the
    // whole fixed parse would duplicate the already-imported rows.
    const newlyFixed = before ? newlyValidRowsAfterFix(before, result) : [];
    if (newlyFixed.length > 0) {
      setCsvPendingFixedRows((prev) => [...prev, ...newlyFixed]);
    }
    // One status announcement for both branches (a11y F2): pre-import the
    // preview memo re-parses csvText and Import covers the fixed rows.
    setCsvStatus(
      isPreImport
        ? result.errors.length > 0
          ? `Row fixed. ${result.errors.length} rejected row${result.errors.length === 1 ? '' : 's'} remain — tap Import to import.`
          : 'All rejected rows now parse — tap Import to import.'
        : newlyFixed.length > 0
          ? `Row fixed. ${newlyFixed.length} fixed row${newlyFixed.length === 1 ? '' : 's'} ready — tap Import fixed rows.`
          : result.errors.length > 0
            ? `Row fixed. ${result.errors.length} rejected row${result.errors.length === 1 ? '' : 's'} remain.`
            : 'All rejected rows now parse.'
    );
    if (isPreImport) {
      setCsvText(fixed);
    }
    setCsvFixLine(null);
    setCsvFixDraft('');
  };

  return (
    <>
      <View style={browseHidden ? styles.browseHidden : undefined}>
                            <SettingsSection
                title="ON-DEVICE CAPTURE"
                headerOnLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('capture', y))}
              >
                {supportsOnDeviceCapture ? (
                <>
                  <SettingsRow
                    ref={(node) => onRegisterRowRef?.('notification-listener', node)}
                    icon={<Bell size={18} color={theme.ink2} weight="regular" />}
                    title="Notification Listener"
                    value={!listenerActive ? 'Off' : listenerBound ? 'Active' : 'Reconnecting…'}
                    valueColor={listenerActive && listenerBound ? theme.accent : theme.ink3}
                    chevron
                    onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('notification-listener', y))}
                    onPress={() => {
                      KharchaEngine.openNotificationListenerSettings();
                    }}
                    accessibilityLabel={`Notification Listener, ${
                      listenerActive ? (listenerBound ? 'Active' : 'Reconnecting') : 'Off'
                    }`}
                    highlighted={highlightedRowId === 'notification-listener'}
                  />
                  <Text style={[styles.troubleText, { color: theme.ink3 }]}>
                    Toggle greyed out? On Android 13+ with a sideloaded install: try enabling once,
                    then App info → ⋮ → Allow restricted settings, then come back here.
                  </Text>
                </>
                ) : (
                  <Text style={[styles.troubleText, { color: theme.ink3 }]}>
                    Automatic SMS and notification capture is available on Android only. On this
                    device, add transactions manually or import a CSV or statement.
                  </Text>
                )}

                {supportsOnDeviceCapture ? (
                <>
                <SettingsRow
                  ref={(node) => {
                    smsDisclosureTriggerRef.current = node;
                    onRegisterRowRef?.('scan-30d-sms', node);
                  }}
                  icon={<MagnifyingGlass size={18} color={theme.ink2} weight="regular" />}
                  title={scanning ? 'Scanning SMS…' : 'Scan SMS inbox'}
                  value={scanResult ?? undefined}
                  valueColor={theme.accent}
                  valueLiveRegionPolite
                  chevron
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('scan-30d-sms', y))}
                  onPress={handleScanSms}
                  disabled={scanning}
                  accessibilityLabel={scanResult ? `Scan SMS inbox, ${scanResult}` : 'Scan SMS inbox'}
                  accessibilityState={{ disabled: scanning, busy: scanning }}
                  highlighted={highlightedRowId === 'scan-30d-sms'}
                />
                {scanning ? (
                  <PressableScale
                    onPress={() => KharchaEngine.cancelSmsScan()}
                    accessibilityRole="button"
                    accessibilityLabel="Cancel SMS scan"
                    style={[styles.scanCancelBtn, { borderColor: theme.hairline, backgroundColor: theme.surface2 }]}
                  >
                    <Text style={[Type.meta, { color: theme.ink2 }]}>Cancel scan</Text>
                  </PressableScale>
                ) : null}
                {scanning && scanProgressExamined > 0 ? (
                  <Text style={[Type.meta, { paddingHorizontal: Space[4], paddingBottom: Space[3], color: theme.ink3 }]}>{`Checked ${scanProgressExamined} messages…`}</Text>
                ) : null}
                </>
                ) : null}

                <SettingsRow
                  icon={<ChatText size={18} color={theme.ink2} weight="regular" />}
                  title="Unrecognized messages"
                  chevron
                  onPress={() => {
                    setShowUnrecognizedSms(true);
                  }}
                  accessibilityLabel="Unrecognized messages"
                />

                <SettingsRow
                  icon={<Receipt size={18} color={theme.ink2} weight="regular" />}
                  title="Review inbox"
                  subtitle="Balance checks, unsure entries and unrecognized messages"
                  chevron
                  onPress={() => {
                    router.push('/review-inbox' as Parameters<typeof router.push>[0]);
                  }}
                  accessibilityLabel="Review inbox, balance checks, unsure entries and unrecognized messages"
                />

                <SettingsRow
                  icon={<Heartbeat size={18} color={theme.ink2} weight="regular" />}
                  title="SMS check-up"
                  chevron
                  onPress={() => {
                    router.push('/settings-sms-checkup' as Parameters<typeof router.push>[0]);
                  }}
                  accessibilityLabel="SMS check-up"
                />

                <SettingsRow
                  icon={<ShieldCheck size={18} color={theme.ink2} weight="regular" />}
                  title="Capture status"
                  chevron
                  onPress={() => {
                    router.push('/settings-tracking' as Parameters<typeof router.push>[0]);
                  }}
                  accessibilityLabel="Capture status"
                />

                <SettingsRow
                  icon={<FunnelSimple size={18} color={theme.ink2} weight="regular" />}
                  title="Smart rules"
                  chevron
                  onPress={() => {
                    router.push('/rules' as Parameters<typeof router.push>[0]);
                  }}
                  accessibilityLabel="Smart rules"
                />
              </SettingsSection>
<Text style={[Type.caption, styles.trustNote, { color: theme.ink3 }]}>
                100% on-device · only leaves your phone if you export
              </Text>

                            <SettingsSection
                title="PREFERENCES"
                headerOnLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('preferences', y))}
                cardOnLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('preferences-card', y))}
              >
                <SettingsRow
                  ref={(node) => onRegisterRowRef?.('monthly-budget', node)}
                  icon={<Wallet size={18} color={theme.ink2} weight="regular" />}
                  title="Monthly Budget"
                  value={stealth ? '••••' : formatPaise(monthlyLimitPaise)}
                  valueColor={theme.ink2}
                  chevron
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('monthly-budget', y))}
                  onPress={() => {
                    onOpenBudget();
                  }}
                  accessibilityLabel={`Monthly Budget, ${stealth ? 'hidden' : formatPaise(monthlyLimitPaise)}`}
                  highlighted={highlightedRowId === 'monthly-budget'}
                />

                {renderAppearance}

                <SettingsRow
                  ref={(node) => onRegisterRowRef?.('stealth-mode', node)}
                  icon={
                    stealth ? (
                      <EyeSlash size={18} color={theme.ink2} weight="regular" />
                    ) : (
                      <Eye size={18} color={theme.ink2} weight="regular" />
                    )
                  }
                  title="Stealth Mode"
                  toggle
                  checked={stealth}
                  switchAccessibilityLabel="Stealth Mode"
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('stealth-mode', y))}
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    toggleStealth();
                  }}
                  accessibilityLabel="Stealth Mode"
                  highlighted={highlightedRowId === 'stealth-mode'}
                />

                <SettingsRow
                  ref={(node) => onRegisterRowRef?.('haptic-feedback', node)}
                  icon={<Vibrate size={18} color={theme.ink2} weight="regular" />}
                  title="Haptic Feedback"
                  toggle
                  checked={hapticsEnabled}
                  switchAccessibilityLabel="Haptic Feedback"
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('haptic-feedback', y))}
                  onPress={() => {
                    const nextHapticsEnabled = !hapticsEnabled;
                    if (nextHapticsEnabled) Haptics.selectionAsync();
                    toggleHaptics();
                  }}
                  accessibilityLabel="Haptic Feedback"
                  highlighted={highlightedRowId === 'haptic-feedback'}
                />

                <>
                <SettingsRow
                  ref={(node) => onRegisterRowRef?.('biometric-app-lock', node)}
                  icon={<Lock size={18} color={theme.ink2} weight="regular" />}
                  title="Biometric App Lock"
                  toggle
                  checked={biometricEnabled}
                  switchAccessibilityLabel="Biometric App Lock"
                  switchDisabled={biometricBusy}
                  switchBusy={biometricBusy}
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('biometric-app-lock', y))}
                  onPress={() => handleToggleBiometric(!biometricEnabled)}
                  accessibilityLabel="Biometric App Lock"
                  disabled={biometricBusy}
                  highlighted={highlightedRowId === 'biometric-app-lock'}
                />
                {renderAfterBiometric}
                </>
              </SettingsSection>
{renderAfterPreferences}

                            <SettingsSection
                title="DATA"
                headerOnLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('data', y))}
              >
                <SettingsRow
                  ref={(node) => {
                    exportSheetTriggerRef.current = node;
                    onRegisterRowRef?.('data-export', node);
                  }}
                  icon={<Export size={18} color={theme.ink2} weight="regular" />}
                  title="Export / backup"
                  value={`${transactionCount} transaction${transactionCount === 1 ? '' : 's'}`}
                  chevron
                  onPress={() => {
                    setShowExportSheet(true);
                  }}
                  accessibilityLabel={`Export / backup, ${transactionCount} row${transactionCount === 1 ? '' : 's'}`}
                  accessibilityHint="Choose CSV export, plain JSON backup or encrypted backup"
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('data-export', y))}
                  highlighted={highlightedRowId === 'data-export'}
                />

                <SettingsRow
                  ref={(node) => {
                    restoreSheetTriggerRef.current = node;
                    onRegisterRowRef?.('data-restore', node);
                  }}
                  icon={<ArrowCounterClockwise size={18} color={theme.ink2} weight="regular" />}
                  title="Restore / import"
                  chevron
                  onPress={() => {
                    setShowRestoreSheet(true);
                  }}
                  accessibilityLabel="Restore / import"
                  accessibilityHint="Restore an encrypted or plain backup, or import CSV"
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('data-restore', y))}
                  highlighted={highlightedRowId === 'data-restore'}
                />

                <SettingsRow
                  ref={(node) => {
                    privacyTriggerRef.current = node;
                    onRegisterRowRef?.('data-privacy', node);
                  }}
                  icon={<ShieldCheck size={18} color={theme.ink2} weight="regular" />}
                  title="Privacy & Data Policy"
                  chevron
                  onPress={() => {
                    setShowPrivacyPolicy(true);
                  }}
                  accessibilityLabel="Privacy and Data Policy"
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('data-privacy', y))}
                  highlighted={highlightedRowId === 'data-privacy'}
                />
              </SettingsSection>
{renderAfterData}
                            <SettingsSection
                title="ABOUT"
                onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('about', y))}
              >
                <SettingsRow
                  ref={(node) => {
                    aboutTriggerRef.current = node;
                    onRegisterRowRef?.('about', node);
                  }}
                  icon={<Info size={18} color={theme.ink2} weight="regular" />}
                  title="About Kharcha"
                  chevron
                  onPress={() => {
                    setShowAboutSheet(true);
                  }}
                  accessibilityLabel="About Kharcha"
                  highlighted={highlightedRowId === 'about'}
                />
              </SettingsSection>
              <SettingsSection
                title="Danger zone"
                onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('danger-zone', y))}
              >
                <>
                  <Text style={[styles.troubleText, { color: theme.ink3 }]}>
                    Deletes all local transactions. Cannot be undone.
                  </Text>
                  <SettingsRow
                    ref={(node) => {
                      wipeTriggerRef.current = node;
                      onRegisterRowRef?.('wipe-local-data', node);
                    }}
                    icon={<Trash size={18} color={theme.spendOver} weight="regular" />}
                    title="Wipe Local Data"
                    titleColor={theme.spendOver}
                    chevron
                    chevronColor={theme.spendOver}
                    onPress={handleOpenWipeDialog}
                    accessibilityLabel="Wipe Local Data"
                    onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('wipe-local-data', y))}
                    highlighted={highlightedRowId === 'wipe-local-data'}
                  />
                </>
              </SettingsSection>
</View>

          {confirmSmsDisclosure && (
          <Dialog visible={confirmSmsDisclosure} onRequestClose={() => setConfirmSmsDisclosure(false)} dismissAccessibilityLabel="Dismiss SMS disclosure" title="SMS Access Disclosure" restoreFocusTo={smsDisclosureTriggerRef}>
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
          </Dialog>
          )}

          <UnrecognizedSmsModal
            visible={showUnrecognizedSms}
            onClose={() => setShowUnrecognizedSms(false)}
            theme={theme}
          />

          {/* Non-reactive read (L2): sections subscribes only to the count;
              ExportDialog needs the current array and mounts only when open. */}
          {showExport && (
          <ExportDialog
            visible={showExport}
            transactions={useKharchaStore.getState().transactions}
            onClose={() => setShowExport(false)}
            restoreFocusTo={exportSheetTriggerRef}
          />
          )}

          {encryptedMode !== null && (
          <EncryptedBackupSheet
            visible={encryptedMode !== null}
            mode={encryptedMode ?? 'export'}
            onClose={() => setEncryptedMode(null)}
            restoreFocusTo={encryptedMode === 'export' ? exportSheetTriggerRef : restoreSheetTriggerRef}
          />
          )}

          {showPrivacyPolicy && (
          <Dialog visible={showPrivacyPolicy} onRequestClose={() => setShowPrivacyPolicy(false)} dismissAccessibilityLabel="Dismiss privacy policy" title="Privacy &amp; Data Policy" restoreFocusTo={privacyTriggerRef}>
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
          </Dialog>
          )}

          {showLicenses && (
          <Dialog visible={showLicenses} onRequestClose={() => setShowLicenses(false)} dismissAccessibilityLabel="Dismiss open-source licenses" title="Open-Source Licenses" restoreFocusTo={aboutTriggerRef}>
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
          </Dialog>
          )}

          {confirmWipe && (
          <Dialog visible={confirmWipe} onRequestClose={handleCancelWipe} dismissAccessibilityLabel="Dismiss wipe confirmation" destructive title="Wipe Local Data?" restoreFocusTo={wipeTriggerRef}>
                <Text style={[styles.wipeDialogBody, { color: theme.ink2 }]}>
                  This will permanently delete all {transactionCount}{' '}
                  {transactionCount === 1 ? 'transaction' : 'transactions'} stored on this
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
                    style={[styles.wipeActionBtn, { backgroundColor: theme.surface3 }]}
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
                      {
                        backgroundColor:
                          wipeInput !== 'DELETE' || wiping ? theme.surface3 : theme.spendOver,
                      },
                    ]}
                  >
                    <Text
                      style={[
                        styles.wipeActionText,
                        {
                          color:
                            wipeInput !== 'DELETE' || wiping ? theme.ink : theme.spendOverInk,
                        },
                      ]}
                    >
                      {wiping ? 'Wiping…' : 'Wipe Everything'}
                    </Text>
                  </PressableScale>
                </View>
                {wipeInput !== 'DELETE' && !wiping ? (
                  <Text style={[Type.rowSub, styles.disabledHint, { color: theme.ink3 }]}>
                    Type DELETE above to enable
                  </Text>
                ) : null}
          </Dialog>
          )}
          {confirmRestore && (
          <Dialog visible={confirmRestore} onRequestClose={handleCancelRestore} dismissAccessibilityLabel="Dismiss restore confirmation" title={transactionCount === 0 ? 'Restore Ledger?' : 'Replace Ledger?'} restoreFocusTo={confirmRestoreTriggerRef}>
                <Text style={[styles.wipeDialogBody, { color: theme.ink2 }]}>
                  {restoreBackupCount !== null
                    ? `This backup contains ${restoreBackupCount} transaction ${
                        restoreBackupCount === 1 ? 'entry' : 'entries'
                      }. Valid entries replace the current ${transactionCount} ${
                        transactionCount === 1 ? 'transaction' : 'transactions'
                      }; invalid entries are skipped. Matching settings in the backup are restored.`
                    : 'This backup could not be read — go back, check the backup, then try again.'}
                </Text>

                <PressableScale
                  onPress={handleBackupJson}
                  disabled={restoring}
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

                {confirmRestoreError && (
                  <Text
                    accessibilityLiveRegion="polite"
                    style={[Type.value, { color: theme.spendOver }]}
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
                    style={[styles.wipeActionBtn, { backgroundColor: theme.surface3 }]}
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
                      {
                        backgroundColor:
                          restoring || restoreBackupCount === null ? theme.surface3 : theme.spendOver,
                      },
                    ]}
                  >
                    <Text
                      style={[
                        styles.wipeActionText,
                        {
                          color:
                            restoring || restoreBackupCount === null
                              ? theme.ink
                              : theme.spendOverInk,
                        },
                      ]}
                    >
                      {restoring ? 'Restoring…' : transactionCount === 0 ? 'Restore backup' : 'Replace ledger'}
                    </Text>
                  </PressableScale>
                </View>
                {restoreBackupCount === null && !restoring ? (
                  <Text style={[Type.rowSub, styles.disabledHint, { color: theme.ink3 }]}>
                    Backup could not be read
                  </Text>
                ) : null}
          </Dialog>
          )}

          {showExportSheet && (
          <Dialog visible={showExportSheet} onRequestClose={() => setShowExportSheet(false)} dismissAccessibilityLabel="Dismiss export options" title="Export / backup" restoreFocusTo={exportSheetTriggerRef}>
                <ScrollView overScrollMode="never" style={styles.licensesScroll} showsVerticalScrollIndicator={false}>
                  <PressableScale
                    onPress={() => {
                      setShowExportSheet(false);
                      handleExportCsv();
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={`Export transactions, ${transactionCount} transaction${transactionCount === 1 ? '' : 's'}`}
                    pressFeedback="tint"
                    tintColor={theme.accentTint}
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <Export size={18} color={theme.ink2} weight="regular" />
                      <Text numberOfLines={1} ellipsizeMode="tail" style={[Type.rowTitle, { color: theme.ink }]}>Export transactions</Text>
                    </View>
                    <View style={styles.rowRight}>
                      <Text numberOfLines={1} ellipsizeMode="tail" style={[Type.value, { color: theme.ink3, flexShrink: 1 }]}>{transactionCount} transaction{transactionCount === 1 ? '' : 's'}</Text>
                      <View style={styles.rowChevron}>
                        <CaretRight size={15} color={theme.ink3} weight="bold" />
                      </View>
                    </View>
                  </PressableScale>

                  <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                  <PressableScale
                    onPress={() => {
                      setShowExportSheet(false);
                      void handleBackupJson();
                    }}
                    accessibilityRole="button"
                    accessibilityLabel={`Backup JSON, ${transactionCount} transaction${transactionCount === 1 ? '' : 's'}`}
                    pressFeedback="tint"
                    tintColor={theme.accentTint}
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <Export size={18} color={theme.ink2} weight="regular" />
                      <Text numberOfLines={1} ellipsizeMode="tail" style={[Type.rowTitle, { color: theme.ink }]}>Backup JSON</Text>
                    </View>
                    <View style={styles.rowRight}>
                      <Text numberOfLines={1} ellipsizeMode="tail" style={[Type.value, { color: theme.ink3, flexShrink: 1 }]}>{transactionCount} transaction{transactionCount === 1 ? '' : 's'}</Text>
                      <View style={styles.rowChevron}>
                        <CaretRight size={15} color={theme.ink3} weight="bold" />
                      </View>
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
                    pressFeedback="tint"
                    tintColor={theme.accentTint}
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <Lock size={18} color={theme.ink2} weight="regular" />
                      <Text numberOfLines={1} ellipsizeMode="tail" style={[Type.rowTitle, { color: theme.ink }]}>Export encrypted backup</Text>
                    </View>
                    <View style={styles.rowChevron}>
                      <CaretRight size={15} color={theme.ink3} weight="bold" />
                    </View>
                  </PressableScale>
                </ScrollView>
                <PressableScale
                  onPress={() => {
                    setShowExportSheet(false);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Close export options"
                  style={[styles.wipeActionBtn, { backgroundColor: theme.surface3, flex: 0, width: '100%' }]}
                >
                  <Text style={[styles.wipeActionText, { color: theme.ink }]}>Close</Text>
                </PressableScale>
          </Dialog>
          )}

          {showRestoreSheet && (
          <Dialog visible={showRestoreSheet} onRequestClose={() => setShowRestoreSheet(false)} dismissAccessibilityLabel="Dismiss restore options" title="Restore / import" restoreFocusTo={restoreSheetTriggerRef}>
                <ScrollView overScrollMode="never" style={styles.licensesScroll} showsVerticalScrollIndicator={false}>
                  <PressableScale
                    onPress={() => {
                      setShowRestoreSheet(false);
                      setEncryptedMode('import');
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Restore encrypted backup"
                    pressFeedback="tint"
                    tintColor={theme.accentTint}
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <Lock size={18} color={theme.ink2} weight="regular" />
                      <Text style={[Type.rowTitle, { color: theme.ink }]}>Restore encrypted backup</Text>
                    </View>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </PressableScale>

                  <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                  <PressableScale
                    onPress={() => {
                      if (hapticsEnabled) Haptics.selectionAsync();
                      configureExpansion(!showRestore);
                      setShowRestore((v) => !v);
                      setRestoreStatus(null);
                      setRestoreError(null);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Restore JSON"
                    accessibilityState={{ expanded: showRestore }}
                    pressFeedback="tint"
                    tintColor={theme.accentTint}
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <ArrowCounterClockwise size={18} color={theme.ink2} weight="regular" />
                      <Text style={[Type.rowTitle, { color: theme.ink }]}>Restore JSON</Text>
                    </View>
                    <ExpandingCaret expanded={showRestore} color={theme.ink3} />
                  </PressableScale>

                  {showRestore && (
                  <View style={[styles.restoreBox, { borderTopColor: theme.hairline }]}>
                    <PressableScale
                      onPress={handlePickRestoreFile}
                      disabled={restoring}
                      accessibilityRole="button"
                      accessibilityLabel="Choose backup JSON file"
                      accessibilityState={{ disabled: restoring }}
                      style={[
                        styles.csvChooseFileBtn,
                        {
                          borderColor: theme.hairline,
                          backgroundColor: restoring ? theme.surface3 : theme.surface2,
                          marginBottom: Space[2],
                        },
                      ]}
                    >
                      <Text style={[Type.rowSub, { color: theme.ink }]}>Choose backup JSON file</Text>
                    </PressableScale>
                    {restoreFileName !== null ? (
                      <Text
                        accessibilityLiveRegion="polite"
                        numberOfLines={1}
                        style={[Type.rowSub, { color: theme.ink2, marginBottom: Space[2] }]}
                      >
                        {restoreFileName}
                      </Text>
                    ) : null}
                    <TextInput
                      value={restoreText}
                      onChangeText={(text) => {
                        setRestoreText(text);
                        setRestoreFileName(null);
                      }}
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
                            style={[Type.value, { color: theme.accent }]}
                          >
                            {restoreStatus}
                          </Text>
                        )}
                        {restoreError && (
                          <Text
                            accessibilityLiveRegion="polite"
                            style={[Type.value, { color: theme.spendOver }]}
                          >
                            {restoreError}
                          </Text>
                        )}
                      </View>
                      <PressableScale
                        ref={(node) => {
                          confirmRestoreTriggerRef.current = node;
                        }}
                        onPress={handleOpenRestore}
                        disabled={restoring || restoreText.trim().length === 0}
                        accessibilityRole="button"
                        accessibilityLabel="Restore backup"
                        accessibilityHint={
                          restoreText.trim().length === 0 && !restoring
                            ? 'Choose or paste a backup JSON file to enable restore'
                            : 'Review backup before replacing the ledger'
                        }
                        accessibilityState={{
                          disabled: restoring || restoreText.trim().length === 0,
                          busy: restoring,
                        }}
                        style={[
                          styles.restoreBtn,
                          {
                            backgroundColor:
                              restoring || restoreText.trim().length === 0
                                ? theme.surface3
                                : theme.accent,
                          },
                        ]}
                      >
                        <Text
                          style={[
                            styles.restoreBtnText,
                            {
                              color:
                                restoring || restoreText.trim().length === 0
                                  ? theme.ink
                                  : theme.accentInk,
                            },
                          ]}
                        >
                          {restoring ? 'Restoring…' : 'Restore'}
                        </Text>
                      </PressableScale>
                    </View>
                    {restoreText.trim().length === 0 && !restoring ? (
                      <Text style={[Type.rowSub, styles.disabledHint, { color: theme.ink3 }]}>
                        Choose or paste a backup JSON file to enable restore
                      </Text>
                    ) : null}
                  </View>
                )}

                  <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                  <PressableScale
                    onPress={() => {
                      if (hapticsEnabled) Haptics.selectionAsync();
                      configureExpansion(!showCsvImport);
                      setShowCsvImport((v) => !v);
                      setCsvStatus(null);
                      setCsvError(null);
                    }}
                    accessibilityRole="button"
                    accessibilityLabel="Import CSV"
                    accessibilityState={{ expanded: showCsvImport }}
                    pressFeedback="tint"
                    tintColor={theme.accentTint}
                    style={[styles.row, styles.sheetMenuRow]}
                  >
                    <View style={styles.rowLeft}>
                      <DownloadSimple size={18} color={theme.ink2} weight="regular" />
                      <Text style={[Type.rowTitle, { color: theme.ink }]}>Import CSV</Text>
                    </View>
                    <ExpandingCaret expanded={showCsvImport} color={theme.ink3} />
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
                        {
                          borderColor: theme.hairline,
                          backgroundColor: csvBusy ? theme.surface3 : theme.surface2,
                        },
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
                        setCsvPendingFixedRows([]);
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
                    {csvPendingFixedRows.length > 0 ? (
                      <PressableScale
                        onPress={handleImportFixedCsv}
                        disabled={csvBusy}
                        accessibilityRole="button"
                        accessibilityLabel={`Import ${csvPendingFixedRows.length} fixed CSV row${csvPendingFixedRows.length === 1 ? '' : 's'}`}
                        accessibilityState={{ disabled: csvBusy, busy: csvBusy }}
                        style={[
                          styles.restoreBtn,
                          styles.csvImportFixedBtn,
                          {
                            backgroundColor: csvBusy ? theme.surface3 : theme.accent,
                          },
                        ]}
                      >
                        <Text
                          style={[
                            styles.restoreBtnText,
                            {
                              color: csvBusy ? theme.ink : theme.accentInk,
                            },
                          ]}
                        >
                          {csvBusy ? 'Importing…' : `Import fixed rows (${csvPendingFixedRows.length})`}
                        </Text>
                      </PressableScale>
                    ) : null}
                    <View style={styles.restoreFooter}>
                      <View style={styles.restoreFeedback}>
                        {csvText.trim().length > 0 && (
                          <Text accessibilityLiveRegion="polite" style={[Type.value, { color: theme.ink2 }]}>
                            {csvPreview.rows.length} valid row{csvPreview.rows.length === 1 ? '' : 's'}
                            {csvPreview.errors.length > 0 ? ` · ${csvPreview.errors.length} error${csvPreview.errors.length === 1 ? '' : 's'}` : ''}
                          </Text>
                        )}
                        {csvStatus && (
                          <Text
                            accessibilityLiveRegion="polite"
                            style={[Type.value, { color: theme.accent }]}
                          >
                            {csvStatus}
                          </Text>
                        )}
                        {csvError && (
                          <Text
                            accessibilityLiveRegion="polite"
                            style={[Type.value, { color: theme.spendOver }]}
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
                                      accessibilityLabel={`Edit row ${error.line} text`}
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
                                        style={[
                                          styles.csvFixBtn,
                                          { backgroundColor: csvBusy ? theme.surface3 : 'transparent' },
                                        ]}
                                      >
                                        <Text
                                          style={[
                                            Type.rowSub,
                                            { color: csvBusy ? theme.ink : theme.accent },
                                          ]}
                                        >
                                          Save fix
                                        </Text>
                                      </PressableScale>
                                      <PressableScale
                                        onPress={() => {
                                          setCsvFixLine(null);
                                          setCsvFixDraft('');
                                        }}
                                        disabled={csvBusy}
                                        accessibilityRole="button"
                                        accessibilityLabel={`Cancel fix for row ${error.line}`}
                                        accessibilityState={{ disabled: csvBusy }}
                                        style={[
                                          styles.csvFixBtn,
                                          { backgroundColor: csvBusy ? theme.surface3 : 'transparent' },
                                        ]}
                                      >
                                        <Text
                                          style={[
                                            Type.rowSub,
                                            { color: csvBusy ? theme.ink : theme.ink2 },
                                          ]}
                                        >
                                          Cancel
                                        </Text>
                                      </PressableScale>
                                    </View>
                                    <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                                      Replaces only this physical line. Saving updates the error
                                      list — then tap Import or Import fixed rows.
                                    </Text>
                                  </View>
                                ) : (
                                  <PressableScale
                                    onPress={() => openCsvRowFix(error.line)}
                                    disabled={csvBusy}
                                    accessibilityRole="button"
                                    accessibilityLabel={`Fix row ${error.line}`}
                                    accessibilityState={{ disabled: csvBusy }}
                                    style={[
                                      styles.csvFixBtn,
                                      { backgroundColor: csvBusy ? theme.surface3 : 'transparent' },
                                    ]}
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
                                  .then(() => {
                                    if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
                                    setCsvCopyFeedback('Error report copied.');
                                  })
                                  .catch(() => {
                                    if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
                                    setCsvCopyFeedback('Could not copy error report.');
                                  });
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
                          {
                            backgroundColor:
                              csvBusy || csvPreview.rows.length === 0
                                ? theme.surface3
                                : theme.accent,
                          },
                        ]}
                      >
                        <Text
                          style={[
                            styles.restoreBtnText,
                            {
                              color:
                                csvBusy || csvPreview.rows.length === 0
                                  ? theme.ink
                                  : theme.accentInk,
                            },
                          ]}
                        >
                          {csvBusy ? 'Importing…' : 'Import'}
                        </Text>
                      </PressableScale>
                    </View>
                    {csvPreview.rows.length === 0 && !csvBusy ? (
                      <Text style={[Type.rowSub, styles.disabledHint, { color: theme.ink3 }]}>
                        Paste valid CSV rows to enable import
                      </Text>
                    ) : null}
                  </View>
                )}
                </ScrollView>
                <PressableScale
                  onPress={() => {
                    setShowRestoreSheet(false);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Close restore options"
                  style={[styles.wipeActionBtn, { backgroundColor: theme.surface3, flex: 0, width: '100%' }]}
                >
                  <Text style={[styles.wipeActionText, { color: theme.ink }]}>Close</Text>
                </PressableScale>
          </Dialog>
          )}

          {showAboutSheet && (
          <Dialog visible={showAboutSheet} onRequestClose={() => setShowAboutSheet(false)} dismissAccessibilityLabel="Dismiss about" title="About Kharcha" restoreFocusTo={aboutTriggerRef}>
<ScrollView overScrollMode="never" style={styles.licensesScroll} showsVerticalScrollIndicator={false}>
                  <ProfileAboutSection
                    theme={theme}
                    listenerEnabled={listenerActive}
                    listenerBound={listenerBound}
                    transactionCount={transactionCount}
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
                    setShowAboutSheet(false);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Close about"
                  style={[styles.wipeActionBtn, { backgroundColor: theme.surface3, flex: 0, width: '100%' }]}
                >
                  <Text style={[styles.wipeActionText, { color: theme.ink }]}>Close</Text>
                </PressableScale>
          </Dialog>
          )}
    </>
  );
});

const styles = StyleSheet.create({
  row: {
    minHeight: 50,
    paddingHorizontal: Space[4],
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: Space[2],
  },
  rowLeft: {
    flex: 1,
    flexShrink: 1,
    minWidth: 0,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingRight: Space[2],
  },
  rowRight: {
    flexShrink: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
  },
  rowChevron: {
    flexShrink: 0,
  },
  troubleText: {
    ...Type.caption,
    paddingHorizontal: Space[4],
    paddingTop: Space[2],
    paddingBottom: Space[3],
  },
  scanCancelBtn: {
    alignSelf: 'flex-start',
    minHeight: 44,
    alignItems: 'center',
    justifyContent: 'center',
    marginHorizontal: Space[4],
    marginBottom: Space[3],
    paddingVertical: Space[2],
    paddingHorizontal: Space[3],
    borderWidth: 1,
    borderRadius: Radius.pill,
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
  },
  divider: {
    height: 1,
    marginLeft: 46,
  },
  trustNote: {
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
  csvImportFixedBtn: { alignSelf: 'flex-end', marginTop: Space[2] },
  csvFixEditor: { marginTop: Space[1], gap: Space[1] },
  csvFixActions: { flexDirection: 'row', gap: Space[2] },
  csvFixBtn: {
    minHeight: 44,
    minWidth: 44,
    justifyContent: 'center',
    paddingHorizontal: Space[2],
    borderRadius: Radius.md,
  },
  disabledHint: {
    marginTop: Space[2],
  },
  csvCopyReportBtn: {
    alignSelf: 'flex-start',
    minHeight: 44,
    justifyContent: 'center',
    paddingVertical: Space[1],
  },
  restoreBtn: {
    minHeight: 48,
    justifyContent: 'center',
    paddingHorizontal: Space[4],
    paddingVertical: Space[2],
    borderRadius: Radius.md,
  },
  restoreBtnText: {
    fontSize: 13,
    fontFamily: AlloFont.bold,
  },
  browseHidden: { display: 'none' },
  sheetMenuRow: { paddingHorizontal: 0 },
  wipeDialogBody: {
    fontSize: 13,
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
    fontFamily: AlloFont.bold,
  },
});
