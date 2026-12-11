import React from 'react';
import {
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { useResolvedThemeMode } from '../theme/resolution';
import { Palette, Radius, Space, Type } from '../theme/tokens';

interface Props {
  visible: boolean;
  onRequestClose: () => void;
  /** Card title (Type.cardTitle header); omit for title-less sheets. */
  title?: string;
  /** Destructive dialogs render the title in spendOver. */
  destructive?: boolean;
  /** Backdrop press a11y label, e.g. "Dismiss wipe confirmation". */
  dismissAccessibilityLabel: string;
  children: React.ReactNode;
}

/**
 * Canonical centered dialog (extracted from ProfileSettingsSections'
 * DialogModal + wipe-dialog pattern): fade Modal, KeyboardAvoidingView,
 * backdrop press-to-dismiss, Radius.xl card on surface2 with hairlineStrong
 * border and specular top rim. Callers supply body/actions as children and
 * keep their own hardware-back guards via onRequestClose.
 */
export function Dialog({
  visible,
  onRequestClose,
  title,
  destructive = false,
  dismissAccessibilityLabel,
  children,
}: Props) {
  const themePreference = useKharchaStore((s) => s.themePreference);
  const resolvedThemeMode = useResolvedThemeMode(themePreference);
  const theme = Palette[resolvedThemeMode];
  return (
    <Modal visible={visible} transparent animationType="fade" onRequestClose={onRequestClose}>
      <KeyboardAvoidingView behavior={Platform.OS === 'ios' ? 'padding' : 'height'} style={styles.keyboard}>
        <View style={styles.wrap} accessibilityViewIsModal>
          <Pressable
            style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
            onPress={onRequestClose}
            accessibilityRole="button"
            accessibilityLabel={dismissAccessibilityLabel}
          />
          <View
            style={[
              styles.card,
              {
                backgroundColor: theme.surface2,
                borderColor: theme.hairlineStrong,
                borderTopColor: theme.specularTop,
              },
            ]}
          >
            {title ? (
              <Text
                accessibilityRole="header"
                style={[Type.cardTitle, styles.title, { color: destructive ? theme.spendOver : theme.ink }]}
              >
                {title}
              </Text>
            ) : null}
            {children}
          </View>
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  keyboard: { flex: 1 },
  wrap: {
    ...StyleSheet.absoluteFill,
    justifyContent: 'center',
    alignItems: 'center',
    paddingHorizontal: Space[5],
  },
  backdrop: {
    ...StyleSheet.absoluteFill,
  },
  card: {
    width: '100%',
    maxWidth: 360,
    maxHeight: '90%',
    borderRadius: Radius.xl,
    borderWidth: 1,
    padding: Space[5],
  },
  title: {
    marginBottom: Space[2],
  },
});
