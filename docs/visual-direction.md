# Visual direction (design language)

Goal: every screen of the port should look and feel **better than the upstream
reference app** while staying clean-room - behaviour and information
architecture only, never copied code, strings or assets.

## Principles

1. **One card language.** Every grouped surface is a `KharchaCard`: 22dp radius,
   1dp hairline border, 16dp padding, `surface` fill. No ad-hoc backgrounds or
   borders in screens.
2. **Hierarchy before decoration.** A screen reads as title -> section ->
   row title -> meta. Type comes from the Material3 scale (`headlineMedium`,
   `titleLarge`, `titleMedium`, `bodyMedium`, `labelMedium`), never raw `sp`
   sizes in screens.
3. **Money is a component.** All amounts render through `MoneyText`, which owns
   Indian grouping, tabular figures and the single stealth-masking boundary.
4. **Colour means something.** Primary = action/progress, income = green,
   overspend/error = red, warn = amber. Nothing is coloured for decoration.
5. **Calm surfaces, expressive moments.** Defaults are quiet; press feedback
   (`Modifier.pressScale`), progress animation and skeleton shimmer provide the
   motion. No looping animation on readable content.
6. **Accessibility is part of the look.** 48dp minimum targets, text that wraps
   at 200% font scale (no fixed heights around text), spoken labels on every
   actionable row.

## Component map

| Need | Primitive |
|---|---|
| Grouped surface / tappable row | `KharchaCard` |
| Section label + count | `KharchaSectionHeader` |
| Amount, stealth-aware | `MoneyText` |
| Goal / challenge / budget fill | `KharchaProgressBar` |
| Filter or action chip | `KharchaPill` |
| Empty list | `KharchaEmptyState` |
| Loading list | `KharchaSkeleton` |
| Headline number | `KharchaStatTile` |
| Merchant/category initial | `KharchaInitialTile` |
| Tap feedback | `Modifier.pressScale` |

## Per-screen notes

- **Home / Pulse**: hero budget summary first, then sections in the user's
  stored order; skeleton while loading; stat tiles for safe-to-spend and delta.
- **Ledger**: sticky month header, grouped by day, income rows tinted, running
  totals as a stat tile.
- **Insights**: donut card -> where-it-went -> monthly history; drill-down sheet
  uses the same card language.
- **Review / Unrecognized**: count line as a header subtitle, one card per item,
  actions as pills, empty state with the next real action.
- **Plan**: four tabs as pills, one card per bill/goal/challenge/budget with a
  progress bar; edit dialogs keep the same field order as the row.
- **Accounts / Net worth**: stat tiles for assets/liabilities/net, account cards
  with initial tiles, empty state pointing at import.
- **Categories / Learned**: section headers per group, rows with initial tiles,
  destructive actions visually separated.
- **Share card / Reviews**: hero number, then supporting rows; stealth masks
  every figure through `MoneyText`.
- **Settings / capture status**: health rows with status words and semantic
  colour, no raw codes.

## Motion

- Press: 0.97 scale, 120ms.
- Progress: 400ms tween on value change.
- Skeleton: 900ms alpha shimmer, reversed.
- Screen transitions: Material3 defaults; no custom long transitions.

## Anti-patterns

- Raw hex colours or `sp` sizes in screen files.
- Multiple card radii/paddings on one screen.
- Fixed-height containers around text.
- Showing raw machine codes (`uncorroborated`, `TRANSFER`) to the user.
- Masking amounts in one branch but not another (use `MoneyText`).
