package com.kharcha.app.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Query
import androidx.room.Insert
import androidx.room.Update
import androidx.room.Delete
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.kharcha.app.capture.CaptureDao
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Dao
interface KharchaDao {
    @Insert suspend fun insert(txn: TransactionRow): Long
    @Update suspend fun update(txn: TransactionRow)
    @Delete suspend fun delete(txn: TransactionRow)
    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** Soft delete: hide, restorable from Trash. Hard purge only via purgeTrash. */
    @Query("UPDATE transactions SET isDeleted = 1 WHERE id = :id")
    suspend fun trashById(id: Long)

    @Query("UPDATE transactions SET isDeleted = 0 WHERE id = :id")
    suspend fun restoreById(id: Long)

    @Query("DELETE FROM transactions WHERE isDeleted = 1")
    suspend fun purgeTrash()

    @Query("SELECT * FROM transactions WHERE isDeleted = 1 ORDER BY timestampMs DESC")
    fun trashed(): Flow<List<TransactionRow>>

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun transactionById(id: Long): TransactionRow?

    @Query("SELECT * FROM transactions WHERE isDeleted = 0 ORDER BY timestampMs DESC")
    fun allTransactions(): Flow<List<TransactionRow>>

    @Query("SELECT * FROM categories ORDER BY sort ASC, name ASC")
    fun allCategories(): Flow<List<Category>>

    @Query("SELECT * FROM categories ORDER BY sort ASC, name ASC")
    suspend fun allCategoriesOnce(): List<Category>

    @Query("SELECT * FROM rules")
    suspend fun allRules(): List<RuleRow>

    @Query("SELECT * FROM rules ORDER BY id")
    fun allRulesFlow(): Flow<List<RuleRow>>

    @Insert suspend fun insertRule(rule: RuleRow)

    @Query("SELECT id FROM categories WHERE name = :name LIMIT 1")
    suspend fun categoryIdByName(name: String): Long?

    /** Recency-ordered rows for the dedupe gate. Bounded: full-table read per SMS was an ANR. */
    /** Recency-ordered rows for the dedupe gate (mirrors Dart limit(1) contract).
     * LIMIT 200 (audit): a full-table scan × JNA serialize per SMS = ANR inside
     * goAsync; 200 recency-ordered rows covers the ±5 min window with margin. */
    @Query("SELECT * FROM transactions WHERE isDeleted = 0 ORDER BY timestampMs DESC LIMIT 200")
    suspend fun recentTransactions(): List<TransactionRow>

    @Query("SELECT COALESCE(SUM(amountPaise), 0) FROM transactions WHERE isDeleted = 0 AND isIncome = 0 AND timestampMs >= :fromMs AND timestampMs < :toMs")
    suspend fun spendBetween(fromMs: Long, toMs: Long): Long

    @Query("SELECT COALESCE(SUM(amountPaise), 0) FROM transactions WHERE isDeleted = 0 AND isIncome = 1 AND timestampMs >= :fromMs AND timestampMs < :toMs")
    suspend fun incomeBetween(fromMs: Long, toMs: Long): Long

    // --- Wallets ---
    @Insert suspend fun insertWallet(wallet: Wallet): Long

    @Query("SELECT * FROM wallets ORDER BY name")
    fun allWallets(): Flow<List<Wallet>>

    @Query("SELECT * FROM wallets WHERE name = :name LIMIT 1")
    suspend fun walletByName(name: String): Wallet?

    @Query("UPDATE wallets SET balancePaise = :balance WHERE id = :id")
    suspend fun updateWalletBalance(id: Long, balance: Long)

    @Query("UPDATE transactions SET walletId = :walletId WHERE id = :txnId")
    suspend fun assignWallet(txnId: Long, walletId: Long)

    // --- Budgets ---
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE) suspend fun upsertBudget(budget: Budget)

    @Query("SELECT * FROM budgets")
    fun allBudgets(): Flow<List<Budget>>

    @Query("SELECT * FROM budgets")
    suspend fun allBudgetsOnce(): List<Budget>

    @Query("SELECT COALESCE(SUM(amountPaise), 0) FROM transactions WHERE isDeleted = 0 AND isIncome = 0 AND categoryId = :categoryId AND timestampMs >= :fromMs AND timestampMs < :toMs")
    suspend fun categorySpend(categoryId: Long, fromMs: Long, toMs: Long): Long

    @Query("DELETE FROM budgets WHERE categoryId = :categoryId")
    suspend fun deleteBudget(categoryId: Long)

    // --- Managers ---
    @Query("DELETE FROM rules WHERE id = :id")
    suspend fun deleteRule(id: Long)

    @Update suspend fun updateCategory(category: Category)

    @Query("UPDATE categories SET isHidden = :hidden WHERE id = :id")
    suspend fun setCategoryHidden(id: Long, hidden: Boolean)

    @Query("UPDATE wallets SET name = :name WHERE id = :id")
    suspend fun renameWallet(id: Long, name: String)

    @Query("UPDATE wallets SET isArchived = :archived WHERE id = :id")
    suspend fun setWalletArchived(id: Long, archived: Boolean)

    @Insert suspend fun insertCategory(category: Category): Long

    /** Counterpart for transfer/refund pairing: same amount, opposite sign, 7-day window, unpaired. */
    @Query(
        """SELECT * FROM transactions
           WHERE amountPaise = :amountPaise AND isIncome != :isIncome AND id != :excludeId
             AND timestampMs BETWEEN :fromMs AND :toMs AND (note IS NULL OR note NOT LIKE 'Paired%')
           ORDER BY ABS(timestampMs - :ts) LIMIT 1"""
    )
    suspend fun pairCandidate(amountPaise: Long, isIncome: Boolean, excludeId: Long, fromMs: Long, toMs: Long, ts: Long): TransactionRow?

    /** Recurring suspects: same merchant + amount in 2+ distinct months, or explicit mandate/autopay notes. */
    @Query(
        """SELECT merchant AS merchant, amountPaise AS amountPaise,
             COUNT(DISTINCT strftime('%Y-%m', datetime(timestampMs / 1000, 'unixepoch'))) AS months,
             MAX(timestampMs) AS lastTimestampMs,
             MAX(CASE WHEN (note LIKE '%mandate%' OR note LIKE '%autopay%' OR note LIKE '%auto-debit%' OR note LIKE '%nach%' OR note LIKE '%si%') THEN 1 ELSE 0 END) AS isMandate
           FROM transactions WHERE isIncome = 0 AND isDeleted = 0
           GROUP BY merchant, amountPaise HAVING months >= 2 OR isMandate = 1 ORDER BY isMandate DESC, amountPaise DESC"""
    )
    fun subscriptions(): Flow<List<SubRow>>

    @Query("DELETE FROM transactions")
    suspend fun wipeTransactions()

    // --- Goals ---
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE) suspend fun upsertGoal(goal: Goal)

    @Query("SELECT * FROM goals")
    fun allGoals(): kotlinx.coroutines.flow.Flow<List<Goal>>

    @Query("UPDATE goals SET savedPaise = savedPaise + :amount WHERE id = :id")
    suspend fun addSaving(id: Long, amount: Long)

    @Query("DELETE FROM goals WHERE id = :id")
    suspend fun deleteGoal(id: Long)
}

@Database(
    entities = [
        TransactionRow::class,
        TransactionFts::class,
        Category::class,
        RuleRow::class,
        Wallet::class,
        Budget::class,
        Goal::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): KharchaDao
    abstract fun captureDao(): CaptureDao
    abstract fun searchDao(): SearchDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS wallets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, balancePaise INTEGER, isIncomeWallet INTEGER NOT NULL DEFAULT 0)")
                db.execSQL("CREATE TABLE IF NOT EXISTS budgets (categoryId INTEGER NOT NULL PRIMARY KEY, monthlyLimitPaise INTEGER NOT NULL)")
                db.execSQL("ALTER TABLE transactions ADD COLUMN walletId INTEGER")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN paymentMethod TEXT")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS goals (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, targetPaise INTEGER NOT NULL, savedPaise INTEGER NOT NULL DEFAULT 0)")
            }
        }

        // Rebasing: budget-pack owns 3→4 (goals). db-safety is 4→5 (isDeleted).
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0")
            }
        }

        // Settings pack owns 5→6: isHidden on categories, isArchived on wallets.
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN isHidden INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE wallets ADD COLUMN isArchived INTEGER NOT NULL DEFAULT 0")
            }
        }

        // Phase 1 owns 6→7: indices on transactions and Room FTS4 virtual table for instant search.
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_isDeleted_timestampMs` ON `transactions` (`isDeleted`, `timestampMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_isDeleted_categoryId_timestampMs` ON `transactions` (`isDeleted`, `categoryId`, `timestampMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_isDeleted_isIncome_timestampMs` ON `transactions` (`isDeleted`, `isIncome`, `timestampMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_upiRef` ON `transactions` (`upiRef`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_contentHash` ON `transactions` (`contentHash`)")

                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `transactions_fts` USING FTS4(`merchant` TEXT NOT NULL, `note` TEXT, `upiRef` TEXT, content=`transactions`)")
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_transactions_fts_BEFORE_UPDATE BEFORE UPDATE ON `transactions` BEGIN
                        DELETE FROM `transactions_fts` WHERE `docid` = OLD.`id`;
                    END
                """)
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_transactions_fts_BEFORE_DELETE BEFORE DELETE ON `transactions` BEGIN
                        DELETE FROM `transactions_fts` WHERE `docid` = OLD.`id`;
                    END
                """)
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_transactions_fts_AFTER_UPDATE AFTER UPDATE ON `transactions` BEGIN
                        INSERT INTO `transactions_fts`(`docid`, `merchant`, `note`, `upiRef`) VALUES (NEW.`id`, NEW.`merchant`, NEW.`note`, NEW.`upiRef`);
                    END
                """)
                db.execSQL("""
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_transactions_fts_AFTER_INSERT AFTER INSERT ON `transactions` BEGIN
                        INSERT INTO `transactions_fts`(`docid`, `merchant`, `note`, `upiRef`) VALUES (NEW.`id`, NEW.`merchant`, NEW.`note`, NEW.`upiRef`);
                    END
                """)
                db.execSQL("INSERT INTO `transactions_fts`(`docid`, `merchant`, `note`, `upiRef`) SELECT `id`, `merchant`, `note`, `upiRef` FROM `transactions`")
            }
        }

        /** Throttled VACUUM (30d): single-user DB fragments slowly; no scheduler yet, on-open check is enough. */
        private fun vacuumIfDue(context: Context, db: SupportSQLiteDatabase) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val p = context.getSharedPreferences("maintenance", Context.MODE_PRIVATE)
                    val now = System.currentTimeMillis()
                    if (now - p.getLong("last_vacuum_ms", 0) > 30L * 24 * 60 * 60 * 1000) {
                        db.execSQL("VACUUM")
                        p.edit().putLong("last_vacuum_ms", now).apply()
                    }
                } catch (e: Exception) {
                    com.kharcha.app.capture.CrashLog.log(context, "Maintenance", "vacuum failed: ${e.message}")
                }
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "kharcha.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .fallbackToDestructiveMigration()
                .addCallback(SeedCallback())
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        vacuumIfDue(context, db)
                    }
                })
                .build()
    }
}