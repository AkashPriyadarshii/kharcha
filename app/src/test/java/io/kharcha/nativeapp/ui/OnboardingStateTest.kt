package io.kharcha.nativeapp.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnboardingStateTest {

    @Test
    fun pageModelHasTheFourJsPages() {
        assertEquals(4, ONBOARDING_PAGES.size)
        assertEquals(
            listOf(
                "Welcome to Kharcha",
                "Check capture access",
                "Scan recent messages",
                "Ready to go",
            ),
            ONBOARDING_PAGES.map { it.title },
        )
        assertEquals(ONBOARDING_PAGE_COUNT, ONBOARDING_PAGES.size)
    }

    @Test
    fun pageModelKeepsJsCtaLabels() {
        assertEquals(listOf("Continue", "Continue", "Continue", "Start using Kharcha"), ONBOARDING_PAGES.map { it.primaryLabel })
        assertEquals(listOf("Skip setup", null, "Skip for now", null), ONBOARDING_PAGES.map { it.secondaryLabel })
    }

    @Test
    fun clampKeepsIndexInRange() {
        assertEquals(0, clampOnboardingPage(-3))
        assertEquals(0, clampOnboardingPage(0))
        assertEquals(2, clampOnboardingPage(2))
        assertEquals(3, clampOnboardingPage(3))
        assertEquals(3, clampOnboardingPage(99))
    }

    @Test
    fun nextAdvancesAndStopsAtTheLastPage() {
        assertEquals(1, nextOnboardingPage(0))
        assertEquals(2, nextOnboardingPage(1))
        assertEquals(3, nextOnboardingPage(2))
        assertEquals(3, nextOnboardingPage(3))
    }

    @Test
    fun previousGoesBackAndStopsAtTheFirstPage() {
        assertEquals(2, previousOnboardingPage(3))
        assertEquals(1, previousOnboardingPage(2))
        assertEquals(0, previousOnboardingPage(1))
        assertEquals(0, previousOnboardingPage(0))
    }

    @Test
    fun lastPageOnlyAtTheFinalIndex() {
        assertEquals(false, isLastOnboardingPage(0))
        assertEquals(false, isLastOnboardingPage(2))
        assertEquals(true, isLastOnboardingPage(3))
        assertEquals(true, isLastOnboardingPage(7))
    }

    @Test
    fun pageLookupClampsInsteadOfCrashing() {
        assertEquals("Welcome to Kharcha", onboardingPage(-1).title)
        assertEquals("Ready to go", onboardingPage(9).title)
    }

    @Test
    fun stepLabelIsOneBased() {
        assertEquals("Step 1 of 4", onboardingStepLabel(0))
        assertEquals("Step 3 of 4", onboardingStepLabel(2))
        assertEquals("Step 4 of 4", onboardingStepLabel(3))
        assertEquals("Step 4 of 4", onboardingStepLabel(9))
    }

    @Test
    fun shouldShowOnboardingWaitsForHydrationAndHidesWhenSeen() {
        // null = flag not hydrated yet: never flash onboarding over a seen user.
        assertEquals(false, shouldShowOnboarding(null))
        assertEquals(true, shouldShowOnboarding(false))
        assertEquals(false, shouldShowOnboarding(true))
    }

    @Test
    fun primaryActionCompletesOnlyOnTheLastPage() {
        assertEquals(OnboardingAction.NEXT, primaryOnboardingAction(0))
        assertEquals(OnboardingAction.NEXT, primaryOnboardingAction(2))
        assertEquals(OnboardingAction.COMPLETE, primaryOnboardingAction(3))
    }

    @Test
    fun secondaryActionsMatchTheJsFlow() {
        assertEquals(OnboardingAction.COMPLETE, secondaryOnboardingAction(0))
        assertNull(secondaryOnboardingAction(1))
        assertEquals(OnboardingAction.NEXT, secondaryOnboardingAction(2))
        assertNull(secondaryOnboardingAction(3))
    }

    @Test
    fun permissionRowsMapGrantStates() {
        assertEquals(
            OnboardingPermissionRow("Read messages", "Unavailable", OnboardingPermissionTone.UNKNOWN),
            onboardingPermissionRow("Read messages", null),
        )
        assertEquals(
            OnboardingPermissionRow("Read messages", "On", OnboardingPermissionTone.OK),
            onboardingPermissionRow("Read messages", true),
        )
        assertEquals(
            OnboardingPermissionRow("Read messages", "Off", OnboardingPermissionTone.WARN),
            onboardingPermissionRow("Read messages", false),
        )
        assertEquals("Notification access", onboardingNotificationRow(false).label)
    }

    @Test
    fun batteryRowUsesUnrestrictedWording() {
        assertEquals("Unavailable", onboardingBatteryRow(null).status)
        assertEquals("Unrestricted", onboardingBatteryRow(true).status)
        assertEquals("Restricted", onboardingBatteryRow(false).status)
        assertEquals(OnboardingPermissionTone.WARN, onboardingBatteryRow(false).tone)
    }

    @Test
    fun messagesFooterWarnsOnlyWhenNotificationAccessIsKnownOff() {
        assertEquals(
            "You can scan anyway; some messages may be missed.",
            onboardingMessagesFooter(null),
        )
        assertEquals(
            "You can scan anyway; some messages may be missed.",
            onboardingMessagesFooter(true),
        )
        assertEquals(
            "Notification access is off: new alerts won't be captured as they arrive. " +
                "You can scan anyway; some messages may be missed.",
            onboardingMessagesFooter(false),
        )
    }

    @Test
    fun storeMemoryFallbackPersistsSeenBothWays() = runBlocking {
        assertEquals("onboarding.seen.v1", ONBOARDING_SEEN_KEY)
        val store = OnboardingStore(settingsStore = null)
        assertEquals(false, store.seenFlow().first())
        store.setSeen(true)
        assertEquals(true, store.seenFlow().first())
        store.setSeen(false)
        assertEquals(false, store.seenFlow().first())
    }
}
