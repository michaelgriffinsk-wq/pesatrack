package com.example.pesatrack

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.pesatrack.data.AppDatabase
import com.example.pesatrack.data.CategoryEntity
import com.example.pesatrack.parser.HybridTransactionParser
import com.example.pesatrack.ui.LedgerScreen
import com.example.pesatrack.ui.ReviewSmsItem
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = AppDatabase.getInstance(applicationContext)

        setContent {
            PesaTrackApp(db = db)
        }
    }
}

@Composable
private fun PesaTrackApp(db: AppDatabase) {
    val scope = rememberCoroutineScope()
    val dao = remember(db) { db.transactionDao() }

    val transactions by dao.observeAll().collectAsState(initial = emptyList())
    val categories by dao.observeCategories().collectAsState(initial = emptyList())
    val categoryMap = remember(categories) { categories.associate { it.id to it.name } }

    var showTester by remember { mutableStateOf(true) }
    var smsInput by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val reviewQueue = remember { mutableStateListOf<ReviewSmsItem>() }

    LaunchedEffect(Unit) {
        listOf("Groceries", "Transport", "Family", "Bills", "Eating out", "Airtime & data", "Fuel").forEach { name ->
            dao.insertCategory(CategoryEntity(name = name))
        }
    }

    Column {
        if (showTester) {
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = smsInput,
                        onValueChange = { smsInput = it },
                        label = { Text("Test paste (1 SMS)") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val raw = smsInput.trim()
                            if (raw.isEmpty()) return@Button
                            scope.launch {
                                val parsed = HybridTransactionParser.parse("MPESA", raw)
                                if (parsed == null) {
                                    reviewQueue.add(0, ReviewSmsItem(System.currentTimeMillis(), raw))
                                    status = "Sent to Needs review"
                                } else {
                                    val ruleCatId = dao.findCategoryForMerchant(parsed.counterparty.lowercase())
                                    val toSave = if (ruleCatId != null) {
                                        parsed.copy(categoryId = ruleCatId, needsTagging = false)
                                    } else {
                                        parsed
                                    }
                                    val inserted = dao.insertIgnore(toSave)
                                    status = if (inserted == -1L) "Duplicate ${parsed.txId}" else "Saved ${parsed.txId}"
                                    smsInput = ""
                                }
                            }
                        }) { Text("Parse") }
                        Button(onClick = { showTester = false }) { Text("Hide") }
                    }
                    if (status.isNotEmpty()) Text(status)
                }
            }
        }

        LedgerScreen(
            transactions = transactions,
            categoryNamesById = categoryMap,
            reviewQueue = reviewQueue,
            onOpenInsights = { /* Next: fee-by-channel breakdown sheet */ },
            onTagTransaction = { tx ->
                val fallbackId = categories.firstOrNull()?.id ?: return@LedgerScreen
                scope.launch { dao.tagTransaction(tx.txId, fallbackId) }
            },
            onMarkReviewed = { id -> reviewQueue.removeAll { it.id == id } },
            onEnterByHand = { item ->
                smsInput = item.preview
                showTester = true
                reviewQueue.removeAll { it.id == item.id }
            }
        )
    }
}
