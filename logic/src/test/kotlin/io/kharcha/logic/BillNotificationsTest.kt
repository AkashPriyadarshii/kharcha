package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Ported from kharcha/src/utils/billNotifications.test.mjs.
 *
 * Per-test ledger (JS # -> status):
 * | #  | status | note |
 * |----|--------|------|
 * | 1  | ported | buildRequestDateTriggerAtFireAtMsBestEffortReminderIdInData |
 * | 2  | ported | buildRequestInvalidIntentsYieldNullNeverHalfBuilt; undefined/id:42/body:null/NaN sub-cases are unrepresentable in the typed API |
 * | 3  | ported | planSchedulesMissingDesiredCancelsStaleOursOnlyKeepsForeignAndDesired |
 * | 4  | ported | planDedupesDesiredIntentsByIdAndDropsInvalidOnes |
 * | 5  | ported | overdueOnceEverLifecycleScheduledKeptWhilePendingNeverRescheduled (plan level); async schedule order PORT-LATER in an app adapter test |
 * | 6  | ported | overdueAlreadyScheduledUnpersistedKeyIsAdoptedNotDuplicated (plan level) |
 * | 7  | ported | differentDueDateSameBillIsDifferentOverdueKey (plan level) |
 * | 8  | PORT-LATER | prepare/list-before-cancel/schedule ordering needs the expo port; will live in an app adapter test with a fake port |
 * | 9  | PORT-LATER | schedule-failure propagation needs the expo port; will live in an app adapter test with a fake port |
 * | 10 | ported | wipePlanCancelsEveryOursNeverForeign (plan level) |
 * | 11 | PORT-LATER | permission prompt/channel ordering needs the expo port; will live in an app adapter test |
 * | 12 | PORT-LATER | concurrent sync serialization needs the expo sync queue; will live in an app adapter test |
 * | 13 | ported | storeHelpersOverdueKeyFormatAgreesWithAdapter (+ sanitizeOverdueFiredKeysBoundaries) |
 * | 14 | JUSTIFIED-SKIP | scans billNotifications.ts source; replacement: Android inexact-alarm/channel manifest audit |
 * | 15 | JUSTIFIED-SKIP | scans Insights RN screen; replacement: UI test for tap-only prompt + focus/foreground resync |
 * | 16 | JUSTIFIED-SKIP | scans RN store + Insights; replacement: store persistence test |
 * | 17 | JUSTIFIED-SKIP | scans app.json expo plugin; replacement: Android manifest/channel audit |
 *
 * :logic has no coroutines dependency, so the async port orchestration is not
 * representable here; the pure plan-level behaviour it relies on is covered.
 */
class BillNotificationsTest {
    private fun at(y: Int, m: Int, day: Int, h: Int): Long =
        LocalDateTime.of(y, m, day, h, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val DUE = at(2026, 2, 10, 12) // 2026-02-10 noon local
    private val FIRE = at(2026, 2, 9, 9) // due-1d 09:00 local

    private fun intent(
        id: String = "br-aaaa0001",
        title: String = "Bill due tomorrow",
        body: String = "Netflix: ₹649.00 due on 2026-02-10.",
        fireAtMs: Long = FIRE,
        overdue: Boolean = false,
        dueDateKey: String = "2026-02-10",
    ) = BillReminderIntent(
        id = id,
        kind = BillReminderKind.BILL,
        billKey = "b1",
        merchant = "Netflix",
        title = title,
        body = body,
        amountPaise = 64900L,
        minDuePaise = null,
        totalDuePaise = null,
        paidSincePaise = null,
        dueMs = DUE,
        dueDateKey = dueDateKey,
        fireAtMs = fireAtMs,
        leadDays = 1,
        overdue = overdue,
        daysOverdue = if (overdue) 3L else 0L,
    )

    private fun scheduled(reminderId: String, identifier: String) = BillScheduledNotificationLike(
        identifier = identifier,
        content = BillNotificationContentLike(title = "x", body = "y", data = mapOf("reminderId" to reminderId)),
        trigger = mapOf("type" to "date", "date" to FIRE),
    )

    private fun overdueIntent(
        id: String = "br-bbbb0002",
        dueDateKey: String = "2026-02-10",
    ) = intent(id = id, overdue = true, dueDateKey = dueDateKey)

    @Test
    fun buildRequestDateTriggerAtFireAtMsBestEffortReminderIdInData() {
        val req = buildBillNotificationRequest(intent())
        assertNotNull(req)
        req!!
        assertEquals("Bill due tomorrow", req.content.title)
        assertEquals("Netflix: ₹649.00 due on 2026-02-10.", req.content.body)
        assertEquals(mapOf("reminderId" to "br-aaaa0001"), req.content.data)
        assertEquals("date", req.trigger.type)
        assertEquals(FIRE, req.trigger.date)
        // inexact delivery only - never alarmClock/exact
        assertEquals("bestEffort", req.trigger.delivery)
        assertEquals(BILL_REMINDER_CHANNEL_ID, req.trigger.channelId)
    }

    @Test
    fun buildRequestInvalidIntentsYieldNullNeverHalfBuilt() {
        // JS also passes undefined (same as null here), id: 42, body: null and
        // fireAtMs: NaN - unrepresentable in the typed Kotlin API.
        assertNull(buildBillNotificationRequest(null))
        assertNull(buildBillNotificationRequest(intent(id = "")))
        assertNull(buildBillNotificationRequest(intent(title = "")))
        assertNull(buildBillNotificationRequest(intent(body = "")))
        assertNull(buildBillNotificationRequest(intent(fireAtMs = 0)))
        assertNull(buildBillNotificationRequest(intent(fireAtMs = -5)))
    }

    @Test
    fun planSchedulesMissingDesiredCancelsStaleOursOnlyKeepsForeignAndDesired() {
        val desired = intent()
        val plan = planBillReminderSync(
            listOf(desired),
            listOf(
                scheduled("br-deadbeef", "stale-ours"),
                scheduled("br-aaaa0001", "already-1"),
                scheduled("br-aaaa0001", "already-2"), // duplicate copy of a desired id
                BillScheduledNotificationLike(
                    "foreign-1",
                    BillNotificationContentLike("hi", "there", mapOf("url" to "/x")),
                    null,
                ),
                BillScheduledNotificationLike(
                    "foreign-2",
                    BillNotificationContentLike("hi", "there", mapOf("reminderId" to "other-1")),
                    null,
                ),
                BillScheduledNotificationLike("foreign-3", BillNotificationContentLike("hi", "there", null), null),
                BillScheduledNotificationLike("foreign-4", null, null),
            ),
            emptyList(),
        )
        assertEquals(listOf("already-2", "stale-ours"), plan.toCancelIdentifiers.sorted())
        assertFalse(plan.toCancelIdentifiers.contains("foreign-1"))
        assertFalse(plan.toCancelIdentifiers.contains("foreign-2"))
        assertFalse(plan.toCancelIdentifiers.contains("foreign-3"))
        assertFalse(plan.toCancelIdentifiers.contains("foreign-4"))
        // first copy of a desired id is kept
        assertFalse(plan.toCancelIdentifiers.contains("already-1"))
        // already-scheduled desired is not re-scheduled
        assertEquals(emptyList<String>(), plan.toSchedule.map { it.intent.id })
    }

    @Test
    fun planDedupesDesiredIntentsByIdAndDropsInvalidOnes() {
        val plan = planBillReminderSync(
            listOf(intent(), intent(), intent(id = ""), intent(id = "br-cccc0003", fireAtMs = -1)),
            emptyList(),
            emptyList(),
        )
        assertEquals(listOf("br-aaaa0001"), plan.toSchedule.map { it.intent.id })
        assertEquals(FIRE, plan.toSchedule[0].request.trigger.date)
    }

    @Test
    fun storeHelpersOverdueKeyFormatAgreesWithAdapter() {
        // Keys the adapter builds from intents must survive the boundary sanitizer.
        val keys = listOf(
            billReminderOverdueKey("b1", "2026-02-10")!!,
            billReminderOverdueKey("cardacct:hdfc••1234", "2026-02-12")!!,
        )
        assertEquals(keys, sanitizeBillReminderOverdueFiredKeys(keys))
    }

    @Test
    fun sanitizeOverdueFiredKeysBoundaries() {
        val valid = "b1|2026-02-10"
        assertEquals(emptyList<String>(), sanitizeBillReminderOverdueFiredKeys("not-a-list"))
        assertEquals(emptyList<String>(), sanitizeBillReminderOverdueFiredKeys(listOf("b1\u0000x|2026-02-10")))
        assertNull(billReminderOverdueKey("b1\u0000x", "2026-02-10"))
        assertNull(billReminderOverdueKey("a".repeat(121), "2026-02-10"))
        assertEquals(listOf(valid), sanitizeBillReminderOverdueFiredKeys(listOf(valid, valid)))
        val capped = sanitizeBillReminderOverdueFiredKeys((1..501).map { "b$it|2026-02-10" })
        assertEquals(BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX, capped.size)
        assertEquals("b2|2026-02-10", capped.first())
        assertEquals("b501|2026-02-10", capped.last())
    }

    @Test
    fun overdueOnceEverLifecycleScheduledKeptWhilePendingNeverRescheduled() {
        val od = overdueIntent()
        val key = billReminderOverdueKey(od.billKey, od.dueDateKey)!!
        assertEquals("b1|2026-02-10", key) // golden from the JS oracle

        // Sync 1: overdue intent is scheduled and reported as newly fired.
        val p1 = planBillReminderSync(listOf(od), emptyList(), emptyList())
        assertEquals(listOf(od.id), p1.toSchedule.map { it.intent.id })
        assertEquals(listOf(key), p1.newlyFiredOverdueKeys)

        // Sync 2: pending copy is kept (not cancelled, not duplicated) even though the key is fired.
        val p2 = planBillReminderSync(listOf(od), listOf(scheduled(od.id, "existing-1")), listOf(key))
        assertEquals(emptyList<BillReminderToSchedule>(), p2.toSchedule)
        assertEquals(emptyList<String>(), p2.toCancelIdentifiers)
        assertEquals(emptyList<String>(), p2.newlyFiredOverdueKeys)

        // Sync 3: the copy fired on device - once-ever, no re-schedule.
        val p3 = planBillReminderSync(listOf(od), emptyList(), listOf(key))
        assertEquals(emptyList<BillReminderToSchedule>(), p3.toSchedule)
        assertEquals(emptyList<String>(), p3.newlyFiredOverdueKeys)
    }

    @Test
    fun overdueAlreadyScheduledUnpersistedKeyIsAdoptedNotDuplicated() {
        val od = overdueIntent()
        val plan = planBillReminderSync(listOf(od), listOf(scheduled(od.id, "existing-1")), emptyList())
        assertEquals(listOf("b1|2026-02-10"), plan.newlyFiredOverdueKeys)
        assertEquals(emptyList<BillReminderToSchedule>(), plan.toSchedule)
        assertEquals(emptyList<String>(), plan.toCancelIdentifiers)
    }

    @Test
    fun differentDueDateSameBillIsDifferentOverdueKey() {
        val nextMonth = intent(id = "br-dddd0004", overdue = true, dueDateKey = "2026-03-10")
        val plan = planBillReminderSync(listOf(nextMonth), emptyList(), listOf("b1|2026-02-10"))
        assertEquals(listOf("br-dddd0004"), plan.toSchedule.map { it.intent.id })
        assertEquals(listOf("b1|2026-03-10"), plan.newlyFiredOverdueKeys)
    }

    @Test
    fun wipePlanCancelsEveryOursNeverForeign() {
        val plan = planBillReminderSync(
            emptyList(),
            listOf(
                scheduled("br-aaaa0001", "ours-1"),
                scheduled("br-bbbb0002", "ours-2"),
                BillScheduledNotificationLike(
                    "foreign-1",
                    BillNotificationContentLike("hi", "there", mapOf("reminderId" to "other-9")),
                    null,
                ),
                BillScheduledNotificationLike("foreign-2", null, null),
            ),
            emptyList(),
        )
        assertEquals(listOf("ours-1", "ours-2"), plan.toCancelIdentifiers)
    }
}
