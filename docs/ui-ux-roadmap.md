# UI/UX, icon & notification roadmap

Consolidated from read-only analysis of an upstream Android expense-tracker reference
(cloned at `/root/workspace/the reference clone`, AGPL-3.0). **Clean-room rule:** the
reference is inspected for behavior and information architecture only. No AGPL code,
strings, or bundled assets are copied into this repo. Brand logos are third-party
trademarks of their owners; any logo set we ship must be legally cleared separately.

Status legend: ✅ done · 🚧 in progress · ☐ planned · ⏸ deferred

## 1. Icon system (target design)

Reference mechanisms observed (file:line in the reference tree):
- Merchant → bundled PNG brand map, 237 keys, whole-word longest-match, LRU cached
  (`ui/icons/BrandIcons.kt:7-315`), 82-entry sector color table (`:317-425`).
- Category → 26 built-in `(label, ImageVector, color)` entries + user-picked Material icon
  (`icon:<key>` format) or emoji (`ui/icons/CategoryMapping.kt:142-273`,
  `CategoryIconLibrary.kt:124-316`).
- Account badge by kind BANK/CARD/LOAN: distinct shape + color role + initial fallback
  (`presentation/accounts/AccountItem.kt:44-99`).
- Avatar + corner badge overlay ringed in the row background
  (`ui/components/cards/TransactionItem.kt:378-384, 495-548`).
- 14%-alpha category wash with 3:1 graphic-contrast checks
  (`core/designsystem/.../theme/Contrast.kt`, `Dimensions.kt`).

Our clean-room plan:
- ☐ **P0** merchant monogram avatar: deterministic hue hash + initials, no assets.
- ☐ **P0** category visual table (26 hues + one glyph each, `Others` fallback).
- ☐ **P0** avatar + 20dp/12dp corner badge layering.
- ☐ **P0** contrast-aware tint helper (3:1 on 14%-alpha wash).
- ☐ **P1** curated merchant dictionary (~100-150 Indian merchants) keyed by stable strings.
- ☐ **P1** account badges by kind (BANK/CARD/LOAN shapes + initial fallback).
- ☐ **P2** user category icon picker (searchable grid + emoji field).
- ☐ **P2** payment-method glyphs from vector icons.
- ☐ **P3** canvas-drawn decorative badges; brand artwork only if legally cleared.

## 2. UI/UX gap list (priority: impact/effort)

Tier 1-2 (do first):
- ☐ Quick-add sheet + calculator keypad (impact 5 / effort 4) - no entry UI exists today.
- ☐ Dynamic color + Material Expressive motion scheme (4/1).
- ☐ Privacy mode / hide amounts with eye toggle + shake-to-hide (4/2).
- ☐ Biometric app lock (4/2).
- ☐ Runway + payday projection card on Pulse/Insights (4/2).
- ☐ Interactive charts: scrub line, donut, heatmap with a11y actions (4/4).
- ☐ Analytics breakdown: group-by, top merchants, trend, severity feed (4/4).
- ☐ Onboarding pager gated by SettingsStore flag (4/4).
- ☐ Glance widgets: budget ring, recent 3, next bills, add shortcut (4/4).
- ☐ Voice quick-add via SpeechRecognizer into the add form (4/4).

Tier 3-4:
- ☐ Haptics taxonomy (`tick`, `confirm`, `warn`, `longPress`) (3/1).
- ☐ Grouped-list shared surface (3/2).
- ☐ Settings search UI over the ported registry (3/2).
- ☐ Split bill → UPI QR (`upi://pay?...` + QR encoder) (3/2).
- ☐ Theme variants: accent colors, AMOLED, font choice (3/2).
- ☐ Spending calendar month heatmap + day sheet (3/3).
- ☐ Share studio cards (3/3).
- ☐ Achievements + celebration confetti (3/3).
- ☐ PDF period report export (3/3).
- ☐ Collapsing large title bar (3/3).
- ☐ Loans with EMIs and payments (3/4).
- ☐ Loading skeletons + shimmer (2/1).
- ☐ Row → detail shared-element transition only (2/3).

Already solid (no gap): empty/error states, 48dp touch targets, font-scale wrapping,
joined TalkBack descriptions, tabular money figures.

## 3. Notifications model (local only, no push)

Reference uses (all local):
- NotificationListenerService for bank alerts + dedup hash (`receiver/BankNotificationListenerService.kt:45`).
- Transaction alert with actions: Not an expense / Change / quick category / More;
  bill Track or Update price (`receiver/SmsBroadcastReceiverAlertLayoutTest.kt:17-55`).
- NotificationActionReceiver for PendingIntent actions.
- Channels: `weekly_summary`, `trip_nudges`, `sms_scan_channel`, bill reminders, conscience.
- Workers: daily/weekly summary, trip nudge, SMS scan progress foreground notification.

Ours today: `KharchaNotificationListenerService`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`
in the manifest, and pure `BillNotifications`/`BillReminders` planning. No channels,
action receivers, summary workers, or transaction alerts yet.

Plan:
- ☐ Channel taxonomy (`transactions`, `bills`, `summary`, `scan`) + per-channel toggles.
- ☐ Transaction alert with actions wired to the review seam.
- ☐ Bill reminder with "Mark paid" action.
- ☐ Bank-notification dedup hash.
- ☐ Daily/weekly summary workers (opt-in).
- ☐ Notification permission/onboarding flow.
- ☐ Privacy: hide amounts on the lock screen when privacy mode is on.

## 4. Licensing notes

- Reference code is AGPL-3.0: behavior may be re-implemented, code must not be copied.
- Brand PNGs in the reference are third-party trademarks fetched by an external script;
  do not redistribute without clearance. Monograms/generic glyphs are the safe default.
- This document records design conclusions only.
