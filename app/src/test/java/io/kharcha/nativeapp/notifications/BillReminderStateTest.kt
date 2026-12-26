package io.kharcha.nativeapp.notifications

import io.kharcha.logic.BillReminderIntent
import io.kharcha.logic.BillReminderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillReminderStateTest {

    private fun intent(
        id: String = "br-0123abcd",
        kind: BillReminderKind = BillReminderKind.BILL,
        billKey: String = "bill-1",
        title: String = "Bill due today",
        body: String = "Electricity: \u20B9500 due on 2026-03-20.",
        fireAtMs: Long = 1_000_000L,
        dueMs: Long = 1_000_000L,
        dueDateKey: String = "2026-03-20",
        leadDays: Int? = 0,
        overdue: Boolean = false,
    ): BillReminderIntent = BillReminderIntent(
        id = id,
        kind = kind,
        billKey = billKey,
        merchant = "Electricity",
        title = title,
        body = body,
        amountPaise = 50_000L,
        minDuePaise = null,
        totalDuePaise = null,
        paidSincePaise = null,
        dueMs = dueMs,
        dueDateKey = dueDateKey,
        fireAtMs = fireAtMs,
        leadDays = leadDays,
        overdue = overdue,
        daysOverdue = if (overdue) 1L else 0L,
    )

    @Test
    fun channelConfigMatchesJsConstants() {
        val config = BillReminderNotificationState.channelConfig()
        assertEquals("bill-reminders", config.id)
        assertEquals("Bill reminders", config.name)
        assertEquals(4, config.importance) // IMPORTANCE_HIGH
        assertEquals("#22C58B", config.lightColor)
    }

    @Test
    fun contentForRejectsUnusableIntents() {
        assertNull(BillReminderNotificationState.contentFor(null))
        assertNull(BillReminderNotificationState.contentFor(intent(id = "   ")))
        assertNull(BillReminderNotificationState.contentFor(intent(title = "")))
        assertNull(BillReminderNotificationState.contentFor(intent(body = "")))
        assertNull(BillReminderNotificationState.contentFor(intent(fireAtMs = 0L)))
    }

    @Test
    fun contentForUsesIntentCopy() {
        val content = BillReminderNotificationState.contentFor(intent())
        assertNotNull(content)
        assertEquals("Bill due today", content!!.title)
        assertEquals("Electricity: \u20B9500 due on 2026-03-20.", content.body)
    }

    @Test
    fun billActionsOfferMarkPaidAndOpenPlan() {
        val actions = BillReminderNotificationState.actionsFor(intent(kind = BillReminderKind.BILL))
        assertEquals(
            listOf(
                BillReminderNotificationState.ACTION_MARK_PAID,
                BillReminderNotificationState.ACTION_OPEN_PLAN,
            ),
            actions.map { it.id },
        )
        assertEquals(listOf("Mark paid", "Open Plan"), actions.map { it.label })
    }

    @Test
    fun cardActionsOnlyOfferOpenPlan() {
        val actions = BillReminderNotificationState.actionsFor(intent(kind = BillReminderKind.CARD_DUE))
        assertEquals(listOf(BillReminderNotificationState.ACTION_OPEN_PLAN), actions.map { it.id })
    }

    @Test
    fun notificationIdIsStableAndPositive() {
        val first = BillReminderNotificationState.notificationIdFor("br-0123abcd")
        val second = BillReminderNotificationState.notificationIdFor("br-0123abcd")
        assertEquals(first, second)
        assertTrue(first > 0)
    }

    @Test
    fun notificationIdDiffersForDifferentReminders() {
        assertNotEquals(
            BillReminderNotificationState.notificationIdFor("br-0123abcd"),
            BillReminderNotificationState.notificationIdFor("br-ffff0000"),
        )
    }

    @Test
    fun requestCodesAreStableAndDistinctPerAction() {
        val open = BillReminderNotificationState.requestCodeFor("br-1", "open")
        val paid = BillReminderNotificationState.requestCodeFor(
            "br-1",
            BillReminderNotificationState.ACTION_MARK_PAID,
        )
        assertEquals(open, BillReminderNotificationState.requestCodeFor("br-1", "open"))
        assertTrue(open > 0)
        assertTrue(paid > 0)
        assertNotEquals(open, paid)
    }

    @Test
    fun permissionIsNeededOnlyOnApi33Plus() {
        assertFalse(BillReminderNotificationState.needsPostNotificationsPermission(32))
        assertTrue(BillReminderNotificationState.needsPostNotificationsPermission(33))
        assertTrue(BillReminderNotificationState.needsPostNotificationsPermission(36))
    }

    @Test
    fun cannotPostWhenNotificationsDisabled() {
        assertFalse(
            BillReminderNotificationState.canPostNotifications(
                sdkInt = 36,
                permissionGranted = true,
                notificationsEnabled = false,
            ),
        )
    }

    @Test
    fun permissionRequiredButMissingBlocksPost() {
        assertFalse(
            BillReminderNotificationState.canPostNotifications(
                sdkInt = 33,
                permissionGranted = false,
                notificationsEnabled = true,
            ),
        )
        assertTrue(
            BillReminderNotificationState.canPostNotifications(
                sdkInt = 33,
                permissionGranted = true,
                notificationsEnabled = true,
            ),
        )
        // Pre-13: no runtime permission, OS enabled flag alone decides.
        assertTrue(
            BillReminderNotificationState.canPostNotifications(
                sdkInt = 32,
                permissionGranted = false,
                notificationsEnabled = true,
            ),
        )
    }

    @Test
    fun dueWindowAcceptsLateFireWithinADay() {
        val now = 10L * 24L * 60L * 60L * 1000L
        assertTrue(BillReminderNotificationState.isDue(intent(fireAtMs = now - 23L * 60L * 60L * 1000L), now))
        assertTrue(BillReminderNotificationState.isDue(intent(fireAtMs = now), now))
    }

    @Test
    fun dueWindowRejectsFutureAndStaleFires() {
        val now = 10L * 24L * 60L * 60L * 1000L
        assertFalse(BillReminderNotificationState.isDue(intent(fireAtMs = now + 1L), now))
        assertFalse(BillReminderNotificationState.isDue(intent(fireAtMs = now - 25L * 60L * 60L * 1000L), now))
        assertFalse(BillReminderNotificationState.isDue(intent(fireAtMs = 0L), now))
        assertFalse(BillReminderNotificationState.isDue(null, now))
    }

    @Test
    fun overdueIsAlwaysDue() {
        val now = 10L * 24L * 60L * 60L * 1000L
        val overdue = intent(fireAtMs = now + 60_000L, leadDays = null, overdue = true)
        assertTrue(BillReminderNotificationState.isDue(overdue, now))
    }

    @Test
    fun dueTodayMatchesOnlyDueDayReminder() {
        val today = "2026-03-20"
        assertTrue(BillReminderNotificationState.isDueToday(intent(leadDays = 0), today))
        assertFalse(BillReminderNotificationState.isDueToday(intent(leadDays = 1), today))
        assertFalse(BillReminderNotificationState.isDueToday(intent(dueDateKey = "2026-03-21"), today))
        assertFalse(
            BillReminderNotificationState.isDueToday(
                intent(leadDays = null, overdue = true),
                today,
            ),
        )
        assertFalse(BillReminderNotificationState.isDueToday(null, today))
    }
}
