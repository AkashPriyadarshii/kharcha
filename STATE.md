# kharcha — State

## Current Status
- **Stage**: `v1.0.0` GitHub Release Ready (`kharcha` + `kharcha-core` `v0.2.0`)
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
- [x] Restore guard (`v1.0.1`, implemented in working tree 2026-12-09 — uncommitted): JSON restore opens a confirmation card (backup vs on-device counts, export-current shortcut); invalid backups rejected inline, no write. `src/utils/backupPreview.ts` + tests, card in `ProfileSettingsModal.tsx`. Plan in `docs/plans/2026-12-09-restore-guard.md`
- [x] About / support surface (`v1.0.1`, implemented in working tree 2026-12-09 — uncommitted): ABOUT group in Settings (copy diagnostics, Built by, Report/Email/Support/Website/Source, OSS licenses dialog, Last backup), `lastBackupAtMs` device-local in store, `scripts/generate-notices.mjs` (29 packages), `.github/ISSUE_TEMPLATE/bug_report.yml`, version `1.0.1` / versionCode `2`. Plan in `docs/plans/2026-12-09-about-section.md`
- [x] Capture hardening (`v1.0.1`, implemented in working tree 2026-12-09 — uncommitted): `requestMultiple([READ_SMS, RECEIVE_SMS])`; listener bound-state + `isNotificationListenerBound`/`rebindNotificationListener`; foreground rebind on AppState active; component-toggle fallback after 1.5 s; `KharchaBootReceiver` on `BOOT_COMPLETED` (manifest + permission); honest `Reconnecting…` status; restricted-settings guidance in onboarding + Settings; UPI packages 9 → 23 (verified IDs). C8 Rust-core vendoring deferred. Plan in `docs/plans/2026-12-09-capture-hardening.md`
- [ ] Release `v1.0.1`: retro-tag `v1.0.0` at `8d8223f` or leave untagged (still unanswered), device smoke pass (restore card, listener recovery after swipe/reboot, restricted-settings flow, external links, copy, licenses scroll), signed APK via release workflow on tag (keystore secrets already set), then commit/tag/push on explicit approval
- [x] Resolve 28 `npx expo lint` problems (21 errors, 7 warnings) — fixed in working tree 2026-12-09 (render-adjustment pattern for setState-in-effect, derived refs, deps/entities/array-types); verified `npx expo lint` exit 0, `tsc` 0, tests 131/131. Lands with the `v1.0.1` PR, which turns the blocking CI lint job green
- [x] Configure release signing keystore — exists locally (`android/app/keystore.properties`, gitignored), pushed to GitHub Secrets `KHARCHA_KEYSTORE_*` via `gh secret set` 2026-12-09, env-signing contract in `android/app/build.gradle` + `plugins/withReleaseSigning.js` for CI prebuilds. First signed APK builds when `v1.0.1` is tagged (release workflow)
- [ ] Optional Play Store hardening: SQLCipher DB encryption (CI workflow done — PR #17 merged)
