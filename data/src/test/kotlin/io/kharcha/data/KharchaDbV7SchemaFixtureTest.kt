package io.kharcha.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.DriverManager
import java.sql.SQLException

/**
 * Read-only v7 schema check (PORT_PLAN §4 / addendum (3)): executes the DDL
 * copied verbatim from `KharchaDb.onCreate` + `createCardBillsTables`
 * (engine KharchaDb.kt:95,115-199) against an in-memory SQLite DB, sets
 * `user_version = 7` (the SQLiteOpenHelper version KharchaDb passes), and
 * asserts the production-shaped tables exist. This does NOT exercise
 * KharchaDb itself (Android SQLiteOpenHelper can't run on the JVM) — it
 * guards the copied schema shape against drift.
 */
class KharchaDbV7SchemaFixtureTest {

    // Verbatim copies of the onCreate DDL statements (KharchaDb.kt:118-198).
    private val ddl = listOf(
        """
            CREATE TABLE transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                amount_paise INTEGER NOT NULL CHECK(amount_paise > 0 AND amount_paise <= 9007199254740991),
                merchant TEXT NOT NULL,
                category TEXT NOT NULL,
                is_income INTEGER NOT NULL,
                upi_ref TEXT,
                balance_paise INTEGER,
                account_mask TEXT,
                bank_name TEXT,
                needs_review INTEGER NOT NULL DEFAULT 0,
                payment_method TEXT,
                note TEXT,
                sender TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                content_hash TEXT NOT NULL,
                is_deleted INTEGER NOT NULL DEFAULT 0,
                evidence_snippet TEXT,
                outcome_kind TEXT,
                confidence REAL,
                review_reason TEXT,
                group_id TEXT
            )
        """.trimIndent(),
        "CREATE INDEX idx_tx_ts ON transactions(timestamp_ms DESC)",
        "CREATE INDEX idx_tx_ref ON transactions(upi_ref COLLATE NOCASE)",
        "CREATE UNIQUE INDEX idx_tx_hash ON transactions(content_hash) WHERE content_hash <> '0' AND content_hash <> ''",
        """
            CREATE TABLE IF NOT EXISTS scan_records (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                started_ms INTEGER NOT NULL,
                ended_ms INTEGER,
                status TEXT NOT NULL,
                examined INTEGER NOT NULL DEFAULT 0,
                parsed INTEGER NOT NULL DEFAULT 0,
                saved INTEGER NOT NULL DEFAULT 0,
                duplicates INTEGER NOT NULL DEFAULT 0,
                failed INTEGER NOT NULL DEFAULT 0,
                window_start_ms INTEGER,
                window_end_ms INTEGER
            )
        """.trimIndent(),
        """
            CREATE TABLE IF NOT EXISTS unrecognized_inbox (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                sender TEXT NOT NULL,
                body TEXT NOT NULL,
                received_ms INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'pending',
                kind TEXT,
                reason TEXT
            )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_inbox_received ON unrecognized_inbox(received_ms DESC)",
        "CREATE UNIQUE INDEX IF NOT EXISTS idx_inbox_dedupe ON unrecognized_inbox(sender, body, received_ms)",
        "CREATE TABLE IF NOT EXISTS card_bills (id INTEGER PRIMARY KEY AUTOINCREMENT, sender TEXT NOT NULL, bank_name TEXT, account_mask TEXT, total_due_paise INTEGER, min_due_paise INTEGER, due_ms INTEGER, received_ms INTEGER NOT NULL)",
        "CREATE INDEX IF NOT EXISTS idx_cardbills_received ON card_bills(received_ms DESC)",
        "CREATE INDEX IF NOT EXISTS idx_cardbills_due ON card_bills(due_ms)",
        "CREATE UNIQUE INDEX IF NOT EXISTS idx_cardbills_dedupe ON card_bills(sender,account_mask,total_due_paise,min_due_paise,due_ms,received_ms)",
    )

    @Test
    fun v7Schema_opensWithExpectedTablesAndVersion7() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                ddl.forEach { st.execute(it) }
                st.execute("PRAGMA user_version = 7")

                val tables = mutableSetOf<String>()
                st.executeQuery(
                    "SELECT name FROM sqlite_master WHERE type='table'"
                ).use { rs ->
                    while (rs.next()) tables += rs.getString(1)
                }
                assertTrue(
                    "expected v7 tables, got $tables",
                    tables.containsAll(
                        listOf("transactions", "scan_records", "unrecognized_inbox", "card_bills")
                    )
                )

                st.executeQuery("PRAGMA user_version").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(7, rs.getInt(1))
                }

                val txColumns = mutableSetOf<String>()
                st.executeQuery("PRAGMA table_info(transactions)").use { rs ->
                    while (rs.next()) txColumns += rs.getString(2)
                }
                assertTrue(
                    "transactions columns missing: $txColumns",
                    txColumns.containsAll(
                        listOf("content_hash", "is_deleted", "evidence_snippet", "outcome_kind", "group_id")
                    )
                )
            }
        }
    }

    @Test
    fun v7Schema_placeholderHashesExemptFromUniqueIndex() {
        // The partial unique index (KharchaDb.kt:150) exempts '0'/'' hashes:
        // many manual rows legitimately share them.
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                ddl.forEach { st.execute(it) }
                val insert = "INSERT INTO transactions " +
                    "(amount_paise, merchant, category, is_income, sender, timestamp_ms, content_hash) " +
                    "VALUES (100, 'M', 'Food', 0, 'S', 1, '0')"
                st.execute(insert)
                st.execute(insert) // second '0' row must not violate the index
                st.executeQuery("SELECT COUNT(*) FROM transactions").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(2, rs.getInt(1))
                }
            }
        }
    }

    private fun assertAmountCheckRejected(amountPaise: Long) {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                ddl.forEach { st.execute(it) }
                val err = assertThrows(SQLException::class.java) {
                    st.execute(
                        "INSERT INTO transactions " +
                            "(amount_paise, merchant, category, is_income, sender, timestamp_ms, content_hash) " +
                            "VALUES ($amountPaise, 'M', 'Food', 0, 'S', 1, '0')"
                    )
                }
                assertTrue(
                    "expected CHECK constraint error for $amountPaise, got: ${err.message}",
                    err.message?.contains("CHECK constraint failed", ignoreCase = true) == true
                )
                st.executeQuery("SELECT COUNT(*) FROM transactions").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt(1))
                }
            }
        }
    }

    @Test
    fun v7Schema_amountCheckRejectsZero() {
        assertAmountCheckRejected(0L)
    }

    @Test
    fun v7Schema_amountCheckRejectsNegative() {
        assertAmountCheckRejected(-100L)
    }

    @Test
    fun v7Schema_amountCheckRejectsAboveJsMaxSafe() {
        assertAmountCheckRejected(9_007_199_254_740_992L)
    }

    @Test
    fun v7Schema_amountCheckAcceptsPositiveAmount() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { st ->
                ddl.forEach { st.execute(it) }
                st.execute(
                    "INSERT INTO transactions " +
                        "(amount_paise, merchant, category, is_income, sender, timestamp_ms, content_hash) " +
                        "VALUES (100, 'M', 'Food', 0, 'S', 1, '0')"
                )
                st.executeQuery("SELECT amount_paise FROM transactions").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(100L, rs.getLong(1))
                }
            }
        }
    }
}
