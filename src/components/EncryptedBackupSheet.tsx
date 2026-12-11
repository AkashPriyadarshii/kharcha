import React, { useState } from 'react';
import {
  ActivityIndicator,
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import * as DocumentPicker from 'expo-document-picker';
import { File, Paths } from 'expo-file-system';
import * as Haptics from 'expo-haptics';
import * as Sharing from 'expo-sharing';
import { X } from 'phosphor-react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../theme/tokens';
import { decryptBackup, encryptBackup } from '../utils/backupCrypto';
import { PressableScale } from './PressableScale';
import { summarizeBackupJson } from '../utils/backupPreview';

export type EncryptedBackupMode = 'export' | 'import';

interface Props {
  visible: boolean;
  mode: EncryptedBackupMode;
  onClose: () => void;
}

const ENCRYPTED_FILENAME = 'kharcha-backup.enc.json';
const EXPORT_SUCCESS_COPY =
  'Encrypted backup saved — keep your passphrase safe, it cannot be recovered.';
// GCM cannot separate a wrong key from tampered bytes (see backupCrypto),
// so the wrong-passphrase copy covers a damaged file too; a file that is
// not even a well-formed envelope gets its own distinct copy.
const WRONG_PASSPHRASE_COPY = 'Wrong passphrase or damaged file — check the passphrase and try again.';
const CORRUPT_COPY = 'This file is not a valid encrypted backup. Choose a kharcha-backup.enc.json file.';
// Backup-reminder presets stored as whole hours (0 = off); changing the
// preset only updates the preference — exports stay manual, as in the store.
const BACKUP_SCHEDULE_OPTIONS: readonly { label: string; hours: number }[] = [
  { label: 'Off', hours: 0 },
  { label: 'Daily', hours: 24 },
  { label: 'Weekly', hours: 168 },
  { label: 'Monthly', hours: 720 },
];
const BACKUP_REMINDER_EXPLAINER = "Exporting stays manual — we'll remind you when a backup is due.";
const BACKUP_DUE_COPY = 'A backup reminder is due — export to complete it.';

/**
 * Passphrase-encrypted backup export/restore.
 *
 * Secret hygiene: the passphrase lives only in component state for this
 * sheet — it is cleared on close, on success, and after a corrupt-file
 * rejection; it is kept only after a wrong-passphrase attempt so the user
 * can fix a typo and retry without retyping. It is never persisted or
 * logged. Decrypted plaintext reaches the store only through the existing
 * restoreFromJson path, after decryptBackup has verified the GCM tag.
 */
export function EncryptedBackupSheet({ visible, mode, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const exportJsonBackup = useKharchaStore((s) => s.exportJsonBackup);
  const markBackupExported = useKharchaStore((s) => s.markBackupExported);
  const restoreFromJson = useKharchaStore((s) => s.restoreFromJson);
  const transactions = useKharchaStore((s) => s.transactions);
  const backupIntervalHours = useKharchaStore((s) => s.backupIntervalHours);
  const backupDue = useKharchaStore((s) => s.backupDue);
  const setBackupIntervalHours = useKharchaStore((s) => s.setBackupIntervalHours);
  const theme = Palette[themeMode];

  const [passphrase, setPassphrase] = useState('');
  const [confirmPassphrase, setConfirmPassphrase] = useState('');
  const [envelopeText, setEnvelopeText] = useState('');
  const [fileName, setFileName] = useState('');
  const [pendingRestore, setPendingRestore] = useState<{ plaintext: string; count: number } | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [status, setStatus] = useState<string | null>(null);

  const clearSecrets = () => {
    setPassphrase('');
    setConfirmPassphrase('');
    setEnvelopeText('');
    setFileName('');
    setPendingRestore(null);
  };

  // Render adjustment (ProfileSettingsSections pattern): reset transient
  // state on the rising edge of `visible`, and drop secrets on close.
  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setPassphrase('');
      setConfirmPassphrase('');
      setEnvelopeText('');
      setFileName('');
      setPendingRestore(null);
      setBusy(false);
      setError(null);
      setStatus(null);
    } else {
      setPassphrase('');
      setConfirmPassphrase('');
      setEnvelopeText('');
      setFileName('');
      setPendingRestore(null);
    }
  }

  const handleClose = () => {
    if (busy) return;
    clearSecrets();
    onClose();
  };

  const handleSelectSchedule = (hours: number) => {
    if (busy || hours === backupIntervalHours) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    setBackupIntervalHours(hours);
  };

  const handleExport = async () => {
    if (busy) return;
    if (passphrase.length === 0) {
      setError('Enter a passphrase first.');
      return;
    }
    if (passphrase !== confirmPassphrase) {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      setError('Passphrases do not match.');
      return;
    }
    if (hapticsEnabled) Haptics.selectionAsync();
    setBusy(true);
    setError(null);
    setStatus(null);
    try {
      // Same plaintext the plain "Backup JSON" row shares: encrypting it
      // here leaves that path untouched.
      const envelope = encryptBackup(exportJsonBackup(), passphrase);
      const file = new File(Paths.cache, ENCRYPTED_FILENAME);
      if (!file.exists) file.create();
      await file.write(envelope);
      if (!(await Sharing.isAvailableAsync())) {
        throw new Error('Sharing is not available on this device.');
      }
      await Sharing.shareAsync(file.uri, {
        mimeType: 'application/json',
        dialogTitle: ENCRYPTED_FILENAME,
      });
      markBackupExported();
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      clearSecrets();
      setStatus(EXPORT_SUCCESS_COPY);
    } catch (err) {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      setError(err instanceof Error ? err.message : 'Could not create the encrypted backup.');
    } finally {
      setBusy(false);
    }
  };

  const handlePickFile = async () => {
    if (busy) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    try {
      const result = await DocumentPicker.getDocumentAsync({
        type: ['application/json', 'text/plain'],
        copyToCacheDirectory: true,
        multiple: false,
      });
      if (result.canceled) return;
      const asset = result.assets[0];
      if (!asset) return;
      let text: string;
      if (Platform.OS === 'web') {
        const response = await fetch(asset.uri);
        if (!response.ok) throw new Error('Could not read that file.');
        text = await response.text();
      } else {
        text = await new File(asset.uri).text();
      }
      setEnvelopeText(text);
      setFileName(asset.name);
      setError(null);
      setStatus(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not read that file.');
    }
  };

  const handleRestore = async () => {
    if (busy || envelopeText.length === 0 || passphrase.length === 0) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    setBusy(true);
    setError(null);
    setStatus(null);
    try {
      const result = decryptBackup(envelopeText, passphrase);
      if (!result.ok) {
        if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
        if (result.error === 'wrong-passphrase') {
          // Keep the passphrase so a typo can be fixed and retried.
          setError(WRONG_PASSPHRASE_COPY);
        } else {
          clearSecrets();
          setError(CORRUPT_COPY);
        }
        return;
      }
      const preview = summarizeBackupJson(result.plaintext);
      if ('error' in preview) {
        if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
        clearSecrets();
        setError(`Decrypted contents are not a valid backup: ${preview.error}`);
        return;
      }
      // Authentication and envelope checks are not enough: require an explicit
      // replacement confirmation before restoring anything. Full row validation
      // remains in restoreFromJson; invalid entries will be reported on confirm.
      setPendingRestore({ plaintext: result.plaintext, count: preview.count });
    } finally {
      setBusy(false);
    }
  };

  const handleCancelPendingRestore = () => {
    if (busy) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    // Cancelling the confirmation drops every secret immediately; the
    // wrong-passphrase decrypt-retry path above intentionally keeps the
    // envelope/passphrase so a typo can be fixed.
    clearSecrets();
    setError(null);
  };

  const handleConfirmRestore = async () => {
    if (busy || !pendingRestore) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    setBusy(true);
    setError(null);
    setStatus(null);
    try {
      const count = await restoreFromJson(pendingRestore.plaintext);
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      clearSecrets();
      setStatus(`Restored ${count} transactions`);
    } catch (err) {
      if (hapticsEnabled) Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      clearSecrets();
      setError(
        err instanceof Error
          ? `Decrypted contents are not a valid backup: ${err.message}`
          : 'Decrypted contents are not a valid backup.',
      );
    } finally {
      setBusy(false);
    }
  };

  const isExport = mode === 'export';
  const primaryDisabled = busy || (isExport ? passphrase.length === 0 : envelopeText.length === 0 || passphrase.length === 0);

  return (
    <Modal
      visible={visible}
      transparent
      animationType="fade"
      statusBarTranslucent
      onRequestClose={handleClose}
    >
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : 'height'}
        style={styles.flex}
      >
        <Pressable
          style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
          accessibilityRole="button"
          accessibilityLabel={isExport ? 'Close encrypted backup export' : 'Close encrypted backup restore'}
          onPress={busy ? undefined : handleClose}
        >
          <Pressable
            style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
            accessibilityRole="none"
            onPress={() => undefined}
          >
            <View style={styles.header}>
              <Text style={[Type.rowTitle, styles.title, { color: theme.ink }]}>
                {isExport ? 'Export encrypted backup' : 'Restore encrypted backup'}
              </Text>
              <PressableScale
                onPress={handleClose}
                disabled={busy}
                accessibilityRole="button"
                accessibilityLabel="Close"
                style={styles.closeBtn}
              >
                <X size={18} color={theme.ink2} weight="regular" />
              </PressableScale>
            </View>

            {isExport ? (
              <Text style={[Type.body, styles.copy, { color: theme.ink2 }]}>
                The backup is encrypted with your passphrase before it leaves the device. If you
                forget the passphrase, this file cannot be recovered — your plain Backup JSON
                export stays available either way.
              </Text>
            ) : (
              <Text style={[Type.body, styles.copy, { color: theme.ink2 }]}>
                Choose a kharcha-backup.enc.json file and enter its passphrase. A verified restore
                replaces your current ledger, like Restore JSON.
              </Text>
            )}

            {isExport ? (
              <>
                <Text style={[Type.meta, styles.sectionLabel, { color: theme.ink3 }]}>
                  REMIND ME TO BACK UP
                </Text>
                <View style={styles.scheduleRow}>
                  {BACKUP_SCHEDULE_OPTIONS.map((option) => {
                    const selected = option.hours === backupIntervalHours;
                    return (
                      <PressableScale
                        key={option.label}
                        onPress={() => handleSelectSchedule(option.hours)}
                        disabled={busy}
                        accessibilityRole="radio"
                        accessibilityLabel={`Backup reminder ${option.label}`}
                        accessibilityState={{ selected, disabled: busy }}
                        style={[
                          styles.scheduleBtn,
                          selected
                            ? { backgroundColor: theme.accent, borderColor: 'transparent' }
                            : { backgroundColor: theme.surface2, borderColor: theme.hairline },
                          busy ? { opacity: 0.5 } : null,
                        ]}
                      >
                        <Text
                          style={[
                            Type.rowTitle,
                            { color: selected ? theme.accentInk : theme.ink },
                          ]}
                        >
                          {option.label}
                        </Text>
                      </PressableScale>
                    );
                  })}
                </View>
                <Text style={[Type.meta, styles.scheduleExplainer, { color: theme.ink3 }]}>
                  {BACKUP_REMINDER_EXPLAINER}
                </Text>
              </>
            ) : null}

            {!isExport ? (
              <>
                <PressableScale
                  onPress={() => void handlePickFile()}
                  disabled={busy}
                  accessibilityRole="button"
                  accessibilityLabel={fileName ? 'Choose a different encrypted backup file' : 'Choose encrypted backup file'}
                  accessibilityState={{ disabled: busy }}
                  hitSlop={8}
                  style={[
                    styles.pickBtn,
                    { backgroundColor: theme.surface2, borderColor: theme.hairline, opacity: busy ? 0.5 : 1 },
                  ]}
                >
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>
                    {fileName ? 'Choose a different file' : 'Choose encrypted backup file'}
                  </Text>
                </PressableScale>
                {fileName ? (
                  <Text style={[Type.meta, styles.fileName, { color: theme.ink3 }]} numberOfLines={1}>
                    {fileName}
                  </Text>
                ) : null}
              </>
            ) : null}

            <Text style={[Type.meta, styles.sectionLabel, { color: theme.ink3 }]}>
              {isExport ? 'NEW PASSPHRASE' : 'PASSPHRASE'}
            </Text>
            <TextInput
              value={passphrase}
              onChangeText={(text) => {
                setPassphrase(text);
                setError(null);
              }}
              placeholder={isExport ? 'Create a passphrase' : 'Enter the backup passphrase'}
              placeholderTextColor={theme.ink3}
              secureTextEntry
              autoCapitalize="none"
              autoCorrect={false}
              autoComplete="off"
              editable={!busy}
              accessibilityLabel={isExport ? 'New passphrase' : 'Backup passphrase'}
              style={[
                styles.input,
                { color: theme.ink, backgroundColor: theme.surface2, borderColor: theme.hairline },
              ]}
            />
            {isExport ? (
              <TextInput
                value={confirmPassphrase}
                onChangeText={(text) => {
                  setConfirmPassphrase(text);
                  setError(null);
                }}
                placeholder="Confirm passphrase"
                placeholderTextColor={theme.ink3}
                secureTextEntry
                autoCapitalize="none"
                autoCorrect={false}
                autoComplete="off"
                editable={!busy}
                accessibilityLabel="Confirm passphrase"
                style={[
                  styles.input,
                  styles.confirmInput,
                  { color: theme.ink, backgroundColor: theme.surface2, borderColor: theme.hairline },
                ]}
              />
            ) : null}

            {error ? (
              <Text style={[Type.meta, styles.error, { color: theme.spendOver }]} accessibilityRole="alert">
                {error}
              </Text>
            ) : null}
            {status ? (
              <Text
                style={[Type.meta, styles.status, { color: theme.accent }]}
                accessibilityLiveRegion="polite"
              >
                {status}
              </Text>
            ) : null}

            {isExport && backupDue ? (
              <Text
                style={[Type.meta, styles.dueNotice, { color: theme.ink2 }]}
                accessibilityLiveRegion="polite"
              >
                {BACKUP_DUE_COPY}
              </Text>
            ) : null}

            <View style={styles.actions}>
              <PressableScale
                onPress={handleClose}
                disabled={busy}
                accessibilityRole="button"
                accessibilityLabel={status ? 'Close encrypted backup' : 'Cancel encrypted backup'}
                style={[
                  styles.actionBtn,
                  { backgroundColor: theme.surface2, borderColor: theme.hairline },
                ]}
              >
                <Text style={[Type.rowTitle, { color: theme.ink }]}>{status ? 'Done' : 'Cancel'}</Text>
              </PressableScale>
              <PressableScale
                onPress={() => void (isExport ? handleExport() : handleRestore())}
                disabled={primaryDisabled}
                accessibilityRole="button"
                accessibilityLabel={isExport ? 'Create encrypted backup' : 'Decrypt encrypted backup'}
                accessibilityState={{ disabled: primaryDisabled, busy }}
                style={[
                  styles.actionBtn,
                  styles.exportBtn,
                  { backgroundColor: theme.accent, opacity: primaryDisabled ? 0.5 : 1 },
                ]}
              >
                {busy ? (
                  <ActivityIndicator color={theme.accentInk} />
                ) : (
                  <Text style={[Type.rowTitle, { color: theme.accentInk }]}>
                    {isExport ? 'Encrypt & share' : 'Decrypt'}
                  </Text>
                )}
              </PressableScale>
            </View>
          </Pressable>
        </Pressable>
      </KeyboardAvoidingView>
      {pendingRestore ? (
        <Modal
          visible
          transparent
          animationType="fade"
          onRequestClose={handleCancelPendingRestore}
        >
          <Pressable
            style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
            accessibilityRole="button"
            accessibilityLabel="Cancel encrypted restore"
            onPress={handleCancelPendingRestore}
            disabled={busy}
          >
            <Pressable
              style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
              accessibilityRole="none"
              onPress={() => undefined}
            >
              <Text accessibilityRole="header" style={[Type.rowTitle, { color: theme.ink }]}>
                Replace ledger?
              </Text>
              <Text style={[Type.body, styles.copy, { color: theme.ink2 }]}>
                {`This backup contains ${pendingRestore.count} transaction ${
                  pendingRestore.count === 1 ? 'entry' : 'entries'
                }. Valid entries replace the current ${transactions.length} ${
                  transactions.length === 1 ? 'transaction' : 'transactions'
                }; invalid entries are skipped. Matching settings in the backup are restored.`}
              </Text>
              <View style={styles.actions}>
                <PressableScale
                  onPress={handleCancelPendingRestore}
                  disabled={busy}
                  accessibilityRole="button"
                  accessibilityLabel="Cancel encrypted restore"
                  style={[styles.actionBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
                >
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>Cancel</Text>
                </PressableScale>
                <PressableScale
                  onPress={() => void handleConfirmRestore()}
                  disabled={busy}
                  accessibilityRole="button"
                  accessibilityLabel="Confirm encrypted restore"
                  accessibilityState={{ disabled: busy, busy }}
                  style={[styles.actionBtn, styles.exportBtn, { backgroundColor: theme.spendOver, opacity: busy ? 0.5 : 1 }]}
                >
                  <Text style={[Type.rowTitle, { color: theme.spendOverInk }]}>
                    {busy ? 'Restoring…' : 'Replace ledger'}
                  </Text>
                </PressableScale>
              </View>
            </Pressable>
          </Pressable>
        </Modal>
      ) : null}
    </Modal>
  );
}

const styles = StyleSheet.create({
  flex: {
    flex: 1,
  },
  backdrop: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    padding: Space[5],
  },
  card: {
    width: '100%',
    maxWidth: 400,
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: Radius.lg,
    padding: Space[5],
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  title: {
    flexShrink: 1,
  },
  closeBtn: {
    padding: Space[1],
  },
  copy: {
    marginTop: Space[2],
  },
  sectionLabel: {
    marginTop: Space[4],
    marginBottom: Space[2],
  },
  pickBtn: {
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: Radius.md,
    paddingVertical: Space[3],
    paddingHorizontal: Space[4],
    marginTop: Space[4],
    alignItems: 'center',
  },
  fileName: {
    marginTop: Space[2],
  },
  input: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    paddingHorizontal: Space[3],
    paddingVertical: Space[2],
    fontSize: 16,
  },
  confirmInput: {
    marginTop: Space[2],
  },
  error: {
    marginTop: Space[3],
  },
  status: {
    marginTop: Space[3],
  },
  scheduleRow: {
    flexDirection: 'row',
    gap: Space[2],
  },
  scheduleBtn: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: Radius.md,
    paddingVertical: Space[3],
  },
  scheduleExplainer: {
    marginTop: Space[2],
  },
  dueNotice: {
    marginTop: Space[3],
  },
  actions: {
    flexDirection: 'row',
    gap: Space[3],
    marginTop: Space[5],
  },
  actionBtn: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: Radius.md,
    paddingVertical: Space[3],
  },
  exportBtn: {
    borderColor: 'transparent',
  },
});
