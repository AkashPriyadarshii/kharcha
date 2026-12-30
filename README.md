# `kharcha`

**Offline-first Android UPI & SMS expense tracker — built with native Kotlin, Jetpack Compose, R8 shrinking, and a deterministic Rust core (`libkharcha_core.so` via UniFFI).**

Zero cloud servers, zero accounts, zero ad SDKs. Bank SMS and UPI app notifications are parsed on-device into integer paise, deduplicated across channels, and stored locally on your phone. The merged manifest declares **no `INTERNET` permission** and excludes `ACCESS_NETWORK_STATE` and `FOREGROUND_SERVICE`.

[![Website](https://img.shields.io/badge/site-kharcha--site.vercel.app-black?style=flat-square)](https://kharcha-site.vercel.app/)
[![Release](https://img.shields.io/github/v/release/AkashPriyadarshii/kharcha?style=flat-square&label=release&color=16A34A)](https://github.com/AkashPriyadarshii/kharcha/releases/latest)
[![Download APK](https://img.shields.io/badge/Download-Android_APK_(arm64--v8a)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/AkashPriyadarshii/kharcha/releases/latest/download/kharcha-v1.0.11-arm64-v8a.apk)
[![Downloads](https://img.shields.io/github/downloads/AkashPriyadarshii/kharcha/total?style=flat-square&label=downloads)](https://github.com/AkashPriyadarshii/kharcha/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B_(API_26%2B)-informational?style=flat-square&logo=android)](https://github.com/AkashPriyadarshii/kharcha/releases/latest)
[![License: Proprietary](https://img.shields.io/badge/License-Proprietary-red.svg?style=flat-square)](LICENSE)

---

## Download & Install (`v1.0.11`)

1. Download **[kharcha-v1.0.11-arm64-v8a.apk](https://github.com/AkashPriyadarshii/kharcha/releases/latest/download/kharcha-v1.0.11-arm64-v8a.apk)** (`~4.53 MB`, Android 8.0+ / `arm64-v8a`, `com.akashpriyadarshii.kharcha` `versionCode 11`, signed & `apksigner`-verified). *(Emulator build: `kharcha-v1.0.11-x86_64.apk`.)*
2. Verify checksum (optional — compare against the published GitHub Release asset digest):
   ```powershell
   Get-FileHash .\kharcha-v1.0.11-arm64-v8a.apk -Algorithm SHA256
   ```
3. Allow **Install unknown apps** when prompted by Android and open the APK. *(If upgrading from a debug build, uninstall the debug build first.)*

---

## App Showcase

| **Pulse** | **Ledger** | **Insights** | **Split** | **Profile & Privacy** |
| :---: | :---: | :---: | :---: | :---: |
| <img src="app/src/test/screenshots/pulse-happy-dark.png" width="170" alt="Pulse"> | <img src="app/src/test/screenshots/ledger-populated-dark.png" width="170" alt="Ledger"> | <img src="app/src/test/screenshots/insights-populated-dark.png" width="170" alt="Insights"> | <img src="app/src/test/screenshots/split-bill-populated-dark.png" width="170" alt="Split"> | <img src="app/src/test/screenshots/profile-populated-dark.png" width="170" alt="Profile"> |

---

## `v1.0.8` vs `v1.0.7` (Measured on `RMX5061`, Android 17, 120Hz)

| Metric | `v1.0.7` (Expo RN) | **`v1.0.8` (Native Kotlin + Compose + R8)** | Delta |
|---|---:|---:|---:|
| **APK Size** | `45.81 MB` | **`9.65 MB`** | **−78.9%** |
| **Memory (`TOTAL PSS`)** | `170.0 MB` | **`51.9 MB`** | **−69.5%** |
| **Launch Time** | `510 ms` cold | **`220 ms` warm** (`R8`) | **−56.9%** |
| **Janky frames (`gfxinfo`)** | `1.3–1.8%` | **`1.55%`** (`1.11%` legacy) | 120Hz-ready |
| **Frame percentiles** | — | **`p50 7ms · p90 8ms · p95 9ms · p99 23ms`** | 2 slow UI frames |
| **Network Permissions** | Expo baseline | **None (`aapt2` verified)** | Hardened |

---

## Key Features

- **Safe-to-Spend Daily Pace (`Pulse`):** Monthly target with inline **Edit monthly target** dialog, even-pace burn indicator, inline 30-day SMS inbox scan with live progress & cancel, unparsed-message prompt, needs-review card, recent activity, and full 30-day rhythm grid.
- **On-Device SMS & Notification Capture:** Parses Indian bank SMS and UPI app alerts (`GPay`, `PhonePe`, `Paytm`, `BHIM`, `CRED`, etc.), deduplicates cross-channel SMS + notification pairs, rejects OTPs pre-parse, and posts local `transactions-logged` notifications with a **`Not an expense`** quick action.
- **Full Ledger & Search (`Ledger`):** Grouped day cards, instant search (`focusSearch`), type/category filters, sorting, multi-select batch actions, in-app edit/reclassify sheets, CSV export, and accurate income-only / transfer-only day headers.
- **Analytics & Budgets (`Insights`):** Spend breakdown donut, category budgets, month outlook projection, recurring subscription detection, period reviews, and `PixelCopy`-captured Share Card PNGs.
- **Bill Split & UPI Deep Links (`Split`):** Equal/custom bill splitting, recent-transaction quick picks, debt simplification, and per-creditor `upi://pay` settle-up links.
- **Android Platform Integration:** 5 home-screen widgets (`SpendingSummary`, `RecentTransactions`, `QuickAdd`, `BudgetRing`, `NextBills`), quick-settings tile, app shortcuts, local bill-reminder workers, and classic `1024×1024` adaptive launcher icons.

---

## Security & Privacy Architecture

- **100% Offline Invariant:** CI verifies every build via `aapt2 dump permissions` to guarantee `INTERNET`, `ACCESS_NETWORK_STATE`, and `FOREGROUND_SERVICE` are absent from the merged APK.
- **Encrypted Local Backups:** Backups use `PBKDF2-HMAC-SHA256` (600k iterations) + `AES-256-GCM` locally, with `android:allowBackup="false"`.
- **Fail-Closed Stealth & App Lock:** Biometric/device-credential lock with app-switcher privacy curtain. Transaction-alert notifications default to masked (`cachedStealth = true`) until the persisted stealth preference loads on cold start.
- **Pre-Parse OTP Rejection:** Both Kotlin (`KharchaCapturePipeline.kt`) and Rust (`kharcha-core`) reject OTP and promotional messages before parsing.
- **True Wipe:** Confirming `WIPE` executes `DELETE FROM transactions`, `PRAGMA wal_checkpoint(TRUNCATE)`, `VACUUM`, and clears unrecognized buffers.

---

## Architecture Overview

```text
┌──────────────────────────────────────────────────────────┐
│          Jetpack Compose UI (`app/`)                     │
│   Pulse · Ledger · Insights · Split · Profile · Widgets  │
└────────────────────────────┬─────────────────────────────┘
                             │ ViewModels & Flows (`data/`)
┌────────────────────────────▼─────────────────────────────┐
│        Android Native Engine (`engine/`)                 │
│  KharchaSmsReceiver · NotificationListener · KharchaDb   │
└────────────────────────────┬─────────────────────────────┘
                             │ UniFFI (JNI)
┌────────────────────────────▼─────────────────────────────┐
│          Rust Core (`libkharcha_core.so`)                │
│  parseCapture · checkCapture · splitBill · simplifyDebts │
└──────────────────────────────────────────────────────────┘
```

| Module | Purpose |
|---|---|
| `app/` | Jetpack Compose UI, Navigation, ViewModels, 5 widgets, notifications, R8 config |
| `engine/` | SMS/notification capture pipeline, SQLite storage (WAL), Rust `kharcha-core` UniFFI bindings |
| `data/` | Repository implementation, revision invalidation flows, DataStore settings |
| `logic/` | Pure Kotlin/JVM finance math, filters, CSV/XLSX import, backup helpers |

See [DESIGN.md](DESIGN.md) for tokens, motion dials, and the stop list, and [docs/visual-direction.md](docs/visual-direction.md) for component mapping.

---

## Development & Verification

Requires JDK 21 and Android SDK (`compileSdk 37`, `targetSdk 36`, `minSdk 26`).

```bash
# Unit tests (logic, data, app)
./gradlew :logic:test :data:testDebugUnitTest :app:testDebugUnitTest

# Debug APK
./gradlew :app:assembleDebug

# R8-optimized preview APK (debug-signed for local device testing)
./gradlew :app:assembleReleasePreview
```

---

## Limits & Non-Goals

- **Android `arm64-v8a` only:** Release APK targets `arm64-v8a` phones running Android 8.0+ (API 26+).
- **No Cloud Sync / Bank Login:** By design, Kharcha never connects to bank APIs or Account Aggregators; backups are local manual/encrypted exports.
- **On-Device Heuristic Categorization:** Deterministic rules cover common Indian merchants; custom edits are preserved via `userEdited`.

---

## License & Copyright

**Proprietary — All Rights Reserved.**  
Copyright © 2026 **Akash Priyadarshi (`AkashPriyadarshii`)**. See [LICENSE](LICENSE) for full terms. No copying, redistribution, modification, or commercial use is permitted without written consent.

---

## Author & Ecosystem

- [`kharcha-core`](https://github.com/AkashPriyadarshii/kharcha-core) — Deterministic Rust UPI/SMS parser & debt-simplification core
- [`jev-curate`](https://github.com/AkashPriyadarshii/jev-curate) — High-throughput dataset sifter in Rust & Python
- [`jev-seo`](https://github.com/AkashPriyadarshii/jev-seo) — Rust SEO/GEO CLI & 19-tool MCP server

**Author:** **Akash Priyadarshi** — Patna, Bihar, India · [GitHub](https://github.com/AkashPriyadarshii) · [Portfolio](https://akashpriyadarshi.is-a.dev) · [LinkedIn](https://linkedin.com/in/akash-priyadarshii) · [Resume](https://akashpriyadarshii.github.io/Resume/) · [X](https://x.com/Akash__ydv001)
