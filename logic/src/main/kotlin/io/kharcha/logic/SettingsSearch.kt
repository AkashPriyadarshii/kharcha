package io.kharcha.logic

import java.util.Locale

sealed interface SettingsAction {
    data class Route(val route: String) : SettingsAction
    data class OpenSettingsSection(val sectionId: String) : SettingsAction
    data object None : SettingsAction
}

data class SettingsEntry(
    val id: String,
    val title: String,
    val keywords: List<String>,
    val section: String,
    /**
     * Browse-row anchor a search tap lands on (registered via the same
     * offset map as sections). Defaults to the entry id; consolidated
     * browse rows (data-export, data-restore, about) alias several
     * entries onto one physical row. Required on every
     * open-settings-section entry.
     */
    val rowId: String? = null,
    val action: SettingsAction,
)

private fun settingsSection(sectionId: String): SettingsAction =
    SettingsAction.OpenSettingsSection(sectionId)

/**
 * Searchable registry of every settings row and jump target.
 * Modal-derived titles are the exact user-visible labels from the
 * profile settings modal (groups: ON-DEVICE CAPTURE, PREFERENCES,
 * DATA, ABOUT, shown title-cased here) plus its About section.
 */
val SETTINGS_REGISTRY: List<SettingsEntry> = listOf(
    // Identity (merged profile card)
    SettingsEntry(
        id = "edit-name",
        rowId = "edit-name",
        title = "Edit name",
        keywords = listOf("name", "profile name", "rename", "display name"),
        section = "Identity",
        action = settingsSection("identity"),
    ),
    // Capture (modal group: ON-DEVICE CAPTURE)
    SettingsEntry(
        id = "notification-listener",
        rowId = "notification-listener",
        title = "Notification Listener",
        keywords = listOf("sms", "capture", "tracking", "automatic", "bank alerts", "listener"),
        section = "Capture",
        action = settingsSection("capture"),
    ),
    SettingsEntry(
        id = "scan-30d-sms",
        rowId = "scan-30d-sms",
        title = "Scan SMS inbox",
        keywords = listOf("sms", "scan", "history", "backfill", "import sms"),
        section = "Capture",
        action = settingsSection("capture"),
    ),
    SettingsEntry(
        id = "sms-checkup",
        title = "SMS check-up",
        keywords = listOf("sms", "scan", "checkup"),
        section = "Capture",
        action = SettingsAction.Route("/settings-sms-checkup"),
    ),
    SettingsEntry(
        id = "capture-status",
        title = "Capture status",
        keywords = listOf("tracking", "capture", "listener"),
        section = "Capture",
        action = SettingsAction.Route("/settings-tracking"),
    ),
    SettingsEntry(
        id = "unrecognized-messages",
        title = "Unrecognized messages",
        keywords = listOf("unrecognized", "inbox", "missed", "sms", "unparsed", "unknown"),
        section = "Capture",
        action = SettingsAction.Route("/unrecognized"),
    ),
    SettingsEntry(
        id = "smart-rules",
        title = "Smart rules",
        keywords = listOf("rules", "automation"),
        section = "Capture",
        action = SettingsAction.Route("/rules"),
    ),
    // Preferences (modal group: PREFERENCES)
    SettingsEntry(
        id = "monthly-budget",
        rowId = "monthly-budget",
        title = "Monthly Budget",
        keywords = listOf("budget", "limit", "spending limit", "monthly limit"),
        section = "Preferences",
        action = settingsSection("preferences"),
    ),
    SettingsEntry(
        id = "appearance",
        rowId = "appearance",
        title = "Appearance",
        keywords = listOf("theme", "dark", "light", "mode"),
        section = "Preferences",
        action = settingsSection("preferences"),
    ),
    SettingsEntry(
        id = "stealth-mode",
        rowId = "stealth-mode",
        title = "Stealth Mode",
        keywords = listOf("hide", "hidden", "privacy", "blur", "amounts"),
        section = "Preferences",
        action = settingsSection("preferences"),
    ),
    SettingsEntry(
        id = "haptic-feedback",
        rowId = "haptic-feedback",
        title = "Haptic Feedback",
        keywords = listOf("vibration", "haptics", "buzz"),
        section = "Preferences",
        action = settingsSection("preferences"),
    ),
    SettingsEntry(
        id = "biometric-app-lock",
        rowId = "biometric-app-lock",
        title = "Biometric App Lock",
        keywords = listOf("fingerprint", "lock", "security", "unlock", "face"),
        section = "Preferences",
        action = settingsSection("preferences"),
    ),
    // Alerts (merged profile section)
    SettingsEntry(
        id = "burst-alerts",
        rowId = "burst-alerts",
        title = "Burst alerts",
        keywords = listOf("burst", "purchase spree", "spree", "alerts", "several purchases"),
        section = "Alerts",
        action = settingsSection("alerts"),
    ),
    SettingsEntry(
        id = "late-night-alerts",
        rowId = "late-night-alerts",
        title = "Late-night alerts",
        keywords = listOf("late night", "night", "alerts", "11pm", "spending"),
        section = "Alerts",
        action = settingsSection("alerts"),
    ),
    SettingsEntry(
        id = "weekly-spike-alerts",
        rowId = "weekly-spike-alerts",
        title = "Weekly spike alerts",
        keywords = listOf("weekly", "spike", "alerts", "unusual week"),
        section = "Alerts",
        action = settingsSection("alerts"),
    ),
    // Formats (merged profile section)
    SettingsEntry(
        id = "number-format",
        rowId = "number-format",
        title = "Number format",
        keywords = listOf("currency", "rupee", "number locale", "numbering", "indian", "international", "grouping"),
        section = "Formats",
        action = settingsSection("formats"),
    ),
    SettingsEntry(
        id = "date-format",
        rowId = "date-format",
        title = "Date format",
        keywords = listOf("dmy", "mdy", "date order", "day month year", "iso"),
        section = "Formats",
        action = settingsSection("formats"),
    ),
    SettingsEntry(
        id = "app-lock-timeout",
        rowId = "app-lock-timeout",
        title = "App lock timeout",
        keywords = listOf("lock timeout", "auto lock", "timeout", "lock", "security"),
        section = "Preferences",
        action = settingsSection("preferences"),
    ),
    // Data (modal group: DATA)
    SettingsEntry(
        id = "export-csv",
        rowId = "data-export",
        title = "Export transactions",
        keywords = listOf("Export CSV", "csv", "download", "spreadsheet", "export"),
        section = "Data",
        action = settingsSection("data"),
    ),
    SettingsEntry(
        id = "backup-json",
        rowId = "data-export",
        title = "Backup JSON",
        keywords = listOf("backup", "export", "json", "download"),
        section = "Data",
        action = settingsSection("data"),
    ),
    SettingsEntry(
        id = "encrypted-backup",
        rowId = "data-export",
        title = "Export encrypted backup",
        keywords = listOf("encrypted backup", "backup schedule", "backup reminder", "passphrase", "schedule", "remind"),
        section = "Data",
        action = settingsSection("data"),
    ),
    SettingsEntry(
        id = "restore-encrypted-backup",
        rowId = "data-restore",
        title = "Restore encrypted backup",
        keywords = listOf("encrypted backup", "restore", "passphrase", "recover"),
        section = "Data",
        action = settingsSection("data"),
    ),
    SettingsEntry(
        id = "backup-reminder",
        rowId = "data-export",
        title = "Remind me to back up",
        keywords = listOf("backup schedule", "backup reminder", "encrypted backup", "schedule", "remind", "due"),
        section = "Data",
        action = settingsSection("data"),
    ),
    SettingsEntry(
        id = "restore-json",
        rowId = "data-restore",
        title = "Restore JSON",
        keywords = listOf("restore", "backup", "json", "import"),
        section = "Data",
        action = settingsSection("data"),
    ),
    SettingsEntry(
        id = "import-csv",
        rowId = "data-restore",
        title = "Import CSV",
        keywords = listOf("csv", "upload", "import", "spreadsheet", "ledger"),
        section = "Data",
        action = settingsSection("data"),
    ),
    SettingsEntry(
        id = "import-statement",
        title = "Import statement",
        keywords = listOf("import", "csv", "statement"),
        section = "Data",
        action = SettingsAction.Route("/import-statement"),
    ),
    SettingsEntry(
        id = "privacy-data-policy",
        rowId = "data-privacy",
        title = "Privacy & Data Policy",
        keywords = listOf("privacy", "policy", "data", "on-device", "personal data"),
        section = "Data",
        action = settingsSection("data"),
    ),
    SettingsEntry(
        id = "wipe-local-data",
        rowId = "wipe-local-data",
        title = "Wipe Local Data",
        keywords = listOf("delete", "erase", "wipe", "reset", "danger"),
        section = "Danger zone",
        action = settingsSection("danger-zone"),
    ),
    // About (modal About section)
    SettingsEntry(
        id = "copy-diagnostics",
        rowId = "about",
        title = "Copy diagnostics",
        keywords = listOf("diagnostics", "debug", "version", "device info"),
        section = "About",
        action = settingsSection("about"),
    ),
    SettingsEntry(
        id = "built-by",
        rowId = "about",
        title = "Built by",
        keywords = listOf("developer", "author", "about"),
        section = "About",
        action = settingsSection("about"),
    ),
    SettingsEntry(
        id = "report-an-issue",
        rowId = "about",
        title = "Report an issue",
        keywords = listOf("bug", "issue", "problem", "support"),
        section = "About",
        action = settingsSection("about"),
    ),
    SettingsEntry(
        id = "email-the-developer",
        rowId = "about",
        title = "Email the developer",
        keywords = listOf("email", "contact", "developer", "mail"),
        section = "About",
        action = settingsSection("about"),
    ),
    SettingsEntry(
        id = "support-this-project",
        rowId = "about",
        title = "Support this project",
        keywords = listOf("support", "donate", "help", "contribute"),
        section = "About",
        action = settingsSection("about"),
    ),
    SettingsEntry(
        id = "website",
        rowId = "about",
        title = "Website",
        keywords = listOf("web", "site", "online"),
        section = "About",
        action = settingsSection("about"),
    ),
    SettingsEntry(
        id = "source-code",
        rowId = "about",
        title = "Source code",
        keywords = listOf("code", "github", "repository", "open source"),
        section = "About",
        action = settingsSection("about"),
    ),
    SettingsEntry(
        id = "open-source-licenses",
        rowId = "about",
        title = "Open-source licenses",
        keywords = listOf("licenses", "notices", "credits", "open source"),
        section = "About",
        action = settingsSection("about"),
    ),
    SettingsEntry(
        id = "last-backup",
        rowId = "about",
        title = "Last backup",
        keywords = listOf("backup", "last", "timestamp", "export"),
        section = "About",
        action = settingsSection("about"),
    ),
    // Existing routes / tabs reachable from the app
    SettingsEntry(
        id = "accounts",
        title = "Accounts",
        keywords = listOf("bank", "accounts", "balances", "wallets"),
        section = "Accounts & categories",
        action = SettingsAction.Route("/accounts"),
    ),
    SettingsEntry(
        id = "net-worth",
        title = "Net worth",
        keywords = listOf("net", "worth", "assets", "liabilities"),
        section = "Accounts & categories",
        action = SettingsAction.Route("/networth"),
    ),
    SettingsEntry(
        id = "categories",
        title = "Categories",
        keywords = listOf("categories", "custom category", "hide category", "show category", "add category"),
        section = "Accounts & categories",
        action = SettingsAction.Route("/categories"),
    ),
    SettingsEntry(
        id = "learned-categories",
        title = "Learned categories",
        keywords = listOf("learned", "merchant", "forget merchant", "remembered category", "auto category"),
        section = "Accounts & categories",
        action = SettingsAction.Route("/learned-categories"),
    ),
    SettingsEntry(
        id = "review-inbox",
        title = "Review inbox",
        keywords = listOf("review", "inbox", "queue", "needs review", "unsorted", "unrecognized", "low confidence"),
        section = "Planning",
        action = SettingsAction.Route("/review-inbox"),
    ),
    SettingsEntry(
        id = "period-reviews",
        title = "Period reviews",
        keywords = listOf("review", "month", "week", "year", "compare", "delta"),
        section = "Planning",
        action = SettingsAction.Route("/reviews"),
    ),
    SettingsEntry(
        id = "share-card",
        title = "Share card",
        keywords = listOf("share", "card", "summary", "image", "period", "png", "export"),
        section = "Planning",
        action = SettingsAction.Route("/share-card"),
    ),
    SettingsEntry(
        id = "spending-calendar",
        title = "Spending calendar",
        keywords = listOf("calendar", "daily", "spending", "days"),
        section = "Planning",
        action = SettingsAction.Route("/calendar"),
    ),
    SettingsEntry(
        id = "plan",
        title = "Plan",
        keywords = listOf("bills", "budgets", "goals"),
        section = "Planning",
        action = SettingsAction.Route("/plan"),
    ),
    SettingsEntry(
        id = "split",
        title = "Split",
        keywords = listOf("split bill", "share", "friends", "settle", "group expense"),
        section = "Planning",
        action = SettingsAction.Route("/(tabs)/split"),
    ),
    SettingsEntry(
        id = "insights",
        title = "Insights",
        keywords = listOf("insights", "trends", "forecast", "analysis", "charts"),
        section = "Planning",
        action = SettingsAction.Route("/(tabs)/insights"),
    ),
    SettingsEntry(
        id = "achievements",
        title = "Achievements",
        keywords = listOf("achievements", "badges", "milestones"),
        section = "Planning",
        action = SettingsAction.Route("/achievements"),
    ),
)

private fun rankOf(entry: SettingsEntry, query: String): Int {
    val title = entry.title.lowercase(Locale.ROOT)
    if (title.startsWith(query)) return 0
    if (title.contains(query)) return 1
    if (entry.keywords.any { it.lowercase(Locale.ROOT).contains(query) }) return 2
    if (entry.section.lowercase(Locale.ROOT).contains(query)) return 3
    return 4
}

private data class RankedEntry(val entry: SettingsEntry, val rank: Int, val index: Int)

fun searchSettings(entries: List<SettingsEntry>, query: String): List<SettingsEntry> {
    // JS: query.trim().toLowerCase().replace(/\s+/g, ' ')
    val normalized = JsCompat.collapseWhitespace(JsCompat.trimJs(query).lowercase(Locale.ROOT))
    if (normalized.isEmpty()) return entries.toList()
    val tokens = normalized.split(' ')
    val matched = mutableListOf<RankedEntry>()
    entries.forEachIndexed { index, entry ->
        val haystacks = mutableListOf(entry.title.lowercase(Locale.ROOT), entry.section.lowercase(Locale.ROOT))
        entry.keywords.forEach { haystacks.add(it.lowercase(Locale.ROOT)) }
        val allTokensMatch = tokens.all { token -> haystacks.any { it.contains(token) } }
        if (allTokensMatch) matched.add(RankedEntry(entry, rankOf(entry, normalized), index))
    }
    // JS Array.sort is stable (ES2019); Kotlin sortedWith/sortWith is stable too.
    matched.sortWith(compareBy({ it.rank }, { it.index }))
    return matched.map { it.entry }
}
