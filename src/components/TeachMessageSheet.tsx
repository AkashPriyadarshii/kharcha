import React, { useMemo, useState } from 'react';
import { Modal, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { X } from 'phosphor-react-native';
import { KharchaEngine, type UnrecognizedInboxItem } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { visibleCategories } from '../utils/categoryRegistry';
import { isPlaceholderMerchant, learnCategory, learnedCategoryFor } from '../utils/merchantCategory';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  item: UnrecognizedInboxItem | null;
  onClose: () => void;
  onTaught: () => void;
}

export function TeachMessageSheet({ visible, item, onClose, onTaught }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const categories = useKharchaStore((s) => s.categories);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  const [selected, setSelected] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Render adjustment: draft resets each time the sheet opens for a new item.
  const [prevOpen, setPrevOpen] = useState<{ visible: boolean; id: number | null }>({ visible: false, id: null });
  if (visible !== prevOpen.visible || (visible && item?.id !== prevOpen.id)) {
    setPrevOpen({ visible, id: item?.id ?? null });
    if (visible) {
      const sender = item?.sender ?? '';
      setSelected(sender ? learnedCategoryFor(useKharchaStore.getState().merchantCategories, sender, false) : null);
      setBusy(false);
      setError(null);
    }
  }

  const categoryNames = useMemo(
    () => visibleCategories(categories).map((e) => e.name).filter((name) => name !== 'Other'),
    [categories],
  );

  const tick = () => {
    if (hapticsEnabled) void Haptics.selectionAsync().catch(() => {});
  };

  const handleSave = async () => {
    if (!item || !selected || busy) return;
    tick();
    setBusy(true);
    setError(null);
    const state = useKharchaStore.getState();
    const prevMap = state.merchantCategories;
    // Existing learned-map writer (merchantCategory.ts learnCategory, the same
    // one updateTx uses); there is no sender-scoped store setter, so setState
    // + a no-op persisting setter writes the map through persistSettings.
    const nextMap = learnCategory(prevMap, item.sender, selected, false);
    useKharchaStore.setState({ merchantCategories: nextMap });
    state.setProfileName(state.profileName);
    try {
      await KharchaEngine.setUnrecognizedStatus(item.id, 'taught');
    } catch {
      useKharchaStore.setState({ merchantCategories: prevMap });
      useKharchaStore.getState().setProfileName(useKharchaStore.getState().profileName);
      setBusy(false);
      setError('Could not save. Please try again.');
      return;
    }
    setBusy(false);
    onTaught();
    onClose();
  };

  const handleDismiss = async () => {
    if (!item || busy) return;
    tick();
    setBusy(true);
    setError(null);
    try {
      await KharchaEngine.setUnrecognizedStatus(item.id, 'dismissed');
    } catch {
      setBusy(false);
      setError('Could not dismiss. Please try again.');
      return;
    }
    setBusy(false);
    onTaught();
    onClose();
  };

  const learnable = item ? !isPlaceholderMerchant(item.sender) : false;

  return (
    <Modal visible={visible} transparent animationType="fade" statusBarTranslucent onRequestClose={onClose}>
      <View style={styles.backdropWrap}>
        <Pressable
          style={[StyleSheet.absoluteFill, { backgroundColor: theme.backdrop }]}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Close teach sheet"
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
            <Text accessibilityRole="header" style={[Type.sectionTitle, styles.headerTitle, { color: theme.ink }]}>
              Teach this message
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close teach sheet"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>

          {item ? (
            <ScrollView overScrollMode="never" bounces={false} showsVerticalScrollIndicator={false}>
              <Text numberOfLines={2} style={[Type.rowTitle, { color: theme.ink }]}>
                {item.sender || 'Unknown sender'}
              </Text>
              <Text style={[Type.rowSub, styles.dateLine, { color: theme.ink3 }]}>
                {new Date(item.receivedMs).toLocaleString()}
              </Text>
              <View style={[styles.bodyBox, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                <Text selectable style={[Type.body, { color: theme.ink2 }]}>
                  {item.body}
                </Text>
              </View>
              <Text style={[styles.privacyNote, { color: theme.ink3 }]}>
                Stays on this device · never saved into a transaction
              </Text>

              <Text style={[styles.label, { color: theme.ink2 }]}>Category for this sender</Text>
              <View style={styles.chipsRow}>
                {categoryNames.map((name) => {
                  const isSelected = selected === name;
                  return (
                    <PressableScale
                      key={name}
                      hitSlop={6}
                      onPress={() => {
                        tick();
                        setSelected(name);
                      }}
                      accessibilityRole="button"
                      accessibilityLabel={`Category ${name}`}
                      accessibilityState={{ selected: isSelected }}
                      style={[
                        styles.chip,
                        {
                          backgroundColor: isSelected ? theme.ink : theme.surface1,
                          borderColor: isSelected ? theme.ink : theme.hairline,
                        },
                      ]}
                    >
                      <Text style={[styles.chipText, { color: isSelected ? theme.bg : theme.ink2 }]}>{name}</Text>
                    </PressableScale>
                  );
                })}
              </View>

              <Text style={[styles.note, { color: theme.ink2 }]}>
                {learnable
                  ? 'This category is remembered for this sender and may apply to future recognised messages.'
                  : 'This sender can’t be remembered automatically — teaching still clears it from Waiting.'}
              </Text>
              {error ? (
                <Text accessibilityLiveRegion="polite" style={[styles.errorText, { color: theme.ink2 }]}>
                  {error}
                </Text>
              ) : null}

              <View style={styles.actions}>
                <PressableScale
                  onPress={() => void handleDismiss()}
                  disabled={busy}
                  accessibilityRole="button"
                  accessibilityLabel="Not a transaction, dismiss"
                  accessibilityState={{ disabled: busy }}
                  style={styles.dismissBtn}
                >
                  <Text style={[styles.dismissText, { color: theme.ink2 }]}>Not a transaction — dismiss</Text>
                </PressableScale>
                <PressableScale
                  onPress={onClose}
                  disabled={busy}
                  accessibilityRole="button"
                  accessibilityLabel="Cancel"
                  accessibilityState={{ disabled: busy }}
                  style={styles.cancelBtn}
                >
                  <Text style={[styles.actionText, { color: theme.ink3 }]}>Cancel</Text>
                </PressableScale>
                <PressableScale
                  onPress={() => void handleSave()}
                  disabled={busy || !selected}
                  accessibilityRole="button"
                  accessibilityLabel="Save category"
                  accessibilityState={{ disabled: busy || !selected }}
                  style={[styles.saveBtn, { backgroundColor: theme.accent, opacity: busy || !selected ? 0.5 : 1 }]}
                >
                  <Text style={[styles.actionText, { color: theme.accentInk }]}>Save category</Text>
                </PressableScale>
              </View>
            </ScrollView>
          ) : null}
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdropWrap: { flex: 1, justifyContent: 'flex-end' },
  sheet: {
    maxHeight: '90%',
    borderTopLeftRadius: Radius.xl,
    borderTopRightRadius: Radius.xl,
    borderTopWidth: 1,
    borderLeftWidth: 1,
    borderRightWidth: 1,
    paddingHorizontal: Space[5],
    paddingTop: 10,
  },
  grabber: { alignSelf: 'center', width: 36, height: 4, borderRadius: 2, marginBottom: 14 },
  header: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16 },
  headerTitle: { fontSize: 16, lineHeight: 22 },
  closeBtn: { width: 44, height: 44, borderRadius: 22, alignItems: 'center', justifyContent: 'center' },
  dateLine: { marginTop: 2 },
  bodyBox: { borderWidth: 1, borderRadius: Radius.md, padding: Space[3], marginTop: Space[3] },
  privacyNote: { fontSize: 11, fontFamily: AlloFont.semiBold, marginTop: Space[2] },
  label: { fontSize: 11, fontFamily: AlloFont.semiBold, marginTop: Space[4], marginBottom: 8 },
  chipsRow: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  chip: { minHeight: 44, paddingHorizontal: 14, borderRadius: Radius.pill, borderWidth: 1, justifyContent: 'center' },
  chipText: { fontSize: 12, fontFamily: AlloFont.semiBold },
  note: { fontSize: 12, lineHeight: 17, marginTop: Space[3] },
  errorText: { fontSize: 12, fontFamily: AlloFont.semiBold, marginTop: Space[2] },
  actions: { flexDirection: 'row', alignItems: 'center', gap: 8, marginTop: Space[4], flexWrap: 'wrap' },
  dismissBtn: { minHeight: 48, paddingHorizontal: 8, justifyContent: 'center' },
  cancelBtn: { minHeight: 48, paddingHorizontal: 12, justifyContent: 'center', alignItems: 'center' },
  saveBtn: { minHeight: 48, paddingHorizontal: 20, borderRadius: Radius.pill, justifyContent: 'center', alignItems: 'center' },
  actionText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
  dismissText: { fontSize: 13, fontFamily: AlloFont.semiBold, lineHeight: 18 },
});
