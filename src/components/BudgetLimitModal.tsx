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
import { X } from 'phosphor-react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../theme/tokens';
import { parseRupeesToPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

const PRESETS = [20_000, 30_000, 50_000, 100_000] as const;

interface Props {
  visible: boolean;
  onClose: () => void;
}

export function BudgetLimitModal({ visible, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const monthlyLimitPaise = useKharchaStore((s) => s.monthlyLimitPaise);
  const setMonthlyLimit = useKharchaStore((s) => s.setMonthlyLimit);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();

  const [value, setValue] = useState('');
  const translateY = useSharedValue(0);

  useEffect(() => {
    if (!visible) return;
    translateY.value = 0;
    setValue(String(Math.round(monthlyLimitPaise / 100)));
  }, [visible, monthlyLimitPaise, translateY]);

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

  const parsedPaise = parseRupeesToPaise(value);
  const canSave = parsedPaise != null && parsedPaise >= 10_000;

  const handleSave = () => {
    if (!canSave || !parsedPaise) return;
    setMonthlyLimit(parsedPaise);
    Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
    onClose();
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
                  <Text accessibilityRole="header" style={[Type.sectionTitle, { color: theme.ink, fontSize: 16 }]}>
                    Monthly Budget
                  </Text>
                  <PressableScale
                    onPress={onClose}
                    accessibilityRole="button"
                    accessibilityLabel="Close budget editor"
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
              <Text style={[styles.label, { color: theme.ink2 }]}>Monthly limit (₹)</Text>
              <TextInput
                value={value}
                onChangeText={setValue}
                placeholder="30000"
                placeholderTextColor={theme.ink3}
                keyboardType="decimal-pad"
                autoFocus
                accessibilityLabel="Monthly budget limit"
                style={[
                  styles.amountInput,
                  { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
                ]}
              />

              <View style={styles.presets}>
                {PRESETS.map((rupees) => {
                  const selected = parsedPaise === rupees * 100;
                  const label = `₹${rupees.toLocaleString('en-IN')}`;
                  return (
                    <PressableScale
                      key={rupees}
                      onPress={() => {
                        Haptics.selectionAsync();
                        setValue(String(rupees));
                      }}
                      accessibilityRole="button"
                      accessibilityLabel={`Set budget ${label}`}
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
                        {label}
                      </Text>
                    </PressableScale>
                  );
                })}
              </View>

              <PressableScale
                disabled={!canSave}
                onPress={handleSave}
                accessibilityRole="button"
                accessibilityLabel="Save monthly budget"
                accessibilityState={{ disabled: !canSave }}
                style={[
                  styles.saveBtn,
                  { backgroundColor: canSave ? theme.accent : theme.surface3 },
                ]}
              >
                <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink3 }]}>
                  Save Budget
                </Text>
              </PressableScale>
            </ScrollView>
          </Animated.View>
        </KeyboardAvoidingView>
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
  amountInput: {
    minHeight: 54,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    fontSize: 22,
    fontWeight: '700',
    fontVariant: ['tabular-nums'],
    marginBottom: 14,
  },
  presets: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginBottom: 18,
  },
  chip: {
    minHeight: 38,
    paddingHorizontal: 12,
    borderRadius: Radius.pill,
    borderWidth: 1,
    justifyContent: 'center',
  },
  chipText: {
    fontSize: 12,
    fontWeight: '600',
    fontVariant: ['tabular-nums'],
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
    fontWeight: '700',
  },
});
