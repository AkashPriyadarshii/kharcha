package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    private fun entry(
        id: String,
        title: String,
        keywords: List<String> = emptyList(),
        section: String = "App",
    ): SettingsEntry = SettingsEntry(
        id = id,
        title = title,
        keywords = keywords,
        section = section,
        action = SettingsAction.None,
    )

    private fun ids(entries: List<SettingsEntry>, query: String): List<String> =
        searchSettings(entries, query).map { it.id }

    private fun settingsActionForTest(sectionId: String): SettingsAction =
        SettingsAction.OpenSettingsSection(sectionId)

    @Test
    fun `empty query returns all entries in registry order`() {
        val entries = listOf(entry("a", "Alpha"), entry("b", "Beta"))
        assertEquals(listOf("a", "b"), searchSettings(entries, "").map { it.id })
        assertEquals(listOf("a", "b"), searchSettings(entries, "   ").map { it.id })
        assertEquals(SETTINGS_REGISTRY.map { it.id }, searchSettings(SETTINGS_REGISTRY, "").map { it.id })
    }

    @Test
    fun `prefix outranks contains then registry order within rank`() {
        val entries = listOf(
            entry("contains", "Monthly Budget"),
            entry("prefix-b", "Budget Plan"),
            entry("prefix-a", "Budget Settings"),
            entry("keyword", "Other", listOf("budget")),
            entry("section", "Other Thing", emptyList(), "Budget stuff"),
        )
        assertEquals(
            listOf("prefix-b", "prefix-a", "contains", "keyword", "section"),
            ids(entries, "budget"),
        )
    }

    @Test
    fun `keyword-only match found and outranks section-only match`() {
        val entries = listOf(
            entry("section", "Plain", emptyList(), "Privacy"),
            entry("keyword", "Lock", listOf("fingerprint")),
        )
        assertEquals(listOf("keyword"), ids(entries, "fingerprint"))
        assertEquals(listOf("keyword"), ids(entries, "lock"))
    }

    @Test
    fun `multi-token AND every token must match somewhere combined`() {
        val entries = listOf(
            entry("both", "Export CSV", listOf("download")),
            entry("one", "Export JSON"),
            entry("split-match", "Export", listOf("csv"), "Data"),
        )
        assertEquals(listOf("both", "split-match"), ids(entries, "export csv"))
        assertEquals(listOf("both"), ids(entries, "export download"))
        assertEquals(emptyList<String>(), ids(entries, "csv missing"))
    }

    @Test
    fun `no match returns empty list`() {
        assertEquals(emptyList<SettingsEntry>(), searchSettings(SETTINGS_REGISTRY, "zzzqqq"))
    }

    @Test
    fun `case and whitespace insensitivity`() {
        val a = searchSettings(SETTINGS_REGISTRY, "  BiOmEtRiC   LOCK ")
        assertEquals(listOf("biometric-app-lock"), a.map { it.id })
        assertEquals(listOf("stealth-mode"), ids(SETTINGS_REGISTRY, "stealth"))
    }

    @Test
    fun `registry contains every modal-derived exact title`() {
        val titles = SETTINGS_REGISTRY.map { it.title }.toSet()
        val expected = listOf(
            "Notification Listener",
            "Scan SMS inbox",
            "Unrecognized messages",
            "Monthly Budget",
            "Appearance",
            "Stealth Mode",
            "Haptic Feedback",
            "Biometric App Lock",
            "Export transactions",
            "Backup JSON",
            "Restore JSON",
            "Import CSV",
            "Privacy & Data Policy",
            "Wipe Local Data",
            "Copy diagnostics",
            "Built by",
            "Report an issue",
            "Email the developer",
            "Support this project",
            "Website",
            "Source code",
            "Open-source licenses",
            "Last backup",
        )
        for (title in expected) assertTrue("missing title: $title", titles.contains(title))
    }

    @Test
    fun `registry contains route entries for existing screens`() {
        val byId = SETTINGS_REGISTRY.associateBy { it.id }
        assertEquals(SettingsAction.Route("/accounts"), byId["accounts"]?.action)
        assertEquals("Accounts", byId["accounts"]?.title)
        assertEquals(SettingsAction.Route("/reviews"), byId["period-reviews"]?.action)
        assertEquals(SettingsAction.Route("/calendar"), byId["spending-calendar"]?.action)
        assertTrue(byId["split"]?.action is SettingsAction.Route)
        assertTrue(byId["insights"]?.action is SettingsAction.Route)
        assertEquals("Period reviews", byId["period-reviews"]?.title)
        assertEquals("Spending calendar", byId["spending-calendar"]?.title)
    }

    @Test
    fun `v1_0_2 navigation targets are correct and complete`() {
        val titles = SETTINGS_REGISTRY.map { it.title }
        assertTrue(titles.contains("Unrecognized messages"))
        assertFalse(titles.contains("Unrecognized SMS"))
        assertEquals(1, titles.count { it == "Unrecognized messages" })
        assertTrue(titles.contains("Export transactions"))
        assertFalse(titles.contains("Export CSV"))
        assertTrue(titles.contains("Restore encrypted backup"))

        val byId = SETTINGS_REGISTRY.associateBy { it.id }
        assertEquals(settingsActionForTest("data"), byId["restore-encrypted-backup"]?.action)
    }

    @Test
    fun `ids are unique and kebab-case`() {
        val ids = SETTINGS_REGISTRY.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        val kebab = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
        for (id in ids) assertTrue(id, kebab.matches(id))
    }

    @Test
    fun `every open-settings-section target is a registered anchor on the merged profile screen`() {
        // Anchor ids registered on the single /profile ScrollView. Registration
        // sites: app/profile.tsx (identity card, appearance-relative +
        // preferences-card -> computed 'appearance', alerts/formats/progress
        // titles, accounts-categories/planning link groups) and
        // src/components/ProfileSettingsSections.tsx (capture, preferences,
        // data, about labels). Keep this list in sync with those call sites.
        val registeredAnchors = setOf(
            "identity",
            "capture",
            "preferences",
            "appearance",
            "alerts",
            "formats",
            "data",
            "progress",
            "about",
            "danger-zone",
            "accounts-categories",
            "planning",
        )
        for (e in SETTINGS_REGISTRY) {
            val action = e.action
            if (action is SettingsAction.OpenSettingsSection) {
                assertTrue(
                    "${e.id} targets unregistered anchor ${action.sectionId}",
                    registeredAnchors.contains(action.sectionId),
                )
            }
        }
        val byId = SETTINGS_REGISTRY.associateBy { it.id }
        // Appearance entry now targets the preferences section with the
        // 'appearance' row anchor (rowId), per the merged-profile contract.
        assertEquals(settingsActionForTest("preferences"), byId["appearance"]?.action)
        assertEquals("appearance", byId["appearance"]?.rowId)
    }

    @Suppress("USELESS_IS_CHECK")
    @Test
    fun `every entry has keywords array and string section`() {
        for (e in SETTINGS_REGISTRY) {
            assertTrue("${e.id} keywords must be an array", e.keywords is List<*>)
            assertTrue("${e.id} section must be a string", e.section is String)
            assertTrue("${e.id} section must be non-empty", e.section.isNotEmpty())
        }
    }

    @Test
    fun `merged profile new entries are findable with exact visible titles`() {
        val byId = SETTINGS_REGISTRY.associateBy { it.id }
        assertEquals("Burst alerts", byId["burst-alerts"]?.title)
        assertEquals("Late-night alerts", byId["late-night-alerts"]?.title)
        assertEquals("Weekly spike alerts", byId["weekly-spike-alerts"]?.title)
        assertEquals("Number format", byId["number-format"]?.title)
        assertEquals("Date format", byId["date-format"]?.title)
        assertEquals("App lock timeout", byId["app-lock-timeout"]?.title)
        assertEquals("Edit name", byId["edit-name"]?.title)
        val searchIds: (String) -> List<String> = { q -> searchSettings(SETTINGS_REGISTRY, q).map { it.id } }
        assertTrue(searchIds("burst").contains("burst-alerts"))
        assertTrue(searchIds("purchase spree").contains("burst-alerts"))
        assertTrue(searchIds("late night").contains("late-night-alerts"))
        assertTrue(searchIds("weekly spike").contains("weekly-spike-alerts"))
        assertTrue(searchIds("currency").contains("number-format"))
        assertTrue(searchIds("rupee").contains("number-format"))
        assertTrue(searchIds("number locale").contains("number-format"))
        assertTrue(searchIds("dmy").contains("date-format"))
        assertTrue(searchIds("date order").contains("date-format"))
        assertTrue(searchIds("auto lock").contains("app-lock-timeout"))
        assertTrue(searchIds("lock timeout").contains("app-lock-timeout"))
        assertTrue(searchIds("edit name").contains("edit-name"))
        assertEquals(49, SETTINGS_REGISTRY.size)
    }

    @Test
    fun `every open-settings-section entry carries a rowId`() {
        for (e in SETTINGS_REGISTRY) {
            val action = e.action
            if (action is SettingsAction.OpenSettingsSection) {
                val rowId = e.rowId
                assertNotNull("${e.id} missing rowId", rowId)
                assertTrue("${e.id} empty rowId", rowId!!.isNotEmpty())
            }
        }
    }

    @Test
    fun `consolidated rowId aliases land on the single browse rows`() {
        val byId = SETTINGS_REGISTRY.associateBy { it.id }
        for (id in listOf("export-csv", "backup-json", "encrypted-backup", "backup-reminder")) {
            assertEquals(id, "data-export", byId[id]?.rowId)
        }
        for (id in listOf("restore-json", "restore-encrypted-backup", "import-csv")) {
            assertEquals(id, "data-restore", byId[id]?.rowId)
        }
        for (id in listOf(
            "copy-diagnostics",
            "built-by",
            "report-an-issue",
            "email-the-developer",
            "support-this-project",
            "website",
            "source-code",
            "open-source-licenses",
            "last-backup",
        )) {
            assertEquals(id, "about", byId[id]?.rowId)
        }
        assertEquals("data-privacy", byId["privacy-data-policy"]?.rowId)
        assertEquals(settingsActionForTest("danger-zone"), byId["wipe-local-data"]?.action)
        assertEquals("wipe-local-data", byId["wipe-local-data"]?.rowId)
        assertEquals(settingsActionForTest("preferences"), byId["appearance"]?.action)
        assertEquals("appearance", byId["appearance"]?.rowId)
        assertEquals("app-lock-timeout", byId["app-lock-timeout"]?.rowId)
        assertEquals(settingsActionForTest("preferences"), byId["app-lock-timeout"]?.action)
        assertEquals("edit-name", byId["edit-name"]?.rowId)
        assertEquals(settingsActionForTest("identity"), byId["edit-name"]?.action)
        assertEquals("burst-alerts", byId["burst-alerts"]?.rowId)
        assertEquals(settingsActionForTest("alerts"), byId["burst-alerts"]?.action)
        assertEquals("number-format", byId["number-format"]?.rowId)
        assertEquals(settingsActionForTest("formats"), byId["number-format"]?.action)
        assertTrue(byId["import-statement"]?.action is SettingsAction.Route)
    }
}
