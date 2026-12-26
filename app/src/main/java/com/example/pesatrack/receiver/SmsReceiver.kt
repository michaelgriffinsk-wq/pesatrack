package com.example.pesatrack.receiver

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.pesatrack.MainActivity
import com.example.pesatrack.data.AppDatabase
import com.example.pesatrack.parser.HybridTransactionParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val grouped = messages
            .groupBy { it.originatingAddress.orEmpty() }
            .mapValues { (_, parts) -> parts.joinToString(separator = "") { it.messageBody.orEmpty() } }

        val pendingResult = goAsync()
        val appContext = context.applicationContext

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val db = AppDatabase.getInstance(appContext)
                val dao = db.transactionDao()
                val ownSuffixes = dao.observeOwnLines().first().map { it.normalizedSuffix }.toSet()

                for ((sender, body) in grouped) {
                    if (!looksLikeMoneySms(sender, body)) continue

                    val parsed = HybridTransactionParser.parse(
                        providerHint = sender,
                        rawBody = body,
                        ownLineSuffixes = ownSuffixes,
                        fallbackEpochMs = System.currentTimeMillis()
                    ) ?: continue

                    val ruleCatId = if (!parsed.isInternalTransfer) {
                        dao.findCategoryForMerchant(parsed.counterparty.lowercase())
                    } else {
                        null
                    }

                    val toSave = if (ruleCatId != null) {
                        parsed.copy(categoryId = ruleCatId, needsTagging = false, isHistoricalImport = false)
                    } else {
                        parsed.copy(isHistoricalImport = false)
                    }

                    val insertedRowId = dao.insertIgnore(toSave)
                    if (insertedRowId != -1L) {
                        notifyCaptured(
                            context = appContext,
                            txId = toSave.txId,
                            title = if (toSave.isInternalTransfer) "Self-transfer logged" else "${toSave.direction} · ${toSave.counterparty}",
                            body = "KES ${"%.2f".format(toSave.amountCents / 100.0)} • Fee KES ${"%.2f".format(toSave.feeCents / 100.0)}"
                        )
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun notifyCaptured(context: Context, txId: String, title: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val channelId = "pesatrack_live_tx"
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Live Transactions",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            manager.createNotificationChannel(channel)
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            txId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(txId.hashCode(), notification)
    }

    companion object {
        internal fun looksLikeMoneySms(sender: String, body: String): Boolean {
            val s = sender.uppercase()
            val b = body.uppercase()
            val knownSender = s.contains("MPESA") || s.contains("M-PESA") || s.contains("AIRTEL") || s.contains("SAFARICOM")
            val moneyCue = b.contains("CONFIRMED") || b.contains("MPESA ID") || b.contains("TRANSACTION COST") ||
                (b.contains("BOUGHT") && b.contains("AIRTIME")) ||
                (b.contains("KSH") && (b.contains("SENT TO") || b.contains("PAID TO") || b.contains("RECEIVED") || b.contains("BUNDLE")))
            return knownSender || moneyCue
        }
    }
}
