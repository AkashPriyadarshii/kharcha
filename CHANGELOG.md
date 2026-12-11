# Changelog

## [1.0.3] - 2026-12-11

### Profile & Settings screen
- Profile and Settings now render on one screen. `app/profile.tsx` hosts one `ScrollView` and `ProfileSettingsSections`. The separate settings route and `ProfileSettingsModal` are removed.
- The settings search bar is sticky above the scroll area. A search result scrolls to its row anchor and highlights the row.
- Export / backup and Restore / import are each one row. Destructive actions are grouped under Danger zone.
- The Back up pill in the identity header opens the export sheet. It does not scroll the screen.
- App lock timeout is a radio row placed directly under the Biometric App Lock row. It is shown only while biometric lock is on.
- Version `1.0.3`, Android `versionCode 4`.

### CSV import
- CSV import can pick a file from disk with `pickCsvText` (`src/utils/csvFileImport.ts`), in addition to pasted text.
- A rejected CSV row can be edited inline in the error report. Applying a fix reparses the rejected source snapshot with the edited row.

### Fixes
- CSV error reports use physical line numbers. A row reports the physical line where it starts, including when an earlier quoted field spans multiple lines.
- Encrypted restore asks for replacement confirmation after the backup is decrypted and before any ledger write. Cancelling that confirmation writes nothing.
- Encrypted backup passphrases clear from state on cancel, close, success, and error.
- The home theme button cycles `light`, `dark`, and `system` in that order.
- The CSV error report copy action states that the copied report includes full row text and stays in clipboard history.
- Native sync now treats the `ubuntu-latest` workflow build as the canonical `.so` pair. The workflow uploads the built pair as an artifact before the hash gate, logs the resolved `kharcha-core` ref and SHA, and defaults manual dispatch to `main`.

### Verification
- `npm test`: 1107 of 1107 passing, including new settings coverage, theme contrast, anchor scroll, CSV file import, and theme cycle tests.
- `npx expo lint`: exit 0.
- `npx tsc --noEmit`: 0 errors in `app/` and `src/`.

## [1.0.2] - 2026-12-10

### Profile & Settings UX
- Appearance now offers Light / Dark / System in Settings; binary-vs-tri-state conflict removed.
- Fixed Settings search `sectionId` routing; corrected registry names, removed duplicate Unrecognized entry, added Restore encrypted backup.
- Added keyboard avoidance, precise app-lock label/visibility, `Last backup` status separate from Backup JSON, haptic consistency.
- Restore confirmation now discloses raw backup/current counts, possible invalid-row skipping, and matching-settings restoration.
- CSV rejected rows: per-line reasons, first-four preview, copyable full error report, rejected-source snapshot, clearer partial-import status.
- Version `1.0.2`, Android `versionCode 3`.

## [1.0.1] - Unreleased

### Features
- Restore guard: JSON restore now opens a confirmation card (backup count vs on-device count, Export-current-first shortcut) before replacing the ledger; invalid backups are rejected inline with no write.
- About section in Settings: tap-to-copy diagnostics (version/build, device, capture flags, ledger bucket — no financial data), Built by, Report an issue (GitHub, prefilled), Email the developer, Support this project, Website, Source code, open-source licenses dialog, and a Last backup row that runs Backup JSON.
- Added `expo-application`, `expo-device`, `expo-clipboard` (SDK 58); version `1.0.1`, Android `versionCode 2`. Privacy copy now covers user-initiated reports and external links.

### Capture Hardening
- SMS capture: `drainSms` now requests `READ_SMS` + `RECEIVE_SMS` together, so the realtime `KharchaSmsReceiver` actually fires.
- Listener resilience: bound-state tracking (`isNotificationListenerBound`), foreground rebind via `requestRebind`, component-toggle fallback (1.5 s), and a `BOOT_COMPLETED` receiver with immediate toggle.
- Honest listener status in Settings/onboarding (`Reconnecting…` instead of false `Active`).
- UPI/bank notification coverage expanded from 9 to 23 packages (Navi, Jupiter, Fi, Slice, Kiwi, Axis, Kotak, IDFC FIRST, Tata Neu, Super.Money, PayZapp, SBI Pay, Axis Pay).
- Onboarding + Settings guidance for Android 13+ restricted settings on sideloaded installs.
- Fixed stale generated `android/build/generated/autolinking/autolinking.json` (pointed at a previous `kharcha-rn/` checkout) blocking Gradle configuration.

### Verified Checks
- `npm test`: `130/130` passing
- `npx tsc --noEmit`: `0` errors
- `npx eslint` on touched files: no new findings (pre-existing effect/hook findings unchanged)
- `:kharcha-engine:compileDebugKotlin` + `:app:processDebugMainManifest`: exit `0`
- `npm run notices -- --check`: up to date (29 packages)
- Not verified on device: OEM listener unbinding/recovery, boot recovery, restricted-settings dialog, GitHub/mailto handoff

## [1.0.0] - 2026-12-07

### Features
- Initial `kharcha` Expo Prebuild + TypeScript release (`version: "1.0.0"`, `android.versionCode: 1`).
- Integrated `kharcha-core` v0.2.0 (`uniffi 0.33.0`) via `modules/kharcha-engine` Expo Kotlin Module (`arm64-v8a`, `x86_64`).
- Implemented Obsidian Metal (dark) and Paper Alabaster (light) 4-tab UI (`Pulse`, `Ledger`, `Insights`, `Split`) with `FloatingTabBar`, `Safe-to-Spend` hero, `ProfileSettingsModal`, `AddExpenseModal`, `BudgetLimitModal`, `TransactionEditModal`, and `UndoToast`.
- Added on-device notification and SMS capture pipeline (`KharchaNotificationListenerService`, `KharchaSmsReceiver`, `KharchaCapturePipeline`, `KharchaDb`).

### Security Hardening
- Set `android.allowBackup: false` in `app.json` to prevent unencrypted Android cloud/ADB backups.
- Removed `signingConfigs.debug` fallback from `buildTypes.release` so release builds require an explicit release keystore.
- Kept all financial parsing, storage, and telemetry 100% on-device with zero external network calls.

### Verified Checks
- `npm test`: `117/117` passing
- `npm run typecheck` (`tsc --noEmit`): `0` errors
- `cargo test` (`kharcha-core`): `95/95` passing
