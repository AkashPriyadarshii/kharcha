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
import { CATEGORIES, parseRupeesToPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

const QUICK_AMOUNTS = ['50', '100', '200', '500'] as const;

const MERCHANT_CATEGORY_RULES: ReadonlyArray<{ category: string; pattern: RegExp }> = [
  {
    category: 'Food',
    pattern: /\b(zomato|swiggy|chai|cafe|coffee|restaurant|biryani|pizza|burger|kfc|mcdonald|domino|bakery|dhaba|chaayos|starbucks|tea|lunch|dinner|breakfast|snacks)\b/i,
  },
  {
    category: 'Groceries',
    pattern: /\b(blinkit|zepto|instamart|bigbasket|dmart|milk|grocery|groceries|dairy|vegetables|fruits|kirana|supermarket)\b/i,
  },
  {
    category: 'Transport',
    pattern: /\b(uber|ola|rapido|metro|petrol|fuel|diesel|auto|cab|taxi|bus|parking|toll|fastag)\b/i,
  },
  {
    category: 'Travel',
    pattern: /\b(flight|train|irctc|makemytrip|goibibo|indigo|hotel|oyo|airbnb)\b/i,
  },
  {
    category: 'Subscriptions',
    pattern: /\b(netflix|spotify|prime|hotstar|icloud|youtube|chatgpt|openai|notion|jiocinema|sonyliv|zee5|subscription)\b/i,
  },
  {
    category: 'Bills',
    pattern: /\b(electricity|wifi|jio|airtel|bsnl|rent|gas|water|broadband|recharge|bill)\b/i,
  },
  {
    category: 'Health',
    pattern: /\b(pharmacy|apollo|1mg|pharmeasy|medplus|doctor|clinic|hospital|medical|dental|diagnostic)\b/i,
  },
  {
    category: 'Shopping',
    pattern: /\b(amazon|flipkart|myntra|ajio|nykaa|meesho|zara|uniqlo|decathlon|croma|mall)\b/i,
  },
];

function inferCategoryFromMerchant(merchant: string): string | null {
  const trimmed = merchant.trim();
  if (!trimmed) return null;
  for (const rule of MERCHANT_CATEGORY_RULES) {
    if (rule.pattern.test(trimmed)) {
      return rule.category;
    }
  }
  return null;
}

interface Props {
  visible: boolean;
  onClose: () => void;
}

export function AddExpenseModal({ visible, onClose }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const addManual = useKharchaStore((s) => s.addManual);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();
  const insets = useSafeAreaInsets();

  const [amount, setAmount] = useState('');
  const [merchant, setMerchant] = useState('');
  const [category, setCategory] = useState<string>('Food');
  const [categoryTouched, setCategoryTouched] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const translateY = useSharedValue(0);
  const sheetHeight = useSharedValue(400);

  const handleClose = () => {
    if (reduced) {
      onClose();
      return;
    }
    translateY.value = withTiming(sheetHeight.value, { duration: 160 }, (done) => {
      if (done) runOnJS(onClose)();
    });
  };

  useEffect(() => {
    if (!visible) return;
    if (reduced) {
      translateY.value = 0;
    } else {
      translateY.value = sheetHeight.value;
      translateY.value = withSpring(0, { damping: 22, stiffness: 260 });
    }
    setAmount('');
    setMerchant('');
    setCategory('Food');
    setCategoryTouched(false);
    setSaving(false);
    setError(null);
  }, [visible, reduced, translateY, sheetHeight]);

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
          translateY.value = sheetHeight.value;
          runOnJS(onClose)();
        } else {
          translateY.value = withTiming(sheetHeight.value, { duration: 160 }, (done) => {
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

  const handleMerchantChange = (text: string) => {
    setMerchant(text);
    if (categoryTouched) return;
    const inferred = inferCategoryFromMerchant(text);
    if (inferred && (CATEGORIES as readonly string[]).includes(inferred)) {
      setCategory(inferred);
    }
  };

  const parsedPaise = parseRupeesToPaise(amount);
  const canSave = parsedPaise != null && parsedPaise > 0 && !saving;

  const handleSave = async () => {
    if (!parsedPaise || parsedPaise <= 0) return;
    setSaving(true);
    setError(null);
    try {
      await addManual(parsedPaise, merchant.trim() || 'Cash Expense', category);
      Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      handleClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save expense');
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType="none"
      onRequestClose={handleClose}
    >
      <GestureHandlerRootView style={styles.flex}>
        <KeyboardAvoidingView
          behavior={Platform.OS === 'ios' ? 'padding' : undefined}
          style={styles.backdropWrap}
        >
          <Pressable
            style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
            onPress={handleClose}
          />
          <Animated.View
            onLayout={(e) => {
              sheetHeight.value = e.nativeEvent.layout.height;
            }}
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
                    Add Expense
                  </Text>
                  <PressableScale
                    onPress={onClose}
                    accessibilityRole="button"
                    accessibilityLabel="Close add expense"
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
              <Text style={[styles.label, { color: theme.ink2 }]}>Amount (₹)</Text>
              <TextInput
                value={amount}
                onChangeText={setAmount}
                placeholder="0.00"
                placeholderTextColor={theme.ink3}
                keyboardType="decimal-pad"
                returnKeyType="next"
                autoFocus
                accessibilityLabel="Expense amount"
                style={[
                  styles.amountInput,
                  { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
                ]}
              />

              <View style={[styles.chips, { marginTop: 10 }]}>
                {QUICK_AMOUNTS.map((val) => {
                  const selected = amount === val;
                  return (
                    <PressableScale
                      key={val}
                      onPress={() => {
                        Haptics.selectionAsync();
                        setAmount(val);
                      }}
                      accessibilityRole="button"
                      accessibilityLabel={`Set amount ${val} rupees`}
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
                        ₹{val}
                      </Text>
                    </PressableScale>
                  );
                })}
              </View>

              <Text style={[styles.label, { color: theme.ink2 }]}>Merchant</Text>
              <TextInput
                value={merchant}
                onChangeText={handleMerchantChange}
                placeholder="e.g. Chai Point, Auto"
                placeholderTextColor={theme.ink3}
                returnKeyType="done"
                accessibilityLabel="Expense merchant"
                style={[
                  styles.input,
                  { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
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
                        setCategoryTouched(true);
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

              {error ? (
                <Text
                  accessibilityLiveRegion="polite"
                  style={[styles.errorText, { color: theme.spendOver }]}
                >
                  {error}
                </Text>
              ) : null}

              <PressableScale
                disabled={!canSave}
                onPress={handleSave}
                accessibilityRole="button"
                accessibilityLabel="Save expense"
                accessibilityState={{ disabled: !canSave }}
                style={[
                  styles.saveBtn,
                  {
                    backgroundColor: canSave ? theme.accent : theme.surface3,
                  },
                ]}
              >
                <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink3 }]}>
                  {saving ? 'Adding...' : 'Add Expense'}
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
  input: {
    minHeight: 44,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 12,
    fontSize: 14,
    marginBottom: 14,
  },
  chips: {
    flexDirection: 'row',
    gap: 8,
    paddingBottom: 18,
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
  errorText: {
    fontSize: 12,
    fontWeight: '500',
    marginBottom: 10,
  },
});
