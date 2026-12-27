package com.example.pesatrack.ui

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.pesatrack.data.TransactionEntity
import com.example.pesatrack.parser.TagParser
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale

enum class HistoryGranularity(val label: String) {
    HOUR("Hour"),
    DAY("Day"),
    WEEK("Week"),
    MONTH("Month"),
    YEAR("Year")
}

data class HistoryBucket(
    val key: String,
    val label: String,
    val inCents: Long,
    val outCents: Long,
    val txCount: Int
)

@Composable
fun HistoryScreen(
    transactions: List<TransactionEntity>,
    categoryNamesById: Map<Long, String>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val dateFmt = remember { DateTimeFormatter.ofPattern("dd MMM yyyy") }

    var granularity by remember { mutableStateOf(HistoryGranularity.MONTH) }
    var startDate by remember { mutableStateOf(LocalDate.now(zone).minusMonths(1)) }
    var endDate by remember { mutableStateOf(LocalDate.now(zone)) }
    var searchQuery by remember { mutableStateOf("") }

    val startMs = remember(startDate) { startDate.atStartOfDay(zone).toInstant().toEpochMilli() }
    val endMs = remember(endDate) {
        endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
    }

    val filtered = remember(transactions, categoryNamesById, startMs, endMs, searchQuery) {
        val needle = searchQuery.trim().lowercase()
        transactions.filter { tx ->
            if (tx.occurredAtEpochMs !in startMs..endMs) return@filter false
            if (needle.isEmpty()) return@filter true

            val parsedTag = tx.customTag?.let { TagParser.parse(it) }
            val categoryName = tx.categoryId?.let { categoryNamesById[it] }.orEmpty()

            tx.counterparty.lowercase().contains(needle) ||
                categoryName.lowercase().contains(needle) ||
                tx.customTag.orEmpty().lowercase().contains(needle) ||
                parsedTag?.parentName?.lowercase()?.contains(needle) == true ||
                parsedTag?.subTag?.lowercase()?.contains(needle) == true ||
                tx.txId.lowercase().contains(needle)
        }
    }

    val totalIn = remember(filtered) {
        filtered.filter { it.direction == "IN" && !it.isInternalTransfer }.sumOf { it.amountCents }
    }
    val totalOut = remember(filtered) {
        filtered.filter { it.direction == "OUT" && !it.isInternalTransfer }.sumOf { it.amountCents }
    }

    val buckets = remember(filtered, granularity) {
        val grouped = filtered.groupBy { tx ->
            val dt = Instant.ofEpochMilli(tx.occurredAtEpochMs).atZone(zone)
            when (granularity) {
                HistoryGranularity.HOUR -> {
                    val key = dt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH"))
                    key to dt.format(DateTimeFormatter.ofPattern("dd MMM, HH:00"))
                }
                HistoryGranularity.DAY -> {
                    val key = dt.toLocalDate().toString()
                    key to dt.format(DateTimeFormatter.ofPattern("EEE, dd MMM yyyy"))
                }
                HistoryGranularity.WEEK -> {
                    val wf = WeekFields.of(Locale.getDefault())
                    val week = dt.get(wf.weekOfWeekBasedYear())
                    val year = dt.get(wf.weekBasedYear())
                    "$year-W%02d".format(week) to "Week $week, $year"
                }
                HistoryGranularity.MONTH -> {
                    val key = dt.format(DateTimeFormatter.ofPattern("yyyy-MM"))
                    key to dt.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
                }
                HistoryGranularity.YEAR -> {
                    val key = dt.year.toString()
                    key to key
                }
            }
        }
        grouped.entries
            .sortedByDescending { it.key.first }
            .map { (keyPair, list) ->
                val inCents = list.filter { it.direction == "IN" && !it.isInternalTransfer }.sumOf { it.amountCents }
                val outCents = list.filter { it.direction == "OUT" && !it.isInternalTransfer }.sumOf { it.amountCents }
                HistoryBucket(
                    key = keyPair.first,
                    label = keyPair.second,
                    inCents = inCents,
                    outCents = outCents,
                    txCount = list.size
                )
            }
    }

    fun pickDate(initial: LocalDate, onPicked: (LocalDate) -> Unit) {
        DatePickerDialog(
            context,
            { _, year, month, day ->
                onPicked(LocalDate.of(year, month + 1, day))
            },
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
                text = "History",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 12.dp)
            )
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Search vendor, category, or [subtag]") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        TextButton(onClick = { searchQuery = "" }) {
                            Text("Clear")
                        }
                    }
                }
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HistoryGranularity.entries.forEach { g ->
                    FilterChip(
                        selected = granularity == g,
                        onClick = { granularity = g },
                        label = { Text(g.label) }
                    )
                }
            }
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("In", style = MaterialTheme.typography.labelMedium)
                        Text("KES ${"%,.2f".format(totalIn / 100.0)}", fontWeight = FontWeight.SemiBold)
                    }
                    Column {
                        Text("Out", style = MaterialTheme.typography.labelMedium)
                        Text("KES ${"%,.2f".format(totalOut / 100.0)}", fontWeight = FontWeight.SemiBold)
                    }
                    Column {
                        Text("Net", style = MaterialTheme.typography.labelMedium)
                        Text("KES ${"%,.2f".format((totalIn - totalOut) / 100.0)}", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (buckets.isEmpty()) {
            item {
                Text(
                    text = if (searchQuery.isBlank()) {
                        "No transactions in this date range."
                    } else {
                        "No matching transactions for \"$searchQuery\"."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            }
        } else {
            items(buckets, key = { it.key }) { bucket ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(bucket.label, fontWeight = FontWeight.SemiBold)
                            Text("${bucket.txCount} tx", style = MaterialTheme.typography.labelMedium)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("In: KES ${"%,.2f".format(bucket.inCents / 100.0)}")
                            Text("Out: KES ${"%,.2f".format(bucket.outCents / 100.0)}")
                        }
                    }
                }
            }
        }
    }
}

