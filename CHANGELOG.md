# Changelog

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
