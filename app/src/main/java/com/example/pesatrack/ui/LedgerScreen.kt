package com.example.pesatrack.ui

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.runtime.mutableStateMapOf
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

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
    onOpenSavingsAndInvestments: () -> Unit,
    onTagTransaction: (TransactionEntity) -> Unit,
    onMarkReviewed: (Long) -> Unit,
    onEnterByHand: (ReviewSmsItem) -> Unit
) {
    var selectedFilter by remember { mutableStateOf("All") }
    var savingsOnly by remember { mutableStateOf(false) }
    val filters = listOf("All", "Money out", "Money in", "Transfers", "Needs review", "History")

    val nairobiZone = remember { TimeZone.getTimeZone("Africa/Nairobi") }
    val dayKeyFormatter = remember {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = nairobiZone }
    }
    val dayLabelFormatter = remember {
        SimpleDateFormat("EEE, dd MMM yyyy", Locale.US).apply { timeZone = nairobiZone }
    }

    val todayKey = remember(nairobiZone) { dayKeyFormatter.format(Date()) }
    val todayTx = remember(transactions, todayKey) {
        transactions.filter { dayKeyFormatter.format(Date(it.createdAtEpochMs)) == todayKey }
    }

    val todayIn = todayTx.filter { it.direction == "IN" }.sumOf { it.amountCents }
    val todayOut = todayTx.filter { it.direction == "OUT" && !it.isInternalTransfer }.sumOf { it.amountCents }
    val todayLoss = todayTx.sumOf { it.feeCents }

    val needsTagging = remember(transactions) {
        transactions.filter { it.needsTagging && !it.isHistoricalImport }
    }

    val baseList = remember(transactions, categoryNamesById, savingsOnly) {
        if (!savingsOnly) transactions
        else transactions.filter { tx ->
            val catName = tx.categoryId?.let { categoryNamesById[it] }.orEmpty()
            val tagText = tx.customTag.orEmpty()
            val combined = "$catName $tagText".lowercase(Locale.US)
            combined.contains("saving") || combined.contains("invest")
        }
    }

    val filteredTx = remember(baseList, selectedFilter) {
        when (selectedFilter) {
            "Money out" -> baseList.filter { it.direction == "OUT" && !it.isInternalTransfer }
            "Money in" -> baseList.filter { it.direction == "IN" }
            "Transfers" -> baseList.filter { it.isInternalTransfer || it.direction == "TRANSFER_OUT" }
            "Needs review" -> baseList.filter { (it.needsTagging && !it.isHistoricalImport) || it.direction == "UNKNOWN" }
            "History" -> baseList.filter { it.isHistoricalImport }
            else -> baseList
        }
    }

    val groupedByDay = remember(filteredTx) {
        filteredTx
            .groupBy { dayKeyFormatter.format(Date(it.createdAtEpochMs)) }
            .map { (key, items) ->
                val sampleDate = Date(items.first().createdAtEpochMs)
                val dayIn = items.filter { it.direction == "IN" }.sumOf { it.amountCents }
                val dayOut = items.filter { it.direction == "OUT" && !it.isInternalTransfer }.sumOf { it.amountCents }
                val dayLoss = items.sumOf { it.feeCents }
                DayGroup(
                    key = key,
                    label = dayLabelFormatter.format(sampleDate),
                    inCents = dayIn,
                    outCents = dayOut,
                    lossCents = dayLoss,
                    transactions = items
                )
            }
    }

    val collapsedDays = remember { mutableStateMapOf<String, Boolean>() }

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
                        Text(
                            if (savingsOnly) "Savings & Investments" else "Ledger",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text("Africa/Nairobi • Local DB", style = MaterialTheme.typography.bodySmall, color = MutedText)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                savingsOnly = !savingsOnly
                                onOpenSavingsAndInvestments()
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(if (savingsOnly) "All" else "S&I")
                        }
                    }
                }
            }

            item {
                TodayHeroCard(
                    inCents = todayIn,
                    outCents = todayOut,
                    lossCents = todayLoss,
                    count = todayTx.size
                )
            }

            if (needsTagging.isNotEmpty() && !savingsOnly) {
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
                            Text("History imports stay quiet", style = MaterialTheme.typography.bodySmall, color = MutedText)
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
                                        Text("Tap to tag ->", style = MaterialTheme.typography.labelMedium, color = SageAccent)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (todayTx.isNotEmpty() && !savingsOnly) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Today's transactions", fontWeight = FontWeight.SemiBold)
                        todayTx.forEach { tx ->
                            TransactionLedgerRow(
                                tx = tx,
                                categoryLabel = tx.customTag?.takeIf { it.isNotBlank() }
                                    ?: tx.categoryId?.let { categoryNamesById[it] }
                                    ?: "Tag",
                                onClick = { onTagTransaction(tx) }
                            )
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

            groupedByDay.forEach { group ->
                val isCollapsed = collapsedDays[group.key] ?: (group.key != todayKey)
                item(key = "header_${group.key}") {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFECEEE9)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { collapsedDays[group.key] = !isCollapsed }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${if (isCollapsed) "▸" else "▾"} ${group.label}",
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "In ${formatKes(group.inCents)} · Out ${formatKes(group.outCents)} · Loss ${formatKes(group.lossCents)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                item(key = "body_${group.key}") {
                    AnimatedVisibility(visible = !isCollapsed) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            group.transactions.forEach { tx ->
                                TransactionLedgerRow(
                                    tx = tx,
                                    categoryLabel = tx.customTag?.takeIf { it.isNotBlank() }
                                        ?: tx.categoryId?.let { categoryNamesById[it] }
                                        ?: if (tx.isHistoricalImport) "History" else "Tag",
                                    onClick = { onTagTransaction(tx) }
                                )
                            }
                        }
                    }
                }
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

private data class DayGroup(
    val key: String,
    val label: String,
    val inCents: Long,
    val outCents: Long,
    val lossCents: Long,
    val transactions: List<TransactionEntity>
)

@Composable
private fun TodayHeroCard(
    inCents: Long,
    outCents: Long,
    lossCents: Long,
    count: Int
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("TODAY", style = MaterialTheme.typography.labelSmall, color = MutedText)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("IN", style = MaterialTheme.typography.labelSmall, color = MutedText)
                    Text(formatKes(inCents), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = SageAccent)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("OUT", style = MaterialTheme.typography.labelSmall, color = MutedText)
                    Text(formatKes(outCents), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("LOSS", style = MaterialTheme.typography.labelSmall, color = MutedText)
                    Text(formatKes(lossCents), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = FeePillText)
                }
            }
            HorizontalDivider(color = Color(0xFFECEEE9))
            Text("$count transactions today (transfers excluded from Out)", style = MaterialTheme.typography.bodySmall, color = MutedText)
        }
    }
}

@Composable
private fun TransactionLedgerRow(
    tx: TransactionEntity,
    categoryLabel: String,
    onClick: () -> Unit
) {
    val isTransfer = tx.isInternalTransfer || tx.direction == "TRANSFER_OUT"
    val isIn = tx.direction == "IN"
    val badgeText = when {
        isTransfer -> "XFER"
        isIn -> "IN"
        else -> "OUT"
    }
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
                color = when {
                    isTransfer -> Color(0xFFE8ECE5)
                    isIn -> Color(0xFFE7EFEA)
                    else -> Color(0xFFEFF1EC)
                },
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = badgeText,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isIn) SageAccent else MutedText
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tx.counterparty, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${tx.txId} · ${tx.provider} · ${tx.channel}", style = MaterialTheme.typography.bodySmall, color = MutedText)
                if (tx.feeCents > 0L) {
                    Box(
                        modifier = Modifier
                            .background(FeePillBg, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("Loss ${formatKes(tx.feeCents)}", style = MaterialTheme.typography.labelSmall, color = FeePillText)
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
                    color = if (tx.needsTagging && !tx.isHistoricalImport) SageAccent else MutedText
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
