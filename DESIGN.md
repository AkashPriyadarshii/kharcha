# kharcha-rn — Design System (`Obsidian Metal` & `Paper Alabaster`)

Synthesized from mined references (`02-apple-hig-mobile.md`, `03-unslop-rn-polish.md`, `04-rn-skia-motion-tokens.md`, `05-fintech-charts-md3.md`, `07-premium-ui-psychology.md`, `08-material-ui-and-expo-exact.md`).

## 1. Color Tokens (Halation-Free Dark + Warm Alabaster Light)
- **Obsidian Metal (Dark, Default)**:
  - Never pure `#000000` or `#FFFFFF` (prevents halation).
  - `bg: #09090C`, `surface1: #111115`, `surface2: #18181F`, `surface3: #202029` ("Lighter is Higher" elevation).
  - `hairline: rgba(255,255,255,0.075)`, `specularTop: rgba(255,255,255,0.09)` (1px top-edge rim).
  - `ink: #F4F4F6`, `ink2: #A1A1AA`, `ink3: #63636E`.
  - `accent: #22C58B` (desaturated emerald), `income: #34D399`, `spendOver: #FB7185`, `warn: #FBBF24`.
- **Paper Alabaster (Light)**:
  - `bg: #F6F4EF`, `surface1: #FFFFFF`, `surface2: #ECE8DF`, `surface3: #E2DDD2`.
  - `hairline: rgba(17,17,20,0.08)`, `specularTop: rgba(255,255,255,0.95)`.
  - `ink: #111114`, `ink2: #52525B`, `ink3: #8E8E98`.
  - `accent: #0B6E4F`, `income: #059669`, `spendOver: #D92D20`, `warn: #B45309`.

## 2. Typography & Visual Hierarchy
- **Hero Balance**: `44sp` bold, `-1.8` tracking, dimmed `.00` paise (`24sp` in `ink3`), `fontVariant: ['tabular-nums']`.
- **Dynamic Type**: `allowFontScaling` stays `true` everywhere (never `allowFontScaling={false}`).
- **Grouped Surfaces**: Transactions share one `22dp` rounded container with `StyleSheet.hairlineWidth` dividers (no stacked per-row cards or nested cards).
- **Stealth Mode**: 1-tap eye toggle blurs/masks all rupee balances.

## 3. Motion, Gestures & Haptics (`animate-expo` + `04-rn-skia-motion-tokens.md`)
- **Bottom Tabs**: `animation: 'none'` (zero slide between peer tabs).
- **Pressables**: `scale(0.97)` in `120ms` `cubic-bezier(0.23, 1, 0.32, 1)`, `48dp` Android touch target (`hitSlop`).
- **Springs**: `snap: { damping: 26, stiffness: 270, mass: 0.9 }`, `bloom: { damping: 23, stiffness: 230, mass: 0.9 }`.
- **Haptics**: Same-frame causality (`selectionAsync()` on filter chips, `impactAsync(Light)` on sheet snap, `notificationAsync(Success)` on manual save).
- **Reduced Motion**: `useReducedMotion()` respected on every animated component.

## 4. Anti-Slop Floor (`03-unslop-rn-polish.md`)
- Vector icons only (`phosphor-react-native` / `react-native-svg`); zero emojis as UI icons.
- Virtualized lists (`FlatList` / `FlashList` with `keyExtractor` & memoized `renderItem`); never `ScrollView` + `.map()`.
- `KeyboardAvoidingView` on every `<TextInput>` screen; Undo toast instead of `Alert.alert` for reversible actions.
