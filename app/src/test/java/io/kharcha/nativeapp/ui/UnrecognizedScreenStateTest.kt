package io.kharcha.nativeapp.ui

import io.kharcha.engine.InboxItem
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnrecognizedScreenStateTest {

    private fun item(
        id: Long,
        status: String = "pending",
        sender: String = "SENDER",
        body: String = "body",
        receivedMs: Long = 0L,
    ) = InboxItem(id = id, sender = sender, body = body, receivedMs = receivedMs, status = status)

    @Test
    fun countsGroupByStatusIncludingZeros() {
        val counts = inboxCounts(
            listOf(
                item(1, status = "pending"),
                item(2, status = "pending"),
                item(3, status = "taught"),
                item(4, status = "dismissed"),
                item(5, status = "unknown-status"),
            ),
        )
        assertEquals(2, counts[InboxFilter.WAITING])
        assertEquals(1, counts[InboxFilter.TAUGHT])
        assertEquals(1, counts[InboxFilter.DISMISSED])

        val empty = inboxCounts(emptyList())
        InboxFilter.entries.forEach { assertEquals(0, empty[it]) }
    }

    @Test
    fun filterKeepsOnlyTheSelectedStatusInOrder() {
        val items = listOf(
            item(1, status = "taught"),
            item(2, status = "pending"),
            item(3, status = "pending"),
            item(4, status = "dismissed"),
        )
        assertEquals(listOf(2L, 3L), filterInbox(items, InboxFilter.WAITING).map { it.id })
        assertEquals(listOf(1L), filterInbox(items, InboxFilter.TAUGHT).map { it.id })
        assertEquals(listOf(4L), filterInbox(items, InboxFilter.DISMISSED).map { it.id })
        assertTrue(filterInbox(emptyList(), InboxFilter.WAITING).isEmpty())
    }

    @Test
    fun snippetCollapsesWhitespaceAndKeepsShortBodies() {
        assertEquals("Short body", inboxSnippet("Short body"))
        assertEquals("a b c", inboxSnippet("  a\n\n b\tc  "))
    }

    @Test
    fun snippetTruncatesWithEllipsisAtTheCap() {
        assertEquals("abcd…", inboxSnippet("abcdefgh", maxChars = 5))
        assertEquals(5, inboxSnippet("abcdefgh", maxChars = 5).length)
        // Never longer than the cap, even at degenerate sizes.
        assertEquals("…", inboxSnippet("abcdefgh", maxChars = 1))
        assertEquals("", inboxSnippet("abcdefgh", maxChars = 0))
    }

    @Test
    fun relativeTimeBucketsMatchTheJsScreen() {
        val zone = ZoneId.of("UTC")
        val now = Instant.parse("2026-01-10T12:00:00Z").toEpochMilli()
        val minute = 60_000L
        val hour = 60 * minute
        val day = 24 * hour

        assertEquals("Just now", relativeTime(now, now, zone))
        assertEquals("5m ago", relativeTime(now - 5 * minute, now, zone))
        assertEquals("2h ago", relativeTime(now - 2 * hour, now, zone))
        assertEquals("Yesterday", relativeTime(now - 25 * hour, now, zone))
        assertEquals("7 Jan", relativeTime(now - 3 * day, now, zone))
        // Future timestamps (clock skew) degrade to "Just now", never negative text.
        assertEquals("Just now", relativeTime(now + hour, now, zone))
    }

    @Test
    fun pendingRowsOfferOutcomeAndDismiss() {
        val actions = inboxActionAvailability("pending", busy = false)
        assertTrue(actions.canMarkOutcome)
        assertTrue(actions.canDismiss)
        assertFalse(actions.canReopen)
        assertTrue(actions.hasAny)
    }

    @Test
    fun resolvedRowsOnlyOfferReopen() {
        listOf("taught", "dismissed").forEach { status ->
            val actions = inboxActionAvailability(status, busy = false)
            assertFalse(actions.canMarkOutcome)
            assertFalse(actions.canDismiss)
            assertTrue(actions.canReopen)
        }
        val unknown = inboxActionAvailability("weird", busy = false)
        assertFalse(unknown.hasAny)
    }

    @Test
    fun busyDisablesEveryAction() {
        listOf("pending", "taught", "dismissed").forEach { status ->
            assertFalse(inboxActionAvailability(status, busy = true).hasAny)
        }
    }

    @Test
    fun labelsFallBackHonestly() {
        assertEquals("Unknown sender", senderLabel("   "))
        assertEquals("HDFC", senderLabel(" HDFC "))
        assertEquals("Waiting", statusLabel("pending"))
        assertEquals("custom-status", statusLabel("custom-status"))
    }
}
