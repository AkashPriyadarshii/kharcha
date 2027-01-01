package io.kharcha.logic

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1:1 port of `src/utils/categoryColors.test.mjs` (5 JS tests). */
class CategoryColorsTest {

    private val DARK = listOf("#22C58B", "#60A5FA", "#FBBF24", "#FB7185", "#A78BFA")
    private val LIGHT = listOf("#0B6E4F", "#2563EB", "#B45309", "#DC2626", "#7C3AED")
    private val VIOLET = setOf("#A78BFA", "#7C3AED")

    @Test
    fun sameCategoryKeepsTheSameColourAcrossCallsAndOrders() {
        val cats = listOf("Food", "Groceries", "Transport", "Health", "Pets", "Subscriptions")
        val forward = cats.associateWith { CategoryColors.getCategoryColor(it, DARK) }
        val reverse = cats.reversed().associateWith { CategoryColors.getCategoryColor(it, DARK) }
        assertEquals(forward, reverse)
        for (c in cats) assertEquals(forward[c], CategoryColors.getCategoryColor(c, DARK))
    }

    @Test
    fun registeredCategoriesMirrorTransactionRowRingPositions0To3() {
        // Violet is the last ring entry in both palettes, so positions 0-3 are
        // unchanged after violet exclusion (TransactionRow.tsx CATEGORY_VISUALS).
        assertEquals(CategoryColors.getCategoryColor("Groceries", DARK), DARK[0])
        assertEquals(CategoryColors.getCategoryColor("Transport", DARK), DARK[1])
        assertEquals(CategoryColors.getCategoryColor("Travel", DARK), DARK[1])
        assertEquals(CategoryColors.getCategoryColor("Food", DARK), DARK[2])
        assertEquals(CategoryColors.getCategoryColor("Bills", DARK), DARK[2])
        assertEquals(CategoryColors.getCategoryColor("Health", DARK), DARK[3])
        assertEquals(CategoryColors.getCategoryColor("Food", LIGHT), LIGHT[2])
        assertEquals(CategoryColors.getCategoryColor("Health", LIGHT), LIGHT[3])
    }

    @Test
    fun violetIsNeverReturnedForKnownOrUnknownCategories() {
        val cats = listOf(
            "Food", "Groceries", "Transport", "Travel", "Subscriptions", "Bills",
            "Health", "Shopping", "Other", "Income", "Transfer", "Refund", "Loan",
            "Cash", "Coffee", "Pets", "Dining Out", "Misc Stuff", "zzz-custom", "",
        )
        for (palette in listOf(DARK, LIGHT)) {
            for (c in cats) {
                val colour = CategoryColors.getCategoryColor(c, palette)
                assertFalse("$c returned violet $colour", VIOLET.contains(colour.uppercase(Locale.ROOT)))
                assertTrue("$c returned $colour outside palette", palette.contains(colour))
            }
        }
    }

    @Test
    fun matchingIsCaseAndWhitespaceInsensitive() {
        assertEquals(CategoryColors.getCategoryColor("  food ", DARK), CategoryColors.getCategoryColor("Food", DARK))
        assertEquals(CategoryColors.getCategoryColor("GROCERIES", DARK), CategoryColors.getCategoryColor("Groceries", DARK))
    }

    @Test
    fun hashPathMatchesOracleRecordedColours() {
        // Values recorded from the JS oracle (getCategoryColor(c, DARK)), not invented:
        // these categories resolve to no registered ring index, so they exercise the hash path.
        assertEquals("#FB7185", CategoryColors.getCategoryColor("Pets", DARK))
        assertEquals("#60A5FA", CategoryColors.getCategoryColor("Subscriptions", DARK))
        assertEquals("#22C58B", CategoryColors.getCategoryColor("Dining Out", DARK))
        assertEquals("#FB7185", CategoryColors.getCategoryColor("Misc Stuff", DARK))
        assertEquals("#60A5FA", CategoryColors.getCategoryColor("zzz-custom", DARK))
        assertEquals("#60A5FA", CategoryColors.getCategoryColor("", DARK))
        // hash-path normalisation (test 4 resolves registered categories, so it never exercises this)
        assertEquals(
            CategoryColors.getCategoryColor("Pets", DARK),
            CategoryColors.getCategoryColor("  pets\t", DARK),
        )
    }

    @Test
    fun emptyOrVioletOnlyPaletteFallsBackInsteadOfReturningViolet() {
        assertEquals("#888888", CategoryColors.getCategoryColor("Food", emptyList()))
        assertEquals("#888888", CategoryColors.getCategoryColor("Food", listOf("#A78BFA")))
        assertEquals("#123456", CategoryColors.getCategoryColor("Food", listOf("#7C3AED"), "#123456"))
    }

    @Test
    fun eightColorPaletteGivesCoreCategoriesDistinctColors() {
        val eight = listOf(
            "#22C58B", "#60A5FA", "#FBBF24", "#FB7185",
            "#2DD4BF", "#38BDF8", "#FB923C", "#A3E635",
        )
        val cats = listOf("Groceries", "Transport", "Food", "Health", "Shopping", "Travel", "Bills", "Loan")
        val resolved = cats.map { CategoryColors.getCategoryColor(it, eight) }
        assertEquals(8, resolved.toSet().size)
    }
}
