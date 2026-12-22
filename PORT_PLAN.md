# kharcha-native — local port plan (Kotlin + Compose + Rust core)

Date: 2026-12-19 · Status: PLAN ONLY (no code yet) · Local-only, no remote, no push.
Source of truth today: `~/kharcha` v1.0.7+ (PR #47 merged, `main@4d7ee9b`) + `~/kharcha-core` 0.3.0 + `~/kharcha-doc/plans/2026-12-09-v110-parser-review-inbox.md`.

## 0. be-delusional framing

- **Tame ceiling (banned):** 1:1 transliteration of all ~52k JS/TS lines (13.8k screens + 20.2k components + 14.5k utils + 3.9k store) into Kotlin before anything runs. That is a quarter of rewrite-then-reveal with zero device proof until the end.
- **The 10× lever:** the proven native half already exists in Kotlin — capture engine (3.9k lines business Kotlin), `KharchaDb` (SQLiteOpenHelper v7, `kharcha_core.db`), and the Rust core behind UniFFI with generated Kotlin bindings (3.3k lines). The port replaces only the JS side of one seam: the `KharchaEngine` TS bridge contract. Everything device-proven (SMS capture, dedupe, sender-trust gate, 120Hz engine hooks) crosses unchanged.
- **Paths compared:**
  - *Direct:* rewrite Compose screens 1:1 first, logic after. Fast visible progress, but UI lands on an unproven data seam — rejected.
  - *Upstream:* keep the Expo shell, swap internals. Doesn't remove RN/JS at all — rejected, that's not a port.
  - *Novel (chosen):* engine-first strangler. Lift the Kotlin engine + `.so` into a plain Android app behind an identical bridge contract, prove capture→DB→one-screen end-to-end, then port logic behind golden-fixture parity gates, screens last in tab order. Each milestone is device-runnable; no big-bang.

## 1. Hard invariants (testable, non-negotiable)

1. **Offline:** no `INTERNET` permission in the merged manifest (parity with the accepted v1.0.7 posture; required before any sync edition).
2. **Money:** integer paise (Int64) everywhere; no Float/Double money paths. CSV parse, dedupe keys, and balance math byte-identical outputs on shared fixtures.
3. **Capture semantics unchanged:** sender-trust/DLT booking gate, never-book taxonomy, dedupe tiers (ref-based + 2-min no-ref), OTP rejection — all stay in Rust core 0.3.0 + Kotlin pipeline, untouched logic.
4. **Data compatibility:** reads/writes the same `kharcha_core.db` schema (v7) — a v1.0.7-installed DB must open in kharcha-native with zero migration surprises; JSON backup exported by v1.0.7 must restore here (and vice versa) with identical sanitizer behavior.
5. **Permissions identical:** READ_SMS/RECEIVE_SMS (optional), NotificationListener, POST_NOTIFICATIONS (opt-in reminders only), RECEIVE_BOOT_COMPLETED. No new permission without a plan amendment.
6. **arm64-v8a only** for device builds (x86_64 `.so` kept for emulator), `libkharcha_core.so` from the same core version (0.3.0, UniFFI 0.33) — rebuilding the `.so` is out of scope for the port.
7. **No analytics, no ads, no accounts.** Backup encryption stays PBKDF2-600k/floor-12 compatible (decrypt of legacy envelopes unchanged).

## 2. Current-state inventory (measured 2026-12-19)

| Surface | Size | Disposition |
|---|---|---|
| Rust core (`kharcha-core` repo) | 0.3.0, `cargo test` 406 | **Keep as-is.** Same `.so` pair (arm64 + x86_64 already in `modules/kharcha-engine/android/src/main/jniLibs/`), same UniFFI Kotlin bindings (3,332 lines generated — regenerate only on core version bump) |
| Kotlin engine (`modules/kharcha-engine`, 11 files) | 3,951 lines hand-written | **Lift as-is**, minus Expo glue (see §3) |
| `KharchaEngineModule.kt` (Expo module) | 718 lines | **Replace** — the 718-line Expo `Module` becomes a plain `KharchaEngine` class with the same function surface; this is *the* seam |
| JS pure logic (`src/utils/*.ts`, 88 files) | 14,505 lines, ~538 exports | **Port to Kotlin** behind golden fixtures (§5) |
| JS tests (`src/utils/*.test.mjs` + theme) | 155 files, 1,645 tests | 70 files are `readFileSync` source-scans (die with RN — replace with Kotlin arch/lint checks where the invariant still matters); ~85 are logic/behavior tests → **golden fixtures** |
| Zustand store (`useKharchaStore.ts`) | 3,921 lines | **Dissolve** — persistence splits to engine DB (already) + DataStore settings; state to repositories + StateFlow (§4) |
| Screens (`app/`, 29 files) | 13,772 lines | **Rewrite in Compose**, tab order Pulse → Ledger → Insights → Split, then Profile/settings/inbox flows |
| Components (`src/components/`, 54 files) | 20,172 lines | **Rewrite selectively** — only components that survive the screen rewrite; design tokens carry over (§6) |
| Theme (`src/theme/`) | 370 lines | Tokens → Compose `ColorScheme`/typography; Obsidian Metal + Paper Alabaster + emerald `#22C58B/#0B6E4F` per `~/kharcha/DESIGN.md` |

## 3. Engine lift map (the seam)

Keep verbatim (package rename `expo.modules.kharchaengine` → `io.kharcha.engine`, drop Expo imports only):
`KharchaDb.kt` (1064), `KharchaCapturePipeline.kt` (1029), `KharchaNotificationListenerService.kt` (291), `KharchaSmsReceiver.kt`, `KharchaBootReceiver.kt`, `InboxQueue.kt`, `ScanRecords.kt`, `RuleEngineNative.kt` (293), `BackupWorker.kt`, `KharchaTileService.kt`, generated `uniffi/kharcha_core/kharcha_core.kt`.

Replace `KharchaEngineModule.kt` (718) with a plain class exposing the same contract as `modules/kharcha-engine/index.ts` (60+ functions/events: capture status, SMS scan, inbox, card bills, batch outcomes, frame-rate vote). AndroidManifest entries move from the Expo autolinking manifest into the app manifest unchanged (services/receivers/permissions are already plain Android declarations).

## 4. Data layer (no Room)

- Transactions/accounts/bills/inbox: **stay in `KharchaDb`** (SQLiteOpenHelper v7). Kotlin repositories wrap its existing queries; schema version bumps only with a migration test against a v7 fixture DB.
- Settings (was AsyncStorage `SETTINGS_STORAGE_KEY` JSON): **DataStore Preferences**, same sanitizers ported (`sanitize*` family in `storeHelpers.ts`). Backup-payload shape is the compatibility contract — `buildBackupPayload`/`extractBackupSettingsPatch` portable logic, fixture-tested both directions.
- Secrets (was SecureStore): Android Keystore-backed EncryptedFile/Keystore keys; passphrase envelope format unchanged (PBKDF2-600k) so v1.0.7 encrypted backups decrypt here.
- Cache/state in UI: `StateFlow` repositories + ViewModels per screen (no global god-store).

## 5. Logic parity (the JS→Kotlin map)

Port order = dependency order, each module lands with golden fixtures generated from the *current JS implementation* (run the JS util on recorded inputs in node, freeze outputs as JSON; Kotlin test asserts identical outputs):

1. `money.ts` + `periodSeries`/date utils — paise arithmetic, period buckets.
2. `txDedupe.ts`, `merchantCategory.ts` — dedupe keys, merchant normalization.
3. CSV/statement import family (`csvFileImport.ts`, `statementTable.ts`, `statementPreview.ts`, parsers) — includes the P2-2 post-import row-fix queue semantics shipped in PR #47.
4. Backup/restore (`storeHelpers.ts` sanitizers, `backupPreview.ts`, crypto envelope) — interop gate M5.
5. Scoring/learning: `categoryModel.ts` (Complement NB), `categorySuggestion.ts`, `reviewInbox.ts` merge, `reviewOutcomes.ts` + `correctionFixRate` (PR #47), `balanceGaps.ts`, `accountBalance.ts`.
6. Reminders: `billReminders.ts` → WorkManager inexact scheduling (same due−3d/−1d/day 09:00 policy, paid suppression, overdue once-ever).
7. Long tail: the remaining ~60 utils by usage (insights detectors, goals/challenges, achievements, settings search registry). Any util with no golden fixture and no UI consumer is **not ported** — deletion is the default.

Source-scan invariant tests (70 files) do not port as tests. Where the invariant still matters (haptics budget, lineHeight de-pin, dialog stack), it becomes: Kotlin lint checks, Compose UI tests, or stays a device-checklist item — decided per invariant at its milestone, recorded in the milestone PR description.

## 6. UI layer (Compose)

- Stack: Jetpack Compose (Material 3), single-activity, Navigation Compose (graphs mirror Expo Router tabs/stacks), LazyColumn (FlashList replacement), Coil (web images — none today; drop if unused), acrylic/frost via Compose blur where cheap.
- Design tokens: direct translation of `DESIGN.md` (Obsidian Metal dark default, Paper Alabaster light, emerald accent, Allo display + system body + tabular mono figures, 4dp spacing, tonal elevation, ≥44dp targets, phosphor → Phosphor Icons Android or Material Symbols — decide at M4 spike, one set only).
- Motion: springs per `emil-design-eng` (the JS velocity-spring system → Compose `Animatable`/spring specs; <300ms, no scale(0), reduced-motion respected).
- Expo dependency replacements: AsyncStorage→DataStore (§4), SecureStore→Keystore (§4), Clipboard→`ClipboardManager`, DocumentPicker→Storage Access Framework, Sharing→FileProvider + share sheet, Notifications→WorkManager (§5.6), Haptics→`HapticFeedback`, Splash→`core-splashscreen`, WebBrowser→Custom Tabs, ViewShot→`drawToBitmap`, GestureHandler→`pointerInput`/detectDragGestures, Reanimated→Compose animation, SVG→Canvas/Compose paths, NitroCrypto→JCA (PBKDF2/AES-GCM).

## 7. Milestones (each ends device-runnable; local builds on this phone's toolchain)

Toolchain reality check (2026-12-19): Android SDK present (`~/Android/Sdk`, platforms android-37/37.1, build-tools 36.0.0), Gradle 9.9.3 wrapper dist cached — but **no JDK on this machine yet** (`java` not found; mise has no java installed). M0 fixes that.

- **M0 — Toolchain (half day):** JDK 21 via `mise use java@21` (system-wide install = user gate), `ANDROID_HOME=~/Android/Sdk`, verify `gradle --version` + a hello-world `assembleDebug` for arm64. Proof: APK installs on device/emulator.
- **M1 — Engine lift + seam spike:** new Gradle app (this repo), engine sources lifted per §3, `.so` pair copied, `KharchaEngine` plain-class seam, manifest entries. One debug screen: listener bound-state + a `KharchaDb` count read. Proof: capture pipeline compiles in, app launches, no Expo/RN/JS anywhere in `gradle dependencies`.
- **M2 — Data layer:** repositories over `KharchaDb` + DataStore settings (§4); open a copied v1.0.7 `kharcha_core.db` fixture. Proof: DB fixture opens, counts match JS-side snapshot; migration test green.
- **M3 — Logic parity:** §5 modules 1–5 ported with golden fixtures. Proof: fixture suite green (same inputs → identical outputs as JS); `npm test` in `~/kharcha` still green as the oracle.
- **M4 — UI:** Compose shell (tab bar, theme) + screens in order: Ledger (needs M2+M3 dedupe/CSV), Pulse (safe-to-spend), Insights, Split, review inbox, profile/settings sheets last. Each screen: screenshot parity check vs v1.0.7 at 320dp + 200% font. Proof: 29-screen parity checklist signed off in this repo.
- **M5 — Interop:** backup export→restore round-trip JS↔Kotlin both directions; encrypted backup decrypt; CSV import incl. row-fix queue. Proof: fixture backups from v1.0.7 restore here with identical tx counts/checksums.
- **M6 — Device loop:** fresh-install SMS scan, notification capture, bill reminders, TalkBack walk, cold-start/jank numbers vs v1.0.7 baselines (cold median 510ms, Ledger jank 1.3–1.8%). Then — and only then — a push/PR decision for a remote repo.
- **M7 - Hardening (after M5, before M6 sign-off):** security review of the whole surface (secrets, exported components, intent handling, SQL parameters) and coverage-guided fuzzing of every parser (SMS parse, CSV/XLSX statement, backup JSON); post-merge regression ledger closed (each regression has a failing test + rule/check). Proof: fuzz corpus runs clean, ledger empty or every entry has a test.

Method notes (2026-12-22, applied from the Bun Zig→Rust port and the 2026 migrations):
the rulebook is stress-tested on 3 files before fan-out, the judge is forced to fail once
before trusting it, error waves are triaged by module, and translation stays separate from
redesign. Details in `PORTING_RULES.md` §8.

## 8. Risks / unknowns

- `KharchaEngineModule.kt` Expo glue hides real behavior (activityProvider, frame-rate vote latch, event emitters) — M1 must inventory every `Function`/`AsyncFunction`/event and map each to the plain-class equivalent before deleting anything.
- JS store is 3,921 lines with settings-persistence side effects interleaved (write-through, pending-merge) — §4 split must be verified against backup fixtures, not by reading alone.
- Golden fixtures freeze *current* JS behavior including bugs that are load-bearing (e.g. dedupe edge tiers). Parity first, fixes after — in `~/kharcha`, with the fixture regenerated.
- Build on this phone: Gradle memory caps apply (`-Xmx768m --no-daemon`, one toolchain at a time per global AGENTS polyglot caps); Compose/Kotlin daemon pressure is the top M0 risk.
- Phosphor icon set on Android: no first-class phosphor-android with full parity — M4 spike decides (substitute Material Symbols vs vendoring phosphor SVGs as Compose vectors).

## 9. Proof bar (per milestone, falsifiable)

`./gradlew testDebugUnitTest assembleDebug` green · golden-fixture suite green (M3+) · `~/kharcha` `npm test` still green (oracle untouched) · APK installs; zero `INTERNET` in merged manifest (`aapt dump permissions`) · device smoke checklist per milestone in this repo's `docs/verification.md` (Verified vs Not verified labels; maker ≠ grader on M4/M6).

## 9b. Status addendum (2026-12-19, wave 1)

- M0 done: JDK 21 + Gradle 8.13 via mise (user-local), SDK `~/Android/Sdk` (platforms android-37, build-tools 36.0.0; arm64 aapt2 patched into the Gradle cache — x86_64 aapt2 cannot run on this aarch64 host).
- M1 done: engine lifted verbatim (package rename only), `KharchaRepository` seam; Expo bridge module (718 lines) **not** lifted — its extra surface (ingestText, updateTransaction, splitBill detectRecurring, scan/backup functions) has no seam method yet and is tracked as seam-gap work, reachable only via direct `KharchaDb` calls today.
- M2 done: `KharchaRepositoryImpl` over `KharchaDb` v7 + DataStore `SettingsStore` + ported sanitizers; v7 schema fixture test (JDBC, does not exercise `KharchaDb` itself).
- M3 partial: money/merchantCategory/txDedupe/csvImport+csvBuild/colorLerp/periodSeries/splitLogic ported with golden tests (49 logic + 23 data tests green at integration). Remaining ~60 utils are wave 2+.
- M4 partial: theme tokens + tab shell + Ledger/Pulse screens compile (`assembleDebug` green); fake preview repo is DEBUG-gated and badged on-screen; release path wires the real repository. Insights/Split are placeholders.
- Doubt review (2026-12-19 wave 1): PASS logic/engine (qualified), FAIL data listener-bound semantics + UI fake-data gating — both fixed in the wave-1 fix commit (service `isBound()` delegation; BuildConfig gate + PREVIEW badge; date-parse widening; dropped-surface ports; sanitizer 2^53 boundary; efficient COUNT queries).

- Wave-2 doubt reviews (2 adversarial reviewers, Bun pattern): R1 logic FAIL→fixed (F1 collator→lowercase-codepoint comparator matching JS on ASCII names; F2 trimJs at all listed sites; F4 JS number-to-string for ids; F5 BigInteger money math + saturating adds + absDiff; F6 JS-Date-range (±8.64e15ms) guards in BillSchedule/BillReminders/PeriodReview; F7 NaN comparator + -0.0 normalization + Locale.ROOT lowercase). R2 UI FAIL→fixed (M1 removed unbacked Pulse balance claim; M2 counters JS-parity zero-hiding + ≥5 rate gate; M3 unknown review reason omitted not invented; M4 refresh affordances + VM job cancellation; L2 partial-month qualifier + zero bars; L3 badge derived from repo type; L6 switch/row semantics incl footer).
- Test-exclusion ledger (wave-2, PORTING_RULES §1): JS→KT counts CardBill 15→12, BillReminders 17→15, AccountBalance 24→21. Excluded with reasons: fractional/NaN/Infinity/1e308 seeded pools + NaN-timestamp anchor + -0 anchor (unrepresentable in Long-ms/Long-paise APIs — 13 cases); frozen-input purity (Kotlin inputs immutable by convention); single-scan structure (perf invariant, RN-only); CategoryModel JSON round-trip (deferred to data-layer serialization tests, M5+). No tolerance loosening; no expectation edits.

- Wave 3 (2026-12-20): seam v2 landed (updateTransaction + correction classification/counters, preserving-review, unrecognized inbox list/outcome — `140f52f`); UI wave 3 real Pulse safe-to-spend (limit−monthSpend via PeriodSeries), Review approve/fix/dismiss wired to seam, Split settlement persistence via insertTransactions (`e277d04`, adapter bridge deleted at integration `cb72a00`); logic wave 3: statement family, BackupPreview, ExportData (JSON.stringify replica), SavingsRate/BudgetSuggest/CategoryBudgets/BudgetWindows/GoalProgress/Achievements/Challenges (`c95f753`). Integrated: **486 tests green** (456 logic + 30 data), debug+release assemble, diff-check clean. `buildBackupPayload` blocked on unported sanitizer chain + ruleEngine (wave-4 candidate); `insightFacts` deferred (deps ported). Remaining: 50 of 88 utils. M6 device proof blocked: no adb device attached (APKs ready).
- Wave-3 doubt reviews & closeout (2026-12-20): both fresh-context `pro` reviewers ran (`78083d1`, `778d274`). Fixed CRITICAL Review Dismiss (`InboxQueue` `WHERE status='pending'`, added `setInboxStatus` to seam, aligned `FakeKharchaRepository`), HIGH `counterScope` `runCatching`, HIGH Pulse honesty (`"Remaining this month"`, `monthSpendPaise: Long?`, `>= 10_000L` floor), MEDIUM `SplitViewModel` `stateFlow.update` + `CancellationException` rethrow, HIGH `CategoryBudgetsTest` restored integer-paise assertions (`69_400`, `69_900`, `89_400`, `89_900`), MEDIUM `Locale.ROOT` date keys (`Challenges`/`Achievements`) + `ExportRange.ALL` `Long.MAX_VALUE` fix, removed dead `ReviewScreen` seam wrapper, added `BackupPreview` `MAX_DEPTH=512`.
- Wave 4 Batch 1 (2026-12-20): ported `PulseMetrics`, `EditAmount`, `LedgerTotals`, `LedgerFilter`, `AmountExpr`, `SafeToSpend` + tests (`3102605`). Fresh-context `pro` review fixed in `0f35a15`: `LedgerFilter` `Collator`→`JsCompat.localeCompare`, `Double.toString()`→`JsCompat.jsNumberToString`, `JsCompat.collapseWhitespace`, `java.time.LocalDate` + `year < 100` guard; `AmountExpr` + `PulseMetrics` `floor(x+0.5)`→`java.lang.Math.round(x)` (+ `PORTING_RULES.md` §4 updated); `SafeToSpend` `Locale.forLanguageTag("en-IN")`. Integrated: **507 `:logic` tests + 30 `:data` tests green**, `:app:assembleDebug` green, `git diff --check` clean.
- Test-exclusion ledger (wave-4 batch 1): `EditAmountTest` excludes `formatEditAmountPaise(Number.NaN)`; `SafeToSpendTest` excludes `NaN`/`Infinity`/fractional paise/`undefined`/untyped strings/frozen-input checks; `AmountExprTest` and `LedgerFilterTest` exclude `undefined` (typed Kotlin APIs).
- Wave 4 Batch 2 closeout (2026-12-20): ported `RuleEngine`, `InsightFacts`, restored `SafeToSpendTest` (`9b5e897`); doubt-review fixes landed in `6f39128` (`RuleEngine` explicit-`null` rejection for `system`/`connector`/`blockSave.value`, `JsCompat.trimJs`, full JSON.stringify escaping, string-only untyped Map field/connector/action checks; `InsightFacts` `meanOrNull` half-up→floor, exact `BigInteger` `roundHalfUpDiv`/`median`/thresholds, `JsCompat.normalizeSpaced`/`trimJs`, `monthKeyOf` `Long?` + JS Date bounds, `detectBillsDueFacts` range/`endMs` guards). Gate: `:logic:test :data:testDebugUnitTest :app:assembleDebug` green + `git diff --check` clean.
- Test-exclusion ledger (wave-4 batch 2): `RuleEngineTest` (46 `@Test`: 41 JS 1:1 + 5 regressions) excludes `undefined`, `Object.create` prototype-inheritance sub-case, and `deepFreeze` wrappers (typed APIs/immutable Kotlin). `InsightFactsTest` (38 `@Test`: 35 JS 1:1 + 3 regressions) excludes fractional/`NaN`/untyped-null bill and card rows (`Long`/`Int?` typed). `SafeToSpendTest` additionally excludes `undefined`/`'junk'`/frozen wrappers (typed APIs).
- Wave 4 Batch 3 plan (2026-12-20, reconciliation of the 47 non-1:1 TS utils = 561 JS tests): **7 COVERED** (`csv`, `csvFileImport`, `dateFormat`, `dedupe`, `split`, `stats`, `unsorted`; 51 tests), **10 RN-ONLY** (`anchorScroll`, `backupJsonFileImport`, `biometric`, `dialogDismissOrder`, `groupedList`, `hydrateCoordinator`, `shareCard`, `shareIntake`, `supportLinks`, `wavyMeter`; 66 tests), **30 MISSING** (444 tests). M5 unblock order: `categoryRegistry` (13) → `ruleApplyPast` (28) → `storeHelpers` remainder incl. `buildBackupPayload`/`extractBackupSettingsPatch` (107). Then insights (`conscience` 23, `forecast` 6, `recurringCommitments` 7, `rhythm` 6, `consistency` 4, `homeDelta` 12, `breakdown` 18, `netWorth` 16, `spendingCalendar` 5, `budgetRollover` 18), bills/payday (`markPaidSummary` 10, `paydayProjection` 21, `paydayTimeline` 13, `billNotifications` 17), statements (`statementSheetPick` 14, `statementXlsx` 8), merges (`merchantAlias` 16, `accountMerge` 11, `transactionMerge` 15, `reclassify` 5, `ledgerDays` 8), UI (`categoryColors` 5, `merchantDisplay` 9, `manualEntryMode` 5, `settingsSearch` 15, `diagnostics` 5, `smsTeach` 4).
- Upstream Kotlin cross-check hardening (2026-12-20, `7907178`, `d04d138`): compared against a public AGPL-3.0 Kotlin expense-tracker reference (read-only clone, clean-room: behavior/edge-case reference only, no code copied). Fixed: `RuleEngine` integral `Double` acceptance for JS-shaped untyped maps + JS-exact op error text; `InsightFacts` saturating narrowing (no sign flip past `Long.MAX`); `Forecast` saturating money outputs; `StoreHelpers` insight-key control set (C0+DEL only, C1 keys kept) + due-date `matchEntire`; `SafeToSpend` `JsCompat.trimJs` label/blank checks + `java.time` proleptic date notes; `BillSchedule` Feb-29 monthly clamp order. Documented reference-vs-oracle conflicts where the JS oracle wins (rule ordering by `createdAtMs` asc, block-before-priority, `NOT_EQUALS`).
- Wave 4 Batch 3-4 progress ledger (2026-12-20, branch `port`): ported + reviewed + committed: `CategoryRegistry` (14), `RuleApplyPast` (32), `Conscience` (24), `Forecast` (11), `StoreHelpers` (107, full backup-payload contract), `MarkPaidSummary` (10), `PaydayProjection` (21), `PaydayTimeline` (13), `NetWorth` (16), `Breakdown` (18), `BudgetRollover` (18), `HomeDelta` (12), `MerchantAlias` (16), `SpendingCalendar` (10), `RecurringCommitments` (7), `Rhythm` (12), `Consistency` (4), `TransactionMerge` (18), `AccountMerge` (11), `Reclassify` (5). Also fixed `BillSchedule` monthly clamp order with a mutation-proven regression test. Further ports done on disk, reviews in flight: `SettingsSearch` (15), `MerchantDisplay` (9), `BillNotifications` (5/17 + exclusion audit FAIL -> 4 pure tests being restored). UI/UX + icon + notification roadmap documented in `docs/ui-ux-roadmap.md`.
- Wave 4 Batch 5 ledger (2026-12-20): `Diagnostics` (5 tests + held-out bucket boundaries), `ManualEntryMode` (5), `CategoryColors` (5), `StatementXlsx` (8 JS 1:1 + 6 characterization = 14; library `org.dhatim:fastexcel-reader:0.20.4` + `org.apache.geronimo.specs:geronimo-stax-api_1.2_spec:1.2` because android.jar ships no `javax.xml.stream`). Known statementXlsx quirks: General display above 11 significant digits uses JS `Number.toString` instead of SSF General; exotic number formats (fractions, scientific, phone, conditional sections) and date formats (elapsed, Buddhist era, Thai digits), Excel serial 60 (1900-02-29) and time-only serials remain unported. `SettingsSearch` (15) and `MerchantDisplay` (9) committed in `d7c8a21`/`0519db2`; `BillNotifications` pure planning (10, incl. overdue lifecycle) in `788a676`.
- UI screen checklist (2026-12-20, measured from `/root/kharcha/app`: 29 `.tsx` routes). Ported in Compose: tabs Home/Pulse, Insights, Ledger, Split; `profile.tsx`; Review (`review-inbox`/`reviews` partially); Quick-add sheet. **Remaining ~18**: `account-add`, `account/[key]`, `accounts`, `achievements`, `calendar`, `categories`, `learned-categories`, `import-statement`, `networth`, `plan`, `rules`, `rule-edit`, `unrecognized`, `settings`, `settings-sms-checkup`, `settings-tracking`, `share-card`, `share-intake` (`+html`/`+not-found` are web-only). Icons/avatars: `6867885` + JUnit wiring `02f01e5`. M5 fixture round-trip: `f65297f` (3 tests). Quick-add: `2f889a4` (9 evaluator tests).
- Parity-matrix verification (2026-12-22, independent read-only agent, 118 rows: 29 routes + store + 88 util modules): **96 VERIFIED, 16 PARTIAL, 1 MISSING, 5 JUSTIFIED-SKIP**. Corrections to the ledgers above: `shareCard`/`shareIntake` are ported at the app layer (no longer RN-only), and the 2026-12-20 UI checklist is superseded - every listed route now has a native screen. Remaining gaps: `unsorted` queue + `UnsortedWalk`, About/Support (`supportLinks`), `+not-found`, screen-level tests for Pulse / SMS check-up / learned categories, and the documented `billNotifications`/`statementXlsx`/`safeToSpend` edges. RN-only skips worth revisiting: `anchorScroll`, `groupedList`, `dialogDismissOrder` (classified pure logic by the matrix).

## 10. Non-goals

No iOS, no sync/network edition, no SLM, no PDF import, no Room, no KMP (single-platform Android app; KMP revisit only if iOS ever becomes real). `~/kharcha` Expo app stays the shipping product throughout — this port is a local fork until M6 proof says otherwise.
