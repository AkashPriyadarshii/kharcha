# The v1.0.2 loop — how this programme was actually run (2026-12-09)

Numbers-backed process doc for the `feat/v10full-b1-foundation` programme.
Written Anthropic-migration-style: what the problem was, how the agents
ran, what the gates caught, and what is honestly still open. Every count
below was measured by running the quoted command on 2026-12-09; nothing
is estimated. Architecture contracts live in `docs/ARCHITECTURE.md`.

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

## Numbers (measured 2026-12-09)

| Measure | Value | Command |
|---|---|---|
| kharcha commits on `feat/v10full-b1-foundation` ahead of `main` | 104 (HEAD `2194d2f`, main `e088ce1`) | `git rev-list --count main..HEAD` |
| JS tests | 871 pass, 0 fail | `npm test` (`node --test src/utils/*.test.mjs src/theme/*.test.mjs`) |
| Cargo tests, working tree | 145 pass, 0 fail (35 unit + 9 never_book + 16 notifications + 44 parity + 29 reverse_round2 + 12 timing_probes) | `cargo test` in `../kharcha-core` |
| Cargo tests, committed at core HEAD `8301ffd` | 133 (145 − 12 untracked timing probes) | `git ls-files tests` + arithmetic above |
| TS utils in `src/utils/` | 68 modules, 66 `*.test.mjs` files | `Get-ChildItem src\utils\*.ts` / `*.test.mjs` |
| Native DB schema version | 5 | `KharchaDb.kt` helper version + `onUpgrade` chain |
| kharcha-core crate version | 0.2.0 | `../kharcha-core/Cargo.toml` |

Verified for this doc pass: `npm test` and `cargo test` re-run green.
Not re-run here: tsc/lint (per-commit gates above were the
orchestrator's), device loop (pending user go).

## Batch status 0–10 (honest)

| Batch | Status on branch |
|---|---|
| B0 in-flight (Reviews, Calendar, Accounts lite, core round-2) | Landed; core commits `4997f0a` + `8301ffd`, `.so` rebuilt (`06601ca`). |
| B1 money-truth foundation + shells | Landed (balances, discrepancy, categories, hub, Pulse); FA/FB/FC fixes in. |
| B2 capture wins + home | Landed (QuickAdd, UnsortedWalk, Ledger filters/totals, home tiles/banner/preview, edit-home); FW budget single-source follow-up in. |
| B3 tracked bills + Plan | Complete (D1–D4 incl. mark-paid, due-dots, pill); bill-delete UI in FW-B2. |
| B4 goals/challenges/budgets | Complete (E1–E5 utils + stores); leftovers landed: AddToGoalSheet, rename-by-id, system theme, format prefs (threading remainder deferred, below). |
| B5 typed accounts + outlook | Complete (F1–F5, SafeToSpendSheet `06be3af`); deferred: merge-to-new-target, SafeToSpend unknown-bills deviation (below). |
| B6 insights depth | Complete (G1–G5, conscience, PaydayCard). |
| B7 smart rules | Complete on branch (engine, editor, import/export, apply-to-past, native drain); live-path gap remains (below). |
| B8 capture trust | Landed (scan records DB v4, check-up/tracking, inbox DB v5 + teach + privacy copy, onboarding, tracked-apps guidance dialog — guidance only, no installed-apps listing, per maintainer decision). |
| B9 import + data depth | Landed with honest limits (CSV tiered import, XLSX, PDF unsupported, export dialog, encrypted backup); see deferred list. |
| B10 long tail | Not executed as a batch. Droppable by design; share card queued (`react-native-view-shot`), QS/widget proof, groups/loans/reimbursements not landed. |

### Deferred / known-open items (do not round up)

1. **Merge new-target** — guided merge exists; creating a brand-new
   target account inside the merge flow is deferred.
2. **Live-path rules gap** — user rules run in the JS SMS drain and on
   manual add, but the live SMS receiver / notification listener paths
   call the pipeline with no rules (documented in
   `KharchaCapturePipeline.kt`). Needs native rule storage.
3. **SafeToSpend unknown-bills deviation** — a null/unknown bills-due
   counts as 0 due but flags `partial: true`, instead of nulling the
   whole figure. Unknown derived balance still returns `null`.
4. **PDF import unsupported** — honest guidance to export CSV instead;
   no PDF reader dependency was added (maintainer decision).
5. **XLSX first-mappable-sheet** — workbook scan returns the first
   sheet with a mappable header; multi-sheet merging is out of scope.
6. **Date-site migration remainder** — DMY/MDY/ISO prefs + hub pickers
   landed; threading the pref to every remaining date render site is
   the remainder.
7. **K1 regex migration in flight** — see `docs/INTEGRATION.md`
   (kharcha-core). `.so` rebuild + bindings regen still owed at land.
8. **Final device loop** — Metro + adb pass on a real arm64 device is
   pending an explicit user go; suite-green is not device-verified.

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

Next action: maintainer `go` for the K1 core landing + final device loop.
