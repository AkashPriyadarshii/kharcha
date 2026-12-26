# DESIGN.md - Kharcha design direction

Direction document for the kharcha-native frontend. `docs/visual-direction.md`
stays the component-level source of truth; this file owns identity, tokens,
dials and the stop list. Evidence: `scratch/scout-10000x-taste.md` (sources there).

## Identity

- Product: a local-first Indian expense tracker. Money data never leaves the phone.
- Personality: precise, calm, private. A ledger you trust, not a dashboard that entertains.
- Metaphor: obsidian and paper - dark mode is polished black metal, light mode is
  warm paper. One emerald accent (#22C58B / #0B6E4F) is the only saturated color
  outside data viz.

## Dials (1-5, set once, revisited only with proof)

| Dial | Value | Why |
|---|---|---|
| ENERGY | 3 | Quiet surfaces; one expressive moment per screen at most. |
| RHYTHM | 3 | Section spacing varies by hierarchy; no uniform padding walls. |
| MOTION | 2 | Micro-feedback only. No entrance animations on high-frequency actions. |

## Tokens (locked)

- Color: one tonal step per card + 10-12% hairline border. ONE accent. Income,
  error and warn always carry a sign or label - never color alone. Chart palette
  = 1 accent + 4 neutrals + Other (max 5 slices + Other).
- Type: money is a component (`MoneyText`, tabular figures). Hero number =
  `headlineLarge`/`displaySmall`; section = `titleMedium`; row = `bodyLarge`;
  meta = `bodyMedium` at >=4.5:1 contrast; eyebrow = `labelSmall` uppercase ~0.08em.
  Max 4 sizes and 2 weights per screen.
- Elevation: 0 shadows. Card = tone + hairline. Sheets/dialogs only at level 2.
  Concentric radii: child radius = 22 - inset. Double-bezel at most once per screen.
- Motion: press 0.97 / 120 ms; state changes 150-200 ms strong ease-out; sheets
  250-300 ms M3 spatial spring; number changes 200 ms; overshoot only on goal
  completion. Reduced motion collapses to 0 ms.

## Stop list (hard)

1. No shadow/glass/gradient depth - tone + hairline only.
2. No second card radius/padding/border on one screen.
3. No decorative category rainbow outside charts and avatars.
4. No entrance animations or loops on readable content.
5. No dashboard-grid home; no red/green without sign or label.
6. No emoji as UI content; no purple/indigo palette as the DEFAULT accent (the Indigo accent variant is an explicit user choice, not a default).

Mechanical enforcement: `NoSlopCheckTest` (app/src/test/.../quality/).

## References (locked)

Finance: Monarch, Copilot Money, CRED NeoPOP, Jupiter, Fi Money, YNAB.
Craft: Linear, Things, Airbnb DLS, Arc. Platform: Material 3 Expressive.

## Proof

Visual changes are proven by Roborazzi JVM screenshots (record -> view the PNG ->
verify), never by claims. Device-only properties (startup ms, jank %, real fonts,
TalkBack feel) stay UNVERIFIED until hardware exists.
