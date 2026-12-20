# HANDOFF — kharcha-native port (for Antigravity / next agent on this phone)

Written 2026-12-20 by the OpenCode orchestrator session. **Read this first, then
`PORT_PLAN.md`, then `PORTING_RULES.md`** (all in this repo root). Everything below
is local-only. Owner: Akash Priyadarshi (`AkashPriyadarshii`).

## 0. Mission & standing orders (verbatim intent)

- Goal (owner, ongoing): *"10000000x better than currently, locally everything."*
- **LOCAL ONLY. NEVER PUSH kharcha-native until the owner explicitly says so.**
  This repo intentionally has **no git remote** (`git remote -v` = empty). Do not
  add one. All merges/commits stay on this phone.
- Work autonomously in subagent waves (worktrees + branches), TDD + spec-driven +
  doubt-review driven. Stop only when everything is done or blocked on the owner.
- Maker never grades itself: implementer ≠ reviewer. Every wave ends with
  adversarial review(s) in fresh context before "done" is claimed.

## 1. Current state (verified 2026-12-20)

- Repo: `/root/kharcha-native`, branch `main` @ `fc16c51` (+ this HANDOFF commit).
- **486 tests green** (456 `:logic` + 30 `:data`), 0 failures/errors/skipped.
- `:app:assembleDebug` + `:app:assembleRelease` both BUILD SUCCESSFUL.
  APKs: `app/build/outputs/apk/debug/app-debug.apk`,
  `app/build/outputs/apk/release/app-release-unsigned.apk`.
- Merged manifest audit: **no INTERNET, no ACCESS_NETWORK_STATE, no FOREGROUND_SERVICE**
  (stripped via merger). `WAKE_LOCK` remains (WorkManager's own, harmless).
  `native-code: arm64-v8a x86_64`.
- All 9 feature branches are **merged into main** and their worktrees can be removed:
  `feat/logic-parity, feat/data-layer, feat/ui-shell, feat/logic-wave2, feat/ui-wave2,
  feat/seam-v2, feat/ui-wave3, feat/logic-wave3, feat/interop-m5` (interop branch tip =
  pre-M5 ancestor; M5 itself committed directly on main as `906be67`).
  Cleanup when ready: `git worktree remove <path>` ×9, `git branch -d <branch>` ×9.
  (Not done yet only because the orchestrator paused at handoff.)
- Sibling repos: `~/kharcha` (Expo original) `main@4d7ee9b` clean/synced — PR #47
  (backlog fixes) merged 2026-12-18, owner-gated pushes already done there;
  `~/kharcha-doc` `main@cc7dfb4` pushed (owner-gated). `~/kharcha-core` untouched
  this session. `~/workspace/akash-priyadarshi-coding` has local memorable commits
  (check `git status -sb` there; local commits only).

## 2. Toolchain recipe (this phone, Arch ARM proot — exact commands)

```bash
mise install java@21 gradle@8.13        # user-local; NOT activated in config, use explicit paths
export JAVA_HOME=$(mise where java@21)  # /root/.local/share/mise/installs/java/21.0.13.1+2.0.LTS
export GRADLE_USER_HOME=/tmp/opencode/gradle-home
export ANDROID_HOME=/root/Android/Sdk
cd ~/kharcha-native && ./gradlew :logic:test :data:testDebugUnitTest :app:assembleDebug --no-daemon
```

Gotchas (all hit live; do not rediscover):
- **JDK/cache pruning:** overnight `mise` prune once emptied
  `~/.local/share/mise/installs/java` (7.5K of symlinks) and the Gradle cache lost
  patches. If `mise where java@21` errors → `mise install java@21` again.
- **aapt2 is x86_64 in maven — cannot run on aarch64.** Fix (reapply after any cache
  wipe): take `com.android.tools.build:aapt2:8.13.0-13719691` linux jar from
  `$GRADLE_USER_HOME/caches/modules-2/files-2.1/...`, replace its `aapt2` entry with
  `~/Android/arm64-tools/extracted/build-tools/aapt2` (static ARM64), rezip in place.
  Also ensure `~/Android/Sdk/platforms/android-37 -> android-37.0` symlink exists.
- SDK is at `~/Android/Sdk` (platforms android-37.0/37.1, build-tools 36.0.0).
  `ANDROID_HOME` unset by default — always export it.
- Memory: `gradle.properties` already caps `-Xmx768m`, daemon off, parallel off.
  One toolchain at a time. Builds take 30s–3min; release ~3min.
- Versions pinned: AGP 8.13.0, Kotlin 2.2.20, Compose BOM 2025.09.01, Gradle 8.13
  (wrapper committed), compileSdk 37 / targetSdk 36 / minSdk 26.
- Pre-commit hook (`~/.githooks`, diff-check) rejects trailing whitespace;
  `gradlew.bat` CRLF is exempted via `.gitattributes` (`whitespace=-trailing-space`) — keep it.
- Git identity: `AkashPriyadarshii <272530059+AkashPriyadarshii@users.noreply.github.com>`
  (set locally in kharcha-native; set it in any new worktree repo copy too).

## 3. Architecture & module map

```
kharcha-native/
  PORT_PLAN.md        # plan, milestones M0-M6, §9b wave status (READ)
  PORTING_RULES.md    # rulebook: judge, loops, traps, gates (READ)
  HANDOFF.md          # this file
  app/                # Android app, Compose UI (io.kharcha.nativeapp)
  engine/             # Android lib: lifted Kotlin capture engine + kharcha-core .so (io.kharcha.engine)
  data/               # Android lib: KharchaRepositoryImpl + SettingsStore (io.kharcha.data)
  logic/              # pure Kotlin/JVM ported JS logic (io.kharcha.logic) — no Android deps
```

- **Engine lift:** 10 Kotlin files copied verbatim from
  `~/kharcha/modules/kharcha-engine` (package renamed to `io.kharcha.engine`),
  plus additive `countLive()/countNeedsReview()` in `KharchaDb`. The Expo bridge
  module (`KharchaEngineModule.kt`, 718 lines) was NOT lifted — replaced by the seam.
- **Seam (`io.kharcha.engine.api.KharchaRepository`, impl in `data/KharchaRepositoryImpl.kt`):**
  `liveTransactions(), transactionCount(), needsReviewCount(), cardBills(limit),
  insertTransactions(rows), softDelete(id), wipeAll(), isNotificationListenerBound()`
  (wave 1) + `updateTransaction(...): Boolean`, `updateTransactionPreservingReview(...)`,
  `unrecognizedInbox(limit): List<InboxItem>`, `setInboxOutcome(id, kind, reason)` (v2).
  `updateTransaction` classification + counter increments live in
  `data/RepositoryPureLogic.kt` + `SettingsSanitizers.kt` + `SettingsStore.incrementCorrectionEvent`.
- **Data:** `KharchaDb` = SQLiteOpenHelper **v7** (`kharcha_core.db`) — keep schema;
  no Room (deliberate). Settings = DataStore Preferences (`kharcha_settings`).
- **UI:** single-activity Compose, Route/Screen split, one `StateFlow` uiState per
  ViewModel, `collectAsStateWithLifecycle`, tabs Pulse/Ledger/Insights/Split
  (0ms transitions — Emil frequency gate), destinations profile + review-inbox.
  `FakeKharchaRepository` exists ONLY as debug preview data: wired in MainActivity
  iff `BuildConfig.DEBUG`, PREVIEW DATA badge derived from repo type. Release always
  uses `KharchaRepositoryImpl`.
- **Logic:** 36 Kotlin files ported (see §5). Money is `Long` paise everywhere.
  `JsCompat` (in `AccountKey.kt`) holds `trimJs`, `localeCompare`
  (lowercase-codepoint), `jsNumberToString`, `MAX_SAFE_LONG = 2^53-1`.

## 4. Methodology (how waves were run — keep doing exactly this)

1. **Spec first:** `PORT_PLAN.md` §5 + JS oracle source/tests in `~/kharcha/src/utils/`
   are the spec. Shopify lesson: the existing app is the spec; written specs rot.
2. **TDD:** Kotlin tests ported from JS `.test.mjs` expectations (verbatim values),
   RED → GREEN. **No-test-edits rule:** never weaken an expectation to pass; follow the
   JS implementation, log divergences as QUIRKS in the commit body.
3. **Subagent waves:** one worktree + branch per slice, disjoint directories,
   fixed contract signatures in the brief, Emil/aiforui rules in UI briefs.
   Agents: only `git add <own paths>` + commit. **Never** `git stash/reset/checkout`
   (agents collided this way in Anthropic's Bun port too).
4. **Doubt review:** fresh-context adversarial reviewer(s) get diff only, told to
   find why it's wrong. Bun pattern = **2 reviewers** (logic-parity angle +
   architecture/UI angle), disagreement → tie-break. Maker never grades itself.
5. **Judge validation:** mutation-check each wave (break one function → suite MUST
   go red → revert). Done wave 2 (grouping) and wave 3 (BudgetSuggest 500→501).
6. **Anti-stub:** stubbing to compile is forbidden; uncertain work = `TODO(port)` +
   report entry. Paragraph-long workaround-justifying comment = code is wrong, fix code.
7. **Mechanical parity first**, idiomatic refactor after (Bun). Quirks preserved+listed.
8. **Emil Kowalski rules** for all UI/motion (skill `emil-design-eng`,
   `/root/.agents/skills/emil-design-eng/SKILL.md` + deep ref
   `~/workspace/akash-priyadarshi-coding/skills/premium-app-craft-kit/references/03-micro-craft-and-physics.md`):
   animate only feedback/continuity/character; frequency gate (0ms for 100+/day actions);
   100–150ms micro / 125–200ms popover / 200–300ms sheet, exits ~20% faster;
   never ease-in entrances, never scale(0) (0.92–0.96 from origin); interruptible
   springs (critically damped for opacity/color, bounce 0.10–0.15 spatial, never >0.25
   productivity); state updates immediately; hairline borders; tnum on money;
   ≥48dp targets; zero motion under reduced-motion. Plus aiforui prompts
   (`~/workspace/akash-priyadarshi-coding/templates/ui/aiforui-prompts.md`):
   worst-case data (`/break-ui`), layout-shift discipline, subtraction/no-slop,
   strict `review-animations` gate at integration.
9. **Memorable:** before a task recall (`memorable_recall` MCP + grep
   `~/workspace/akash-priyadarshi-coding/memorable/procedures/`); after verified
   change add procedure dated file + run `memorable/export.sh` + local commit
   (that repo: local commit only, push only when owner asks).

## 5. Port ledger

**Ported & tested (logic/, 486-test suite incl. data):**
Money, MerchantCategory, TxDedupe (+SubmissionDeduper), CsvImport (incl. P2-2 row-fix),
CsvBuild, ColorLerp, PeriodSeries (+stats/dateFormat embedded), SplitLogic,
AccountBalance, AccountKey, BalanceDiscrepancy, BalanceGaps, ReviewInbox,
ReviewOutcomes, CategoryModel (Complement NB), CategorySuggestion, PeriodReview,
BillSchedule, BillClaim, CardBill, BillDueDots, BillReminders, BackupCrypto
(AES-256-GCM/PBKDF2 envelope — **byte-identical vs JS golden fixture, node
cross-decrypt PASS both directions**), BackupPreview, ExportData
(JSON.stringify replica), StatementTable, StatementDedupe, StatementPreview,
SavingsRate, BudgetSuggest, CategoryBudgets, BudgetWindows, GoalProgress,
Achievements, Challenges. Data: repository impl, SettingsStore, sanitizers
(conscience/correction counters/classify/fix-rate), v7 schema fixture test.

**UI done:** theme tokens (Obsidian Metal/Paper Alabaster), tab shell,
Ledger (real), Pulse (real safe-to-spend: limit − month spend), Insights
(monthly bars real), Split (settlement + save), Profile (listener bound,
counts, persisted theme, counters), Review inbox (approve/fix/dismiss wired).

**Remaining — 50 of 88 `src/utils/*.ts` unported** (regenerate:
`ls ~/kharcha/src/utils/*.ts` minus logic/ filenames):
accountMerge, amountExpr, anchorScroll, backupJsonFileImport, billNotifications,
biometric, breakdown, budgetRollover, categoryColors, categoryRegistry, conscience,
consistency, dedupe, diagnostics, dialogDismissOrder, editAmount, forecast,
groupedList, homeDelta, hydrateCoordinator, insightFacts, ledgerDays, ledgerFilter,
ledgerTotals, manualEntryMode, markPaidSummary, merchantAlias, merchantDisplay,
netWorth, paydayProjection, paydayTimeline, pulseMetrics, reclassify,
recurringCommitments, rhythm, ruleApplyPast, ruleEngine, safeToSpend,
settingsSearch, shareCard, shareIntake, smsTeach, spendingCalendar,
statementSheetPick, statementXlsx, storeHelpers, supportLinks, transactionMerge,
unsorted, wavyMeter.
(Several are RN/UI-bound source-scans that die with RN — port only the pure core;
`storeHelpers.ts` (1547 lines) blocks `buildBackupPayload` — its sanitizer chain
+ `ruleEngine.ts` are the wave-4 unlock.)

**Remaining UI (JS screens not yet ported):** AddExpense/manual entry flow,
import-statement UI (logic ported, UI not), CSV picker import flow, onboarding,
rules list/editor screens, accounts screens, calendar, categories/learned-categories,
achievements screen, plan/networth screens, unrecognized SMS manager full flow,
share-intent quick-add, SMS checkup/scan UI, settings-tracking, bill reminders
WorkManager glue (logic decisions ported; scheduling glue not), share-card.

**Known gaps/quirks (do not rediscover):**
- Seam lacks: amount-edit learning (`userEdited` is TS-only, no DB column),
  share-intent ingest, SMS scan trigger, backup export/import entry points.
- Counter increment after `updateTransaction` is fire-and-forget IO (process-death
  window) — documented in seam KDoc. Pre-read+update not atomic.
- `setInboxOutcome` writes kind/reason columns only, NOT status (engine semantics).
- Exclusions ledgers: wave-2 in `30f2c11` body + PORT_PLAN §9b; wave-3 in
  `c95f753` body. Fractional/NaN JS cases unrepresentable in Long APIs — ledgered,
  not silently dropped. Achievements ±1e20 adapted to ±9e15.
- Kotlin `Regex \s` is ASCII-only vs JS Unicode (statement cells) — documented quirk.
- `localeCompare` = lowercase-codepoint approximation (matches JS on ASCII names;
  accented collation diverges — accepted, documented in code).

## 6. IMMEDIATE next steps (in order)

1. **Run the wave-3 doubt reviews** — they were launched and died on model quota
   before reporting (sessions `ses_d7026ad38f…` logic angle, `ses_d7026ad40f…`
   seam/UI angle; respawn fresh if sessions are gone). Briefs: reviewer #1 =
   logic parity vs JS oracle (test weakening, NB/FNV/BillClaim spot-checks,
   traps); reviewer #2 = seam/UI honesty (counter semantics, Pulse math trace,
   Split payload conventions vs JS `addManual`, Emil greps, fake-data paths).
   Fix ALL findings before calling wave 3 done. (Wave-1/2 reviews already
   completed and fixed: `f32be15` and earlier; see PORT_PLAN §9b.)
2. **Wave 4:** `storeHelpers.ts` sanitizer chain → `buildBackupPayload` port
   (unblocks full backup interop with the M5 crypto envelope) + `ruleEngine.ts` +
   `insightFacts.ts` (443 lines, deps ready) + next utils batches from §5 list.
3. **Wave 5:** remaining screens (AddExpense, import-statement UI, rules,
   accounts, calendar, categories, onboarding, share-intent, scan UI) +
   bill-reminder WorkManager glue in `data/` + backup export/import UI entry points.
4. **M6 device proof** (when owner enables wireless ADB / attaches device):
   arm64 adb = `~/Android/arm64-tools/extracted/platform-tools/adb` (x86_64 SDK adb
   cannot execute). `adb devices` was EMPTY on 2026-12-20 — needs owner action.
   Then: install debug APK (package `io.kharcha.nativeapp` — distinct from shipping
   kharcha, safe), launch, screencap at 320dp + 200% font, TalkBack walk,
   capture-pipeline smoke (listener bound state), cold-start/jank vs v1.0.7
   baselines (cold median 510ms, Ledger jank 1.3–1.8%, PSS 170MB). Record in
   `docs/verification.md` style: Verified vs Not verified. **Even after M6 proof
   the repo stays LOCAL until the owner says otherwise.**

## 7. Quota / cuts chronology (this session, so you can plan around it)

- Subagent (free model) hit `Free usage limit reached` **repeatedly**: wave-2
  launch (3 agents), resume attempt (3 fails), logic-wave2 twice, wave-3 doubt
  reviewers (2 fails at the very end). Intermittent — fresh respawns often worked
  when resumes didn't. UI/interop agents completed on respawn.
- Mitigation that worked: small disjoint slices, commit early/often (work is
  resumable from git), respawn fresh subagent with state summary instead of
  grinding the same session, orchestrator does small fixes directly.
- Main-session model kept working throughout; biggest main-session blocks were
  the wave-1/2 doubt fixes. If your subagent pool is the same free tier, expect
  the same flakiness — batch sizes of 1–3 agents, verify after each.

## 8. Verification cheat-sheet

```bash
export JAVA_HOME=$(mise where java@21) GRADLE_USER_HOME=/tmp/opencode/gradle-home ANDROID_HOME=/root/Android/Sdk
./gradlew :logic:test :data:testDebugUnitTest :app:assembleDebug :app:assembleRelease --no-daemon
python3 -c "import glob,xml.etree.ElementTree as ET; ..."
~/Android/arm64-tools/extracted/build-tools/aapt2 dump permissions app/build/outputs/apk/debug/app-debug.apk
cd ~/kharcha && npm test   # JS oracle must stay green (never edit tests to pass)
```

## 9. Do-nots

- Never push kharcha-native (no remote — keep it that way until owner says).
- Never `git stash/reset/checkout` inside agent waves.
- Never weaken/delete/skip a ported test expectation; exclusions need a ledger entry.
- Never read/log secrets (`.env*`, tokens, keys) — global rule, `~/AGENTS.md`.
- Never hand-edit `~/kharcha` Expo native dirs (CNG) if you touch the original.
- Never claim done from subagent reports alone — rerun gates at integration.
