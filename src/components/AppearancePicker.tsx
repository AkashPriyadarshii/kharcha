import React from 'react';
import { StyleSheet, Text, View, type StyleProp, type ViewStyle } from 'react-native';
import * as Haptics from 'expo-haptics';
import { PressableScale } from './PressableScale';
import { useKharchaStore } from '../store/useKharchaStore';
import { useResolvedThemeMode } from '../theme/resolution';
import { Palette, Radius, Space, Type, type ThemeMode } from '../theme/tokens';

const THEME_OPTIONS: { value: ThemeMode; label: string; description: string }[] = [
  { value: 'light', label: 'Light', description: 'Always light' },
  { value: 'dark', label: 'Dark', description: 'Always dark' },
  { value: 'system', label: 'System', description: 'Match your device' },
];

export interface RadioOption<T extends string | number> {
  value: T;
  label: string;
  description?: string;
  /** Full a11y label override; defaults to "label. description". */
  accessibilityLabel?: string;
}

/**
 * Shared inline radio group (AppearancePicker pattern): one row of
 * flex-1 options, selected option in accent tint, full radio a11y
 * semantics. Used by Appearance and by App lock timeout.
 */
export function OptionRadioGroup<T extends string | number>({
  options,
  value,
  onChange,
  accessibilityLabel,
  hapticsEnabled,
  variant = 'tint',
  disabled = false,
  style,
  optionWrapStyle,
}: {
  options: RadioOption<T>[];
  value: T;
  onChange: (value: T) => void;
  accessibilityLabel: string;
  hapticsEnabled: boolean;
  /** 'tint' = accentTint fill (default); 'solid' = accent fill, accentInk text. */
  variant?: 'tint' | 'solid';
  disabled?: boolean;
  /** Extra row styles merged after styles.options (e.g. flexWrap for many-option groups). */
  style?: StyleProp<ViewStyle>;
  /** Extra chip-wrapper styles merged after styles.optionWrap (e.g. minWidth). */
  optionWrapStyle?: StyleProp<ViewStyle>;
}) {
  const themePreference = useKharchaStore((s) => s.themePreference);
  const resolvedThemeMode = useResolvedThemeMode(themePreference);
  const theme = Palette[resolvedThemeMode];
  return (
    <View accessibilityRole="radiogroup" accessibilityLabel={accessibilityLabel} style={[styles.options, style]}>
      {options.map((option) => {
        const selected = value === option.value;
        const label =
          option.accessibilityLabel ??
          (option.description ? `${option.label}. ${option.description}` : option.label);
        const solidSelected = variant === 'solid' && selected;
        return (
          <PressableScale
            key={String(option.value)}
            onPress={() => {
              if (selected) return;
              if (hapticsEnabled) Haptics.selectionAsync();
              onChange(option.value);
            }}
            disabled={disabled}
            accessibilityRole="radio"
            accessibilityState={{ selected, checked: selected, disabled }}
            accessibilityLabel={label}
            hitSlop={0}
            containerStyle={[styles.optionWrap, optionWrapStyle]}
            style={[
              variant === 'solid' ? styles.optionSolid : styles.option,
              {
                borderColor: disabled
                  ? theme.hairline
                  : solidSelected
                    ? 'transparent'
                    : selected
                      ? theme.accent
                      : theme.hairline,
                backgroundColor: disabled
                  ? theme.surface3
                  : solidSelected
                    ? theme.accent
                    : selected
                      ? theme.accentTint
                      : theme.surface2,
              },
            ]}
          >
            <Text
              numberOfLines={2}
              style={[
                variant === 'solid' ? Type.value : Type.rowTitle,
                styles.optionLabel,
                { color: disabled ? theme.ink : solidSelected ? theme.accentInk : theme.ink },
              ]}
            >
              {option.label}
            </Text>
            {option.description ? (
              <Text style={[Type.rowSub, styles.optionDesc, { color: theme.ink2 }]}>
                {option.description}
              </Text>
            ) : null}
          </PressableScale>
        );
      })}
    </View>
  );
}

/**
 * The one Appearance picker (formerly Profile's richer radiogroup):
 * per-option descriptions, with System reporting the currently resolved
 * mode. Rendered inside Preferences on the merged /profile screen.
 */
export function AppearancePicker({
  headerRef,
}: {
  /** Host-ref registration for the Appearance header (search-landing focus). */
  headerRef?: React.Ref<React.ElementRef<typeof Text>>;
} = {}) {
  const themePreference = useKharchaStore((s) => s.themePreference);
  const setThemeMode = useKharchaStore((s) => s.setThemeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const resolvedThemeMode = useResolvedThemeMode(themePreference);

  const options: RadioOption<ThemeMode>[] = THEME_OPTIONS.map((option) => ({
    value: option.value,
    label: option.label,
    description:
      option.value === 'system'
        ? `Match your device, currently ${resolvedThemeMode}`
        : option.description,
  }));

  return (
    <View style={styles.wrap}>
      <Text ref={headerRef} accessibilityRole="header" style={[Type.rowTitle, { color: Palette[resolvedThemeMode].ink }]}>
        Appearance
      </Text>
      <OptionRadioGroup
        options={options}
        value={themePreference}
        onChange={setThemeMode}
        accessibilityLabel="Appearance"
        hapticsEnabled={hapticsEnabled}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  wrap: { paddingHorizontal: Space[4], paddingVertical: Space[3], gap: Space[2] },
  options: { flexDirection: 'row', gap: Space[2] },
  optionWrap: { flex: 1 },
  option: {
    flex: 1,
    borderRadius: Radius.md,
    borderWidth: 1,
    minHeight: 56,
    paddingVertical: Space[2],
    paddingHorizontal: Space[2],
    alignItems: 'center',
    justifyContent: 'center',
  },
  optionSolid: {
    flex: 1,
    minHeight: 48,
    borderRadius: Radius.md,
    borderWidth: 1,
    paddingVertical: Space[3],
    paddingHorizontal: Space[2],
    alignItems: 'center',
    justifyContent: 'center',
  },
  optionLabel: { textAlign: 'center' },
  optionDesc: { textAlign: 'center' },
});
