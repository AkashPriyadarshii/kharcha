# Restore Guard — Pre-Build Plan

**Status:** IMPLEMENTED in working tree 2026-12-09 (uncommitted, awaiting `ship`)
**Target:** post-`v1.0.0` (unreleased `v1.0.1`)
**Date:** 2026-12-09
**Scope:** `ProfileSettingsModal.tsx` + one pure util. No new dependencies, no native rebuild.
**Related:** `docs/plans/2026-12-09-about-section.md` (same release, ships second), `docs/plans/2026-12-09-capture-hardening.md` (same `v1.0.1` release, decisions locked 2026-12-09)

---

## 1. Why this slice

`restoreFromJson` replaces the entire transactions table, and the UI calls it on a single tap with no confirmation:

- `ProfileSettingsModal.tsx:293` — `handleRestoreJson` → `restoreFromJson(restoreText)` directly on press (line 740)
- `useKharchaStore.ts:550` — `KharchaEngine.replaceTransactions(validTxs)` when native is available
- `KharchaDb.kt:263` — `delete("transactions", null, null)` + re-insert, inside `beginTransaction()`

The write itself is atomic, so a failure cannot half-wipe the ledger. The exposure is **intent**: a stale or wrong backup silently replaces 412 rows with 380, and the only recovery is reinstalling from another backup.

Wipe already guards this class of action (`DELETE` typed confirm). Restore does not.

---

## 2. Research findings (verified against code + SDK 58 docs)

| Finding | Source | Consequence |
|---|---|---|
| Restore is atomic | `KharchaDb.kt:263` `beginTransaction()` / `setTransactionSuccessful()` | No partial-write handling needed; guard intent only |
| Wipe confirm card exists and is reusable | `ProfileSettingsModal.tsx:1014–1120` | New card copies its geometry, not a new pattern |
| `hasInnerDialog` gates sheet content | `ProfileSettingsModal.tsx:368` | Must add `confirmRestore` here or the card renders over a live sheet |
| `expo-file-system` 58 ships `File.pickFileAsync()` | v58 docs, `PickSingleFileResult` → `{ canceled, result }` | `expo-document-picker` is **not** required (later slice) |
| `expo-file-system` supports Android/iOS/tvOS, **no web** | v58 docs platform list | File restore must be `Platform.OS === 'web'`-gated (later slice) |
| `android/` is committed (prebuild) | repo tree | Native modules require local `expo run:android`; irrelevant to this slice |

### Claim audit that produced this slice

| Claim | Verdict |
|---|---|
| No crash reporting | Half-true — parse errors already surface via `recordUnrecognized` → `UnrecognizedSmsModal`; the silent paths are `KharchaNotificationListenerService.kt:57` (`?: return`) and the in-memory `ArrayDeque` buffer |
| No DB migrations | False — `KharchaDb.kt:47` version `2`, real `onUpgrade` |
| No charts | False — SVG donut (`insights.tsx:244`), `SpendingHeatmap`, `WavyMeter` |
| No date lib → DST bugs | Not a gap — `rhythm.ts:21` already uses local calendar keys; `date-fns` adds nothing |
| No export | Half-true — export exists but uses `Share.share({ message })` text, not a file |
| No backup/restore | False — restore exists and validates; it is simply unconfirmed |

---

## 3. Interview decisions (locked)

| Question | Decision |
|---|---|
| Scope | Restore guard only |
| Confirm friction | In-app card matching wipe; **no** typed confirmation |
| Restore semantics | Replace (current behavior), now confirmed — no merge, no dedupe |
| Export file lifetime | Cache dir + share sheet only — **deferred to later slice** |
| Capture-error persistence | SharedPreferences ring buffer — **deferred to later slice** |

---

## 4. Taste lock

```
        ┌──────────────────────────────────────────┐
        │  Replace Ledger?                         │  18 · Allo-Bold · letterSpacing -0.3
        │                                          │
        │  This backup has 380 transactions.       │  13 / 19 · ink2
        │  It will replace the 412 on this device.  │
        │                                          │
        │  [ ⤴  Export current first ]             │  ghost · surface1 + hairlineStrong
        │                                          │
        │  [   Cancel   ]   [  Replace 412  ]      │  pill · surface3 / spendOver
        └──────────────────────────────────────────┘
```

| Element | Value |
|---|---|
| Backdrop | `theme.backdrop` (`rgba(0,0,0,.56)` dark, `.45` light) |
| Card | `theme.surface2`, `borderWidth 1`, `theme.hairlineStrong`, `borderTopColor theme.specularTop`, `Radius.xl`, `maxWidth 360`, `padding Space[5]` |
| Title | 18, `AlloFont.bold`, `letterSpacing -0.3`, `marginBottom Space[2]` |
| Body | 13 / `lineHeight 19`, `theme.ink2`, `marginBottom Space[4]` |
| Export button | `theme.surface1` + `theme.hairlineStrong`, `Radius.md`, `Export` icon, `Space[3]` vertical |
| Actions | `flexDirection row`, `gap Space[3]`, `Radius.pill`, `fontSize 14 AlloFont.bold` |
| Primary | `backgroundColor theme.spendOver`, text `theme.accentInk` |
| Motion | none (static card); `PressableScale` press animation only |
| Haptics | `selectionAsync` on open, `notificationAsync(Success)` on success, `Error` on failure |

Copy variants:

- current `0` → `Restore Ledger?` / "This backup has N transactions." → button `Restore N`
- current `M` → `Replace Ledger?` / "It will replace the M on this device." → button `Replace M`
- unreadable input → Replace disabled, inline `Invalid JSON` / `Missing transactions array`

---

## 5. Outcome brief

1. `src/utils/backupPreview.ts` — `summarizeBackupJson(raw)` → `{ count: number } | { error: string }`. Enumeration only; commit-path validation stays in `restoreFromJson`.
2. `src/utils/backupPreview.test.mjs` — valid, empty, missing array, malformed JSON, non-object. Matches existing `node --test` convention.
3. `ProfileSettingsModal.tsx`
   - state `confirmRestore`
   - `handleRestoreJson` → `handleOpenRestore` (opens card; keeps existing parse gate)
   - `handleConfirmRestore` (busy → `restoreFromJson` → close → status → success haptic)
   - `handleCancelRestore` (no-op while restoring)
   - add `confirmRestore` to `hasInnerDialog` (`:368`)
   - render card from the taste lock; commit errors stay inside the card for retry

Invariants: `restoreFromJson` semantics unchanged · `replaceTransactions` untouched · no store changes · no new deps.

---

## 6. Verification gates

| Gate | Command | Pass |
|---|---|---|
| Types | `npx tsc --noEmit` | 0 errors |
| Lint | `npx expo lint` | no new findings vs 27-finding baseline |
| Unit | `npm test` | existing 117 + new preview cases |
| Manual | 0→N, N→M counts · invalid JSON disabled · cancel preserves ledger and text · confirm clears text and shows `Restored N` · dark + light · hardware back with card open | all pass |

Not verified by automation: native commit path (requires device build) — covered by the existing `replaceTransactions` transaction and unchanged by this slice.

---

## 7. Deferred (documented, not built)

1. File-based export/restore — `expo-file-system` + `expo-sharing`, cache dir, web fallback to paste.
2. Capture-error persistence — SharedPreferences ring buffer + fix `KharchaNotificationListenerService.kt:57` swallowed exception.
3. Optional remote crash reporting — only if local log proves insufficient.

## 8. Open question

Implement the restore guard as `v1.0.1` now? `v1.0.0` is already released; `STATE.md` still lists the signed-release keystore as open, so shipping the fix requires the signing step first.
