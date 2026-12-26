# Changelog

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
