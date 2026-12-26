package com.example.pesatrack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.pesatrack.data.TransactionEntity
import java.text.NumberFormat
import java.util.Locale

private val BgCanvas = Color(0xFFF6F6F2)
private val CardSurface = Color(0xFFFFFFFF)
private val SageAccent = Color(0xFF4F6F52)
private val FeePillBg = Color(0xFFF9E6E2)
private val FeePillText = Color(0xFFB55239)
private val MutedText = Color(0xFF6E736B)

data class ReviewSmsItem(
    val id: Long,
    val preview: String
)

@Composable
fun LedgerScreen(
    transactions: List<TransactionEntity>,
    categoryNamesById: Map<Long, String>,
    reviewQueue: List<ReviewSmsItem>,
    onOpenInsights: () -> Unit,
    onTagTransaction: (TransactionEntity) -> Unit,
    onMarkReviewed: (Long) -> Unit,
    onEnterByHand: (ReviewSmsItem) -> Unit
) {
    var selectedFilter by remember { mutableStateOf("All") }
    val filters = listOf("All", "Money out", "Money in", "Needs review")

    val outCents = transactions.filter { it.direction == "OUT" }.sumOf { it.amountCents }
    val inCents = transactions.filter { it.direction == "IN" }.sumOf { it.amountCents }
    val feeCents = transactions.sumOf { it.feeCents }
    val feePct = if (outCents > 0L) (feeCents.toDouble() / outCents.toDouble()) * 100.0 else 0.0

    val needsTagging = transactions.filter { it.needsTagging }
    val filteredTx = remember(transactions, selectedFilter) {
        when (selectedFilter) {
            "Money out" -> transactions.filter { it.direction == "OUT" }
            "Money in" -> transactions.filter { it.direction == "IN" }
            "Needs review" -> transactions.filter { it.needsTagging || it.direction == "UNKNOWN" }
            else -> transactions
        }
    }

    Scaffold(containerColor = BgCanvas) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Ledger", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                        Text("Local DB • Synced", style = MaterialTheme.typography.bodySmall, color = MutedText)
                    }
                    OutlinedButton(onClick = onOpenInsights, shape = RoundedCornerShape(12.dp)) {
                        Text("Insights")
                    }
                }
            }

            item {
                HeroSummaryCard(
                    spentCents = outCents,
                    feeCents = feeCents,
                    feePct = feePct,
                    outCount = transactions.count { it.direction == "OUT" },
                    inCount = transactions.count { it.direction == "IN" }
                )
            }

            if (needsTagging.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Needs tagging", fontWeight = FontWeight.SemiBold)
                                Surface(color = Color(0xFFE8ECE5), shape = RoundedCornerShape(999.dp)) {
                                    Text(
                                        "${needsTagging.size}",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                            Text("Auto-ruled merchants stay quiet", style = MaterialTheme.typography.bodySmall, color = MutedText)
                        }

                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            needsTagging.take(8).forEach { tx ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = CardSurface),
                                    modifier = Modifier
                                        .width(176.dp)
                                        .clickable { onTagTransaction(tx) }
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(tx.counterparty, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                        Text(formatKes(tx.amountCents), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text("Tap to tag →", style = MaterialTheme.typography.labelMedium, color = SageAccent)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    filters.forEach { label ->
                        FilterChip(
                            selected = selectedFilter == label,
                            onClick = { selectedFilter = label },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SageAccent,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            items(filteredTx, key = { it.txId }) { tx ->
                TransactionLedgerRow(
                    tx = tx,
                    categoryLabel = tx.categoryId?.let { categoryNamesById[it] } ?: "Tag",
                    onClick = { onTagTransaction(tx) }
                )
            }

            items(reviewQueue, key = { it.id }) { item ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardSurface),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("• Couldn't read this SMS", fontWeight = FontWeight.SemiBold, color = FeePillText)
                        Text(item.preview, style = MaterialTheme.typography.bodySmall, color = MutedText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onMarkReviewed(item.id) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E221D))
                            ) {
                                Text("Mark as reviewed")
                            }
                            OutlinedButton(onClick = { onEnterByHand(item) }) {
                                Text("Enter by hand")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroSummaryCard(
    spentCents: Long,
    feeCents: Long,
    feePct: Double,
    outCount: Int,
    inCount: Int
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("SPENT", style = MaterialTheme.typography.labelSmall, color = MutedText)
                    Text(formatKes(spentCents), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("FEES LOST", style = MaterialTheme.typography.labelSmall, color = MutedText)
                    Text(formatKes(feeCents), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .background(FeePillBg, RoundedCornerShape(999.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("${"%.1f".format(feePct)}% of spend", style = MaterialTheme.typography.labelSmall, color = FeePillText)
                    }
                }
            }
            HorizontalDivider(color = Color(0xFFECEEE9))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Out $outCount · In $inCount", style = MaterialTheme.typography.bodySmall, color = MutedText)
                Text("Room SQLite", style = MaterialTheme.typography.bodySmall, color = MutedText)
            }
        }
    }
}

@Composable
private fun TransactionLedgerRow(
    tx: TransactionEntity,
    categoryLabel: String,
    onClick: () -> Unit
) {
    val isIn = tx.direction == "IN"
    val sign = if (isIn) "+" else "-"

    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = if (isIn) Color(0xFFE7EFEA) else Color(0xFFEFF1EC),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = if (isIn) "IN" else "OUT",
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isIn) SageAccent else MutedText
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tx.counterparty, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${tx.txId} · ${tx.provider}", style = MaterialTheme.typography.bodySmall, color = MutedText)
                if (tx.feeCents > 0L) {
                    Box(
                        modifier = Modifier
                            .background(FeePillBg, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("Fee ${formatKes(tx.feeCents)}", style = MaterialTheme.typography.labelSmall, color = FeePillText)
                    }
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "$sign ${formatKes(tx.amountCents)}",
                    fontWeight = FontWeight.Bold,
                    color = if (isIn) SageAccent else Color(0xFF1E221D)
                )
                Text(
                    text = categoryLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (tx.needsTagging) SageAccent else MutedText
                )
            }
        }
    }
}

private fun formatKes(cents: Long): String {
    val nf = NumberFormat.getNumberInstance(Locale.US).apply {
        maximumFractionDigits = 0
    }
    return "KES ${nf.format(cents / 100L)}"
}
