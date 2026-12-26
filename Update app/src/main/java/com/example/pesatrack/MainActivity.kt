package com.example.pesatrack

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.pesatrack.data.AppDatabase
import com.example.pesatrack.data.TransactionEntity
import com.example.pesatrack.parser.HybridTransactionParser
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = AppDatabase.getInstance(applicationContext)

        setContent {
            PesaTrackPhase2Screen(db = db)
        }
    }
}

@Composable
private fun PesaTrackPhase2Screen(db: AppDatabase) {
    val scope = rememberCoroutineScope()
    val transactions by remember(db) { db.transactionDao().observeAll() }
        .collectAsState(initial = emptyList())
    val spentCents by remember(db) { db.transactionDao().observeTotalSpentSince(0L) }
        .collectAsState(initial = 0L)
    val feesCents by remember(db) { db.transactionDao().observeTotalFeesSince(0L) }
        .collectAsState(initial = 0L)

    var smsInput by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf("Paste an M-Pesa or Airtel SMS to test parsing.") }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("PesaTrack — Phase 2", style = MaterialTheme.typography.headlineMedium)
            Text("Stored: ${transactions.size} | Spent: KES ${"%.2f".format(spentCents / 100.0)}")
            Text("Transaction costs (fees): KES ${"%.2f".format(feesCents / 100.0)}")

            OutlinedTextField(
                value = smsInput,
                onValueChange = { smsInput = it },
                label = { Text("Paste SMS message") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3
            )

            Button(
                onClick = {
                    val text = smsInput.trim()
                    scope.launch {
                        val parsed = HybridTransactionParser.parse("MPESA", text)
                        if (parsed == null) {
                            statusMessage = "Regex missed (needs AI fallback or template tweak)."
                        } else {
                            val inserted = db.transactionDao().insertIgnore(parsed)
                            statusMessage = if (inserted == -1L) {
                                "Duplicate skipped: ${parsed.txId}"
                            } else {
                                "Saved ${parsed.txId} | Fee KES ${"%.2f".format(parsed.feeCents / 100.0)}"
                            }
                            smsInput = ""
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Parse & Save Transaction")
            }

            Text(statusMessage, style = MaterialTheme.typography.bodyMedium)

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(transactions, key = { it.txId }) { tx: TransactionEntity ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("${tx.txId} • ${tx.direction} • KES ${"%.2f".format(tx.amountCents / 100.0)}")
                            Text("To/From: ${tx.counterparty}")
                            Text("Fee: KES ${"%.2f".format(tx.feeCents / 100.0)}")
                        }
                    }
                }
            }
        }
    }
}
