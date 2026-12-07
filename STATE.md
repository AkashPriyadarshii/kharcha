# kharcha-rn — State

## Current Status
- **Stage**: `v1.0.0` GitHub Release Ready (`kharcha-rn` + `kharcha-core` `v0.2.0`)
- **Engine**: `kharcha-core` `v0.2.0` (`uniffi = "0.33.0"`, `cargo test` 95/95 passing)
- **UI**: Obsidian Metal (dark) + Paper Alabaster (light, `Appearance.getColorScheme()` startup default), Apple HIG `FloatingTabBar` (`Pulse`, `Ledger`, `Insights`, `Split`), `Safe-to-Spend` hero, `ProfileSettingsModal`, `AddExpenseModal`, `BudgetLimitModal`, `TransactionEditModal`, `UndoToast`

## Completed
- [x] `AGENTS.md`, `STATE.md`, `DESIGN.md`, `ARCHITECTURE.md`, `CHANGELOG.md` created and synced with live code
- [x] `kharcha-core` `arm64-v8a` + `x86_64` `.so` built via `cargo-ndk` (NDK `28.2.13676358`) and staged with `kharcha_core.kt`
- [x] `modules/kharcha-engine/` Kotlin bridge (`KharchaDb`, `KharchaCapturePipeline`, `KharchaNotificationListenerService`, `KharchaSmsReceiver`, `KharchaEngineModule`)
- [x] Apple HIG `FloatingTabBar`, `Safe-to-Spend`, `ProfileSettingsModal`, `AddExpenseModal`, `BudgetLimitModal`, `TransactionEditModal`, `UndoToast`, `useKharchaStore`, `PressableScale`
- [x] `eslint.config.js` + `npm run lint` (`npx expo lint`) wired with `eslint` `9.39.5` and `eslint-config-expo` `58.0.4`
- [x] Debug APK (`android/app/build/outputs/apk/debug/app-debug.apk`) and `:kharcha-engine:compileDebugKotlin` verified
- [x] Verification: `npm test` 117/117 passing, `npm run typecheck` (`tsc --noEmit`) 0 errors, `cargo test` (`kharcha-core`) 95/95 passing
- [x] `v1.0.0` release docs (`CHANGELOG.md`, `STATE.md`, and GitHub release notes) prepared

## Open / Next
- [ ] Resolve 27 `npx expo lint` findings (20 `react-hooks/*` React Compiler errors, 7 warnings) across `app/` and `src/`
- [ ] Configure release signing keystore and build a signed release APK (`buildTypes.release` intentionally omits `signingConfigs.debug`)
- [ ] Optional Play Store hardening: SQLCipher DB encryption and `eas.json` / CI workflow
