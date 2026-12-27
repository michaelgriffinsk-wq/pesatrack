package com.example.pesatrack.data

import android.content.Context
import android.net.Uri
import android.provider.Telephony
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class RawSmsExportResult(
    val exportedCount: Int,
    val skippedCount: Int
)

object SmsRawExporter {

    private val formatter = DateTimeFormatter
        .ofPattern("yyyy-MM-dd HH:mm:ss")
        .withZone(ZoneId.systemDefault())

    /**
     * Dumps raw SMS records to [outputUri] as UTF-8 text.
     * Set [onlyFinancialSenders] = false to capture all 14k messages and inspect unknown formats.
     */
    suspend fun exportToTxt(
        context: Context,
        outputUri: Uri,
        onlyFinancialSenders: Boolean = false,
        onProgress: (exported: Int) -> Unit = {}
    ): RawSmsExportResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val uri: Uri = Telephony.Sms.CONTENT_URI
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.BODY
        )

        var exported = 0
        var skipped = 0

        val outputStream = resolver.openOutputStream(outputUri, "wt")
            ?: error("Unable to open destination file")

        BufferedWriter(OutputStreamWriter(outputStream, Charsets.UTF_8), 64 * 1024).use { writer ->
            writer.write("# PesaTrack Raw SMS Dump\n")
            writer.write("# Format: [id] | timestamp | box | sender | body\n\n")

            resolver.query(
                uri,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
                val addrIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.TYPE)
                val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)

                while (cursor.moveToNext()) {
                    val address = cursor.getString(addrIdx)?.trim().orEmpty()
                    val body = cursor.getString(bodyIdx).orEmpty()

                    if (onlyFinancialSenders && !looksFinancial(address, body)) {
                        skipped++
                        continue
                    }

                    val id = cursor.getLong(idIdx)
                    val dateMs = cursor.getLong(dateIdx)
                    val box = when (cursor.getInt(typeIdx)) {
                        Telephony.Sms.MESSAGE_TYPE_INBOX -> "INBOX"
                        Telephony.Sms.MESSAGE_TYPE_SENT -> "SENT"
                        Telephony.Sms.MESSAGE_TYPE_DRAFT -> "DRAFT"
                        Telephony.Sms.MESSAGE_TYPE_OUTBOX -> "OUTBOX"
                        else -> "OTHER"
                    }
                    val stamp = formatter.format(Instant.ofEpochMilli(dateMs))
                    val singleLineBody = body.replace("\r\n", " ").replace("\n", " ").trim()

                    writer.write("[$id] | $stamp | $box | $address | $singleLineBody\n")
                    exported++

                    if (exported % 500 == 0) {
                        writer.flush()
                        withContext(Dispatchers.Main) { onProgress(exported) }
                    }
                }
            }
            writer.flush()
        }

        RawSmsExportResult(exportedCount = exported, skippedCount = skipped)
    }

    private fun looksFinancial(address: String, body: String): Boolean {
        val hay = "${address.uppercase()} ${body.uppercase()}"
        return hay.contains("MPESA") ||
            hay.contains("M-PESA") ||
            hay.contains("AIRTEL") ||
            hay.contains("KES") ||
            hay.contains("KSH") ||
            hay.contains("CONFIRMED")
    }
}

