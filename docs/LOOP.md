# The v1.0.2 loop — how this programme was actually run (2026-12-10)

Numbers-backed process doc for the `feat/v10full-b1-foundation` programme.
Written Anthropic-migration-style: what the problem was, how the agents
ran, what the gates caught, and what is honestly still open. Counts below
are measured by the quoted commands (snapshot refreshed 2026-12-10 at
`kharcha` `517aaf9`, `kharcha-core` `9455a8b`, both local only). Architecture
contracts live in `docs/ARCHITECTURE.md`.

## Why

The app had trustworthy capture (Rust parser + Kotlin pipeline) but no
trustworthy *money truth* on top of it: balances came from the latest
stated snapshot, bills/goals/budgets were partial or absent, rules did
not exist, statement import did not exist, and parser misses vanished
silently. The master plan (`scratch/v10full-master-plan.md`) inventoried
88 surfaces, excluded 6 on zero-network/product grounds, and ordered the
rest into dependency-sorted batches 0–10 so each batch shipped coherent
even if the programme stopped. The maintainer locked three decisions up
front (`scratch/v10full-decisions.md`): Plan as a stack screen (not a
5th tab), full SMS bodies retained only in a bounded local queue with
privacy copy rewritten in the same batch, and picker + notifications
approved in principle (sequenced to their batches).

## How the agents ran

- **One orchestrator, named subagent builders.** The coordinator session
  scoped every slice, integrated every diff, and made every local commit.
  Builders (`@reviews-builder`, `@calendar-builder`, `@accounts-builder`,
  `@store-wiring`, `@hub-ui`, `@pulse-wallets`, `@core-parser`, the
  D/E/F/G/H/I/J slice owners, and review agents) ran with the inherited
  model, owned disjoint file sets, and reported back defects instead of
  fixing outside their brief. Builders did not commit.
- **Skills from the index, not from memory.** Before a slice, the
  relevant skill was routed via the global skills index
  (`~/.agents/skills_library/INDEX.md`, 1–3 skills on demand) — e.g.
  Expo/React Native animation and design skills for UI slices — rather
  than improvising patterns. Global rules outrank repo prose.
- **Be-delusional briefs.** Ambition at scope level, surgical at diff
  level (master plan §1.1/§6). Each brief named four things bounds-first:
  1. *Tame ceiling* — what the slice explicitly does not attempt.
  2. *Lever* — the one move-37 idea adopted for that area (e.g.
     self-healing derived balances, corrections teaching rule drafts).
  3. *Invariant* — the money-truth rule that must survive the diff
     (paise integers, thin-history nulls, nothing auto-books, stealth).
  4. *Proof bar* — the exact test/device evidence required before the
     orchestrator would integrate. No scaffolding was specified beyond
     that; builders owned the how.
- **TDD red–green evidence rule.** Pure utils were written tests-first.
  The builder had to record the RED failure (right failure, right
  reason) and then GREEN with counts. A behaviour change without a
  corpus/test row was a regression by definition. JSX-only slices
  stated util tests + device proof as their evidence, as such.
- **Reviewer trio, then fix waves.** Three independent reviewers ran
  over the integrated range:
  - **Critic** — spec conformance vs the master-plan batch + clean-room
    boundary. Verdict on B1/B2: FAIL (literal vs plan).
  - **Challenger** — edge cases: thin history, deleted rows, duplicate
    keys, stealth. Found the transfer-seam defect (HIGH).
  - **Auditor** — real command output only: tsc/lint/test/cargo counts,
    `.so` hashes, secret/path scans. No mocked passes.
  A Success Auditor role owned the device loop (skipped until the final
  user-go loop — see open items). Critic/Challenger findings were fixed
  in named waves, each wave one orchestrator commit set:
  FA (`b8d2dce`: transfer seam, phantom-dues cap), FB (`026c386`:
  billClaim, forecast nulls, discrepancy, calendar), FC (`d9ec9da`:
  pickers, Accounts balances, persisted banner, dead sheet), then the
  FW wave (`a0e181f`, `1ffcca3`, `2194d2f`, `e076e91`, `a75989c`:
  budget single-source, safe-spend honesty, XLSX sheet picking,
  teach→rule opt-in, payday timeline).
- **Max-2-attempts loop rule.** At most 2 targeted fix attempts per
  failure class (3 runs total), then halt and report. Never weaken,
  delete, or skip a test/type/lint gate to pass.
- **Gates per commit.** `npx tsc --noEmit` → `npx expo lint` →
  `npm test` (counts recorded) → `cargo test` (core/native batches) →
  arm64 Kotlin compile (native batches), plus a pre-commit secret/path
  scan (`C:/Users`, `sk-`, `*_KEY=*`, `.dev.vars`, `*.jks/*.keystore`).
- **Local-only protocol.** No git push, no PR, no tag to any remote at
  any point in the programme. Local branches/commits only; releases are
  a separate explicit maintainer decision.

## Numbers (measured 2026-12-10, refreshed)

| Measure | Value | Command |
|---|---|---|
| kharcha commits on `feat/v10full-b1-foundation` ahead of `main` | 111 (HEAD `517aaf9`, local only) | `git rev-list --count main..HEAD` |
| JS tests | 999 pass, 0 fail | `npm test` (`node --test src/utils/*.test.mjs src/theme/*.test.mjs`) |
| Typecheck / lint | `tsc --noEmit` exit 0; `expo lint` exit 0 | `npx tsc --noEmit`, `npx expo lint` |
| Native Kotlin compile (arm64) | BUILD SUCCESSFUL | `android\gradlew.bat :kharcha-engine:compileDebugKotlin -PreactNativeArchitectures=arm64-v8a` |
| kharcha-core cargo tests | 253 pass, 0 fail (36+0+11+18+22+50+9+16+44+6+29+12+0) | `cargo test` in `../kharcha-core` |
| kharcha-core FFI exports | 18 | `Select-String -Path src/ffi.rs -Pattern '#[uniffi::export]'` |
| kharcha-core crate / latest tag | crate 0.2.0 (Cargo.toml); latest tag `v0.2.0` (`af2e27e`, local + remote) | `Cargo.toml`, `git tag -l`, `git ls-remote --tags origin` |
| Native DB schema version | 6 (committed; v6 inbox dedupe/indexes) | `KharchaDb.kt` |

Verified at snapshot: kharcha JS tests/tsc/lint/Gradle compile green at `517aaf9`, and kharcha-core cargo tests green at `9455a8b`; JS (999) and cargo (253) counts re-measured live in this docs pass (wave 3 + k2-1d; see addendums). Not re-run in this docs pass: device loop (pending user go). Cargo-fuzz compiles and runs locally under WSL Ubuntu (cargo-fuzz regression PASS, nightly 1.102 / clang 21 / cargo-fuzz 0.13.2, `CARGO_BUILD_JOBS=2`, corpus replay exit 0, cov 8692; `.wslconfig` 2 GB/2 CPU/1 GB swap written, applies on next restart); the GitHub `ubuntu-latest` nightly job remains unverified until an owner-approved push.

## Batch status 0–10 (honest)

| Batch | Status on branch |
|---|---|
| B0 in-flight (Reviews, Calendar, Accounts lite, core round-2) | Landed; core commits `4997f0a` + `8301ffd`, `.so` rebuilt (`06601ca`). |
| B1 money-truth foundation + shells | Landed (balances, discrepancy, categories, hub, Pulse); FA/FB/FC fixes in. |
| B2 capture wins + home | Landed (QuickAdd, UnsortedWalk, Ledger filters/totals, home tiles/banner/preview, edit-home); FW budget single-source follow-up in. |
| B3 tracked bills + Plan | Complete (D1–D4 incl. mark-paid, due-dots, pill); bill-delete UI in FW-B2. |
| B4 goals/challenges/budgets | Complete (E1–E5 utils + stores); leftovers landed: AddToGoalSheet, rename-by-id, system theme, format prefs (date-format threading now complete at all sites incl. Teach). |
| B5 typed accounts + outlook | Complete (F1–F5, SafeToSpendSheet `06be3af`); deferred: merge-to-new-target, SafeToSpend unknown-bills deviation (below). |
| B6 insights depth | Complete (G1–G5, conscience, PaydayCard). |
| B7 smart rules | Complete on branch (engine, editor, import/export, apply-to-past, native drain); live-path gap remains (below). |
| B8 capture trust | Landed (scan records DB v4, check-up/tracking, inbox DB v5 + teach + privacy copy, onboarding, tracked-apps guidance dialog — guidance only, no installed-apps listing, per maintainer decision). |
| B9 import + data depth | Landed with honest limits (CSV tiered import, XLSX, PDF unsupported, export dialog, encrypted backup); see deferred list. |
| B10 long tail | Not executed as a batch. Droppable by design; share card shipped (`src/utils/shareCard.ts`, `app/share-card.tsx`, stealth masking). QS/widget proof, groups/loans/reimbursements not landed. |

### Current committed state (snapshot; refreshed)

Current HEADs (refreshed snapshot header): kharcha `517aaf9` (111 ahead of `main`), kharcha-core `9455a8b` (8 ahead of `origin/main`), both local only, no push/PR. The two bullets below are kept as the labelled historical snapshot at their commits (`2c75d73`/`6f0ec08`), superseded as current-HEAD claims by the refreshed header above.

- kharcha `2c75d73` (historical at that commit; `feat/v10full-b1-foundation`, then 110 ahead of `main`, local only, no push/PR): everything at `a7175b4` (K2 pipeline hardening, DLT trust gate, DB v6, share-card stealth masking, licence notices), plus this wave: NB category suggester (`categoryModel`+`categorySuggestion` in Add/Edit/Unsorted/Teach, precedence rules > exact > hardcoded > NB), merchant-alias store slice (sanitize-on-load, learn on merchant edit, wipe clears), XLSX sheet/column picker UI, review outcome counters util (snapshot proxy limits documented), date-format threading complete (all sites incl. Teach), rebuilt `.so` sync. Verified at commit: 996/996 JS tests, tsc 0, lint 0, Gradle arm64 BUILD SUCCESSFUL.
- kharcha-core `6f0ec08` (historical at that commit; `main`, then 7 ahead of `origin/main`, local only; latest tag `v0.2.0` at `af2e27e`, local + remote): K1 regex migration, K2-1/K2-1b money-truth (G8 could-not-debited forms, G9 prospective refunds, MED outstanding-spend), K2-trust `sender_trust_class` FFI, K4 CI remainder (unconditional cargo test/clippy/fmt/audit CI, 16 KB ELF gate, hash-sync gate, NDK r28 pin), cargo-fuzz scaffold (`d5895c1`: `fuzz/` crate + Linux nightly CI; superseded locally since that commit — scaffold compiles and runs under WSL Ubuntu, cargo-fuzz regression PASS (nightly 1.102 / clang 21 / cargo-fuzz 0.13.2, `CARGO_BUILD_JOBS=2`, corpus replay exit 0, cov 8692; `.wslconfig` 2 GB/2 CPU/1 GB swap written, applies on next restart), while the GitHub `ubuntu-latest` nightly job remains unverified until an owner-approved push). Verified at that commit: cargo test 213 passed, clippy/fmt clean, 18 FFI exports.

**Addendum (2026-12-10, post-commit docs refresh).** The wave above closed the K2-1b bypasses, the K4 CI remainder, the NB suggester, the merchant-alias store slice, the XLSX picker, and date-format threading. Review catches worth recording: reviewers found pure-util inherited-name defects (utils inheriting a name instead of deriving the value under test), and the NB suggester's precedence failed round 1 before passing round 2 once the precedence order (rules > exact > hardcoded > NB) was enforced — both caught by review, not by the green suites alone. kharcha-core is recorded as a vendored sibling repo (`.so` + bindings copied into `modules/kharcha-engine`, hash-sync gated), **not** a git submodule (no `.gitmodules`; conversion needs an owner decision + remote). Unified inbox v0 and the merchant-alias UI overlay have landed in the wave-2 commit (996 JS tests at that commit; the `reviewInbox` util screen counts as measured).

**Addendum (2026-12-10, wave 3 — challenger-2 → k2-1c cycle).** Challenger-2 found further bypass variants after k2-1b; wave 3 fixes them in kharcha-core as K2-1c (EMI-bounce curly/broadened negated-debit forms, prospective-refund shall/expected-shortly, failed-debit charge booking, bill-header spend markers; +18 tests, cargo suite then 231 (historical at wave 3; superseded by k2-1d addendum below); `tests/k2_1c_bypasses.rs`). Same wave, JS low fixes: NB preselect specificity (`m:`/≥2-token rule, +2 tests) and `reviewInbox` balance-tx namespace (+1 test; JS suite now 999). Snapshot hashes above (`2c75d73`/`6f0ec08`) were the last numbered snapshots at wave 3 and are now labelled historical-at-that-commit; the refreshed snapshot header (`517aaf9`/`9455a8b`) and these wave-3 counts supersede them as current claims and land in commits together with this docs pass. Counts re-measured live in that wave-3 pass: `npm test` 999/999, `cargo test` 231 passed / 0 failed (historical at wave 3; superseded by k2-1d below).

**Addendum (2026-12-10, k2-1d — challenger round 3).** K2-1d fixes landed in kharcha-core working tree (bill-amount prefix HIGH wrong-amount fix, MED-1 penalty/fee gate, residual bill-header spend, pre-anchor fallback + documented synthetic-only residuals; challenger R3 PASS 38 probes; +22 tests, cargo suite now 253; `tests/k2_1d_bypasses.rs`; JS suite unchanged at 999). Count re-measured live in this docs pass: `cargo test` 253 passed / 0 failed.

### Remaining blockers (honest)

1. **Structured `ParseOutcome`/K2-2 + DB v7 + card-bill extraction (native B)** — blocked on the owner privacy decision re SMS evidence on booked transactions.
2. **cargo-fuzz CI proof** — scaffold + Linux nightly CI landed; compiles and runs locally under WSL Ubuntu (cargo-fuzz regression PASS, nightly 1.102 / clang 21 / cargo-fuzz 0.13.2, `CARGO_BUILD_JOBS=2`, corpus replay exit 0, cov 8692; `.wslconfig` 2 GB/2 CPU/1 GB swap written, applies on next restart); GitHub `ubuntu-latest` nightly job unverified until owner-approved push.
3. **Merge new-target / PDF import / QS-widget proof / groups-loans** — deferred/out of scope as previously noted (XLSX sheet/column picker is landed).
4. **Final device loop** — Metro + adb on real arm64 device pending explicit user go; suite-green is not device-verified.
5. **Release hygiene** — no push/PR from this programme; kharcha `517aaf9` 111 ahead of `main`, kharcha-core `9455a8b` 8 ahead of `origin/main`; kharcha-core crate is 0.2.0 (Cargo.toml) and latest tag is `v0.2.0` (`af2e27e`, verified local + remote; no newer tag claimed).

## What we would do differently (3 honest items)

1. **Worktree drift (Batch 2).** The worktree experiment failed:
   builders wrote the main tree anyway, worktrees were removed, and
   integration happened from the main tree (two commits are literally
   named `worktree-final`). Lesson: don't spawn isolation machinery the
   briefs won't actually use; serialise store edits through the
   orchestrator from day one and say so.
2. **Ephemeral dismissal caught by the Critic.** The home banner
   dismissal initially lived in ephemeral component state — gone on
   remount, invisible to backup and to the next period. The Critic
   flagged it against the plan's persisted-once-per-period contract;
   FC persisted it. Lesson: dismissal/visibility state is data; design
   its storage lifetime in the brief, not as an afterthought.
3. **Transfer seam caught by the Challenger.** Round-2 parser typing
   marked own-transfer legs in Rust, but the Kotlin store keyed
   category off rules/`Other`, so JS spend/income filters could count
   both legs as real money movement. The Challenger rated it HIGH;
   FA made `Transfer` structural in the pipeline (wins over any rule
   category) plus JS `paymentMethod` guards. Lesson: a typed field is
   not a contract until every consumer layer keys on the same field —
   trace the seam end-to-end (parser → store → filter) in the brief's
   invariant list.

Next action: maintainer `go` for the `ParseOutcome`/K2-2 privacy decision, owner-approved push for the GitHub `ubuntu-latest` fuzz CI run (WSL local pass done; CI unverified until push), and the final device loop (tag/push/PR remain blocked without separate approval).
