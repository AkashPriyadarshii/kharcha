# v1.0.1 Re-audit (r2) — read-only verification of F1–F11 fixes

- Repo: `C:\Users\PC\.gemini\antigravity\scratch\kharcha`
- Base HEAD: `8d8223f883194a8fdf32939be82ca6ebf83478e2` (confirmed `git rev-parse HEAD`); working tree = uncommitted v1.0.1 + r2 fixes (13 modified tracked files).
- Prior audit: `scratch/audit-v1.0.1.md` (7 P2 + 4 nits). Method: read all touched files in full, diffed logic paths, re-ran gates. No code edited; gradle not re-run (per instructions; orchestrator verified `:kharcha-engine:compileDebugKotlin` exit 0).

## Per-finding verdicts

| # | Verdict | Evidence (file:line) |
|---|---------|----------------------|
| F1 | **Partial** | `handleCloseSheet` (`ProfileSettingsModal.tsx:402-425`): no-op while `restoring\|\|wiping` (`:403`); dismiss order restore (`handleCancelRestore`, `:404-407`) > wipe (`:408-411`) > licenses (`:412-415`) > privacy (`:416-419`) > SMS disclosure (`:420-423`), else `onClose()` (`:424`). Wired to Modal-onRequestClose (`:466`), outer backdrop (`:475`), X (`:510`). Residual bypasses below (N1). Nested `UnrecognizedSmsModal` needs no entry: it is its own `Modal` with `onRequestClose={onClose}` (`UnrecognizedSmsModal.tsx:62-68`), so it captures Back itself while visible. |
| F2 | **Fixed** | Profile effect: `refreshBoundAndRetry` rebinds when enabled-unbound (`ProfileSettingsModal.tsx:182-192`), re-reads `isNotificationListenerBound()` at 600/1600 ms (`:188-189`); same on AppState-active (`:216-222`); timers cleared on cleanup (`:226`). Identical pattern in Onboarding (`OnboardingModal.tsx:80-106`, timers `:87-88`, cleanup `:104`) and Home (`index.tsx:62-109`). |
| F3 | **Fixed** | CTA accessibility + visible label derive from `(enabled,bound)`: Active only when both (`OnboardingModal.tsx:468-481`), `Reconnecting…` when enabled-unbound (`:470-471,480`); pill agrees (`:455-460`). Press when enabled-unbound rebinds (600/1600 ms re-reads) instead of opening settings (`:161-170`). |
| F4 | **Fixed** | `handleExportCsv` marks only on `csvResult.action === Share.sharedAction` (`ProfileSettingsModal.tsx:302-308`); `handleBackupJson` likewise (`:318-324`). Cancel (`dismissedAction`) no longer advances `lastBackupAtMs`. |
| F5 | **Fixed** | Diagnostics built only inside `buildDiagnostics()` (`ProfileAboutSection.tsx:102-114`, comment `:100-101`); `getRecentUnrecognized()` appears only at `:113` inside that function — zero occurrences in render body. Called from press handlers only: copy (`:132`), issue (`:173`), mail (`:187`). `smsAccess` re-checked on AppState `active` (`:86-89`), cleanup removes sub + cancelled flag (`:90-93`). |
| F6 | **Fixed** | `openExternal(buildUrl: () => string)` builds URL inside try/catch (`ProfileAboutSection.tsx:120-127`, `Linking.openURL(buildUrl())` at `:123`); all call sites pass thunks (`:173,187,201,217,231`). `buildMailto` enforces same 8000 guard (`supportLinks.ts:41-43`, `MAX_REPORT_URL_LENGTH` `:6`); test `buildMailto throws instead of exceeding length guard` (`supportLinks.test.mjs:54-57`). Minor: too-long throws surface the generic "No app can open that link" alert (`:125`) rather than the specific message — cosmetic only. |
| F7 | **Fixed** | `listenerBound` state (`index.tsx:52-54`), non-native treated as bound (`:53,65,211,219`); `Reconnecting…` pill when enabled-but-unbound, tap retries rebind + 600/1600 ms re-reads (`:203-232`); bound refreshed on mount/foreground with 600/1600 retries (`:63-95`), timers cleared on unmount (`:107`); `listenerBound` in `listHeader` memo deps (`:437`). Non-native: `listenerOn` also true (`:50`) so no false pill. |
| F8 | **Fixed** | Primary label: empty ledger `Restore ${restoreBackupCount}` / non-empty `Replace with ${restoreBackupCount}` (`ProfileSettingsModal.tsx:1396-1398`) — backup count in both branches. Residual nit: `?? ''` still yields trailing space in the null-count case, but the button is disabled then (`:1375`) and body copy handles null (`:1321-1331`). |
| F9 | **Fixed** | Single companion `mainHandler` (`KharchaNotificationListenerService.kt:103`) + single `toggleCheck` Runnable (`:108-113`); `removeCallbacks(toggleCheck)` before `postDelayed(…,1500L)` (`:125-126`); `recoveryCtx = ctx.applicationContext` (`:124`) — no React-context retention. Boot path unchanged: `immediateToggle` fires toggle synchronously (`:118-119`), caller `KharchaBootReceiver.kt:10`. |
| F10 | **Fixed** | Generator emits fallback text when no LICENSE file ships (`scripts/generate-notices.mjs:45-47`); regenerated `notices.ts` has fallback for expo-router (`src/generated/notices.ts:82` `"License: MIT. Full license text is distributed with the expo-router package."`); grep: 0 `"text": ""` fields; `--check` clean (gate below). Pre-existing secondary note unchanged (first LICENSE file only, `generate-notices.mjs:29-31`). |
| F11 | **Fixed** | Fallbacks `?? '1.0.1'` / `?? '2'` (`ProfileAboutSection.tsx:96-97`); consistent with `app.json:5,24` (1.0.1 / versionCode 2). |

## New / residual findings

- **N1 (P2-low residual, pre-existing code — F1 Partial):** pan-swipe still calls `onClose` directly — `scheduleOnRN(onClose)` at `ProfileSettingsModal.tsx:241` (reduced-motion) and `:245` (timed exit), bypassing `handleCloseSheet`. Practically mitigated: `restoring`/`wiping` are only true while the confirm-restore/wipe card (absolute-fill overlay rendered after the sheet, `:1296-1404`/`:1185-1295`) covers the header gesture, so the pan cannot be grabbed in that state. Related residual: `handleCloseSheet` guards `restoring||wiping` only (`:403`); Back during a CSV import (`csvBusy`) still closes the sheet mid-import (setState on hidden sheet, no corruption; reopening resets `csvBusy` at `:207`). Neither is a regression introduced by r2 (both paths pre-date it at HEAD); severity nit/low. Fix when convenient: route pan-end through `handleCloseSheet` (needs reanimated-callback plumbing) and add `csvBusy` to the guard.
- **N2 (nit, NEW in r2 fixes):** untracked retry timers in press handlers — Onboarding CTA (`OnboardingModal.tsx:165-166`) and Home Reconnecting pill (`index.tsx:208-223`) fire bare `setTimeout`s with no cleanup ref, unlike the effect timers which are cleared. Worst case is a state update after unmount/close (harmless no-op in current React Native; may briefly update a remounted sheet). Inconsistent with the F2 cleanup pattern; not a correctness blocker.
- No other new findings. No P0/P1.

## Regression check (prior claims 1–6) — all still hold

1. **Restore guard:** preview-first open (`ProfileSettingsModal.tsx:330-342`), cancel no-op while restoring (`:344-349`), in-card commit error (`:363-365`), double-submit blocked (`:352`, disabled `:1375`), store validates every entry before `replaceTransactions` (`useKharchaStore.ts:562-578`). ✓
2. **SMS:** `requestMultiple([READ_SMS, RECEIVE_SMS])`, blocks only on READ (`useKharchaStore.ts:508-516`). ✓
3. **Listener bound/rebind/boot:** volatile `bound` + accessors (`KharchaNotificationListenerService.kt:56-63`), set on connect/disconnect (`:133-149`); JS bridge (`modules/kharcha-engine/index.ts:95-103`); boot receiver checks `ACTION_BOOT_COMPLETED`, `immediateToggle=true` (`KharchaBootReceiver.kt:8-11`); manifest permission + exported receiver (`AndroidManifest.xml:10,28-33`); foreground rebind in Home/Profile/Onboarding. ✓ (device behaviour Not verified)
4. **Restricted-settings copy:** Profile (`ProfileSettingsModal.tsx:567-570`) and Onboarding (`OnboardingModal.tsx:505-509`). ✓
5. **UPI packages:** 23 entries counted (`KharchaNotificationListenerService.kt:30-54`). ✓
6. **Diagnostics whitelist:** interface has no financial fields (`diagnostics.ts:6-17`), counts bucketed (`:19-25`). **`lastBackupAtMs` excluded:** absent from `BackupSettingsSnapshot`/`buildBackupPayload` (`storeHelpers.ts:19-40`) and `extractBackupSettingsPatch` (`:53-86`); restore spreads only `settingsPatch` (`useKharchaStore.ts:570-585`); device-local comment + `markBackupExported` (`:541-546`). ✓

## Gates (re-ran this audit)

| Command | Exit | Result |
|---------|------|--------|
| `npx tsc --noEmit` | 0 | clean |
| `npm test` | 0 | `tests 131 / pass 131 / fail 0` (+1 vs r1 = new mailto-guard test) |
| `npm run notices -- --check` | 0 | `notices.ts up to date (29 packages)` |
| `npx eslint` on touched files only (ProfileSettingsModal, OnboardingModal, ProfileAboutSection, `app/(tabs)/index.tsx`, supportLinks.ts) | 1 | 4 problems (3 errors, 1 warning): ProfileSettingsModal `:194` set-state-in-effect, OnboardingModal `:76` set-state-in-effect, index.tsx `:98` setNowMs-before-declare + `:433` pacePct dep. All pre-existing at HEAD (same patterns in `git show HEAD:` versions; ProfileAboutSection + supportLinks clean). **0 new lint findings.** |
| gradle `:kharcha-engine:compileDebugKotlin` | — | Not re-run (per instructions); orchestrator verified exit 0 post-fix. |

Full-repo lint not re-run (touched-file scope per brief); r1 count was 28 problems.

## Not verified (device-only / out of scope)

- Real OEM `requestRebind`/component-toggle success, BOOT_COMPLETED firing after reboot, toggle dedupe timing on device.
- Hardware-Back stacking behaviour of nested RN Modals on device (code-level reasoning only); pan-gesture reachability under overlay.
- Share-sheet `sharedAction`/`dismissedAction` values on Android cancel; `Linking.openURL`/clipboard on device.
- `requestMultiple` permission-dialog UX; CSV import in-flight close behaviour on device.
- Gradle build (not re-run per instructions).

Next action: N1/N2 are nits — F1's pan path and press-handler timers can ride along with the next touch of these files; nothing blocks the v1.0.1 tag on code-level evidence.
