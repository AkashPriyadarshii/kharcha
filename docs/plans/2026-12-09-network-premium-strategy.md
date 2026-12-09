# Network + Premium Strategy — Two Editions, Free Core Forever

**Status:** DEEP-SCOUT RESEARCH (network + premium) + INTERVIEWS LOCKED · not implemented
**Date:** 2026-12-09
**Sources:** `docs/research/deep-scout-network.md`, `docs/research/deep-scout-premium.md` (full evidence + URLs there)
**Related:** `docs/plans/2026-12-09-v110-parser-review-inbox.md` (v1.1.0 correctness scope this builds on)

---

## 0. Load-bearing fact (verified on disk)

Today's APK is **not byte-level zero-network**: the Expo template declares `android.permission.INTERNET` in `android/app/src/main/AndroidManifest.xml:2`, and the merged release manifest contains it too (count=1). The app has zero network *code*, but the permission is present.

**Owner decision (2026-12-09): do NOT strip for now — accepted as-is.** Consequences to keep honest:
- Privacy copy must say "zero network code / data never leaves the device", not "no INTERNET permission", until Phase 0 happens
- The strip remains Phase 0 of the sync-edition migration (§6) — it must land before any `sync` edition ships, when the offline edition's manifest cleanliness becomes the trust proof for the free tier

## 1. Architecture verdict: one repo, one appId, two editions

| Option | Verdict |
|---|---|
| **A′ Same repo, same `applicationId`, editions `offline` / `sync`** | ✅ Chosen. EAS profiles + dynamic `app.config.ts` + `plugins/withKharchaEdition.js` add/remove `INTERNET` per edition. Same appId + signing = in-place upgrade path with SQLite/grants preserved; offline APK provably network-free |
| B Separate `kharcha-sync` app | ❌ Rejected: different appId = uninstall-wipe reinstall, second icon/reputation, double release load. Wins only on a licensed-entity/brand event |
| C Opt-in network in main app | Runner-up only. Destroys the core privacy identity for every user to serve sync users |

Mechanics that must hold:
- **One monotonic versionCode sequence across both editions** (names may match, codes never collide/regress)
- Shared UI/store/Rust core in both; sync code isolated in `src/sync/` (sync edition only); tiny blind relay under `server/` in-repo
- **Downgrade guarantee:** installing the offline APK over a sync install works and keeps local data — tested explicitly. This is what makes the paywall ethical

## 2. Sync architecture (when built, not before demand)

- **Blind relay:** Supabase Auth + Storage only to start (free tier fits 100–1k users; Pro $25/mo when storage binds). Server stores ciphertext blobs keyed by user UUID — no ledger schema, no plaintext, ever.
- **E2EE:** device-generated master key in SecureStore behind existing biometric gate; XChaCha20-Poly1305 (or AES-GCM) encrypted deltas/snapshots; QR pairing + BIP-39 recovery phrase (forget = unrecoverable, stated in onboarding, not fine print)
- **Merge:** per-record LWW + tombstones (no CRDT framework solo); SMS text never leaves the phone even in sync edition
- **BYOS escape hatch:** user-configurable server URL (Actual Budget pattern)
- **Regulation shaped in:** DPDP Act/Rules duties + CERT-In (180-day in-India logs, 6h incident reporting) from day one of any server. Account Aggregator/FIU paths rejected — they require a regulated entity.

## 3. Tier design (premium scout, competitor-verified)

**FREE CORE FOREVER — never gated, both editions, same day:**
SMS/notification capture, parsing, dedupe · ledger (unlimited history/accounts — no capture cap) · v1.1 Review inbox + confidence/balance flags · basic teach-from-correction + category suggester · Pulse, budgets, heatmap, basic recurring, bill-due reminders (in-app) · Split/UPI links · **CSV export/import, JSON backup/restore, wipe** · biometric lock · security/parser fixes

**NEVER-GATE red line (permanent, interview-locked):** export, backup/restore, delete/wipe, inbox actions, license restore, support access. ET Money's 2025 relaunch un-paywalling data access after backlash is the cautionary tale; Bluecoins gating export is the rejected pattern.

**PRO-LOCAL — offline unlock, lifetime only** (subscriptions are unenforceable offline: no revocation, clock rollback):
1. Advanced insights pack (anomaly flags, forecast, price-change history) — ships first
2. Deep custom rules (multi-condition), batch reclassify
3. Tax-year/FY reports (aggregates only, never "tax advice")
4. PDF statement import — **v1.2 headline**, after insights/rules prove the key (interview decision)
5. Limit lifts only where free tier is generous

**SYNC-PRO — future `sync` edition only:** E2EE multi-device sync + encrypted cloud backup (headline), hosted relay; BYOS transport free with Pro-Local.

## 4. Money

| SKU | Price | Notes |
|---|---|---|
| Sync subscription | **₹999/yr**, founding ₹599 `[speculation]` | India-real anchor: Fold Plus / Nummo Pro both ₹999/yr. US cluster ($95–119/yr) is a ceiling reference, not a target |
| Pro-Local | **₹1,499 lifetime** | One-time only (offline-enforceable shape) |
| Founder bundle | **₹2,499 lifetime, capped** | Launch shape (interview-locked): Pro-Local + future Sync included, single key/flow |

- Rails without Play Billing: Razorpay India (UPI AutoPay), Paddle ex-India (merchant of record); raw `upi://pay` = manual UTR-verified fallback only (no entitlement signal)
- Unlock: Ed25519-signed license keys verified fully offline (public key in app, private key maintainer-only), watermarked with buyer email, no device-binding at launch; leakage accepted and priced in — forgery is what's prevented
- Conversion realism `[speculation]`: sideloaded solo app should expect ~0.2–1% of downloads, not store-funnel medians. Donations are a tip jar (documented ~1/4,206 conversion), not a plan
- Rejected: RevenueCat-style hard paywalls (optimizes store funnels, burns trust), lending/ads cross-subsidy (Axio/Jupiter pattern), Lemon Squeezy (no new sellers)

## 5. Interview decisions locked (2026-12-09)

| # | Decision | Choice |
|---|---|---|
| N1 | Placement | Same-repo flavor/editions (scout-confirmed A′), same appId |
| N2 | Revenue shape | Paid sync subscription; offline free forever |
| N3 | Pro-Local licence gate | **Decide licence before writing gate code** — proprietary now; if AGPL/open later, Pro-Local becomes tip-jar and only Sync subscription remains |
| N4 | Launch SKUs | Founder bundle only (₹2,499 lifetime, capped); split SKUs later if demand shows |
| N5 | Free caps | No account/capture cap; caps only on Pro frills |
| N6 | PDF timing | Insights+rules first; PDF import is the v1.2 headline |
| N7 | Red line | Export/backup/wipe/inbox never gated — permanent |

## 6. Phasing (no-regret sequence)

0. **Strip `INTERNET` from offline edition + verify merged manifest** — DEFERRED by owner decision 2026-12-09 (§0); required before any `sync` edition ships, not before v1.0.1
1. Demand probe while still serverless (interest signal before building sync)
2. Pro-Local unlock mechanics (signed keys) — only after licence decision (N3)
3. `sync` edition build (E2EE relay, Supabase ₹0 tier) + founding cohort
4. PDF import (v1.2 headline)

## 7. Explicit rejects

Separate `kharcha-sync` app · network opt-in inside core app · Account Aggregator/FIU · lending/ads cross-subsidy · federated learning · cloud plaintext sync · hard paywalls · gating export/backup/capture under any tier.
