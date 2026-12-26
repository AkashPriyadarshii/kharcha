package io.kharcha.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure celebration decisions. The overlay itself (Canvas confetti, animation
 * scale) is deliberately not tested here: everything it renders comes from the
 * helpers below, and JVM tests cannot draw a frame.
 */
class AchievementCelebrationTest {

    @Test
    fun queueKeepsUnlockOrder() {
        assertEquals(
            listOf("first-transaction", "week-of-logging", "month-of-logging"),
            celebrationQueue(
                listOf("first-transaction", "week-of-logging", "month-of-logging"),
                emptyList(),
            ),
        )
    }

    @Test
    fun queueExcludesAlreadyCelebrated() {
        assertEquals(
            listOf("week-of-logging"),
            celebrationQueue(
                listOf("first-transaction", "week-of-logging", "month-of-logging"),
                listOf("first-transaction", "month-of-logging"),
            ),
        )
    }

    @Test
    fun queueDeduplicatesAndSanitizes() {
        assertEquals(
            listOf("first-transaction", "week-of-logging"),
            celebrationQueue(
                listOf(
                    "first-transaction",
                    " first-transaction ",
                    "bad id!",
                    "",
                    "week-of-logging",
                ),
                emptyList(),
            ),
        )
    }

    @Test
    fun queueIsEmptyWhenNothingUnlockedOrNothingNew() {
        assertTrue(celebrationQueue(emptyList(), emptyList()).isEmpty())
        assertTrue(celebrationQueue(listOf("first-transaction"), listOf("first-transaction")).isEmpty())
    }

    @Test
    fun markCelebratedMergesWithoutDuplicates() {
        assertEquals(listOf("a", "b"), markCelebrated(listOf("a"), "b"))
        assertEquals(listOf("a", "b"), markCelebrated(listOf("a", "b"), "a"))
        assertEquals(listOf("a", "b"), markCelebrated(listOf("a", "b"), "   "))
    }

    @Test
    fun markCelebratedSanitizesExistingJunk() {
        assertEquals(
            listOf("a", "b"),
            markCelebrated(listOf("a", "bad id!", "a", ""), "b"),
        )
    }

    @Test
    fun markCelebratedKeepsNewestWhenCapIsReached() {
        val full = (0 until 200).map { "id-$it" }
        val next = markCelebrated(full, "new-id")

        assertEquals(200, next.size)
        assertTrue("new-id" in next)
        assertTrue("id-0" !in next)
        assertEquals("id-1", next.first())
    }

    @Test
    fun markedAchievementIsNotQueuedAgain() {
        val celebrated = markCelebrated(emptyList(), "first-transaction")
        assertEquals(
            listOf("week-of-logging"),
            celebrationQueue(listOf("first-transaction", "week-of-logging"), celebrated),
        )
    }

    @Test
    fun decodeCelebratedDropsJunkAndDuplicates() {
        assertEquals(
            listOf("first-transaction", "week-of-logging"),
            decodeCelebrated(
                " first-transaction, ,bad id!, first-transaction,\u0000,week-of-logging ",
            ),
        )
    }

    @Test
    fun decodeCelebratedHandlesEmptyInput() {
        assertTrue(decodeCelebrated(null).isEmpty())
        assertTrue(decodeCelebrated("").isEmpty())
        assertTrue(decodeCelebrated(" , , ").isEmpty())
    }

    @Test
    fun encodeCelebratedRoundTripsAndIsCompact() {
        val ids = listOf("first-transaction", "week-of-logging")
        assertEquals(ids, decodeCelebrated(encodeCelebrated(ids)))
        assertEquals(
            "week-of-logging,first-transaction",
            encodeCelebrated(listOf("week-of-logging", "first-transaction", "week-of-logging")),
        )
    }

    @Test
    fun confettiParticlesAreDeterministicAndBounded() {
        val pieces = confettiParticles(seed = 42)

        assertEquals(pieces, confettiParticles(seed = 42))
        assertNotEquals(pieces, confettiParticles(seed = 43))
        assertTrue(pieces.size in 40..60)
        assertTrue(pieces.all { it.xStart in 0f..1f && it.size > 0f && it.aspect > 0f })
    }

    @Test
    fun confettiCountIsClampedToDensityBand() {
        assertEquals(40, confettiParticles(seed = 1, count = 3).size)
        assertEquals(60, confettiParticles(seed = 1, count = 500).size)
    }
}
