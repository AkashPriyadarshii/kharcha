import React, { forwardRef } from 'react';
import {
  StyleSheet,
  Switch,
  Text,
  View,
  type LayoutChangeEvent,
  type StyleProp,
  type ViewStyle,
} from 'react-native';
import { CaretRight } from 'phosphor-react-native';
import { PressableScale } from './PressableScale';
import { useKharchaStore } from '../store/useKharchaStore';
import { useResolvedThemeMode } from '../theme/resolution';
import { Palette, Space, Type } from '../theme/tokens';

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
 * value + chevron (nav), trailing Switch (toggle, whole-row PressableScale
 * with role switch), or a static accessible grouping when no onPress.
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
        ) : (
          <View style={styles.right}>
            {value !== undefined ? (
              <Text
                accessibilityLiveRegion={valueLiveRegionPolite ? 'polite' : undefined}
                style={[Type.value, { color: valueColor ?? theme.ink3 }]}
              >
                {value}
              </Text>
            ) : null}
            {chevron ? (
              <CaretRight size={15} color={chevronColor ?? theme.ink3} weight="bold" />
            ) : null}
          </View>
        )}
      </>
    );

    const rowStyle: StyleProp<ViewStyle> = [
      styles.row,
      style,
      highlighted ? { backgroundColor: theme.accentTint } : undefined,
    ];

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
        style={rowStyle}
      >
        {content}
      </PressableScale>
    );
  },
);

const styles = StyleSheet.create({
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
    flexShrink: 0,
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[2],
  },
});
