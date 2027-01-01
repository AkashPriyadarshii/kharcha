package io.kharcha.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.DriverManager

/**
 * Verifies the v7 -> v8 `transactions.currency` migration SQL matches
 * KharchaDb.onUpgrade: legacy rows default to "INR", new rows store
 * explicit ISO-4217 codes, and the column check stays idempotent.
 */
class KharchaDbV8MigrationTest {

    @Test
    fun upgradeFromV7ToV8DefaultsLegacyRowsAndPreservesNewCurrencies() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                st.execute(
                    """
                    CREATE TABLE transactions (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        amount_paise INTEGER NOT NULL,
                        merchant TEXT NOT NULL,
                        category TEXT NOT NULL,
                        is_income INTEGER NOT NULL,
                        sender TEXT NOT NULL,
                        timestamp_ms INTEGER NOT NULL,
                        content_hash TEXT NOT NULL,
                        is_deleted INTEGER NOT NULL DEFAULT 0,
                        group_id TEXT
                    )
                    """.trimIndent(),
                )
                st.execute("PRAGMA user_version = 7")
                st.execute(
                    "INSERT INTO transactions (amount_paise, merchant, category, is_income, sender, timestamp_ms, content_hash) " +
                        "VALUES (5000, 'Chai', 'Food', 0, 'AX-HDFCBK-S', 1700000000000, 'h1')",
                )

                // Mirror KharchaDb.addColumnIfMissing(db, "transactions", "currency", "TEXT NOT NULL DEFAULT 'INR'")
                addColumnIfMissing(st, "transactions", "currency", "TEXT NOT NULL DEFAULT 'INR'")
                // Second call must be a safe no-op (downgrade + re-upgrade guard).
                addColumnIfMissing(st, "transactions", "currency", "TEXT NOT NULL DEFAULT 'INR'")
                st.execute("PRAGMA user_version = 8")

                st.executeQuery("SELECT currency FROM transactions WHERE merchant = 'Chai'").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("INR", rs.getString(1))
                }

                st.execute(
                    "INSERT INTO transactions (amount_paise, merchant, category, is_income, sender, timestamp_ms, content_hash, currency) " +
                        "VALUES (1299, 'App Store', 'Subscriptions', 0, 'VK-AXISBK-S', 1700000005000, 'h2', 'USD')",
                )
                st.executeQuery("SELECT currency FROM transactions WHERE merchant = 'App Store'").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("USD", rs.getString(1))
                }
                st.executeQuery("PRAGMA user_version").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(8, rs.getInt(1))
                }
            }
        }
    }

    private fun addColumnIfMissing(st: java.sql.Statement, table: String, column: String, type: String) {
        val exists = st.executeQuery("PRAGMA table_info($table)").use { rs ->
            var found = false
            while (rs.next()) {
                if (rs.getString(2) == column) {
                    found = true
                    break
                }
            }
            found
        }
        if (!exists) {
            st.execute("ALTER TABLE $table ADD COLUMN $column $type")
        }
    }
}
