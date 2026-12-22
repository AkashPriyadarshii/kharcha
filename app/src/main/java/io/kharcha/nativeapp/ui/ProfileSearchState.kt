package io.kharcha.nativeapp.ui

import io.kharcha.logic.SettingsAction
import io.kharcha.logic.SettingsEntry
import io.kharcha.logic.searchSettings

/**
 * Search catalogue for the Profile settings hub.
 *
 * Every navigable Profile row is one [SettingsEntry] with a stable id, the
 * exact on-screen title and the synonyms people actually type. Routes are the
 * native navigation route names, so [profileDestinationForRoute] is the single
 * place that turns a search hit back into the callback its row would run.
 *
 * Appearance toggles (dark theme, AMOLED, accent, hide amounts, app lock) and
 * the About rows carry [SettingsAction.OpenSettingsSection] instead of a
 * route. Documented choice for those hits: clear the query and scroll the
 * matching card (Appearance or About) into view, because a toggle or an
 * external link has no in-app destination and duplicating it inside the
 * results list would give two live controls for one row.
 */

/** Native destination behind one navigable Profile row. */
enum class ProfileDestination {
    REVIEW,
    UNRECOGNIZED,
    CAPTURE_STATUS,
    SMS_CHECKUP,
    RULES,
    CATEGORIES,
    LEARNED_CATEGORIES,
    PLAN,
    ACHIEVEMENTS,
    CALENDAR,
    REVIEWS,
    SHARE_CARD,
    ACCOUNTS,
    NET_WORTH,
    IMPORT_STATEMENT,
    EXCHANGE_RATES,
    REIMBURSEMENTS,
    LOANS,
}

/** Route name -> destination; mirrors the nav callbacks wired in KharchaAppShell. */
val PROFILE_ROUTE_DESTINATIONS: Map<String, ProfileDestination> = mapOf(
    "review" to ProfileDestination.REVIEW,
    "unrecognized" to ProfileDestination.UNRECOGNIZED,
    "settings-tracking" to ProfileDestination.CAPTURE_STATUS,
    "settings-sms-checkup" to ProfileDestination.SMS_CHECKUP,
    "rules" to ProfileDestination.RULES,
    "categories" to ProfileDestination.CATEGORIES,
    "learned-categories" to ProfileDestination.LEARNED_CATEGORIES,
    "plan" to ProfileDestination.PLAN,
    "achievements" to ProfileDestination.ACHIEVEMENTS,
    "calendar" to ProfileDestination.CALENDAR,
    "reviews" to ProfileDestination.REVIEWS,
    "share-card" to ProfileDestination.SHARE_CARD,
    "accounts" to ProfileDestination.ACCOUNTS,
    "net-worth" to ProfileDestination.NET_WORTH,
    "import-statement" to ProfileDestination.IMPORT_STATEMENT,
    // Hosted in place by ProfileScreen (no shell route); see openDestination there.
    "exchange-rates" to ProfileDestination.EXCHANGE_RATES,
    "reimbursements" to ProfileDestination.REIMBURSEMENTS,
    "loans" to ProfileDestination.LOANS,
)

fun profileDestinationForRoute(route: String): ProfileDestination? =
    PROFILE_ROUTE_DESTINATIONS[route]

/** Destination for a search hit, or null for an appearance toggle. */
fun profileDestinationFor(entry: SettingsEntry): ProfileDestination? =
    (entry.action as? SettingsAction.Route)?.let { profileDestinationForRoute(it.route) }

const val APPEARANCE_SECTION_ID = "appearance"
const val APPEARANCE_SECTION_LABEL = "Appearance"
const val ABOUT_SECTION_ID = "about"
const val ABOUT_SECTION_LABEL = "About"

private fun routeEntry(
    id: String,
    title: String,
    section: String,
    route: String,
    keywords: List<String>,
): SettingsEntry = SettingsEntry(
    id = id,
    title = title,
    keywords = keywords,
    section = section,
    action = SettingsAction.Route(route),
)

private fun appearanceEntry(id: String, title: String, keywords: List<String>): SettingsEntry =
    SettingsEntry(
        id = id,
        title = title,
        keywords = keywords,
        section = APPEARANCE_SECTION_LABEL,
        action = SettingsAction.OpenSettingsSection(APPEARANCE_SECTION_ID),
    )

private fun aboutEntry(id: String, title: String, keywords: List<String>): SettingsEntry =
    SettingsEntry(
        id = id,
        title = title,
        keywords = keywords,
        section = ABOUT_SECTION_LABEL,
        action = SettingsAction.OpenSettingsSection(ABOUT_SECTION_ID),
    )

/**
 * Ordered like the screen: Money, then Data, then Capture, then Appearance,
 * then About. Blank-query results keep this order; ranked queries reorder by
 * match quality.
 */
val PROFILE_SEARCH_ENTRIES: List<SettingsEntry> = listOf(
    routeEntry(
        id = "review-inbox",
        title = "Review inbox",
        section = "Money",
        route = "review",
        keywords = listOf("review", "inbox", "queue", "needs review", "unsorted", "low confidence"),
    ),
    routeEntry(
        id = "plan",
        title = "Plan",
        section = "Money",
        route = "plan",
        keywords = listOf("planning", "bills", "budgets", "goals"),
    ),
    routeEntry(
        id = "spending-calendar",
        title = "Spending calendar",
        section = "Money",
        route = "calendar",
        keywords = listOf("calendar", "daily", "spending", "days", "heatmap"),
    ),
    routeEntry(
        id = "achievements",
        title = "Achievements",
        section = "Money",
        route = "achievements",
        keywords = listOf("achievements", "badges", "milestones", "streak"),
    ),
    routeEntry(
        id = "period-reviews",
        title = "Reviews",
        section = "Money",
        route = "reviews",
        keywords = listOf("review", "month", "week", "year", "compare", "summary", "period"),
    ),
    routeEntry(
        id = "share-card",
        title = "Share card",
        section = "Money",
        route = "share-card",
        keywords = listOf("share", "card", "summary", "image", "png", "export"),
    ),
    routeEntry(
        id = "exchange-rates",
        title = "Exchange rates",
        section = "Money",
        route = "exchange-rates",
        keywords = listOf("exchange", "currency", "usd", "rate", "convert", "forex", "inr"),
    ),
    routeEntry(
        id = "reimbursements",
        title = "Reimbursements",
        section = "Money",
        route = "reimbursements",
        keywords = listOf("reimburse", "reimbursement", "owed", "owe", "settle", "person"),
    ),
    routeEntry(
        id = "loans",
        title = "Loans & EMIs",
        section = "Money",
        route = "loans",
        keywords = listOf("loan", "emi", "interest", "amortization", "borrow", "lender", "installment"),
    ),
    routeEntry(
        id = "categories",
        title = "Categories",
        section = "Data",
        route = "categories",
        keywords = listOf("categories", "custom category", "hide category", "show category", "add category"),
    ),
    routeEntry(
        id = "learned-categories",
        title = "Learned categories",
        section = "Data",
        route = "learned-categories",
        keywords = listOf("learned", "merchant", "remembered category", "auto category", "forget merchant"),
    ),
    routeEntry(
        id = "accounts",
        title = "Accounts",
        section = "Data",
        route = "accounts",
        keywords = listOf("bank", "accounts", "balances", "wallets", "cards"),
    ),
    routeEntry(
        id = "net-worth",
        title = "Net worth",
        section = "Data",
        route = "net-worth",
        keywords = listOf("net", "worth", "assets", "liabilities", "wealth"),
    ),
    routeEntry(
        id = "import-statement",
        title = "Import statement",
        section = "Data",
        route = "import-statement",
        keywords = listOf("import", "csv", "statement", "upload", "ledger"),
    ),
    routeEntry(
        id = "unrecognized-messages",
        title = "Unrecognized messages",
        section = "Capture",
        route = "unrecognized",
        keywords = listOf("unrecognized", "inbox", "missed", "sms", "unparsed", "unknown"),
    ),
    routeEntry(
        id = "capture-status",
        title = "Capture status",
        section = "Capture",
        route = "settings-tracking",
        keywords = listOf("tracking", "capture", "listener", "notification", "status"),
    ),
    routeEntry(
        id = "sms-checkup",
        title = "SMS check-up",
        section = "Capture",
        route = "settings-sms-checkup",
        keywords = listOf("sms", "scan", "check-up", "checkup", "messages"),
    ),
    routeEntry(
        id = "smart-rules",
        title = "Smart rules",
        section = "Capture",
        route = "rules",
        keywords = listOf("rules", "automation", "auto", "smart"),
    ),
    appearanceEntry(
        id = "dark-theme",
        title = "Dark theme",
        keywords = listOf("theme", "dark", "light", "mode", "night"),
    ),
    appearanceEntry(
        id = "amoled-black",
        title = "AMOLED black",
        keywords = listOf("amoled", "oled", "black", "dark", "theme", "battery"),
    ),
    appearanceEntry(
        id = "dynamic-color",
        title = "Dynamic color",
        keywords = listOf("dynamic", "material you", "wallpaper", "monet", "android 12", "color"),
    ),
    appearanceEntry(
        id = "profile-icon",
        title = "Profile icon",
        keywords = listOf("avatar", "icon", "glyph", "emoji", "profile", "picture"),
    ),
    appearanceEntry(
        id = "accent",
        title = "Accent",
        keywords = listOf("accent", "color", "colour", "theme", "tint"),
    ),
    appearanceEntry(
        id = "hide-amounts",
        title = "Hide amounts",
        keywords = listOf("hide amounts", "privacy", "stealth", "hide", "hidden", "blur", "mask"),
    ),
    appearanceEntry(
        id = "app-lock",
        title = "App lock",
        keywords = listOf("app lock", "lock", "security", "fingerprint", "face", "pin", "unlock"),
    ),
    aboutEntry(
        id = "copy-diagnostics",
        title = "Copy diagnostics",
        keywords = listOf("diagnostics", "debug", "version", "device info", "copied"),
    ),
    aboutEntry(
        id = "built-by",
        title = "Built by",
        keywords = listOf("developer", "author", "about", "akash"),
    ),
    aboutEntry(
        id = "report-an-issue",
        title = "Report an issue",
        keywords = listOf("bug", "issue", "problem", "support", "github"),
    ),
    aboutEntry(
        id = "email-the-developer",
        title = "Email the developer",
        keywords = listOf("email", "contact", "developer", "mail"),
    ),
    aboutEntry(
        id = "support-this-project",
        title = "Support this project",
        keywords = listOf("support", "donate", "help", "contribute", "coffee"),
    ),
    aboutEntry(
        id = "website",
        title = "Website",
        keywords = listOf("web", "site", "online", "link"),
    ),
    aboutEntry(
        id = "source-code",
        title = "Source code",
        keywords = listOf("code", "github", "repository", "open source"),
    ),
)

/** Ranked hits for [query]; a blank query returns the full catalogue in screen order. */
fun profileSearchResults(query: String): List<SettingsEntry> =
    rankProfileEntries(PROFILE_SEARCH_ENTRIES, query)

/** Test seam: the same ranking over any catalogue. */
fun rankProfileEntries(entries: List<SettingsEntry>, query: String): List<SettingsEntry> =
    searchSettings(entries, query)
