# `kharcha`

**Offline-first Android UPI & SMS expense tracker — built with Expo (React Native), native Kotlin capture, and a deterministic Rust core (`libkharcha_core.so` via UniFFI).**

Zero cloud servers, zero accounts, zero ad SDKs. Bank SMS and UPI app notifications are parsed on-device into integer paise, deduplicated across channels, and stored locally on your phone.

[![Website](https://img.shields.io/badge/site-kharcha--site.vercel.app-black?style=flat-square)](https://kharcha-site.vercel.app/)
[![Release](https://img.shields.io/github/v/release/AkashPriyadarshii/kharcha?style=flat-square&label=release&color=16A34A)](https://github.com/AkashPriyadarshii/kharcha/releases/latest)
[![Download APK](https://img.shields.io/badge/Download-Android_APK_(arm64--v8a)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/AkashPriyadarshii/kharcha/releases/latest/download/kharcha-v1.0.4-arm64-v8a.apk)
[![Downloads](https://img.shields.io/github/downloads/AkashPriyadarshii/kharcha/total?style=flat-square&label=downloads)](https://github.com/AkashPriyadarshii/kharcha/releases)
[![Android](https://img.shields.io/badge/Android-7.0%2B_(API_24%2B)-informational?style=flat-square&logo=android)](https://github.com/AkashPriyadarshii/kharcha/releases/latest)
[![License: Proprietary](https://img.shields.io/badge/License-Proprietary-red.svg?style=flat-square)](LICENSE)

![Kharcha Showcase](docs/screenshots/kharcha_showcase.png)

---

## Download & Install (`v1.0.4`)

1. Download **[kharcha-v1.0.4-arm64-v8a.apk](https://github.com/AkashPriyadarshii/kharcha/releases/latest/download/kharcha-v1.0.4-arm64-v8a.apk)** (`52.84 MB`, Android 7.0+ / `arm64-v8a` · 16KB ELF).
2. Verify checksum (optional):
   ```powershell
   Get-FileHash .\kharcha-v1.0.4-arm64-v8a.apk -Algorithm SHA256
   # 908B646E8075D24501B387A47F125CD1B158287B0BFE2B74188859844259BB02
   ```
3. Allow **Install unknown apps** when prompted by Android and open the APK. *(If upgrading from an older debug build, uninstall the debug build first.)*

---

## App Showcase

| **Pulse** | **Ledger** | **Insights** | **Split** | **Profile & Privacy** |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/framed_pulse.png" width="170" alt="Pulse"> | <img src="docs/screenshots/framed_ledger.png" width="170" alt="Ledger"> | <img src="docs/screenshots/framed_insights.png" width="170" alt="Insights"> | <img src="docs/screenshots/framed_split.png" width="170" alt="Split"> | <img src="docs/screenshots/framed_profile.png" width="170" alt="Profile"> |

---

## Key Features

- **Safe-to-Spend Daily Pace (`Pulse`):** Real-time daily allowance, burn-rate pace, and instant manual entry numpad with `+`/`-` inline arithmetic, `00` shortcut, and quick chips.
- **On-Device SMS & Notification Capture:** Parses Indian bank SMS and UPI app alerts (`GPay`, `PhonePe`, `Paytm`, `BHIM`, `CRED`, etc.), deduplicates cross-channel SMS + notification pairs (`12`-digit UPI ref + context window), and rejects OTPs pre-parse.
- **Full Ledger & Search (`Ledger`):** `FlashList`-backed history with filter chips, multi-select batch delete, in-app edit/reclassify (`Food`, `Transfer`, `Refund`, `Loan`), and 4-second Undo toast.
- **Analytics & Budgets (`Insights`):** Calendar-month category budgets, 30-day consistency wavy meter, spending heatmap, and recurring subscription detection.
- **Bill Split & UPI Deep Links (`Split`):** Equal/exact debt simplification (`simplifyDebts`) with per-creditor optional UPI VPA (`pa=`) `upi://pay` launch.
- **Data Portability:** Full CSV export/import (preserving dates, UPI refs, and payment methods) including CSV file picking and inline fixes for rejected rows, plus JSON backup/restore and encrypted backup/restore.

---

## Security & Privacy Architecture

- **100% On-Device Storage:** Transactions stay in local SQLite (`kharcha_core.db`). No backend server, telemetry, or third-party analytics SDKs.
- **Hardware-Backed Biometric Lock:** `expo-secure-store` stores a random unlock token with `requireAuthentication: true`, invalidating automatically if device biometric enrollment changes, paired with a `5s` background lock grace period and app-switcher privacy curtain.
- **Pre-Parse OTP Rejection:** Both Kotlin (`KharchaCapturePipeline.kt`) and Rust (`kharcha-core`) reject OTP/verification messages before transaction extraction.
- **True Wipe:** Confirming `WIPE` executes `DELETE FROM transactions`, `PRAGMA wal_checkpoint(TRUNCATE)`, `VACUUM`, clears native unrecognized buffers, and resets sync cursors.

---

## Architecture Overview

```text
┌──────────────────────────────────────────────────────────┐
│                 Expo / React Native UI                   │
│   Pulse · Ledger · Insights · Split · Zustand Store      │
└────────────────────────────┬─────────────────────────────┘
                             │ Expo Modules Bridge
┌────────────────────────────▼─────────────────────────────┐
│        Android Native (`modules/kharcha-engine`)         │
│  KharchaSmsReceiver · NotificationListener · KharchaDb   │
└────────────────────────────┬─────────────────────────────┘
                             │ UniFFI 0.33.0 (JNI)
┌────────────────────────────▼─────────────────────────────┐
│             Rust Core (`kharcha-core` v0.2.0)            │
│  parseCapture · checkCapture · splitBill · simplifyDebts │
└──────────────────────────────────────────────────────────┘
```

- **App (`app/`, `src/`):** Expo Router 4-tab UI, Reanimated 4 gestures (`scheduleOnRN`), `Allo` display typography + `SpaceMono` `tabular-nums`. See [ARCHITECTURE.md](ARCHITECTURE.md) and [DESIGN.md](DESIGN.md).
- **Native Engine (`modules/kharcha-engine/android/`):** Thread-safe SQLite (`writeLock` + `busy_timeout = 5000`), SMS drain, and notification suppression.
- **Rust Core ([`kharcha-core`](https://github.com/AkashPriyadarshii/kharcha-core)):** Compiled to `libkharcha_core.so` (`arm64-v8a`, `x86_64`) with deterministic paise math and rule-based Indian UPI/SMS parsing.

---

## Development & Verification

```bash
npm install
npm test              # 1139 pass / 2 skip / 0 fail (1141 total, 85 test files; node --test src/utils/*.test.mjs src/theme/*.test.mjs)
npm run typecheck     # TypeScript check (tsc --noEmit -> 0 errors)
npm run lint          # ESLint check (npx expo lint)
npm run android       # Build & run Android dev client (expo run:android)
npm start             # Start Expo Metro dev server
```

In [`kharcha-core`](https://github.com/AkashPriyadarshii/kharcha-core):

```bash
cargo test            # 95/95 unit & parity tests
cargo clippy -- -D warnings
```

---

## Limits & Non-Goals

- **Android `arm64-v8a` only:** Release APK targets `arm64-v8a` phones running Android 7.0+ (API 24+).
- **No Cloud Sync / Bank Login:** By design, Kharcha never connects to bank APIs or Account Aggregators; backups are manual JSON/CSV exports.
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
