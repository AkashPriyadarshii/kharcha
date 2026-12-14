# Changelog

## [1.0.7] - 2026-12-14

Big patch: true-auto 120Hz, motion system, parser correctness (live double-leg repro fixed), data-safety hardening, capture-drain performance, share-intent quick-add, bill reminders, accessibility completion.

### Display & motion
- True-auto 120Hz: Kotlin frame-rate vote in the engine module (Android 15+ ARR category vote auto-steps 60↔120 with activity; sticky `preferredRefreshRate` fallback for pre-ARR devices; <90Hz panels untouched, API<30 safe no-op). Reanimated already ticks at display rate.
- Velocity-continuous springs: pan sheets, transaction-row settle and tab pill now inject gesture velocity instead of using it only as a dismiss threshold; sheet backdrops fade with drag instead of popping on unmount.
- TransactionRow uses tint press feedback; tab bar gains press feedback and loses its tab-switch haptic (zero-nav-haptics taxonomy now enforced there too); reduced-motion switches stack transitions to fade. Ledger rows deliberately stay animation-free (recycle-safe), day-group edges precomputed.

### Parser & core (kharcha-core 0.3.0)
- JioAutoPay double-leg fix: "credited to <biller>" no longer books as income (real-device repro: MyJio ₹931.51 debit + phantom UPI income); refund-worded credits still book. Genuine-refund negative corpus included.
- Sender-trust booking gate: untrusted senders never book (queued for review); phishing copies from personal numbers no longer book.
- `direction_ambiguous` and staged `reversal` info signals; BOB balance-fragment tagging, Bihar truncation signal, Airtel pair corpus, failed-vs-reversed corpus.
- Batch `parse_capture_outcomes` FFI; FFI input caps on all exports; lazy lowercase in parse path.
- Capture drain: rules JSON parsed once (cached), unchanged rule syncs skipped, chunked batch parse + dedupe prefetch + batch inserts, realtime FFI guards, atomic privacy wipe.

### Data safety & security
- Backup PBKDF2 raised to OWASP 600k iterations (file-stored, zero migration; legacy envelopes still open) and passphrase floor enforced at the crypto layer (12 chars; decrypt unchanged for legacy short passphrases).
- `dataExtractionRules`: cloud backup and device-transfer both excluded (allowBackup=false alone no longer governs D2D).
- SheetJS pinned to fixed 0.20.2 CDN build (CVE-2023-30533, CVE-2024-22363); merged FCM messaging service removed (local notifications only).
- Split money-safety: invalid balances block, payee VPA keyed by stable id + format validation.

### Features
- Share-intent quick-add: shared payment text parses on-device (Rust outcome), prefills the add-expense form behind an explicit confirm (secret-context veto, non-payment honest path, duplicate-share idempotent). Never auto-books.
- Bill & card-due reminders (opt-in): local notifications at due−3d/−1d/day 09:00 (inexact, no exact-alarm permission), paid suppression, overdue once-ever, reschedule on focus/foreground/reboot. Permission requested only from the explicit Reminders toggle.
- Review inbox sorted by confidence (risk-ranked queue) with plain-word reasons; persisted correction event counters (approve-as-is vs fix vs edit-never-flagged).
- Balance-gap cards: persistent balance deltas collapse into one dismissible "likely missing ≤₹500 no-SMS txn" card (never auto-booked). Per-merchant MAD outlier facts in Insights.
- Editable amount in transaction edit (identity-preserving), instant sheet close on save (1100ms pill lockout removed), Calendar day → Ledger date-filtered link, Restore JSON document picker, post-import CSV row fixes now importable.

### Accessibility
- Dialog/sheet return-focus wired at all major call sites (P2-1 completed); settled-value live regions on Pulse and Ledger; sub-44dp icon targets raised (44dp visual floor waived in census); contrast extended to ring/category/placeholder/warn fills (two tokens darkened to pass); honest capture gating off-Android.

### Verification
- `npm test` @ `f3be69d`: 1629 pass / 0 fail. `npx tsc --noEmit`: 0. `npx expo lint`: 0. Plain `npm ci` clean on npm 12.
- Core: `cargo test` 406 pass; `cargo clippy --all-targets -- -D warnings`: 0.
- Fresh-context auditor: SAFE (all findings closed with pinning tests).
- Device gates (120Hz proof, TalkBack walk): pending at changelog time — see release notes.

## [1.0.6] - 2026-12-13

Performance and startup patch on top of v1.0.5.

### Startup
- Splash gate gets a 3000ms failsafe: if hydration or font loading stalls asynchronously, the gate opens with defaults instead of stranding the native splash (observed cold-relaunch hang). Fonts-error path now hides the splash. `syncNativeRules` (sync UniFFI) is deferred off the hydration path in `hydrateSettings` (double-rAF, try-wrapped) so it cannot block the render/splash-hide that follows the hydration `set()`.

### Bundle
- Phosphor icons via per-icon deep imports (barrel banned by invariant test) instead of the whole `phosphor-react-native` barrel.
- SheetJS (`xlsx`) loads lazily via dynamic `import()` at statement file-pick time instead of at module load.
- Release: `shrinkResources` on, unused GIF/WebP natives off (`plugins/withPerfGradleProps.js`).
- Dropped unused direct deps `expo-symbols` (fully removed) and `react-native-quick-base64` (direct dep only; still transitive via `react-native-quick-crypto`, so its native module remains autolinked). OSS notices regenerated.

### Rendering
- Ledger: stable `renderItem` across selection toggles (event-time `selectedIdsRef` sync), `getItemType`, `drawDistance={800}`.
- `PressableScale` wrapped in `React.memo`.
- Unrecognized list mounts at most 50 rows plus a footer; remainder reveals after acting.
- Insights: recurring-row keys no longer include the array index.

### Verification
- `npm test` @ `9166691`: 1444 pass / 0 fail / 1 skip (1445 total).
- `npx tsc --noEmit`: exit 0. `npx expo lint`: exit 0.
- Release APK (arm64-v8a): 47,743,477 B (v1.0.5: 55,456,874 B, −13.9%), versionName 1.0.6 / versionCode 7, zipalign -P 16 clean, signed (real keystore).
- On-device (RMX5061, release): cold start TotalTime ×5 = 611/428/623/495/530 ms (median 530 ms); splash released <300 ms after launch in timed captures; Ledger scroll jank 2.93% (580 frames, p95 12 ms, p99 14 ms); PSS 160,666 KB after settle. Fresh-install SMS scan repopulated the ledger (15 transactions from 128 messages) in the same session.

## [1.0.5] - 2026-12-11

Hotfix: release builds crashed on startup (`NoSuchMethodException: androidx.work.impl.WorkDatabase_Impl.<init>`) because R8 stripped Room's reflective `WorkDatabase_Impl` constructor — no WorkManager/Room keep rules existed. Affects fresh installs of v1.0.4 (and latent in earlier releases). Fix: `plugins/withWorkManagerKeepRules.js` appends `-keep` rules for `WorkDatabase_Impl` and all `RoomDatabase` subclasses to `proguard-rules.pro` at prebuild time. No JS/TS changes.

## [1.0.4] - 2026-12-11

Frontend 100x programme on the merged Profile/Settings screen (PR #24–#33, merged on `main` @ `896fd98`) after `v1.0.3` (`7fc723c`).

### Visual system (PR #24, #26)
- Unified `SettingsSection` / `SettingsRow` / `Dialog` components (`src/components/SettingsSection.tsx`, `src/components/SettingsRow.tsx`, `src/components/Dialog.tsx`) and Type token cleanup (`4474e31`).
- Budget ratchet re-applied to the measurement guards; Encrypted backup sheets moved onto the shared `Dialog`; caption alias for `rowSub`; lock-timeout divider (`74756b1`). Encrypted action buttons and solid radio options get `minHeight` 48 (`79e5d90`).

### Performance & measurement guards (PR #25, #27)
- Measurement guardrail tests for registry, selectors, literals, haptics, and motion budgets (`src/utils/measurementGuards.test.mjs`, `literalBudget.test.mjs`, `hapticTaxonomy.test.mjs`, `motionGuard.test.mjs`) (`82eb753`).
- Profile performance: length selectors, conditional Dialog mounts, stable sections boundary (`02ec758`).

### Micro-interactions (PR #28)
- Tint press feedback, dialog timing, highlight fade, and LayoutAnimation expansions (`7df9409`).

### Content (PR #29)
- Pluralization pack, error next-steps copy, and encrypted-sheet scroll (`dd63db4`).

### Haptics (PR #30, #31, #33)
- Haptics taxonomy sweep: `selectionAsync` on value change, `notificationAsync` on outcomes, zero navigation haptics (`58ca116`, `6688b11`). Memo-scope callsites 66 -> 42, then 41 after PR #33 (`src/utils/hapticTaxonomy.test.mjs:62-64`).

### Accessibility (PR #32, #33)
- Live regions, 19/19 settings-search landings, label==visible text, `lineHeight` de-pin (5 sites), 44pt touch targets (`42d27d4`). Default `lineHeight` is no longer pinned in `src/theme/typography.ts:117-120`.
- Verifier fixes: disabled-state opacity pack (`surface3`), visible hints, About title, XS stragglers (`6556336`).

### Verification
- `npm test` @ `896fd98`: 1139 pass / 2 skip / 0 fail (1141 total, 85 test files). The 2 skips are the deferred `a11yInvariants` specs — H-width lock-timeout column (`src/utils/a11yInvariants.test.mjs:252`) and dialog-focus protocol (`src/utils/a11yInvariants.test.mjs:293`).
- `npx tsc --noEmit`: exit 0. `npx expo lint`: exit 0.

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
