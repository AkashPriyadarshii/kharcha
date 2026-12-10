# Kharcha architecture — v1.0.2 programme snapshot (2026-12-10)

Contract guide for `kharcha` (Expo / React Native, SDK 58) and sibling
`kharcha-core` (Rust crate `kharcha-core` **0.2.0**, UniFFI **0.33.0**).
The app `package.json` version measured at this snapshot is **1.0.1**;
“v1.0.2” names the programme, not a released app version.

Snapshot is factual and measured at `kharcha` `517aaf9`
(`feat/v10full-b1-foundation`, 111 ahead of `main`, local only) and
`kharcha-core` `9455a8b` (`main`, 8 ahead of `origin/main`, local only;
latest tag `v0.2.0` at `af2e27e`, verified local + remote). Measured in
this docs pass: kharcha JS tests 999 pass
(`npm test`), kharcha-core `cargo test` 253 pass. K1 regex migration, K2-1
money-truth, K2-1b money-truth bypass fixes (G8 could-not-debited forms, G9
prospective refunds, MED outstanding-spend), K2-trust `sender_trust_class`
FFI export, and the K4 CI remainder (unconditional cargo test/clippy/fmt/audit
CI, 16 KB ELF gate, hash-sync gate, NDK r28 pin) are committed in
kharcha-core; kharcha consumes the rebuilt `.so` + regenerated bindings on the
local branch.

**Vendored sibling, not a submodule:** kharcha-core is a separate sibling
repo whose built `.so` + UniFFI-generated Kotlin bindings are copied into
`modules/kharcha-engine` and hash-sync gated (see kharcha-core
`docs/INTEGRATION.md`); there is no `.gitmodules`, and submodule conversion
would need an owner decision + remote.

Pending work (not claimed landed): structured
`ParseOutcome`/K2-2 + DB v7 + card-bill extraction (native B, blocked on the
owner privacy decision re SMS evidence on booked transactions); cargo-fuzz
GitHub CI proof (scaffold compiles and runs locally under WSL Ubuntu —
cargo-fuzz regression PASS, nightly 1.102 / clang 21 / cargo-fuzz 0.13.2,
`CARGO_BUILD_JOBS=2`, corpus replay exit 0, cov 8692; `.wslconfig`
2 GB/2 CPU/1 GB swap written, applies on next restart — while the GitHub
`ubuntu-latest` nightly job remains unverified until an owner-approved
push); final device loop on user go.

**Landed since the previous snapshot (`a7175b4`/`9b00efd`):**

- K2-1b bypass fixes and the K4 CI/16 KB/hash-sync remainder in kharcha-core
  (`ad62643`), plus the cargo-fuzz scaffold (`d5895c1`: standalone `fuzz/`
  crate + Linux nightly CI; compiles and runs locally under WSL Ubuntu —
  cargo-fuzz regression PASS, nightly 1.102 / clang 21 / cargo-fuzz 0.13.2,
  `CARGO_BUILD_JOBS=2`, corpus replay exit 0, cov 8692; `.wslconfig`
  2 GB/2 CPU/1 GB swap written, applies on next restart — while the GitHub
  `ubuntu-latest` nightly job remains unverified until an owner-approved
  push).
- NB category suggester: `categoryModel` + `categorySuggestion` wired into
  Add/Edit/Unsorted/Teach, precedence rules > exact > hardcoded > NB.
- Merchant-alias store slice: sanitize-on-load persistence, learn on merchant
  edit, wipe clears.
- Unified inbox v0: `app/review-inbox.tsx` + `reviewInbox` util merging
  balance/`needsReview`/unrecognized items, read-only deep-links, entry in
  Profile settings.
- Alias UI overlay: `resolveMerchantAlias` display-only in
  TransactionRow/UnsortedWalk/CategoryDetailSheet/AddToGoalSheet, a11y label
  preserves the original merchant.
- XLSX sheet/column picker UI; review outcome counters util (snapshot proxy
  limits documented); date-format threading complete at all sites incl. Teach.
- Wave 3 (commits together with this docs pass): K2-1c core fixes for the
  challenger-2 bypass variants (EMI-bounce curly/broadened negated-debit
  forms, prospective-refund shall/expected-shortly, failed-debit charge
  booking, bill-header spend markers; +18 tests, cargo suite then 231
  (historical at wave 3; superseded by k2-1d below)), plus
  JS low fixes (NB preselect specificity `m:`/≥2-token rule, +2 tests;
  `reviewInbox` balance-tx namespace, +1 test; JS suite now 999).
- K2-1d bypass fixes (landed in working tree): bill-amount prefix HIGH
  wrong-amount fix, MED-1 penalty/fee gate, residual bill-header spend,
  pre-anchor fallback + documented synthetic-only residuals; challenger R3
  PASS 38 probes; +22 tests (`tests/k2_1d_bypasses.rs`), cargo suite now 253
  (JS suite unchanged at 999).

## Layers

```text
SMS inbox + Android notifications
        |
        v
Kotlin engine — modules/kharcha-engine/android/.../expo/modules/kharchaengine/
  KharchaSmsReceiver.kt          Android SMS parts, 5 s replay filter
  KharchaNotificationListenerService.kt
                                 23 UPI packages, title/text/bigText/ticker
  KharchaCapturePipeline.kt      ingest(): OTP/drop -> parse_capture ->
                                 dedupe -> inbox -> builtins -> rules -> insert;
                                 DLT trust gate uses core sender_trust_class FFI
  KharchaDb.kt                   SQLite kharcha_core.db, WAL, committed v6
                                 (v6 inbox dedupe/indexes)
  InboxQueue.kt                  bounded durable unrecognized queue
  ScanRecords.kt                 native scan records
  KharchaEngineModule.kt         Expo Modules API
        |
        v
Rust core shared library — sibling kharcha-core
  FFI: parse_capture(body, sender, timestamp_ms) -> Option<ParsedTransaction>
       UniFFI generated Kotlin bindings; cdylib libkharcha_core.so
  parser.rs                      UPI/bank text -> ParsedPayment
  dlt.rs                         TRAI DLT sender gate + bank recognition + trust class
  money.rs                       exact i64 paise parsing
  engine.rs                      single entry, FNV-1a64 content hash, caps
  non_transaction.rs             spam, OTP, promo, bill/EMI/voucher, PDN
  categorize.rs                  merchant normalization + learned-beats-builtin
  rules.rs                       priority smart rules
  dedupe.rs                      ref -> hash -> 300 s window + ref backfill
  recurring.rs / filter.rs / split.rs
  ffi.rs                         owned types only; 18 exports (measured)
        |
        v
TypeScript store + pure utils
  src/store/useKharchaStore.ts   Zustand; settings JSON + hydration;
                                 capture drain, transactions, rules, backup
  src/utils/*.ts                 balances, bills, goals, budgets, insights,
                                 accounts, rules, import/export, formatting,
                                 shareCard (stealth masking), categoryModel +
                                 categorySuggestion (NB), review outcome
                                 counters; merchant-alias store slice in store
  modules/kharcha-engine/index.ts Expo bridge; safe web fallbacks
        |
        v
Expo Router UI — app/
  Tabs: Pulse (index), Ledger, Insights, Split
  Stack: Plan, Accounts (+add/detail), Profile, Categories, Rules,
         Rule edit, Reviews, Calendar, Learned categories, Achievements,
         Net worth, Import statement, Unrecognized, SMS check-up,
         Tracking, Share card
```

### Kotlin capture contract

`KharchaCapturePipeline.ingest(context, body, sender, timestampMs,
isRealtime, rulesJson)` returns `IngestOutcome(transaction, matchedRuleId,
blocked)`.

Committed order inside `CaptureDecision.Insert`:

1. Reject blank bodies; reject bodies containing OTP/verification keywords.
2. `parseCapture` (UniFFI `parse_capture`); on parser miss queue an
   unrecognized body unless an earlier guard rejected it; on parse error
   queue `parse_error:*`; neither path books a transaction.
3. Query `queryRowsForDedupe` (±5 min, ref match, content-hash match,
   recency ordered; includes soft-deleted rows); reject deleted-row re-capture
   with same ref or content hash.
4. `checkCapture` returns `Insert` or `Skip(backfillRef)`. On `Skip`,
   optionally backfill `upi_ref`; never insert.
5. On insert, run `BUILTIN_RULES` (Swiggy Instamart, Zepto, Blinkit, Swiggy,
   Zomato, Netflix, Spotify, Uber, Ola, Amazon) for merchant/category;
   default `Other`, income `Income`, own-transfer `Transfer`.
   `paymentMethod=TRANSFER` forces category `Transfer`; transfer structure
   wins over category rules. Rename/block rules (where threaded) run after
   builtins; block skips insert and unrecognized queue. `Transfer` remains
   structural where a user tries to override category.
6. Insert `StoredTransaction`; DB unique content-hash conflict returns
   no insert. Raw body is not stored on booked transactions.

**Unrecognized filters (committed v6):** blank bodies drop; OTP-like bodies
drop; WhatsApp sender drops; dot-sender notifications without an amount hint
drop; SMS has no sender allowlist. Queue cap is **200**, oldest-first
eviction inside the enqueue transaction. List/search returns newest first;
limits clamp 1–200. Status `pending`, `taught`, `dismissed`. Full bodies
persist **only** in `unrecognized_inbox`, not on booked transactions; wipe
clears them. A separate in-memory diagnostic buffer holds at most 50 entries
and is also filtered. Retention is local, bounded, and full evidence for
queued misses; it is not encryption. v6 adds inbox dedupe/indexes (additive).

**Scan records (DB v4):** one `scan_records` row per scan; status `running`,
then `done` or `failed`; fields `started_ms`, `ended_ms`, `examined`,
`parsed`, `saved`, `duplicates`, `failed`, `window_start_ms`,
`window_end_ms`. A recent `running` scan (<10 min) blocks a competing scan.
Counts are native-sourced, never fabricated in JS. In the committed
`drainSmsInbox`, `examined`, `saved`, `failed`, `blocked`, and matched rule
IDs are tracked; `parsed`/`duplicates` are recorded `0`, not inferred.
History returns at most 50 rows. `drainSmsInbox(sinceMs, rulesJson)` reads
`Telephony.Sms.Inbox`, scans `DATE >= sinceMs` newest first, requires
`READ_SMS`, passes validated enabled rules supplied by JS, and returns
`saved`, `blocked`, `matchedRuleIds`.

## Data contracts

### `ParsedTransaction` (kharcha-core `engine.rs`, FFI record)

| Field | Type | Contract |
|---|---|---|
| `payment` | `ParsedPayment` | Nested payment fields below. |
| `sender` | `String` | Trimmed + uppercased. Store as returned. |
| `timestamp_ms` | `i64` | Epoch millis; comparisons only; no TZ logic in core. |
| `content_hash` | `u64` | FNV-1a64; stable across restarts; used as dedupe key. |

### `ParsedPayment` (kharcha-core `parser.rs`, nested FFI record)

| Field | Type | Contract |
|---|---|---|
| `amount_paise` | `i64` | Exact integer paise. ₹450.00 = `45000`. No float money. |
| `merchant` | `String` | Normalized/fallback merchant, or `Unknown`; inspect `needs_review`. |
| `is_income` | `bool` | `true` = money in. Own-transfer legs are expense-side; not income. |
| `upi_ref` | `Option<String>` | UPI/UTR/RRN/transaction ref when present; matching is case-insensitive. |
| `balance_paise` | `Option<i64>` | Stated balance/available figure in paise when extracted; not transaction amount; can anchor derived balance. Balance-only/limit-only messages are not booked. |
| `account_mask` | `Option<String>` | Account/card mask when present; shape preserved from message classes supported by parser. |
| `bank_name` | `Option<String>` | Bank resolved from text or TRAI DLT sender ID when possible. |
| `needs_review` | `bool` | Weak signal; surface, don't drop. See corrected round-2 truth below. |
| `payment_method` | `Option<String>` | Channel/type tag when known: `UPI`, `UPI_LITE`, `UPI_CIRCLE`, `TRANSFER`, `INVESTMENT`, `CREDIT_CARD`, `DEBIT_CARD`, `CARD`, `RUPAY_CC`, `CREDIT_LINE`, `INTERNATIONAL_UPI`; possibly others; absence ≠ error. |
| `note` | `Option<String>` | Optional narration / provenance note; never raw-body retention on booked rows. |

**Round-2 corrected `needs_review` (committed, K1/K2-1 era):**
`used_contextual_amount || used_fallback_merchant || (merchant ==
"Unknown" && account_mask.is_none() && balance_paise.is_none())`. Contextual
amount means amount without a currency symbol; fallback merchant means
fallback extraction. Merchant, account mask, or stated balance can corroborate
a bare amount; otherwise `needs_review` remains `true`.

**Sender trust (core `dlt`, FFI exported as `sender_trust_class`):** `bank` =
exact registered known bank/UPI sender core; `commercial` = other alphabetic /
commercial or app senders; `untrusted` = empty, promo `-P`, numeric-only,
personal-number senders. `commercial` and `untrusted` are classification, not
auto-book permission. kharcha uses the FFI trust class in the DLT booking gate;
`is_known_bank_sender` requires exact sender-core match, not substring
containment. K2-1b bypass closure has since landed (G8 could-not-debited
forms, G9 prospective refunds, MED outstanding-spend); structured
`ParseOutcome`/K2-2 remains pending (see snapshot header).

**Round-2 payment typing:** investment wording (SIP, ELSS, IPO, demat, folio,
broker, mutual fund, digital/sovereign gold, clearing corporation, etc.) is
`INVESTMENT`, unless loan-repayment wording or incoming credit excludes it;
card spend is separated (`CREDIT_CARD`, `DEBIT_CARD`, `CARD`, `RUPAY_CC`,
`CREDIT_LINE`, etc.); own-transfer legs require two distinct account masks
plus self/own-transfer wording (or verified from-your/to-your savings/current
shape), are pinned expense-side, typed `TRANSFER`, and must never inflate
income. Credit-card *bill payment* is not a card spend; failed charges,
scheduled charges, bill reminders, EMI offers, ASBA, vouchers, delivery
reports, balance-only messages, and limit figures are never-booked. Limit
figures cannot be reinstated as transaction amounts.

**None semantics:** `parse_capture=None` means spam, casual, unrecognized,
oversize, or not-a-payment; absence, not runtime error. Body cap
`max_body_bytes()=16384`. Batch `max_batch_items()=10000`; `parse_captures`
keeps input length + order and returns `None` for the tail; clamps before
processing. Everything is pure: no storage, clock, network, telemetry, AI,
or TZ; compiled regexes are shared; calls are thread-safe; same input → same
output. Senders are normalized inside `parse_capture`; money is i64 paise;
timestamps are epoch millis.

### Dedupe and persistence

**content_hash** = FNV-1a64 over
`amount_paise | is_income | lowercase(merchant) | lowercase(upi_ref or "")`.
Sender is deliberately excluded so SMS and app push for one payment match.
Carrier footers do not affect it. `content_hash` is exposed as **u64 in
Rust**, generated FFI numeric type in Kotlin, and **decimal string in
kharcha SQLite** to avoid JS float64 truncation. SQLite `content_hash TEXT`
has a partial unique index on `content_hash <> '0' AND content_hash <> ''`.
Manual rows use `'0'`; replace/import placeholders `'0'` or `''` are exempt;
many manual rows may share placeholders. `contentHash` also has `'0'` for
manual transactions. `queryRowsForDedupe` reads stored decimal hash back to
unsigned integer when present. `checkCapture` legacy `content_hash=None`
rows still participate in ref + window matching.

**Triple-signal order, load-bearing:**

1. **Ref gate:** non-empty `upi_ref`, case-insensitive; valid distinct refs
   mean two genuine back-to-back payments, not a duplicate.
2. **Hash gate:** equal `content_hash`, window-bound (`WINDOW_MS=300000`;
   300 s); so ref-less repeats far apart in time remain real payments.
3. **Window:** same amount + direction within ±5 min, existing rows
   recency-ordered; first window match decides; if candidate carries a ref
   the stored row lacks, return `Skip(backfill_ref=true)`. `DRIFT_SECS=300`.
   Kotlin separately queries ±5 min and enforces deleted-row + unique-index
   safeguards.

### Native DB versions (`KharchaDb.kt`)

Committed helper version: **6** (measured). Historical schema changes are
additive; no remote release is implied.

| Version | Change |
|---|---|
| v1 | `transactions(id, amount_paise, merchant, category, is_income, upi_ref, balance_paise, account_mask, bank_name, needs_review, payment_method, note, sender, timestamp_ms, content_hash, is_deleted)`; timestamp + ref indexes; `kharcha_core.db`. |
| v2 | Rebuild ref index `COLLATE NOCASE`. |
| v3 | Unique partial `content_hash` index; in one transaction remove exact-hash duplicates except `MIN(id)` per hash; placeholders exempt. |
| v4 | Additive `scan_records`; native-sourced scan counts + scan window. |
| v5 | Additive `unrecognized_inbox(sender, body, received_ms, status='pending')`; `idx_inbox_received`; cap 200; body retained only here. |
| v6 | Additive inbox dedupe/indexes for unrecognized queue (queue-level dedupe guard; additive migration). |

Other Kotlin enrichment (not removing core fields): `StoredTransaction`
adds row id + assigned values; `KharchaTransaction` exposes the same
transaction + `isDeleted`; `contentHash='0'` placeholders; `sender='MANUAL'`
or `'IMPORT'`; manual payment method `'CASH'`; soft-delete/restore; note;
`userEdited` is TS-only. Category registry / accounts / rules / bills /
goals / budgets / backup state live in TS unless separately migrated.

### Backup format

**Plain backup (`storeHelpers.buildBackupPayload`, `version=1`):**
JSON object with `version`, `exportedAt`, `monthlyLimitPaise`,
`categoryLimitsPaise`, `themeMode`, `stealth`, `hapticsEnabled`, `transactions`;
optional `merchantCategories`, `customCategories`, `hiddenCategoryIds`,
`profileName`, `lockTimeoutMs`, `homeBannerDismissedForPeriod`, `trackedBills`,
`goals`, `challenges`, `budgets`, `accounts`, `consciencePrefs`,
`insightDismissals`, `rules`, `homeSectionOrder`, `homeHiddenSections`,
`numberFormat`, `dateFormat`. Optional fields are emitted only when non-empty
/ non-default; defaults don't stomp other fields on restore. Settings are
sanitized; every transaction must satisfy `isValidTransaction`; invalid rows
are skipped; at least one valid transaction is required. Unknown fields are
ignored; missing new fields default. Old→new and new→old restore are
forward-tolerant. `restoreFromJson` rejects missing `transactions`, no valid
transaction entries, invalid JSON; `__proto__`, `constructor`, `prototype`
keys are dropped. Backup contains **real amounts even in stealth**; stealth
is display-only. `markBackupExported` is device-local, not restored.
Transactions export (CSV/JSON snapshot) is read-only, excludes soft-deleted,
and cannot restore.

**Encrypted envelope (`backupCrypto.ts`, envelope `version=1`):** JSON
`{app:"kharcha-backup", version:1, cipher:"aes-256-gcm",
kdf:"pbkdf2-sha256", iterations, salt, iv, tag, data}`; base64 salt/iv/tag/
data. Inner plaintext is a plain backup JSON string. **AES-256-GCM**;
**PBKDF2-SHA256**; **210000** iterations; salt **16 B**; IV **12 B**;
tag **16 B**; key **32 B**; AAD `kharcha-backup:v1`; AAD binds purpose.
Crafted `iterations` must be integer ≥1 and ≤**2000000** or restore reports
`corrupt` before key derivation. Passphrase must be non-empty for encrypt;
empty passphrase on decrypt → `wrong-passphrase`. Failed GCM tag check →
`wrong-passphrase` (wrong key vs tampering cannot be separated; UI should
say “Wrong passphrase or damaged file”); shape/base64/size/UTF-8 problems →
`corrupt`. Passphrase is never stored, persisted, logged, or returned.
`react-native-quick-crypto` is the native implementation (approved); Node
tests inject `node:crypto`. Encrypted restore wrong-passphrase is not
“unreadable file”; it is authentication failure.

## Invariants

1. **Paise integers everywhere.** Rust `i64`; TS safe-integer paise; no
   float money storage/math; format only at render/export edge. Money
   extraction rounds to paise at the parser edge; signed adjustments may
   exist in app logic, but parser amounts are non-negative transaction
   amounts. Balances/spend derived read-time, not float snapshots.
2. **Thin-history nulls, never fabricated zeros.** Usual/spike/large-tx/
   payday/insights oracles return `null`/partial on insufficient history;
   “unknown” never renders as `0`. Charts hide with <2 periods. Missing
   derived balance → no figure. Insufficient baselines keep insights silent;
   no invented settlements/variance. Local-only honesty over guessing.
3. **Stealth masking.** Stealth hides amounts on every rendered amount
   surface (including sheets, details, home, insights, diagnostics where
   applicable); it never mutates stored data. Stealth-off reveals real
   amounts. Backup/export carry real amounts; stealth does not encrypt.
   Any future share/PDF/widget must block or mask under stealth.
4. **Nothing auto-books from bills.** Tracked bills require explicit user
   confirm / mark-paid (or confirmed-charge claim matching in the planned
   second slice); nothing silently creates expenses/income from reminders,
   schedules, claims, or templates. Bill claim matching only *suggests*;
   exact-first then ½×–2× within ±5 days; at most one bill per charge;
   claimed amounts already inside a closed bill are not double-counted.
   Same double-count discipline covers card charges + card payments and
   transfer legs. `paymentMethod=TRANSFER` / category `Transfer` excluded
   from ordinary spend/income. Income templates deferred.
5. **Clean-room boundary.** Behaviour facts only. No copied code, regexes,
   assets, logos, string tables, test corpus, parser fleet, or expressive
   implementation from any reference implementation. Kharcha proprietary;
   kharcha-core MIT but independently written. Corpus rows are synthetic or
   field-harvested samples written fresh; pinned behavior without a new
   corpus row is a regression. No per-bank PDF/parser fleet. Icons use
   Phosphor glyphs + initials; no third-party brand logos, brand assets,
   or name→logo/brand-colour maps.
6. **Zero network in core; local-only app boundary.** kharcha-core has no
   storage, clock, network, telemetry, AI; caller owns persistence. App
   local-first operation does not mean “no permissions”; actual Android
   permissions are separate. Programme delivery is local commits only;
   no push/PR/tag; no network features added. Core release/version notes
   must not claim remote delivery.
7. **Versioned `.so` + generated Kotlin bindings travel as a pair.** Never
   mix `.so` from one tag/tree with Kotlin `kharcha_core.kt` from another.
   Regenerate `bindings/`; never hand-edit. Rebuild consumer `.so` and
   regenerate consumer-copied `kharcha_core.kt` when FFI changes; K1 regex
   migration itself does not change FFI shapes. Android local builds target
   arm64-v8a; release wrapper also builds x86_64 emulator. No FFI shape
   change happens in K1; no domain version handshake exists.
8. **Wipe deletes queued bodies.** `wipeAllTransactions` clears booked
   (after `DELETE`) + `unrecognized_inbox`, checkpoints WAL truncate,
   `VACUUM`, clears in-memory unrecognized; does not touch booked raw body
   because none exists. Wipe removes everything locally, including queued
   bodies.
9. **DB compatibility.** Additive versioned migrations; no destructive
   migration beyond exact-hash duplicate cleanup in v3; backup restore
   tolerates older/newer fields; `content_hash` uniqueness excludes
   manual placeholders. v6 is committed additive (inbox dedupe/indexes);
   fresh create/upgrade should be device-verified on user go.
10. **Capture trust.** Silent parser misses are not acceptable: unrecognized
    captures go to bounded review inbox where filters allow; inbox status
    changes don't rewrite booked transactions; diagnostic counts are not
    invented. Nothing auto-books except explicit per-sender opt-in deferred.
    OTP-like bodies are skipped before queue. User corrections teach only
    where explicitly wired; no silent learned-map rewrites.

## K1 regex migration contract (kharcha-core, committed)

- `fancy-regex = "0.21.0"` → `regex = "1"` in `Cargo.toml`; no
  `fancy-regex` in `Cargo.toml`, `Cargo.lock`, `src`, `tests`. Lock resolves
  `regex` **1.13.2**. K1 is complete and committed in kharcha-core. Historical
  CHANGELOG entries remain unchanged; Unreleased entry records migration.
- `regex::Regex` replaces `fancy_regex::Regex`. `is_match`, `captures`,
  `find_all`, `replace_all`, `CaptureDecision` handling need no runtime
  `Err` unwrapping for matching: standard `regex` matching is infallible
  for compiled static patterns. Patterns must compile at first `LazyLock`
  use; unsupported lookaround would panic, but current tree has none.
- Pattern rewrites preserve corpus behavior: trailing `(?=...)` →
  consuming `(?:...)` + lazy capture / only-capture reading; leading
  `(?!...)` → `filtered_group` + `starts_with_excluded_word` +
  `starts_with_excluded_digit_run`; rejected starts retry one character
  forward; digit-run rules retain boundary checks, 1–7 digit rejection,
  11+ rejection, `(?!@)` equivalent `allow_at_after_long_run`; short-circuit
  protections retained. `non_transaction.rs` has no lookarounds and uses
  infallible `is_match`.
- Measured raw markers in `src/parser.rs` at committed HEAD `8301ffd`:
  **13** `(?=`, **7** `(?!`, **0** `(?<=`, **0** `(?<!`; current K1
  working tree: **0** for all four. Before K1 committed `non_transaction`
  has none; current has none.
- **Linear-time guarantee:** the `regex` crate provides linear-time
  matching for supported regexes (no backtracking / lookaround), removing
  catastrophic backtracking exposure from these patterns. Bounded 16 KB
  inputs remain. Honesty: this proves engine class + compiles + regression
  tests here; it does **not** prove practical speed for every pattern on
  every input, nor benchmarks. `tests/timing_probes.rs` adversarial long-input
  probes + post-filter pins exist; no claim every possible ReDoS shape was
  exhausted. Measured totals are in `docs/LOOP.md`.

## Build / run commands (verified commands, sources, measured status)

| Task | Command | Source / verification at snapshot |
|---|---|---|
| kharcha JS tests | `npm test` | package script; expands to `node --test src/utils/*.test.mjs src/theme/*.test.mjs`. Measured at `2c75d73`: `996/996` pass (historical at that commit); current wave-3 suite `999/999` pass (`node --test`, re-measured live in this docs pass: +2 NB preselect specificity, +1 `reviewInbox` balance-tx namespace); tsc/lint/Gradle green at that commit. |
| kharcha exact test command | `node --test src/utils/*.test.mjs src/theme/*.test.mjs` | `package.json` `scripts.test`. `npm test` is preferred exact project command. |
| kharcha typecheck | `npx tsc --noEmit` | `package.json` `typecheck`, `AGENTS.md`; measured **exit 0** at snapshot. |
| kharcha lint | `npx expo lint` | `package.json` `lint`, `AGENTS.md`; measured **exit 0** at snapshot. |
| kharcha start | `npx expo start` | `AGENTS.md`. |
| kharcha Android dev | `npx expo run:android` | package `android`; local `arm64-v8a`; needs generated Android project + native module build. |
| kharcha-core tests | `cargo test` | kharcha-core README + `build-android.ps1`; measured at `6f0ec08`: **213 passed, 0 failed** (historical at that commit; 36+0+11+50+9+16+44+6+29+12+0); current suite **253 passed, 0 failed** (36+0+11+18+22+50+9+16+44+6+29+12+0; +22 `k2_1d_bypasses`, +18 `k2_1c_bypasses`), re-measured live in this docs pass. CI runs cargo test/clippy/fmt/audit unconditionally, plus 16 KB ELF and hash-sync gates (NDK r28 pinned). |
| kharcha-core test suites | `cargo test --test parity`, `cargo test --test notifications`, `cargo test --test never_book`, `cargo test --test reverse_round2`, `cargo test --test timing_probes` | test files; `timing_probes` K1. |
| kharcha-core formatting/lint | `cargo fmt`, `cargo clippy --all-targets -- -D warnings`, `cargo build` | kharcha-core README + `docs/AGENT-INTEGRATION.md`. |
| kharcha-core CLI smoke | `cargo run --bin demo -- "INR 340.00 debited from A/C **1234 to ZOMATO UPI:623829102812. Bal: INR 12,400.00"` | README. |
| Android `.so` build | `cargo ndk -t arm64-v8a -t x86_64 -o <out> build --release` | `kharcha-core/build-android.ps1` line `cargo ndk -t arm64-v8a -t x86_64 -o $OutDir build --release`. **Executed** with temporary output; exit 0; arm64-v8a + x86_64 `libkharcha_core.so` produced. `cargo-ndk` measured **4.1.2**; targets `aarch64-linux-android`, `x86_64-linux-android`; NDK `28.2.13676358`. |
| Android `.so` arm64 device only | `cargo ndk -t arm64-v8a -o <out> build --release` | kharcha `AGENTS.md` arm64 rule; choose arm64-only output for device; release wrapper builds x86_64 too. |
| Android `.so` wrapper | `.\build-android.ps1` in kharcha-core; `.\build-android.ps1 -SyncToKharchaRn ..\kharcha\modules\kharcha-engine` | verified script `build-android.ps1`. Requires `cargo-ndk`, `NDK_HOME` / `ANDROID_NDK_HOME`, `aarch64-linux-android`, `x86_64-linux-android`. Runs `cargo test` unless `-SkipTests`; builds; prints byte length + SHA256; sync copies `.so` pair + generated `kharcha_core.kt`. Default `OutDir=.\target\jniLibs`. `-SyncToKharchaRn` parameter name is historical; destination should be the `kharcha` module path. |
| Kotlin compile arm64 | from `android/`: `.\gradlew.bat :kharcha-engine:compileDebugKotlin -PreactNativeArchitectures=arm64-v8a` | kharcha `AGENTS.md`; executed; `BUILD SUCCESSFUL`; concurrent K2 tree. |
| Regenerate kharcha-core Kotlin | `cargo build`, then `uniffi-bindgen generate --library target/debug/kharcha_core.dll --language kotlin --out-dir ./bindings/kotlin` | `docs/INTEGRATION.md`. `.dll` on Windows; `.so` Linux; `.dylib` macOS; pin bindgen **0.33.0**. Copy generated `bindings/kotlin/uniffi/kharcha_core/kharcha_core.kt` to `modules/kharcha-engine/android/src/main/java/uniffi/kharcha_core/kharcha_core.kt`, plus `.so` per ABI, in kharcha. |
| Consumer native libs | `modules/kharcha-engine/android/src/main/jniLibs/{arm64-v8a,x86_64}/libkharcha_core.so` | verified working-tree artifacts; shipped arm64 file measured but **not rebuilt by K1 doc pass**. |

No `package.json`, lockfile, Kotlin, Rust, native `.so`, build output, or
scratch file was intentionally changed by this document. No git command
commits, pushes, tags, stages, or reverts concurrent work.
