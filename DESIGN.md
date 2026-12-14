---
version: alpha
name: kharcha
description: Design system for Kharcha, an offline-first Indian personal expense and UPI ledger app with Obsidian Metal (dark) and Paper Alabaster (light) themes.
colors:
  bg: "#09090C"
  surface1: "#111115"
  surface2: "#18181F"
  surface3: "#202029"
  hairline: "rgba(255, 255, 255, 0.075)"
  hairlineStrong: "rgba(255, 255, 255, 0.14)"
  specularTop: "rgba(255, 255, 255, 0.14)"
  ink: "#F4F4F6"
  ink2: "#A1A1AA"
  ink3: "#8A8A96"
  accent: "#22C58B"
  accentInk: "#032217"
  accentTint: "rgba(34, 197, 139, 0.12)"
  accentBorder: "rgba(34, 197, 139, 0.25)"
  income: "#34D399"
  spendOver: "#FB7185"
  spendOverInk: "#111114"
  warn: "#FBBF24"
  warnInk: "#111115"
  warnTint: "rgba(251, 191, 36, 0.12)"
  backdrop: "rgba(0, 0, 0, 0.56)"
  tabBarBg: "rgba(20, 20, 26, 0.97)"
typography:
  heroRupees:
    fontFamily: Allo-Bold
    fontSize: 44px
    fontWeight: 700
    letterSpacing: -1.8px
  heroPaise:
    fontFamily: Allo-SemiBold
    fontSize: 24px
    fontWeight: 600
    letterSpacing: -0.5px
  sectionTitle:
    fontFamily: Allo-Bold
    fontSize: 13px
    fontWeight: 700
    letterSpacing: -0.1px
  rowTitle:
    fontFamily: Allo-SemiBold
    fontSize: 15px
    fontWeight: 600
    letterSpacing: -0.2px
  rowSub:
    fontFamily: System
    fontSize: 12px
    fontWeight: 400
  amount:
    fontFamily: Allo-SemiBold
    fontSize: 15px
    fontWeight: 600
    letterSpacing: -0.3px
  body:
    fontFamily: System
    fontSize: 14px
    fontWeight: 400
  meta:
    fontFamily: System
    fontSize: 12px
    fontWeight: 500
  badge:
    fontFamily: System
    fontSize: 11px
    fontWeight: 600
    letterSpacing: 0.2px
  input:
    fontFamily: System
    fontSize: 14px
    fontWeight: 400
  mono:
    fontFamily: SpaceMono
    fontSize: 12px
  monoSm:
    fontFamily: SpaceMono
    fontSize: 11px
spacing:
  "1": 4px
  "2": 8px
  "3": 12px
  "4": 16px
  "5": 20px
  "6": 24px
  "8": 32px
rounded:
  sm: 10px
  md: 16px
  lg: 22px
  xl: 26px
  pill: 999px
---

## Overview

Kharcha is an offline-first personal finance and UPI expense tracker built with Expo and React Native. Its visual language pairs **Obsidian Metal** (a halation-free dark default) with **Paper Alabaster** (a warm paper light mode), expressive geometric display typography (`Allo`), tabular monospaced figures (`SpaceMono`), and tactile spring/timing motion.

The **Kharcha** brand mark is a rounded-stroke geometric **`K`** in warm alabaster off-white set on an emerald (`#0B6E4F`) adaptive icon field (`assets/images/icon.png`, `assets/images/android-icon-foreground.png`, `app.json`).

## Colors

Startup theme follows `Appearance.getColorScheme()` (`Paper Alabaster` when `'light'`, **Obsidian Metal** default otherwise, persisted via `useKharchaStore`). Pure `#000000` and `#FFFFFF` are avoided on dark surfaces to prevent OLED halation. Elevation follows a *"Lighter is Higher"* model (`bg` → `surface1` → `surface2` → `surface3`) separated by `hairline` borders and `specularTop` top-edge rims.

## Themes

`Palette` in `src/theme/tokens.ts` defines both `dark` (`Obsidian Metal`) and `light` (`Paper Alabaster`).

| Token | Obsidian Metal (`dark`, default) | Paper Alabaster (`light`) |
| --- | --- | --- |
| `bg` | `#09090C` | `#F6F4EF` |
| `surface1` | `#111115` | `#FFFFFF` |
| `surface2` | `#18181F` | `#ECE8DF` |
| `surface3` | `#202029` | `#E2DDD2` |
| `hairline` | `rgba(255, 255, 255, 0.075)` | `rgba(17, 17, 20, 0.08)` |
| `hairlineStrong` | `rgba(255, 255, 255, 0.14)` | `rgba(17, 17, 20, 0.15)` |
| `specularTop` | `rgba(255, 255, 255, 0.14)` | `rgba(255, 255, 255, 0.96)` |
| `ink` | `#F4F4F6` | `#111114` |
| `ink2` | `#A1A1AA` | `#52525B` |
| `ink3` | `#8A8A96` | `#5C5C66` |
| `accent` | `#22C58B` | `#0B6E4F` |
| `accentInk` | `#032217` | `#FFFFFF` |
| `accentTint` | `rgba(34, 197, 139, 0.12)` | `rgba(11, 110, 79, 0.09)` |
| `accentBorder` | `rgba(34, 197, 139, 0.25)` | `rgba(11, 110, 79, 0.16)` |
| `income` | `#34D399` | `#046C4E` |
| `spendOver` | `#FB7185` | `#B42318` |
| `spendOverInk` | `#111114` | `#FFFFFF` |
| `warn` | `#FBBF24` | `#92400E` |
| `warnInk` | `#111115` | `#FFFFFF` |
| `warnTint` | `rgba(251, 191, 36, 0.12)` | `rgba(180, 83, 9, 0.09)` |
| `backdrop` | `rgba(0, 0, 0, 0.56)` | `rgba(0, 0, 0, 0.45)` |
| `tabBarBg` | `rgba(20, 20, 26, 0.97)` | `rgba(255, 255, 255, 0.97)` |
| `glassSurface` | `rgba(20, 20, 26, 0.78)` | `rgba(255, 255, 255, 0.82)` |
| `glassSurfaceElevated` | `rgba(24, 24, 32, 0.86)` | `rgba(255, 255, 255, 0.90)` |
| `glassRim` | `rgba(255, 255, 255, 0.14)` | `rgba(17, 17, 20, 0.10)` |
| `glassSpecular` | `rgba(255, 255, 255, 0.20)` | `rgba(255, 255, 255, 0.98)` |
| `glassInnerShadow` | `rgba(0, 0, 0, 0.36)` | `rgba(17, 17, 20, 0.06)` |
| `glassPillBg` | `rgba(255, 255, 255, 0.10)` | `rgba(11, 110, 79, 0.10)` |
| `glassPillRim` | `rgba(255, 255, 255, 0.18)` | `rgba(11, 110, 79, 0.22)` |
| `ringColors` | `#22C58B`, `#60A5FA`, `#FBBF24`, `#FB7185`, `#A78BFA` | `#0B6E4F`, `#2563EB`, `#D97706`, `#DC2626`, `#7C3AED` |

## Typography

Kharcha uses a three-family hierarchy defined in `src/theme/typography.ts` and `src/theme/tokens.ts`:

- **Allo** (`Allo-Regular`, `Allo-Medium`, `Allo-SemiBold`, `Allo-Bold`, `Allo-ExtraBold`): Expressive geometric display face for hero rupee/paise figures, section headers, and row titles.
- **Platform Sans** (`bodyType`): System sans-serif for crisp metadata, subtitles, form inputs, and compact badges.
- **SpaceMono** (`monoType`): Monospace face with `fontVariant: ['tabular-nums']` enabled by default for aligned codes, raw SMS bodies, and technical figures.

Dynamic Type (`allowFontScaling`) stays enabled everywhere. Stealth Mode masks rupee figures on demand without shifting layout.

## Layout

Spacing tokens (`Space` in `src/theme/tokens.ts`) follow a 4dp grid (`4`, `8`, `12`, `16`, `20`, `24`, `32`). Touch targets maintain at least `44–48dp` interactive bounds via `hitSlop` on compact controls. 48dp waiver (Wave C C6): icon-only controls keep a deliberate 44dp visual floor (WCAG 2.2 AAA target-size enhanced) instead of Android's 48dp guidance — compact header/sheet rows would churn fleet-wide for no AAA gain; `hitSlop` lifts effective bounds where spacing allows. The per-site waiver registry is enforced by `touchTarget48Invariants.test.mjs`.

## Elevation & Depth

- Surfaces differentiate by tonal step (`bg` → `surface1` → `surface2` → `surface3`) and `hairline` borders rather than heavy drop shadows.
- Floating navigation (`FloatingTabBar`) sits above safe-area bottom insets using `tabBarBg` translucent surfaces and `hairlineStrong` / `accentBorder` active pill framing.

## Shapes

Corner radii (`Radius` in `src/theme/tokens.ts`) scale from compact chips (`sm`) and cards (`md`, `lg`) to modal sheets (`xl`) and capsules (`pill`).

## Components

- **`WavyMeter`** (`src/components/WavyMeter.tsx`): Material 3 Expressive SVG sine-wave progress meter (`height: 14`, `amplitude: 3`, `wavelength: 22`, `strokeWidth: 3.5`) with a wavy active segment for `progress` in `[0, 1]` and a flat `surface3` track remainder.
- **`GroupedList`** (`src/components/GroupedList.tsx`): Shape-based grouped container using `Radius.lg` outer corners, `8` inner corners, and a `2dp` gutter with no hairline dividers.
- **`RollingCurrencyText`** (`src/components/RollingCurrencyText.tsx`): `Animated.Text` enforcing `tabular-nums` with a `TIMING.enterMs` `EASE_OUT` opacity and vertical slide transition whenever the formatted currency string changes.
- **`ExpressiveEmptyState`** (`src/components/ExpressiveEmptyState.tsx`): Centered empty state (`maxWidth: 280`, ~40-character measure) with a one-shot `TIMING.enterMs` `EASE_OUT` fade + scale entrance, `Allo-Bold` heading, and optional `PressableScale` CTA.
- **`SpendingHeatmap`** (`src/components/SpendingHeatmap.tsx`): 30-day (`3 × 10`) spending rhythm grid mapping intensity to 5 opacity steps (`0.08`, `0.25`, `0.48`, `0.72`, `1`), a 7d-vs-prior-7d trend badge, interactive day selection pill, and stealth-mode masking.

## Motion & Haptics

Motion tokens are defined in `src/theme/motion.ts`:

- **`SPRING`**:
  - `snap`: `{ damping: 26, stiffness: 270, mass: 0.9 }` (e.g. `FloatingTabBar` active pill)
  - `bloom`: `{ damping: 23, stiffness: 230, mass: 0.9 }`
  - `pressBtn`: `{ stiffness: 520, damping: 30, mass: 0.72 }`
- **`EASE_OUT`**: `Easing.bezier(0.23, 1, 0.32, 1)`
- **`TIMING`**: `pressMs: 90`, `exitMs: 170`, `enterMs: 260`
- **Pressables (`PressableScale`)**: Scale to `0.97` over `TIMING.pressMs` (`90ms`) with `EASE_OUT`.
- **Tab Transitions**: Bottom tabs use `animation: 'none'` for zero horizontal slide between peer tabs.
- **Haptics & Reduced Motion**: `useReducedMotion()` is respected on every animated component; haptic feedback (`selectionAsync`, `impactAsync`, `notificationAsync`) fires on the same frame as user interaction when enabled.

## Do's and Don'ts

- **Do** use vector icons (`phosphor-react-native` / `react-native-svg`) exclusively; never use emojis as UI icons.
- **Do** use virtualized lists (`FlashList` for large feeds like `Ledger`, or `FlatList`) with `keyExtractor` and memoized `renderItem`; never render long lists with `ScrollView` + `.map()`.
- **Do** wrap `<TextInput>` screens in `KeyboardAvoidingView` and use `UndoToast` instead of `Alert.alert` for reversible actions.
- **Don't** use pure `#000000` or `#FFFFFF` on dark surfaces, disable `allowFontScaling`, or nest cards inside `GroupedList` containers.
