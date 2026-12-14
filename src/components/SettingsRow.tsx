import React, { forwardRef, useEffect } from 'react';
import {
  StyleSheet,
  Switch,
  Text,
  View,
  type LayoutChangeEvent,
  type StyleProp,
  type ViewStyle,
} from 'react-native';
import { CaretRight } from 'phosphor-react-native/src/icons/CaretRight';
import Animated, {
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withTiming,
} from 'react-native-reanimated';
import { PressableScale } from './PressableScale';
import { EASE_OUT, EXPANSION, HIGHLIGHT } from '../theme/motion';
import { useKharchaStore } from '../store/useKharchaStore';
import { useResolvedThemeMode } from '../theme/resolution';
import { Palette, Space, Type } from '../theme/tokens';

/**
 * Search-landing highlight layer (memo 02 P3): absolute-fill tint behind
 * the row content. Arrival is instant (active -> opacity 1 same frame);
 * when the host clears `active` after its hold, the tint fades out over
 * HIGHLIGHT.fadeMs (opacity only) instead of hard-cutting. Reduced motion
 * clears instantly. Render as the first child of a relatively-positioned
 * row/wrapper, behind the real content.
 */
export function HighlightOverlay({ active, color }: { active: boolean; color: string }) {
  const opacity = useSharedValue(active ? 1 : 0);
  const reduced = useReducedMotion();

  useEffect(() => {
    if (active) {
      opacity.set(1);
    } else if (reduced) {
      opacity.set(0);
    } else {
      opacity.set(withTiming(0, { duration: HIGHLIGHT.fadeMs, easing: EASE_OUT }));
    }
  }, [active, reduced, opacity]);

  const animStyle = useAnimatedStyle(() => ({
    opacity: opacity.get(),
  }));

  return (
    <Animated.View
      pointerEvents="none"
      style={[styles.highlightFill, { backgroundColor: color }, animStyle]}
    />
  );
}

/**
 * Disclosure chevron for expandable rows (memo 02 P4): rotates 0->90deg
 * with the expansion state instead of staying a static CaretRight that
 * contradicts accessibilityState.expanded. Transform only; reduced
 * motion rotates instantly.
 */
export function ExpandingCaret({
  expanded,
  color,
  size = 15,
}: {
  expanded: boolean;
  color: string;
  size?: number;
}) {
  const rotate = useSharedValue(expanded ? 90 : 0);
  const reduced = useReducedMotion();

  useEffect(() => {
    rotate.set(
      withTiming(expanded ? 90 : 0, {
        duration: reduced ? 0 : EXPANSION.chevronMs,
        easing: EASE_OUT,
      }),
    );
  }, [expanded, reduced, rotate]);

  const animStyle = useAnimatedStyle(() => ({
    transform: [{ rotate: `${rotate.get()}deg` }],
  }));

  return (
    <Animated.View style={animStyle}>
      <CaretRight size={size} color={color} weight="bold" />
    </Animated.View>
  );
}

interface Props {
  title: string;
  titleNumberOfLines?: number;
  titleColor?: string;
  subtitle?: string;
  subtitleNumberOfLines?: number;
  /** Leading icon node (caller colors/sizes it); rendered before the text column. */
  icon?: React.ReactNode;
  /** Right-side value text (Type.value). */
  value?: string;
  valueColor?: string;
  valueLiveRegionPolite?: boolean;
  /** Trailing CaretRight chevron (15, ink3 bold unless chevronColor overrides). */
  chevron?: boolean;
  chevronColor?: string;
  /** Toggle variant: trailing Switch; whole row is the press target. */
  toggle?: boolean;
  checked?: boolean;
  /** Switch a11y label; defaults to title (rows keep their own distinct label). */
  switchAccessibilityLabel?: string;
  switchDisabled?: boolean;
  switchBusy?: boolean;
  onPress?: () => void;
  accessibilityLabel: string;
  accessibilityHint?: string;
  accessibilityState?: { disabled?: boolean; busy?: boolean; expanded?: boolean };
  disabled?: boolean;
  /** Search-landing highlight tint (accentTint). */
  highlighted?: boolean;
  onLayout?: (event: LayoutChangeEvent) => void;
  style?: StyleProp<ViewStyle>;
}

/**
 * Canonical settings row: minHeight 48, Space[4] horizontal padding,
 * Type.rowTitle/Type.rowSub text column, optional leading icon, trailing
 * value + chevron (nav), trailing Switch (toggle, press-in tint via
 * PressableScale with role switch — never whole-row scale, which would
 * shrink the thumb being decided on), or a static accessible grouping
 * when no onPress.
 * Haptics stay in the caller's onPress so each row's feedback is unchanged.
 * The ref forwards to the underlying Pressable (row-ref registration).
 */
export const SettingsRow = forwardRef<React.ElementRef<typeof PressableScale>, Props>(
  function SettingsRow(
    {
      title,
      titleNumberOfLines,
      titleColor,
      subtitle,
      subtitleNumberOfLines,
      icon,
      value,
      valueColor,
      valueLiveRegionPolite = false,
      chevron = false,
      chevronColor,
      toggle = false,
      checked = false,
      switchAccessibilityLabel,
      switchDisabled = false,
      switchBusy = false,
      onPress,
      accessibilityLabel,
      accessibilityHint,
      accessibilityState,
      disabled = false,
      highlighted = false,
      onLayout,
      style,
    }: Props,
    ref,
  ) {
    const themePreference = useKharchaStore((s) => s.themePreference);
    const resolvedThemeMode = useResolvedThemeMode(themePreference);
    const theme = Palette[resolvedThemeMode];
    const switchThumbColor = resolvedThemeMode === 'dark' ? theme.ink : theme.surface1;

    const content = (
      <>
        <HighlightOverlay active={highlighted} color={theme.accentTint} />
        <View style={styles.left}>
          {icon}
          <View style={styles.textColumn}>
            <Text
              numberOfLines={titleNumberOfLines}
              style={[Type.rowTitle, { color: titleColor ?? theme.ink }]}
            >
              {title}
            </Text>
            {subtitle ? (
              <Text
                numberOfLines={subtitleNumberOfLines}
                style={[Type.rowSub, { color: theme.ink3 }]}
              >
                {subtitle}
              </Text>
            ) : null}
          </View>
        </View>
        {toggle ? (
          // Wrapper, not just the Switch: Android's CompoundButton Switch
          // can still consume the touch itself, starving the row Pressable
          // (knob taps were dead). Skipping the subtree makes the row the
          // single touch handler; the Switch stays display-only.
          <View pointerEvents="none">
            <Switch
              value={checked}
              disabled={switchDisabled}
              pointerEvents="none"
              importantForAccessibility="no-hide-descendants"
              accessibilityLabel={switchAccessibilityLabel ?? title}
              accessibilityState={
                switchDisabled || switchBusy
                  ? { disabled: switchDisabled, busy: switchBusy }
                  : undefined
              }
              trackColor={{ false: theme.surface3, true: theme.accent }}
              thumbColor={switchThumbColor}
            />
          </View>
        ) : (
          <View style={styles.right}>
            {value !== undefined ? (
              <Text
                numberOfLines={1}
                ellipsizeMode="tail"
                accessibilityLiveRegion={valueLiveRegionPolite ? 'polite' : undefined}
                style={[Type.value, { color: valueColor ?? theme.ink3, flexShrink: 1 }]}
              >
                {value}
              </Text>
            ) : null}
            {chevron ? (
              <View style={styles.chevronWrap}>
                <CaretRight size={15} color={chevronColor ?? theme.ink3} weight="bold" />
              </View>
            ) : null}
          </View>
        )}
      </>
    );

    const rowStyle: StyleProp<ViewStyle> = [styles.row, style];

    if (!onPress) {
      return (
        <View
          accessible
          accessibilityLabel={accessibilityLabel}
          onLayout={onLayout}
          style={rowStyle}
        >
          {content}
        </View>
      );
    }

    return (
      <PressableScale
        ref={ref}
        onLayout={onLayout}
        onPress={onPress}
        disabled={disabled}
        accessibilityRole={toggle ? 'switch' : 'button'}
        accessibilityState={
          toggle
            ? { checked, disabled: switchDisabled, busy: switchBusy }
            : accessibilityState
        }
        accessibilityLabel={accessibilityLabel}
        accessibilityHint={accessibilityHint}
        hitSlop={0}
        pressFeedback="tint"
        tintColor={theme.accentTint}
        style={rowStyle}
      >
        {content}
      </PressableScale>
    );
  },
);

const styles = StyleSheet.create({
  highlightFill: {
    ...StyleSheet.absoluteFill,
  },
  row: {
    minHeight: 48,
    paddingHorizontal: Space[4],
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  left: {
    flex: 1,
    flexShrink: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    paddingRight: Space[2],
  },
  textColumn: {
    flex: 1,
    flexShrink: 1,
  },
  right: {
    flexShrink: 1,
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[2],
  },
  chevronWrap: {
    flexShrink: 0,
  },
});
