import React from 'react';
import { StyleSheet, Text, View } from 'react-native';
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
}: {
  options: RadioOption<T>[];
  value: T;
  onChange: (value: T) => void;
  accessibilityLabel: string;
  hapticsEnabled: boolean;
}) {
  const themePreference = useKharchaStore((s) => s.themePreference);
  const resolvedThemeMode = useResolvedThemeMode(themePreference);
  const theme = Palette[resolvedThemeMode];
  return (
    <View accessibilityRole="radiogroup" accessibilityLabel={accessibilityLabel} style={styles.options}>
      {options.map((option) => {
        const selected = value === option.value;
        const label = option.description
          ? `${option.label}. ${option.description}`
          : option.label;
        return (
          <PressableScale
            key={String(option.value)}
            onPress={() => {
              if (hapticsEnabled) Haptics.selectionAsync();
              onChange(option.value);
            }}
            accessibilityRole="radio"
            accessibilityState={{ selected, checked: selected }}
            accessibilityLabel={label}
            accessibilityHint={selected ? 'Selected' : undefined}
            hitSlop={0}
            containerStyle={styles.optionWrap}
            style={[
              styles.option,
              {
                borderColor: selected ? theme.accent : theme.hairline,
                backgroundColor: selected ? theme.accentTint : theme.surface2,
              },
            ]}
          >
            <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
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
export function AppearancePicker() {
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
      <Text accessibilityRole="header" style={[Type.rowTitle, { color: Palette[resolvedThemeMode].ink }]}>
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
  optionDesc: { textAlign: 'center' },
});
