# Changelog

## [1.0.0] - 2026-12-07

### Features
- Initial `kharcha-rn` Expo Prebuild + TypeScript release (`version: "1.0.0"`, `android.versionCode: 1`).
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
