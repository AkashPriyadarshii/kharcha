import React, { useEffect, useState } from 'react';
import {
  Alert,
  KeyboardAvoidingView,
  Modal,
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
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { Gesture, GestureDetector, GestureHandlerRootView } from 'react-native-gesture-handler';
import Animated, {
  cancelAnimation,
  runOnJS,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import {
  ArrowCounterClockwise,
  Bell,
  CaretRight,
  Export,
  Eye,
  EyeSlash,
  Lock,
  MagnifyingGlass,
  Moon,
  Sun,
  Trash,
  Wallet,
  X,
} from 'phosphor-react-native';
import { KharchaEngine } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../theme/tokens';
import {
  canUseBiometrics,
  disableBiometricLock,
  enableBiometricLock,
} from '../utils/biometric';
import { buildTransactionsCsv } from '../utils/csv';
import { formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
  onOpenBudget: () => void;
}

export function ProfileSettingsModal({ visible, onClose, onOpenBudget }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const biometricEnabled = useKharchaStore((s) => s.biometricEnabled);
  const monthlyLimitPaise = useKharchaStore((s) => s.monthlyLimitPaise);
  const transactions = useKharchaStore((s) => s.transactions);
  const toggleTheme = useKharchaStore((s) => s.toggleTheme);
  const toggleStealth = useKharchaStore((s) => s.toggleStealth);
  const toggleHaptics = useKharchaStore((s) => s.toggleHaptics);
  const setBiometricEnabled = useKharchaStore((s) => s.setBiometricEnabled);
  const drainSms = useKharchaStore((s) => s.drainSms);
  const exportJsonBackup = useKharchaStore((s) => s.exportJsonBackup);
  const restoreFromJson = useKharchaStore((s) => s.restoreFromJson);
  const wipeAllData = useKharchaStore((s) => s.wipeAllData);

  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();
  const switchThumbColor = themeMode === 'dark' ? theme.ink : theme.surface1;

  const [listenerActive, setListenerActive] = useState(false);
  const [scanning, setScanning] = useState(false);
  const [scanResult, setScanResult] = useState<string | null>(null);
  const [showRestore, setShowRestore] = useState(false);
  const [restoreText, setRestoreText] = useState('');
  const [restoreStatus, setRestoreStatus] = useState<string | null>(null);
  const [restoreError, setRestoreError] = useState<string | null>(null);
  const [confirmWipe, setConfirmWipe] = useState(false);
  const translateY = useSharedValue(0);

  useEffect(() => {
    if (!visible) return;
    translateY.value = 0;
    setListenerActive(KharchaEngine.isNotificationListenerEnabled());
    setScanResult(null);
    setShowRestore(false);
    setRestoreText('');
    setRestoreStatus(null);
    setRestoreError(null);
    setConfirmWipe(false);
  }, [visible, translateY]);

  const panGesture = Gesture.Pan()
    .onStart(() => {
      cancelAnimation(translateY);
    })
    .onUpdate((e) => {
      translateY.value = Math.max(0, e.translationY);
    })
    .onEnd((e) => {
      if (e.translationY > 90 || e.velocityY > 600) {
        if (reduced) {
          translateY.value = 400;
          runOnJS(onClose)();
        } else {
          translateY.value = withTiming(400, { duration: 160 }, (done) => {
            if (done) runOnJS(onClose)();
          });
        }
      } else if (reduced) {
        translateY.value = 0;
      } else {
        translateY.value = withSpring(0, { damping: 20, stiffness: 260 });
      }
    });

  const sheetAnimStyle = useAnimatedStyle(() => ({
    transform: [{ translateY: translateY.value }],
  }));

  const handleScanSms = async () => {
    if (scanning) return;
    Haptics.selectionAsync();
    setScanning(true);
    setScanResult(null);
    try {
      const count = await drainSms();
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      setScanResult(count > 0 ? `Imported ${count} new` : 'Up to date');
    } finally {
      setScanning(false);
    }
  };

  const handleExportCsv = async () => {
    Haptics.selectionAsync();
    const csv = buildTransactionsCsv(transactions);
    await Share.share({
      message: csv,
      title: 'kharcha-export.csv',
    });
  };

  const handleBackupJson = async () => {
    Haptics.selectionAsync();
    const json = exportJsonBackup();
    await Share.share({
      message: json,
      title: 'kharcha-backup.json',
    });
  };

  const handleRestoreJson = () => {
    Haptics.selectionAsync();
    setRestoreStatus(null);
    setRestoreError(null);
    try {
      const count = restoreFromJson(restoreText);
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      setRestoreStatus(`Restored ${count} transactions`);
      setRestoreText('');
    } catch (err) {
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
      setRestoreError(err instanceof Error ? err.message : 'Invalid JSON');
    }
  };

  const handleWipeData = async () => {
    if (!confirmWipe) {
      Haptics.selectionAsync();
      setConfirmWipe(true);
      return;
    }
    Haptics.notificationAsync(Haptics.NotificationFeedbackType.Warning);
    await wipeAllData();
    setConfirmWipe(false);
    onClose();
  };

  const handleToggleBiometric = async (next: boolean) => {
    Haptics.selectionAsync();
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
  };

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType={reduced ? 'none' : 'slide'}
      onRequestClose={onClose}
    >
      <GestureHandlerRootView style={styles.flex}>
        <KeyboardAvoidingView
          behavior={Platform.OS === 'ios' ? 'padding' : undefined}
          style={styles.backdropWrap}
        >
          <Pressable
            style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
            onPress={onClose}
          />
          <Animated.View
            style={[
              styles.sheet,
              {
                backgroundColor: theme.surface2,
                borderColor: theme.hairlineStrong,
                borderTopColor: theme.specularTop,
                paddingBottom: Math.max(insets.bottom, 16) + Space[4],
              },
              sheetAnimStyle,
            ]}
          >
            <GestureDetector gesture={panGesture}>
              <View>
                <View style={[styles.grabber, { backgroundColor: theme.hairlineStrong }]} />
                <View style={styles.header}>
                  <Text
                    accessibilityRole="header"
                    style={[Type.sectionTitle, { color: theme.ink, fontSize: 16 }]}
                  >
                    Settings
                  </Text>
                  <PressableScale
                    onPress={onClose}
                    accessibilityLabel="Close settings"
                    accessibilityRole="button"
                    style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
                  >
                    <X size={18} color={theme.ink2} weight="bold" />
                  </PressableScale>
                </View>
              </View>
            </GestureDetector>

            <ScrollView
              keyboardShouldPersistTaps="handled"
              showsVerticalScrollIndicator={false}
              contentContainerStyle={styles.scrollContent}
            >
              <Text accessibilityRole="header" style={[styles.groupLabel, { color: theme.ink3 }]}>
                ON-DEVICE CAPTURE
              </Text>
              <View style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                <PressableScale
                  onPress={() => {
                    Haptics.selectionAsync();
                    KharchaEngine.openNotificationListenerSettings();
                  }}
                  accessibilityRole="button"
                  accessibilityLabel={`Notification Listener, ${listenerActive ? 'Active' : 'Off'}`}
                  style={styles.row}
                >
                  <View style={styles.rowLeft}>
                    <Bell size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Notification Listener</Text>
                  </View>
                  <View style={styles.rowRight}>
                    <Text
                      style={[
                        styles.statusText,
                        { color: listenerActive ? theme.accent : theme.ink3 },
                      ]}
                    >
                      {listenerActive ? 'Active' : 'Off'}
                    </Text>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onPress={handleScanSms}
                  disabled={scanning}
                  accessibilityRole="button"
                  accessibilityLabel="Scan 30d SMS"
                  accessibilityState={{ disabled: scanning }}
                  style={styles.row}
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
              </View>
              <Text style={[styles.trustNote, { color: theme.ink3 }]}>
                100% on-device · never leaves your phone
              </Text>

              <Text accessibilityRole="header" style={[styles.groupLabel, { color: theme.ink3 }]}>
                PREFERENCES
              </Text>
              <View style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                <PressableScale
                  onPress={() => {
                    Haptics.selectionAsync();
                    onClose();
                    onOpenBudget();
                  }}
                  accessibilityRole="button"
                  accessibilityLabel={`Monthly Budget, ${stealth ? 'hidden' : formatPaise(monthlyLimitPaise)}`}
                  style={styles.row}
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

                <View style={styles.row}>
                  <View style={styles.rowLeft}>
                    {themeMode === 'dark' ? (
                      <Moon size={18} color={theme.ink2} weight="regular" />
                    ) : (
                      <Sun size={18} color={theme.ink2} weight="regular" />
                    )}
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Appearance</Text>
                  </View>
                  <View style={styles.rowRight}>
                    <Text style={[styles.statusText, { color: theme.ink3 }]}>
                      {themeMode === 'dark' ? 'Dark' : 'Light'}
                    </Text>
                    <Switch
                      value={themeMode === 'dark'}
                      onValueChange={() => {
                        Haptics.selectionAsync();
                        toggleTheme();
                      }}
                      accessibilityLabel="Dark appearance"
                      trackColor={{ false: theme.surface3, true: theme.accent }}
                      thumbColor={switchThumbColor}
                    />
                  </View>
                </View>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <View style={styles.row}>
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
                      Haptics.selectionAsync();
                      toggleStealth();
                    }}
                    accessibilityLabel="Stealth Mode"
                    trackColor={{ false: theme.surface3, true: theme.accent }}
                    thumbColor={switchThumbColor}
                  />
                </View>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <View style={styles.row}>
                  <View style={styles.rowLeft}>
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Haptic Feedback</Text>
                  </View>
                  <Switch
                    value={hapticsEnabled}
                    onValueChange={() => {
                      if (!hapticsEnabled) Haptics.selectionAsync();
                      toggleHaptics();
                    }}
                    accessibilityLabel="Haptic Feedback"
                    trackColor={{ false: theme.surface3, true: theme.accent }}
                    thumbColor={switchThumbColor}
                  />
                </View>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <View style={styles.row}>
                  <View style={styles.rowLeft}>
                    <Lock size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Biometric App Lock</Text>
                  </View>
                  <Switch
                    value={biometricEnabled}
                    onValueChange={handleToggleBiometric}
                    accessibilityLabel="Biometric App Lock"
                    trackColor={{ false: theme.surface3, true: theme.accent }}
                    thumbColor={switchThumbColor}
                  />
                </View>
              </View>

              <Text accessibilityRole="header" style={[styles.groupLabel, { color: theme.ink3 }]}>
                DATA
              </Text>
              <View style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                <PressableScale
                  onPress={handleExportCsv}
                  accessibilityRole="button"
                  accessibilityLabel={`Export CSV, ${transactions.length} rows`}
                  style={styles.row}
                >
                  <View style={styles.rowLeft}>
                    <Export size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Export CSV</Text>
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
                  onPress={handleBackupJson}
                  accessibilityRole="button"
                  accessibilityLabel={`Backup JSON, ${transactions.length} transactions`}
                  style={styles.row}
                >
                  <View style={styles.rowLeft}>
                    <Export size={18} color={theme.ink2} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.ink }]}>Backup JSON</Text>
                  </View>
                  <View style={styles.rowRight}>
                    <Text style={[styles.statusText, { color: theme.ink3 }]}>
                      {transactions.length} tx
                    </Text>
                    <CaretRight size={15} color={theme.ink3} weight="bold" />
                  </View>
                </PressableScale>

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onPress={() => {
                    Haptics.selectionAsync();
                    setShowRestore((v) => !v);
                    setRestoreStatus(null);
                    setRestoreError(null);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Restore JSON"
                  accessibilityState={{ expanded: showRestore }}
                  style={styles.row}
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
                        onPress={handleRestoreJson}
                        accessibilityRole="button"
                        accessibilityLabel="Restore backup"
                        style={[styles.restoreBtn, { backgroundColor: theme.accent }]}
                      >
                        <Text style={[styles.restoreBtnText, { color: theme.accentInk }]}>Restore</Text>
                      </PressableScale>
                    </View>
                  </View>
                )}

                <View style={[styles.divider, { backgroundColor: theme.hairline }]} />

                <PressableScale
                  onPress={handleWipeData}
                  accessibilityRole="button"
                  accessibilityLabel={confirmWipe ? 'Tap again to wipe all data' : 'Wipe Local Data'}
                  style={styles.row}
                >
                  <View style={styles.rowLeft}>
                    <Trash size={18} color={theme.spendOver} weight="regular" />
                    <Text style={[styles.rowTitle, { color: theme.spendOver }]}>
                      {confirmWipe ? 'Tap again to wipe all data' : 'Wipe Local Data'}
                    </Text>
                  </View>
                  <CaretRight size={15} color={theme.spendOver} weight="bold" />
                </PressableScale>
              </View>
            </ScrollView>
          </Animated.View>
        </KeyboardAvoidingView>
      </GestureHandlerRootView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  backdropWrap: {
    flex: 1,
    justifyContent: 'flex-end',
  },
  backdrop: {
    ...StyleSheet.absoluteFill,
  },
  sheet: {
    maxHeight: '90%',
    borderTopLeftRadius: Radius.xl,
    borderTopRightRadius: Radius.xl,
    borderWidth: 1,
    borderBottomWidth: 0,
    paddingTop: 10,
    overflow: 'hidden',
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
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: Space[5],
    paddingBottom: Space[3],
  },
  closeBtn: {
    width: 40,
    height: 40,
    borderRadius: 20,
    alignItems: 'center',
    justifyContent: 'center',
  },
  scrollContent: {
    paddingHorizontal: Space[5],
    paddingBottom: Space[4],
  },
  groupLabel: {
    fontSize: 11,
    fontWeight: '700',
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
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
  },
  rowRight: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
  },
  rowTitle: {
    fontSize: 15,
    fontWeight: '500',
  },
  statusText: {
    fontSize: 13,
    fontWeight: '600',
    fontVariant: ['tabular-nums'],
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
  restoreBtn: {
    paddingHorizontal: Space[4],
    paddingVertical: Space[2],
    borderRadius: Radius.md,
  },
  restoreBtnText: {
    fontSize: 13,
    fontWeight: '700',
  },
});
