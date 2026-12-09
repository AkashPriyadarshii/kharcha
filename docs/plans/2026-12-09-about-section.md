# About Section & Support Channels — Pre-Build Plan

**Status:** IMPLEMENTED in working tree 2026-12-09 (uncommitted, awaiting `ship`)
**Target:** unreleased `v1.0.1` (versionCode `2`)
**Date:** 2026-12-09
**Scope:** new ABOUT group, support links, diagnostics, OSS notices, last-backup timestamp. Adds 3 native deps + one rebuild. No analytics, no runtime network.
**Related:** `docs/plans/2026-12-09-restore-guard.md` (ships first, no rebuild), `docs/plans/2026-12-09-capture-hardening.md` (same `v1.0.1` release, decisions locked 2026-12-09)

---

## 1. Why

For a sideloaded, no-backend app, support is the product's only escape hatch. Today `ProfileSettingsModal.tsx` has three groups — ON-DEVICE CAPTURE, PREFERENCES, DATA — and no way to tell which build a user is running, no way to reach the developer, and no attribution for the MIT/Apache dependencies shipped in the APK.

Verified absence: no `expo-constants` / `expo-application` import anywhere in `app/` or `src/`; no version string in any screen.

---

## 2. Research

### 2.1 Current Profile inventory

| Group | Rows |
|---|---|
| ON-DEVICE CAPTURE | Notification Listener · SMS scan · Unrecognized SMS · trust note |
| PREFERENCES | Monthly Budget · Appearance · Stealth · Haptics · Biometric lock |
| DATA | Export CSV · Backup JSON · Restore JSON · Import CSV · Privacy & Data Policy · Wipe Local Data |

No ABOUT group, no version, no contact channel, no repo/website link, no credits, no licenses screen.

### 2.2 Web guidance

| Source | Takeaway applied |
|---|---|
| [AboutTheApp — about screen](https://aboutthe.app/en/guides/about-screen) | Version **and build** at top; support contact; privacy policy; OSS licenses; copy-diagnostics |
| [floow.design — about screen](https://www.floow.design/blog/about-us-screen-design) | Grouped utility list; tappable/copyable version; outward arrow for external links; 44pt/48dp targets; "Made by" footer; About = last settings group |
| [Android Help & Feedback pattern](https://developer.android.com/design/ui/mobile/guides/patterns/help-content) | Help/feedback lives in Settings; frequent content first, legal later |
| [GitHub — creating an issue from URL](https://docs.github.com/en/issues/tracking-your-work-with-issues/using-issues/creating-an-issue) | `title`/`body` supported; **`labels=` needs write permission → 404 for normal users**; >~8k URL → 414 |
| [licensegate — MIT notices in bundles](https://licensegate.org/mit-licence-notices-javascript-bundle/) | Binary distribution needs copyright + license text; About → Licenses is conventional |
| [RN Linking docs](https://reactnative.dev/docs/linking) | `mailto:` fine on both platforms; check `canOpenURL`, handle rejection |

### 2.3 Link verification

| URL | Result |
|---|---|
| `https://buymeacoffee.com/akashpriyadarshi` | **Confirmed by user screenshot** (display name "Akash Priyadarshi"). Automated fetch returns Cloudflare 403 — expected, not a broken link |
| `https://kharcha-site.vercel.app/` | 200 · "Kharcha - Track UPI and bank SMS. Nothing leaves your phone." |
| `https://github.com/AkashPriyadarshii/kharcha` | Public, `hasIssuesEnabled: true`, homepage = kharcha-site |
| `https://github.com/.../issues/new?template=bug_report.yml` | 200 → login redirect for anonymous; `.github/` does **not** exist yet, so the template must be added in this slice |

### 2.4 Dependency versions (from `expo/bundledNativeModules.json`)

| Package | Version | Verdict | Reason |
|---|---|---|---|
| `expo-application` | `~58.1.2` | **Add** | `nativeApplicationVersion` / `nativeBuildVersion` — truthful post-rebuild |
| `expo-device` | `~58.0.5` | **Add** | OEM/model matters — Xiaomi/Realme battery managers break background capture |
| `expo-clipboard` | `~58.0.4` | **Add** | Copy diagnostics + copy-email fallback; RN core Clipboard is gone |
| `expo-file-system` / `expo-sharing` | `~58.0.16` / `~58.0.24` | Defer | File export slice; file-system has no web support |
| `expo-document-picker` | `~58.0.5` | Reject | `File.pickFileAsync()` covers it |
| `expo-updates` | `~58.0.23` | **Reject** | User decision: keep zero-network; ship new APK |
| `expo-web-browser` | installed, unused | Reject | `Linking` already used in `split.tsx:448` |
| `expo-store-review` | `~58.0.3` | Reject | Sideloaded, no store listing |
| `date-fns` / `victory-native` / Sentry / Jest | — | Reject | No bug fixed; native weight; `node:test` suffices |

None of the three added packages needs a config plugin. All require one native rebuild (`npx expo run:android`).

---

## 3. Gaps (ranked)

| Priority | Gap | Consequence |
|---|---|---|
| P0 | No version/build visible | Reports are unfalsifiable |
| P0 | No report channel | No support path exists in-app |
| P1 | No attribution / copyright | Proprietary `LICENSE`, zero in-app credit |
| P1 | No OSS notices | MIT/Apache binaries shipped without notices |
| P1 | Privacy copy vs diagnostics | `ProfileSettingsModal.tsx:993` says data leaves only on export — becomes false once reports exist |
| P2 | No last-backup timestamp | Users cannot tell their only backup is stale |
| P2 | No changelog surface | `CHANGELOG.md` invisible to users |

---

## 4. Decisions (locked)

| Question | Decision |
|---|---|
| Contact email | `aakashpriyadarshii@gmail.com` |
| Diagnostics content | Support-grade, **no financial data**: version, build, OS, arch, device model, capture flags, count bucket, unrecognized count |
| About scope | Standard: version/build (tap to copy), Built by, Report on GitHub, Email, Support this project, Website, Source code, OSS licenses, Last backup |
| Native libs | All three: `expo-application`, `expo-device`, `expo-clipboard` |
| OTA | **No** — keep zero-network; `v1.0.1` ships as a new APK |
| Donation link | `https://buymeacoffee.com/akashpriyadarshi` (user-confirmed) |

Deliberately not added: "Rate the app" (no store listing), analytics/consent toggles (no analytics SDK), cloud backup.

---

## 5. Taste lock

```
ABOUT                                              ← groupLabel, ink3, uppercase
┌────────────────────────────────────────────────┐
│  Copy diagnostics            v1.0.1 (2)  ⧉     │  version right-aligned, tap = copy
│  ─────────────────────────────────────────────  │
│  Built by                  Akash Priyadarshi   │  plain value, no chevron
│  ─────────────────────────────────────────────  │
│  ⬤ Report an issue                          ↗  │  ArrowSquareOut = leaves app
│  ⬤ Email the developer                      ↗  │
│  ⬤ Support this project                     ↗  │  Buy Me a Coffee
│  ─────────────────────────────────────────────  │
│  ⬤ Website                                  ↗  │  kharcha-site.vercel.app
│  ⬤ Source code                              ↗  │  github.com/…/kharcha
│  ─────────────────────────────────────────────  │
│  ⬤ Open-source licenses                     ›  │  CaretRight = in-app dialog
│  ─────────────────────────────────────────────  │
│  Last backup                   3 days ago      │  tap = run Backup JSON
└────────────────────────────────────────────────┘

Made with care in India · © 2026 Akash Priyadarshi     ← caption, ink3
```

| Element | Value |
|---|---|
| Group shell | existing `groupCard` (`surface1` + `hairline`), `groupLabel` |
| Rows | `styles.row` + `styles.rowLeft`, 18px phosphor icon `ink2`, `rowTitle` 14 |
| External link | `ArrowSquareOut` 15px `ink3` |
| Internal nav | `CaretRight` 15px `ink3` |
| Version | 13px `ink3`, whole row tappable, `accessibilityLabel="Copy version 1.0.1 build 2"` |
| Copyright | caption 11–12px `ink3`, no icon |
| Haptics | `selectionAsync` on press, `notificationAsync(Success)` on copy |

Icons verified present in `phosphor-react-native@3.0.6`: `GithubLogo`, `EnvelopeSimple`, `ArrowSquareOut`, `Info`, `Copy`, `Heart`, `Globe`, `ShieldCheck`. (`Scale` does not exist — do not use.)

Prefilled issue body (whitelisted fields only):

```
### What happened
<!-- describe the bug -->

### Steps to reproduce
1.
2.

---
Kharcha 1.0.1 (2) · Android 14 · arm64-v8a
Device: Xiaomi 22111317PI
Capture: notification listener on, SMS access on
Ledger: 100–500 transactions · 3 unrecognized SMS
```

Email: same block, subject `Kharcha 1.0.1 (2) — <one-line summary>`.

---

## 6. Outcome brief

1. `npx expo install expo-application expo-device expo-clipboard` → `~58.1.2`, `~58.0.5`, `~58.0.4`; rebuild.
2. `src/utils/diagnostics.ts` + test — `formatDiagnostics(input)` over a **whitelisted input type** (version, build, os, arch, device, capture flags, count bucket, unrecognized count). Financial fields cannot leak by construction.
3. `src/utils/supportLinks.ts` + test — `buildIssueUrl()`, `buildMailto()`; `encodeURIComponent` everywhere; length guard under 8000 chars.
4. `src/components/ProfileAboutSection.tsx` — the group above; keeps `ProfileSettingsModal.tsx` (already ~1.2k lines) from growing.
5. `ProfileSettingsModal.tsx` — mount section; privacy sentence at `:993` updated to cover user-initiated reports and external links; licenses dialog added to `hasInnerDialog`.
6. `useKharchaStore.ts` — `lastBackupAtMs` in `PersistedSettings` + `markBackupExported()`; called from `handleExportCsv` and `handleBackupJson`; excluded from `extractBackupSettingsPatch` (device-local, not restored).
7. `scripts/generate-notices.mjs` + `npm run notices` — walks production deps, emits `src/generated/notices.ts` (name, version, license, text), reproducible, no runtime dep.
8. `.github/ISSUE_TEMPLATE/bug_report.yml` — form with `labels: [bug, needs-triage]` and field ids matching the prefilled params (avoids the `labels=` permission 404).
9. `CHANGELOG.md` + `STATE.md` — `1.0.1` entry, versionCode `2`, About section documented.

### Invariants

- No analytics, no telemetry, no runtime network calls.
- No amounts, merchants, UPI refs, SMS bodies, notes, or balances in any prefilled report.
- External links open in the system browser, never in a webview.
- Donation link is presentation only — no runtime processing, no payment data.

---

## 7. Verification gates

| Gate | Command / action | Pass |
|---|---|---|
| Types | `npx tsc --noEmit` | 0 errors |
| Lint | `npx expo lint` | no new findings vs 27 baseline |
| Unit | `npm test` | existing 117 + diagnostics/supportLinks cases |
| Notices | `node scripts/generate-notices.mjs --check` | deterministic, non-empty |
| Device smoke | `npx expo run:android` | version reads `1.0.1 (2)`; 4 external links open; copy works; licenses scroll; last-backup updates after export |
| Themes | dark + light | contrast holds for `ink3` captions |
| A11y | TalkBack | every row announces purpose; external rows say "opens browser" |

Not verified by automation: the GitHub form prefill (requires a live anonymous browser session) and the mailto handoff (device-dependent). Both need the manual smoke test.

---

## 8. Release sequencing

1. **Restore guard** — no deps, no rebuild. `docs/plans/2026-12-09-restore-guard.md`.
2. **About section** — this plan. Adds native deps → rebuild, versionCode `2`.
3. Both land in the unreleased `v1.0.1`. The repo has **no git tag**; `v1.0.0` must be tagged retroactively (suggested at `8d8223f`) or `1.0.1` has no baseline to diff.
4. Signed release still blocked on the keystore step in `STATE.md`.

---

## 9. Open items

- None blocking. Donation handle confirmed.
- Follow-ups, not this slice: file-based export/restore (`expo-file-system` + `expo-sharing`), capture-error persistence (SharedPreferences ring buffer + `KharchaNotificationListenerService.kt:57`), CI job to run `npm run notices -- --check`.
