import React, { useEffect, useRef } from 'react';
import {
  AccessibilityInfo,
  findNodeHandle,
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import Animated, {
  createAnimatedComponent,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withTiming,
} from 'react-native-reanimated';
import { useKharchaStore } from '../store/useKharchaStore';
import { DIALOG, EASE_OUT } from '../theme/motion';
import { useResolvedThemeMode } from '../theme/resolution';
import { Palette, Radius, Space, Type } from '../theme/tokens';

const AnimatedPressable = createAnimatedComponent(Pressable);

interface Props {
  visible: boolean;
  onRequestClose: () => void;
  /** Card title (Type.cardTitle header); omit for title-less sheets. */
  title?: string;
  /** Destructive dialogs render the title in spendOver. */
  destructive?: boolean;
  /** Backdrop press a11y label, e.g. "Dismiss wipe confirmation". */
  dismissAccessibilityLabel: string;
  /**
   * Wave C C4 (P2-1 static half): trigger ref to return accessibility
   * focus to on close. Captured on open; restored on the close edge and
   * on unmount (conditionally-mounted callers). Omit = no-op beyond
   * focus-in. Device TalkBack landing remains unverified.
   */
  restoreFocusTo?: { current: unknown };
  children: React.ReactNode;
}

function restoreAccessibilityFocus(node: unknown): void {
  if (node == null) return;
  try {
    const tag = findNodeHandle(node as React.ComponentRef<typeof View>);
    if (tag != null) AccessibilityInfo.setAccessibilityFocus(tag);
  } catch {
    return;
  }
}

/**
 * Return-focus for Dialog + Modal sheets (P2-1 return half): captures
 * `restoreFocusTo.current` on the rising edge of `active`, then restores
 * accessibility focus to it when `active` falls OR on unmount (the
 * conditionally-mounted pattern unmounts instead of flipping visible).
 * Guarded throughout — a stale/unmounted trigger is a silent no-op.
 */
export function useRestoreFocusOnClose(
  active: boolean,
  restoreFocusTo?: { current: unknown } | null,
): void {
  const wasActiveRef = useRef(false);
  const capturedRef = useRef<unknown>(null);
  const latestRef = useRef(restoreFocusTo);
  useEffect(() => {
    latestRef.current = restoreFocusTo;
  }, [restoreFocusTo]);

  useEffect(() => {
    if (active) {
      if (!wasActiveRef.current) capturedRef.current = restoreFocusTo?.current ?? null;
      wasActiveRef.current = true;
      return;
    }
    if (wasActiveRef.current) {
      wasActiveRef.current = false;
      restoreAccessibilityFocus(capturedRef.current ?? latestRef.current?.current ?? null);
      capturedRef.current = null;
    }
  }, [active, restoreFocusTo]);

  useEffect(
    () => () => {
      if (wasActiveRef.current) {
        wasActiveRef.current = false;
        restoreAccessibilityFocus(capturedRef.current ?? latestRef.current?.current ?? null);
        capturedRef.current = null;
      }
    },
    [],
  );
}

/**
 * Canonical centered dialog (extracted from ProfileSettingsSections'
 * DialogModal + wipe-dialog pattern): KeyboardAvoidingView, backdrop
 * press-to-dismiss, Radius.xl card on surface2 with hairlineStrong border
 * and specular top rim. Callers supply body/actions as children and keep
 * their own hardware-back guards via onRequestClose.
 *
 * Motion (memo 02 P2): custom ENTER only — the OS fade's fixed timing is
 * replaced with animationType="none" plus Reanimated timing (backdrop
 * 150ms; card 200ms opacity+scale 0.95->1+translateY 10->0; destructive
 * cards opacity-only 120ms; reduced motion opacity-only 150ms). There is
 * deliberately NO animated exit: every call site mounts this dialog
 * conditionally (`{open && <Dialog visible …>}`, perf-wave L1), so close
 * unmounts in the same render and an exit tween would require always-mount
 * remounts that fight L1. Closing therefore stays instant by design.
 */
export function Dialog({
  visible,
  onRequestClose,
  title,
  destructive = false,
  dismissAccessibilityLabel,
  restoreFocusTo,
  children,
}: Props) {
  const themePreference = useKharchaStore((s) => s.themePreference);
  const resolvedThemeMode = useResolvedThemeMode(themePreference);
  const theme = Palette[resolvedThemeMode];
  const reduced = useReducedMotion();
  const backdropOpacity = useSharedValue(0);
  const cardOpacity = useSharedValue(0);
  const cardScale = useSharedValue(0.95);
  const cardTranslateY = useSharedValue(10);
  const titleRef = useRef<React.ElementRef<typeof Text>>(null);

  useEffect(() => {
    if (!visible) {
      backdropOpacity.set(0);
      cardOpacity.set(0);
      cardScale.set(reduced || destructive ? 1 : 0.95);
      cardTranslateY.set(reduced || destructive ? 0 : 10);
      return;
    }
    if (reduced) {
      cardScale.set(1);
      cardTranslateY.set(0);
      backdropOpacity.set(withTiming(1, { duration: DIALOG.reducedEnterMs, easing: EASE_OUT }));
      cardOpacity.set(withTiming(1, { duration: DIALOG.reducedEnterMs, easing: EASE_OUT }));
    } else if (destructive) {
      cardScale.set(1);
      cardTranslateY.set(0);
      backdropOpacity.set(withTiming(1, { duration: DIALOG.backdropMs, easing: EASE_OUT }));
      cardOpacity.set(withTiming(1, { duration: DIALOG.destructiveEnterMs, easing: EASE_OUT }));
    } else {
      backdropOpacity.set(withTiming(1, { duration: DIALOG.backdropMs, easing: EASE_OUT }));
      cardOpacity.set(withTiming(1, { duration: DIALOG.enterMs, easing: EASE_OUT }));
      cardScale.set(withTiming(1, { duration: DIALOG.enterMs, easing: EASE_OUT }));
      cardTranslateY.set(withTiming(0, { duration: DIALOG.enterMs, easing: EASE_OUT }));
    }
  }, [visible, destructive, reduced, backdropOpacity, cardOpacity, cardScale, cardTranslateY]);

  // Static half of P2-1: move SR focus into the dialog on open (title
  // header; title-less dialogs no-op). Return-focus on close is wired
  // below via useRestoreFocusOnClose (C4); device landing stays
  // unverified until the TalkBack protocol walk.
  useEffect(() => {
    if (!visible) return;
    const node = titleRef.current;
    if (!node) return;
    try {
      const tag = findNodeHandle(node as React.ComponentRef<typeof View>);
      if (tag != null) AccessibilityInfo.setAccessibilityFocus(tag);
    } catch {
      return;
    }
  }, [visible]);

  useRestoreFocusOnClose(visible, restoreFocusTo);

  const backdropAnimStyle = useAnimatedStyle(() => ({
    opacity: backdropOpacity.get(),
  }));
  const cardAnimStyle = useAnimatedStyle(() => ({
    opacity: cardOpacity.get(),
    transform: [{ translateY: cardTranslateY.get() }, { scale: cardScale.get() }],
  }));

  return (
    <Modal visible={visible} transparent animationType="none" onRequestClose={onRequestClose}>
      <KeyboardAvoidingView behavior={Platform.OS === 'ios' ? 'padding' : 'height'} style={styles.keyboard}>
        <View style={styles.wrap} accessibilityViewIsModal>
          <AnimatedPressable
            style={[styles.backdrop, { backgroundColor: theme.backdrop }, backdropAnimStyle]}
            onPress={onRequestClose}
            accessibilityRole="button"
            accessibilityLabel={dismissAccessibilityLabel}
          />
          <Animated.View
            style={[
              styles.card,
              {
                backgroundColor: theme.surface2,
                borderColor: theme.hairlineStrong,
                borderTopColor: theme.specularTop,
              },
              cardAnimStyle,
            ]}
          >
            {title ? (
              <Text
                ref={titleRef}
                accessibilityRole="header"
                style={[Type.cardTitle, styles.title, { color: destructive ? theme.spendOver : theme.ink }]}
              >
                {title}
              </Text>
            ) : null}
            {children}
          </Animated.View>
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
