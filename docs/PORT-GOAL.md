# PORT-GOAL: definition of done for kharcha-native

Goal: a complete, fully native Android port of kharcha (Kotlin + Compose + Rust core),
proven by tests, with every JS feature either ported or documented as a justified skip.

Status: `logic` porting complete (`a3d8130`, now 1047 executed `:logic` tests green); UI, interop and
device proof open. Branch `port`, local-only, no remote. Latest full gate (2026-12-22):
logic 1047 · data 215 · app 772, 0 failures.

## Done criteria
- [x] Every portable TS logic module ported with the JS oracle test suite (78/78 portable; 10 RN-only justified skips).
- [x] Every MISSING module ported and reviewed (`PORT_PLAN.md` §9b ledgers).
- [x] M0 toolchain, M1 engine/seam, M2 data layer.
- [ ] Every one of the 29 JS routes has a Compose screen (see below).
- [ ] M5 interop proven against real v1.0.7 backup fixtures (both directions).
- [ ] M6 device proof on a real phone (install, SMS scan, notification capture, TalkBack, cold start/jank).
- [x] `:app:assembleRelease` green (2026-12-21, after lint-gradle fetch; re-verified 2026-12-22 at final HEAD `2533b07`, `BUILD SUCCESSFUL in 1m 14s`).

## Open gaps

### A. UI screens (M4) - 29-route checklist
Ported: tabs Home/Pulse, Insights (analytics slice), Ledger, Split; profile (settings hub with search and About); review inbox; period reviews; quick-add sheet; rules/rule-edit; accounts/account detail/account add; net worth; categories/learned-categories; import-statement; unrecognized; plan; achievements; calendar; share-card; share-intake; settings-tracking; settings-sms-checkup; unsorted walk.
- [x] `achievements` (`4fd5312`)
- [x] `calendar` (spending calendar, `4fd5312`)
- [x] `import-statement` (`b1720f3`)
- [x] `plan` (`4fd5312`)
- [x] `unrecognized` (`6ae148c`)
- [x] `settings` (JS redirect shim to `/profile`; native Profile is the settings hub, documented in `SettingsCaptureState` KDoc)
- [x] `settings-sms-checkup` (`585eef3`)
- [x] `settings-tracking` (`585eef3`)
- [x] `share-card` (`563c930`)
- [x] `share-intake` (`360b558`)
- [ ] Finish partial screens: ledger deep-link filter, Insights remaining cards, stealth UI.
  - Review parity: unified native `ReviewScreen` (`32cae22`) matches JS `review-inbox.tsx` (three merged sources, count line, correction stats, gap cards, section caps). Stealth masking and the `filter=review` ledger deep link are wired (`225dc5f`, `44ed045`). Period reviews are ported (`712e9d5`).
  - Ledger filter: JS review rows deep-link to the ledger with `filter=review`; native `LedgerRoute` supports it (`44ed045`).
  - Ledger editor: merchant/category/note/income edit + delete (`14df56d`); amount is editable since `1ed06f4`; the category list is builtin-only until the merged registry is passed into `LedgerRoute`.
  - Unsorted walk: ported (`7d41ad5`) - queue selection mirrors the JS tests, save/skip/not-an-expense, ledger refreshes on return.
  - About/Support: ported (`4247991`) - `SupportLinks` with mirrored tests, About card with version and link intents, catalogue entries.
  - Test depth: `PulseViewModel` and `SmsCheckupViewModel` still lack full-flow tests - blocked on `kotlinx-coroutines-test` (Main dispatcher) and a fakeable `SettingsStore`; not cached locally. Learned-categories store tests and the pure metrics are covered (2026-12-22).
  - `+not-found` route: web-only in JS (next to `+html`); Android deep links cannot reach an unknown route, so there is no native destination to port.
  - Revisit the RN-only skips that are actually pure logic: `anchorScroll`, `groupedList`, `dialogDismissOrder` (parity matrix, 2026-12-22).
  - Split: full JS parity ported (`4c7bc05`) including per-creditor UPI pay links, settlement logging and split-bill modes.
  - Insights: analytics (`fcfe23d`), month outlook/consistency/worth-noting/category budgets (`ca866de`), payday/heatmap/recurring/reminders (`2103467`) all ported. Remaining: donut share + scan actions, budget-edit dialog, recurring-row navigation, native notification scheduler for reminders.
- [ ] On-device visual/a11y pass: screenshots at 320dp + 200% font, TalkBack walk.

### B. Repository seam gaps (engine/)
- [x] Account rows: persisted `AccountStore` with typed metadata (`type`, `active`, credit limit, statement day), add/edit/remove/merge (`f6d5e1f`). Remaining: merge cannot re-key transactions (needs an engine bank/mask update).
- [x] Rule CRUD via `RulesStore` (SettingsStore + capture-engine prefs, `b9f31b3`) - the JS app also kept rules in AsyncStorage, not SQLite.
- [ ] Category store: `CategoriesStore` (`006f217`) is not yet part of the backup payload writer.
- [x] `stealth`/privacy setting exposure: `PrivacyStore` + Profile toggle + masking everywhere (`225dc5f`, `da6e7d1`).
- [x] Category rename propagation to transactions/budgets/limits/aliases (`b0f05d6`). Limits: smart-rule actions/conditions are not remapped, and soft-deleted rows are invisible to the seam.
- [x] Widen `TrackedBill.paymentsMade/totalPayments` to `Long` (and the payday/insight Like models) (`5fcbc7f`).

### C. M5 interop
- [x] Backup settings subset + 1 transaction round-trip (`f65297f`).
- [x] Legacy 1000-iteration envelope decrypt in the interop test (`70f3096`).
- [x] JS-oracle rich fixture: tracked bills, goals, challenges, budgets, accounts, custom/hidden categories, merchant categories, conscience prefs, insight dismissals, home layout, number/date formats (`37f28a6`).
- [x] Rules from a real backup (`afb16f9`).
- [x] Export -> import round-trip both directions: JS fixture restores in Kotlin (`afb16f9`) and Kotlin export restores in the JS oracle (51 PASS crosscheck via the committed `data/tools/crosscheck-export.js`; `BackupExportInteropTest` writes the export it consumes).
- [x] Encrypted backup restore applies settings and replaces the ledger via the `replaceTransactions` seam (`12a6ec1`).
- [ ] CSV import incl. row-fix queue.

### D. M6 device proof (needs a user-provided ADB device)
- [ ] APK installs and launches.
- [ ] Fresh-install SMS scan and notification capture.
- [ ] Bill reminders fire locally.
- [ ] TalkBack walk; cold-start and jank vs v1.0.7 baselines.
- [ ] Merged-manifest permission audit on device (`aapt dump permissions`).

### D2. M7 hardening (no device needed)
- [x] Security review of the whole surface (fresh-context auditor, 2026-12-22): GO at `346629c` - no critical or high findings; 2 MEDIUM fixed (`4bc354e`, `7809c08`), remaining LOW items tracked.
- [x] Seeded fuzzing of every parser: SMS redaction, CSV/XLSX statement, backup JSON (`e659f13`) - found and fixed XLSX dimension OOM, quadratic prefix scan and BigInteger blowup.
- [x] Post-merge regression ledger closed (2026-12-22): every regression found after a wave has a capturing test or a documented exemption, plus a rule/check. Test references were verified to exist with `rg`; the JVM suites were not re-run by this agent (hard no-Gradle/no-JVM rule), so "captures" means the test asserts the fixed behavior, not a fresh red-on-revert run. Rule references are `PORTING_RULES.md` sections unless named otherwise.

  | # | Regression | Fix | Capturing test | Rule/check | Status |
  |---|---|---|---|---|---|
  | 1 | W1 listener-bound read a `Settings.Secure` substring, not the live service connection flag | `72c3e2f` | none | §2 review loop; M6 device item `notification capture` | EXEMPT: engine service flag, device-only |
  | 2 | W1 fake repository reachable in release builds and unbadged | `72c3e2f` | none | §7 wave gate (release assemble + manifest audit) | EXEMPT: BuildConfig/Compose shell, no Compose test harness |
  | 3 | W1 CSV date parser narrower than JS `Date.parse` bank formats | `72c3e2f` | `ColorLerpCsvSplitTest.csvDates_bankFormatsParse` | §4 `Date.parse` row | CLOSED |
  | 4 | W1 dropped JS surfaces (`ColorLerp`, `CsvBuild`, `SplitLogic`) | `72c3e2f` | `ColorLerpCsvSplitTest` (9 tests) | §1 parity matrix | CLOSED |
  | 5 | W1 sanitizer accepted `2^53` as a safe counter | `72c3e2f` | `SettingsSanitizersTest.sanitizeCounter_doubleAt2Pow53Rejected` | §4 `Number.isSafeInteger` row | CLOSED |
  | 6 | W1 `COUNT(*)` scans in `KharchaDb` | `72c3e2f` | none | M6 jank gate | EXEMPT: performance, device jank item |
  | 7 | W2 F1 `Collator` vs JS `localeCompare` (hyphen order) | `f32be15` | `DoubtFixesTest.localeCompare_hyphenatedNamesMatchJs` | §5 | CLOSED |
  | 8 | W2 F2 Kotlin `trim()` vs JS `trim()` (NBSP/FEFF) | `f32be15` | `DoubtFixesTest.trimJs_stripsNbspAndFeff` | §4 `trimJs` row | CLOSED |
  | 9 | W2 F4 `Double.toString()` used for JS-shaped ids | `f32be15` | `DoubtFixesTest.jsNumberToString_matchesJs` | §5 | CLOSED |
  | 10 | W2 F5 money overflow (`BillClaim` math, `CategoryModel` sum wrap) | `f32be15` | `CategoryModelTest.amountSumsSaturate`; `BillClaim` half: none | §4c bounds | PARTIAL: `BillClaim` EXEMPT, logic tests owned by another agent this wave |
  | 11 | W2 F6 extreme-ms date guards (`BillSchedule`/`BillReminders`/`PeriodReview`) | `f32be15` | `DoubtFixesTest.extremeMs_yieldsEmptyNotCrash` | §5 date traps | CLOSED |
  | 12 | W2 F7 NaN comparator tie / `-0.0` normalization | `f32be15` | none | §5 | EXEMPT: logic tests owned by another agent this wave |
  | 13 | W2 M1-M4 UI honesty (Pulse claim, counters, review reason, refresh/cancel, month qualifier, zero bars, switch semantics, Split off-main, preview badge) | `f32be15` | `PulseViewModelTest.metricsWithoutLimitStayHonestAboutSpend` (landed later in `17ab4fd`) | §4b | PARTIAL: only the Pulse metric is pinned; rest EXEMPT (Compose UI, no harness) |
  | 14 | W3 inbox dismiss matched any status instead of `pending` | `78083d1` | none | §2 review loop + seam KDoc | EXEMPT: engine SQL, no test harness |
  | 15 | W3 Pulse balance claim / honesty | `78083d1` | `PulseViewModelTest.metricsWithoutLimitStayHonestAboutSpend` | §4c honest nullable state | CLOSED (later test) |
  | 16 | W3 Split settlement races (`stateFlow.update`, swallowed `CancellationException`) | `78083d1` | none | §4c threading | EXEMPT: `kotlinx-coroutines-test` not available |
  | 17 | W3 `CategoryBudgetsTest` assertions weakened to pass | `78083d1` | `CategoryBudgetsTest.statusThresholdsOkWarnOver` (69_400/69_900/89_400/89_900 restored) | §1 done-gate (0 weakened) | CLOSED |
  | 18 | W3 `Locale.ROOT` date keys (`Achievements`/`Challenges`) + `ExportRange.ALL` overflow | `78083d1` | none pins locale or `Long.MAX_VALUE` (`ExportDataTest` exercises `ALL` only) | §4 `Locale` row | EXEMPT: logic tests owned by another agent this wave |
  | 19 | W4b1 `LedgerFilter` `Collator`/`Calendar`/`Locale` drift, `year < 100` guard | `0f35a15` | `LedgerFilterTest.parseLedgerDateKey...`, `dateKey keeps only txs...`; hyphen/year<100 not pinned | §4 `Math.round`/date rows | PARTIAL: call-site edges EXEMPT (logic tests owned elsewhere) |
  | 20 | W4b1 `AmountExpr`/`PulseMetrics` `floor(x+0.5)` vs JS `Math.round` | `0f35a15` | `AmountExprTest.half-paise ties round half-up through division`; `PulseMetricsTest` (no half-tie case) | §4 `Math.round` row (updated in this commit) | PARTIAL |
  | 21 | W4b2 `RuleEngine` explicit-null acceptance, trim, JSON escaping | `6f39128` | `RuleEngineTest.validateRule rejects explicit null...`, `normalizeRuleText and validateRule use JS whitespace trimming` | §4c null semantics + §5 | CLOSED |
  | 22 | W4b2 `InsightFacts` half-up/floor, exact math, date guards | `6f39128` | `InsightFactsTest.spike meanOrNull floors...`, `unicode NBSP whitespace trims...`, `large-tx even-count median...` | §4c bounds | CLOSED |
  | 23 | W4 `StoreHelpers` sanitizer, control-char set, due-date `$` and TRANSFER matching | `4bdc42b` | `StoreHelpersTest` (107 JS tests + C1 keys + `billReminderOverdueKey` newline cases) | §5 | CLOSED |
  | 24 | BillSchedule Feb-29 clamp order (`withYear` before `withMonth`) | `419aa58` | `BillScheduleTest.monthlyFeb29AnchorKeepsDayInLongerMonths` | §5 date traps | CLOSED |
  | 25 | SafeToSpend JS-trim labels + proleptic date note | `419aa58` | `SafeToSpendTest.JS-trim whitespace labels...`, `short date note uses CLDR...` | §4 `trimJs`/date rows | CLOSED |
  | 26 | Payday projection/timeline parity (UTC pinning, unsafe amount guards) | `419aa58` | `PaydayTimelineTest.febClampJan31MonthlyAnchorLandsOnFeb28` (+ `pinUtc`), `MarkPaidSummaryTest.nonSafeIntegerAmountGuardsClaimToNull` | §5 | CLOSED |
  | 27 | RuleEngine integral safe `Double` + JS op error text | `2c209bc` | `RuleEngineTest.validateRule accepts integral safe Doubles...`, `names an absent op as undefined...` | §4 | CLOSED |
  | 28 | `InsightFacts` saturating narrowing past `Long.MAX` | `2c209bc` | `InsightFactsTest.spike current sum beyond Long saturates...`, `spike pctOver beyond Long saturates` | §4c bounds | CLOSED |
  | 29 | `Forecast` money output wrap | `b53cb88` | `ForecastTest.held-out sum beyond Long range saturates instead of wrapping negative` | §4c bounds | CLOSED |
  | 30 | `Rhythm`/`LedgerDays` paise sums wrap | `646c7f4` | `RhythmTest.characterization - paise sums saturate...`; `LedgerDaysTest.buildDayRows - day spend sum saturates...` | §4c bounds | CLOSED |
  | 31 | XLSX dimension OOM, quadratic currency-prefix scan, BigInteger blowup | `e659f13` | `UntrustedParserFuzzTest.hugeNumericAmountCellsAreRejectedWithoutBigIntegerBlowup`, `longCurrencyPrefixRunParsesInLinearTime`, `lyingHugeWorksheetDimensionIsIgnored`, `outOfGridWorksheetDimensionIsIgnoredWithoutThrowing` | §8 final hardening (fuzzing) | CLOSED |
  | 32 | XLSX zip entry and statement file read unbounded | `8a8a22f` | `StatementXlsxTest.oversizedWorkbookPartIsUnreadableInsteadOfHeldWhole`, `workbookPartAtTheEntryCapIsStillRead`; `ImportStatementStateTest.readStatementBytesAcceptsTheCapAndRefusesOneByteMore` | §8 hardening | CLOSED |
  | 33 | Raw SMS body leaked under stealth in both inbox surfaces | `7809c08` | `UnrecognizedScreenTest.stealthMasksTheRawSmsBody` | ADR-001 one masking boundary (no PORTING_RULES section yet - gap) | CLOSED |
  | 34 | Backup import unbounded; settings applied before the ledger | `96f5a6f` | `BackupStateTest.importSizeGuardAllowsUnknownAndCapsKnownOversize`, `boundedReadReturnsSmallInputAndRefusesOversize`, `restoreRunsTheLedgerBeforeSettings` | §4c boundaries + §8 replay | CLOSED |
  | 35 | Soft-delete reported row count as success (no-op batches, repeated ids) | `c33db2d` | `SoftDeleteOutcomeTest.onlyPositiveCountsAreDeletedIds`, `aNoOpBatchIsNotSuccess`, `aRepeatedIdCannotInflateTheCount` | §4c | CLOSED |
  | 36 | Plan writes were multiple backend writes (non-atomic) | `c33db2d` | `PlanStoreTest.oneMutationIsOneBackendWrite`, `aWriteCarriesEveryListInOneValue` | §4c | CLOSED |
  | 37 | Lock composed content under the overlay, allowed recents capture, CSV export while hidden | `618e982` | none | §7 visual gate + M6 | EXEMPT: Activity window flags/instrumentation |
  | 38 | FLAG_SECURE activity cast failed through context wrappers | `34f1913` | none | §4b Compose context | EXEMPT: Android context wrapper |
  | 39 | A11y pass: duplicated/stealth-leaking semantics, sub-48dp targets, missing labels, overflow, skeleton sizes | `61c7f4a` | none | `docs/visual-direction.md` a11y bar + M6 TalkBack | EXEMPT: Compose semantics |
  | 40 | App files included in backup and transfer | `4bc354e` | none | §7 manifest/permission audit | EXEMPT: XML config only |
  | 41 | Long payment counters rejected at the sanitizer boundary | `618e982` | `StoreHelpersTest.trackedBills_paymentCountersAboveIntRangeAccepted` | §4 `Long` row | CLOSED |
- [x] Judge fails first: mutating `SettingsSearch.searchSettings` turned `SettingsSearchTest` red, the mutation was reverted (diff 0) and the suite went green again (2026-12-22).
- [x] Rulebook stress test re-run (2026-12-22, 3 files translated twice, diffed into rules, translations discarded; 7 table rows + §4b/§4c added, `82c22e0`).

### E. Module-level quirks (documented, not yet closed)
- [x] `statementXlsx`: SSF format quirks ported (`dbf2801`); General >11 significant digits stays a documented divergence.
- [x] `billNotifications`: JS test ledger closed (`c313967`); async expo orchestration lives in `app/notifications` by design.
- [x] `rhythm`/`ledgerDays`: saturating sums (`646c7f4`).
- [x] `safeToSpend`: JS-mapped tests with documented skips (`646c7f4`); `nowMs` nullable variant is `Rhythm`s (the JS safeToSpend has none).

### F. Roadmap features (approved; `docs/ui-ux-roadmap.md`)

Reference parity queue (ranked from the read-only reference analysis, 2026-12-22; clean-room behaviour only):
- [x] Insights completion (donut share, scan actions, budget-edit dialog, recurring-row nav) - M (`9b5cbbf`, `c786125`).
- [x] Bill reminders: notification channels, actions and scheduling worker - M (`95d14cd`).
- [x] Onboarding flow (`1bf9774`; page 3 cannot scan SMS - no inbox reader seam).
- [x] Home-screen widgets - L: spending summary, recent 3, quick add (`900346e`, `0926af1`), budget ring + next bills (`8098781`); platform RemoteViews, tap deep-links, refresh on data change.
- [x] Reimbursements - M (`d683ff4`).
- [x] Recurring transactions management - M (`be16738`).
- [x] Goal detail screen - S (`daf539a`).
- [x] Budget history drill-down - S/M (`ae1a0dc`, entry `31d0044`).
- [x] Transaction receipt attach - M (`4193ebe`; transactional attach/revert) and transaction detail overlay - M (`605ffa0`).
- [x] Balance-history chart, exchange-rates UI - S/M (`6290113`, `3ef9b7c`, scrub `c914e96`); ledger totals conversion (`605ffa0`) and profile search (`089652c`) wired.
- [x] Loans + EMIs - L (`88c9f47`; amortization math in `LoansState`, Profile-hosted, searchable `581a545`).
- Considered and rejected as product surface: paywall, cloud AI chat, webhooks (the port is offline-first).

Visual bar goal: every screen should look and feel **better than the upstream reference app** - richer hierarchy, calmer surfaces, purposeful motion, consistent components - while staying clean-room (behavior and information architecture only, never copied code/assets).
- [ ] Shared design system: section headers, stat cards, money text, pills, progress bars, grouped list rows, empty states, skeletons.
  - Primitives landed in `6af9da6` (`KharchaComponents.kt` + `docs/visual-direction.md`).
  - All screens migrated: review, unrecognized, categories, learned (`a8e3205`); accounts, account detail, net worth, plan (`2e5ff82`); profile, rules, rule editor, quick add (`9474da5`); settings capture, SMS check-up, import, share intake (`5d0d9fa`); share card, reviews, achievements, calendar (`e8161be`).
  - Remaining visual work: rendered screenshot/200%-font proof on a device (blocked with M6), and the motion/haptics taxonomy.
- [ ] Icons: monograms, account badges, 149-merchant dictionary and payment-method glyphs done (`51596b9`); user icon picker remains.
- [ ] Privacy mode: store + Profile toggle + masking on every screen (`225dc5f`, `da6e7d1`); app lock (device credential, persisted timeout, insecure-device fallback) in `d8e9e16`. Biometric-first prompt via the platform BiometricPrompt with credential fallback (`df139a1`); no androidx.biometric needed.
- [ ] Dynamic color + expressive motion, haptics, grouped lists, skeletons.
- [ ] Interactive charts, analytics breakdown.
- [ ] Widgets, voice quick-add, share studio, achievements + celebration, PDF report, spending calendar screen.
- [ ] Theme variants (accents, AMOLED, font choice).

## Proof bar per item
`:logic:test :data:testDebugUnitTest :app:assembleDebug` green - targeted slice tests - red-then-revert mutation check -
fresh-context review PASS with file:line - `git diff --check` - `PORT_PLAN.md` §9b ledger update.
Device items additionally need `adb` output/logcat evidence.
