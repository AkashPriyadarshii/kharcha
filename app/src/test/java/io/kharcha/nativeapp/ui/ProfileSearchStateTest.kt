package io.kharcha.nativeapp.ui

import io.kharcha.logic.SettingsAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSearchStateTest {

    private fun ids(query: String): List<String> = profileSearchResults(query).map { it.id }

    @Test
    fun catalogueHasUniqueIds() {
        val ids = PROFILE_SEARCH_ENTRIES.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        assertEquals(32, ids.size)
    }

    @Test
    fun everyRouteEntryMapsToADestination() {
        val routed = PROFILE_SEARCH_ENTRIES.filter { it.action is SettingsAction.Route }
        assertEquals(18, routed.size)
        routed.forEach { entry ->
            assertNotNull("unmapped route on ${entry.id}", profileDestinationFor(entry))
        }
        assertEquals(
            ProfileDestination.entries.toSet(),
            routed.mapNotNull { profileDestinationFor(it) }.toSet(),
        )
        assertNull(profileDestinationForRoute("not-a-route"))
    }

    @Test
    fun appearanceEntriesOpenTheAppearanceSection() {
        val toggles = PROFILE_SEARCH_ENTRIES.filter {
            it.action is SettingsAction.OpenSettingsSection && it.section == APPEARANCE_SECTION_LABEL
        }
        assertEquals(7, toggles.size)
        toggles.forEach { entry ->
            assertEquals(
                SettingsAction.OpenSettingsSection(APPEARANCE_SECTION_ID),
                entry.action,
            )
            assertNull(profileDestinationFor(entry))
        }
    }

    @Test
    fun aboutEntriesOpenTheAboutSection() {
        val about = PROFILE_SEARCH_ENTRIES.filter {
            it.action is SettingsAction.OpenSettingsSection && it.section == ABOUT_SECTION_LABEL
        }
        assertEquals(
            setOf(
                "copy-diagnostics",
                "built-by",
                "report-an-issue",
                "email-the-developer",
                "support-this-project",
                "website",
                "source-code",
            ),
            about.map { it.id }.toSet(),
        )
        about.forEach { entry ->
            assertEquals(SettingsAction.OpenSettingsSection(ABOUT_SECTION_ID), entry.action)
            assertNull(profileDestinationFor(entry))
        }
    }

    @Test
    fun blankQueryReturnsTheWholeCatalogueInScreenOrder() {
        val expected = PROFILE_SEARCH_ENTRIES.map { it.id }
        assertEquals(expected, ids(""))
        assertEquals(expected, ids("   "))
        assertEquals(expected, ids("\n\t "))
    }

    @Test
    fun keywordSynonymsFindTheirEntries() {
        assertTrue("dark-theme" in ids("dark"))
        assertTrue("dynamic-color" in ids("wallpaper"))
        assertTrue("profile-icon" in ids("avatar"))
        assertTrue("hide-amounts" in ids("hide amounts"))
        assertTrue("app-lock" in ids("lock"))
        assertTrue("app-lock" in ids("fingerprint"))
        assertTrue("spending-calendar" in ids("calendar"))
        assertTrue("net-worth" in ids("net worth"))
        assertTrue("import-statement" in ids("csv"))
        assertTrue("share-card" in ids("export"))
        assertTrue("exchange-rates" in ids("exchange"))
        assertTrue("exchange-rates" in ids("currency"))
        assertTrue("reimbursements" in ids("reimburse"))
        assertTrue("reimbursements" in ids("owed"))
        assertTrue("loans" in ids("emi"))
        assertTrue("loans" in ids("loan"))
        assertTrue("sms-checkup" in ids("sms"))
        assertTrue("categories" in ids("custom category"))
        assertTrue("report-an-issue" in ids("bug"))
        assertTrue("email-the-developer" in ids("mail"))
        assertTrue("support-this-project" in ids("donate"))
        assertTrue("website" in ids("web"))
        assertTrue("source-code" in ids("github"))
        assertTrue("copy-diagnostics" in ids("diagnostics"))
        assertTrue("built-by" in ids("akash"))
    }

    @Test
    fun inPlaceSubScreensResolveToTheirDestinations() {
        // ProfileScreen hosts these in place; the hit must map to the same toggle.
        assertEquals(
            ProfileDestination.EXCHANGE_RATES,
            profileDestinationFor(PROFILE_SEARCH_ENTRIES.first { it.id == "exchange-rates" }),
        )
        assertEquals(
            ProfileDestination.REIMBURSEMENTS,
            profileDestinationFor(PROFILE_SEARCH_ENTRIES.first { it.id == "reimbursements" }),
        )
        assertEquals(
            ProfileDestination.LOANS,
            profileDestinationFor(PROFILE_SEARCH_ENTRIES.first { it.id == "loans" }),
        )
    }

    @Test
    fun multiWordQueryRequiresEveryToken() {
        val ids = ids("learned merchant")
        assertTrue("learned-categories" in ids)
        // "merchant" alone matches the same entry, "merchant calendar" must not.
        assertTrue(ids("merchant calendar").isEmpty())
    }

    @Test
    fun noMatchReturnsEmpty() {
        assertTrue(profileSearchResults("zzzqqq").isEmpty())
    }

    @Test
    fun titleMatchesRankBeforeKeywordMatches() {
        // "Plan" is an exact title prefix; only catalogue order distinguishes ties.
        assertEquals("plan", ids("plan").first())
        // Review inbox and Reviews both start with "review"; screen order wins the tie.
        val reviewIds = ids("review")
        assertEquals("review-inbox", reviewIds.first())
        assertTrue("period-reviews" in reviewIds)
    }

    @Test
    fun queryIsTrimmedAndCaseInsensitive() {
        assertEquals(ids("sms check"), ids("  SMS   CHECK  "))
    }

    @Test
    fun entriesHaveRenderableTitlesSectionsAndKeywords() {
        PROFILE_SEARCH_ENTRIES.forEach { entry ->
            assertTrue(entry.id.isNotBlank())
            assertTrue(entry.title.isNotBlank())
            assertTrue(entry.section.isNotBlank())
            assertTrue(entry.keywords.isNotEmpty())
        }
    }
}
