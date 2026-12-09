# Deep-scout: network placement, monetization & migration for kharcha

**Date:** 2026-12-09 · **Mode:** research only, no code edited · **Scope:** if `INTERNET` is ever added, where it lives and how it pays

> Speculation is marked `[speculation]`. Load-bearing external claims carry URLs. Prices checked against vendor pages as indexed Dec 2026.

---

## 1. Verdict (read this first)

**Winner: (A′) — same-repo, same-`applicationId`, two build editions/flavors: `offline` (default, today) and `sync`** — implemented as Expo build profiles + a dynamic `app.config.*` + flavor-specific manifest merges, *not* as a duplicated codebase and *not* as `.sync`-suffixed applicationIds.

**Runner-up: (C) opt-in network inside the main app** — wins only if sync becomes the majority experience (see §9).

**Rejected: (B) separate repo/app `kharcha-sync`** — wins only if a regulated entity (Account Aggregator/FIU), a second brand/listing, or a sale/spin-out ever forces separation (§9).

| Criterion | A′ flavor, same appId | B separate app | C opt-in in main app |
|---|---|---|---|
| Upgrade path offline→sync | **In-place APK update, SQLite + grants preserved** (same appId + same signing cert + ≥versionCode) [^1] | Uninstall+reinstall, data wiped unless export/import bridge built [^1] | In-place (trivially) |
| Trust claim "zero network" | **Provable in offline APK**: merged manifest has no `INTERNET` (must actively remove it — §2.1) | Provable for main app, but two icons confuse which is live | Unprovable: every install carries `INTERNET` permission whether used or not |
| Play Data Safety | One form per package [^2]; offline flavor can truthfully answer "no data collected" only if that flavor is what's listed — sideloaded today, so moot until a Play listing | Two forms, two reputations | One form; must declare Financial info collected — contaminates the privacy identity for all users |
| Code sharing (parser/store) | Total: one `app/`, one `src/store`, one Rust core via UniFFI | Duplication/drift or a published package + version-lockstep burden | Total |
| Update cadence | One release train, two artifacts from one tag | Two trains, doubled QA/release notes | One artifact |
| Solo-dev load | **Low**: `APP_VARIANT` env → config branches; CI builds both profiles | **Highest**: second app identity, signing, release, support surface | Lowest code, highest trust/review cost |
| Monetization | License gate compiled into `sync` edition; `offline` stays free forever (§5) | Can price independently, but users must migrate apps to pay |_feature-flag paywall inside one binary — easiest to pirate/reverse, and free users carry the code |

[^1]: Android Developers, *How app updates work*: update accepted iff same applicationId, same signing cert, versionCode ≥ installed; otherwise "user must first uninstall … which erases all app data." https://developer.android.com/google/play/app-updates
[^2]: Play Data safety is per package name and covers every live version/SDK: https://support.google.com/googleplay/android-developer/answer/10787469 · https://developer.android.com/privacy-and-security/declare-data-use

### Why A′ beats the textbook "flavor" recipe

The standard Expo multi-variant recipe gives each variant a **unique** applicationId so dev/prod coexist side-by-side [^3]. That is exactly wrong here: a `.sync` suffix makes `kharcha-sync` a *different app* on-device — the B disadvantages (uninstall, data loss, second icon, competing notification listeners) with none of B's separation benefits.

A′ instead: **one** `applicationId` (`com.akashpriyadarshii.kharcha`, already in `app.json:23` / `android/app/build.gradle:92`), one signing key (already configured, `plugins/withReleaseSigning`), and editions distinguished by (a) env var `KHARCHA_EDITION=offline|sync` set per EAS profile, (b) a config plugin / flavor manifest that adds or *removes* `INTERNET`, (c) a compile-time JS/native feature flag gating the sync module. Expo's variant docs support both paths — dynamic `app.config.js` driven by `APP_VARIANT` env in `eas.json`, or Gradle `productFlavors` with explicit `gradleCommand` per profile [^3]; for kharcha (committed `android/` tree, not pure CNG) the Gradle-flavor + config-plugin hybrid is the lower-risk route (§7).

[^3]: Expo, *Install app variants on the same device* / *Configure multiple app variants*: https://docs.expo.dev/build-reference/variants · https://docs.expo.dev/tutorial/eas/multiple-app-variants

---

## 2. Repo ground truth (verified on disk, 2026-12-09)

- Expo SDK ~58, RN 0.88, single package `com.akashpriyadarshii.kharcha`, `allowBackup:false`, sideloaded GitHub-release APK (arm64-v8a), proprietary license (`README.md:111-114`), Rust parser core in sibling `kharcha-core` consumed as `libkharcha_core.so` via UniFFI (`ARCHITECTURE.md:12`). No `eas.json` present.
- Capture is permission-heavy already: `READ_SMS`+`RECEIVE_SMS`+boot+notification-listener (`modules/kharcha-engine/android/src/main/AndroidManifest.xml:8-13`), with prominent-disclosure copy in onboarding/settings.

### 2.1 ⚠️ Load-bearing discrepancy: today's APK probably already declares INTERNET

`android/app/src/main/AndroidManifest.xml:2` (Expo template) contains `<uses-permission android:name="android.permission.INTERNET"/>`. Unless a release-manifest step strips it, **the shipped binary's permission list is not zero-network** — only its *code* is. Anyone auditing with `aapt dump permissions` sees `INTERNET`. This must be verified against the actual release APK's merged manifest (Phase 0, §8) before repeating the "zero network permission" claim publicly. Ironically this strengthens A′: the offline edition should explicitly remove `INTERNET` (+ `ACCESS_NETWORK_STATE`, framing libraries) via manifest-merger `tools:node="remove"` in the offline flavor/config plugin, turning a marketing claim into a byte-level proof. It also means (C)'s marginal trust damage is smaller than assumed — the permission bit is arguably already spent — but the *dataflow* proof (no endpoints, no SDKs) is the asset worth protecting, and only A′/B keep it intact for free users.

---

## 3. How the giants actually do it — and what transfers to a solo India dev

| Player | Model (verified Dec 2026) | Lesson for kharcha |
|---|---|---|
| Monarch | Core **$99.99/yr**, Plus $199.99/yr, no free tier, 7-day trial w/ card https://monarch.com/pricing | US willingness-to-pay for *account-connected* aggregation ≈ $100/yr |
| Copilot Money | $95/yr listed (Oct 2026), since raised to $109 limited-time ($119 list)/$18mo https://copilot.money | Same cluster; Apple-only still viable at that price |
| YNAB | **$109/yr** or $14.99/mo, 34-day no-card trial, household sharing incl. https://www.ynab.com/pricing | Sync is *the* paid feature; method/content around it justifies price |
| Rocket Money | Free tier; Premium pay-what-you-want $7–14/mo; Premium+ $15/mo; bill-negotiation success fees historically 35–60% of first-year savings https://www.rocketmoney.com | Free tier is a *lead-gen for paid chores* (cancel/negotiate), not sync giveaway |
| Actual Budget | Free/local-first; **optional E2EE sync to your own/self-hosted server**; hosted option ~$4/mo via third party `[speculation: secondary guide]` https://actualbudget.org/docs/getting-started/sync | The direct precedent: E2EE + self-host escape hatch neutralizes trust objection |
| ET Money / Jupiter / Fi / Axio (India) | Free PFM front-end; revenue = lending distribution, co-branded cards, NBFC partnerships (Jupiter: Amica/Kisetsu Saison, DLA/LSP via RBI-registered NBFCs; Axio = itself an RBI NBFC, BNPL/loans) https://jupiter.money · https://www.axio.co.in/faq | **Trap kharcha must refuse:** the tracker is customer-acquisition for credit. Fi's lending-led growth ended in layoffs/runway stress (Inc42, Jul 2025) https://inc42.com/features/after-raising-137-mn-neobank-fi-money-battles-existential-crisis — and it requires regulated partners, KYC, lending compliance. Structurally out for a solo maintainer (§6.3). |

**Continuity expectation `[speculation, well-grounded]`:** Google/Apple ecosystems train users to expect "sign in anywhere, data follows" (iCloud/Google account, Monarch/Copilot web apps). Kharcha's counter-position — *no account at all* — is a premium niche (privacy-first users who chose Actual/YNAB-import), not the mainstream default. Do not chase mainstream continuity with bank connections; sell *private* continuity (multi-device + backup) to the niche that already distrusts account-based apps. On-device AI vs cloud AI points the same way: deterministic Rust parsing is already the on-device story; cloud AI would add per-query cost + plaintext egress for zero core benefit. Keep AI (if any) on-device or absent.

---

## 4. Architecture sketch for the `sync` edition

### 4.1 Flavor/module split (inside the one repo)

```
kharcha/
  app/, src/            ← shared UI + zustand store (both editions)
  modules/kharcha-engine ← shared Kotlin capture/Rust bridge (both editions)
  src/sync/             ← NEW, sync edition only: client, crypto, queue
  server/  (repo subdir)← NEW tiny relay: auth verify + blob store API  [no ledger logic]
  app.config.ts         ← dynamic: KHARCHA_EDITION branches (name/icon unchanged)
  eas.json              ← NEW profiles: offline / sync (+ gradleCommand if flavors used)
  plugins/withKharchaEdition.js ← adds INTERNET+sync deps for sync; REMOVES INTERNET for offline
```

- **Shared core reuse is free:** the Rust core stays network-free in both editions; sync operates on the exported ledger (transactions are already paise-integers with `content_hash` dedup — `ARCHITECTURE.md:11`), never on raw SMS. SMS text never leaves the phone even in the sync edition. State this in the privacy copy; it bounds the blast radius.
- **Versioning rule:** one monotonic versionCode sequence across both editions (e.g. offline 1.0.2 = vc 3, sync 1.0.2 = vc 4, offline 1.0.3 = vc 5…). Version *names* can match; versionCodes must never collide or regress, or in-place upgrades between editions break.
- **Downgrade path:** sync→offline upgrade is just an offline APK over a sync install (same appId/cert, higher vc). Sync data stays local; the offline build must ignore (not crash on) sync metadata. Test this direction explicitly — it's the "I stopped paying, keep my data" guarantee that makes the paywall ethical and sellable.

### 4.2 E2EE sync shape (server never sees plaintext)

Modeled on Actual Budget's proven design: key derived from a user-held secret, server stores only ciphertext + a key-check blob https://actualbudget.org/docs/getting-started/sync

1. **Account ≠ data key.** Server account (email + OTP/magic link, or anonymous device account upgraded later) proves *entitlement* (paid?) and *identity* (which blob bucket). It never holds the encryption key.
2. **Device-generated master key** (32-byte random, generated on first sync enablement, stored in `expo-secure-store` behind the same biometric gate the app already has). Ledger snapshots/deltas encrypted with XChaCha20-Poly1305 (or AES-256-GCM; either AEAD — secsync uses XChaCha20-Poly1305 for exactly this relay pattern https://github.com/nikgraf/secsync).
3. **New-device pairing:** existing device shows QR/short code → new device fetches wrapped master key. Plus a **recovery phrase** (BIP-39) the user writes down — the only recovery path if the phone dies. Actual's documented trade-off applies verbatim: *"if you forget your encryption password … you can never recover your data"* when no local copy exists — this must be in onboarding copy, not fine print.
4. **Conflict resolution — don't import a CRDT framework solo.** Kharcha's ledger is append-mostly with rare edits/deletes, and every row has a stable identity + `content_hash`. Shape: per-transaction records keyed by UUID, each carrying `updated_at` (hybrid logical clock) + `deleted_at` tombstones; merges = last-writer-wins per record, union of inserts. This is the standard "Syncable entity + LWW" pattern used by production E2EE sync designs https://github.com/B3nedikt/Tenshu/blob/master/docs/sync/design.md. A full CRDT (Automerge/Yjs) is over-engineering for a single-user ledger and adds a heavy dependency; tombstone LWW converges for one user across ≤3 devices `[engineering judgment]`. Manual-entry on two devices simultaneously for the same row is the only real conflict — LWW + undo toast (already a UI pattern in the app) covers it.
5. **Transport:** sync on app foreground + manual pull-to-sync; no background fetch promises (Android 15-era battery/background limits make this flaky anyway). Delta-then-snapshot: upload changed records; nightly `[speculation]` full encrypted snapshot as recovery anchor.
6. **Self-host escape hatch (Actual pattern):** advanced setting "use my own server URL" pointing at the same tiny relay API. Costs ~nothing to support (client already speaks HTTP to a configurable base URL), converts the harshest privacy critics into advocates, and is your structural answer to "why should I trust your server with finance data?" — *"you needn't."*

### 4.3 Server stack: ₹0 → paid

Server is a **blind relay**: auth check + encrypted-blob CRUD + entitlement flag. No Postgres ledger schema needed — blobs in object storage keyed by user UUID. That choice is what keeps costs near zero:

| Scale | Blob maths `[estimate]` | Supabase (verified pricing https://supabase.com/pricing) | Firebase (verified https://firebase.google.com/pricing) | Self-host VPS |
|---|---|---|---|---|
| 100 users | ~100 × ≤1 MB snapshot + deltas ≪ 5 GB egress, <500 MB DB | **₹0 free tier**: 50k MAU, 5 GB egress, 1 GB storage, 500 MB DB — fits years | ₹0 Spark for auth/firestore, but Cloud Storage needs Blaze since Feb 2026 (2nd-party reports) — friction | ₹0–400/mo (Hetzner/Contabo-class 1 vCPU) |
| 1,000 users | ~1 GB storage, ~10–30 GB/mo egress if daily full snapshots sync *[estimate — delta sync cuts this ~10×]* | Still free if deltas; storage 1 GB is the binding cap | Blaze pennies–low $/mo at this scale | ₹400/mo flat |
| 10,000 users | ~10 GB storage, egress-bound | **Pro $25/mo** (₹~2,100): 100k MAU, 100 GB storage, 250 GB egress incl. [^4] | Usage-metered; egress $0.09–0.20/GB → $10–40/mo *[estimate]* | ₹400–900/mo (bigger disk/bandwidth) |

[^4]: Supabase pricing page (Dec 2026): Free = 50,000 MAU / 5 GB egress / 1 GB storage / 500 MB DB, paused after 1 wk inactivity; Pro from $25/mo incl. 100k MAU then $0.00325/MAU, 100 GB storage, 250 GB egress. https://supabase.com/pricing

**Recommendation:** Supabase *Storage + Auth only* to start (skip its Postgres entirely — fewer moving parts, RLS-on-buckets is the whole security model), region pinned as close to India as available *[verify current region list at build time]*, hard spend-cap on, Pro only when storage/egress actually binds. Firebase is the runner-up; its Spark→Blaze cliff (Cloud Storage/Functions gated) and per-operation metering make an idle-but-growing finance backend's bill less predictable than Supabase's flat Pro. Self-host is the ₹0-forever fallback and the CERT-In-friendly option (§6.1) but makes the solo dev the on-call DBA — only adopt if self-host demand materializes.

**Real cost driver is not infra** — it's entitlement/payment webhooks + support + compliance (§5, §6). Budget maintainer-hours, not server rupees.

---

## 5. Revenue: what actually works for a sideloaded solo India app

### 5.1 Recommendation: paid sync subscription, free offline forever, INR-first

| Element | Recommendation | Rationale / evidence |
|---|---|---|
| What’s paid | **Sync only** (multi-device + encrypted cloud backup). Capture, ledger, insights, split, export stay free in both editions | Mirrors Actual/YNAB: sync is the seenee paid feature; gating core capture would betray the product |
| Price (India) | **₹999/yr list, ₹149/mo; founding ₹599 first year `[speculation on willingness-to-pay]`** | US cluster is $95–119/yr (₹8,000–10,000) https://monarch.com/pricing · https://www.ynab.com/pricing — untranslatable to India solo-app reality; ₹999 ≈ 1–2 streaming subs, clears Razorpay fixed friction, ≈ $12/yr → at 10k MAU Supabase Pro ($300/yr) needs only ~25 subscribers to break even on infra |
| Lifetime unlock | Offer **₹2,499 one-time "lifetime sync"** for founders, capped cohort | Converts UPI-preferring users who hate subscriptions; price ≈ 2.5 yrs of subscription so you don't lose; *never* sell unlimited lifetime cheaply — server costs recur forever |
| Free trial | 30 days of sync, no card | YNAB's 34-day no-card trial is the proven pattern https://www.ynab.com/pricing; UPI AutoPay mandate friction makes card-upfront trials in India hostile |
| Donations | GitHub Sponsors / Buy-Me-a-Coffee link as a *thank-you rail*, never the plan | Reality check: a BMC page converted 1/4,206 visits (0.02%) in a documented indie case https://www.indiehackers.com/post/1-4206-conversion-rate-on-buy-me-a-coffee-1ed21a2288; mid-size OSS maintainers report $100–500/mo only at large audiences, stars don't sell themselves https://ttlab.hopto.org/blog/culture/2026-05-14-oss-funding-2026-github-sponsors-open-collective-polar-tidelift-ko-fi-developer-sponsorship-deep-dive ; kharcha is proprietary/closed → even weaker sponsor logic. Donations are a tip jar (₹5–20k/yr plausible at 10k users `[speculation]`), not revenue |

### 5.2 Sanity maths `[speculation throughout — no kharcha download base is public in-repo]`

Assume 2% free→paid conversion (common freemium band 1–3%):

| Downloads | Paying @2% | Gross @₹999/yr | Razorpay 2%+GST on fee ≈2.36% eff. | Server | Net before your time |
|---|---|---|---|---|---|
| 1,000 | 20 | ₹20k/yr | −₹0.5k | ₹0 (free tier) | ~₹19k/yr — hobby money, fine |
| 10,000 | 200 | ₹2.0L/yr | −₹4.7k | ₹0 → $300/yr Pro at scale | ~₹1.7L/yr — meaningful side income |
| 50,000 | 1,000 | ₹10L/yr | −₹24k | $300/yr | ~₹9.5L/yr — real, but support/compliance load is now a job |

At 5% conversion multiply roughly ×2.5. The model works *because* E2EE-blob infra is ~₹0–25k/yr; it fails only if you add bank-connect/AI/cloud-plaintext features whose costs scale per user.

### 5.3 Payment rails without Play Billing (sideloaded ⇒ no Play Billing cut, no Play entitlement API)

- **Razorpay (India-first):** 2% platform fee + 18% GST on the fee (=2.36% effective; UPI bank MDR is ₹0 but Razorpay's platform fee still applies), ₹0 setup/AMC, Subscriptions product at +~1% https://razorpay.com/pricing · https://razorpay.com/blog/razorpay-payment-gateway-pricing-explained. On ₹999: keep ≈ ₹975. UPI AutoPay mandates handle renewal/churn retries. Razorpay also advertises 0% platform fee for new merchants (first ₹5L GMV/90 days, as indexed) — verify at signup.
- **Paddle (global, Merchant-of-Record):** 5% + $0.50/txn all-in incl. global tax/VAT https://www.paddle.com/pricing. On a $12/yr plan the $0.50 fixed fee + 5% ≈ 9% — acceptable for non-India buyers, painful at ₹999 (keep ≈ ₹905). MoR removes your global tax-compliance burden `[judgment]`. Paddle has added UPI/UPI-AutoPay for India sellers per secondary reporting — verify live enablement before relying on it.
- **Lemon Squeezy:** 5%+$0.50 headline but **no new sellers; existing stores stop Mar 31 2027** (Stripe-acquired wind-down, per Paddle's comparison) https://www.paddle.com/compare/lemon-squeezy — **do not build on it**.
- **Raw UPI deep-link (`upi://pay`):** zero fee, but you get no reliable entitlement signal (user can screenshot-claim; async confirmation needs a PSP callback anyway) → use only as a donation rail, never as the sync entitlement gate. Sync entitlement must come from a server-verified webhook (Razorpay/Paddle) issuing a signed entitlement token the `sync` build checks. Budget for webhook/retry/refund edge cases — this, not the gateway fee, is the solo-dev time sink.

⚠️ **GST/tax note:** selling digital services in India attracts GST registration/input-credit and invoicing duties once thresholds cross; a MoR (Paddle) offloads *foreign* tax, not Indian GST on Indian sales. Get a CA hour before first paid launch `[flagged gap — not researched to advice standard]`.

---

## 6. Regulation & platform gravity

### 6.1 India: DPDP Act 2023 + DPDP Rules 2025 + CERT-In

- The moment kharcha operates a server holding account emails + ciphertext blobs for Indian users, it is a **Data Fiduciary** (determines purpose/means, DPDP s.2(i)) with s.8 duties that cannot be contracted away to Supabase: valid processor contracts, reasonable security safeguards (encryption, access control, logging — Rule 6), notice/consent, grievance redressal with ≤90-day published timelines, breach intimation *without delay* to affected users + detailed report to the Board within 72h (Rule 7) https://www.dpdpa.in/dpdpa_rules_2025/dpdpa_rules_english_2.pdf · https://taxmann.com/post/blog/obligations-of-data-fiduciaries-under-dpdp-act
- **Timeline:** DPDP Rules notified 13 Nov 2025; core fiduciary obligations (Rules 3, 5–16) commence ~**13 May 2027** (18 months) https://lexcomply.com/feeds/dpdp-rules-compliance-requirements. Penalties sit in the Act's Schedule (up to ₹250 cr for s.8(5) security failures — headline-max, not expected value for a solo dev, but the *duties* are real from day one of operating the server).
- **Retention floor:** Rule 6/8 — keep personal data + processing logs ≥1 year for security purposes, then erase https://dpdp.myndsolution.com/wiki/guides/data-fiduciary-obligations-checklist. Note the tension with "delete my blob now" UX: account deletion must erase the blob; *logs* (hashed, non-content) ride the 1-year floor. Design the two data classes separately from the start.
- **CERT-In directions (28 Apr 2022, in force now):** covered entities report listed incidents within **6 hours**, sync clocks to NIC/NPL, keep ICT logs **180 days within Indian jurisdiction**; applicable to "service providers, intermediaries, data centres, body corporate" https://indusdesk.com/meity/cert-in-directions · https://www.ahuva.in/resources/cert-in-directions-2022-incident-reporting-log-retention/. Whether a one-person blob relay is squarely "covered" is a counsel question `[gap]`, but the cheap-compliance posture is: India-region storage for logs, 180-day rolling log retention, 6-hour incident runbook (even if the runbook is "email users + rotate keys + postmortem"). This is another nudge toward an India-region/self-hosted relay over a distant free-tier region.
- **E2EE mitigates, doesn't exempt:** ciphertext the server cannot read lowers breach *harm* (and possibly notification scope — counsel call), but account identifiers, IPs, and entitlement records are still personal data. Market honestly: "server stores only encrypted blobs it cannot read" — never "we hold no data, DPDP doesn't apply."

### 6.2 Play / Android platform (kharcha is sideloaded today — but gravity is increasing)

- **Data Safety form:** per package; "collected" = sent off-device (incl. by SDKs). Data processed only on-device needs no declaration; genuinely end-to-end-encrypted data that no third party can read sits in a greyer zone — the safe play is to **declare** Financial info (purchase history/other) + Personal info (email/user ID) as collected-optional for `sync`, encrypted in transit, with a working deletion path https://support.google.com/googleplay/android-developer/answer/10787469 · https://developer.android.com/privacy-and-security/declare-data-use. If kharcha ever lists on Play, the offline flavor and sync flavor *cannot* both hide behind one form unless one appId — another point for A′ (single listing choice: list the offline build, distribute sync via sideload/website — or vice versa; decide at listing time, §9 Q2).
- **SMS permission is the existential one:** Play policy restricts the SMS group to apps actively registered as default SMS/Phone/Assistant handler, with narrow declared exceptions (incl. SMS-based financial transactions) subject to a Permissions Declaration Form + review; non-qualifying apps *may not declare the permissions in the manifest at all* https://support.google.com/googleplay/android-developer/answer/10208820. Sideloading bypasses Play review — kharcha's current model depends on that. But OS-level gravity is tightening regardless of store: Android 15 CDD mandates **Restricted Settings** for sideloaded apps covering notification-listener and SMS runtime permissions (manual per-app allowance still possible) https://source.android.com/docs/compatibility/15/android-15-cdd; Android 15 also redacts OTP content from notifications for "untrusted" listeners https://developer.android.com/about/versions/15/behavior-changes-all. And Google's **developer verification** (apps must be registered by verified developers to install on certified devices; rolling out Sep 2026 in BR/ID/SG/TH, global 2027, with an "advanced flow" for unverified sideloads) https://android-developers.googleblog.com/2025/08/elevating-android-security.html will add friction to *every* sideloaded install. **Implication:** keep the capture value-prop robust to restricted-settings UX (already partially handled — `STATE.md` capture-hardening), keep the developer-verification registration done early, and treat "Play listing with SMS exception" as a *contingency with a real rejection risk*, not a plan.
- **Play Protect** scans sideloaded apps too and now shows "hasn't seen this developer" warnings for uncommon apps https://developers.google.com/android/play-protect/warning-dev-guidance — reputation is earned per signing identity; A′ keeps one identity accumulating trust, B splits it.

### 6.3 Structurally out for a solo maintainer (flagged, not scheduled)

- **Account Aggregator / FIU:** to consume bank data via AA rails you must be an FIU — which requires being registered/regulated by RBI/SEBI/IRDAI/PFRDA first, implementing ReBIT specs, sandbox testing, and Sahamati certification https://sahamati.org.in/financial-information-user-fiu. Becoming an NBFC-AA itself needs ₹2 crore net-owned-funds + restricted-business conditions under RBI's 2025 Directions https://treelife.in/fintech/nbfc-account-aggregator-licence. **Out.** AA is a *regulated-entity* path; kharcha's SMS/notification capture, for all its platform friction, needs no licence. Revisit only via partnership with an already-licensed FIU/AA (rev-share diligence burden still > solo bandwidth `[judgment]`).
- **Lending/ads cross-subsidy (Axio/ET/Jupiter pattern):** requires NBFC partners, DLA/LSP compliance, ad SDKs (which would detonate the privacy identity + Data Safety), and KYC apparatus. **Out** (§3). The moment kharcha earns per signed loan, the tracker is the product being sold.
- **Bank login / credential aggregation (Plaid-style) in India:** no equivalent open retail banking API for a solo dev; AA is the sanctioned rail and it's gated as above. **Out.**

---

## 7. Expo/EAS mechanics for A′ (no duplicated app.json)

kharcha today: static `app.json`, committed `android/`, release signing via local `plugins/withReleaseSigning`, no `eas.json`. Minimal-churn path:

1. Convert to **`app.config.ts`** (dynamic). Branch on `process.env.KHARCHA_EDITION`:
   - `offline`: no sync plugin, no network permission (plugin explicitly strips `INTERNET`/`ACCESS_NETWORK_STATE`), filename/label suffix none.
   - `sync`: `withKharchaSync` plugin adds `INTERNET` + the sync native additions; JS bundle includes `src/sync`.
   - **Same** `package`/`bundleIdentifier` in both branches — deliberately deviating from Expo's side-by-side variant recipe [^3].
2. **`eas.json`** profiles `offline`/`sync` differing only in `env.KHARCHA_EDITION` + `distribution:"internal"` (sideload) *[verify EAS-build vs local-Gradle choice against existing release workflow — kharcha currently builds locally; EAS profiles can also simply document the env contract for local builds via `expo run:android` with env set]*. Expo supports profile `extends` for shared settings https://docs.expo.dev/build/eas-json.
3. If Gradle flavors are preferred over plugins for the manifest split: `productFlavors { offline { dimension "edition" } sync { dimension "edition" } }` with **no `applicationIdSuffix`** anywhere (EAS tooling only reliably detects explicit `applicationId`, and suffixes break the in-place upgrade anyway) + flavor manifests under `android/app/src/<flavor>/`, selected per profile via `gradleCommand: ":app:assembleSyncRelease"` per Expo's variant docs [^3]. Pick **one** mechanism (plugin *or* flavors) — not both.
4. **CI gate (the trust proof):** a script in both release paths that dumps the merged manifest of the offline artifact and fails the build if `INTERNET` (or any network-feature permission) appears, and fails the sync build if the endpoint allowlist differs. Print the offline permission list in release notes. This converts §2.1's liability into the headline feature.

---

## 8. Migration sequence from today (no-regret moves first)

**Phase 0 — now, zero network (do regardless of sync decision)**
1. Audit the *shipped* APK merged manifest; strip template `INTERNET` from the offline build (plugin `tools:node="remove"`), verify with `aapt`. Fix the claim to match the bytes.
2. Complete Android developer-verification registration for the existing signing identity (ahead of global enforcement) https://developer.android.com/blog/posts/android-developer-verification-rolling-out-to-all-developers-on-play-console-and-android-developer-console.
3. Keep every ledger row sync-ready: stable UUIDs, `updated_at`, tombstone-capable deletes, `content_hash` retained (mostly true today — close gaps now while it's free).
4. Publish the export story loudly (JSON/CSV already exist) — portability is the trust bridge to any future sync ask.

**Phase 1 — demand probe (still no server)**
5. In-app + site: "Would you pay ₹999/yr for encrypted multi-device sync?" with a notify-me email capture *[speculation: expect 5–15% click-interest, 1–3% pay]*. Ship the **self-host/BYOS spec** (Actual-style) as a doc — costs a weekend, creates the trust narrative before any code.
6. Decide Q1–Q5 (§10). Kill criteria: <1% of active users on waitlist after a release cycle → stay offline, revisit yearly.

**Phase 2 — build `sync` edition (A′)**
7. `app.config.ts` + `eas.json` editions, CI manifest gate, unified versionCode policy.
8. `src/sync`: key generation (SecureStore+biometric), QR pairing, BIP-39 recovery onboarding with explicit unrecoverable-loss copy, LWW record merge with tombstones, foreground sync.
9. Relay: Supabase (Auth+Storage, RLS, spend cap) *or* single-binary self-host relay — implement against a base-URL config so both work; India-region logs, 180-day retention, deletion endpoint.
10. Entitlement: Razorpay Subscriptions (UPI AutoPay) + Paddle for ex-India; webhook-verified signed entitlement with offline grace period (e.g. 30 days past expiry still syncs read-only `[judgment]`) so a payment outage never bricks a user's data access.

**Phase 3 — launch & harden**
11. Founding cohort pricing (₹599 yr-1 / ₹2,499 lifetime cap), downgrade-to-offline tested, restore-from-phrase drill documented, DPDP notice/consent + grievance page live *before* collecting the first email, breach runbook written (6h CERT-In / 72h DPDP clocks).
12. Features ship to **both editions same day** by default; only sync-*transport* is exclusive. (If a feature needs network — e.g. cloud AI — it waits or is rejected; never let the offline edition rot, or A′ collapses into B with extra steps.)

---

## 9. Explicit rejects

| Rejected | Reason |
|---|---|
| **(B) Separate `kharcha-sync` app/repo** | Different appId ⇒ uninstall-wipe upgrade path [^1], second icon, two notification-listeners competing for the same UPI alerts (dedup lives in one SQLite tonight; two apps = two ledgers), doubled release/QA/signing-trust surface for one maintainer, store/parser drift between repos. *Wins only if:* a licensed FIU/AA entity, separate Play listings/brands, or a spin-out/sale forces legal separation — none apply to a solo sideloaded app today. |
| **(C) Opt-in network in the main (only) app — *for now*** | Every free user carries `INTERNET` + sync code; the "zero network" identity becomes unverifiable; one Data Safety declaration covers everyone; any future network regression/bug hits 100% of installs. *Wins if:* sync demand proves >~50% of actives (offline becomes the niche), or a Play listing strategy needs a single artifact. Revisit at that trigger — migrating A′→C later is easy (drop the offline profile), migrating C→A′ after users' trust is spent is not. |
| **Plaintext server sync / Supabase-Postgres ledger** | Server breach = readable finance history for every user; DPDP harm maximal; contradicts the entire brand. E2EE blobs-only is the only acceptable shape (§4.2). |
| **CRDT framework (Automerge/Yjs/Loro) for v1 sync** | Single-user append-mostly ledger doesn't need it; adds dependency weight + merge-semantics surprises. Tombstone-LWW converges for this shape (§4.2). Revisit only for multi-user shared ledgers. |
| **Donations/Sponsors as the revenue plan** | 0.02%-class conversion evidence + closed-source penalty (§5.1). Tip jar yes, plan no. |
| **Lemon Squeezy as billing** | No new sellers; stores wind down Mar 2027 (§5.3). |
| **Ads, lending/credit cross-sell, data partnerships** | Requires ad SDKs/regulated partners/KYC (§6.3); inverts the product's reason to exist; Fi/Jupiter economics need scale and licences a solo dev shouldn't carry. |
| **AA/FIU bank-data integration** | Regulated-entity gate: FSR registration + ReBIT/Sahamati certification (FIU) or ₹2 cr NOF (NBFC-AA) (§6.3). Partnership-only, later, if ever. |
| **Charging US-cluster prices ($95–109) in India** | Monarch/YNAB prices buy US bank aggregation; kharcha sells private sync. ₹999/yr anchor (§5.1) `[speculation]`. |

**Runner-up conditions, stated plainly:** choose **C** if Phase-1 probe shows majority demand or if you commit to a Play listing built around sync. Choose **B** only upon a regulatory/brand event (licensed entity, acquisition, second product line). Until a trigger fires, A′ dominates on every criterion in §1.

---

## 10. Interview questions for the maintainer (max 5, with recommended defaults)

1. **Is sync a "never again lose my ledger" backup, or true multi-device daily use?**
   → *Default: backup-first* — it justifies foreground/manual sync, LWW merges, and simpler UX; real-time multi-device can grow from it. (Changes §4.2 scope if answered "daily multi-device.")
2. **If kharcha ever lists on Google Play, which edition is the listing?**
   → *Default: list `offline`* (cleanest Data Safety + SMS-exception story), distribute `sync` via website sideload. (If the answer is "list sync," Play-policy work in §6.2 becomes Phase-1, not contingency.)
3. **Subscription ₹999/yr, lifetime ₹2,499 founder unlock, or both?**
   → *Default: both, lifetime capped to founding cohort* (§5.1). (Lifetime-only risks recurring server costs with no recurring revenue; subscription-only loses UPI-preferring payers.)
4. **Hosted-by-you relay, self-host-only (Actual model), or both at launch?**
   → *Default: both* — hosted for the 95%, BYOS URL setting for trust-critical users; the client speaks to a configurable base URL either way (near-zero marginal cost, outsized trust return).
5. **Red line check: is "server can never read transactions, SMS text never leaves the phone" a permanent product invariant — even if it permanently excludes bank-connect/AA features?**
   → *Default: yes, permanent.* (Saying yes forecloses §6.3 paths deliberately and makes the E2EE copy in §4.2 truthful forever. If the answer is "maybe bank sync later," placement flips: B's legal separation suddenly matters and this report's verdict should be re-run.)

---

### Sources index (primary first)

Play/Government/vendor: [app-updates](https://developer.android.com/google/play/app-updates) · [SMS/Call-Log policy](https://support.google.com/googleplay/android-developer/answer/10208820) · [Data Safety](https://support.google.com/googleplay/android-developer/answer/10787469) · [declare-data-use](https://developer.android.com/privacy-and-security/declare-data-use) · [Android 15 CDD restricted settings](https://source.android.com/docs/compatibility/15/android-15-cdd) · [developer verification](https://android-developers.googleblog.com/2025/08/elevating-android-security.html) · [DPDP Rules 2025 PDF](https://www.dpdpa.in/dpdpa_rules_2025/dpdpa_rules_english_2.pdf) · [RBI AA Directions](https://www.rbi.org.in/SCRIPTS/BS_ViewMasDirections.aspx?id=12936) · [Sahamati FIU](https://sahamati.org.in/financial-information-user-fiu) · [Supabase pricing](https://supabase.com/pricing) · [Firebase pricing](https://firebase.google.com/pricing) · [Razorpay pricing](https://razorpay.com/pricing) · [Paddle pricing](https://www.paddle.com/pricing) · [Monarch pricing](https://monarch.com/pricing) · [YNAB pricing](https://www.ynab.com/pricing)

Secondary/analysis: Inc42 on Fi https://inc42.com/features/after-raising-137-mn-neobank-fi-money-battles-existential-crisis · CERT-In summaries https://indusdesk.com/meity/cert-in-directions · IndieHackers BMC conversion https://www.indiehackers.com/post/1-4206-conversion-rate-on-buy-me-a-coffee-1ed21a2288 · Actual sync docs https://actualbudget.org/docs/getting-started/sync · Expo variants https://docs.expo.dev/build-reference/variants

**Gaps flagged, not papered over:** kharcha's download/active base (revenue maths is scenario-based); shipped-APK merged manifest (Phase 0 must verify §2.1 on the real artifact); Supabase India-region availability at build time; Razorpay new-merchant 0% offer terms at signup; GST registration posture for digital-service sales; whether CERT-In's "service provider" scope squarely covers a solo blob relay (counsel question); Paddle UPI-AutoPay live status.
