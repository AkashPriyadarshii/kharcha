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
        assertEquals(20, ids.size)
    }

    @Test
    fun everyRouteEntryMapsToADestination() {
        val routed = PROFILE_SEARCH_ENTRIES.filter { it.action is SettingsAction.Route }
        assertEquals(15, routed.size)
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
            it.action is SettingsAction.OpenSettingsSection
        }
        assertEquals(5, toggles.size)
        toggles.forEach { entry ->
            assertEquals(
                SettingsAction.OpenSettingsSection(APPEARANCE_SECTION_ID),
                entry.action,
            )
            assertEquals(APPEARANCE_SECTION_LABEL, entry.section)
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
        assertTrue("hide-amounts" in ids("hide amounts"))
        assertTrue("app-lock" in ids("lock"))
        assertTrue("app-lock" in ids("fingerprint"))
        assertTrue("spending-calendar" in ids("calendar"))
        assertTrue("net-worth" in ids("net worth"))
        assertTrue("import-statement" in ids("csv"))
        assertTrue("share-card" in ids("export"))
        assertTrue("sms-checkup" in ids("sms"))
        assertTrue("categories" in ids("custom category"))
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
