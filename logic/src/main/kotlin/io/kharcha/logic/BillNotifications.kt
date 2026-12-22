package io.kharcha.logic

/**
 * Ported from kharcha/src/utils/billNotifications.ts (pure subset).
 *
 * Request building and sync planning only: the expo-notifications shell
 * (native port, permission prompt, serialized sync queue) has no Android
 * analogue in this slice - the Android delivery lives in
 * app/.../notifications (WorkManager), not here.
 *
 * The storeHelpers.ts overdue-key helpers stay in this file because :app
 * imports them from io.kharcha.logic and :logic cannot depend on :data. The
 * JS-shaped store-boundary variants (Any? inputs) live in data/StoreHelpers.kt
 * with full JS test coverage; keep the two spellings in lockstep.
 */

const val BILL_REMINDER_CHANNEL_ID: String = "bill-reminders"
private const val BILL_REMINDER_ID_PREFIX: String = "br-"
private const val TRIGGER_TYPE_DATE: String = "date"
private const val DELIVERY_BEST_EFFORT: String = "bestEffort"

data class BillNotificationContentLike(
    val title: String? = null,
    val body: String? = null,
    val data: Map<String, Any?>? = null,
)

data class BillScheduledNotificationLike(
    val identifier: String,
    val content: BillNotificationContentLike? = null,
    val trigger: Any? = null,
)

data class BillNotificationContent(
    val title: String,
    val body: String,
    val data: Map<String, String>,
)

data class BillNotificationTrigger(
    val type: String,
    val date: Long,
    val channelId: String,
    val delivery: String,
)

data class BillNotificationRequest(
    val content: BillNotificationContent,
    val trigger: BillNotificationTrigger,
)

data class BillReminderToSchedule(
    val intent: BillReminderIntent,
    val request: BillNotificationRequest,
)

data class BillReminderSyncPlan(
    val toSchedule: List<BillReminderToSchedule>,
    val toCancelIdentifiers: List<String>,
    val newlyFiredOverdueKeys: List<String>,
)

/** Builds the notification request for one intent, or null when the intent is unusable. */
fun buildBillNotificationRequest(intent: BillReminderIntent?): BillNotificationRequest? {
    if (intent == null) return null
    val id = intent.id
    if (JsCompat.trimJs(id).isEmpty()) return null
    if (intent.title.isEmpty()) return null
    if (intent.body.isEmpty()) return null
    // typeof/finite are type-guaranteed by Long; Math.round is identity on integers.
    if (intent.fireAtMs <= 0L) return null
    return BillNotificationRequest(
        content = BillNotificationContent(
            title = intent.title,
            body = intent.body,
            data = linkedMapOf("reminderId" to id),
        ),
        trigger = BillNotificationTrigger(
            type = TRIGGER_TYPE_DATE,
            date = intent.fireAtMs,
            channelId = BILL_REMINDER_CHANNEL_ID,
            delivery = DELIVERY_BEST_EFFORT,
        ),
    )
}

// JS also rejects non-object/array `data`; Map? makes those unrepresentable.
private fun reminderIdOfScheduled(entry: BillScheduledNotificationLike?): String? {
    if (entry == null) return null
    val data = entry.content?.data ?: return null
    val reminderId = data["reminderId"]
    return if (reminderId is String && reminderId.isNotEmpty()) reminderId else null
}

/**
 * Pure reconciliation plan. Desired = valid intents deduped by id (overdue
 * intents stay desired even when already fired, so a pending copy is kept;
 * the fired-set only blocks NEW schedules). Ours = scheduled entries whose
 * reminderId is desired or in our `br-` namespace; every other scheduled
 * notification is foreign and left alone. Duplicate scheduled copies of a
 * desired id cancel beyond the first. `newlyFiredOverdueKeys` covers overdue
 * intents being scheduled now or already scheduled but not yet persisted.
 *
 * JS dynamic-input guards (Array.isArray fallbacks, typeof entry/key checks)
 * are type-guaranteed here; null lists and null entries are still accepted.
 */
fun planBillReminderSync(
    intents: List<BillReminderIntent?>?,
    scheduled: List<BillScheduledNotificationLike?>?,
    firedOverdueKeys: Iterable<String>?,
): BillReminderSyncPlan {
    val fired = LinkedHashSet<String>()
    for (key in firedOverdueKeys ?: emptyList()) fired.add(key)

    val desiredById = LinkedHashMap<String, BillReminderToSchedule>()
    for (rawIntent in intents ?: emptyList()) {
        val intent = rawIntent ?: continue
        val request = buildBillNotificationRequest(intent) ?: continue
        val reminderId = request.content.data.getValue("reminderId")
        if (desiredById.containsKey(reminderId)) continue
        desiredById[reminderId] = BillReminderToSchedule(intent, request)
    }
    val desiredIds = desiredById.keys

    val scheduledByReminderId = LinkedHashMap<String, MutableList<String>>()
    for (rawEntry in scheduled ?: emptyList()) {
        val entry = rawEntry ?: continue
        val reminderId = reminderIdOfScheduled(entry) ?: continue
        if (entry.identifier.isEmpty()) continue
        scheduledByReminderId.getOrPut(reminderId) { mutableListOf() }.add(entry.identifier)
    }

    val toCancelIdentifiers = mutableListOf<String>()
    val alreadyScheduledIds = LinkedHashSet<String>()
    for ((reminderId, identifiers) in scheduledByReminderId) {
        val isDesired = desiredIds.contains(reminderId)
        val isOurs = isDesired || reminderId.startsWith(BILL_REMINDER_ID_PREFIX)
        if (!isOurs) continue
        if (isDesired) {
            alreadyScheduledIds.add(reminderId)
            toCancelIdentifiers.addAll(identifiers.drop(1))
        } else {
            toCancelIdentifiers.addAll(identifiers)
        }
    }

    val toSchedule = mutableListOf<BillReminderToSchedule>()
    for (entry in desiredById.values) {
        val intent = entry.intent
        if (alreadyScheduledIds.contains(intent.id)) continue
        if (intent.overdue) {
            val key = billReminderOverdueKey(intent.billKey, intent.dueDateKey)
            if (key != null && fired.contains(key)) continue
        }
        toSchedule.add(entry)
    }

    val scheduledNowIds = toSchedule.map { it.intent.id }.toSet()
    val newlyFiredOverdueKeys = mutableListOf<String>()
    for (entry in desiredById.values) {
        val intent = entry.intent
        if (!intent.overdue) continue
        val key = billReminderOverdueKey(intent.billKey, intent.dueDateKey) ?: continue
        if (fired.contains(key)) continue
        if (scheduledNowIds.contains(intent.id) || alreadyScheduledIds.contains(intent.id)) {
            newlyFiredOverdueKeys.add(key)
        }
    }

    return BillReminderSyncPlan(toSchedule, toCancelIdentifiers, newlyFiredOverdueKeys)
}

// Typed twin of the store-boundary helpers in data/StoreHelpers.kt; see the
// file header for why the subset cannot simply move there.
const val BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX: Int = 500
private val BILL_REMINDER_DUE_DATE_KEY_RE = Regex("^([0-9]{4})-([0-9]{2})-([0-9]{2})$")
private val BILL_REMINDER_KEY_CONTROL_CHARS = Regex("[\\u0000-\\u001f\\u007f]")

private fun isValidBillReminderDueDateKey(raw: String?): Boolean {
    if (raw == null) return false
    // matchEntire: JS `$` (no m flag) does not accept a trailing newline, Java's `$` would.
    val m = BILL_REMINDER_DUE_DATE_KEY_RE.matchEntire(raw) ?: return false
    val month = m.groupValues[2].toInt()
    val day = m.groupValues[3].toInt()
    return month in 1..12 && day in 1..31
}

/** The one persisted spelling of an overdue fired-set entry: `${billKey}|${dueDateKey}`. */
fun billReminderOverdueKey(billKey: String?, dueDateKey: String?): String? {
    if (billKey == null) return null
    if (BILL_REMINDER_KEY_CONTROL_CHARS.containsMatchIn(billKey)) return null
    val cleanBillKey = JsCompat.trimJs(billKey)
    if (cleanBillKey.isEmpty() || cleanBillKey.length > 120) return null
    if (!isValidBillReminderDueDateKey(dueDateKey)) return null
    return "$cleanBillKey|$dueDateKey"
}

private fun isValidBillReminderOverdueKey(raw: String?): Boolean {
    if (raw == null || raw.length < 1 || raw.length > 200) return false
    if (BILL_REMINDER_KEY_CONTROL_CHARS.containsMatchIn(raw)) return false
    val sep = raw.length - 11
    if (sep < 1 || raw[sep] != '|') return false
    val billKey = raw.substring(0, sep)
    if (billKey.isEmpty() || JsCompat.trimJs(billKey) != billKey) return false
    return isValidBillReminderDueDateKey(raw.substring(sep + 1))
}

/**
 * Boundary sanitizer for the persisted overdue fired-set: non-lists yield [],
 * entries survive only as exact overdue-key spellings (validated, never
 * rebuilt), duplicates drop (first wins), capped at
 * BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX keeping the newest tail.
 */
fun sanitizeBillReminderOverdueFiredKeys(raw: Any?): List<String> {
    if (raw !is List<*>) return emptyList()
    val seen = LinkedHashSet<String>()
    val out = mutableListOf<String>()
    for (item in raw) {
        if (item !is String || !isValidBillReminderOverdueKey(item) || seen.contains(item)) continue
        seen.add(item)
        out.add(item)
    }
    return out.takeLast(BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX)
}
