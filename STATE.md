# kharcha-rn — State

## Current Status
- **Stage**: Live on Device (`T8EUQK7DUKOBXK5L`), Apple HIG UI + Rust Core Active
- **Engine**: `kharcha-core` `v0.2.0` (`uniffi = "0.33.0"`)
- **UI**: Obsidian Metal (dark) + Paper Alabaster (light), Apple HIG `FloatingTabBar` (`Pulse`, `Ledger`, `Insights`, `Split`), `Safe-to-Spend` hero, `ProfileSettingsModal`, `AddExpenseModal`, `BudgetLimitModal`, `TransactionEditModal`, `UndoToast`

## Completed
- [x] `AGENTS.md`, `STATE.md`, `DESIGN.md`, `ARCHITECTURE.md`, `CHANGELOG.md` created
- [x] `kharcha-core` `arm64-v8a` + `x86_64` `.so` built via `cargo-ndk` (NDK `28.2.13676358`) and staged with `kharcha_core.kt`
- [x] `modules/kharcha-engine/` Kotlin bridge (`KharchaDb`, `KharchaCapturePipeline`, `KharchaNotificationListenerService`, `KharchaSmsReceiver`, `KharchaEngineModule`)
- [x] Apple HIG `FloatingTabBar`, `Safe-to-Spend`, `ProfileSettingsModal`, `AddExpenseModal`, `BudgetLimitModal`, `TransactionEditModal`, `UndoToast`, `useKharchaStore`, `PressableScale`
- [x] Deployed and verified live on `T8EUQK7DUKOBXK5L`

## Open / Next
- [ ] Run full pre-launch verification (`npx tsc --noEmit`, `node --test src/utils/money.test.mjs`, and device smoke tests) before release.
