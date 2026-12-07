# kharcha-rn

Local-first UPI & SMS expense tracker built with Expo (React Native), Expo Router, and a native Android Kotlin + Rust (`libkharcha_core.so` via UniFFI) capture engine.

![Kharcha Showcase](docs/screenshots/kharcha_showcase.png)

## Setup

```bash
npm install
```

## Commands

```bash
npm test              # Run unit tests (115 tests via node --test src/utils/*.test.mjs src/theme/*.test.mjs)
npm run typecheck     # TypeScript check (tsc --noEmit)
npm run lint          # ESLint check (npx expo lint)
npm run android       # Build and run Android dev client (expo run:android)
npm start             # Start Expo dev server
```

## Architecture

- **Native Capture (`modules/kharcha-engine/android/`)**: Background `KharchaNotificationListenerService.kt`, `KharchaSmsReceiver.kt`, and `KharchaCapturePipeline.kt` persist parsed transactions to SQLite (`KharchaDb.kt`) and bridge to Rust (`libkharcha_core.so` via UniFFI 0.33.0) through `KharchaEngineModule.kt`.
- **App (`app/`)**: Expo Router 4-tab UI (`Pulse`, `Ledger`, `Insights`, `Split`). See [ARCHITECTURE.md](ARCHITECTURE.md) for details.
