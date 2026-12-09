# Deep-scout: PREMIUM feature design for kharcha

**Date:** 2026-12-09 · **Mode:** research only, no code edited · **Builds on:** `scratch/deep-scout-network.md` (editions/flavors, sync relay, ₹999/yr sync anchor) and `docs/plans/2026-12-09-v110-parser-review-inbox.md` (v1.1 scope). This report does not re-litigate those; it designs the *tiers* on top of them.

> `[speculation]` = inference, not sourced. Load-bearing claims carry URLs. Prices checked Dec 2026 against vendor/store pages as indexed.

---

## 1. Verdict (read this first)

**One entitlement, two payment shapes, three buckets:**

1. **FREE CORE FOREVER** — capture, parse, ledger, Review inbox, basic budgets/insights, teach-from-correction (basic), full export/backup/restore/wipe. This is the product's trust identity; competitors who gated pieces of it (ET Money tracking/import, Bluecoins report export) generated backlash or utility loss — see §6.
2. **PRO-LOCAL (offline unlock, lifetime-shaped)** — PDF statement import, advanced insights/anomaly/forecast history, deep custom rules, tax-year reports, generous-but-not-punitive limits lifted. Sold as a **one-time lifetime key (₹1,499; founding ₹999)**, because a *subscription you must renew inside a zero-network app* is unenforceable and trust-hostile (§4, §5).
3. **SYNC-PRO (future `sync` edition only)** — E2EE multi-device sync + encrypted cloud backup. Sold as **subscription (₹999/yr, founding ₹599 first year — per prior scout)**, because server cost recurs; renewal is enforced server-side where enforcement is actually possible.

**Founding bundle:** one capped SKU — *Kharcha Pro Founder* **₹2,499 lifetime = Pro-Local forever + Sync for life**, capped at first 500 buyers `[speculation: cap size]`, then closed forever. This collapses two SKUs' support burden for a solo dev and matches the prior scout's ₹2,499 lifetime anchor without double-charging ₹1,499 + ₹2,499.

**Intl list:** Pro-Local **$24.99 lifetime**, Sync **$19.99/yr**, Founder bundle **$39.99 lifetime**. (Paddle 5%+$0.50 on $19.99 ≈ 7.5% — acceptable; on ₹999 ≈ 9% — India buyers route to Razorpay.)

**Unlock:** Ed25519-signed license payloads verified on-device against a baked-in public key; private key never in repo/app. Fulfilment via Razorpay Payment Links/Subscriptions webhook → maintainer-run signing script (manual at <100 sales, tiny serverless webhook later). Raw `upi://pay` + UTR screenshot = manual fallback rail only, never automatic entitlement (§5).

**Paywall:** contextual, after a value moment, dismissible with a plain "Continue free" (Cashew pattern), zero onboarding wall. RevenueCat's "hard paywalls convert 5×" data is real but *rejected* here — it optimises for store-funnel apps with no trust identity to lose (§6).

### ⚠️ Conflicts with maintainer/prior-scout direction — flagged explicitly

| # | Conflict | Resolution proposed |
|---|---|---|
| C1 | Prior scout priced *sync* ₹999/yr + lifetime ₹2,499. Adding a Pro-Local tier creates a second SKU — two prices, two keys, double support. | Single Founder bundle SKU (§1) for launch; Pro-Local lifetime and Sync subscription unbundle only after bundle cap closes. |
| C2 | "Premium subscription" for *local* features vs zero-network core: an offline app cannot know a subscription lapsed, cannot revoke, and clock-rollback defeats expiry. | Pro-Local is **lifetime-only**. Subscriptions exist only where a server verifies them (sync). Any ₹/mo local plan is rejected. |
| C3 | RevenueCat 2026 data: hard paywalls median Day-35 conversion 10.7% vs freemium 2.1% https://www.revenuecat.com/blog/growth/subscription-app-trends-benchmarks-2026 — conflicts with "trust-first, free core forever" direction. | Accept lower conversion deliberately. Kharcha's asset is the provable no-data-exit claim; a hard wall spends it on day 0. Labelled a conscious revenue sacrifice `[judgment]`. |
| C4 | Competitors gate export (Bluecoins report export, Rocket Money transaction export) and SMS auto-log (Bluecoins) — tempting revenue. | **Rejected for kharcha** (§6): export is the portability proof that makes any future sync ask credible (prior scout Phase 0.4). Gating it saws off the branch sync sits on. |
| C5 | ET Money evidence cuts both ways: it *un-paywalled* external tracking, portfolio breakdown and capital-gains statements in its 2025 relaunch after user backlash https://www.etmoney.com/learn/product-updates/reimagining-et-money — yet still charges ~₹249/mo Genius and (per secondary reporting) a ₹999 external-fund import fee https://wealthgamma.com/alternatives/et-money `[secondary — verify in-app before quoting publicly]`. | Lesson is narrower than "never gate": gating *your own data access/import* provokes revolt; gating *advice/automation on top* is tolerated. Kharcha tiers follow exactly that line. |
| C6 | Lifetime sync (₹2,499) vs recurring server cost forever. | Capped cohort only; price ≈2.5 yrs of subscription; E2EE-blob infra ≈₹0–25k/yr at plausible scale (prior scout §4.3/5.2), so worst case is a bounded, small loss per founder — not existential. |
| C7 | Licence posture undecided/proprietary vs honor-system Pro-Local: a patched APK is trivially producible against any local flag (§5 threat model). | Do not buy DRM. Buy watermarking + low price + goodwill. If licence later opens (AGPL), Pro-Local collapses to donations — decide licence *before* building gate code (§7 Q1). |

---

## 2. Competitor free-vs-pro matrix (condensed, sourced)

### 2.1 India

| App | Free core | Paid gate | Price (India, if listed) | Model |
|---|---|---|---|---|
| **Axio** (ex-Walnut) | SMS auto-tracking, budgets, bill reminders — free | Nothing on tracking; revenue = Pay Later/loans/FDs in-app https://www.axio.co.in | Free | Lending cross-subsidy |
| **Moneyview** | SMS tracking, budgets, bill reminders, credit score — free | Nothing on tracking; revenue = loans/cards/gold via partners https://moneyview.in | Free | Lending cross-subsidy |
| **ET Money** | Direct MF, tracking, portfolio breakdown, capital-gains statements (restored free 2025) https://www.etmoney.com/learn/product-updates/reimagining-et-money | Genius advisory (curated portfolios, deeper analysis) ~₹249/mo billed quarterly `[secondary]` https://wealthgamma.com/alternatives/et-money ; external-fund import reported ₹999 `[secondary]` | ~₹249/mo Genius | Advice subscription + distribution |
| **Jupiter** | Spend insights, budgets, Pots — free with account | Account/card fees; revenue = financial products https://jupiter.money | Free app | Banking float + products |
| **Fi** | Tracking inside neobank — free | Winding down banking interface 2025–26, users migrated to Federal Bank app `[secondary]` https://fintrakk.com/best-personal-expense-tracker-app-india | Free | Lending-led (failed runway) |
| **Fold** | AA-linked tracking, net worth, up to 5 cards, Spaces for 3 — free https://fold.money/faq | Plus: 15 refreshes/mo, 30 cards, CIBIL report, Radar AI chat, web app + CSV export, Spaces for 8. Lifetime "Believer" ₹24,999 | **₹349/mo · ₹999/yr · ₹24,999 lifetime**; 7-day trial https://fold.money/faq | **₹999/yr India anchor #1** |
| **Nummo** | Daily safe-to-spend, budgets, 1 goal, limited captures/history — free `[vendor comparison]` https://getnummo.com/compare/best-budget-apps-india-2026 | Pro: AI advisor, subscription alerts, shared spaces | **₹299/mo · ₹999/yr**; 7-day trial | **₹999/yr India anchor #2** |
| **FinArt** | 5-day trial only, then paid; SMS+notification capture, bill reminders, family sync https://www.finart.app | Everything after trial | Country-priced in-app (not published) | Hard-paywall tracker — closest kharcha analogue, opposite pricing philosophy |

### 2.2 Global / manual-entry trackers

| App | Free core | Paid gate | Price | Model |
|---|---|---|---|---|
| **Money Manager** (Realbyte) | Full manual ledger, budgets, charts, Excel backup — free with ads; **15-asset cap** https://play.google.com/store/apps/details?id=com.realbyteapps.moneymanagerfree | Remove-ads one-time (~₹99 India iOS / ~$5.99) + PC Manager; separate Data Sync subscription (auto-sync devices) https://help.realbyteapps.com/hc/en-us/articles/10669850586649 | ₹219/mo · ₹1,799/yr (IN App Store sync sub) `[secondary]` https://www.laya.finance/guides/money-manager-app-review | One-time + sync-subscription split — **direct precedent for kharcha's two-shape model** |
| **Monefy** | Manual log, basic chart/budget, no ads — free | Custom categories, unlimited accounts, recurring txns, advanced filters, Drive/Dropbox sync https://www.monefy.com/help-center | ~$59.99/yr Premium (US listing, period unstated in some stores) https://bebudgettoday.com/en/monefy-review/ | Freemium caps + sync |
| **Bluecoins** | Manual ledger, budgets, filters, basic export (transactions/reminders tabs) — free with ads | Report export PDF/Excel/HTML (most reports), advanced charts, future projection, premium themes, **online sync, SMS/push auto-log**, 24 vs 6 favourite accounts https://www.bluecoinsapp.com/settings/premium/ | One-time (price in-app only) | One-time lifetime — sync+autolog gated (⚠️ see C4) |
| **Cashew** | Full manual tracker, budgets/goals/loans, Drive backup+sync, CSV import/export — free, no ads, no account https://cashewapp.web.app/faq.html | Pro: >1 budget/goal/long-term-loan, past-period budget history, unlimited colours. **"Continue for free" bypass on limit hit; dev reportedly unlocks Pro free on reading an in-app note** `[review-reported]` https://productivity-apps.com/apps/cashew | $1.49/mo · $11.99/yr · **$19.99 lifetime** | Cheap lifetime + honor system — **closest philosophical match to kharcha** |

### 2.3 US subscription cluster (bank-aggregation economics — price ceiling, not target)

| App | Free | Paid | Price |
|---|---|---|---|
| **Monarch** | None (7-day trial w/ card) https://monarch.com/pricing | Core everything; Plus adds forecasting, business/multiple-income, deeper investments https://monarch.com/pricing | Core $99.99/yr · Plus $199.99/yr |
| **Copilot Money** | None https://copilot.money | Single plan: bank connects, AI assistant, households (3 people), all platforms | $109/yr billed yearly ($119 list) https://copilot.money |
| **YNAB** | None (34-day trial, **no card**) https://www.ynab.com/pricing | Sync, goals, sharing up to 6 people incl. in one sub | $109/yr · $14.99/mo https://www.ynab.com/pricing |
| **Rocket Money** | Subscription tracking, spend reviews, bill reminders, ≤2 custom budgets https://help.rocketmoney.com/en/articles/2217739 | Premium: cancellation-by-team, unlimited budgets/categories, net worth, credit reports, web, **transaction export**; Premium+ adds Rowan AI + fee-free bill negotiation https://help.rocketmoney.com/en/articles/16802386 | Premium pay-what-you-choose ~$7–14/mo (7-day trial); Premium+ $15/mo |
| **Cleo** | Basic chat/budgeting; cash advance possible without sub https://web.meetcleo.com/products/pricing | Plus: credit score, Debt Reset, advances ≤$250; Pro: +AI coaching/memory, savings APY; Builder: +Cleo Card, advances ≤$500 https://web.meetcleo.com/products/pricing | $5.99/mo ($44.99/yr) · $8.99/mo · $14.99/mo |
| **PocketSmith** | 2 accounts, 12 budgets, 2 dashboards, 6-mo projection, manual import https://www.pocketsmith.com/pricing | Foundation/Flourish/Fortune scale: connected banks (6/18/∞), dashboards, projection horizon (10/30/60y), priority support https://learn.pocketsmith.com/billing--plans/6a6X8SseDCPiP5Hj7PkZEi/billing--plans/6a6X8SseDBEWR46EbZLaoz | $119.88 · $199.92 · $319.92/yr; no trial, 14-day money-back |
| **Actual Budget** | Everything, MIT, self-host E2EE sync — free https://actualbudget.org/docs/install/ | Nothing in-app; optional PikaPods hosting ~$1.50–2/mo, SimpleFIN bank sync $15/yr `[secondary]` https://wealthypot.com/budgeting-apps/actual-budget/ | ₹0 core — the BYOS/honor precedent (§3) |

### 2.4 Patterns that matter for kharcha

1. **India SMS trackers are free because lending pays** (Axio/Moneyview/ET/Jupiter) — prior scout §3/6.3 already rejects this path for kharcha. The *paid* India anchors that exist (Fold, Nummo, both **₹999/yr**) sell AI/limits/web/export on top of free tracking — exactly kharcha's proposed shape.
2. **Caps, not walls:** PocketSmith (2 accounts), Realbyte (15 assets), Monefy (limited accounts), Cashew (1 budget/goal). Caps convert power users without touching casual core.
3. **Sync is consistently the paid feature** where a local-first option exists: Realbyte (separate sync sub), Monefy Premium, Bluecoins Premium, YNAB/Monarch/Copilot bundle it as the headline. Nobody gives hosted multi-device sync away except Actual (BYOS — user pays host directly).
4. **Export-gating exists but is resented:** Bluecoins and Rocket Money gate it; ET Money *reversed* gating data access. For a trust-branded app, export-gating is self-defeating (C4).
5. **Lifetime options cluster at $19.99** (Cashew) / one-time (Bluecoins, Realbyte remove-ads) — India buyers demonstrably pay one-time when offered.

---

## 3. What users actually pay for (evidence)

- **Sync/multi-device is the most defensible paid feature** in the local-first category: Realbyte sells it as a *separate subscription on top of* its one-time premium https://www.laya.finance/guides/money-manager-app-review ; Monefy/Bluecoins bundle it into Premium as headline benefit https://www.bluecoinsapp.com/settings/premium/ ; YNAB's pricing page leads with "real-time syncing across devices" https://www.ynab.com/pricing . `[judgment: convergent vendor behaviour is the evidence]`
- **Advanced insights/reports convert the second tier:** PocketSmith's entire paid ladder is forecast horizon + dashboards + bank connections https://www.pocketsmith.com/pricing ; Monarch Plus upsell is forecasting/deeper investments https://monarch.com/pricing ; Copilot's differentiator is its AI assistant/instructions over messy transactions https://copilot.money . Caveat: churn research shows insights only retain when they answer a question the user already asked, fast — front-loaded dashboards churn https://pace.money/blog/why-personal-finance-apps-fail-user-retention `[secondary analysis of 2,030 1–2★ reviews]`.
- **Custom rules/automations sell to power users:** PocketSmith category rules are on all paid tiers https://www.pocketsmith.com/pricing ; Rocket Money gates unlimited custom categories https://help.rocketmoney.com/en/articles/2677184-premium-membership-features . For kharcha this maps to *deep* smart-rules on top of free basic teach-from-correction.
- **Bill tracking/reminders:** free at Rocket (reminders), paid-adjacent at Cleo/Rocket cancellation services; in India, axio/Moneyview give reminders free. Kharcha's v1.1 local bill-due extraction + local notification (plan decision 9) is therefore **not a paid differentiator locally** — keep free; only *push-via-server* reminders belong to sync tier.
- **AI chat is what US giants now charge for** (Copilot assistant incl. in $109; Rocket Rowan on $15/mo Premium+; Cleo advanced AI on $8.99 Pro) — but all three need bank-aggregation context + cloud inference cost per user. For kharcha: on-device deterministic insights free; any future AI chat is sync-edition-only and per-query-cost-bearing (§3 tier list, prior scout §3).
- **Churn drivers warn against paywall tricks:** 1,586-review analysis — pricing/paywalls/ads 14% of complaints, billing disputes + cancellation friction 11%, surprise trial charges a named theme https://www.cashjot.com/blog/why-budgeting-apps-fail `[secondary]`; category monthly churn ~7.9% `[secondary estimate]` https://retentioncheck.com/churn-benchmarks/budgeting-apps . Implication: no card-upfront trials, no cancellation friction, generous grace — cheap goodwill for a solo dev.
- **Trial shapes that work:** YNAB 34-day no-card https://www.ynab.com/pricing ; PocketSmith no trial but 14-day money-back https://www.pocketsmith.com/pricing ; Fold/Nummo 7-day. For sideloaded UPI: **no-card trial = a time-boxed signed trial key** the user can generate offline? No — offline trial keys are forgeable/extensions trivial. Honest shape: Pro-Local features usable free for first N uses (e.g. first 3 PDF imports, first 30 days of anomaly history) `[design proposal]`, then key-gated. Sync trial: server-enforced 30-day free sync, no card (prior scout) — enforceable because server-mediated.

---

## 4. Proposed kharcha tier design

Context from repo: today kharcha ships Pulse (safe-to-spend), Ledger, Insights (budgets, heatmap, recurring detection), Split with `upi://pay`, CSV export/import + JSON backup/restore, biometric lock, true wipe (README.md:40-54). v1.1 adds confidence, balance reconciliation, unified Review inbox, teach-from-correction, personal category suggester, bill-due extraction, price-change alerts (plan §4).

### 4.1 FREE CORE FOREVER (never gated, both editions, same day)

| Feature | Why free |
|---|---|
| SMS + UPI notification capture, Rust parsing, dedupe, OTP rejection | The product. Bluecoins gates SMS auto-log https://www.bluecoinsapp.com/settings/premium/ — kharcha must not; capture *is* the free promise vs Axio/Moneyview |
| Ledger: unlimited history, search, filters, edit/reclassify, undo, manual entry | Gating history/accounts hard is PocketSmith-style; kharcha's wedge is "your full ledger, always yours". (A *generous* account cap is listed under Pro-Local only as a limit-lift, §4.2 — reconsider if it feels punitive; default: no cap, see Q3) |
| v1.1 Review inbox (approve/fix/reject), confidence flags, balance-mismatch flags, correction-rate readout | Correctness pipeline. Gating the inbox would mean hiding parser errors behind payment — trust-destroying and support-expensive |
| Basic teach-from-correction (1-tap saved merchant→category rule) + personal category suggester | The learning loop is why the inbox shrinks; both users and maintainer benefit. Depth (complex multi-condition rules) is the paid layer, not the loop itself |
| Pulse safe-to-spend, category budgets, heatmap, basic recurring/subscription detection, bill-due reminders (local notification) | Parity with free tiers everywhere; reminders are table stakes in India |
| Split + UPI deep links | Social/viral surface; gating kills sharing |
| **CSV export, CSV import (basic), JSON backup + restore, full delete/true wipe** | Portability = trust proof (C4). ET Money reversal is the cautionary tale https://www.etmoney.com/learn/product-updates/reimagining-et-money |
| Biometric lock, privacy curtain, security/parser fixes, app updates | Security fixes behind a paywall in a finance app is indefensible (§6) |

### 4.2 PRO-LOCAL — offline unlock candidates, ranked

Scoring: Value = perceived willingness-to-pay; Effort = solo-dev build+support; Piracy resistance = how much a patched APK/key-share hurts (all local gates are patchable — §5 — so "resistance" here means *how little it matters*: features whose value is ongoing content/rules data vs one-time unlock).

| Rank | Feature | Value | Effort | Piracy exposure | Notes |
|---|---|---|---|---|---|
| 1 | **PDF statement import (text-layer) + advanced CSV reconciliation** (v1.1 decision 8 defers PDF to post-inbox) | High — the #1 "bring my history" ask; Fold/Monavio-class value | **High** — per-bank PDF layouts, support tail forever | Medium — patched copy imports identically; leakage = lost sales, not lost trust | Gate the *importer*, never the *exporter*. Free preview: parse first file, show results, gate saving beyond trial uses |
| 2 | **Advanced insights pack:** anomaly flags (plan P2 2σ), spend forecast, merchant price-change history, "forgotten subscriptions" waste finder, month/year comparisons beyond current period | Med-High — PocketSmith/Monarch prove forecast/insights sell | Low-Med — pure local math on existing ledger (plan P2) | Low — reads-tease-free design (§6) means patchers gain little goodwill loss; content keeps evolving | Show each insight type free once; gate history depth/automation |
| 3 | **Deep custom rules:** multi-condition smart rules (merchant+amount+account+date), auto-split/auto-tag on capture, batch reclassify jobs, saved-rule sets export/import | Med — power-user niche (PocketSmith rules, Rocket custom categories) | Med — engine exists (smart rules in Rust); UI is the cost | Low-Med — rules are user data; patching unlocks editor but user still builds rules | Basic 1-tap teach-rule stays free (§4.1); depth is paid |
| 4 | **India tax-year / annual reports:** FY (Apr–Mar) category summary, rent/interest/donation-ready tables, CA-shareable PDF/CSV *report* (not raw export — raw export stays free) | Med-High for salaried pros; seasonal spikes | Med — templating + definitions support ("not tax advice" copy) | Low | ⚠️ Never label tax filing advice; aggregates only. Bluecoins gates report export — kharcha gates only these *derived* reports |
| 5 | **Limit lifts:** unlimited accounts (free cap e.g. 8), unlimited budgets/rules beyond free allowance, custom dashboards/widgets | Low-Med — proven converter (PocketSmith/Monefy/Realbyte caps) at low effort | Low | High (trivial flag) but stakes tiny | Use only where free cap is generous enough to never punish casual users |
| 6 | **Review-queue power tools:** bulk approve/fix, threshold slider tuning, saved inbox filters, correction-history analytics | Low-Med — maintainer's own v1.1 roadmap items (correction-rate) | Low | Low | Risk: gating *correctness visibility* — keep flags/readout free (§4.1), gate only bulk/tuning |
| — | Encrypted (password) backup file | Low as paid (backup must be free) | Low | — | **Recommend free.** Encryption of the free JSON backup is a trust feature, not a SKU |
| — | Multi-currency | Low (India-first) | Med (rates w/o network = manual) | — | Defer; not a launch Pro feature |

**Explicitly not Pro-Local:** basic CSV import (already free today — gating it would be a *removal*, the ET Money mistake), capture, inbox, export.

### 4.3 SYNC-PRO (future `sync` edition only — builds on prior scout §4–5, not repeating its architecture)

- E2EE multi-device sync (hosted relay) + encrypted cloud backup/restore on new device — the headline paid feature everywhere (§3).
- Self-host/BYOS URL (Actual pattern https://actualbudget.org/docs/install/) — free to enable in sync edition for Pro-Local owners? `[recommendation: BYOS transport free with Pro-Local; hosted relay is the subscription]` — costs nothing, converts critics.
- Push bill reminders via server (only if local notifications prove insufficient), web read-view (if ever built), family/shared ledger (multi-user LWW — prior scout defers CRDT; shared = new conflict class, gate behind sync sub when it exists).
- Cloud AI chat/summaries — **only** in sync edition, only with per-user cost covered by sub price; plaintext-ledger egress warning applies (prior scout §3). Default: don't build.
- Bank aggregation / AA — **out** (regulated FIU path, prior scout §6.3; Fold can charge ₹999/yr for it precisely because it carries AA compliance https://fold.money/faq — kharcha must not pretend parity).

### 4.4 NEVER-GATE list (with reasons)

| Never gate | Reason |
|---|---|
| Data export (CSV/JSON, full history) | Portability is the trust proof + sync-edition sales argument (C4); ET Money reversal https://www.etmoney.com/learn/product-updates/reimagining-et-money |
| Backup/restore (local file) | If backup is paid, the free app is a roach motel; also the downgrade-to-offline guarantee (prior scout §4.1) depends on it |
| Delete / true wipe | DPDP erasure duty + basic bodily autonomy over own data; gating deletion is extortionate |
| Security fixes, parser/bank-template updates | Finance-app security behind a paywall = liability + headline risk |
| Capture (SMS/notification), parsing, dedupe | Core promise; competitors give it free (India) — gating = instant churn to Axio |
| Review inbox existence + approve/fix/reject | Hiding parser uncertainty behind payment corrupts the correctness loop v1.1 is built on |
| License restore / key re-entry, About/support access | Stranded payers become 1★ reviewers (§3 churn evidence) |

---

## 5. Unlock mechanism for sideloaded distribution + threat model

### 5.1 Signed license keys (recommended core mechanism)

Feasibility is settled practice, not research risk: Ed25519-signed payload (`base64url(payload).base64url(sig)`), public key baked into app, private key only on maintainer machine; app verifies signature + `productId` + expiry + features fully offline https://docs.sunlicense.com/guide/offline-licenses , https://hallicence.seal.carchalabs.com/guides/offline-license-verification (Carcha Seal), general pattern https://pyobfuscate.dev/blog/python-offline-license-verification . Commercial kits exist (SunLicense/Keymint/Cryptolens offline verification https://help.cryptolens.io/examples/offline-verification) but for a solo dev a ~50-line own signer + verifier is less dependency than a subscription service whose ₹0 tier may vanish.

**Kharcha payload shape (proposal):**
```json
{"v":1,"product":"kharcha-pro","licenseId":"KHR-…","tier":"pro-local|founder|sync",
 "features":["pdf-import","insights-deep","rules-deep"],
 "issuedAt":173…,"expiresAt":null,
 "syncPaidThrough":null,"kid":"2026-01"}
```
- **Pro-Local / Founder:** `expiresAt:null` — lifetime by construction (C2).
- **Sync subscription:** key carries `syncPaidThrough`; the *sync server* is the real enforcer (refuses expired entitlement tokens). Local key is UX shorthand only; offline grace 30 days past paid-through, read-only sync after, local ledger always fully usable (prior scout §5/Phase 2.10 pattern).
- **Verification point:** Rust core via UniFFI (raises patching cost vs a JS flag; does not make it unpatchable — §5.3). Public key(s) embedded; `kid` supports rotation (ship next app version with new pubkey; old keys honoured until then).
- **Private key custody:** offline file on maintainer machine, backed up encrypted; signing via a small local script (never in repo, never in CI, never in an Android build). Losing it = rotate + reissue (annoying, survivable); leaking it = minting is possible → rotate pubkey in next release and revoke by `licenseId` deny-list shipped in updates (best-effort — old APKs still honour leaked keys).

### 5.2 Payment rails (no Play Billing)

| Rail | Fee (sourced) | Entitlement signal | Verdict |
|---|---|---|---|
| **Razorpay Payment Links / Subscriptions (India default)** | 2% + 18% GST on fee = 2.36% effective; Subscriptions adds ~0.9–0.99% per txn https://razorpay.com/pricing · https://razorpay.com/blog/razorpay-payment-gateway-pricing-explained . On ₹999/yr sub: ≈ ₹964 kept `[calc: 2.99%×1.18 ≈ 3.53%]`; on ₹1,499 lifetime: ≈ ₹1,464 kept. 0% intro offer (first ₹5L/90 days) advertised https://razorpay.com/pricing — verify at signup | Webhook (HMAC) → maintainer/serverless signer mints key, emails it | **Primary for India.** UPI + AutoPay mandates for sync subs |
| **Paddle (ex-India)** | 5% + $0.50/txn all-in, MoR incl. global tax https://www.paddle.com/pricing ; India sellers supported, Indian buyers can pay UPI Autopay per Paddle https://www.paddle.com/compare/lemon-squeezy | Webhook → signed key | **Primary ex-India.** Painful on ₹999 (≈9%), fine on $19.99–39.99 |
| **Raw `upi://pay` deep link** | ₹0 fee | **None.** No callback/webhook; return-to-app ≠ proof of payment https://dev.to/srvmhptr/how-upi-deep-links-work-upipay-build-a-payment-link-and-qr-code-without-a-payment-gateway-g8m | **Manual fallback only:** unique `tr`/note per order https://paymentsetu.com/blog/upi-deep-link-parameters-explained ; user sends UTR/screenshot; maintainer verifies credit in bank app, checks UTR unused, issues key by hand. Volume ceiling ~minutes per sale — founders' cohort/CDN-donations only |
| **GitHub Sponsors / tips** | GitHub fees per Sponsors terms | None (no entitlement) | Tip jar only — prior scout §5.1 conversion evidence (0.02%-class) stands; proprietary licence weakens it further |
| **Lemon Squeezy** | 5% + $0.50 | — | **Do not build:** no new sellers, stores wind down 31 Mar 2027 https://www.paddle.com/compare/lemon-squeezy |

Fulfilment automation ladder: (1) maintainer runs signer script per webhook email (<100 sales); (2) tiny serverless function (₹0 tier) verifying Razorpay/Paddle HMAC → mint+email. Note: this tiny function is *payment infrastructure*, not core-app network — the offline edition never calls it. GST invoicing on Indian digital sales: CA hour before first paid launch (prior scout §5.3 flag stands).

### 5.3 Threat model (honest)

| Threat | Reality | Mitigation (proportionate) |
|---|---|---|
| Key sharing (one key, many phones) | Signed key is copyable text; **unpreventable offline** | Watermark: key encodes buyer email shown in About ("Licensed to a@b.c"); social cost, not crypto. Optional device-bind (install-id, max 3) — **recommend against** at launch: breaks reinstall/new-phone flows, generates support load worth more than leakage at this scale `[judgment]` |
| Keygen / forged keys | Impossible without private key — signature scheme's whole point https://docs.sunlicense.com/guide/offline-licenses | Private key offline, script-only signing |
| Patched APK (flag flipped in JS/Rust) | **Trivial for JS gate; modest work for Rust-core gate. Assume day-1.** | Don't spend solo-dev weeks on obfuscation arms race. Price low, update fast, ship value patchers can't backport (new bank templates, v1.1 corpus). Cashew evidence: honor + "unlock free if you read the note" still sustains a solo dev https://productivity-apps.com/apps/cashew — goodwill is a real channel at small scale |
| Fake UPI screenshot / edited amount (manual rail) | Common fraud shape; screenshots ≠ settlement https://paymentsetu.com/blog/upi-deep-link-parameters-explained | Verify actual bank credit + UTR uniqueness manually; never auto-fulfil from screenshots |
| Clock rollback to extend expiring key | Possible on-device; Android wall-clock is user-controlled | Sync subs enforced server-side (immune); Pro-Local is lifetime (moot). Store monotonic last-seen timestamp as speed bump only |
| Revocation (chargeback/refund) | **Impossible offline** — signed lifetime key stays valid on unpatched installs forever https://keymint.dev/docs/topics/offline-key ("Blocking the key online doesn't revoke a file already issued") | Accept for lifetime keys (refund policy: manual goodwill refunds, key notionally void); deny-list in future app versions cuts casual reuse |
| Leaked signing key | Attacker mints valid keys | Rotate `kid`/pubkey in next release; reissue to real buyers (maintainer keeps sales ledger outside app) |

**Bottom line:** signed keys stop *forgery* perfectly and *sharing/patching* barely. Revenue model must assume 20–50% leakage `[speculation]` and still work — ₹1,499 lifetime with low price point does; a ₹4,999 "premium" local tier would not.

---

## 6. Paywall UX pattern (trust-first)

**When to ask — after value, in context, never at onboarding:**
1. PDF import: user picks statement → app parses → shows "312 transactions found" preview → *Save import* is the Pro moment (preview is free, data is theirs to inspect).
2. Insights: anomaly/forecast computed and shown free the first few times; gate is on *history depth + alert automation*, priced while looking at a real insight about their money.
3. Rules depth: free 1-tap teach-rule always; gate appears when user reaches for a second condition type.
4. Sync (future): gate at "turn on sync on a second device / cloud backup" moment in Settings→About (v1.0.1 support section is the natural home — license entry + restore + buy live there, one place).

**Pattern — Cashew's, improved:** limit-hit sheet with one plain button: **"Continue with Pro"** and **"Continue free"** (dismisses, feature stays usable at free allowance) https://productivity-apps.com/apps/cashew . No greyed-out fake buttons, no forced wait, no confirmshaming ("No, I hate saving money" — banned), no blurred hostage data (insights are shown, then priced — RevenueCat's own guidance: ask after the aha moment, let users dismiss to free content https://www.revenuecat.com/docs/playbooks/guides/freemium · https://www.revenuecat.com/blog/growth/paywall-placement `[secondary/consultancy — directional, not kharcha evidence]`).

**Copy tone (drafts, maintainer to edit):**
- Headline: "Kharcha Pro" — sub: "The free app stays free. Pro adds PDF import and deeper insights, on this phone, for life."
- Price line: "₹1,499 once. No subscription, no account. Pay by UPI."
- Dismiss: "Continue free — your data and exports stay yours either way."
- After purchase: "Licensed to <email>. Thank you — this pays for bank-template updates." + key shown/pasted with copy button and email resend path.

**Trial shape:** usage-based teaser (first 3 PDF imports / insights history free) rather than time-boxed keys (forgeable, C2). Sync edition: server-enforced 30-day no-card trial (YNAB shape https://www.ynab.com/pricing).

**Explicitly rejected:** hard paywall at install (C3 — RevenueCat's 5× conversion https://www.revenuecat.com/blog/growth/subscription-app-trends-benchmarks-2026 is for store apps without a privacy brand; kharcha's sideloaded funnel has no store conversion to optimise and everything to lose), exit-interview guilt screens, renewal-price bait (Monefy's €34.99→€69.99 year-2 doubling is the anti-pattern https://bebudgettoday.com/en/monefy-review/), ads in free tier (zero-ad-SDK identity).

---

## 7. Pricing recommendation + conversion sanity

| SKU | India | Intl | Shape | Rationale |
|---|---|---|---|---|
| Kharcha Pro (Local) | **₹1,499 lifetime** (founding ₹999) | $24.99 ($19.99 founding) | One-time signed key | Cashew $19.99 lifetime anchor; Bluecoins/Realbyte one-time precedent; offline-enforceable (C2) |
| Kharcha Sync | **₹999/yr** (founding ₹599 yr-1), ₹149/mo | $19.99/yr | Subscription, server-enforced | Prior scout anchor; validated by Fold/Nummo ₹999/yr India anchors https://fold.money/faq |
| **Pro Founder bundle** | **₹2,499 lifetime, capped 500** | $39.99 lifetime, capped | Both forever | Collapses SKUs (C1); ≈2.5× sync yr + Pro discount; cap bounds C6 liability |

Server cost per sync user `[estimate, prior scout §4.3]`: E2EE blobs ≪1 GB/user at free-tier supabase/likely-₹0 self-host; ~25 subs cover a $25/mo Pro tier. AI features are the only per-user variable cost that can break this — hence §4.3 default don't-build.

**Conversion sanity `[speculation throughout]`:** RevenueCat freemium median Day-35 download→paid ≈2.1% for *store* apps https://www.revenuecat.com/blog/growth/subscription-app-trends-benchmarks-2026 . Sideloaded kharcha has no store funnel, no search-install intent, and a privacy-niche audience — expect **0.2–1% of downloads, 1–3% of monthly actives expressing intent** `[speculation]`. At 10k downloads/yr: 20–100 lifetime Pro sales ≈ ₹30k–150k one-time, plus sync subs if shipped. At 50k: ₹1.5L–7.5L cumulative. This is side-income scale, not salary scale — which is precisely why lifetime (cash now, no renewal ops) beats subscription for the local tier for a solo maintainer, and why support load per SKU (C1) matters more than ARPU optimisation.

---

## 8. Interview questions for the maintainer (max 5, with recommended defaults)

1. **Licence first: does Pro-Local gating survive open-sourcing later?** → *Default: decide licence before writing gate code.* If AGPL/open wins, Pro-Local becomes tip-jar (Cashew/Actual shape) and only Sync subscription remains. Building Rust-side gating then open-sourcing wastes the effort and creates a fork-with-gate-removed instantly.
2. **One Founder bundle (₹2,499 lifetime, capped) vs two SKUs (₹1,499 local + ₹999/yr sync) at launch?** → *Default: bundle only until cap closes* (C1). Two SKUs = two keys, two restore flows, "which do I need?" support mail forever.
3. **Is a free account cap acceptable (e.g. 8 accounts, then Pro), or does kharcha promise unlimited everything free?** → *Default: no account cap on capture/ledger; caps only on Pro-Local frills (rules depth, dashboards).* PocketSmith-style 2-account free tier is the cautionary tale for a wedge product.
4. **PDF import as the Pro-Local headline — yes, given v1.1 decision 8 already defers it and per-bank PDF support is a forever tail?** → *Default: yes, but ship Pro-Local first with insights+rules (low effort), add PDF as the v1.2 headline that justifies the key.* Selling a key for a deferred feature = refund queue.
5. **Red line re-confirm (extends prior scout Q5): is "export + backup + wipe + inbox never gated" permanent, even though Bluecoins/Rocket gate export profitably?** → *Default: permanent.* This is the sentence that makes the sync ask and the Founder price credible. If "maybe gate export later" is the answer, re-run this report's C4 — the tier design changes materially.

---

### Sources index (primary first)

Vendor pricing/help: [Monarch](https://monarch.com/pricing) · [YNAB](https://www.ynab.com/pricing) · [Copilot](https://copilot.money) · [Rocket Money cost](https://help.rocketmoney.com/en/articles/2217739-how-much-does-rocket-money-cost) · [Rocket Premium features](https://help.rocketmoney.com/en/articles/2677184-premium-membership-features) · [Rocket Premium+](https://help.rocketmoney.com/en/articles/16802386-introduction-to-premium) · [Cleo pricing](https://web.meetcleo.com/products/pricing) · [PocketSmith pricing](https://www.pocketsmith.com/pricing) · [PocketSmith plans](https://learn.pocketsmith.com/billing--plans/6a6X8SseDCPiP5Hj7PkZEi/billing--plans/6a6X8SseDBEWR46EbZLaoz) · [Bluecoins Premium](https://www.bluecoinsapp.com/settings/premium/) · [Fold FAQ](https://fold.money/faq) · [Cashew FAQ](https://cashewapp.web.app/faq.html) · [Realbyte one-time](https://help.realbyteapps.com/hc/en-us/articles/10669850586649-Is-the-paid-app-an-one-time-payment-or-a-subscription-service) · [Monefy help](https://www.monefy.com/help-center) · [Actual install](https://actualbudget.org/docs/install/) · [ET Money relaunch](https://www.etmoney.com/learn/product-updates/reimagining-et-money) · [FinArt](https://www.finart.app/) · [Axio](https://www.axio.co.in/) · [Moneyview](https://moneyview.in/)

Payments/licensing: [Razorpay pricing](https://razorpay.com/pricing) · [Razorpay fees explained](https://razorpay.com/blog/razorpay-payment-gateway-pricing-explained) · [Paddle pricing](https://www.paddle.com/pricing) · [Paddle vs Lemon Squeezy](https://www.paddle.com/compare/lemon-squeezy) · [UPI deep-link limits](https://dev.to/srvmhptr/how-upi-deep-links-work-upipay-build-a-payment-link-and-qr-code-without-a-payment-gateway-g8m) · [UPI verification](https://paymentsetu.com/blog/upi-deep-link-parameters-explained) · [SunLicense offline](https://docs.sunlicense.com/guide/offline-licenses) · [Cryptolens offline](https://help.cryptolens.io/examples/offline-verification) · [Keymint offline](https://keymint.dev/docs/topics/offline-key)

Paywall/conversion (secondary): [RevenueCat 2026 benchmarks](https://www.revenuecat.com/blog/growth/subscription-app-trends-benchmarks-2026) · [RevenueCat freemium](https://www.revenuecat.com/docs/playbooks/guides/freemium) · [Monefy review Dec 2026](https://bebudgettoday.com/en/monefy-review/) · [Cashew review](https://productivity-apps.com/apps/cashew) · [Churn review analysis](https://www.cashjot.com/blog/why-budgeting-apps-fail) · [2,030-review retention analysis](https://pace.money/blog/why-personal-finance-apps-fail-user-retention)

**Gaps flagged:** ET Money Genius/import-fee and Realbyte India ₹ figures are secondary-sourced (verify in-app before public quote); Monefy/Bluecoins exact prices are in-app only; kharcha download/active base unknown (all revenue maths scenario-based); Razorpay 0% intro terms + Paddle UPI-Autopay live status need signup-time verification; GST posture (prior scout flag) unresolved; security-copy review of the signed-key verifier (Rust) not yet done — required before any paid launch.
