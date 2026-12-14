import React from 'react';
import { Modal, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { CaretDown } from 'phosphor-react-native/src/icons/CaretDown';
import { CaretUp } from 'phosphor-react-native/src/icons/CaretUp';
import { Eye } from 'phosphor-react-native/src/icons/Eye';
import { EyeSlash } from 'phosphor-react-native/src/icons/EyeSlash';
import { Lock } from 'phosphor-react-native/src/icons/Lock';
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore } from '../store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../theme/tokens';
import {
  HOME_LOCKED_SECTION_IDS,
  HOME_SECTION_IDS,
  HOME_SECTION_LABELS,
  type HomeSectionId,
} from '../utils/storeHelpers';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
}

/**
 * Edit-home sheet (opened from the home "…" menu's "Edit home screen" row or
 * by long-pressing the shortcuts tiles).
 *
 * Rows follow the persisted homeSectionOrder. Move up/down and the eye
 * toggle write the store actions IMMEDIATELY (save-on-change — there is no
 * Apply/Cancel draft state), and every write re-sanitises in the store, so:
 * - hero is pinned first ("Always at top"): its move buttons are disabled
 *   and no other section can move above it;
 * - locked sections (hero + recent) show a lock, an "Always shown" note and
 *   a disabled eye toggle — they cannot be hidden from here, from corrupt
 *   persisted state, or from a corrupt backup.
 */
export function EditHomeSheet({ visible, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const homeSectionOrder = useKharchaStore((s) => s.homeSectionOrder);
  const homeHiddenSections = useKharchaStore((s) => s.homeHiddenSections);
  const moveHomeSection = useKharchaStore((s) => s.moveHomeSection);
  const toggleHomeSectionHidden = useKharchaStore((s) => s.toggleHomeSectionHidden);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  const tap = (action: () => void) => {
    if (hapticsEnabled) Haptics.selectionAsync().catch(() => {});
    action();
  };

  const renderMoveButton = (
    id: HomeSectionId,
    label: string,
    direction: 'up' | 'down',
    disabled: boolean,
  ) => (
    <PressableScale
      onPress={() => tap(() => moveHomeSection(id, direction === 'up' ? -1 : 1))}
      disabled={disabled}
      hitSlop={6}
      accessibilityRole="button"
      accessibilityLabel={`Move ${label} ${direction}`}
      accessibilityState={{ disabled }}
      style={[styles.moveBtn, { backgroundColor: theme.surface3 }]}
    >
      {direction === 'up' ? (
        <CaretUp size={18} color={disabled ? theme.ink3 : theme.ink2} />
      ) : (
        <CaretDown size={18} color={disabled ? theme.ink3 : theme.ink2} />
      )}
    </PressableScale>
  );

  return (
    <Modal visible={visible} transparent animationType="fade" statusBarTranslucent onRequestClose={onClose}>
      <View style={styles.backdropWrap}>
        <Pressable
          style={[StyleSheet.absoluteFill, { backgroundColor: theme.backdrop }]}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Dismiss edit home screen"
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
              Edit home screen
            </Text>
            <PressableScale
              onPress={onClose}
              hitSlop={6}
              accessibilityRole="button"
              accessibilityLabel="Close edit home screen"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>
          <Text style={[Type.rowSub, styles.hint, { color: theme.ink3 }]}>
            Move sections or hide the ones you don&apos;t use. Changes save immediately.
          </Text>
          <ScrollView showsVerticalScrollIndicator={false}>
            {homeSectionOrder.map((id, idx) => {
              const label = HOME_SECTION_LABELS[id];
              const locked = (HOME_LOCKED_SECTION_IDS as readonly string[]).includes(id);
              const isPinnedTop = id === HOME_SECTION_IDS[0];
              const hidden = homeHiddenSections.includes(id);
              // Up is disabled at the top end and just under the pinned hero:
              // no section may cross index 0 (the store enforces this too).
              const upDisabled = idx <= 1;
              const downDisabled = isPinnedTop || idx === homeSectionOrder.length - 1;
              const notes = [
                locked ? 'Always shown' : null,
                isPinnedTop ? 'Always at top' : null,
              ].filter(Boolean);
              return (
                <View key={id} style={styles.row}>
                  <View style={styles.labelWrap}>
                    <View style={styles.labelLine}>
                      <Text
                        numberOfLines={1}
                        style={[
                          Type.rowTitle,
                          styles.flex,
                          { color: hidden ? theme.ink3 : theme.ink },
                        ]}
                      >
                        {label}
                      </Text>
                      {locked ? (
                        <View
                          accessibilityElementsHidden
                          importantForAccessibility="no-hide-descendants"
                          style={styles.lockIcon}
                        >
                          <Lock size={14} color={theme.ink3} />
                        </View>
                      ) : null}
                    </View>
                    {notes.length > 0 ? (
                      <Text style={[Type.rowSub, { color: theme.ink3 }]}>{notes.join(' · ')}</Text>
                    ) : null}
                  </View>
                  <View style={styles.actions}>
                    {renderMoveButton(id, label, 'up', upDisabled)}
                    {renderMoveButton(id, label, 'down', downDisabled)}
                    <PressableScale
                      onPress={() => tap(() => toggleHomeSectionHidden(id))}
                      disabled={locked}
                      hitSlop={6}
                      accessibilityRole="button"
                      accessibilityLabel={
                        locked ? `${label}, always shown` : hidden ? `Show ${label}` : `Hide ${label}`
                      }
                      accessibilityState={{ disabled: locked }}
                      style={[
                        styles.moveBtn,
                        { backgroundColor: theme.surface3 },
                      ]}
                    >
                      {hidden ? (
                        <EyeSlash size={18} color={locked ? theme.ink3 : theme.ink2} />
                      ) : (
                        <Eye size={18} color={locked ? theme.ink3 : theme.ink2} />
                      )}
                    </PressableScale>
                  </View>
                </View>
              );
            })}
          </ScrollView>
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
    maxHeight: '85%',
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
  },
  hint: { marginTop: 4, marginBottom: 8 },
  closeBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  row: {
    minHeight: 52,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingVertical: 5,
  },
  labelWrap: { flex: 1 },
  labelLine: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  lockIcon: { width: 20, alignItems: 'center', justifyContent: 'center' },
  actions: { flexDirection: 'row', gap: 8 },
  moveBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  flex: { flex: 1 },
});
