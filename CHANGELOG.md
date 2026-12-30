# Changelog

## [1.0.11] - 2026-12-30

### APK Size & Performance
- **APK size (`arm64-v8a`):** `9.68 MB` (`v1.0.10`) -> **`4.53 MB`** (`4,746,814 B`, `releasePreview` R8, **−53.2%**; **−90.1%** from `v1.0.7` Expo `45.81 MB`).
- Converted all `242` bundled brand logos (`assets/logos/`) from PNG (`2,089.3 KB`) to WebP q85 (`466.9 KB`, **−77.7%**).
- Enabled per-ABI APK splits (`arm64-v8a`, `x86_64`) and `packaging.jniLibs.useLegacyPackaging = true` (16 KB ELF page alignment preserved: `0x4000` on all 4 `LOAD` segments).

### Privacy, Money Safety & Reliability
- `BillReminderNotifications.post()`: removed `runBlocking` (was reachable on `Dispatchers.Main`), masks on `stealth || appLockEnabled` once on `Dispatchers.IO`, sets `VISIBILITY_PRIVATE` + redacted `publicVersion`.
- `WidgetPass`: masks amounts when `stealth || appLockEnabled`.
- `KharchaDb`: added `CHECK(amount_paise > 0 AND amount_paise <= $MAX_SAFE_AMOUNT_PAISE)` on `onCreate` and throws `SQLiteConstraintException` to preserve `KharchaCapturePipeline`'s row-drop fallback.
- `KharchaApp`: rethrows `CancellationException`; `TransactionAlertReceiver`: routes `softDelete` through `KharchaRepositoryImpl` with `Log.w` catch.
- `Money.safeAbsPaise` (prevents `Long.MIN_VALUE` wrap across `Money`, `CsvBuild`, `ExportData`, `SplitScreenState`), exact integer `formatPaiseWhole`, `Math.addExact` in `LedgerTotals`/`AccountBalance`, `BigDecimal` (`DECIMAL128`) in `AmountExpr`/`LoansState`, exact integer/BigDecimal parsing in `CategoriesScreen`, and `StatementXlsx.kt` `76 -> 0` `!!` assertions.

### UI, Tests & CI
- `Theme.kt`: aligned `22.dp` cards and `0.10f` dark hairline; spring `pressScale`, `Accelerate` exit easing, `Pulse`/`Split` FAB & bottom-inset clearance, whole-rupee daily pace, deduplicated `Category Budgets`, square heatmap cells, narrow `Ledger` scroll fade + stroke icons.
- Added `scripts/verify-kharcha`, `:app:lintDebug` (`abortOnError = true`), `permissions: contents: read` on `ci.yml`, split-APK verification in `ci.yml`/`release.yml`, and hardened `NoSlopCheckTest`.
- Verified: **`2,238/2,238` unit tests** (`logic: 1059 · data: 219 · app: 960`), `:app:lintDebug` `0` errors, `0` `INTERNET`/`ACCESS_NETWORK_STATE`/`FOREGROUND_SERVICE` permissions.

---

## [1.0.8] - 2026-12-26

Complete native Android rewrite: Kotlin + Jetpack Compose + R8 + Rust `kharcha-core` (UniFFI). Removes the Expo / React Native runtime entirely while preserving the zero-`INTERNET` offline privacy invariant.

### Performance & Size (measured on `RMX5061`, Android 17, 120Hz)
- **APK size:** `45.81 MB` (`v1.0.7` Expo) -> **`9.65 MB`** (`releasePreview` R8, **−78.9%**).
- **Memory (`TOTAL PSS`):** `170 MB` -> **`51.9 MB`** (**−69.5%**).
- **Warm launch (`am start -W`):** `719 ms` (debug) -> **`220 ms`** (R8).
- **120Hz frame times (`gfxinfo`):** `p50 7ms · p90 8ms · p95 9ms · p99 23ms`, `1.55%` janky (`1.11%` legacy), `2` slow UI-thread frames (down from `90` in debug).
- Enabled R8 (`isMinifyEnabled = true`, `isShrinkResources = true`), exported `engine/consumer-rules.pro` via `defaultConfig.consumerProguardFiles`, wired `app/compose_compiler_config.conf`.
- Root `KharchaReducedMotionProvider` (eliminates per-widget `Settings.Global` IPC), off-main `MainActivity` listener/widget IPC, async `BrandLogoCache` PNG decode (`LruCache(128)`), immutable `DateTimeFormatter` in `LedgerScreen`, draw-phase `pressScale` / `KharchaProgressBar` / tab-pill color.

### Features & Fixes
- **Inline SMS scan** on Pulse (`↻` button & unparsed card) with live `(examined, saved)` progress, cancel, and error states; **Onboarding Step 3** live 30-day SMS scan when `READ_SMS` + `RECEIVE_SMS` are granted.
- **Realtime UI sync:** `unrecognizedRevisions` Flow, repository mutation revision bumps, `ingestBatch` revision emission, `KharchaAppShell` live review badge updates, `ON_RESUME` listener recovery.
- **Local transaction-logged notifications** (`transactions-logged` channel, cold-start hook in `KharchaApp`, stealth masking, `Not an expense` quick action, cached `@Volatile` stealth flag without `runBlocking`).
- **Edit monthly target dialog** directly on Pulse hero (`of ₹30,000 · Edit` -> `MONTHLY_LIMIT_KEY`).
- **PixelCopy Share Card capture:** pixel-perfect PNG output on Android 17 / MediaTek.
- **Navigation & UI polish:** fixed `Insights -> Ledger` tab trap, separated `onOpenSearch` (`focusSearch=true`) from `onOpenLedger`, wired Calendar `View in Ledger`, fixed `QuickAddSheet` Income auto-category & removed mic button, unified `KharchaBackHeader` on `ShareCardScreen`/`RulesScreen`, killed oval/egg shapes app-wide (`extraLarge = 20.dp`), fixed Ledger income-only/transfer-only day headers, fixed `WavySpendMeter` stealth `contentDescription`, full 30-day `rhythmCounts`.

---

## [1.0.7] - 2026-12-14

Previous Expo / React Native release (true-auto 120Hz, `kharcha-core` 0.3.0 JioAutoPay & sender-trust gate, PBKDF2 600k encrypted backups, share-intent quick-add, bill reminders, accessibility pass).
