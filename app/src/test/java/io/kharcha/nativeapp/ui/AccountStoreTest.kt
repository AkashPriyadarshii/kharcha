package io.kharcha.nativeapp.ui

import io.kharcha.data.AccountType
import io.kharcha.logic.AccountMergeTarget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Store behaviour on the in-memory fallback (no Android Context needed). The
 * JSON codec itself is `org.json`, which JVM unit tests cannot exercise; the
 * encode/decode boundary is covered at the wire-map level in
 * [AccountScreenStateTest].
 */
class AccountStoreTest {

    @Test
    fun upsertCreatesEditsAndToggles() = runBlocking {
        val store = AccountStore(null)
        store.upsert(AccountUpsert(key = "  HDFC Bank |", type = AccountType.BANK))
        var rows = store.accountsFlow().first()
        assertEquals(1, rows.size)
        assertEquals("hdfc bank|", rows[0].key)
        assertEquals("hdfc bank", rows[0].bankName)
        assertEquals(AccountType.BANK, rows[0].type)

        store.upsert(
            AccountUpsert(
                key = "hdfc bank|1234",
                type = AccountType.CARD,
                creditLimitPaise = 500_000L,
                statementDay = 15L,
                setCreditLimit = true,
                setStatementDay = true,
            ),
        )
        rows = store.accountsFlow().first()
        assertEquals(2, rows.size)
        val card = rows.first { it.key == "hdfc bank|1234" }
        assertEquals(AccountType.CARD, card.type)
        assertEquals(500_000L, card.creditLimitPaise)
        assertEquals(15L, card.statementDay)
        assertFalse(card.inferred)

        store.setActive("hdfc bank|1234", false)
        rows = store.accountsFlow().first()
        assertFalse(rows.first { it.key == "hdfc bank|1234" }.active)
        // Type metadata survives an active-only touch.
        assertEquals(AccountType.CARD, rows.first { it.key == "hdfc bank|1234" }.type)
    }

    @Test
    fun removeUsesCanonicalIdentity() = runBlocking {
        val store = AccountStore(null)
        store.upsert(AccountUpsert(key = "HDFC|12-34", type = AccountType.BANK))
        store.upsert(AccountUpsert(key = "ICICI|5678", type = AccountType.BANK))
        store.remove(" hdfc |1234")
        assertEquals(listOf("icici|5678"), store.accountsFlow().first().map { it.key })
        // Unparseable keys never remove anything.
        store.remove("garbage")
        assertEquals(1, store.accountsFlow().first().size)
    }

    @Test
    fun mergeDropsSourceAndKeepsTargetMetadata() = runBlocking {
        val store = AccountStore(null)
        store.upsert(AccountUpsert(key = "hdfc|1234", type = AccountType.CARD))
        store.upsert(AccountUpsert(key = "icici|5678", type = AccountType.BANK))

        val changed = store.merge("hdfc|1234", AccountMergeTarget(bankName = "ICICI", accountMask = "5678"))
        assertEquals(1, changed)
        val rows = store.accountsFlow().first()
        assertEquals(listOf("icici|5678"), rows.map { it.key })
        assertEquals(AccountType.BANK, rows[0].type)

        // Self-merge is a no-op and keeps the rows.
        assertEquals(0, store.merge("icici|5678", AccountMergeTarget("icici", "5678")))
        assertEquals(1, store.accountsFlow().first().size)
    }

    @Test
    fun newRowsAreCappedAtOneHundred() = runBlocking {
        val store = AccountStore(null)
        repeat(105) { i ->
            store.upsert(AccountUpsert(key = "bank$i|1234", type = AccountType.BANK))
        }
        assertEquals(100, store.accountsFlow().first().size)
        assertTrue(store.accountsFlow().first().none { it.key == "bank104|1234" })
    }
}
