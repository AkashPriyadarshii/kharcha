package io.kharcha.nativeapp.ui

/**
 * Pure model for the first-run onboarding flow, ported from the JS
 * `OnboardingModal` (4 steps). Copy is the JS component's own wording; the
 * Android-only permission and scan machinery lives in `OnboardingScreen.kt`.
 *
 * No Compose imports: every decision here is JVM-unit-testable.
 */

/** JS flow length (`step: 1 | 2 | 3 | 4`). */
const val ONBOARDING_PAGE_COUNT = 4

/** What the flow should do when a page's control is pressed. */
enum class OnboardingAction { NEXT, BACK, COMPLETE }

/** One onboarding page: title, body paragraphs and its CTA labels. */
data class OnboardingPage(
    val title: String,
    val body: List<String> = emptyList(),
    /** Quieter boxed note rendered with the page's body. */
    val disclosure: String? = null,
    val primaryLabel: String,
    /** Page-specific second control; `null` when the page has none. */
    val secondaryLabel: String? = null,
)

/**
 * The four JS pages in order. Page 2 additionally renders the capture-access
 * card and page 3 the scan card; those are screen components, not model data.
 */
val ONBOARDING_PAGES: List<OnboardingPage> = listOf(
    OnboardingPage(
        title = "Welcome to Kharcha",
        body = listOf(
            "Track UPI, card, and bank spends automatically without manual spreadsheets.",
        ),
        disclosure = "Messages are read on this device only. Unrecognised ones wait in your " +
            "inbox — nothing is uploaded.",
        primaryLabel = "Continue",
        secondaryLabel = "Skip setup",
    ),
    OnboardingPage(
        title = "Check capture access",
        body = listOf(
            "Live alerts are captured on this device. Check these settings so new spends are " +
                "not missed.",
            "Kharcha reads bank and UPI transaction messages on this device to build your " +
                "ledger. Nothing is uploaded. Personal messages and OTPs are ignored.",
        ),
        primaryLabel = "Continue",
    ),
    OnboardingPage(
        title = "Scan recent messages",
        body = listOf(
            "Read recent bank and UPI messages on this device and pull out transactions.",
        ),
        primaryLabel = "Continue",
        secondaryLabel = "Skip for now",
    ),
    OnboardingPage(
        title = "Ready to go",
        disclosure = "No scan run yet. You can scan recent messages anytime from the SMS " +
            "check-up in Settings.",
        primaryLabel = "Start using Kharcha",
    ),
)

/** Keeps a page index inside the flow; a corrupt or stale index never crashes. */
fun clampOnboardingPage(index: Int): Int = index.coerceIn(0, ONBOARDING_PAGE_COUNT - 1)

fun nextOnboardingPage(index: Int): Int = clampOnboardingPage(index + 1)

fun previousOnboardingPage(index: Int): Int = clampOnboardingPage(index - 1)

fun isLastOnboardingPage(index: Int): Boolean =
    clampOnboardingPage(index) == ONBOARDING_PAGE_COUNT - 1

fun onboardingPage(index: Int): OnboardingPage = ONBOARDING_PAGES[clampOnboardingPage(index)]

/** JS header pill: `Step {step} of 4`, one-based. */
fun onboardingStepLabel(index: Int): String =
    "Step ${clampOnboardingPage(index) + 1} of $ONBOARDING_PAGE_COUNT"

/** Primary CTA: advance, except on the last page where it finishes the flow. */
fun primaryOnboardingAction(index: Int): OnboardingAction =
    if (isLastOnboardingPage(index)) OnboardingAction.COMPLETE else OnboardingAction.NEXT

/**
 * Secondary CTA per JS page: "Skip setup" finishes on page 1, "Skip for now"
 * advances on page 3, and pages 2/4 have none (they use Back instead).
 */
fun secondaryOnboardingAction(index: Int): OnboardingAction? = when (clampOnboardingPage(index)) {
    0 -> OnboardingAction.COMPLETE
    2 -> OnboardingAction.NEXT
    else -> null
}

/**
 * Visibility gate for the persisted flag. `null` means settings have not
 * hydrated yet (or the key is absent from the stream), so the flow stays
 * hidden until we know the user has not already seen it; only an explicit
 * `false` shows onboarding.
 */
fun shouldShowOnboarding(seen: Boolean?): Boolean = seen == false

// ---- Capture-access rows (page 2) ----

enum class OnboardingPermissionTone { OK, WARN, UNKNOWN }

data class OnboardingPermissionRow(
    val label: String,
    val status: String,
    val tone: OnboardingPermissionTone,
)

/** JS `PermissionRow`: Unavailable / On / Off with matching tones. */
fun onboardingPermissionRow(label: String, granted: Boolean?): OnboardingPermissionRow = when (granted) {
    null -> OnboardingPermissionRow(label, "Unavailable", OnboardingPermissionTone.UNKNOWN)
    true -> OnboardingPermissionRow(label, "On", OnboardingPermissionTone.OK)
    false -> OnboardingPermissionRow(label, "Off", OnboardingPermissionTone.WARN)
}

fun onboardingNotificationRow(listenerOn: Boolean?): OnboardingPermissionRow =
    onboardingPermissionRow("Notification access", listenerOn)

/** Battery wording differs from the On/Off rows: Unrestricted / Restricted. */
fun onboardingBatteryRow(unrestricted: Boolean?): OnboardingPermissionRow = when (unrestricted) {
    null -> OnboardingPermissionRow("Battery", "Unavailable", OnboardingPermissionTone.UNKNOWN)
    true -> OnboardingPermissionRow("Battery", "Unrestricted", OnboardingPermissionTone.OK)
    false -> OnboardingPermissionRow("Battery", "Restricted", OnboardingPermissionTone.WARN)
}

/** JS footer under the permission card: the stronger warning only when access is known-off. */
fun onboardingMessagesFooter(notificationOn: Boolean?): String =
    if (notificationOn == false) {
        "Notification access is off: new alerts won't be captured as they arrive. You can " +
            "scan anyway; some messages may be missed."
    } else {
        "You can scan anyway; some messages may be missed."
    }
