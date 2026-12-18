package io.kharcha.data

import io.kharcha.engine.StoredTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryPureLogicTest {

    private fun tx(
        id: Long = 0,
        contentHash: String = "0",
        isDeleted: Boolean = false,
        needsReview: Boolean = false,
        timestampMs: Long = 1_700_000_000_000L,
    ) = StoredTransaction(
        id = id,
        amountPaise = 12_345,
        merchant = "MERCHANT",
        category = "Food",
        isIncome = false,
        upiRef = null,
        balancePaise = null,
        accountMask = null,
        bankName = null,
        needsReview = needsReview,
        paymentMethod = null,
        note = null,
        sender = "VMKHAR",
        timestampMs = timestampMs,
        contentHash = contentHash,
        isDeleted = isDeleted,
    )

    // ---- normalizedForInsert: KharchaDb stores hash as given; "0"/blank exempt ----

    @Test
    fun normalizedForInsert_blankHashBecomesPlaceholderZero() {
        assertEquals("0", tx(contentHash = "").normalizedForInsert().contentHash)
        assertEquals("0", tx(contentHash = "  ").normalizedForInsert().contentHash)
    }

    @Test
    fun normalizedForInsert_realHashAndPlaceholderPreservedVerbatim() {
        assertEquals("123456789", tx(contentHash = "123456789").normalizedForInsert().contentHash)
        assertEquals("0", tx(contentHash = "0").normalizedForInsert().contentHash)
    }

    @Test
    fun normalizedForInsert_onlyHashChanges() {
        val original = tx(id = 7, contentHash = "", needsReview = true)
        assertEquals(original.copy(contentHash = "0"), original.normalizedForInsert())
    }

    // ---- liveOnly / needsReviewCountOf ----

    @Test
    fun liveOnly_filtersSoftDeleted() {
        val rows = listOf(tx(id = 1), tx(id = 2, isDeleted = true), tx(id = 3))
        assertEquals(listOf(1L, 3L), liveOnly(rows).map { it.id })
    }

    @Test
    fun needsReviewCountOf_countsOnlyLiveFlaggedRows() {
        val rows = listOf(
            tx(id = 1, needsReview = true),
            tx(id = 2, needsReview = true, isDeleted = true),
            tx(id = 3, needsReview = false),
        )
        assertEquals(1, needsReviewCountOf(rows))
        assertEquals(0, needsReviewCountOf(emptyList()))
    }

    // ---- isNotificationListenerBoundIn (Settings.Secure string parsing) ----

    @Test
    fun listenerBound_settingContainsPackage() {
        val setting = "com.android.systemui/com.android.systemui/.NotificationListener" +
            ":io.kharcha/io.kharcha.engine.KharchaNotificationListenerService"
        assertTrue(isNotificationListenerBoundIn(setting, "io.kharcha"))
    }

    @Test
    fun listenerBound_absentOrNullSettingIsFalse() {
        assertFalse(isNotificationListenerBoundIn(null, "io.kharcha"))
        assertFalse(isNotificationListenerBoundIn("", "io.kharcha"))
        assertFalse(isNotificationListenerBoundIn("com.other/.Listener", "io.kharcha"))
    }
}
