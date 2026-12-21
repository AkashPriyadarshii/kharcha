# PORTING_RULES — kharcha (TS/RN) → kharcha-native (Kotlin/Android)

Rulebook per Anthropic's Bun→Rust port + large-migration guide (2026) and Shopify's RN→native rebuild (2026).
**Mechanical parity first, idiomatic refactor after.** Code should look transpiled from the JS original;
behavioral quirks are preserved and listed, never silently fixed. Fixes to legacy bugs are separate commits in `~/kharcha`.

## 1. The judge (parity before fan-out)

- Oracle = the JS implementation + its tests in `~/kharcha` (1,645 tests). Expected values are
  **recorded from the oracle**, never invented (characterization/golden-master method).
- Judge validation: the suite must be proven to catch breakage — mutation-check at each wave gate
  (deliberately break one ported function; suite MUST go red; revert). A judge that passes broken
  code is not a judge.
- Held-out validation: final gate uses inputs NOT in the JS tests (fresh values run through both
  JS oracle and Kotlin) to catch overfitting to the guiding goldens.
- Done-gate per slice: every ported test passes, **0 skipped, 0 deleted, 0 weakened**. Excluded
  JS tests are listed with a reason (source-scan invariants die with RN; replacement noted).

## 2. Loop architecture (1 implementer → 2 adversarial reviewers → 1 fixer)

- Reviewers get the diff only (no implementer reasoning), instructed to find why it's wrong.
  Disagreement between the two reviewers → third tie-break review.
- Same failure seen 3× = rule bug: stop fixing instances, amend THIS rulebook, regenerate the slice.
- Anti-stub rule: stubbing a function to compile/pass is forbidden. Uncertain work gets a
  `TODO(port)` marker + report entry — never a silent stub.
- Justification-comment smell: if a paragraph-long comment explains why a workaround is OK,
  the code is wrong — fix the code (Bun port rule).
- Compiler placement: Gradle is minutes-scale here, so it runs at slice gates, not inside the
  implementer loop (same tradeoff Anthropic made with cargo vs tsc). Error list → file → shard by module.

## 3. Parallel safety (worktrees)

- One worktree + one branch per slice, disjoint directories. Coordinator merges sequentially and
  **reruns the full gate after every merge** (branches green alone can fail together).
- Agents never run `git stash` / `git reset` / `git checkout <path>` / any git op except
  `git add <own paths>` + `git commit` (Bun false-start lesson: agents stepped on each other).
- Mechanical resumable queue: a JS file is done iff its Kotlin counterpart + tests exist and pass.
  Status ledger lives in PORT_PLAN.md §9b updates per wave.

## 4. TS → Kotlin mapping (lookup table)

| TS/JS | Kotlin | Notes |
|---|---|---|
| `number` (safe int) | `Long` | JS safe-int cap 2^53−1 enforced at boundaries |
| `number` (fractional) | `Double` | money NEVER Double storage; formatter overloads only |
| `string \| undefined` | `String?` | coalesce at call sites, not deep in logic |
| `Math.round` (half-up) | `java.lang.Math.round(x)` | Kotlin `round()` ties-to-even DIFFERS; `floor(x + 0.5)` has IEEE-754 odd-int `[2^52, 2^53-1]` & `0.49999999999999994` bugs |
| `parseInt(x, 10)` | `toIntOrNull()` | radix/whitespace semantics differ; validate first |
| `Number.isSafeInteger` | range check vs 9_007_199_254_740_991 | Double path: reject `>= 2^53` (rounds up) |
| `Date.parse` | explicit format list, STRICT | leniency differs per format; widen deliberately + test |
| object key order | data class field order | JSON byte-identity where fixtures demand it |
| regex `\d` etc | same syntax, verify anchoring | JS `$` vs Kotlin `matches()` (full-match) |
| `toFixed(2)` | integer paise formatting | banker's rounding differs; do integer math |
| union \`'a' \| 'b'\` | enum / sealed | stringly errors -> enum (DecryptResult pattern) |

## 5. Semantic traps (syntactically identical, semantically different)

The Bun port's 19 regressions were mostly this class. Known traps in kharcha's JS:
`Math.round` ties · `Date.parse` locale leniency · float money (rupees/100) · `Number.isSafeInteger`
on Double counters · JS regex `$` multiline · `String(value ?? '')` coercion in CSV escape ·
object spread key order in backup JSON · `parseInt` partial parses · timezone-local vs UTC dates
in CSV timestamps · `Array.sort` stability assumptions. Each ported module's commit lists its traps.

## 6. Review capacity (Shopify)

- Small checkpoints, not giant diffs. Agents review first (this rulebook + tests), orchestrator
  judges intent/architecture. Daily learning loop: every reviewer finding becomes a rule here
  or a lint/test — prose alone doesn't stick, checks do.
- Consistency is infrastructure: same shapes (`StateFlow` uiState, route/screen split) every screen,
  so each migrated screen is the example for the next.

## 7. Wave gates (evidence, not claims)

Per wave: `:logic:test :data:testDebugUnitTest :app:assembleDebug` (+ release at M6) green ·
mutation check red-then-revert · merged-manifest permission audit · `git diff --check` ·
doubt-review PASS/FAIL per claim with file:line. Record in PORT_PLAN §9b + memorable procedure.
**Local-only until owner says otherwise — no remote, no push, at any gate.**

## 8. 2026 field method (dated 2026-12-22, applied)

Sources: Bun Zig→Rust postmortem and Anthropic's six-step migration guide (2026-07-16),
GitHub Copilot runtime TS→Rust (2026-09-17), Appwrite PHP→Rust (2026-11-22),
GitGuardian engine→Rust (2026-06-01), Pragmatic Engineer / InfoQ / TT Lab write-ups.
Only the deltas not already covered above are listed; one rule, one place.

- **Stress-test this rulebook before trusting it.** Port 3 files twice (one agent following
  these rules, one acting like a senior Kotlin engineer), have a third agent diff both
  translations into new rules, then throw the translations away. The goal is better rules,
  not progress. Repeat whenever a section changes.
- **Confirm the judge fails before fan-out.** Run one deliberate mutation first and watch the
  suite go red; a judge that cannot fail is not a judge. (§1 already requires this per wave -
  this makes it step 0.)
- **Fix the loop, not the code.** After each error wave, classify the cause (rule gap, missing
  check, model ceiling) and amend this file or a test before touching instances. Same failure
  3× = regenerate the slice under the new rule.
- **Triage compiler errors by module, never per file.** Group the error list, fix crate/module
  by crate/module, re-run. Do not chase individual diagnostics across the tree.
- **Translate first, redesign second.** Keep the JS shape and quirks until the port is green;
  refactors happen afterwards against a stable baseline. Every deviation from this rule costs
  regressions.
- **Passing tests prove parity, not correctness.** Bun shipped 19 regressions despite a
  million-assertion suite. Keep a **post-merge regression ledger**: every regression found
  after a wave gets a failing test, then a rule/check, then a fix - never just a patch.
- **Replay real cases at every cross-language boundary.** Record inputs/outputs from the
  oracle (our `backup-fixture-rich.json` + `data/tools/crosscheck-export.js`) and diff the
  port against them; fuzzed inputs included where the parser is hand-written.
- **Keep the old path compiling until the new one is green** (in-place replacement). For seam
  changes: add the new method beside the old, gate it, then delete the old call site.
- **Final hardening pass:** security review of the whole surface (secrets, exported
  components, intent handling, SQL parameters) and coverage-guided fuzzing of every parser
  (SMS parse, CSV/XLSX statement, backup JSON) before declaring the port complete.
- Not applicable here: the runtime kill switch and shadow traffic from production migrations -
  this is a separate local app with no live traffic to shift.
