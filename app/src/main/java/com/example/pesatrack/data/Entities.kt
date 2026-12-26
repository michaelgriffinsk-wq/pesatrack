package com.example.pesatrack.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["tx_id"], unique = true),
        Index(value = ["created_at_epoch_ms"])
    ]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "tx_id") val txId: String,
    val provider: String,                                    // "MPESA" | "AIRTEL"
    val direction: String,                                   // "IN" | "OUT" | "TRANSFER_OUT" | "UNKNOWN"
    val channel: String = "UNKNOWN",                         // "SEND" | "PAYBILL" | "TILL" | "BUNDLE" | "AIRTIME" | "BANK" | "UNKNOWN"
    @ColumnInfo(name = "amount_cents") val amountCents: Long,
    @ColumnInfo(name = "fee_cents") val feeCents: Long = 0L,
    val counterparty: String,
    @ColumnInfo(name = "balance_cents") val balanceCents: Long? = null,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    @ColumnInfo(name = "custom_tag") val customTag: String? = null,
    @ColumnInfo(name = "is_internal_transfer") val isInternalTransfer: Boolean = false,
    @ColumnInfo(name = "transfer_group_id") val transferGroupId: String? = null,
    @ColumnInfo(name = "needs_tagging") val needsTagging: Boolean = true,
    @ColumnInfo(name = "is_historical_import") val isHistoricalImport: Boolean = false,
    @ColumnInfo(name = "raw_body_hash") val rawBodyHash: String,
    @ColumnInfo(name = "created_at_epoch_ms") val createdAtEpochMs: Long
)

@Entity(
    tableName = "categories",
    indices = [Index(value = ["name"], unique = true)]
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val colorHex: String = "#2E7D32"
)

@Entity(
    tableName = "merchant_rules",
    indices = [Index(value = ["match_key"], unique = true)]
)
data class MerchantRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "match_key") val matchKey: String,
    @ColumnInfo(name = "category_id") val categoryId: Long
)

@Entity(tableName = "own_lines")
data class OwnLineEntity(
    @PrimaryKey val normalizedSuffix: String, // Last 9 digits, e.g. "712345678" or "118313899"
    val rawPhone: String,
    val provider: String                    // "MPESA" | "AIRTEL"
)

@Entity(tableName = "daily_balances")
data class DailyBalanceEntity(
    @PrimaryKey @ColumnInfo(name = "day_key") val dayKey: String, // "yyyy-MM-dd" in Africa/Nairobi
    @ColumnInfo(name = "opening_balance_cents") val openingBalanceCents: Long,
    @ColumnInfo(name = "is_manual_override") val isManualOverride: Boolean = true
)

