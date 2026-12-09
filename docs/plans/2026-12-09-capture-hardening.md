# Capture Hardening — Pre-Build Plan

**Status:** IMPLEMENTED in working tree 2026-12-09 (uncommitted, awaiting `ship`)
**Target:** unreleased `v1.0.1` — ships together with restore guard and About section (one release, one rebuild cycle)
**Date:** 2026-12-09
**Scope:** notification-listener resilience, SMS permission correctness, Android 13+ restricted settings, UPI package coverage, parser-rule maintainability.
**Related:** `docs/plans/2026-12-09-restore-guard.md`, `docs/plans/2026-12-09-about-section.md`

---

## 1. Verified audit of the five reported risks

| # | Claim | Verdict | Evidence |
|---|---|---|---|
| 1 | OEMs unbind `NotificationListenerService` after update/reboot; app must rebind on foreground and boot | **Partly true — weakest form exists** | `requestRebind` called only from `onListenerDisconnected` (`KharchaNotificationListenerService.kt:52`). No bound-state flag, no foreground rebind, no component-toggle fallback, no boot receiver. |
| 2 | SMS may arrive without a notification event; both capture paths must be independent | **True, worse than stated** | Both paths wired independently, but **`RECEIVE_SMS` is never requested** — only `READ_SMS` (`useKharchaStore.ts:493`). Realtime receiver is dead code. |
| 3 | Cross-channel dedup duplicates when text formats drift | **Mostly handled already** | Native `checkCapture` with ±5 min row window (`KharchaDb.kt:108-115`); JS `dedupeTransactions` with 24 h UPI window, 10 min charge window, merchant normalization, distinct-ref guard (`txDedupe.ts:1-3,113-165`). |
| 4 | Android 13+ restricted settings makes notification access greyed out for sideloaded apps | **True, unhandled** | targetSdk `36` (Expo SDK 58 → compileSdk 37 / targetSdk 36). Onboarding warns about battery/autostart only (`OnboardingModal.tsx:456`). |
| 5 | Bank SMS format drift will break rule-based parsing | **True, blocked by repo** | `needsReview` plumbed from Rust (`KharchaCapturePipeline.kt:199`); core ships as prebuilt `libkharcha_core.so` with **no Rust source in repo**. |

---

## 2. Findings the review missed

### 2.1 `RECEIVE_SMS` never requested (P0)

```ts
// useKharchaStore.ts:493
const status = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.READ_SMS);
```

`RECEIVE_SMS` appears only in `modules/kharcha-engine/android/src/main/AndroidManifest.xml:8`. Requesting one permission from the SMS group does not grant the others, so `KharchaSmsReceiver.onReceive` never fires. Realtime bank-SMS capture is off; only the manual 30-day inbox drain works.

The receiver itself is well built: manifest-registered `SMS_RECEIVED` (+ Oppo's `OppoSpeechAssist.SMS_RECEIVED`), `goAsync()`, 5 s fingerprint dedupe, direct `ingest()` — not a fallback path.

### 2.2 "Access granted" lies about capture health (P0)

```kotlin
// KharchaEngineModule.kt:26
NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
```

This reports the *grant*, not the *binding*. Profile refreshes the same check on `AppState` active (`ProfileSettingsModal.tsx:188-192`), so the UI can show "Notification Access Active" while the service is unbound and nothing is captured.

### 2.3 UPI package allowlist is hardcoded to 9 packages

`DEFAULT_UPI_PACKAGES` (`KharchaNotificationListenerService.kt:25-35`): GPay, PhonePe, Paytm, BHIM, Amazon, CRED, SBI, ICICI, HDFC. Missing at minimum Navi, Jupiter, Fi, Slice, Kiwi, Axis, Kotak, IDFC, and any bank app that posts transaction alerts outside this list.

### 2.4 Rust rule maintenance is blocked in this repo

Only `modules/kharcha-engine/android/src/main/jniLibs/{arm64-v8a,x86_64}/libkharcha_core.so` and generated `kharcha_core.kt` exist. Revising bank rules requires the external core source + `cargo-ndk` rebuild. `needsReview` already surfaces low-confidence parses and the Ledger has a review filter (`app/(tabs)/index.tsx:340`).

---

## 3. Proposed work items

| ID | Item | Risk it removes | Est. |
|---|---|---|---|
| C1 | Request `RECEIVE_SMS` alongside `READ_SMS` (`requestMultiple`), reflect actual grant in Profile | Realtime SMS never captured | ~15 lines |
| C2 | Bound-state tracking in the service (`onListenerConnected` / `onListenerDisconnected`), exposed as `isListenerBound()` | UI reports false health | ~20 lines |
| C3 | Rebind on `AppState` active when enabled-but-unbound | Post-update / post-kill dead listener | ~25 lines |
| C4 | Component toggle fallback (`setComponentEnabledSetting` DISABLED→ENABLED, `DONT_KILL_APP`) if still unbound after ~1.5 s | MIUI/HyperOS/MagicOS ignore rebind | ~20 lines |
| C5 | `BOOT_COMPLETED` receiver → C3/C4 | Dead after reboot without opening app | manifest + ~25 lines |
| C6 | Onboarding + Profile troubleshooting for "Allow restricted settings" | Android 13+ permission dead end | copy + 1 row |
| C7 | Expand `DEFAULT_UPI_PACKAGES` (static list, no UI) | Missed banking apps | set change |
| C8 | Document or vendor `kharcha-core` build — **deferred, not in `v1.0.1`** | Rules cannot be revised | process |

---

## 4. Web research evidence

| Source | Finding used |
|---|---|
| [Android `NotificationListenerService` reference](https://developer.android.com/reference/android/service/notification/NotificationListenerService) | `requestRebind` is the only safe call after `onListenerDisconnected`; fails if permission not granted |
| [listenbrainz-android #772 (Oct 2026)](https://github.com/metabrainz/listenbrainz-android/issues/772) | After app update/reboot on Honor MagicOS, access shows granted but listener unbound; fix = bound-state tracking + foreground rebind + component toggle; `requestRebind` alone insufficient |
| [SO 80015281 (Nov 2026)](https://stackoverflow.com/questions/80015281) | Xiaomi MIUI/HyperOS: listener stops after swipe-from-recents; `requestRebind` in `onListenerDisconnected` does not restore it |
| [SO 32570505](https://stackoverflow.com/questions/32570505) | Toggle component enabled state as the known workaround when rebind is ignored |
| [Google — restricted settings](https://support.google.com/android/answer/12623953) | Flow: trigger the blocked toggle → App info → ⋮ → Allow restricted settings → retry |
| [Niagara Launcher KB](https://feedback.niagaralauncher.com/help/articles/5206021-restricted-settings-permission-issue) | The ⋮ menu appears only after the restricted-settings dialog has been seen once |
| [Expo SDK 58 version table](https://docs.expo.dev/versions/v58.0.0/) | compileSdk 37, targetSdk 36 → restrictions apply |

---

## 5. Decisions locked (interview, 2026-12-09)

| # | Decision | Choice | Work items |
|---|---|---|---|
| 1 | Release window | **All three slices in `v1.0.1`** — restore guard + About + capture hardening, one release, one rebuild cycle. Tag only after device-pass verification | — |
| 2 | Listener recovery strength | **Full**: bound flag + foreground rebind + component-toggle fallback + `BOOT_COMPLETED` receiver (C2–C5) | C2, C3, C4, C5 |
| 3 | SMS permission UX | **`requestMultiple([READ_SMS, RECEIVE_SMS])`** — one dialog, both granted, existing disclosure copy kept | C1 |
| 4 | Restricted-settings guidance | **Onboarding tip + Profile troubleshooting row** — copy only, no native detection | C6 |
| 5 | UPI package coverage | **Expand static list, no UI** — add Navi, Jupiter, Fi, Slice, Kiwi, Axis, Kotak, IDFC + obvious bank apps | C7 |
| 6 | Rust core | **Still open** — not in `v1.0.1` scope. Document external build vs vendor source as a follow-up decision | C8 (deferred) |

Rejected alternatives, recorded so they are not re-litigated: split to `1.1.0`; rebind-only recovery; manual-repair-only; READ_SMS-only with realtime claims dropped; graceful-degradation SMS masking; Profile-only restricted-settings row; inline blocked-state detection; drop allowlist entirely; user-editable package list UI.

## 6. Verification strategy

| Gate | Method |
|---|---|
| Compile | `npx tsc --noEmit`, `:kharcha-engine:compileDebugKotlin` |
| Unit | `npm test` (existing + any new pure util) |
| Permission request | Android 13+ device: single dialog lists SMS group; `RECEIVE_SMS` granted; receiver fires on real bank SMS |
| Listener recovery | Device: swipe from recents → reopen app → `isListenerBound()` true and a fresh SMS/notification is captured |
| Reboot | Device: reboot → send test UPI notification without opening app → captured (only if C5 ships) |
| Restricted settings | Browser-downloaded APK on Android 13+ → toggle must be greyed → in-app guidance resolves it |

**Not verifiable here:** OEM unbinding (MIUI/HyperOS/MagicOS) and the restricted-settings dialog require real hardware; no emulator reproduces vendor behaviour faithfully.
