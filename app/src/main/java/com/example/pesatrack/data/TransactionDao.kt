package com.example.pesatrack.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(tx: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(txs: List<TransactionEntity>): List<Long>

    @Query("SELECT * FROM transactions ORDER BY created_at_epoch_ms DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("""
        SELECT COALESCE(SUM(amount_cents), 0)
        FROM transactions
        WHERE direction = 'OUT'
          AND is_internal_transfer = 0
          AND created_at_epoch_ms >= :sinceEpochMs
    """)
    fun observeTotalSpentSince(sinceEpochMs: Long): Flow<Long>

    @Query("""
        SELECT COALESCE(SUM(fee_cents), 0)
        FROM transactions
        WHERE created_at_epoch_ms >= :sinceEpochMs
    """)
    fun observeTotalFeesSince(sinceEpochMs: Long): Flow<Long>

    @Query("""
        UPDATE transactions
        SET category_id = :categoryId,
            custom_tag = :customTag,
            needs_tagging = 0
        WHERE tx_id = :txId
    """)
    suspend fun saveTag(txId: String, categoryId: Long?, customTag: String?)

    @Query("""
        UPDATE transactions
        SET direction = :direction,
            is_internal_transfer = :isTransfer,
            transfer_group_id = :groupId
        WHERE tx_id = :txId
    """)
    suspend fun setTransferState(txId: String, direction: String, isTransfer: Boolean, groupId: String?)

    @Query("SELECT * FROM categories ORDER BY name ASC")
    fun observeCategories(): Flow<List<CategoryEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCategory(category: CategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMerchantRule(rule: MerchantRuleEntity)

    @Query("SELECT * FROM merchant_rules")
    suspend fun getAllMerchantRules(): List<MerchantRuleEntity>

    @Query("SELECT category_id FROM merchant_rules WHERE match_key = :normalizedKey LIMIT 1")
    suspend fun findCategoryForMerchant(normalizedKey: String): Long?

    @Query("SELECT * FROM own_lines")
    fun observeOwnLines(): Flow<List<OwnLineEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOwnLine(line: OwnLineEntity)

    @Query("SELECT * FROM daily_balances ORDER BY day_key DESC")
    fun observeDailyBalances(): Flow<List<DailyBalanceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDailyBalance(balance: DailyBalanceEntity)

    @Query("DELETE FROM daily_balances WHERE day_key = :dayKey")
    suspend fun deleteDailyBalance(dayKey: String)
}
