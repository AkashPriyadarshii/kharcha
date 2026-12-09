import React from 'react';
import { Modal, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { X } from 'phosphor-react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../theme/tokens';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
}

const HOW_LINES: readonly string[] = [
  'Kharcha can only pick up alerts after you give it Notification access in Android Settings.',
  'When access is on, Kharcha checks new notifications from payment and banking apps and keeps the ones that look like payments.',
  'Verification and OTP-type messages are always ignored.',
  'If a payment app is not recognised, its alerts will not be captured this way.',
];

const REVIEW_STEPS: readonly string[] = [
  'Open Android Settings.',
  'Go to Notifications, then Device & app notifications.',
  'Find Kharcha in the list of apps with notification access and check that it is on.',
];

export function TrackedAppsDialog({ visible, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];

  return (
    <Modal
      visible={visible}
      transparent
      animationType="fade"
      statusBarTranslucent
      onRequestClose={onClose}
    >
      <Pressable
        style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
        accessibilityRole="button"
        accessibilityLabel="Close tracked apps dialog"
        onPress={onClose}
      >
        <Pressable
          style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
          accessibilityRole="none"
          accessibilityViewIsModal
          onPress={() => undefined}
        >
          <View style={styles.header}>
            <Text accessibilityRole="header" style={[Type.rowTitle, styles.title, { color: theme.ink }]}>
              Tracked apps
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close"
              style={styles.closeBtn}
            >
              <X size={18} color={theme.ink2} weight="regular" />
            </PressableScale>
          </View>

          <ScrollView showsVerticalScrollIndicator={false} bounces={false}>
            <Text style={[Type.meta, styles.sectionLabel, { color: theme.ink3 }]}>How tracking works</Text>
            <View style={styles.copyGroup}>
              {HOW_LINES.map((line) => (
                <Text key={line} style={[Type.body, { color: theme.ink2 }]}>
                  {line}
                </Text>
              ))}
            </View>

            <Text style={[Type.meta, styles.sectionLabel, { color: theme.ink3 }]}>Review your apps</Text>
            <View style={styles.stepsGroup}>
              {REVIEW_STEPS.map((step, index) => (
                <View key={step} style={styles.stepRow}>
                  <View style={[styles.stepBadge, { backgroundColor: theme.accentTint }]}>
                    <Text style={[Type.meta, { color: theme.accent }]}>{index + 1}</Text>
                  </View>
                  <Text style={[Type.body, styles.stepText, { color: theme.ink2 }]}>{step}</Text>
                </View>
              ))}
            </View>
            <Text style={[Type.body, styles.copy, { color: theme.ink2 }]}>
              That list covers which apps may read notifications. Switching another app on or off there
              does not add or remove it as a tracking source for Kharcha.
            </Text>

            <Text style={[Type.meta, styles.sectionLabel, { color: theme.ink3 }]}>Note</Text>
            <Text style={[Type.body, styles.copy, { color: theme.ink2 }]}>
              Kharcha doesn’t scan your installed apps list. Tracking follows the notification access
              you grant, not the apps installed on your phone.
            </Text>
          </ScrollView>

          <PressableScale
            onPress={onClose}
            accessibilityRole="button"
            accessibilityLabel="Close tracked apps dialog"
            style={[styles.closeAction, { backgroundColor: theme.accent }]}
          >
            <Text style={[Type.rowTitle, { color: theme.accentInk }]}>Close</Text>
          </PressableScale>
        </Pressable>
      </Pressable>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdrop: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    padding: Space[5],
  },
  card: {
    width: '100%',
    maxWidth: 400,
    maxHeight: '90%',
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
    width: 44,
    height: 44,
    alignItems: 'center',
    justifyContent: 'center',
  },
  sectionLabel: {
    marginTop: Space[4],
    textTransform: 'uppercase',
  },
  copyGroup: {
    marginTop: Space[2],
    gap: Space[2],
  },
  copy: {
    marginTop: Space[3],
  },
  stepsGroup: {
    marginTop: Space[2],
    gap: Space[2],
  },
  stepRow: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    gap: Space[3],
  },
  stepBadge: {
    width: 24,
    height: 24,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    flexShrink: 0,
    marginTop: 1,
  },
  stepText: {
    flex: 1,
  },
  closeAction: {
    marginTop: Space[5],
    borderRadius: Radius.md,
    paddingVertical: Space[3],
    alignItems: 'center',
    justifyContent: 'center',
  },
});
