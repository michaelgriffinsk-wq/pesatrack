package com.example.pesatrack.ui

import android.app.DatePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.pesatrack.data.TransactionEntity
import com.example.pesatrack.parser.TagParser
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class CategoryBreakdown(
    val parent: String,
    val totalCents: Long,
    val subtags: List<Pair<String, Long>>
)

private data class AnalyticsComputed(
    val totalSpendCents: Long,
    val breakdowns: List<CategoryBreakdown>,
    val topMerchants: List<Pair<String, Long>>
)

@Composable
fun AnalyticsScreen(
    transactions: List<TransactionEntity>,
    categoryNamesById: Map<Long, String>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val dateFmt = remember { DateTimeFormatter.ofPattern("dd MMM yyyy") }

    var startDate by remember { mutableStateOf(LocalDate.now(zone).withDayOfMonth(1)) }
    var endDate by remember { mutableStateOf(LocalDate.now(zone)) }
    val expandedParents = remember { mutableStateMapOf<String, Boolean>() }

    val startMs = remember(startDate) { startDate.atStartOfDay(zone).toInstant().toEpochMilli() }
    val endMs = remember(endDate) {
        endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
    }

    val computed by produceState(
        initialValue = AnalyticsComputed(0L, emptyList(), emptyList()),
        key1 = transactions,
        key2 = categoryNamesById,
        key3 = startMs to endMs
    ) {
        value = withContext(Dispatchers.Default) {
            val spendTxs = transactions.filter {
                it.direction == "OUT" &&
                    !it.isInternalTransfer &&
                    it.createdAtEpochMs in startMs..endMs
            }

            val totalSpendCents = spendTxs.sumOf { it.amountCents }

            val breakdowns = spendTxs
                .groupBy { tx ->
                    val parsed = tx.customTag?.let { TagParser.parse(it) }
                    parsed?.parentName
                        ?: tx.categoryId?.let { categoryNamesById[it] }
                        ?: "Untagged"
                }
                .entries
                .map { (parent, list) ->
                    val subMap = mutableMapOf<String, Long>()
                    list.forEach { tx ->
                        val sub = tx.customTag?.let { TagParser.parse(it)?.subTag }
                        if (!sub.isNullOrBlank()) {
                            subMap[sub] = (subMap[sub] ?: 0L) + tx.amountCents
                        }
                    }
                    CategoryBreakdown(
                        parent = parent,
                        totalCents = list.sumOf { it.amountCents },
                        subtags = subMap.entries.sortedByDescending { it.value }.map { it.key to it.value }
                    )
                }
                .sortedByDescending { it.totalCents }

            val topMerchants = spendTxs
                .groupBy { it.counterparty.ifBlank { "Unknown" } }
                .mapValues { (_, list) -> list.sumOf { it.amountCents } }
                .entries
                .sortedByDescending { it.value }
                .take(8)
                .map { it.key to it.value }

            AnalyticsComputed(
                totalSpendCents = totalSpendCents,
                breakdowns = breakdowns,
                topMerchants = topMerchants
            )
        }
    }

    val totalSpendCents = computed.totalSpendCents
    val breakdowns = computed.breakdowns
    val topMerchants = computed.topMerchants

    fun pickDate(initial: LocalDate, onPicked: (LocalDate) -> Unit) {
        DatePickerDialog(
            context,
            { _, year, month, day -> onPicked(LocalDate.of(year, month + 1, day)) },
            initial.year,
            initial.monthValue - 1,
            initial.dayOfMonth
        ).show()
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text(
                text = "Analytics",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 12.dp)
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        pickDate(startDate) { picked ->
                            startDate = picked
                            if (picked.isAfter(endDate)) endDate = picked
                        }
                    }
                ) {
                    Text("From: ${startDate.format(dateFmt)}")
                }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        pickDate(endDate) { picked ->
                            endDate = picked
                            if (picked.isBefore(startDate)) startDate = picked
                        }
                    }
                ) {
                    Text("To: ${endDate.format(dateFmt)}")
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Total Expenditure", style = MaterialTheme.typography.labelMedium)
                    Text(
                        text = "KES ${"%,.2f".format(totalSpendCents / 100.0)}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        item {
            Text(
                text = "By Category (tap to expand subtags)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        items(breakdowns, key = { it.parent }) { item ->
            val share = if (totalSpendCents > 0L) item.totalCents.toFloat() / totalSpendCents.toFloat() else 0f
            val isExpanded = expandedParents[item.parent] == true

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = item.subtags.isNotEmpty()) {
                        expandedParents[item.parent] = !isExpanded
                    }
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(item.parent, fontWeight = FontWeight.SemiBold)
                        Text(
                            "KES ${"%,.2f".format(item.totalCents / 100.0)} (${(share * 100).toInt()}%)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    LinearProgressIndicator(
                        progress = { share.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isExpanded && item.subtags.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            item.subtags.forEach { (sub, cents) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("• [$sub]", style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        "KES ${"%,.2f".format(cents / 100.0)}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Top Counterparties",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        items(topMerchants, key = { it.first }) { (merchant, cents) ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(merchant, fontWeight = FontWeight.Medium)
                    Text("KES ${"%,.2f".format(cents / 100.0)}")
                }
            }
        }
    }
}
