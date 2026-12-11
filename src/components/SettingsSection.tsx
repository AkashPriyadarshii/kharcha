import React from 'react';
import { StyleSheet, Text, View, type LayoutChangeEvent } from 'react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { useResolvedThemeMode } from '../theme/resolution';
import { Palette, Radius, Space, Type } from '../theme/tokens';

interface Props {
  /** Section header text (Type.sectionTitle); omit for a bare group card. */
  title?: string;
  /** Visual uppercase transform for the header (callers pass mixed-case titles). */
  uppercase?: boolean;
  /** Passthrough to the root wrapper View (e.g. a wrapper-level anchor). */
  onLayout?: (event: LayoutChangeEvent) => void;
  /** Passthrough to the header Text (section anchor registration). */
  headerOnLayout?: (event: LayoutChangeEvent) => void;
  /** Passthrough to the group card View (card anchor registration). */
  cardOnLayout?: (event: LayoutChangeEvent) => void;
  /** Hairline divider inset; defaults to Space[4]. */
  dividerMarginLeft?: number;
  children: React.ReactNode;
}

/**
 * Canonical settings group: section-title header plus a Radius.lg hairline
 * card with automatic hairline dividers between children. Falsy children
 * (undefined slots) are dropped by Children.toArray, so optional rows never
 * leave a stray divider. Group non-row content with its row inside a single
 * fragment child when no divider should split them.
 */
export function SettingsSection({
  title,
  uppercase = false,
  onLayout,
  headerOnLayout,
  cardOnLayout,
  dividerMarginLeft = Space[4],
  children,
}: Props) {
  const themePreference = useKharchaStore((s) => s.themePreference);
  const resolvedThemeMode = useResolvedThemeMode(themePreference);
  const theme = Palette[resolvedThemeMode];
  const items = React.Children.toArray(children);
  return (
    <View onLayout={onLayout}>
      {title ? (
        <Text
          accessibilityRole="header"
          onLayout={headerOnLayout}
          style={[
            Type.sectionTitle,
            styles.title,
            uppercase ? styles.titleUppercase : null,
            { color: theme.ink3 },
          ]}
        >
          {title}
        </Text>
      ) : null}
      <View
        onLayout={cardOnLayout}
        style={[
          styles.card,
          { backgroundColor: theme.surface1, borderColor: theme.hairline },
        ]}
      >
        {items.map((child, index) => (
          <React.Fragment key={index}>
            {index > 0 ? (
              <View
                style={[
                  styles.divider,
                  { backgroundColor: theme.hairline, marginLeft: dividerMarginLeft },
                ]}
              />
            ) : null}
            {child}
          </React.Fragment>
        ))}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  title: {
    marginTop: Space[4],
    marginBottom: Space[2],
    marginLeft: 4,
  },
  titleUppercase: { textTransform: 'uppercase' },
  card: {
    borderRadius: Radius.lg,
    borderWidth: 1,
    overflow: 'hidden',
  },
  divider: {
    height: StyleSheet.hairlineWidth,
  },
});
