package com.kharcha.app.db

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SearchDao {
    @Query("""
        SELECT transactions.* FROM transactions
        JOIN transactions_fts ON transactions.id = transactions_fts.rowid
        WHERE transactions.isDeleted = 0 AND transactions_fts MATCH :query
        ORDER BY transactions.timestampMs DESC
    """)
    fun searchTransactions(query: String): Flow<List<TransactionRow>>

    companion object {
        fun formatFtsQuery(raw: String): String {
            val sanitized = raw.replace(Regex("[^a-zA-Z0-9 ]"), " ").trim()
            val tokens = sanitized.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (tokens.isEmpty()) return ""
            return tokens.joinToString(" ") { "$it*" }
        }
    }
}
