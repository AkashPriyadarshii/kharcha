import React, { useState } from 'react';
import {
  Alert,
  Modal,
  ScrollView,
  Share,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { ChatText } from 'phosphor-react-native/src/icons/ChatText';
import { ShareNetwork } from 'phosphor-react-native/src/icons/ShareNetwork';
import { Trash } from 'phosphor-react-native/src/icons/Trash';
import { X } from 'phosphor-react-native/src/icons/X';
import { KharchaEngine, type UnrecognizedCapture } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Radius, Space, Type, type ThemeTokens } from '../theme/tokens';
import { formatDateDefault, type DateFormatPref } from '../utils/dateFormat';
import { redactSensitiveSms } from '../utils/smsTeach';
import { ExpressiveEmptyState } from './ExpressiveEmptyState';
import { PressableScale } from './PressableScale';

function timestampTextOf(ms: number, dateFormat: DateFormatPref): string {
  const date = formatDateDefault(ms, dateFormat);
  if (!date) return '';
  const d = new Date(ms);
  const pad2 = (value: number): string => String(value).padStart(2, '0');
  return `${date} ${pad2(d.getHours())}:${pad2(d.getMinutes())}:${pad2(d.getSeconds())}`;
}

export interface UnrecognizedSmsModalProps {
  visible: boolean;
  onClose: () => void;
  theme: ThemeTokens;
}

export function UnrecognizedSmsModal({ visible, onClose, theme }: UnrecognizedSmsModalProps) {
  const insets = useSafeAreaInsets();
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const [entries, setEntries] = useState<UnrecognizedCapture[]>([]);

  // Render adjustment: reload from the native buffer on the rising edge.
  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setEntries(KharchaEngine.getRecentUnrecognized());
    }
  }

  const handleShareRedacted = async (entry: UnrecognizedCapture) => {
    if (hapticsEnabled) Haptics.selectionAsync();
    const redacted = redactSensitiveSms(entry.body);
    try {
      await Share.share({
        message: `Sender: ${entry.sender}\nReason: ${entry.reason}\nSMS (redacted): ${redacted}`,
      });
    } catch {
      // Ignore share cancellation or errors
    }
  };

  const handleClear = () => {
    if (hapticsEnabled) Haptics.selectionAsync();
    const count = entries.length;
    Alert.alert(
      `Clear ${count} unrecognized ${count === 1 ? 'message' : 'messages'}?`,
      'These messages will be removed from this list. This can’t be undone.',
      [
        { text: 'Cancel', style: 'cancel' },
        {
          text: 'Clear',
          style: 'destructive',
          onPress: () => {
            KharchaEngine.clearUnrecognized();
            setEntries([]);
          },
        },
      ],
    );
  };

  const canClear = typeof KharchaEngine.clearUnrecognized === 'function' && entries.length > 0;

  return (
    <Modal
      visible={visible}
      animationType="slide"
      presentationStyle="pageSheet"
      statusBarTranslucent
      onRequestClose={onClose}
    >
      <View
        style={[
          styles.container,
          {
            backgroundColor: theme.bg,
            paddingTop: Math.max(insets.top, 16),
            paddingBottom: Math.max(insets.bottom, 16),
          },
        ]}
      >
        <View style={[styles.header, { borderBottomColor: theme.hairline }]}>
          <Text style={[styles.title, { color: theme.ink }]}>Unrecognized messages</Text>
          <View style={styles.headerActions}>
            {canClear ? (
              <PressableScale
                onPress={handleClear}
                hitSlop={8}
                accessibilityRole="button"
                accessibilityLabel="Clear unrecognized messages"
                style={[styles.clearBtn, { borderColor: theme.hairline }]}
              >
                <Trash size={14} color={theme.ink2} weight="regular" />
                <Text style={[styles.clearBtnText, { color: theme.ink2 }]}>Clear</Text>
              </PressableScale>
            ) : null}
            <PressableScale
              onPress={() => {
                if (hapticsEnabled) Haptics.selectionAsync();
                onClose();
              }}
              hitSlop={8}
              accessibilityRole="button"
              accessibilityLabel="Close"
              style={styles.closeBtn}
            >
              <X size={20} color={theme.ink} weight="bold" />
            </PressableScale>
          </View>
        </View>

        <ScrollView overScrollMode="never"
          contentContainerStyle={[
            styles.scrollContent,
            entries.length === 0 ? styles.emptyContainer : undefined,
          ]}
        >
          {entries.length === 0 ? (
            <ExpressiveEmptyState
              title="No unrecognized messages"
              subtitle="Bank or UPI messages that couldn't be parsed will appear here for review."
              icon={<ChatText size={28} color={theme.ink3} weight="regular" />}
              theme={theme}
            />
          ) : (
            entries.map((entry, idx) => (
              <View
                key={`${entry.timestampMs}-${idx}`}
                style={[
                  styles.card,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline },
                ]}
              >
                <View style={styles.cardMeta}>
                  <Text style={[styles.sender, { color: theme.ink }]} numberOfLines={1}>
                    {entry.sender || 'Unknown sender'}
                  </Text>
                  <Text style={[styles.reason, { color: theme.ink3 }]} numberOfLines={1}>
                    {entry.reason}
                  </Text>
                </View>
                <Text style={[styles.body, { color: theme.ink2 }]}>{entry.body}</Text>
                <View style={styles.cardFooter}>
                  <Text style={[styles.timestamp, { color: theme.ink3 }]}>
                    {timestampTextOf(entry.timestampMs, dateFormat)}
                  </Text>
                  <PressableScale
                    onPress={() => handleShareRedacted(entry)}
                    hitSlop={8}
                    accessibilityRole="button"
                    accessibilityLabel="Copy Redacted"
                    style={[styles.copyBtn, { backgroundColor: theme.surface2 }]}
                  >
                    <ShareNetwork size={14} color={theme.accent} weight="bold" />
                    <Text style={[styles.copyBtnText, { color: theme.accent }]}>
                      Copy Redacted
                    </Text>
                  </PressableScale>
                </View>
              </View>
            ))
          )}
        </ScrollView>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: Space[4],
    paddingBottom: Space[3],
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  title: {
    ...Type.sectionTitle,
    fontFamily: AlloFont.bold,
  },
  headerActions: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[2],
  },
  clearBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    minHeight: 44,
    gap: Space[1],
    paddingHorizontal: Space[3],
    paddingVertical: Space[1],
    borderRadius: Radius.pill,
    borderWidth: StyleSheet.hairlineWidth,
  },
  clearBtnText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
  },
  closeBtn: {
    padding: Space[2],
  },
  scrollContent: {
    padding: Space[4],
    gap: Space[3],
  },
  emptyContainer: {
    flexGrow: 1,
    justifyContent: 'center',
    alignItems: 'center',
  },
  card: {
    borderRadius: Radius.lg,
    borderWidth: StyleSheet.hairlineWidth,
    padding: Space[3],
    gap: Space[2],
  },
  cardMeta: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: Space[2],
  },
  sender: {
    ...Type.rowTitle,
    flex: 1,
  },
  reason: {
    fontSize: 12,
  },
  body: {
    ...Type.mono,
  },
  cardFooter: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginTop: Space[1],
  },
  timestamp: {
    fontSize: 12,
  },
  copyBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    minHeight: 36,
    gap: Space[1],
    paddingHorizontal: Space[3],
    paddingVertical: Space[1],
    borderRadius: Radius.pill,
  },
  copyBtnText: {
    fontSize: 12,
    fontFamily: AlloFont.bold,
    lineHeight: 16,
  },
});
