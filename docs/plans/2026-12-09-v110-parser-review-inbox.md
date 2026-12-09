# v1.1.0 — Parser Confidence, Balance Reconciliation, Review Inbox, Personal Category Model

**Status:** DEEP-SCOUT RESEARCH + INTERVIEW (2 rounds) COMPLETE · outcome updated below · not implemented (awaiting "go" after v1.0.1 ships)
**Date:** 2026-12-09
**Target:** `v1.1.0` (after v1.0.1 ships)
**Pre-Build Loop:** Research (web, deep-scout) → Interview (4 decisions locked) → Taste (existing app patterns + HITL references) → Outcome (this doc)

---

## 1. Research findings (what the companies actually do)

Indian SMS trackers (Axio/Walnut, ET Money, Moneyview) and global classifiers (Cleo, Bud) converge on a **layered hybrid**, never one model:

1. **Gate first** — sender trust (DLT headers) + reject non-transactions (OTP, "will be debited", mandate setup, bill-due, balance-only) before parsing.
2. **Deterministic extraction** — per-bank regex templates for amount/direction/ref/balance. Measured on real Indian SMS: regex-only gets **93.5% fully right** (41,706-SMS study); rule-first study: detection F1 **0.981**, direction+amount 100% when detected, merchant exact 98.3%.
3. **Categorization is the learned part** — merchant→category is subjective. Production: exact dictionary → classifier (tree/SLM/NB) → **per-field confidence**. Real-world accuracy ~92% (Ailleron), 95–97% lab (Bud); unseen-user macro-F1 drops 0.80→0.65 — long tail, not average case, is the failure mode.
4. **Human review queue** — items below a calibrated confidence threshold route to a human with approve/fix/reject verbs and the source evidence on screen. Every correction is stored as a labeled example; the queue shrinks as the system learns (active-learning loop).
5. **Edge cases from real corpus work** — both debit+credit words in one SMS (first-wins + per-bank force rules), same debit sent twice (no-ref = dedupe within 2 min; both refs = always distinct), failed ≠ reversed, "Credit Card" ≠ credit direction, balance amount ≠ transaction amount, masked account digits ≠ amounts.

Sources: ETMoney/Axio engineering interviews (Mint, ETCIO), Cleo "Swiss cheese" classifier blog, Bud accuracy testing, IEEE ICDT 2025 on-device SMS study, IJIRT rule-first study, Abdus 41k-SMS regex→SLM study, HITL queue research (threshold calibration, correction-as-label).

## 2. Kharcha today (gaps vs the pattern)

| Capability | Today | Gap |
|---|---|---|
| Extraction | Rust regex rules in `kharcha-core`, prebuilt `.so` only in this repo | Rules unfixable here; no edge-case corpus tests in this repo |
| Confidence | Binary `needsReview` flag | No score, no per-field signals (ref? balance? template?) |
| Balance | `balancePaise` parsed + stored | Never reconciled against running balance — strongest free correctness signal unused |
| Categorization | Rust keyword rules + smart rules | No learning from user corrections |
| Review | Ledger `needsReview` filter + separate Unrecognized SMS modal | Two surfaces, no evidence-first inbox, corrections don't teach |
| Dedupe | Rust `checkCapture` + JS `txDedupe` (strong) | Keep as-is |

## 3. Decisions locked (interview 2026-12-09)

| # | Decision | Choice |
|---|---|---|
| 1 | Rust core | **Vendor in as git submodule** at `rust/kharcha-core`, pinned commit. Prerequisite: commit pending kharcha-core changes (`src/ffi.rs`, `src/non_transaction.rs`, `docs/INTEGRATION.md`) on its own repo first |
| 2 | Category learning | **Personal Naive Bayes** — tiny deterministic classifier trained on-device from the user's own corrections. No dataset, no server, explainable scores |
| 3 | Review UX | **Unified Review inbox** — low-confidence + unrecognized + balance-mismatch in one queue, approve/fix/reject with SMS evidence, corrections captured as labels |
| 4 | Balance mismatch | **Flag only, still counts** — transaction stays in totals, flagged in inbox with expected-vs-parsed balance |
| 5 | Licence posture | **Deferred to development phase** — stay proprietary for now; decide during v1.1.0 development. Until then implementation reuses MIT-licensed code (Omoi parser) and treats AGPL PennyWise as clean-room coverage reference only (no AGPL code copied into the proprietary tree unless relicensing is decided) |
| 6 | Auto-approve bar | **0.85, amount-weighted** — large debits held to a higher bar; adjusted from measured correction rate (<5% loosen, >30% tighten) after first inbox week |
| 7 | SLM parser | **Deferred** — revisit only if measured unparsed rate stays >10% after P0 corpus work (needs labeled corpus + training + 352MB distribution answer) |
| 8 | Statement import | **CSV refinement in v1.1.1; PDF text-layer only after inbox+reconciliation prove out** — PDF layout variance must not delay the correctness release |
| 9 | Bill-due reminders | **In-app + one opt-in local notification permission** (no network; POST_NOTIFICATIONS runtime request at opt-in) |

## 4. Scope

### P0 — correctness core
1. **Vendor `kharcha-core`** as submodule `rust/kharcha-core` (pin after its pending commits). CI: `cargo test` job (checkout `submodules: true` in CI workflow).
2. **Parser edge-case corpus** — port the 9 known traps as Rust tests: both-directions first-wins + forceDebit/forceCredit, duplicate-debit-twice dedupe tiers, failed-vs-reversed, non-transaction gates (OTP/will-be-debited/mandate/bill-due/balance-only), credit-card masking, balance-vs-amount tagging, masked-account digits. Each rule ≥5 sample tests (industry ADR practice).
3. **Confidence score** — Rust parse returns a calibrated score from observable signals only (template match quality, ref present, balance present, merchant extract clean, direction unambiguous). Binary `needsReview` becomes thresholded at a conservative starting bar (flag < 0.8; calibrate later from inbox outcomes). No self-reported ML certainty.
4. **Balance reconciliation (JS)** — per-account running balance from parsed `balancePaise`; mismatch (expected ≠ parsed, tolerance ₹0) flags the transaction for the inbox. Pure util + tests.
5. **Unified Review inbox** — one surface replacing ledger-filter + Unrecognized modal: queued items sorted by uncertainty, source SMS excerpt as evidence, verbs **Approve / Fix fields / Not a transaction**, correction saved as label. Reuses existing modal/card geometry (taste lock below).

### P1 — learning loop
6. **Teach-from-correction** — editing merchant/category on a reviewed item offers a one-tap saved rule ("Always treat SWIGGY* as Food") persisted locally (existing smart-rules engine in Rust).
7. **Personal category suggester** — `src/utils/categoryModel.ts`: **Complement Naive Bayes** over merchant tokens + amount feature (259k-transaction study: Complement NB macro-F1 0.743, +amount → 0.907 accuracy — beats Multinomial), trained incrementally from user-confirmed/corrected transactions (persisted counts in settings storage). Suggests category + score at capture; below the 0.85 amount-weighted bar routes to inbox. Pure util + tests, deterministic, no deps. Calibration path: Platt scaling once enough labeled outcomes exist.

### Deep-scout additions (round 2, 2026-12-09)

8. **DLT sender gate with booking authority (P0)** — sender-ID trust classes (bank/commercial/untrusted/absent, per Omoi MIT design) decide whether a parse may book at all; body regex alone cannot distinguish phishing copies.
9. **Never-book taxonomy + adversarial corpus (P0)** — every SMS classifies into exactly one kind: `debit / credit / card_bill / reversal / upcoming / financial_unparsed / non_financial`. Only debit books; card bills extract due data (below), reversals pair-cancel originals, unparsed routes to inbox — never guessed. Grow-only adversarial test corpus proves zero rupees booked from non-transactions.
10. **Personal merchant normalization dictionary (P0)** — learned raw→clean merchant mapping from user corrections (Snowdrop-style), making exact-dictionary hits frequent enough for cold start.
11. **Card-bill due extraction, never booked (P1)** — statement/total-due/min-due/due-date parsed and stored as bill reminders; underlying swipes already booked. Transfer-to-card-payment likewise not an expense.
12. **Subscription price-change alerts (P1)** — on existing recurring detection: same merchant, amount drift beyond tolerance → review flag "price changed ₹X → ₹Y".
13. **Correction-rate readout (P1)** — inbox shows approve/fix/reject rates; <5% corrections = bar too strict, >30% = bar too loose. Drives decision 6 tuning.

**Explicit rejects for v1.1.0:** Account Aggregator FIU (requires regulated entity, server, capital — structurally incompatible with zero-network), federated learning (single-user, gradient leakage), cloud sync/lending funnels, LLM chat, multi-currency, SLM parser (decision 7), PDF statement import (decision 8).

### P2 — math insights (only if P0/P1 land clean)
8. Spend anomaly flag (2σ vs merchant/category history) and next-month forecast (linear on daily cumulative). Existing Insights surfaces reused.

## 5. Taste lock (from existing app patterns)

- Review inbox = existing sheet/modal geometry (`surface2` card, `Radius.xl`, hairline borders — same shell as restore/wipe cards)
- Confidence shown as plain words, not raw scores: **"Not sure"** badge with reason ("Balance doesn't match", "Merchant unclear", "No reference")
- Verbs are the HITL standard: **Approve · Fix · Not a transaction** (never bare delete in review)
- Evidence first: original SMS excerpt visible above the parsed fields
- Haptics: selection on open, success on fix, error on reject — same as existing cards

## 6. Verification gates

| Gate | Command | Pass |
|---|---|---|
| Rust | `cargo test` (kharcha-core submodule) | corpus green, incl. 9 edge cases |
| Types | `npx tsc --noEmit` | 0 errors |
| Lint | `npx expo lint` via CI | 0 problems (blocking gate stays) |
| Unit | `npm test` | existing 131 + reconciliation/NB cases |
| CI | PR checks | all green incl. new cargo job |
| Device smoke | real bank SMS set | failed/reversed/dup-debit cases behave; inbox flow on phone |

Not verified by automation: OEM listener behaviour, real-bank template drift — corpus grows from the user's own unrecognized SMS (redacted) over time.

## 7. Open items before "go"

- Commit pending changes in sibling `kharcha-core` repo (its own ship decision)
- Confirm confidence starting threshold 0.8 flag bar (tune after first inbox week)
- v1.0.1 must ship first (this plan builds on it)
