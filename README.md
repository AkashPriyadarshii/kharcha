# `kharcha` (`v1.0.8` — Native Kotlin + Compose)

**Offline-first Android UPI & SMS expense tracker — native Kotlin, Jetpack Compose, R8-optimized, and a deterministic Rust core (`libkharcha_core.so` via UniFFI).**

Zero cloud servers, zero accounts, zero ad SDKs. Bank SMS and UPI app notifications are parsed on-device into integer paise, deduplicated across channels, and stored locally on your phone. The merged manifest declares **no `INTERNET` permission** and strips `ACCESS_NETWORK_STATE` and `FOREGROUND_SERVICE`.

[![Website](https://img.shields.io/badge/site-kharcha--site.vercel.app-black?style=flat-square)](https://kharcha-site.vercel.app/)
[![Release](https://img.shields.io/github/v/release/AkashPriyadarshii/kharcha?style=flat-square&label=release&color=16A34A)](https://github.com/AkashPriyadarshii/kharcha/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B_(API_26%2B)-informational?style=flat-square&logo=android)](https://github.com/AkashPriyadarshii/kharcha/releases/latest)
[![License: Proprietary](https://img.shields.io/badge/License-Proprietary-red.svg?style=flat-square)](LICENSE)

---

## `v1.0.8` vs `v1.0.7` (Measured on `RMX5061`, Android 17, 120Hz)

| Metric | `v1.0.7` (Expo RN) | **`v1.0.8` (Native Kotlin + Compose + R8)** | Delta |
|---|---:|---:|---:|
| **APK Size** | `45.81 MB` | **`9.65 MB`** | **−78.9%** |
| **Memory (`TOTAL PSS`)** | `170.0 MB` | **`51.9 MB`** | **−69.5%** |
| **Launch Time** | `510 ms` cold | **`220 ms` warm** (`R8`) | **−56.9%** |
| **Janky frames (`gfxinfo`)** | `1.3–1.8%` | **`1.55%`** (`1.11%` legacy) | 120Hz-ready |
| **Frame percentiles** | — | **`p50 7ms · p90 8ms · p95 9ms · p99 23ms`** | 2 slow UI frames |

---

## App Showcase

| **Pulse** | **Ledger** | **Insights** | **Split** | **Profile & Privacy** |
| :---: | :---: | :---: | :---: | :---: |
| <img src="app/src/test/screenshots/pulse-happy-dark.png" width="160" alt="Pulse"> | <img src="app/src/test/screenshots/ledger-populated-dark.png" width="160" alt="Ledger"> | <img src="app/src/test/screenshots/insights-populated-dark.png" width="160" alt="Insights"> | <img src="app/src/test/screenshots/split-bill-populated-dark.png" width="160" alt="Split"> | <img src="app/src/test/screenshots/profile-populated-dark.png" width="160" alt="Profile"> |

---

## Key Features

- **Pulse (Home):** Monthly target with inline **Edit monthly target** dialog, even-pace burn indicator, inline 30-day SMS inbox scan with live progress & cancel, unparsed-message prompt, needs-review card, recent activity, and real 30-day rhythm grid.
- **Ledger:** Grouped day cards, instant search (`focusSearch` from Search tile), type/category filters, sorting, multi-select batch actions, CSV export, transaction detail/edit sheets, and accurate income-only / transfer-only day headers.
- **Insights:** Spend breakdown donut, category budgets, month outlook projection, recurring subscriptions, period reviews, and `PixelCopy`-captured Share Card PNGs.
- **Split:** Equal/custom bill splitting, recent-transaction quick picks, and UPI settle-up links.
- **Privacy & Security:** Offline by design (zero `INTERNET`), biometric/credential app lock, stealth masking across UI and lock-screen notifications, local encrypted backups (`PBKDF2-HMAC-SHA256` 600k + `AES-256-GCM`), and `allowBackup="false"`.
- **Android Platform:** 5 home-screen widgets, app shortcuts, local bill-reminder & transaction-logged notifications (with `Not an expense` quick action), and R8 resource/code shrinking.

---

## Modules

| Module | Purpose |
|---|---|
| `app/` | Jetpack Compose UI, Navigation, ViewModels, widgets, notifications |
| `engine/` | SMS/notification capture pipeline, SQLite storage (WAL), Rust `kharcha-core` UniFFI bindings |
| `data/` | Repository implementation, revision invalidation flows, DataStore settings |
| `logic/` | Pure Kotlin/JVM finance math, filters, CSV/XLSX import, backup helpers |

---

## Build & Test

Requires JDK 21 and Android SDK (`compileSdk 37`, `targetSdk 36`, `minSdk 26`).

```bash
# Unit tests (logic, data, app)
./gradlew :logic:test :data:testDebugUnitTest :app:testDebugUnitTest

# Debug APK
./gradlew :app:assembleDebug

# R8-optimized preview APK (debug-signed for local device testing)
./gradlew :app:assembleReleasePreview
```

## Design Direction

See [DESIGN.md](DESIGN.md) for identity, tokens, motion dials, and the stop list, and [docs/visual-direction.md](docs/visual-direction.md) for component mapping.
