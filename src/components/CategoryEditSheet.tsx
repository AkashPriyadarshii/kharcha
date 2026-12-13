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
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import type { CategoryEntry } from '../utils/categoryRegistry';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
  mode: 'create' | 'edit';
  /** Edit-mode target (custom entries only; the caller never opens it for builtins). */
  entry?: CategoryEntry | null;
}

/** True when walking `candidate`'s parent chain reaches `ancestorId` (visited-guarded). */
function isDescendantOf(
  candidate: CategoryEntry,
  ancestorId: string,
  byId: ReadonlyMap<string, CategoryEntry>,
): boolean {
  const seen = new Set<string>();
  let cursor: string | null = candidate.parentId;
  while (cursor !== null) {
    if (cursor === ancestorId) return true;
    if (seen.has(cursor)) return false;
    seen.add(cursor);
    cursor = byId.get(cursor)?.parentId ?? null;
  }
  return false;
}

/** Mirrors the store's rename normalization: trim, collapse spaces, cap 60. */
function normalizeEditName(raw: string): string {
  return raw.trim().replace(/\s+/g, ' ').slice(0, 60).trim();
}

export function CategoryEditSheet({ visible, onClose, mode, entry }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const addCustomCategory = useKharchaStore((s) => s.addCustomCategory);
  const renameCustomCategory = useKharchaStore((s) => s.renameCustomCategory);
  const setCategoryParent = useKharchaStore((s) => s.setCategoryParent);
  const categories = useKharchaStore((s) => s.categories);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();
  const inputRef = useRef<React.ComponentRef<typeof TextInput>>(null);
  const [name, setName] = useState('');
  const [parentId, setParentId] = useState<string | null>(null);
  const [inlineError, setInlineError] = useState<string | null>(null);
  const [isSaving, setIsSaving] = useState(false);

  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setName(mode === 'edit' && entry ? entry.name : '');
      setParentId(mode === 'edit' && entry ? entry.parentId : null);
      setInlineError(null);
      setIsSaving(false);
    }
  }

  useEffect(() => {
    if (!visible) return;
    const timer = setTimeout(() => inputRef.current?.focus(), 180);
    return () => clearTimeout(timer);
  }, [visible]);

  // Live entry from the store (not the open-time prop snapshot), so after a
  // successful rename a failed parent save retries against current truth.
  const liveEntry =
    mode === 'edit' && entry ? (categories.find((e) => e.id === entry.id) ?? entry) : null;
  const isEdit = mode === 'edit' && liveEntry !== null;

  const trimmed = name.trim();
  const normalizedName = normalizeEditName(name);
  const isDuplicate = isEdit
    ? categories.some(
        (e) => e.id !== liveEntry.id && e.name.trim().toLowerCase() === normalizedName.toLowerCase(),
      )
    : categories.some((e) => e.name.trim().toLowerCase() === trimmed.toLowerCase() && trimmed.length > 0);
  const nameChanged = isEdit && normalizedName !== liveEntry.name;
  const parentChanged = isEdit && parentId !== liveEntry.parentId;
  const canSave = isEdit
    ? !isSaving &&
      normalizedName.length > 0 &&
      !isDuplicate &&
      (nameChanged || parentChanged)
    : trimmed.length > 0 && !isDuplicate && !isSaving;

  // Parent options: visible entries minus 'Other' (rollup never targets the
  // uncategorized bucket); in edit mode also minus self and descendants.
  const byId = new Map<string, CategoryEntry>(categories.map((e) => [e.id, e]));
  const parentOptions = categories.filter((e) => {
    if (e.hidden || e.name.trim() === 'Other') return false;
    if (!isEdit) return true;
    if (e.id === liveEntry.id) return false;
    return !isDescendantOf(e, liveEntry.id, byId);
  });

  const fireSuccessHaptic = () => {
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
  };

  const handleSave = async () => {
    if (!canSave) return;
    if (!isEdit) {
      // Create path as before, plus the optional parent link (builder
      // decision: the picker is offered on create too; the store drops a
      // dangling/'Other' parent to null instead of failing the create).
      setInlineError(null);
      const createdId = addCustomCategory(trimmed, parentId);
      if (createdId === null) {
        // Store refused the create (e.g. the 200-custom cap it can reload):
        // keep the editor open and mirror the edit path's inline error.
        setInlineError('Could not create category. Try again.');
        return;
      }
      fireSuccessHaptic();
      onClose();
      return;
    }
    setIsSaving(true);
    setInlineError(null);
    try {
      if (nameChanged) {
        const renamed = await renameCustomCategory(liveEntry.id, normalizedName);
        if (!renamed) {
          setInlineError('That category already exists');
          setIsSaving(false);
          return;
        }
      }
      if (parentChanged) {
        const parentSet = setCategoryParent(liveEntry.id, parentId);
        if (!parentSet) {
          setInlineError('That parent category is not available');
          setIsSaving(false);
          return;
        }
      }
    } catch {
      setInlineError('Could not save changes. Try again.');
      setIsSaving(false);
      return;
    }
    fireSuccessHaptic();
    setIsSaving(false);
    onClose();
  };

  const renderParentChip = (chipValue: string | null, label: string) => {
    const selected = parentId === chipValue;
    return (
      <PressableScale
        key={chipValue ?? '__none__'}
        onPress={() => setParentId(chipValue)}
        accessibilityRole="button"
        accessibilityLabel={`Parent category: ${label}`}
        accessibilityState={{ selected }}
        hitSlop={4}
        style={[
          styles.chip,
          {
            backgroundColor: selected ? theme.accent : theme.surface1,
            borderColor: selected ? theme.accent : theme.hairlineStrong,
          },
        ]}
      >
        <Text style={[styles.chipText, { color: selected ? theme.accentInk : theme.ink }]}>
          {label}
        </Text>
      </PressableScale>
    );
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
              {isEdit ? 'Edit category' : 'New category'}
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

          <Text style={[styles.label, { color: theme.ink2 }]}>Parent category</Text>
          <View style={styles.chipWrap}>
            {renderParentChip(null, 'None')}
            {parentOptions.map((option) => renderParentChip(option.id, option.name))}
          </View>

          {inlineError ? (
            <Text accessibilityLiveRegion="polite" style={[styles.errorText, { color: theme.warn }]}>
              {inlineError}
            </Text>
          ) : null}

          <PressableScale
            disabled={!canSave}
            onPress={handleSave}
            accessibilityRole="button"
            accessibilityLabel={isEdit ? 'Save category changes' : 'Create category'}
            accessibilityHint={
              !canSave
                ? isEdit
                  ? 'Change the name or parent to save'
                  : 'Enter a new category name to save'
                : undefined
            }
            accessibilityState={{ disabled: !canSave }}
            style={[styles.saveBtn, { backgroundColor: canSave ? theme.accent : theme.surface3 }]}
          >
            <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink2 }]}>
              {isEdit ? (isSaving ? 'Saving' : 'Save changes') : 'Create category'}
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
  errorText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginBottom: 12,
  },
  chipWrap: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginBottom: 14,
  },
  chip: {
    borderRadius: Radius.pill,
    borderWidth: 1,
    paddingHorizontal: 12,
    paddingVertical: 8,
  },
  chipText: {
    fontSize: 13,
    fontFamily: AlloFont.semiBold,
    lineHeight: 17,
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
