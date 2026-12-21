# ADR-001: Stealth is a screen parameter until a privacy store exists

Status: implemented (`225dc5f`)
Date: 2026-12-21

## Context

The JS app persists `stealth` in the single settings blob and reads it from the
store in ~15 screens and components. The native port has no settings store
wired into every route yet, so screens that need masking accept
`stealth: Boolean = false` and mask through one boundary (`MoneyText`, or a
`•••••` constant where a preformatted string already carries the mask).

## Decision

1. Keep `stealth` as an explicit, defaulted screen parameter; never read a
   global from a composable directly.
2. Mask only at one boundary per screen: `MoneyText` when a paise value
   exists, otherwise the existing masked-string helper.
3. Do not invent a store key per screen. When privacy mode is implemented, add
   one `PrivacyStore` backed by `SettingsStore` (`privacy.stealth`) and pass it
   down from the shell.

## Consequences

- Every screen is already testable with stealth on and off.
- No masked amount can leak through a forgotten branch, because masking is a
  component boundary rather than scattered conditionals.
- Stealth is toggled from Profile and collected once by the shell
  (`PrivacyStore` over `privacy.stealth`); every screen receives it as a
  parameter and masks at one boundary.
