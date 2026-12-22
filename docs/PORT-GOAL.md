# PORT-GOAL: definition of done for kharcha-native

Goal: a complete, fully native Android port of kharcha (Kotlin + Compose + Rust core),
proven by tests, with every JS feature either ported or documented as a justified skip.

Status: `logic` porting complete (`a3d8130`, now 1031 executed `:logic` tests green); UI, interop and
device proof open. Branch `port`, local-only, no remote. Latest full gate (2026-12-22):
logic 1031 · data 202 · app 649, 0 failures.

## Done criteria
- [x] Every portable TS logic module ported with the JS oracle test suite (78/78 portable; 10 RN-only justified skips).
- [x] Every MISSING module ported and reviewed (`PORT_PLAN.md` §9b ledgers).
- [x] M0 toolchain, M1 engine/seam, M2 data layer.
- [ ] Every one of the 29 JS routes has a Compose screen (see below).
- [ ] M5 interop proven against real v1.0.7 backup fixtures (both directions).
- [ ] M6 device proof on a real phone (install, SMS scan, notification capture, TalkBack, cold start/jank).
- [x] `:app:assembleRelease` green (2026-12-21, after lint-gradle fetch; re-verified 2026-12-22 on `17ab4fd` + the Insights refinements, `BUILD SUCCESSFUL in 2m 26s`).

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
- [ ] Post-merge regression ledger closed: each regression has a failing test + rule/check.
- [x] Judge fails first: mutating `SettingsSearch.searchSettings` turned `SettingsSearchTest` red, the mutation was reverted (diff 0) and the suite went green again (2026-12-22).
- [ ] Rulebook stress test re-run (3 files translated twice, diffed into rules, translations discarded).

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
- [ ] Privacy mode: store + Profile toggle + masking on every screen (`225dc5f`, `da6e7d1`); app lock (device credential, persisted timeout, insecure-device fallback) in `d8e9e16`. Remaining: biometric-only prompt (needs `androidx.biometric`).
- [ ] Dynamic color + expressive motion, haptics, grouped lists, skeletons.
- [ ] Interactive charts, analytics breakdown.
- [ ] Widgets, voice quick-add, share studio, achievements + celebration, PDF report, spending calendar screen.
- [ ] Theme variants (accents, AMOLED, font choice).

## Proof bar per item
`:logic:test :data:testDebugUnitTest :app:assembleDebug` green - targeted slice tests - red-then-revert mutation check -
fresh-context review PASS with file:line - `git diff --check` - `PORT_PLAN.md` §9b ledger update.
Device items additionally need `adb` output/logcat evidence.
