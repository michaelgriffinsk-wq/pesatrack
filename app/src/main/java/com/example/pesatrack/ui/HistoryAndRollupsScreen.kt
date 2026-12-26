package com.example.pesatrack.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import com.example.pesatrack.data.TransactionEntity
import com.example.pesatrack.parser.TagParser
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val BgCanvas = Color(0xFFF6F6F2)
private val CardSurface = Color(0xFFFFFFFF)
private val SageAccent = Color(0xFF4F6F52)
private val FeePillText = Color(0xFFB55239)
private val MutedText = Color(0xFF6E736B)

private data class SubTagRollup(val label: String, val spentCents: Long, val count: Int)
private data class ParentRollup(
    val parent: String,
    val totalSpentCents: Long,
    val count: Int,
    val subTags: List<SubTagRollup>
)

private data class MonthSummary(
    val monthLabel: String,
    val receivedCents: Long,
    val spentCents: Long,
    val lostMiscCents: Long
)

private data class YearSummary(
    val year: String,
    val receivedCents: Long,
    val spentCents: Long,
    val lostMiscCents: Long,
    val months: List<MonthSummary>
)

@Composable
fun HistoryAndRollupsScreen(
    transactions: List<TransactionEntity>,
    categoryNamesById: Map<Long, String>,
    onBackToLedger: () -> Unit
) {
    var tab by remember { mutableStateOf("Annual History") }
    val nairobiZone = remember { TimeZone.getTimeZone("Africa/Nairobi") }
    val yearFormatter = remember { SimpleDateFormat("yyyy", Locale.US).apply { timeZone = nairobiZone } }
    val monthFormatter = remember { SimpleDateFormat("MMM yyyy", Locale.US).apply { timeZone = nairobiZone } }

    val yearSummaries = remember(transactions, categoryNamesById) {
        transactions
            .groupBy { yearFormatter.format(Date(it.createdAtEpochMs)) }
            .toSortedMap(compareByDescending { it })
            .map { (year, rows) ->
                val received = rows.filter { it.direction == "IN" }.sumOf { it.amountCents }
                val spent = rows.filter { it.direction == "OUT" && !it.isInternalTransfer }.sumOf { it.amountCents }
                val lostMisc = rows.sumOf { tx ->
                    val cat = tx.categoryId?.let { categoryNamesById[it] }.orEmpty()
                    val isMisc = cat.contains("misc", true) || tx.customTag.orEmpty().contains("misc", true)
                    val miscSpend = if (tx.direction == "OUT" && !tx.isInternalTransfer && isMisc) tx.amountCents else 0L
                    tx.feeCents + miscSpend
                }
                val months = rows
                    .groupBy { monthFormatter.format(Date(it.createdAtEpochMs)) }
                    .map { (label, mRows) ->
                        MonthSummary(
                            monthLabel = label,
                            receivedCents = mRows.filter { it.direction == "IN" }.sumOf { it.amountCents },
                            spentCents = mRows.filter { it.direction == "OUT" && !it.isInternalTransfer }.sumOf { it.amountCents },
                            lostMiscCents = mRows.sumOf { tx ->
                                val cat = tx.categoryId?.let { categoryNamesById[it] }.orEmpty()
                                val isMisc = cat.contains("misc", true) || tx.customTag.orEmpty().contains("misc", true)
                                val miscSpend = if (tx.direction == "OUT" && !tx.isInternalTransfer && isMisc) tx.amountCents else 0L
                                tx.feeCents + miscSpend
                            }
                        )
                    }
                YearSummary(year, received, spent, lostMisc, months)
            }
    }

    val categoryRollups = remember(transactions, categoryNamesById) {
        val spendRows = transactions.filter { it.direction == "OUT" && !it.isInternalTransfer }
        val parsedPairs = spendRows.map { tx ->
            val parsed = TagParser.parse(tx.customTag)
            val parent = parsed?.parentName
                ?: tx.categoryId?.let { categoryNamesById[it] }
                ?: "Uncategorized"
            val sub = parsed?.subTag
            Triple(parent, sub, tx.amountCents)
        }
        parsedPairs
            .groupBy { it.first }
            .map { (parent, items) ->
                val subs = items
                    .mapNotNull { (_, sub, cents) -> sub?.let { it to cents } }
                    .groupBy({ it.first }, { it.second })
                    .map { (label, amounts) -> SubTagRollup(label, amounts.sum(), amounts.size) }
                    .sortedByDescending { it.spentCents }
                ParentRollup(
                    parent = parent,
                    totalSpentCents = items.sumOf { it.third },
                    count = items.size,
                    subTags = subs
                )
            }
            .sortedByDescending { it.totalSpentCents }
    }

    val expandedYears = remember { mutableStateMapOf<String, Boolean>() }
    val expandedParents = remember { mutableStateMapOf<String, Boolean>() }

    Scaffold(containerColor = BgCanvas) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(tab, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedButton(onClick = onBackToLedger, shape = RoundedCornerShape(12.dp)) {
                        Text("Ledger")
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { tab = "Annual History" }) { Text("Annual History") }
                    OutlinedButton(onClick = { tab = "Category Rollups" }) { Text("Category Rollups") }
                }
            }

            if (tab == "Annual History") {
                items(yearSummaries, key = { it.year }) { yr ->
                    val expanded = expandedYears[yr.year] ?: (yr.year == "2026")
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CardSurface),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { expandedYears[yr.year] = !expanded },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("${if (expanded) "▾" else "▸"} ${yr.year}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("Tap to ${if (expanded) "collapse" else "expand"}", style = MaterialTheme.typography.bodySmall, color = MutedText)
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Received", style = MaterialTheme.typography.labelSmall, color = MutedText)
                                    Text(formatKes(yr.receivedCents), fontWeight = FontWeight.SemiBold, color = SageAccent)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Spent", style = MaterialTheme.typography.labelSmall, color = MutedText)
                                    Text(formatKes(yr.spentCents), fontWeight = FontWeight.SemiBold)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("Lost / Misc", style = MaterialTheme.typography.labelSmall, color = MutedText)
                                    Text(formatKes(yr.lostMiscCents), fontWeight = FontWeight.SemiBold, color = FeePillText)
                                }
                            }
                            AnimatedVisibility(visible = expanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    HorizontalDivider()
                                    yr.months.forEach { m ->
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(m.monthLabel, style = MaterialTheme.typography.bodySmall)
                                            Text(
                                                "In ${formatKes(m.receivedCents)} · Out ${formatKes(m.spentCents)} · Misc ${formatKes(m.lostMiscCents)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MutedText
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                items(categoryRollups, key = { it.parent }) { group ->
                    val expanded = expandedParents[group.parent] ?: false
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CardSurface),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { expandedParents[group.parent] = !expanded },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("${if (expanded && group.subTags.isNotEmpty()) "▾" else "▸"} ${group.parent}", fontWeight = FontWeight.SemiBold)
                                    Text("${group.count} transactions", style = MaterialTheme.typography.bodySmall, color = MutedText)
                                }
                                Text(formatKes(group.totalSpentCents), fontWeight = FontWeight.Bold)
                            }
                            AnimatedVisibility(visible = expanded && group.subTags.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    HorizontalDivider()
                                    group.subTags.forEach { sub ->
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("  [${sub.label}] (${sub.count})", style = MaterialTheme.typography.bodySmall, color = MutedText)
                                            Text(formatKes(sub.spentCents), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatKes(cents: Long): String {
    val nf = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 0 }
    return "KES ${nf.format(cents / 100L)}"
}
