# Changelog

All notable changes to Kharcha. Format: `[Version] — Date — Summary`.

## [v0.1.3] — 2026-10-08 — UPI App Notification Hardening & Strict Allowlist
- **UPI App Allowlist & Notification Capture Hardening:**
  - `UpiNotificationListener`: Replaced placeholder package IDs with genuine Play Store package identifiers (`net.one97.paytm`, `com.dreamplug.androidapp`, `in.amazon.mShop.android.shopping`, `com.naviapp`, `indwin.c3.shareperks`, `co.epifi.vietnam`, etc., plus top bank UPI apps).
  - Multi-field push notification capture using `EXTRA_BIG_TEXT` over truncated text, title deduplication, and zero-width whitespace normalization.
  - Amazon shopping notification filter: drops non-payment retail and package delivery notifications.
  - `CaptureEngine`: Explicit `"Cashback"` note tagging for genuine reward credits.
- **kharcha-core v0.1.3 Engine Sync:**
  - Rejection of gamification rewards (scratch cards, mystery rewards, spin the wheel, cashback prompts), collect requests, and upcoming mandate reminders.
  - Priority payee resolution for incoming credits; support for bullet (`••••1234`), asterisk (`**1234`), dash (`- 1234`), and `XX1234` account masks.
  - 77/77 tests passing green (24 unit + 39 parity + 14 notification).
- **APK rebuilt & published:** `kharcha-v0.1.3-arm64-v8a.apk` (33.7 MB, versionCode 4).

## [v0.1.2] — 2026-09-20 — Autopay Mandates, Reports Upgrade, Pan-Indian Core Sync

- **Autopay & Recurring Subscriptions Engine (Roadmap Item 2):**
  - Autopay and mandate transaction tagging in `CaptureEngine`: detects standing instructions, auto-debits, NACH, and e-mandates.
  - Room DAO `subscriptions()` query updated to filter soft-deleted rows (`isDeleted = 0`), track latest occurrence (`lastTimestampMs`), and detect mandate flags.
  - Subscriptions section on Home upgraded: shows total monthly committed spend (`₹/mo committed`), next due renewal day estimation (`Due ~18th`), and high-contrast `AUTOPAY` badge.
- **Reports & Analytics Upgrade (Roadmap Item 3):**
  - Cash flow breakdown: real-time visual progress meter comparing Spend vs Savings percentage, with deficit detection.
  - Month-over-month category trend indicators: instant delta calculation (`+X% vs last mo`, `-X% vs last mo`, `New`) displayed beside each category bar.
- **kharcha-core pan-Indian parser & engine upgrades:**
  - Expanded bank anchors (AU Small Finance, IDBI, RBL, Bank of India, UCO, Karnataka Bank, DBS, etc.).
  - Mandate debit parsing (`mandate_autopay_debit_is_real_payment`).
  - Extended balance extraction (`total bal`, `closing bal`, `ledger bal`, etc.).
  - 76/76 `kharcha-core` tests passing green (24 unit + 39 parity + 13 notification), zero clippy warnings.
- **APK rebuilt & published:** `kharcha-v0.1.2-arm64-v8a.apk` (33.7 MB, versionCode 3).

## [v0.1.1] — 2026-09-20 — Pan-Indian Parser, P2P Contact Resolution
- **kharcha-core pan-Indian parser upgrade:**
  - ATM cash withdrawal detection (`ATM_WITHDRAWAL_RE`) across all major banks.
  - Capitalized direct payee extraction — AMAZON, SWIGGY, ZOMATO, etc. without prepositions.
  - Indian mobile VPA normalization: `+91`/`91` prefixes stripped to canonical 10-digit form.
  - Full regex coverage added: SBI, HDFC, ICICI, Axis, Kotak, PNB, BOB, Canara, Union Bank, IDFC FIRST, IndusInd, Federal, Yes Bank.
  - UPI app notification formats: PhonePe, GPay, Paytm, Amazon Pay, CRED, BHIM (generic app-push arms cover Navi/Tata Neu templates).
  - Credit card templates: OneCard, Scapia, HDFC CC, ICICI CC, SBI Card.
  - New formats: UPI Lite, Rupay Credit on UPI, NACH / SI mandates, ATM withdrawals, POS/NFC contactless.
  - Non-transaction filter hardened: loan offers, EMI conversion promos, bill generation reminders, pre-approved credit alerts — all rejected before parsing.
  - 73/73 tests passing (24 unit + 36 parity + 13 notification corpus).
- **P2P contact resolution:**
  - `CaptureEngine.resolveMerchantName` resolves phone-number VPAs (e.g. `9876543210@paytm`) to device contact names via `ContactsContract.PhoneLookup` — 100% offline.
  - Fallback: `"UPI User (XXXX)"` when no contact match.
  - `READ_CONTACTS` permission added to `AndroidManifest.xml`.
- **Onboarding v2:**
  - New "P2P Contact Names (Optional)" permission card in onboarding step 1.
  - Battery/background keep-alive card renumbered from 3 → 4.
  - Settings capture section adds "P2P Contact Resolution" action row.
- **Version bump:** `versionCode 2`, `versionName 0.1.1`.
- **APK:** `kharcha-v0.1.1-arm64-v8a.apk` (33.4 MB, arm64-v8a) on [GitHub Releases](https://github.com/AkashPriyadarshii/kharcha/releases/tag/v0.1.1).

## [v0.1.0] — 2026-09-17 — Final v0.1 Release Build & UX Polish

- **Release Status:** Kharcha v0.1.0 completes now with signed arm64 release APK (`kharcha-armv8a-release.apk` & `app-release.apk`) published to GitHub Releases. Remaining edge-case bugs scheduled for wrap-up on September 1 evening at 6:00 PM IST.
- **Dedicated Management Screens Built & Wired:**
  - `BudgetsScreen`: Full category spending limits list, effective limits including rollover, remaining/over budget telemetry with segmented meters, inline cap removal with confirmation, and `+ Add Cap` entry point.
  - `GoalsScreen`: Savings milestones tracking with target vs saved progress, inline `+ Save` deposit dialog with `parseAmount` validation, goal deletion dialog, and `+ New Goal` entry point.
- **Home Feed Ergonomics & Customization:**
  - Cleaned cluttered `+ Set cap` and `+ New goal` buttons off `HomeScreen` and transferred them directly into their dedicated screens.
  - Added header top-right `Customize` button opening `CustomizeHomeDialog` allowing users to toggle visibility of Category Budgets, Savings Goals, Subscriptions (suspects), and Daily Burn Rate pace.
  - Preferences persisted via `UserPrefs` (`showHomeBudgets`, `showHomeGoals`, `showHomeSubs`, `showHomeDailyBurn`).
- **Atomic Console Logging:**
  - Expanded `CrashLog` buffer from 500 to 1000 lines with cached application context.
  - Comprehensive atomic interaction logging across all user actions (transaction insert/edit/trash/restore/bulk ops, budget upsert/remove, goal create/deposit/delete, category rename/create/hide, wallet rename/balance/archive, rule deletion/learning, and navigation transitions).
- **Brutalist Design & Typography Refinement:**
  - Replaced elevation drop-shadows with 1dp `outlineVariant` hairline borders and calibrated 8dp card corners across Home, Reports, Settings, Budgets, and Goals.
  - Replaced text month pager chevrons with accessible `IconButton(KeyboardArrowLeft/Right)`.
  - Replaced continuous progress lines with discrete 10-block `SegmentedMeter` bars.
  - Added tabular numerals (`TabularNumerals`, `fontFeatureSettings = "tnum, zero"`) and two-tone fractional paise rendering (`formatPaiseParts`) to hero spending.
  - Added tactile scale press feedback (`Modifier.pressFeedback`).
- **Audit Hardening & Verification:**
  - **Startup Crash Resolution:** Reordered `AppViewModel` properties so `selectedMonth` and related state flows initialize before `init` block collection fires.
  - **Onboarding Dark Mode Readability:** Wrapped `OnboardingScreen` in `Surface` and enforced `onBackground` contrast across typography in dark theme.
  - **Navigation State Preservation:** Configured bottom bar destinations with `saveState = true`, `restoreState = true`, and `launchSingleTop = true`.
  - **CrashLog Thread Safety:** Added `diskLock` synchronization for sequential safe file writes.
  - **Streaming CSV Export:** Switched `ExportButton.kt` to direct `bufferedWriter` streaming into SAF `OutputStream`.
  - Guaranteed `android.permission.BROADCAST_SMS` on `SmsReceiver`.
  - Added `Mutex` to `CaptureEngine.ingest`.
  - 59/59 Rust unit and parity tests passing.
  - Signed release APK built and installed on physical device `T8EUQK7DUKOBXK5L`.

## [v0.1.0-beta] — 2026-09-16 — Rust + Kotlin rewrite ships

- **Quick-add split.** FAB = QuickAddSheet (amount only, IME Done saves, auto-focus via `onGloballyPositioned` — kills the `FocusRequester is not initialized` crash that killed sheet launch; "More options" expands to full sheet). Empty-state / Transactions = full AddSheet (merchant, category, date, method, note). Field focus chain Amount → Merchant → Note with IME Next.
- **On-device CrashLog.** Uncaught-exception handler + all capture-channel failures append to `filesDir/kharcha.log` (no INTERNET permission, so no network reporting). Settings → "Share debug log" exports it via FileProvider share sheet. SmsReceiver/Listener coroutine scopes got `CoroutineExceptionHandler`.
- **OEM survival.** `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` permission; listener watchdog in `MainActivity.onResume` force-rebinds NotificationListenerService via ComponentName toggle when killed, gated on user opt-in. Multi-part SMS already handled (receiver joins all PDUs per broadcast).
- **Stack swap complete.** Flutter/Dart/Supabase deleted: `lib/`, `test/`, `android/` (incl. KMP `parser-core`), `supabase/`, `pubspec.*`. Repo = `android-app/` (Kotlin Compose) + `kharcha-core/` (Rust) only. Fully offline, zero Supabase, zero AI.
- **Deterministic capture in Rust.** `kharcha-core` v0.1: single parser engine (generic UPI + HDFC/SBI/ICICI-style bank formats), `parse_capture(s)`, paise-i64 amounts, triple-signal dedupe (ref + 5-min window + content hash), batch API, spam/recharge/OTP non-transaction filter, bill split, filter/all-in-one ops. 59/59 tests (24 unit + 35 parity).
- **Kotlin Compose app.** Home (month totals, auto wallets from bank SMS, monthly budgets, recent), All transactions, Add + Edit sheets (manual entry, teach-category → learned rule), CSV export to Downloads, biometric app lock. Room SQLite v1/v2, minSdk 32, arm64.
- **Full offline.** No network permission in the product. Rules are a local map; categorization is deterministic.

## [v0.2.910] — 2026-09-12

- **Capture Pipeline Regex & Data Integrity** — Corrected rule pattern regex matching in Kotlin helper (`\b${escape(pattern)}\b`), removed non-existent `updated_at` column from wallet insertion, and stored epoch timestamps as `Long` INTEGERs to prevent Room SQLite schema exceptions.
- **Credit vs Debit & Balance Precedence** — Restricted credit matchers to strictly target the user's account (`credited to your account`, `deposited in`), preventing merchant credits ("debited ... credited to VPA [merchant]") from misclassifying expenses as income. Prioritized transaction amounts over available balance prefixes across Dart and Kotlin parsers.
- **Sync Engine Multi-Tenant & Constraint Hardening** — Enforced `user_id` tenant filters on transaction and feature pulls; constrained Postgres unique violation recovery (error code 23505) strictly to budgets with valid `category_id` references.
- **Metadata Preservation Across Sync** — Persisted `accountMask`, `emoji`, and `needsReview` fields across remote transaction merge and insert operations.
- **Foreign Key Cascade on Category Deletion** — Cleaned up referencing budgets, rules, recurring transactions, and merchants prior to category deletion, preventing foreign key constraint crashes.
- **Autopay & Trend Query Optimizations** — Replaced naive month advance in `processAutopay` with clamped `nextDueAfter` to avoid day drift; added cutoff filter to `monthlyTrend` to avoid full-table scans.
- **UI & Export Fixes** — Enabled income category creation from the Income tab; resolved public Android `Downloads` directory path for CSV/JSON exports; preserved time component in date picker; preserved wallet selection on transaction updates.

## [v0.2.99999] — 2026-09-12

- **Non-Transaction Spam & Recharge Protection** — Reject telecom operator recharge confirmations/promos (`recharge of`, `recharge successful`, `credited to prepaid`, `validity`, `data pack`, `benefits`), payment requests / collect requests (`requested`, `collect request`), pending/initiated alerts (`pending`, `initiated`, `in progress`), marketing loans, rewards/scratch cards, and statements across Dart (`_nonTransactionRe`) and Kotlin (`GenericUpiParser`).
- **Income Disambiguation Hardening** — Prevent bare "received" from classifying merchant receipts or service payments as income. Strictly require incoming recipient phrasings (`received from`, `credited to your account`, `paid you`, `sent you`, `refund credited`).
- **Realtime Background Notification Fix** — Fixed Android 12+ background notification delivery: `UpiNotificationListener` marked `android:exported="true"`, `BROADCAST_SMS` signature restriction removed from `SmsReceiver`, notification channel elevated to `IMPORTANCE_HIGH`, and `bigText` multi-line notification content captured.
- **Notification Spam Prevention on App Launch** — Solved notification flood when opening the app days later. Dart `drainCaptureInbox` marks catch-up SMS and Kotlin-notified lines as `notified: true` / `catchUp: true`, suppressing redundant alert dialogs and budget popups during batch drains.

## [v0.1.9999] — 2026-09-11

- **Sync Engine Pagination** — Added range pagination (500 rows/page) to transaction, category, and feature pulls (`_pull`, `_pullCategories`, `_pullFeatures`). Accounts with large transaction histories now restore completely on new devices without data truncation.
- **Capture Inbox Thread Safety** — Process SMS catch-up lines directly in-memory instead of synchronously appending to active `inbox` file. Eliminates OS-level byte interleaving and file corruption with background Kotlin listeners.
- **Income & Spend Disambiguation Hardening** — Fixed income classification for "Payment received" SMS; prevented promotional footnote keywords like "cashback" inside spend SMS from mistakenly converting expenses into income.
- **Account Number UTR Isolation** — Hardened bare 12-digit UPI reference extraction to strictly ignore numbers preceded by account/card indicators (`a/c`, `account`, `card`), preventing account numbers from colliding with UPI refs and dropping subsequent transactions.
- **Database & Sync Engine Integrity** — Detaching categories marks associated transactions `dirty: true` and updates timestamp; autopay and recurring payment executions wrapped in atomic database transactions; wallet balance ground truth sync marked `dirty: true`.
- **Categorizer Caching & Rule Tie-Breaking** — Added static RegExp cache to avoid recompilation overhead in categorizer; removed broad `reliance` rule that was shadowing `Jio` recharge SMS.
- **Import/Export Reliability** — CSV importer intelligently disambiguates `MM/dd/yyyy` dates when day > 12; exporter uses stable SHA-256 hashing for merchant pseudonymization; AppLockStore fails closed on corrupted state files.

## [v0.2.9] — 2026-08-23

- **Accounts vs Wallets Auto-Management** — Split the Wallets screen into `Accounts (Auto-tracked)` and `Wallets (Manual)`. Upgraded the auto-capture engine: if an SMS arrives with an unrecognized bank account mask (e.g., HDFC 1234), Kharcha will now automatically create that account on the fly instead of dumping it into the default wallet.
- **Native Instant Background Notifications** — Added instant native Android push notifications (from Kotlin) the millisecond an SMS or push is captured. This gives users immediate feedback that Kharcha logged the transaction without needing to open the app or wait for the background parse.
- **Auto-Update Engine Overhaul** — Fixed a critical bug where the GitHub release asset name mismatch broke auto-updates globally. The update engine now properly identifies the APK, and pushes a persistent local notification if an update is found so the user can easily install it even if they dismiss the dialog.

## [v0.2.8] — 2026-08-23

- **AppLogger & Crash Reporting** — Replaced raw print statements with `AppLogger` Singleton and `app_errors` table for offline telemetry. System logs screen added to profile tab.
- **the legacy app Parity Integration** — Added True Balance Extraction & Wallet Balance Sync (captured SMS calculates delta to update initialBalance for ground truth).
- **Automation Upgrades** — Added Income Autopay / Subscription Automation. Added Smart Rules engine UI (manage learned and custom categorization rules).
- **Privacy-First Export** — Added PII-masked CSV export for transaction analysis. All new logic verified with unit tests.

## [v0.2.7] — 2026-08-23
- **Non-Transaction Spam & Reminder Rejection Filter** — `_nonTransactionRe` in `lib/core/upi_parser.dart` immediately returns `null` (step 0, before any amount extraction) for recharge expiry notices ("plz recharge with 196rs", "validity expires"), bill due/overdue alerts, OTP/verification codes, pre-approved loan promos, payment/collect requests, and failed/declined transactions. Non-spends are never stored as expenses.
- **Onboarding SMS step** — Step 1 ("Auto-capture UPI & Bank SMS") now shows an optional secondary action to enable SMS capture (`RECEIVE_SMS` + `READ_SMS`) alongside the existing notification listener path. Either path alone marks the step done so the user can proceed. `_PermissionStep` gains optional `secondaryActionLabel`/`secondaryDone`/`onSecondaryAction` params; `_stepDone` for step 1 is now `_capture || _sms`.
- **SMS runtime permission channel** — `MainActivity.kt` gains a `requestSmsPermission` method handler (requests both `RECEIVE_SMS` + `READ_SMS` at runtime) and `getCaptureStatus` now returns a `sms` boolean key alongside the existing `capture`/`notifications`/`battery` keys.
- **Full Notification & Background Automation Test Suite** — `test/capture_inbox_test.dart` added; `test/upi_parser_test.dart` & `test/transaction_filter_test.dart` expanded. Total: **187/187 tests passing**, 28 files, 0 analyzer warnings.
- **SMS & UPI Multi-Bank Parser Hardening** — robust regex cascade for HDFC Bank SMS balance formats, SBI transfer messages, Axis Bank credit card notifications, and refund messages with VPA cleaning.
- **Budget Threshold Alert Triggers** — automated push notifications when an auto-captured transaction pushes a category budget to ≥80% or >100%.
- **Diagnostic Unrecognized Queue** — unparsed financial messages stored into `unrecognized_inbox.jsonl` (circular buffer) for zero-data-loss diagnostics.
- **arm64 APK** — `app-arm64-v8a-release.apk` (28.3 MB) built debug-signed for sideloading. `build.gradle.kts` bumped to `0.2.7+9`. Auto-update trigger will prompt installed devices.

## [Site] — 2026-08-09

- **Mobile UI/UX pass (marketing site)** — the landing page (`site/index.html`, GitHub Pages) is now genuinely mobile-first:
  - **Mobile nav** — hamburger menu (≤820px) with slide-down panel, close on link tap / Esc, `aria-expanded`/`aria-controls`. Previously the 5-link nav + theme toggle overflowed a phone-width header.
  - **~99% lighter screenshots** — six 2048×3640 PNGs (~11.6 MB total) → responsive WebP (~10–30 KB each) with `srcset`/`sizes`. Hero `HOME` gets 480/900 w candidates, gallery uses 660 w.
  - **Readable on phones** — screenshot grid goes 2 columns at ≤820px and single column (max 280px) at ≤520px, so the screenshots are actually legible.
  - **Touch targets** — theme toggle 38→44px, nav toggle is 44px.
  - **Dark-mode consistency** — hero phone border now uses `--img-border` (was hard-coded white in dark mode).
  - **iOS Safari blur** — `-webkit-backdrop-filter` added for the sticky header + mobile nav.
  - **Social share** — new 1200×630 `site/social-card.jpg` (27 KB) replaces the 1.9 MB PNG for `og:image`/`twitter:image`.
  - **Reduced motion** — `prefers-reduced-motion` disables hover transforms + smooth scroll.
  - README screenshot table updated to WebP. Deploy unchanged (`.github/workflows/pages-deploy.yml` already stages `site/` + `screenshots/`).

## [v0.2.6] — 2026-08-09

- **Dark theme + theme mode** — full dark theme (warm near-black surfaces, same ₹-green identity) plus a Theme picker in Profile → Settings (Follow system / Light / Dark). Choice persists per-device in a JSON file (`theme_mode.json`, same pattern as app lock); startup loads it, `MaterialApp` wires `darkTheme` + `themeMode`. `lib/core/theme.dart` gains `kharchaDarkTheme()`; hardcoded whites replaced with scheme containers so both themes read correctly. `test/theme_mode_test.dart`.
- **In-app bug reporting** — Profile → Settings → **Report a bug**. Two channels: **Email** (recommended — prefilled `mailto:` to the owner with device/OS/version context, no account needed) or **In-app** (signed-in user writes the new `bug_reports` table on Supabase, migration 0005; owner reads in the dashboard Table Editor). No GitHub account required for reporters. `lib/data/bug_reporter.dart` + `test/bug_reporter_test.dart`.

## [v0.2.4] — 2026-08-09

- **Home redesign** (Cashew-inspired) — greeting header with your name ("Good evening, Akash"); Income this month + Spent today as sibling colored cards (mint income / red expense); compact 6-month spend trend card under the hero. Hero keeps the count-up ₹ panel, now with amber over-budget state.
- **Reports upgrade** — Income / Spent / Net summary strip at top (Net colors by sign); category pie slices show bold white percentage labels; month total in the pie center. Same data, read at a glance.

## [v0.2.3] — 2026-08-09

- **Auto-update** — app checks GitHub releases once per app open (throttled to **once/day auto + 3/hr manual** from Profile); prompts to download + install when a newer release with a real `kharcha-armv8a-release.apk` asset exists. `REQUEST_INSTALL_PACKAGES` + FileProvider in AndroidManifest, `installApk` + `getVersion` channel in MainActivity, `update_checker.dart` (semver compare, asset-size verify, silent-fail on 429/offline). `test/update_checker_test.dart` covers version comparison. Trigger = pubspec version bump; no bump = no prompt. Rate caps keep 1000 devices under GitHub's per-IP limit.
- **Name fix** — display name now reads `name` OR `full_name` from Supabase user metadata (Google OAuth stores `full_name`; the in-app edit writes `name`). Previously always fell back to "Kharcha user".
- **App lock fix** — returning from the biometric prompt no longer re-locks the screen; the lifecycle observer distinguishes the auth prompt's own background from a real user background (`_wasLockedAtPause`).
- **Home UX pass** — removed the misleading bell icon (it opened capture *settings*, not notifications); new pencil icon in the AppBar opens a manage sheet (categories, wallets, subscriptions, goals, credit/debt, split) without digging through Profile; Profile gains an **Auto-capture setup** tile that re-runs onboarding (capture/notifications/battery) anytime; sign-out now asks for confirmation before leaving.

## [v0.2.2] — 2026-08-09

- **Real release signing** — generated `kharcha-release.jks` keystore, wired via gitignored `android/key.properties`. Release builds sign with it (debug fallback only when key.properties absent). Fixes reinstall-over-upgrade failures; survives the Android 16 24h sideload wait.
- **Money precision audit** — every amount boundary routes through `parseAmount` (2dp rounding): add/quick-add expense, budget limit, wallet balance, savings goal target + add, debt amount, subscription amount, CSV import, and the UPI/bank notification parser (was raw `double.parse`, comma bug fixed). New `test/money_test.dart`.
- **Terms screen reachable pre-login** — router redirect whitelisted `/terms` so signed-out users aren't bounced to `/auth`.
- **Profile About section** — Akash Priyadarshi + GitHub profile/repo links (opens externally). `url_launcher` promoted to direct dep.
- **Android 16 prep** — SafeArea (bottom) on wallets/objectives/subscriptions pushed screens (gesture-nav bar can't clip the last item). AGP 8.11.1 / Gradle 8.14 / Kotlin 2.2.20 / Kotlin Compose 3.44.9 already satisfy the 16KB-page + targetSdk requirements.
- **Repo hygiene** — tracked `android/build/reports/*.html` artifact removed + `/android/build/` gitignored (was inflating GitHub language stats); README "For AI agents" quick-clone block removed.
- **Backup audit** — all user-entered tables sync (transactions, custom categories, budgets, wallets, recurring, objectives, debts). `rules`/`merchants`/`exchange_rates` + app-lock/onboarding flags stay local by design.

## [unreleased]

- **the legacy app Architecture Parity & Deep Upgrades** —
  1. *Full Backup JSON Export/Import*: Added `exportFullBackup` and `importJson` across [`lib/data/exporter.dart`](file:///C:/Users/saves/Desktop/kharcha/lib/data/exporter.dart) and [`lib/data/importer.dart`](file:///C:/Users/saves/Desktop/kharcha/lib/data/importer.dart) supporting full database snapshots (transactions, budgets, debts, recurring, goals, wallets, custom categories, and metadata) with automatic table restoration.
  2. *Flexible Multi-Source CSV Importer*: Enhanced `importCsv` to support case-insensitive headers, column aliases (`Merchant`, `Payee`, `Vendor`, `Amount`, `Total`, `Date`, `Description`, `Bank`, `UPI Ref`), and flexible date schemes (`dd/MM/yyyy`, `dd-MM-yyyy`, ISO).
  3. *Comprehensive Indian Merchant Categorizer*: Expanded `ruleMap` in [`lib/data/database.dart`](file:///C:/Users/saves/Desktop/kharcha/lib/data/database.dart) with over 80+ top Indian merchants and services (KFC, Starbucks, Namma Yatri, Fastag, Fuel/Petrol pumps, Ajio, Nykaa, Blinkit, Instamart, Netmeds, Tata 1mg, Tata Power, Indane Gas, etc.).
  4. *Raw UPI VPA & Merchant Name Normalization*: Upgraded `_cleanMerchant()` in [`lib/core/upi_parser.dart`](file:///C:/Users/saves/Desktop/kharcha/lib/core/upi_parser.dart) to automatically normalize ugly raw VPA handles (`paytmqr281001@paytm` $\rightarrow$ `Paytm Merchant`, `swiggy.orders@icici` $\rightarrow$ `Swiggy`).
  5. *Proactive Real-Time Budget Threshold Alerts*: Added `showBudgetThresholdAlert()` in [`lib/data/notifications.dart`](file:///C:/Users/saves/Desktop/kharcha/lib/data/notifications.dart) and category budget checker in `TransactionRepository`; auto-triggers high-priority push warnings when spending reaches $\ge 80\%$ or exceeds $100\%$ limit.
  6. *Multi-Token & Hashtag Search Engine*: Enhanced [`lib/core/transaction_filter.dart`](file:///C:/Users/saves/Desktop/kharcha/lib/core/transaction_filter.dart) to support multi-token queries and `#tag` searching in notes (e.g. `Swiggy #lunch`, `#goa2026`).
  7. *Unrecognized Message Diagnostic Queue*: Added `unrecognized_inbox.jsonl` queue in [`lib/data/capture_inbox.dart`](file:///C:/Users/saves/Desktop/kharcha/lib/data/capture_inbox.dart) capturing skipped financial messages for diagnostics.
  8. *Subscriptions Monthly Commitment Hero*: Added a live recurring commitment summary (`₹/mo committed`, active count, and due count) in [`lib/screens/subscriptions_screen.dart`](file:///C:/Users/saves/Desktop/kharcha/lib/screens/subscriptions_screen.dart).
  9. *Credit/Debt Ledger Filters & Settle UX*: Added pending/all filter toggle and strikethrough styling for settled records in [`lib/screens/debts_screen.dart`](file:///C:/Users/saves/Desktop/kharcha/lib/screens/debts_screen.dart).
- **Audit & Test Suite Hardening** — Full 26-file test suite passing (166/166 tests) with zero analyzer issues.
- **Live fixes (v0.2.2)** — (1) **UPI capture was dead: path mismatch.** Kotlin `UpiNotificationListener` wrote the inbox to `context.cacheDir` (`cache/`), Dart read `getApplicationCacheDirectory()` (`code_cache/`) — a different dir, so the inbox was never drained and every capture silently vanished. Dart now reads `getTemporaryDirectory()` (= `getCacheDir()`). (2) **Real-time capture** — inbox drained every 30s (was startup-only), so payments appear ~live while the app is open. (3) **Feature deletes now sync** — deleting a budget/wallet/recurring/objective/debt/custom category writes a tombstone (`deleted_features`, schema v11) that the SyncEngine drains as a remote DELETE + skips on pull; no more resurrection after reinstall. (4) **App lock fixed** — `MainActivity` is now `Kotlin ComposeFragmentActivity` (BiometricPrompt requires it for the biometric prompt; `Kotlin ComposeActivity` made `authenticate()` fail). (5) **Profile "Open source" → "Source"** — matches the all-rights-reserved LICENSE (view-only, no fork/copy/derivative/commercial).
- **Capture everything** — any app's notification with a ₹ amount is captured (UPI + bank + messaging); Dart parser gates on payment keywords so "bhej de ₹200" chats don't become expenses. Money IN captured too (income transactions). Schema v10, parser rework + tests.
- **Custom-category sync** — custom categories now push to Supabase (per-user rows, migration 0004), budgets/recurring translate category ids. Server `categories` seed (0003).
- **Android-only** — `windows/` scaffold removed permanently (single platform, README updated).
- **Full backup sync** — every feature table now syncs to Supabase (schema v9): budgets, wallets, recurring subscriptions, savings objectives, credit/debt ledger all get `dirty`/`remoteId` columns and push/pull with LWW. Server `categories` seed migration (0003) — budget push was failing FK 23503 because the server category table was never seeded. Budgets gain an `updated_at` LWW clock. Supabase migration 0002 adds the four new tables + RLS. SyncEngine pushes/pulls features after transactions; custom-category rows (no server mirror) stay local-only. Auto-backup timer in HomeShell — flushes dirty rows every 30s while the app is open, so a budget/edit reaches Supabase without waiting for a trigger.
- **UX audit pass** — categories grouped into expense/income sections; wallets tap no longer silently deletes (rename-only via edit); subscriptions gain delete-with-confirm + actionable empty state; debts/objectives deletes confirmed; transactions list shows income with a glyph badge (not color-only).
- **Vector Icons & App Launcher Redesign** — added `lucide_icons_flutter` (^3.1.15) for high-performance in-app category vector icons (`CategoryIcon` widget, fallback to emoji); redesigned launcher icon with an elite geometric **K+₹ Monogram Emblem** (3D chiseled off-white on `#0A6B4D` deep ink green) saved at `assets/icon/app_icon.png`. Authored by Antigravity AI Agent for Akash.
- **Release hardening** — Android-only (Windows scaffold removed); Gradle arm64 ABI filter + page-aligned native libs (`useLegacyPackaging=false`) → clean arm64 install (no "package invalid"). APK named `kharcha-armv8a-release.apk` on the v0.2.1 release. CI removed (on-demand build + release).
- **Cleanup** — removed Windows scaffold, `Platform.isAndroid` branches, Windows-only deps from lockfile; `.codegraph/` gitignored.
- **Onboarding redesign** — 4-step flow (value prop → capture → summaries → battery) with progress bar, one step at a time, live permission status from a new `getCaptureStatus` channel method (granted/denied visible, auto-advances), skip-all path. No more "Kharcha is set up" lie or fire-and-forget buttons.
- **Profile / reports / categories UX** — profile: edit-name inline dialog (persists to Supabase `user_metadata`); reports: pie total in center + trend tick out-of-range guard (crash fix); categories: expense/income segmented tabs + Lucide vector icons in tiles; terms screen: consent line + last-updated date; export always lands in Downloads; app lock supports PIN-only devices (`isDeviceSupported`).

## [v0.2.0] — 2026-08-08

- **Income support** (Cashew port) — transactions + categories carry `is_income`; income/expense toggle on quick-add + full add forms (green income, red expense); built-in income categories (Salary, Bonus, Gift, Other income); home hero shows green "Income this month" + red spend, recent tiles colored; transactions tab income/expense filter; spend/budget/trend aggregates exclude income; sync + export (`type` column) + import round-trip. Schema v6 → v7, Supabase `is_income` columns.
- **Permissions** — full manifest set (INTERNET/ACCESS_NETWORK_STATE, USE_BIOMETRIC, POST_NOTIFICATIONS, VIBRATE, storage legacy+modern, BIND_NOTIFICATION_LISTENER_SERVICE, WAKE_LOCK, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS). Onboarding now asks in-app: notification permission dialog + battery exemption prompt (no manual settings digging); startup notification prompt removed.
- **Release** — arm64 release APK.

## [v0.1.1] — in build

- **UPI capture fixes** — dedupe by identical text (60s window), amount scan on title+text, crash-guarded handler
- **CSV import** — kharcha export format, tolerant parse, upi_ref dedupe
- **Wallets + multi-currency** — wallet per transaction, per-wallet balance, add/edit/delete, 6 currencies + exchange rates
- **Recurring subscriptions** — due list, pay-one-tap with roll-forward, pause/resume
- **Savings objectives** — goal cards + progress, add saved amount
- **Bill splitter** — exact-sum integer paise split, one expense per person
- **Categories editor** — add/edit/delete custom categories (emoji + color), builtins read-only
- **Credit/Debt ledger** — lend/borrow with settle toggle, net-owed strip
- **Design pass** — ink-green on warm paper theme, display-numeral money, hero month count-up, caps section labels
- **Guest mode** — continue without Google (pre-release)
- Schema v2 → v6 (wallets/exchange_rates, recurring_transactions, objectives, debts)
- Arm64-only release build (debug-signed)

## [v0.1.0] — released

- Repo `AkashPriyadarshii/kharcha` created (private)
- Design, PRD, implementation plan, team docs, CLAUDE.md written
- Scope locked: 16 features (see `docs/prd.md` §7)
- Full app code (2026-08-08): Google sign-in, Room local DB + seed, manual entry + quick-add, rule-based categorization, UPI notification capture (Kotlin), Supabase sync, daily/weekly Hinglish notifications, 5-tab shell (Home / Transactions / Budget / Reports / Profile) with search + filters, charts, export CSV/JSON, app lock

---

## Planned future versions

- **v0.2.0** — SMS import (opt-in), recurring/subscription detection, savings goals, PDF export
- **v0.3.0** — family budget, financial health score, tax tags, multi-language, widgets
- **v1.0.0** — Play Store launch, premium tier