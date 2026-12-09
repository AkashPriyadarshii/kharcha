import React, { useEffect } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import Animated, { FadeInDown, FadeOutDown, useReducedMotion } from 'react-native-reanimated';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';

export function UndoToast() {
  const insets = useSafeAreaInsets();
  const lastDeleted = useKharchaStore((s) => s.lastDeleted);
  const undoDelete = useKharchaStore((s) => s.undoDelete);
  const clearLastDeleted = useKharchaStore((s) => s.clearLastDeleted);
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const reduced = useReducedMotion();

  useEffect(() => {
    if (!lastDeleted) return;
    const timer = setTimeout(() => {
      clearLastDeleted();
    }, 4000);
    return () => clearTimeout(timer);
  }, [lastDeleted, clearLastDeleted]);

  return (
    <View
      pointerEvents="box-none"
      accessibilityLiveRegion="polite"
      style={[styles.wrap, { bottom: Math.max(insets.bottom, 10) + 144 }]}
    >
      {lastDeleted ? (
        <Animated.View
          entering={reduced ? undefined : FadeInDown.duration(180)}
          exiting={reduced ? undefined : FadeOutDown.duration(150)}
          style={[
            styles.pill,
            {
              backgroundColor: theme.surface2,
              borderColor: theme.hairlineStrong,
            },
          ]}
        >
          <Text
            style={[Type.rowTitle, styles.message, { color: theme.ink }]}
            numberOfLines={1}
          >
            {`Deleted ${lastDeleted.merchant}`}
          </Text>
          <Pressable
            onPress={() => {
              if (hapticsEnabled) Haptics.selectionAsync().catch(() => {});
              undoDelete();
            }}
            accessibilityRole="button"
            accessibilityLabel="Undo delete"
            hitSlop={14}
          >
            <Text style={[styles.undoText, { color: theme.accent }]}>Undo</Text>
          </Pressable>
        </Animated.View>
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  wrap: {
    position: 'absolute',
    left: 16,
    right: 16,
    zIndex: 50,
  },
  pill: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: Space[3],
    paddingHorizontal: Space[4],
    paddingVertical: 12,
    borderRadius: Radius.pill,
    borderWidth: 1,
  },
  message: {
    flex: 1,
    fontFamily: AlloFont.medium,
  },
  undoText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
