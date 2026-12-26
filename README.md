# Kharcha Native

Offline-first Android expense tracker built with Kotlin, Jetpack Compose, and a local Rust parsing core (`kharcha-core` via UniFFI).

Money data stays on the device. The merged release manifest declares **no `INTERNET` permission** and strips `ACCESS_NETWORK_STATE` and `FOREGROUND_SERVICE`.

## Features

- **Automatic SMS & notification capture** — on-device parsing with sender-trust/DLT gating and two-tier deduplication.
- **Pulse (Home)** — monthly safe-to-spend target, pace meter, inline SMS inbox scan, unparsed-message prompt, needs-review banner, recent activity, and 30-day rhythm grid.
- **Ledger** — grouped day cards, search and category/type filters, sorting, multi-select batch actions, CSV export, and transaction detail/edit sheets.
- **Insights** — spend breakdown donut, category budgets, month outlook projection, recurring subscriptions, and period reviews.
- **Split** — equal/custom bill splitting, recent-transaction quick picks, and UPI settle-up links.
- **Privacy & Security** — Biometric/credential app lock, stealth masking across UI and notifications, local encrypted backups (PBKDF2 + AES-256-GCM), and `allowBackup="false"`.
- **Android Platform** — Material 3 Expressive-inspired flat design (Obsidian dark / Paper light), 5 home-screen widgets, app shortcuts, voice quick-add, and local bill-reminder & transaction-logged notifications.

## Modules

| Module | Purpose |
|---|---|
| `app/` | Jetpack Compose UI, Navigation, ViewModels, widgets, notifications |
| `engine/` | SMS/notification capture pipeline, SQLite storage, Rust `kharcha-core` bindings |
| `data/` | Repository implementation and DataStore settings |
| `logic/` | Pure Kotlin/JVM finance calculations, filters, CSV/XLSX import, backup helpers |

## Build & Test

Requires JDK 21 and Android SDK (compileSdk 37, targetSdk 36, minSdk 26).

```bash
# Unit tests (logic, data, app)
./gradlew :logic:test :data:testDebugUnitTest :app:testDebugUnitTest

# Debug APK
./gradlew :app:assembleDebug

# Roborazzi screenshot verification
./gradlew :app:verifyRoborazziDebug
```

## Design Direction

See [DESIGN.md](DESIGN.md) for identity, tokens, motion dials, and the stop list, and [docs/visual-direction.md](docs/visual-direction.md) for component mapping.
