# v1.0.1 Self-Audit — read-only verification report

- Repo: `C:\Users\PC\.gemini\antigravity\scratch\kharcha`
- Base HEAD: `8d8223f883194a8fdf32939be82ca6ebf83478e2` (confirmed via `git rev-parse HEAD`)
- Working tree: 13 modified files + untracked `.github/`, `scripts/`, `src/generated/`, `src/components/ProfileAboutSection.tsx`, `src/utils/{backupPreview,diagnostics,supportLinks}{,.test.mjs}`, `KharchaBootReceiver.kt`, `docs/plans/*`
- Method: read every changed/untracked production file in full, diffed against HEAD, re-ran cheap gates. No code edited. Gradle not re-run (per instructions).
- Gates re-ran by auditor:
  - `npx tsc --noEmit` → exit 0
  - `npm test` → exit 0, `tests 130 / pass 130 / fail 0`
  - `npx expo lint` → exit 1, `✖ 28 problems (21 errors, 7 warnings)` (matches claim)
  - `node scripts/generate-notices.mjs --check` → exit 0, `notices.ts up to date (29 packages)`

No P0 findings. Findings below are P2/nit unless stated.

---

## F1 (P2) Android hardware Back bypasses inner dialogs and the in-flight restore guard

- `src/components/ProfileSettingsModal.tsx:426` — `<Modal ... onRequestClose={onClose}>`
- `src/components/ProfileSettingsModal.tsx:435` — outer backdrop `onPress={onClose}`; `:470` close (X) `onPress={onClose}`
- Evidence: the restore card's own backdrop correctly calls `handleCancelRestore` (`:1260`), which is a no-op while `restoring` (`:331-336`). But the outer Modal `onRequestClose`, outer backdrop, and X all call `onClose` directly, with no check on `confirmRestore`/`restoring`.
- Impact: hardware Back (or X) while the confirm-restore card is open closes the whole Settings sheet instead of just the card. Worse, Back during an in-flight restore closes the sheet mid-commit; `handleConfirmRestore` keeps running and calls `setRestoreStatus/setConfirmRestore` on the hidden sheet. No ledger corruption (restore continues server-side in the store), and reopening resets state (`:188-203`), but the in-flight guard can be circumvented visually: reopen quickly and `setRestoring(false)` at `:192` runs while the original `restoreFromJson` is still in flight, allowing a second restore attempt to start concurrently.
- Suggested fix: route `onRequestClose` (and backdrop/X) through a handler that dismisses the top inner dialog first (`confirmRestore`/`confirmWipe`/licenses/etc.) and is a no-op while `restoring`/`wiping`, mirroring `handleCancelRestore`/`handleCancelWipe`.

## F2 (P2) `listenerBound` is stale while a sheet stays open; rebind result never re-read

- `src/components/ProfileSettingsModal.tsx:183-186` and `:211-214`; `src/components/OnboardingModal.tsx:82-85`, `:90-93`
- Evidence: after calling `KharchaEngine.rebindNotificationListener()` the code immediately does `setListenerBound(KharchaEngine.isNotificationListenerBound())`. Binding is asynchronous (system binds later), so this synchronous re-read is almost always `false`. `listenerBound` is only refreshed on open and on AppState `active`.
- Impact: Profile/Onboarding show `Reconnecting…` indefinitely while the sheet remains open, even after the rebind succeeds ~instantly. Honest (never falsely `Active`) but stuck. User must background/foreground to refresh.
- Suggested fix: poll/retry `isNotificationListenerBound()` a few times after requesting rebind (e.g. 500ms/1500ms timers matching the native toggle delay), clearing timers on unmount.

## F3 (P2) Onboarding primary button still says "Active" when enabled-but-unbound

- `src/components/OnboardingModal.tsx:452-460`
- Evidence:
  ```tsx
  accessibilityLabel={listenerActive ? 'Notification Access Active' : 'Enable Notification Access'}
  ...
  {listenerActive ? 'Notification Access Active' : 'Enable Notification Access'}
  ```
  This keys off `listenerActive` (enabled) only, while the status pill at `:440-445` correctly distinguishes `Active` vs `Reconnecting…`.
- Impact: contradicts claim 3's "honest `Reconnecting…` instead of false `Active`" for the primary CTA — a TalkBack/visual user sees pill=Reconnecting, button=Active simultaneously.
- Suggested fix: label from `(listenerActive, listenerBound)`: Active only when both true; "Reconnecting…" when enabled-unbound.

## F4 (P2) `markBackupExported()` runs even when the user cancels the share sheet

- `src/components/ProfileSettingsModal.tsx:289-301` (CSV), `:303-315` (JSON)
- Evidence: `const … = await Share.share({...}); markBackupExported();` — the resolved action (`sharedAction`/`dismissedAction` on Android) is ignored.
- Impact: "Last backup" timestamp can advance without any file leaving the device. Claim 6's "called from both CSV and JSON export" is textually true; the semantics lie on cancel.
- Suggested fix: check `result.action === Share.sharedAction` before marking (Android resolves `dismissedAction` on cancel; treat defensively).

## F5 (P2) Diagnostics computed during render call the native bridge and pull full unrecognized-SMS bodies just to count them

- `src/components/ProfileAboutSection.tsx:85-96` — `unrecognizedCount: KharchaEngine.getRecentUnrecognized().length` in the render body, unmemoized.
- `modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaEngineModule.kt:61-62` — maps every entry to a full `toMap()` (includes SMS body/sender fields) across the bridge; native side copies the buffer (`KharchaCapturePipeline.kt:112-114`, synchronized `toList()` — no mutation side effect, so no correctness bug).
- Impact: every render of the About section (Profile sheet re-renders on many store changes) synchronously bridges the entire unrecognized buffer and discards everything except `.length`. Perf cost on a hot render path + unnecessary body data crossing into JS for a count-only diagnostic. Also `smsAccess` is read once (`:67-79`, empty dep array) and never refreshed on AppState return, so diagnostics can be stale after granting SMS permission in system settings.
- Suggested fix: expose/memoize a count-only native call (or compute in the press/copy handlers, not render); refresh `smsAccess` on AppState `active`.

## F6 (P2) `buildIssueUrl` length guard throws outside the `openExternal` try/catch; `buildMailto` has no length guard

- `src/components/ProfileAboutSection.tsx:155` — `onPress={() => openExternal(buildIssueUrl(versionLabel, diagnosticsText))}`
- `src/components/ProfileAboutSection.tsx:102-109` — `openExternal` try/catch wraps only `await Linking.openURL(url)`.
- `src/utils/supportLinks.ts:22-33` throws when `url.length > 8000`; `:35-41` `buildMailto` has no cap.
- Impact: the >8000 guard evaluates *before* `openExternal` is entered, so the throw escapes the press handler uncaught (no Alert; redbox in dev). In practice diagnostics text is short/fixed-format, so this is latent — but it defeats the guard's purpose. Claim 6's "supportLinks … enforces <8000 length" holds only for the issue URL, not mailto. Note `Linking.openURL` itself *is* guarded by try/catch + Alert (no `canOpenURL` pre-check needed given the catch). Clipboard copy failure is also caught (`:111-119`).
- Suggested fix: build the URL inside the try/catch (pass a thunk or build inside `openExternal`), and apply the same length check in `buildMailto`.

## F7 (P2) Home pill still treats enabled == on (bound state ignored outside Profile/Onboarding)

- `app/(tabs)/index.tsx:49-51` initial state and `:63-64` foreground refresh use `isNotificationListenerEnabled()` only; pill renders at `:163` on `!listenerOn`.
- Impact: enabled-but-unbound (the exact failure mode this release targets) still hides the "Enable capture" pill on Home and suppresses the onboarding auto-open effect (`:84-94`). Foreground rebind *is* wired (`:65-71`, verified), so recovery happens, but the honest-status claim covers only Profile + Onboarding.
- Suggested fix: incorporate `isNotificationListenerBound()` into `listenerOn` semantics or add a distinct "Reconnecting" pill state.

## F8 (nit) Restore primary-button label is asymmetric and can read misleadingly

- `src/components/ProfileSettingsModal.tsx:1354-1358`
  ```tsx
  transactions.length === 0 ? `Restore ${restoreBackupCount ?? ''}` : `Replace ${transactions.length}`
  ```
- Impact: empty ledger → backup count; non-empty → *current* ledger count, not backup count. The body text (`:1280-1291`) states both numbers clearly, so this is cosmetic, but `Replace 100` when the backup holds 3 transactions reads oddly. Also `Restore ${''}` yields a trailing-space label in the (disabled) null-count case.
- Suggested fix: `Replace with ${restoreBackupCount}` in both branches.

## F9 (nit) `recoverListener` schedules uncancellable, undeduplicated delayed toggles; Handler captures caller Context

- `modules/kharcha-engine/android/src/main/java/expo/modules/kharchaengine/KharchaNotificationListenerService.kt:103-118`
- Evidence: every non-immediate call posts a new `Handler(Looper.getMainLooper()).postDelayed(…, 1500L)` capturing `ctx` (React context from the module, `:108-116` in `KharchaEngineModule.kt` rebind function). No token/`removeCallbacks`, no in-flight flag. Repeated foreground calls (index.tsx, Profile, Onboarding all call on AppState active) can stack multiple 1.5s toggles.
- Impact: brief Context retention (≤1.5s) and redundant component toggles; each toggle re-checks `!bound && enabled` at fire time, so harm is limited to churn. Boot path (`immediateToggle=true`) fires `requestRebind` and the toggle back-to-back (`:105-107`), defeating the "request then wait" ladder — intentional per the comment (process may die), but on lock-screen/boot timings this is device-dependent.
- Suggested fix: single static Handler + token, remove pending callbacks before posting; consider a `@Volatile recoveryScheduled` flag.

## F10 (nit) Notices completeness/bundle: one empty license text; full texts eagerly bundled

- `src/generated/notices.ts:79-82` — `expo-router` has `"license": "MIT"` but `"text": ""` (verified: 1 empty text, 0 `SEE PACKAGE`, 29 names). Root cause: `scripts/generate-notices.mjs:25-32` only picks files matching `^licen[cs]e(\.(txt|md))?$`; the installed `expo-router` package ships no LICENSE file at its root, so text is empty. Dialog (`ProfileSettingsModal.tsx:1114-1125`) renders name/version/license line only for it — acceptable but incomplete vs. the other 28.
- `scripts/generate-notices.mjs:26-31` also picks only the first LICENSE file (sorted) — dual-license packages would lose the second text.
- `src/generated/notices.ts` is 34,535 bytes of full license texts, eagerly imported at `ProfileSettingsModal.tsx:60` (ships in the main bundle even if licenses never opened). Acceptable for a notices screen; noting size only.
- Suggested fix: fall back to a vendored/upstream text or explicit "MIT — see package" note for file-less packages; optionally lazy-`require` the notices module behind the licenses row.

## F11 (nit) Misc stale fallbacks/labels

- `src/components/ProfileAboutSection.tsx:81` — fallback version hard-coded `'1.0.0'` if `nativeApplicationVersion` is null (now stale vs 1.0.1).
- `.github/ISSUE_TEMPLATE/bug_report.yml:4` — `labels: [bug, needs-triage]`; whether `needs-triage` exists in the GitHub repo cannot be verified offline (GitHub silently ignores unknown labels on issue forms — no breakage either way).
- Restore flow otherwise sound: `handleOpenRestore` (`:317-329`) previews first and sets `restoreError` inline with no write; preview is enumeration-only (`src/utils/backupPreview.ts:7-22`, count = `transactions.length` including deleted/malformed entries, but `restoreFromJson` validates every entry before `replaceTransactions` — `useKharchaStore.ts:562-578` — so malformed entries fail at commit with no write and the error stays in the card via `confirmRestoreError`, `:350-352`); cancel preserves text+ledger (`:331-336` only clears card state); success clears text and shows `Restored N` (`:347-349`); double-submit blocked by `restoring` guard + disabled buttons (`:338-356`, `:1334-1351`); `confirmRestore` is in `hasInnerDialog` (`:414-415`); open-path reset (`:188-203`) prevents cross-open state leaks except the Back-bypass in F1. Preview recomputed live from `restoreText` (`:416`) — not a snapshot taken at open, but the TextInput is behind the card overlay while open, so the text cannot change under the card in practice.

---

## Verified-correct specifics (evidence)

- **Claim 1 (restore):** preview util `src/utils/backupPreview.ts:1-22`; inline rejection `ProfileSettingsModal.tsx:320-325`; cancel `:331-336`; success `:345-349`; in-card commit error `:350-352`; `hasInnerDialog` includes `confirmRestore` and `showLicenses` `:414-415`; `restoreFromJson`/`replaceTransactions` body unchanged vs HEAD (`git diff -U0` shows no +/- lines inside `restoreFromJson`; only additions elsewhere in the store). Caveat F1/F8/F11.
- **Claim 2 (SMS):** `useKharchaStore.ts` drain now `requestMultiple([READ_SMS, RECEIVE_SMS])`, blocks only when `results[READ_SMS] !== GRANTED` — correct result-shape indexing by permission string.
- **Claim 3 (listener):** volatile `bound` + `isBound()/setBound()` (`KharchaNotificationListenerService.kt:56-63`), set in `onListenerConnected/onListenerDisconnected` (`:123-139`); module exposes `isNotificationListenerBound`/`rebindNotificationListener` (`KharchaEngineModule.kt`, `modules/kharcha-engine/index.ts:61-62,98-103`); `recoverListener` guards `bound || !isListenerEnabled` (`:104`), `requestRebind` then component-toggle after 1500ms (`:105-118`); `KharchaBootReceiver.kt:7-12` checks `ACTION_BOOT_COMPLETED` and calls `recoverListener(ctx, immediateToggle=true)`; manifest adds `RECEIVE_BOOT_COMPLETED` + receiver `exported=true` (`AndroidManifest.xml:10,27-35`) — exported=true is required for the protected BOOT_COMPLETED broadcast (system-only senders), and the receiver validates the action, so this is the correct/safe shape; service still declared `enabled=true` (`:18`), toggle flips DISABLED→ENABLED→manifest-default. Foreground rebind on AppState active in `app/(tabs)/index.tsx:62-71`. `Reconnecting…` status in Profile (`:521`) and Onboarding (`:440-445`). Caveats F2/F3/F7/F9; actual boot/rebind behaviour device-only → Not verified.
- **Claim 4 (restricted settings):** Profile `troubleText` `ProfileSettingsModal.tsx:527-530` and Onboarding box `OnboardingModal.tsx:477-489` both give App info → ⋮ → Allow restricted settings flow.
- **Claim 5 (UPI):** 23 packages counted in `DEFAULT_UPI_PACKAGES` (`KharchaNotificationListenerService.kt:30-54`; diff vs HEAD adds 14 to the previous 9).
- **Claim 6 (About):** copy-diagnostics row + clipboard catch (`ProfileAboutSection.tsx:111-119,129-143`); Built by `:147-150`; Report/Email/Support/Website/Source `:154-224`; licenses row → dialog `ProfileSettingsModal.tsx:1089-1143` + `hasInnerDialog:415`; Last backup tap → `onBackupNow=handleBackupJson` (`:965`, About `:246-260`); diagnostics whitelist interface has no financial fields (`src/utils/diagnostics.ts:6-17`), counts bucketed (`:19-25`); `supportLinks.ts` URL-encodes via `URLSearchParams` and caps issue URL at 8000 (`:22-33`) — caveat F6; `lastBackupAtMs` persisted device-locally (`useKharchaStore.ts:44,59,166,271-281` hydration from settings storage), absent from `BackupSettingsSnapshot`/`buildBackupPayload` (`src/utils/storeHelpers.ts:19-40`) and from `extractBackupSettingsPatch` (`:53-86`), and preserved across restore since `restoreFromJson` spreads only `settingsPatch` (`useKharchaStore.ts:579-585`); `markBackupExported` called from CSV and JSON handlers (`ProfileSettingsModal.tsx:297,311`) — caveat F4; privacy copy updated (`:1060-1069`); notices generated from direct `dependencies` only, sorted (`scripts/generate-notices.mjs:36`), `--check` re-ran clean, 29 packages = 29 direct deps; caveat F10; version 1.0.1/versionCode 2 in `app.json:5,24` and `package.json:3`; `bug_report.yml` exists with `labels: [bug, needs-triage]`.
- **Claim 7 (gates):** tsc 0 errors (re-ran, exit 0); tests 130/130 (re-ran, exit 0); lint 28 problems (re-ran, exit 1 as expected for pre-existing errors). Touched-file lint delta: ProfileAboutSection/store/backupPreview/diagnostics/supportLinks = 0 messages; ProfileSettingsModal 1 (set-state-in-effect at `:182`, same pre-existing effect pattern at HEAD), OnboardingModal 1 (`:76` setStep — pre-existing at HEAD), index.tsx 2 (`:74` setNowMs + `:377` pacePct deps — both pre-existing at HEAD). No new lint problems in touched files. Gradle `:kharcha-engine:compileDebugKotlin` + `:app:processDebugMainManifest` **not re-run** (per instructions) → Not verified by this audit.

---

## Per-claim verdict table

| # | Claim | Verdict |
|---|-------|---------|
| 1 | Restore guard + preview util | Verified* (code-level; caveats F1 Back-bypass, F8 label, F11 live-preview) |
| 2 | drainSms requestMultiple, READ-only gate | Verified (code); on-device permission-dialog behaviour Not verified |
| 3 | Listener bound/rebind/boot/foreground/honest status | Partially verified — status text & wiring verified; Onboarding CTA still false-"Active" (F3), bound state goes stale while open (F2), Home pill ignores bound (F7); actual OEM rebind/boot-toggle behaviour Not verified (device-only) |
| 4 | Restricted-settings guidance (onboarding + Profile) | Verified |
| 5 | UPI packages 9 → 23 | Verified (23 counted) |
| 6 | About section + diagnostics + links + notices + version + issue template | Partially verified — all elements present & wired; exceptions: mailto length guard + uncaught throw (F6), mark-on-share-cancel (F4), render-time bridge call (F5), expo-router empty license text (F10) |
| 7a | tsc 0 errors | Verified (re-ran, exit 0) |
| 7b | npm test 130/130 | Verified (re-ran, exit 0) |
| 7c | gradle compile + manifest | Not verified (not re-run per instructions) |
| 7d | expo lint 28, 0 new in touched files | Verified (re-ran: 28 total; touched-file findings all pre-existing at HEAD) |

Device-only behaviour explicitly **Not verified** (never assumed): real `requestRebind`/component-toggle success on OEM builds, BOOT_COMPLETED receiver firing and listener rebind after reboot, `requestMultiple` dialog UX, share-sheet cancel action values, `Linking.openURL`/clipboard on device, label existence in the GitHub repo.

Next action: owner to triage F1–F7 (all P2) before v1.0.1 tag; no P0/P1 blockers found.
