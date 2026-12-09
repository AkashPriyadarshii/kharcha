import React, { useEffect, useRef, useState } from 'react';
import {
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { X } from 'phosphor-react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
  mode: 'create';
}

export function CategoryEditSheet({ visible, onClose, mode }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const addCustomCategory = useKharchaStore((s) => s.addCustomCategory);
  const categories = useKharchaStore((s) => s.categories);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();
  const inputRef = useRef<React.ComponentRef<typeof TextInput>>(null);
  const [name, setName] = useState('');

  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) setName('');
  }

  useEffect(() => {
    if (!visible) return;
    const timer = setTimeout(() => inputRef.current?.focus(), 180);
    return () => clearTimeout(timer);
  }, [visible]);

  const trimmed = name.trim();
  const isDuplicate = categories.some(
    (e) => e.name.trim().toLowerCase() === trimmed.toLowerCase(),
  );
  const canSave = trimmed.length > 0 && !isDuplicate;

  const handleSave = () => {
    if (!canSave || mode !== 'create') return;
    addCustomCategory(trimmed);
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
    onClose();
  };

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType="slide"
      onRequestClose={onClose}
    >
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : 'height'}
        style={styles.backdropWrap}
      >
        <Pressable
          style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Dismiss"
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
            <Text
              accessibilityRole="header"
              style={[Type.sectionTitle, { color: theme.ink, fontSize: 16, lineHeight: 22 }]}
            >
              New category
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close category editor"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>

          <Text style={[styles.label, { color: theme.ink2 }]}>Category name</Text>
          <TextInput
            ref={inputRef}
            value={name}
            onChangeText={setName}
            placeholder="e.g. Pets"
            placeholderTextColor={theme.ink3}
            maxLength={80}
            returnKeyType="done"
            onSubmitEditing={handleSave}
            accessibilityLabel="Category name"
            style={[
              styles.input,
              { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
            ]}
          />
          {trimmed.length > 0 && isDuplicate ? (
            <Text accessibilityLiveRegion="polite" style={[styles.hintText, { color: theme.warn }]}>
              That category already exists
            </Text>
          ) : null}

          <PressableScale
            disabled={!canSave}
            onPress={handleSave}
            accessibilityRole="button"
            accessibilityLabel="Create category"
            accessibilityHint={!canSave ? 'Enter a new category name to save' : undefined}
            accessibilityState={{ disabled: !canSave }}
            style={[styles.saveBtn, { backgroundColor: canSave ? theme.accent : theme.surface3 }]}
          >
            <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink2 }]}>
              Create category
            </Text>
          </PressableScale>
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdropWrap: { flex: 1, justifyContent: 'flex-end' },
  backdrop: { ...StyleSheet.absoluteFill },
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
    marginBottom: 16,
  },
  closeBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  label: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginBottom: 6,
  },
  input: {
    minHeight: 54,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    fontSize: 16,
    fontFamily: AlloFont.semiBold,
    marginBottom: 14,
  },
  hintText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginTop: -8,
    marginBottom: 12,
  },
  saveBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
  },
  saveText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
