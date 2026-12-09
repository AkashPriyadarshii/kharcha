# Deep-Scout: Expanding Kharcha v1.1.0 — Maximum Credible Scope

**Date:** 2026-12-09 · **Mode:** research only (no code changed) · **Base plan:** `docs/plans/2026-12-09-v110-parser-review-inbox.md`
**Constraints applied to every item:** zero network permission · no analytics/telemetry · ₹0 server budget · fully on-device · sideloaded APK (arm64-v8a) · solo maintainer · single-user manual review acceptable · Rust `kharcha-core` + JS/TS + SQLite · financial data leaves device only on user-initiated export/share.

**Effort key:** S = days · M = 1–2 focused weeks · L = month-scale slice · XL = multi-month programme. Effort is solo-maintainer calendar effort including tests.

**License warning up front (load-bearing):** Kharcha's `LICENSE` is proprietary / all-rights-reserved. PennyWise is **AGPL-3.0** — its `parser-core` code **cannot be copied** into Kharcha without relicensing Kharcha to AGPL. Omoi's parser is **MIT** and reusable with attribution. Every "reuse" note below respects that line.

---

## 0. Executive verdict

The planned v1.1.0 (submodule + corpus + confidence + flag-only balance reconciliation + unified inbox + teach-from-correction + personal Naive Bayes) is the right spine — every credible competitor converges on the same layered shape. Research beyond the plan adds **five** material upgrades worth pulling into v1.1.0, and kills **six** tempting directions:

**Pull in:** (1) a DLT sender-gate with booking authority (the single biggest safety gap the plan doesn't name), (2) an explicit never-book taxonomy (`card_bill` / `upcoming` / `reversal` / `financial_unparsed`) with a grow-only adversarial corpus, (3) merchant normalization as a learned personal dictionary (not just NB tokens), (4) card-bill due-date extraction that is parsed but **never booked as spend**, with a transfer-not-expense rule for bill payment, (5) subscription price-change alerts layered on the recurring detection Kharcha already has.

**Kill:** Account Aggregator FIU integration, federated learning, cloud sync/accounts, lending funnels, cancel-concierge agents, and copying PennyWise code. Each violates a locked constraint or needs a server Kharcha deliberately does not have — reasons with sources in §7.

**The one honest "maybe":** an on-device small language model (SLM) parser is real science with a measured 99.0% whole-object accuracy ([Abdus/Spends study](https://abdus.net/posts/from-regex-to-a-small-language-model)) — but at 352 MB Q4 it cannot be downloaded by a zero-network app and cannot be responsibly bundled in a sideloaded APK a solo maintainer maintains. It is a v1.2+ research spike behind a flag, not a v1.1.0 commitment (§5, P2-6).

---

## 1. Competitor matrix — what each ships that Kharcha lacks

| App | Capture | Categorization | Review / correction | Insights | Steal / reject |
|---|---|---|---|---|---|
| **PennyWise** (OSS, AGPL-3.0) | SMS regex, 184 banks / 27 countries; PDF/Excel/CSV statement import with column mapping + balance check | Learned merchant categories + smart rules (multi-condition) | Suggested transactions for unsupported banks + picked app notifications; one-tap "Not an expense" | Budgets with safe-to-spend (sets card bills aside), month-end forecast, subscription spots + price-change flags, emergency runway, per-currency net worth | **Steal designs, not code** (AGPL). PDF import preview pattern; safe-to-spend definition. ([repo](https://github.com/sarim2000/pennywiseai-tracker), [F-Droid](https://f-droid.org/packages/com.pennywiseai.tracker)) |
| **Omoi parser** (OSS, MIT) | Pure-TS deterministic grammar; **DLT sender gate** = booking authority | n/a (parser only) | `financial_unparsed` routed, never guessed; grow-only adversarial corpus | n/a | **Reuse candidate (MIT)** — sender tiers + never-book classes + corpus discipline. ([repo](https://github.com/abhirajsinha/omoi-sms-parser)) |
| **Spends** (Abdus) | On-device fine-tuned Qwen2.5-0.5B SLM via llama.cpp; rules + classic ML as voters | Extracts 6 fields incl. `is_transfer` with owner-swap training | No confidence shown today; "ask, don't guess" is listed as next work | — | **Spike only** — 352 MB model, 1.5 s/SMS, GPU training pipeline. ([study](https://abdus.net/posts/from-regex-to-a-small-language-model)) |
| **Axio / Walnut** | SMS parsing, 40+ banks | Auto-categorize | Manual overrides | Bill reminders, budgets | **Reject the business model**: account creation + lending/BNPL funnels are the product; tracking is the funnel. ([comparison](https://getfinny.app/blog/sms-expense-tracking-app), [EasyHisab](https://easyhisab.com/best-expense-management-apps-india)) |
| **Moneyview** | SMS auto-read | Auto-categorize | — | Credit score, budgets | **Reject**: loan-app-first; heavy loan push. ([comparison](https://trei.dev/blog/best-sms-expense-tracker-apps-india-2026)) |
| **ET Money** | SMS tracking | Auto | — | MF investing, tax filing | **Reject scope**: investing/tax verticals need servers + regulated entities; zero-network incompatible. |
| **Jupiter / Fi** | Bank-account-linked (neobank) | Real-time smart categorization; Fi "Smart Money Plan" predictive insights, subscription tracking | — | Pots/goals, Jewels rewards, salary insights, financial-health score | Steal **insight shapes** only (runway, income-expense ratio). Reject account-linking, rewards, lending. ([Jupiter](https://jupiter.money/products), [UNSGSA story](https://www.unsgsa.org/stories/jupiter-money-all-one-app-better-financial-health)) |
| **Cleo** | Bank-link (Plaid-style) | "Swiss cheese" layered classifier; LLM fallback ~1/10,000 txns | Conversational corrections | Roast-style nudges, spend blocks | Steal **layering principle** (dictionary → classifier → human → LLM-last). Reject cloud LLM + chat personality. ([Cleo blog](https://web.meetcleo.com/blog/how-cleo-learns-what-your-transactions-actually-mean)) |
| **Copilot Money** | Bank-link, iOS-first | AI engine that learns from corrections; ~91–95% first-pass per reviews | Best-in-class edit/review UX; custom rules | Net-worth, Amazon/Venmo item detail | Steal **correction-loop UX** (learn visibly, stop asking). Reject server dependence + subscription price. ([Finny comparison](https://getfinny.app/blog/copilot-money-vs-monarch-money-2026)) |
| **Monarch** | Bank-link, 16k institutions | Rules-first with custom categories; claimed 94% first-pass | Manual rules config | Household dashboards, recurring view | Steal **transparent rules** pattern (Kharcha already leans this way). |
| **Rocket Money** | Bank-link | — | Agent-assisted cancellation | Forgotten-subscription finder, **price-increase alerts**, renewal reminders | Steal **alert-only** detection. Reject concierge cancellation + bill negotiation (network + liability). ([Rocket Money](https://www.rocketmoney.com/learn/personal-finance/does-rocket-money-work)) |

**Pattern across all of them:** nobody ships one model. Production = gate → deterministic parse → dictionary/learned category → confidence routing → human with evidence → correction becomes training data. Kharcha's plan already follows this; the gaps below are where the plan is thinner than the pattern.

---

## 2. SMS parsing science (Sweep 2) — what the evidence says beyond the plan

### 2.1 Sender gate is a security boundary, not a filter nicety
Omoi's central claim: *"The sender decides what a message is allowed to do; the body only decides what it is. No regex over a message body can tell a real bank alert from a phishing SMS, because phishing copies the real alert verbatim."* Their gate sorts senders into `BANK` (only tier that may book) / `COMMERCIAL` (enrichment only) / `UNTRUSTED` (bare numbers, `-P` promo headers) / `ABSENT`, using TRAI DLT headers (`VM-HDFCBK-S` = operator-circle + registered header + category). ([Omoi README](https://github.com/abhirajsinha/omoi-sms-parser))

Kharcha's plan covers body traps well but never names sender authority. A phishing SMS with a perfect debit body would book today if the body matches. This is the highest-value addition in this report → **P0-2**.

### 2.2 Never-book taxonomy beats a binary flag
Omoi returns exactly one class per message: `debit | credit | card_bill | reversal | upcoming | financial_unparsed | non_financial`. Two rules matter for Kharcha:
- **Amount selection excises balance/limit clauses first**, then takes the leftmost match — so a balance can never be booked as spend. (Kharcha's `txDedupe` already guards the 10×/100× artifact case; P0-3 hardens at parse time.)
- **`financial_unparsed` is routed, not guessed** — a false positive (phantom expense) is worse than a miss. This maps directly onto Review inbox routing.

False-positive asymmetry is also the Spends study's lesson: its biggest regex error cluster was lender repayment *reminders* read as income (93.5% whole-object for rules; the last 6.5% hurt most). ([Abdus study](https://abdus.net/posts/from-regex-to-a-small-language-model))

### 2.3 Template drift is the failure mode that matters
The Spends study split **by date, never randomly** (random splits leak near-copies). When one bank changed one template in May 2026 (496 messages, a fifth of the test year), classic ML recall fell to 75% and yearly accuracy to 81% — while rules (written for seen formats) and the SLM (which *reads*) held up differently. Evaluations must therefore include a **held-out-template / held-out-bank** test, not just random splits. The 259k-transaction categorization study makes the same point for categories: macro-F1 drops 0.80 → 0.65 on unseen customers even though accuracy barely moves. ([transaction-classification repo](https://github.com/gbadedata/transaction-classification))

**Implication for Kharcha's corpus:** add a "new template" holdout fixture set (messages from a bank/template added *after* rules were tuned) and report it separately. Cheap, and it prevents the exact self-deception both studies warn about.

### 2.4 Multilingual reality check (honest: mostly not a v1.1.0 problem)
Hindi/regional SMS forces UCS-2 encoding — 70 chars/part vs 160 for GSM-7 — which is why most bank transactional templates stay English even when the bank markets regionally; a single Unicode char (₹, curly quote, emoji) flips the whole message. ([Fast2SMS](https://www.fast2sms.com/help/sms-emoji-special-characters-cost), [Exotel docs](https://developer.exotel.com/docs/sms-support/unicode-sms)) **Speculation to verify on-device:** Kharcha's real corpus is probably ≥95% English templates. The cheap win is not full Indic parsing — it's ensuring ₹/curly-quote/Devanagari fragments **don't break** existing regexes, plus Unicode fixtures in the corpus → **P2-5**, not P0.

### 2.5 OSS parser reuse — license verdicts
| Candidate | License | Verdict |
|---|---|---|
| **Omoi parser** ([repo](https://github.com/abhirajsinha/omoi-sms-parser)) | MIT | **Reuse allowed.** Port sender tiers + class taxonomy + corpus fixtures into Rust (`kharcha-core`); keep attribution. Zero-dep TS won't drop into Rust directly — port the *design + fixtures*, reimplement in Rust. |
| **PennyWise `parser-core`** ([repo](https://github.com/sarim2000/pennywiseai-tracker/tree/main/parser-core)) | AGPL-3.0 | **Do not copy.** Kharcha is proprietary all-rights-reserved (`LICENSE`); AGPL code would force relicensing. Use as a *behavioural spec* (which banks, which message shapes) and clean-room reimplementation only. Reading it for coverage lists is fine; pasting regexes is not. |
| **cajyotsana bank-statement parser** ([repo](https://github.com/cajyotsana/bank-statement-pdf-to-excel-tally)) | MIT | **Reuse allowed** as reference for P1-7 (per-bank positional text parsers, local-first). |
| **gbadedata transaction-classification** ([repo](https://github.com/gbadedata/transaction-classification)) | MIT | **Reference only** (Python/sklearn). Port the *evaluation method* (customer-split + confidence routing), not the code. Its real dataset is deliberately not distributed (undocumented provenance, contains personal data) — do not chase it. |

---

## 3. Categorization math (Sweep 3) — NB vs TF-IDF linear vs TFLite vs SLM

Evidence base: 258,779 real bank transactions, 31 categories, 880 customers ([repo](https://github.com/gbadedata/transaction-classification)):

| Model (text only) | Accuracy | Macro-F1 | Notes for Kharcha |
|---|---|---|---|
| Most-frequent baseline | 0.125 | 0.007 | — |
| Complement NB | 0.837 | 0.743 | Best NB variant on imbalanced text; matches independent product-categorization results where ComplementNB beats MultinomialNB (macro-F1 0.67 vs 0.44 in one 420k-row study). |
| Logistic (SGD) | 0.817 | 0.702 | Calibrated-ish probabilities, but weakest ranking here. |
| Linear SVM | 0.880 | 0.774 | Best text-only; **uncalibrated scores** (needs Platt scaling for routing). |
| **Linear SVM + amount** | **0.907** | **0.797** | Amount is a real second signal (payroll large, food small). |
| SVM+amount, **unseen customers** | 0.873 | **0.649** | Long tail collapses; Restaurants F1 0.89→0.49. **This is Kharcha's regime** (one user, personal merchants) — personal training data is the fix, not a bigger global model. |
| Top-80%-confident auto-classified | 98.2% (random) / 96.7% (unseen) | — | Confidence routing works even on unseen users. This validates the inbox-threshold design. |

**Verdicts:**
- **Personal Complement NB + amount bucket** is the right v1.1.0 suggester (plan says "Multinomial NB" — upgrade the variant). It trains incrementally in pure JS, needs no deps, and its weakness (long tail) is exactly what the user's own corrections cure. → **P1-2**.
- **TF-IDF + linear** would likely beat NB by ~3–4 macro-F1 points *with thousands of labelled examples Kharcha doesn't have* for a single user. It also needs non-incremental retraining and calibration plumbing. Defer to a v1.2 challenger evaluated on the user's own labelled history. → **P1-3**.
- **TFLite text classifier** (e.g. DistilBERT-Lite ~30 MB, <50 ms inference via NNAPI/GPU delegates ([MetaDesign](https://metadesignsolutions.com/blog/leveraging-machine-learning-in-react-native-with-tensorflow-lite))): technically feasible in RN (`react-native-fast-tflite`), but Kharcha has **no labelled dataset** to train it, no network to ship model updates, and a new native dependency to maintain solo. Model size is fine; *training-data* and *update* costs are not. Reject for v1.1.0; revisit only if a personal corpus of >2,000 labelled txns accumulates. → **P2-7**.
- **On-device SLM (0.5B)**: 99.0% whole-object on 41,706 labelled SMS incl. 496/496 on a never-seen template; Q4_K_M/Q4_0 352 MB, ~1.5 s/SMS on Pixel 7a, <1 GB RAM, app grows 6.7 MB because the model is *downloaded*. For Kharcha: zero-network permission forbids the download; bundling 352 MB in a sideloaded APK is hostile to distribution and updates; training needs the labelled corpus + GPU pipeline a solo maintainer doesn't have. The study's own privacy work (answer-only loss, owner-swap augmentation, extraction attacks finding nothing) is excellent — but it describes a product Kharcha is not. → **P2-6 spike, explicitly not v1.1.0**.

**Calibration (Sweep 3b):** raw classifier scores are not probabilities. Platt scaling (sigmoid fit) is the right choice under ~1,000 calibration samples; isotonic regression needs ≥1,000+ and overfits small sets ([Rugvai](https://www.rugvailabs.com/tracks/track-03-classical-ml/probability-calibration)). Kharcha's plan (heuristic score from observable signals) is the correct *starting* calibrator; once the inbox accumulates ≥200 labelled outcomes, fit Platt parameters on-device and report ECE/Brier honestly. Threshold rule from the literature: route to human when `P(wrong) × cost(error) > cost(review)` ([Lifewood HITL](https://lifewood.com/blogs/human-in-the-loop-annotation-routing)) — for Kharcha, error cost scales with amount, so the threshold should too (big unknown debit ≠ ₹40 unknown debit). → folded into **P0-4**.

**Cold start (Sweep 3c):** exact merchant dictionary (user's history) → NB suggestion → inbox. No global merchant database (Bud's 300-category taxonomy and 96.9%+ claim ([Bud](https://www.thisisbud.com/blog/buds-market-leading-categorization)) comes from billions of server-side transactions — unreplicable at ₹0, and unnecessary for N=1). Merchant normalization (below) is what makes the dictionary hit rate high enough to matter.

---

## 4. Review-inbox science (Sweep 4)

Established HITL patterns ([AI Solutions Wiki](https://ai-solutions.wiki/patterns/human-in-the-loop), [Lifewood](https://lifewood.com/blogs/human-in-the-loop-annotation-routing), [Devwiz](https://www.devwiz.com.au/2026/09/07/human-in-the-loop)):
- **Correction rate is the health metric:** <5% corrections = over-reviewing (threshold too strict); >30% = model not good enough for HITL to pay. Kharcha should *display* its own correction rate in the inbox header — it costs nothing and tells the maintainer when to move the threshold.
- **Dynamic thresholds:** as corrections accumulate, lower the auto-approve bar and watch queue volume fall. Static 0.8 forever is a smell.
- **Per-field, not per-document, thresholds:** amount/direction deserve stricter bars than notes/tags. Kharcha's confidence should be per-field (amount / direction / merchant / category) even if the UI shows one badge.
- **Review fatigue is real:** sort by uncertainty × amount (most costly errors first), batch low-value items, never interrupt with modal-per-transaction prompts. Notifications should be quiet summaries ("3 to review"), not alarms.
- **Evidence-first UI** (source SMS above parsed fields, low-confidence fields highlighted, one-tap approve/fix/reject) — the plan already locks this taste correctly. Keep it.

Kharcha today has the raw ingredients (binary `needsReview` flag, ledger "review" filter, `UnrecognizedSmsModal`, one-tap approve on rows, `smsTeach` redaction for support reports). The inbox unification (plan P0-5) + correction-rate readout + uncertainty×amount sort is the upgrade → **P0-6** extends the plan rather than replacing it.

---

## 5. Ranked backlog

### P0 — v1.1.0 correctness core (ship together or not at all)

| # | Item | What + why | Evidence | Effort | Risk | Fits constraints? | Build vs reuse |
|---|---|---|---|---|---|---|---|
| P0-1 | **Vendor `kharcha-core` submodule** (from plan) | Pin Rust core at `rust/kharcha-core`; CI `cargo test`. Prerequisite: commit pending sibling-repo changes first. | Plan §3–4 | M | Low–Med (CI churn) | Yes | Build (plan) |
| P0-2 | **DLT sender gate with booking authority** ★new | Classify every sender `BANK/COMMERCIAL/UNTRUSTED/ABSENT` from the DLT header before body parsing. Only `BANK` may create a transaction; `COMMERCIAL` enriches only; bare numbers never book regardless of body. Bank-family allowlist is *data* (one-line additions), body grammar stays bank-agnostic. | [Omoi README](https://github.com/abhirajsinha/omoi-sms-parser) — phishing copies bodies verbatim; only sender distinguishes | M | Med — wrong allowlist silently drops a real bank; mitigate with `COMMERCIAL` visibility (never silent) | Yes — pure string logic, no network | **Port design + allowlist approach from Omoi (MIT)** into Rust; reimplement, attribute |
| P0-3 | **Never-book taxonomy + grow-only adversarial corpus** ★new | Replace binary parsing outcome with `debit/credit/card_bill/reversal/upcoming/financial_unparsed/non_financial`. Balance/limit clauses excised before amount selection. Corpus grows monotonically; a parser change that weakens an existing entry is wrong by definition. Include the plan's 9 traps **plus** held-out-template holdout (§2.3). | [Omoi](https://github.com/abhirajsinha/omoi-sms-parser); [Abdus drift study](https://abdus.net/posts/from-regex-to-a-small-language-model) | M–L | Med — taxonomy touches every parse path; needs migration care for stored txns | Yes | Port taxonomy + corpus discipline (MIT); Rust implementation new |
| P0-4 | **Per-field confidence + calibration path** (extends plan) | Score amount/direction/merchant/category separately from observable signals (template match, ref present, balance present, clean merchant extract, unambiguous direction). Start heuristic; fit Platt scaling on-device once inbox labels ≥200; amount-weighted threshold (route when `P(wrong)×amount` exceeds review cost). | [Calibration guide](https://www.rugvailabs.com/tracks/track-03-classical-ml/probability-calibration); [threshold-cost rule](https://lifewood.com/blogs/human-in-the-loop-annotation-routing); [confidence routing results](https://github.com/gbadedata/transaction-classification) | M | Low–Med — miscalibrated confidence misroutes; heuristic start is honest | Yes | Build (pure TS/Rust math, no deps) |
| P0-5 | **Balance reconciliation chain + orphan hints** (extends plan's flag-only) | Per-account row-by-row check `prev + txn = parsed balance`; totals check (opening + Σtxns = closing) catches offsetting errors the chain misses; **first break localizes the fault**; difference == a known txn amount ⇒ "likely duplicate/missing" hint shown in inbox. Keep locked decision: mismatch flags, txn still counts. | [FlowParse](https://flowparse.io/bank-reconciliation-software) — both checks needed (99.2% rows passed yet statement missed closing by 1.46M); [Formance](https://formance.com/blog/engineering/transaction-reconciliation-at-scale-for-eng) — derive don't store mutated totals | M | Med — multi-account + out-of-order SMS arrival create false alarms; sort by timestamp, tolerate gaps explicitly | Yes — Kharcha already stores `balancePaise` per txn | Build (pure JS util + tests, per plan) |
| P0-6 | **Unified Review inbox + correction-rate readout** (extends plan) | One queue (low-confidence + unrecognized + balance-mismatch), evidence-first, Approve/Fix/Not-a-transaction, sort by uncertainty×amount, header shows correction rate + queue trend. Corrections persist as labels feeding P1-2. | [HITL patterns](https://ai-solutions.wiki/patterns/human-in-the-loop) — <5% over-reviewing, >30% model-broken; [Devwiz](https://www.devwiz.com.au/2026/09/07/human-in-the-loop) | L | Med — largest UI surface; reuse existing sheet/card geometry per plan taste lock | Yes | Build (plan) + readout/sort from HITL literature |
| P0-7 | **Personal merchant normalization dictionary** ★new | Learn `raw → canonical` from corrections: strip processor prefixes (`SQ *`, `ATLY/HDFC*`), store/terminal IDs, location fragments; truncate-aware fuzzy match (edit distance) against user's own merchants; raw always preserved, canonical used for grouping/dictionary hits. Deterministic, on-device, grows only from user data. | [Snowdrop](https://www.snowdropsolutions.com/blog/ai-merchant-name-normalisation-for-banks); [Openaggr pipeline](https://openaggr.com/blog/merchant-name-cleaning-messy-bank-strings) — 6-stage clean then canonical resolution | M | Low — worst case is a wrong merge the user can unmerge | Yes | Build (no external merchant DB — deliberately) |

### P1 — learning loop + bill intelligence (v1.1.0 if P0 lands clean; else v1.1.1)

| # | Item | What + why | Evidence | Effort | Risk | Fits? | Build vs reuse |
|---|---|---|---|---|---|---|---|
| P1-1 | **Teach-from-correction one-tap rule** (plan) | Fixing merchant/category in inbox offers "Always …" saved rule via existing smart-rules engine. Visible, reversible, local. | Plan §4; Copilot correction-loop UX ([Finny](https://getfinny.app/blog/copilot-money-vs-monarch-money-2026)) | S–M | Low | Yes | Build (plan) |
| P1-2 | **Personal Complement NB suggester + amount** (upgrades plan's Multinomial NB) | Multinomial→**Complement NB** over normalized merchant tokens + amount bucket; persisted counts; suggests category+score at capture; below-threshold → inbox. Cold start: exact dictionary → NB → review. | [gbadedata](https://github.com/gbadedata/transaction-classification): ComplementNB macro-F1 0.743 > logistic 0.702; +amount lifts best model 0.88→0.907 acc | M | Low — suggest-only, never silent-book below threshold | Yes — pure JS, deterministic | Build; evaluation method from MIT repo (customer-split mindset) |
| P1-4 | **Card-bill due extraction (never booked) + transfer rule** ★new | Parse bill SMS → `{totalDue, minDue, dueDate, cardMask}` stored as obligation, **never** as spend (swipes already booked). Paying the bill records as **transfer** bank→card, not expense. Local reminders before due date. | [Omoi `card_bill` class](https://github.com/abhirajsinha/omoi-sms-parser); [Expanager guide](https://www.expanager.in/guides/track-credit-card-bills-due-dates) — "don't record it as an expense… record it as a transfer"; [TechnoFino due-date tracker](https://technofino.in/community/threads/yet-another-due-date-tracker-app-but-offline%F0%9F%8C%9F-need-help-with-bank-sms-templates-%F0%9F%92%AC.47682) — total/min amounts reliably extractable | M | Med — date parsing across bank formats; wrong due date = missed-payment harm; keep manual override obvious | Yes — local parsing + local notifications only | Build (Omoi class taxonomy is MIT-portable) |
| P1-5 | **Subscription price-change + new-recurring alerts** ★new (extends existing recurring detection) | On top of Kharcha's current recurring detection + dismiss: flag amount drift (same merchant/cadence, price ↑), first-seen recurring, and annual renewals approaching. Alert-only — no cancel action, no network. | [Rocket Money](https://www.rocketmoney.com/learn/personal-finance/does-rocket-money-work) — price-increase + renewal alerts are the valued core; [PennyWise](https://github.com/sarim2000/pennywiseai-tracker) flags price changes | S–M | Low | Yes | Build (small util over existing recurring data) |
| P1-3 | **TF-IDF + linear challenger (evaluate, don't ship yet)** | Offline experiment: does TF-IDF+logreg beat personal NB on the user's own labelled history under a date-split? Ship only if it wins on *personal* data. | [gbadedata](https://github.com/gbadedata/transaction-classification) SVM 0.797 macro-F1 vs NB 0.743 — but with 229k labelled txns Kharcha won't have | L (experiment S) | Med — JS TF-IDF + retrain plumbing is real surface | Yes if shipped | Port math ideas (MIT reference); Python code not reusable in RN |
| P1-6 | **EMI/installment labelling** ★new | Detect `EMI` narration + equal monthly debits; label as EMI obligation, distinct from subscription duplicate. Prevents double-count confusion when full amount posts then converts. | EMI conversion mechanics ([Quora thread](https://www.quora.com/What-should-I-do-if-my-credit-card-bill-has-been-generated-with-full-amount-rather-than-the-EMI-amount)); recurring≠subscription distinction in SMS trackers ([Splitify](https://getsplitify.com/sms-expense-tracker)) | S | Low | Yes | Build (narration tokens + cadence check) |
| P1-7 | **Statement import: CSV extend → PDF text-layer** ★new (Kharcha already imports CSV) | Extend existing CSV import with preview + balance-check + dedupe-vs-SMS. PDF: native text-layer extraction only (no OCR in v1.1.x — scanned PDFs are a different product); password-protected e-statements need on-device unlock UX. Every imported row flows through the same inbox/dedupe path. | [PennyWise](https://github.com/sarim2000/pennywiseai-tracker) — PDF/Excel/CSV with preview + balance check; [Terra Insight](https://www.terra-insight.com/insights/bank-statement-pdf-parsing-india) — native PDFs parse in seconds, highest fidelity, no OCR error path; [MIT reference parser](https://github.com/cajyotsana/bank-statement-pdf-to-excel-tally) | L (CSV S; PDF M–L) | **High** — per-bank layout variance, password UX, partial-import corruption risk; preview+balance-check is non-negotiable | Yes if fully local (no upload parsers) | Reference: MIT parser (allowed). **Exclude** cloud statement parsers (Bankflow etc.) — network + ₹ |

### P2 — insights math + research spikes (v1.2 candidates; do not block v1.1.0)

| # | Item | What + why | Evidence | Effort | Risk | Fits? | Build vs reuse |
|---|---|---|---|---|---|---|---|
| P2-1 | **Robust anomaly flag (median + MAD, not Isolation Forest)** | Per merchant/category: flag txns with robust z-score > 3.5 vs personal history. Papers show Isolation Forest works (F1 ~0.90 in one ensemble study; 97% on synthetic anomalies in another) but needs implementation + contamination tuning in JS for N=1 data — unjustified. MAD is ~15 lines, explainable ("3× your usual Swiggy"). **Speculation:** thresholds on single-user sparse categories until personal history is deep. | [IJFMR 2026](https://www.ijfmr.com/papers/2026/3/76786.pdf); [Kalman/IF ensemble](https://ratnesh-srivastava.github.io/notes/reserach/Conf_Rishabh2.pdf); on-device-coefficient feasibility ([Tharaa, IJCA 2026](https://www.ijcaonline.org/archives/volume187/number115/alotaibi-ijca-2026-4f5f7241e5ed.pdf)) | S–M | Low (flag-only) | Yes | Build |
| P2-2 | **Month-end forecast band** | Linear fit on daily-cumulative spend → projected month-end vs budget, shown as range. Kharcha already computes daily-safe pace; forecast adds the "will I blow the budget?" answer. Skip SARIMA/Lasso in JS — overkill for N=1 monthly series. | SARIMA/Lasso results in [FinanceSense](https://github.com/leenqaddoumi/FinanceSense-AI) / Tharaa show forecasting value; linear is the honest solo-maintainer subset | S | Low | Yes | Build |
| P2-3 | **Budget auto-suggestion (one-tap accept)** | Per category: suggest median of last 3 months (rounded), user accepts/edits. Turns empty-state budgeting into a 10-second setup. | PennyWise category budgets + Copilot smart adjustments (pattern-level evidence) | S | Low | Yes | Build |
| P2-4 | **Emergency runway + save-scope** | Runway = liquid balance ÷ avg monthly essential spend (months). Save-scope = subscriptions/recurring total already tracked (P1-5 data) reframed as "recoverable ₹/month". | [PennyWise](https://github.com/sarim2000/pennywiseai-tracker) emergency runway calculator; Fi income-expense ratio ([comparison](https://manikarthik.com/blog/fi-money-vs-jupiter)) | S | Low | Yes | Build |
| P2-5 | **Unicode/Indic SMS robustness** | Corpus fixtures with ₹, curly quotes, Devanagari fragments; ensure regexes don't break; route unparseable Indic financial SMS to inbox (never guess). Full Indic template parsing only if corpus shows real volume. | UCS-2 cost pressure keeps bank templates English ([Fast2SMS](https://www.fast2sms.com/help/sms-emoji-special-characters-cost)) — **volume assumption is speculation until measured on-device** | S | Low | Yes | Build |
| P2-6 | **On-device SLM parser spike (behind flag)** | Reproduce Spends recipe at small scale: fine-tune Qwen2.5-0.5B (Apache-2.0 base) on Kharcha's own labelled corpus (answer-only loss, owner-swap), llama.cpp Q4 build, rules+NB vote alongside, SLM decides only when JSON valid + amount literally in SMS. Bundled-model APK size + update story must be solved first (sideloadable asset pack?). | [Abdus study](https://abdus.net/posts/from-regex-to-a-small-language-model): 99.0% whole-object, 352 MB Q4, 1.5 s/SMS, 496/496 unseen-template | XL | **High** — corpus acquisition, GPU training, 352 MB distribution, solo maintenance | **Conflicts** with zero-network if model is downloaded; bundling avoids network but strains sideloading. Flagged explicitly. | Base model Apache-2.0; training pipeline all-new. PennyWise AGPL code still off-limits. |
| P2-7 | **TFLite classifier spike** | Only if P1-2 plateaus *and* personal labelled corpus >2,000 txns: train small text classifier, export TFLite, ship via `react-native-fast-tflite`. | [MetaDesign RN+TFLite](https://metadesignsolutions.com/blog/leveraging-machine-learning-in-react-native-with-tensorflow-lite): <5 ms inference, int8 = ¼ size | L | Med — new native dep, model-update-without-network problem | Yes (bundled model) | Build; no suitable OSS personal model exists |

**Already shipped — do not re-recommend:** daily-safe pace (`pulseMetrics`), category budgets, consistency score, spending rhythm/heatmap, recurring detection with dismiss, split-bill, CSV import, SMS redaction for teach reports, binary `needsReview` + ledger filter. v1.1.0 extends these; it does not rebuild them.

---

## 6. "Big release" assembly — the largest coherent v1.1.0

**Theme:** *"Trust your ledger"* — every number on screen is either verified or visibly waiting for you.

**Ship together (one coherent risk envelope — all correctness, all feeding the same inbox):**
P0-1 submodule → P0-2 sender gate → P0-3 taxonomy+corpus → P0-4 confidence → P0-5 reconciliation → P0-7 merchant dictionary → P0-6 inbox. Then the two cheap learners that make the inbox shrink over time: **P1-1** teach-from-correction + **P1-2** Complement NB. Plus the two bill features users feel weekly: **P1-4** card-bill due dates + **P1-5** price-change alerts (+ **P1-6** EMI label, ~free once P1-5 exists).

**Explicitly defer (separate risk classes — mixing them endangers the release):**
- **P1-7 statement PDF import** — per-bank layout + password UX is its own programme; CSV extension can ride v1.1.1.
- **P2 insights math (P2-1–P2-4)** — garbage-in risk: anomaly/forecast on an unreconciled ledger teaches wrong lessons. Fast-follow v1.1.1 once P0 has run a month.
- **P2-6/P2-7 model spikes** — research tracks with their own gates (corpus size, APK size), never blockers.

**Sequencing inside the release (gates, not dates):** corpus green in Rust CI → reconciliation util tests → inbox on device with real SMS set → NB calibration readout after first inbox week. If P0-6 slips, P1 items slip with it — shipping NB suggestions without the inbox that audits them would repeat the industry's silent-wrongness failure.

---

## 7. Reject list — named so they stay rejected

| Rejected | Why (constraint violated) | Evidence |
|---|---|---|
| **Account Aggregator (FIU) integration** | FIU status needs Sahamati registration as a regulated entity + agreement with an RBI-licensed NBFC-AA + ReBIT API integration with **https callbacks and a server endpoint**; Sahamati's reciprocity principle requires FIP-first participation. A zero-network sideloaded app structurally cannot be an FIU. AA licence itself needs ₹2 crore net owned funds + up-to-a-year RBI review. This is a company-formation project, not an app feature. | [FlowVerify builder guide](https://www.flowverify.co/blog/india-account-aggregator-builder-guide-2026); [Sahamati FAQ](https://sahamati.org.in/faq); [Sahamati AA licensing](https://sahamati.org.in/account-aggregators) |
| **Federated learning** | Needs a coordinating server + network by definition. Plain FL still leaks training data via model updates (NIST/ICO); secure aggregation + DP is real infrastructure. With N=1 user there is nobody to federate with. Personal-only local training (P1-2) captures the feasible subset. | [DP vs FL guide](https://nhimg.org/differential-privacy-vs-federated-learning-guide) |
| **Copying PennyWise `parser-core` code** | AGPL-3.0 copyleft vs Kharcha proprietary licence. Would force relicensing the whole product. Clean-room reimplementation from behaviour/coverage lists only. | [PennyWise repo](https://github.com/sarim2000/pennywiseai-tracker); Kharcha `LICENSE` |
| **Cloud sync / accounts / Plaid-style bank linking** | Zero-network + ₹0 budget + privacy identity. Every competitor doing this (Copilot, Monarch, Cleo, Jupiter) is a server business. | Competitor matrix §1 |
| **Lending / BNPL / credit-score / insurance funnels** | Axio/Moneyview/Jupiter monetize tracking data as credit distribution. Directly negates Kharcha's privacy identity; needs regulated-entity status. | [Finny comparison](https://getfinny.app/blog/sms-expense-tracking-app); [EasyHisab](https://easyhisab.com/best-expense-management-apps-india) |
| **Subscription cancel-concierge / bill-negotiation agents** | Rocket Money Rowan / Cleo agentic features place calls and move money on the user's behalf — network, third-party liability, ongoing ops cost. Alert-only (P1-5) keeps the value without the surface. | [Rocket Money](https://www.rocketmoney.com/learn/personal-finance/does-rocket-money-work) |
| **On-device LLM chat in v1.1.0** | PennyWise Qwen is a ~1.5 GB one-time download; Copilot AI chat is server-side. Neither fits zero-network sideloading in this release. Chat is a query UI, not a correctness feature — P2-6 spike covers the underlying model question honestly. | [PennyWise README — network access §3](https://github.com/sarim2000/pennywiseai-tracker) |
| **Multi-currency / FX conversion** | PennyWise-grade multi-currency (per-account currency, live rates) needs rate fetches (network) and doubles test surface. Single-user INR scope is a feature. Revisit only on explicit maintainer demand. | [PennyWise README](https://github.com/sarim2000/pennywiseai-tracker) |
| **Cloud statement parsers / OCR services** | Uploading statements violates the privacy identity and ₹0 budget. Local text-layer only (P1-7), scanned-PDF OCR deferred indefinitely. | [Terra Insight](https://www.terra-insight.com/insights/bank-statement-pdf-parsing-india) |
| **Play Store distribution work** | Sideloaded by design. Note the known friction: Play Protect blocks sideloaded SMS-reading apps in India with no override (Spends installs over USB) — accept and document; do not chase a store policy fight solo. | [Abdus study — "What Broke"](https://abdus.net/posts/from-regex-to-a-small-language-model) |

---

## 8. Open questions for the maintainer interview (5, with recommended defaults)

1. **Licence posture:** stay proprietary (clean-room PennyWise, reuse MIT Omoi/MIT statement parser) or relicense to AGPL to reuse PennyWise's 184-bank parsers directly?
   **Default: stay proprietary.** Reuse what's reusable (MIT), port Omoi's design, treat PennyWise as a coverage checklist. AGPL relicensing is irreversible and buys parsers Kharcha can reimplement for its actual banks.

2. **Auto-approve bar:** plan proposes flag < 0.8. Start there, or stricter (0.9) and loosen as correction rate proves <5%?
   **Default: 0.85 with amount-weighting** (big debits held to a higher bar), reviewed after the first inbox week against the correction-rate readout (P0-6). The HITL literature's <5% / >30% bands, not a round number, should move it.

3. **SLM ambition:** fund a v1.2 SLM spike (needs labelled corpus + GPU training + 352 MB distribution answer), or double down on rules+NB and re-evaluate only if the unparsed rate stays >10% after P0?
   **Default: rules+NB through v1.1.0; SLM spike gated on measured unparsed rate.** The 99% result is real but its preconditions (41k labels, training pipeline, model hosting) don't exist yet.

4. **Statement import depth:** CSV-only in v1.1.x, or PDF text-layer too?
   **Default: CSV extension in v1.1.1; PDF text-layer only after inbox+reconciliation have proven themselves on SMS.** PDF layout variance is a support sink that must not delay the correctness release.

5. **Bill-due reminders:** local notifications (permission prompt, exact timing) or in-app only for v1.1.0?
   **Default: in-app + one opt-in local notification permission** (no network involved; respects battery/doze). Missed due dates are the highest-harm failure in P1-4, so quiet-but-visible beats silent.

---

## 9. Sources & honesty notes

Primary sources relied on: Omoi parser repo (MIT) · PennyWise repo (AGPL) · Abdus/Spends 41,706-SMS study · gbadedata 259k-transaction categorization study (MIT code; dataset undisclosed) · Cleo Swiss-cheese blog · Bud accuracy posts · FlowParse/Formance reconciliation engineering · Sahamati/FlowVerify AA guides · HITL pattern references (AI Solutions Wiki, Lifewood, Devwiz) · calibration references (Rugvai, Promptise) · Rocket Money subscription docs · merchant-normalization vendor engineering (Snowdrop, Openaggr).

**Marked speculation (verify on-device before committing):** Indic-SMS volume share (§2.4); single-user anomaly thresholds (P2-1); statement-PDF bank coverage (P1-7); SLM transferability to Kharcha's banks (P2-6). Competitor accuracy figures (Copilot 91–95%, Monarch 94%, Cleo 88%) are secondary-review numbers, directionally consistent across sources but vendor-adjacent — used for pattern, not precision. Verify the Tharaa IJCA PDF URL resolves before any external citation.

**Not verified by this research:** Kharcha's real unparsed-SMS rate, dispute balance-mismatch frequency on the maintainer's accounts, and OEM background-kill behaviour for the SMS listener — all measurable only on-device with the corpus P0-3 creates.
