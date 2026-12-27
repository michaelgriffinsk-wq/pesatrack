package com.example.pesatrack.data

import android.content.ContentResolver
import android.content.Context
import android.provider.Telephony
import com.example.pesatrack.parser.HybridTransactionParser
import com.example.pesatrack.receiver.SmsReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

data class BackfillResult(
    val scanned: Int,
    val imported: Int,
    val duplicatesOrSkipped: Int,
    val historicalCount: Int
)

object InboxBackfillImporter {

    private const val RECENT_WINDOW_MS = 30L * 24 * 60 * 60 * 1000
    private const val BATCH_SIZE = 250

    suspend fun importInbox(
        context: Context,
        dao: TransactionDao,
        ownLineSuffixes: Set<String>,
        nowEpochMs: Long = System.currentTimeMillis(),
        onProgress: (scanned: Int, imported: Int) -> Unit = { _, _ -> }
    ): BackfillResult = withContext(Dispatchers.IO) {
        val resolver: ContentResolver = context.contentResolver
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )

        val merchantRulesByKey: Map<String, Long> = dao.getAllMerchantRules()
            .associate { it.matchKey.trim().lowercase() to it.categoryId }

        var scanned = 0
        var imported = 0
        var skipped = 0
        var historicalCount = 0

        val batch = ArrayList<TransactionEntity>(BATCH_SIZE)
        val batchIsHistorical = BooleanArray(BATCH_SIZE)

        suspend fun flushBatch() {
            if (batch.isEmpty()) return
            val toInsert = batch.toList()
            val histFlags = batchIsHistorical.copyOf(toInsert.size)
            batch.clear()

            val results = dao.insertIgnoreAll(toInsert)
            for (i in results.indices) {
                if (results[i] != -1L) {
                    imported++
                    if (histFlags[i]) historicalCount++
                } else {
                    skipped++
                }
            }
            withContext(Dispatchers.Main) { onProgress(scanned, imported) }
            yield()
        }

        resolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            projection,
            null,
            null,
            "${Telephony.Sms.DATE} ASC"
        )?.use { cursor ->
            val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
            val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
            val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)

            while (cursor.moveToNext()) {
                val sender = if (addrIdx >= 0) cursor.getString(addrIdx).orEmpty() else ""
                val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                val smsEpochMs = if (dateIdx >= 0 && !cursor.isNull(dateIdx)) {
                    cursor.getLong(dateIdx).takeIf { it > 0L } ?: nowEpochMs
                } else {
                    nowEpochMs
                }

                if (body.isBlank() || !SmsReceiver.looksLikeMoneySms(sender, body)) {
                    skipped++
                    continue
                }

                scanned++

                val parsed = HybridTransactionParser.parse(
                    providerHint = sender,
                    rawBody = body,
                    ownLineSuffixes = ownLineSuffixes,
                    fallbackEpochMs = smsEpochMs
                )
                if (parsed == null) {
                    skipped++
                    continue
                }

                val isHistorical = (nowEpochMs - parsed.createdAtEpochMs) > RECENT_WINDOW_MS
                val ruleCatId = if (!parsed.isInternalTransfer && !isHistorical) {
                    merchantRulesByKey[parsed.counterparty.trim().lowercase()]
                } else {
                    null
                }

                val toSave = parsed.copy(
                    categoryId = ruleCatId ?: parsed.categoryId,
                    needsTagging = if (isHistorical || parsed.isInternalTransfer) false else (ruleCatId == null),
                    isHistoricalImport = isHistorical
                )

                val idx = batch.size
                batch.add(toSave)
                batchIsHistorical[idx] = isHistorical

                if (batch.size >= BATCH_SIZE) {
                    flushBatch()
                }
            }
        }

        flushBatch()

        BackfillResult(
            scanned = scanned,
            imported = imported,
            duplicatesOrSkipped = skipped,
            historicalCount = historicalCount
        )
    }
}
