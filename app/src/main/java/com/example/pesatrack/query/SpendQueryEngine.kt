package com.example.pesatrack.query

import com.example.pesatrack.data.DailyBalanceEntity
import com.example.pesatrack.data.TransactionEntity
import com.example.pesatrack.parser.TagParser
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class CategorySpendSummary(
    val parent: String,
    val totalCents: Long,
    val txCount: Int,
    val subTags: Map<String, Long>
)

data class SpendContextSnapshot(
    val periodLabel: String,
    val receivedCents: Long,
    val spentCents: Long,
    val feesCents: Long,
    val categories: List<CategorySpendSummary>
)

object SpendQueryEngine {

    private val nairobiZone = TimeZone.getTimeZone("Africa/Nairobi")

    fun dayKey(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = nairobiZone }.format(Date(epochMs))

    /**
     * Resolves opening balance for a day:
     * 1) Explicit manual override in `daily_balances`
     * 2) Previous day's latest SMS `balanceCents` (or previous day's computed closing balance)
     * 3) Earliest SMS balance recorded on that day minus its net delta if available
     */
    fun resolveOpeningBalanceCents(
        targetDayKey: String,
        transactions: List<TransactionEntity>,
        overridesByDay: Map<String, DailyBalanceEntity>
    ): Pair<Long?, Boolean> {
        overridesByDay[targetDayKey]?.let { override ->
            return override.openingBalanceCents to override.isManualOverride
        }

        val sorted = transactions.sortedBy { it.createdAtEpochMs }
        val prevDayKey = previousDayKey(targetDayKey)
        val prevDayTx = sorted.filter { dayKey(it.createdAtEpochMs) == prevDayKey }

        val prevSmsBalance = prevDayTx.lastOrNull { it.balanceCents != null }?.balanceCents
        if (prevSmsBalance != null) {
            return prevSmsBalance to false
        }

        val prevOpening = overridesByDay[prevDayKey]?.openingBalanceCents
        if (prevOpening != null && prevDayTx.isNotEmpty()) {
            val net = prevDayTx.sumOf { tx ->
                when (tx.direction) {
                    "IN" -> tx.amountCents - tx.feeCents
                    "OUT", "TRANSFER_OUT" -> -(tx.amountCents + tx.feeCents)
                    else -> -tx.feeCents
                }
            }
            return (prevOpening + net) to false
        }

        return null to false
    }

    fun buildSnapshot(
        question: String,
        transactions: List<TransactionEntity>,
        categoryNamesById: Map<Long, String>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): SpendContextSnapshot {
        val q = question.lowercase(Locale.US)
        val cal = Calendar.getInstance(nairobiZone).apply { timeInMillis = nowEpochMs }

        val cutoffMs: Long?
        val periodLabel: String
        when {
            q.contains("today") -> {
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cutoffMs = cal.timeInMillis
                periodLabel = "Today"
            }
            q.contains("this month") || q.contains("month") -> {
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cutoffMs = cal.timeInMillis
                periodLabel = "Month to date"
            }
            q.contains("this year") || q.contains("year") -> {
                cal.set(Calendar.DAY_OF_YEAR, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cutoffMs = cal.timeInMillis
                periodLabel = "Year to date"
            }
            else -> {
                cutoffMs = null
                periodLabel = "All time"
            }
        }

        val scoped = cutoffMs?.let { c -> transactions.filter { it.createdAtEpochMs >= c } } ?: transactions
        val received = scoped.filter { it.direction == "IN" }.sumOf { it.amountCents }
        val spendRows = scoped.filter { it.direction == "OUT" && !it.isInternalTransfer }
        val spent = spendRows.sumOf { it.amountCents }
        val fees = scoped.sumOf { it.feeCents }

        val categories = spendRows
            .map { tx ->
                val parsed = TagParser.parse(tx.customTag)
                val parent = parsed?.parentName
                    ?: tx.categoryId?.let { categoryNamesById[it] }
                    ?: "Uncategorized"
                Triple(parent, parsed?.subTag, tx.amountCents)
            }
            .groupBy { it.first }
            .map { (parent, items) ->
                val subMap = items
                    .mapNotNull { (_, sub, cents) -> sub?.let { it to cents } }
                    .groupBy({ it.first }, { it.second })
                    .mapValues { (_, vals) -> vals.sum() }
                CategorySpendSummary(
                    parent = parent,
                    totalCents = items.sumOf { it.third },
                    txCount = items.size,
                    subTags = subMap
                )
            }
            .sortedByDescending { it.totalCents }

        return SpendContextSnapshot(
            periodLabel = periodLabel,
            receivedCents = received,
            spentCents = spent,
            feesCents = fees,
            categories = categories
        )
    }

    fun answerOffline(question: String, snapshot: SpendContextSnapshot): String {
        val q = question.lowercase(Locale.US)
        val matchedCategory = snapshot.categories.firstOrNull { cat ->
            q.contains(cat.parent.lowercase(Locale.US)) ||
                cat.subTags.keys.any { sub -> q.contains(sub.lowercase(Locale.US)) }
        }

        if (matchedCategory != null) {
            val subsText = if (matchedCategory.subTags.isEmpty()) {
                ""
            } else {
                " Breakdown: " + matchedCategory.subTags.entries
                    .sortedByDescending { it.value }
                    .joinToString(", ") { "${it.key} ${formatKes(it.value)}" }
            }
            return "${snapshot.periodLabel} · ${matchedCategory.parent}: ${formatKes(matchedCategory.totalCents)} across ${matchedCategory.txCount} tx.$subsText"
        }

        val top = snapshot.categories.take(3).joinToString(", ") { "${it.parent} ${formatKes(it.totalCents)}" }
        return "${snapshot.periodLabel}: In ${formatKes(snapshot.receivedCents)}, Out ${formatKes(snapshot.spentCents)}, Fees ${formatKes(snapshot.feesCents)}. Top: $top"
    }

    fun toPromptContext(snapshot: SpendContextSnapshot): String = buildString {
        appendLine("Period: ${snapshot.periodLabel}")
        appendLine("Received: ${formatKes(snapshot.receivedCents)}")
        appendLine("Spent (excl. transfers): ${formatKes(snapshot.spentCents)}")
        appendLine("Fees: ${formatKes(snapshot.feesCents)}")
        snapshot.categories.take(12).forEach { cat ->
            val subs = if (cat.subTags.isEmpty()) "" else cat.subTags.entries.joinToString(", ") { "${it.key}=${formatKes(it.value)}" }
            appendLine("- ${cat.parent}: ${formatKes(cat.totalCents)} (${cat.txCount} tx)${if (subs.isNotEmpty()) " [$subs]" else ""}")
        }
    }

    private fun previousDayKey(dayKey: String): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = nairobiZone }
        val date = sdf.parse(dayKey) ?: return dayKey
        val cal = Calendar.getInstance(nairobiZone).apply {
            time = date
            add(Calendar.DAY_OF_MONTH, -1)
        }
        return sdf.format(cal.time)
    }

    fun formatKes(cents: Long): String {
        val nf = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 0 }
        return "KES ${nf.format(cents / 100L)}"
    }
}
