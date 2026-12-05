import React, { useEffect, useState } from 'react';
import {
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  ScrollView,
  StyleSheet,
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
import { Trash, X } from 'phosphor-react-native';
import type { KharchaTransaction } from '../../modules/kharcha-engine';
import { useKharchaStore } from '../store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../theme/tokens';
import { formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

const CATEGORIES = [
  'Food',
  'Groceries',
  'Travel',
  'Subscriptions',
  'Shopping',
  'Transfer',
  'Income',
  'Other',
] as const;

interface Props {
  tx: KharchaTransaction | null;
  onClose: () => void;
}

export function TransactionEditModal({ tx, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const updateTx = useKharchaStore((s) => s.updateTx);
  const softDeleteTx = useKharchaStore((s) => s.softDeleteTx);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();

  const [merchant, setMerchant] = useState('');
  const [category, setCategory] = useState('Other');
  const [note, setNote] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const translateY = useSharedValue(0);

  useEffect(() => {
    if (!tx) return;
    translateY.value = 0;
    setMerchant(tx.merchant);
    setCategory(tx.category || 'Other');
    setNote(tx.note ?? '');
    setSaving(false);
    setError(null);
  }, [tx, translateY]);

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

  const handleSave = async () => {
    if (!tx) return;
    const trimmedMerchant = merchant.trim() || tx.merchant;
    const trimmedNote = note.trim() || null;
    setSaving(true);
    setError(null);
    try {
      await updateTx(tx.id, trimmedMerchant, category, trimmedNote);
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save changes');
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!tx) return;
    setSaving(true);
    setError(null);
    try {
      await softDeleteTx(tx.id);
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Warning);
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to delete transaction');
    } finally {
      setSaving(false);
    }
  };

  const amountLabel = tx
    ? tx.isIncome
      ? `+${formatPaise(tx.amountPaise)}`
      : formatPaise(tx.amountPaise)
    : '';

  return (
    <Modal
      visible={Boolean(tx)}
      transparent
      statusBarTranslucent={true}
      animationType={reduced ? 'none' : 'slide'}
      onRequestClose={onClose}
    >
      <GestureHandlerRootView style={styles.flex}>
        {tx ? (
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
                    <View>
                      <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink2 }]}>
                        {tx.needsReview ? 'Review Transaction' : 'Edit Transaction'}
                      </Text>
                      <Text
                        style={[
                          styles.amountText,
                          { color: tx.isIncome ? theme.income : theme.ink },
                        ]}
                      >
                        {amountLabel}
                      </Text>
                    </View>
                    <PressableScale
                      onPress={onClose}
                      accessibilityRole="button"
                      accessibilityLabel="Close editor"
                      style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
                    >
                      <X size={18} color={theme.ink2} />
                    </PressableScale>
                  </View>
                </View>
              </GestureDetector>
              <ScrollView
                keyboardShouldPersistTaps="handled"
                bounces={false}
                showsVerticalScrollIndicator={false}
              >
                <Text style={[styles.label, { color: theme.ink2 }]}>Merchant</Text>
                <TextInput
                  value={merchant}
                  onChangeText={setMerchant}
                  placeholder="Merchant name"
                  placeholderTextColor={theme.ink3}
                  accessibilityLabel="Merchant name"
                  style={[
                    styles.input,
                    {
                      backgroundColor: theme.surface1,
                      borderColor: theme.hairlineStrong,
                      color: theme.ink,
                    },
                  ]}
                />

                <Text style={[styles.label, { color: theme.ink2 }]}>Category</Text>
                <ScrollView
                  horizontal
                  showsHorizontalScrollIndicator={false}
                  contentContainerStyle={styles.chips}
                >
                  {CATEGORIES.map((cat) => {
                    const selected = category === cat;
                    return (
                      <PressableScale
                        key={cat}
                        onPress={() => {
                          Haptics.selectionAsync();
                          setCategory(cat);
                        }}
                        accessibilityRole="button"
                        accessibilityLabel={cat}
                        accessibilityState={{ selected }}
                        style={[
                          styles.chip,
                          {
                            backgroundColor: selected ? theme.accent : theme.surface3,
                            borderColor: selected ? theme.accent : theme.hairline,
                          },
                        ]}
                      >
                        <Text style={[styles.chipText, { color: selected ? theme.accentInk : theme.ink2 }]}>
                          {cat}
                        </Text>
                      </PressableScale>
                    );
                  })}
                </ScrollView>

                <Text style={[styles.label, { color: theme.ink2 }]}>Note / #tag</Text>
                <TextInput
                  value={note}
                  onChangeText={setNote}
                  placeholder="Optional note or #tag"
                  placeholderTextColor={theme.ink3}
                  accessibilityLabel="Transaction note"
                  style={[
                    styles.input,
                    {
                      backgroundColor: theme.surface1,
                      borderColor: theme.hairlineStrong,
                      color: theme.ink,
                    },
                  ]}
                />

                {tx.upiRef || tx.bankName ? (
                  <Text style={[styles.meta, { color: theme.ink3 }]} numberOfLines={1}>
                    {[tx.bankName, tx.accountMask ? `••${tx.accountMask}` : null, tx.upiRef ? `Ref ${tx.upiRef}` : null]
                      .filter(Boolean)
                      .join(' · ')}
                  </Text>
                ) : null}

                {error ? (
                  <Text
                    accessibilityLiveRegion="polite"
                    style={[styles.errorText, { color: theme.spendOver }]}
                  >
                    {error}
                  </Text>
                ) : null}

                <View style={styles.actions}>
                  <PressableScale
                    disabled={saving}
                    onPress={handleDelete}
                    accessibilityRole="button"
                    accessibilityLabel="Delete transaction"
                    accessibilityState={{ disabled: saving }}
                    style={[
                      styles.deleteBtn,
                      {
                        backgroundColor: theme.surface3,
                        borderColor: theme.hairline,
                      },
                    ]}
                  >
                    <Trash size={18} color={theme.spendOver} />
                  </PressableScale>

                  <PressableScale
                    disabled={saving}
                    onPress={handleSave}
                    accessibilityRole="button"
                    accessibilityLabel="Save changes"
                    accessibilityState={{ disabled: saving }}
                    containerStyle={styles.saveWrap}
                    style={[
                      styles.saveBtn,
                      { backgroundColor: saving ? theme.surface3 : theme.accent },
                    ]}
                  >
                    <Text style={[styles.saveText, { color: saving ? theme.ink3 : theme.accentInk }]}>
                      {saving ? 'Saving...' : tx.needsReview ? 'Approve & Save' : 'Save Changes'}
                    </Text>
                  </PressableScale>
                </View>
              </ScrollView>
            </Animated.View>
          </KeyboardAvoidingView>
        ) : null}
      </GestureHandlerRootView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  backdropWrap: { flex: 1, justifyContent: 'flex-end' },
  backdrop: {
    ...StyleSheet.absoluteFill,
  },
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
  amountText: {
    fontSize: 24,
    fontWeight: '700',
    letterSpacing: -0.6,
    marginTop: 2,
    fontVariant: ['tabular-nums'],
  },
  closeBtn: {
    width: 40,
    height: 40,
    borderRadius: 20,
    alignItems: 'center',
    justifyContent: 'center',
  },
  label: {
    fontSize: 11,
    fontWeight: '600',
    marginBottom: 6,
  },
  input: {
    minHeight: 44,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 12,
    fontSize: 14,
    marginBottom: 14,
  },
  chips: {
    gap: 8,
    paddingBottom: 14,
  },
  chip: {
    minHeight: 38,
    paddingHorizontal: 14,
    borderRadius: Radius.pill,
    borderWidth: 1,
    justifyContent: 'center',
  },
  chipText: {
    fontSize: 12,
    fontWeight: '600',
  },
  meta: {
    fontSize: 11,
    marginBottom: 14,
  },
  errorText: {
    fontSize: 12,
    fontWeight: '500',
    marginBottom: 10,
  },
  actions: {
    flexDirection: 'row',
    gap: 10,
    marginTop: 4,
  },
  deleteBtn: {
    width: 48,
    height: 48,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  saveWrap: {
    flex: 1,
  },
  saveBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 20,
  },
  saveText: {
    fontSize: 14,
    fontWeight: '700',
  },
});
