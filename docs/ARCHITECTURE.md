# Kharcha architecture — v1.0.2 programme snapshot (2026-12-09)

Contract guide for the two repos: this app (`kharcha`, Expo/React Native,
SDK 58 per `package.json`) and the sibling Rust core (`../kharcha-core`,
crate version 0.2.0). Numbers in this file were measured on 2026-12-09;
the measurement commands are quoted in `docs/LOOP.md`.

## Layers

```text
SMS inbox / Android notifications (SMS receiver, notification listener)
        |
        v
Kotlin engine  modules/kharcha-engine/android/.../expo/modules/kharchaengine/
  KharchaSmsReceiver.kt, KharchaNotificationListenerService.kt
  KharchaCapturePipeline.kt   ingest(): parse -> dedupe -> builtin rules
                              -> user rules (drain only*) -> insert
  KharchaDb.kt                SQLite "kharcha_core.db", schema v5, WAL
  InboxQueue.kt               bounded (200) unrecognized-SMS queue (DB v5)
  ScanRecords.kt              native scan counters (DB v4)
  RuleEngineNative.kt         lite mirror of the TS rule engine (drain)
        |
        v
Rust core .so  ../kharcha-core (libkharcha_core.so, UniFFI 0.33 bindings)
  parse_capture(body, sender, timestamp_ms) -> ParsedTransaction?
  parser.rs / non_transaction.rs / dlt.rs   money.rs   dedupe.rs
  categorize.rs / rules.rs / recurring.rs / filter.rs / split.rs
  engine.rs (single entry + content hash)   ffi.rs (owned types only)
        |
        v
TypeScript store + utils  src/store/useKharchaStore.ts, src/utils/*.ts
  68 modules in src/utils/ at measurement (66 with *.test.mjs companions),
  listed by family below. Pure oracles: no storage of their own except
  through the store's persisted settings JSON.
        |
        v
Expo Router UI  app/
  Tabs: Pulse (index) / Ledger / Insights / Split
  Stack: Plan, Accounts (+ account detail/add), Profile, Categories,
         Learned categories, Reviews, Calendar, Rules + Rule edit,
         Achievements, Net worth, Import statement, Unrecognized inbox,
         Settings SMS check-up, Settings tracking
```

\* Live-path rules gap (honest): user rules are threaded into the pipeline
only by the JS-initiated SMS drain. The live SMS receiver, notification
listener and `ingestText` call `ingest()` with the default empty rule set
(`KharchaCapturePipeline.kt`, comment on `ingest`). Covering them needs
native rule storage — deferred, see `docs/LOOP.md`.

### Who owns what

| Layer | Owns | Does not own |
|---|---|---|
| SMS / notifications | Raw text + sender + arrival time | Any interpretation |
| Kotlin engine | Capture pipeline order, DB v1–v5, inbox queue, scan records, deleted-row gate, builtin merchant rules | Parsing semantics (Rust), money maths beyond paise passthrough |
| Rust core | Parse, spam/DLT gates, amount extraction, merchant/category enrichment inputs, dedupe decision, content hash | Storage, clock, network, UI, user rules, bill/goal/budget logic |
| TS store/utils | Balances walk, bills, goals, budgets, insights, user rules engine + validation, statement import, backup/export, crypto envelope | Raw capture parsing (delegated to Rust), native capture |
| Expo Router UI | Screens, stealth rendering, sheets/dialogs | Business arithmetic (calls utils) |

## Data contracts

### `ParsedTransaction` (Rust `engine.rs`, crossed via UniFFI)

| Field | Type | Notes |
|---|---|---|
| `payment.amount_paise` | i64 | Exact paise. ₹450.00 = `45000`. |
| `payment.merchant` | string | Normalized merchant or fallback (see `needs_review`). |
| `payment.is_income` | bool | True = money in. |
| `payment.upi_ref` | string? | UPI ref when present. |
| `payment.balance_paise` | i64? | Stated balance extracted from the message, if any. Anchors the TS derived-balance walk. |
| `payment.account_mask` | string? | e.g. bullet/asterisk/dash masks, `XX1234`. |
| `payment.bank_name` | string? | Resolved from TRAI DLT sender ID or text. |
| `payment.needs_review` | bool | Weak signal only: contextual (uncurrencied) amount or fallback merchant. Surface it, never drop it. |
| `payment.payment_method` | string? | e.g. `TRANSFER` for own-transfer legs (round-2 typing: investment / card / transfer). |
| `payment.note` | string? | Optional narration. |
| `sender` | string | Trimmed + uppercased inside `parse_capture`. Store as returned. |
| `timestamp_ms` | i64 | Epoch millis, carrier/device clock. Comparisons only. |
| `content_hash` | u64 | FNV-1a64 over `amount_paise \| is_income \| merchant(lower) \| upi_ref(lower)`. Sender deliberately excluded so SMS and push for one payment hash equal. |

`None` from `parse_capture` means spam / casual / oversize (body cap
16 KB, `max_body_bytes()` = 16384) — absence, not an error. Batch drains
clamp at `max_batch_items()` = 10000; the tail comes back `None`, length
and order preserved.

### Dedupe

Triple-signal, order is load-bearing (ref → hash → window):

1. UPI ref gate (case-insensitive).
2. Content-hash gate (window-bound, so ref-less repeats far apart in time
   stay real payments).
3. 300 s window with ref backfill onto the first matching live row.

The Kotlin side additionally enforces a deleted-row gate (same ref or
same `content_hash` on a soft-deleted row must not resurrect on rescan)
and a partial unique index on `content_hash` (see DB v3 below). Manual
rows use placeholder hashes (`'0'`/`''`) and are exempt from the index.

### Native DB versions (`KharchaDb.kt`, helper version 5)

| Version | Change |
|---|---|
| v1 | `transactions` table (id, amount_paise, merchant, category, is_income, upi_ref, balance_paise, account_mask, bank_name, needs_review, payment_method, note, sender, timestamp_ms, content_hash, is_deleted) + timestamp and ref indexes. |
| v2 | Ref index rebuilt `COLLATE NOCASE` (case-insensitive ref lookups). |
| v3 | Unique partial index on `content_hash` where hash <> `'0'` and <> `''`. Upgrade deletes exact-hash duplicates keeping `MIN(id)` per hash, in one transaction. |
| v4 | Additive `scan_records` table: started/ended ms, status, examined/parsed/saved/duplicates/failed counts, window start/end. Counts are native-sourced, never fabricated in JS. |
| v5 | Additive `unrecognized_inbox` table (sender, body, received_ms, status default `pending`) + `idx_inbox_received`. Queue cap 200, enforced oldest-first in the enqueue transaction. Full bodies persist only here — never on booked transaction rows. |

### Backup format

- **Plain JSON payload** (`storeHelpers.buildBackupPayload`, `version: 1`):
  settings fields plus `transactions`. Newer fields (tracked bills, goals,
  challenges, budgets, accounts, rules, home layout, format prefs) ride
  along only when non-empty / non-default, and restore sanitizes every
  field. Tolerance contract: old backup → new app defaults the missing
  fields; new backup → old app ignores unknown keys. Do not bump the
  version blindly.
- **Transactions export is not a backup.** `exportData.ts` builds a
  read-only CSV/JSON snapshot (deleted rows excluded, RFC-4180 quoting,
  spreadsheet formula-injection guard on text cells). It cannot restore.
- **Encrypted envelope** (`backupCrypto.ts`, v1): JSON
  `{app: "kharcha-backup", version: 1, cipher: "aes-256-gcm",
  kdf: "pbkdf2-sha256", iterations, salt, iv, tag, data}` with salt/iv/tag/
  data base64-encoded. AES-256-GCM, PBKDF2-SHA256 at 210000 iterations,
  16-byte salt, 12-byte IV, 16-byte tag, 32-byte key; AAD is
  `kharcha-backup:v1`. Crafted iteration counts are refused above
  2000000 before any key derivation. Decrypt distinguishes
  `wrong-passphrase` from `corrupt`. The passphrase is never stored,
  persisted, or logged by the module.

### Invariants

1. **Paise integers everywhere.** i64 in Rust, safe-integer paise in TS.
   No float money maths; formatting happens at the edge only.
2. **Thin-history nulls, never fabricated zeros.** Usual/spike/large-tx/
   payday oracles return `null`/partial on insufficient history. Charts
   hide below 2 periods. A missing derived balance returns no figure.
3. **Stealth masking.** Stealth is display-only: every amount surface must
   mask or block under stealth; exports and backups intentionally carry
   real amounts (stealth never writes into data).
4. **Nothing auto-books from bills.** Tracked bills require manual
   confirm/mark-paid. Claim matching (exact first, then ½×–2× within
   ±5 days, at most one bill per charge) only *suggests*; income
   templates were deferred for the same phantom-income reason.
5. **Clean-room boundary.** Behaviour facts only: no copied code, regexes,
   assets, logos, or string tables from any reference implementation.
   Corpus rows are synthetic or field-harvested samples written fresh.
6. **Zero network in the core.** kharcha-core is pure functions: no
   storage, clock, network, telemetry, or AI. The caller owns persistence.
7. **Versioned .so + bindings travel as a pair.** Never mix a `.so` from
   one tag with Kotlin bindings from another.
8. **Wipe deletes queued bodies.** The unrecognized queue is cleared with
   everything else (including the VACUUM after delete).

## TypeScript utils by family (68 modules in `src/utils/`)

| Family | Modules |
|---|---|
| Money maths | `money`, `stats`, `forecast`, `savingsRate`, `amountExpr`, `split`, `rhythm` |
| Balances & accounts | `accountBalance`, `accountKey`, `accountMerge`, `balanceDiscrepancy`, `cardBill`, `netWorth`, `categoryRegistry` |
| Bills & payday | `billSchedule`, `billClaim`, `billDueDots`, `markPaidSummary`, `recurringCommitments`, `paydayProjection`, `paydayTimeline` |
| Goals, challenges, budgets | `goalProgress`, `challenges`, `budgetWindows`, `budgetRollover`, `budgetSuggest`, `categoryBudgets` |
| Insights & home | `insightFacts`, `conscience`, `achievements`, `breakdown`, `periodSeries`, `periodReview`, `pulseMetrics`, `homeDelta`, `consistency`, `wavyMeter` |
| Rules | `ruleEngine`, `ruleApplyPast` |
| Capture, dedupe, teach | `dedupe`, `txDedupe`, `smsTeach`, `merchantCategory`, `merchantDisplay`, `unsorted`, `reclassify`, `manualEntryMode`, `diagnostics`, `biometric` |
| Statements, import, export, backup | `statementTable`, `statementDedupe`, `statementPreview`, `statementXlsx`, `csvImport`, `csv`, `exportData`, `backupCrypto`, `backupPreview` |
| Display, lists, settings | `spendingCalendar`, `ledgerFilter`, `ledgerTotals`, `groupedList`, `settingsSearch`, `dateFormat`, `supportLinks`, `storeHelpers`, `colorLerp` |

Count check at measurement: `Get-ChildItem src\utils\*.ts` = 68,
`*.test.mjs` = 66. Test command is `npm test` (below) — see `docs/LOOP.md`
for the measured pass count.

## Build / run commands (verified strings, not invented)

| Task | Command | Source |
|---|---|---|
| JS tests | `npm test` → `node --test src/utils/*.test.mjs src/theme/*.test.mjs` | `package.json` scripts |
| Typecheck | `npx tsc --noEmit` (script: `npm run typecheck`) | `package.json`, `AGENTS.md` |
| Lint | `npx expo lint` (script: `npm run lint`) | `package.json`, `AGENTS.md` |
| Start dev server | `npx expo start` | `AGENTS.md` |
| Android dev build | `npx expo run:android` (script: `npm run android`) | `package.json` |
| Rust tests | `cargo test` | kharcha-core `README.md` |
| Rust clippy gate | `cargo clippy --all-targets -- -D warnings` | kharcha-core `README.md` |
| Android `.so` build | `cargo ndk -t arm64-v8a -t x86_64 -o <out> build --release` | kharcha-core `build-android.ps1` line 37 |
| Android `.so` + sync wrapper | `.\build-android.ps1 -SyncToKharchaRn <modules/kharcha-engine path>` | kharcha-core `build-android.ps1` |
| Regenerate Kotlin bindings | `cargo build` then `uniffi-bindgen generate --library target/debug/kharcha_core.dll --language kotlin --out-dir ./bindings/kotlin` | kharcha-core `docs/INTEGRATION.md` |

Local builds are arm64-v8a only for device (`AGENTS.md`); the release
script builds arm64-v8a + x86_64 (emulator) as a pair.
