package com.example.pesatrack.parser

import com.example.pesatrack.data.TransactionEntity
import java.math.BigDecimal
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

object HybridTransactionParser {

    private val amountPattern = """([\d,]+(?:\.\d{1,2})?)"""

    private val mpesaConfirmedOut = Regex(
        """\b([A-Z0-9]{8,12})\s+Confirmed\.\s*(?:Ksh|KES)\s*$amountPattern\s+(?:sent to|paid to)\s+(.+?)\s+on\s+""",
        RegexOption.IGNORE_CASE
    )
    private val mpesaConfirmedIn = Regex(
        """\b([A-Z0-9]{8,12})\s+Confirmed\.\s+You have received\s+(?:Ksh|KES)\s*$amountPattern\s+from\s+(.+?)\s+on\s+""",
        RegexOption.IGNORE_CASE
    )
    private val airtimeOut = Regex(
        """\b([A-Z0-9]{8,12})\s+confirmed\.\s*You bought\s+(?:Ksh|KES)\s*$amountPattern\s+of\s+airtime\s+on\s+\d{1,2}/\d{1,2}/\d{2,4}""",
        RegexOption.IGNORE_CASE
    )
    private val interopOut = Regex(
        """(?:Ksh|KES)\s*$amountPattern\s+(?:sent to|paid to)\s+(.+?)\s+on\s+\d{1,2}/\d{1,2}/\d{2,4}""",
        RegexOption.IGNORE_CASE
    )
    private val bundleOut = Regex(
        """Bundle purchase successful of\s+(?:Ksh|KES)\s*$amountPattern\s+via\s+(.+?)\s+on\s+\d{1,2}/\d{1,2}/\d{2,4}""",
        RegexOption.IGNORE_CASE
    )
    private val receivedIn = Regex(
        """(?:You have\s+)?received\s+(?:Ksh|KES)\s*$amountPattern\s+from\s+(.+?)\s+on\s+\d{1,2}/\d{1,2}/\d{2,4}""",
        RegexOption.IGNORE_CASE
    )
    private val airtelTransId = Regex(
        """Trans(?:action)?\s*ID[:\s]*([A-Z0-9.-]+).*?(?:KES|Ksh)\s*$amountPattern\s+(sent to|received from)\s+(.+?)(?:\.|,\s*new balance|\s+on\s+)""",
        RegexOption.IGNORE_CASE
    )
    private val txIdTailRegex = Regex(
        """(?:MPESA\s*ID|Sender\s*TID|Trans(?:action)?\s*ID)\s*[:.]?\s*([A-Z0-9]{6,24})""",
        RegexOption.IGNORE_CASE
    )
    private val feeRegex = Regex(
        """(?:transaction\s+cost|charge|fee)\s*[:,]?\s*(?:Ksh|KES)\s*$amountPattern""",
        RegexOption.IGNORE_CASE
    )
    private val balanceRegex = Regex(
        """(?:new\s+m-?pesa\s+balance\s+is|balance\s+is|new\s+balance|bal)\s*[:.]?\s*(?:Ksh|KES)\s*$amountPattern""",
        RegexOption.IGNORE_CASE
    )
    private val dateTimeRegex = Regex(
        """\bon\s+(\d{1,2}/\d{1,2}/\d{2,4})(?:\s+at)?\s+(\d{1,2}:\d{2}(?:\s*[AP]M)?)""",
        RegexOption.IGNORE_CASE
    )
    private val forAccountRegex = Regex(
        """^(.+?)\s+for\s+account\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )

    fun normalizePhoneSuffix(raw: String): String? {
        val digits = raw.filter { it.isDigit() }
        if (digits.length < 9) return null
        return digits.takeLast(9)
    }

    fun isSelfTransfer(
        direction: String,
        counterparty: String,
        rawBody: String,
        ownLineSuffixes: Set<String>
    ): Boolean {
        if (direction != "OUT" || ownLineSuffixes.isEmpty()) return false
        val phoneMatches = Regex("""(?:254|0)?[17]\d{8}""").findAll("$counterparty $rawBody")
        return phoneMatches.any { match ->
            val suffix = normalizePhoneSuffix(match.value)
            suffix != null && suffix in ownLineSuffixes
        }
    }

    fun parse(
        providerHint: String,
        rawBody: String,
        ownLineSuffixes: Set<String> = emptySet(),
        fallbackEpochMs: Long = System.currentTimeMillis()
    ): TransactionEntity? {
        val body = normalizeBody(rawBody)
        if (body.isBlank()) return null

        val provider = detectProvider(providerHint, body)
        val feeCents = extractAmountCents(feeRegex.find(body)?.groupValues?.getOrNull(1)) ?: 0L
        val balanceCents = extractAmountCents(balanceRegex.find(body)?.groupValues?.getOrNull(1))
        val tailTxId = txIdTailRegex.find(body)?.groupValues?.getOrNull(1)?.uppercase()
        val parsedEpochMs = parseSmsEpochMs(body) ?: fallbackEpochMs

        val draft = parseRegex(provider, body, feeCents, balanceCents, tailTxId, parsedEpochMs) ?: return null
        val selfTransfer = isSelfTransfer(draft.direction, draft.counterparty, body, ownLineSuffixes)

        return if (selfTransfer) {
            draft.copy(
                direction = "TRANSFER_OUT",
                isInternalTransfer = true,
                transferGroupId = "SELF-${draft.txId}",
                needsTagging = false,
                customTag = draft.customTag ?: "Self transfer"
            )
        } else {
            draft
        }
    }

    private fun parseSmsEpochMs(body: String): Long? {
        val match = dateTimeRegex.find(body) ?: return null
        val datePart = match.groupValues[1]
        val timePart = match.groupValues[2].uppercase(Locale.US).replace(Regex("\\s+"), " ").trim()
        val yearPattern = if (datePart.substringAfterLast('/').length == 4) "yyyy" else "yy"

        val candidates = listOf(
            "dd/MM/$yearPattern h:mm a" to "$datePart $timePart",
            "dd/MM/$yearPattern HH:mm" to "$datePart $timePart"
        )
        for ((pattern, value) in candidates) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("Africa/Nairobi")
                    isLenient = false
                }
                val parsed = sdf.parse(value)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
                // Try next format
            }
        }
        return null
    }

    private fun normalizeBody(raw: String): String = raw
        .replace(Regex(":(?=[A-Za-z])"), ": ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun detectProvider(hint: String, body: String): String {
        val h = hint.uppercase()
        return when {
            h.contains("AIRTEL") || body.contains("Airtel", ignoreCase = true) -> "AIRTEL"
            else -> "MPESA"
        }
    }

    private fun parseRegex(
        provider: String,
        body: String,
        feeCents: Long,
        balanceCents: Long?,
        tailTxId: String?,
        epochMs: Long
    ): TransactionEntity? {
        airtimeOut.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[2]) ?: return null
            return entity(
                txId = m.groupValues[1].uppercase(),
                provider = provider,
                direction = "OUT",
                channel = "AIRTIME",
                amountCents = cents,
                feeCents = feeCents,
                counterparty = "Airtime purchase",
                balanceCents = balanceCents,
                body = body,
                epochMs = epochMs
            )
        }
        mpesaConfirmedOut.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[2]) ?: return null
            val (cp, ch) = cleanCounterpartyAndChannel(m.groupValues[3].trim(), "OUT")
            return entity(m.groupValues[1].uppercase(), provider, "OUT", ch, cents, feeCents, cp, balanceCents, body, epochMs)
        }
        mpesaConfirmedIn.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[2]) ?: return null
            val cp = m.groupValues[3].trim()
            return entity(m.groupValues[1].uppercase(), provider, "IN", detectChannel(cp, "IN"), cents, feeCents, cp, balanceCents, body, epochMs)
        }
        airtelTransId.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[2]) ?: return null
            val dir = if (m.groupValues[3].contains("received", ignoreCase = true)) "IN" else "OUT"
            val (cp, ch) = cleanCounterpartyAndChannel(m.groupValues[4].trim(), dir)
            return entity(m.groupValues[1].uppercase(), "AIRTEL", dir, ch, cents, feeCents, cp, balanceCents, body, epochMs)
        }
        bundleOut.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[1]) ?: return null
            val id = tailTxId ?: "BNDL-${sha256(body).take(10).uppercase()}"
            return entity(id, provider, "OUT", "BUNDLE", cents, feeCents, "Bundle: ${m.groupValues[2]}", balanceCents, body, epochMs)
        }
        interopOut.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[1]) ?: return null
            val id = tailTxId ?: "TX-${sha256(body).take(10).uppercase()}"
            val (cp, ch) = cleanCounterpartyAndChannel(m.groupValues[2].trim(), "OUT")
            return entity(id, provider, "OUT", ch, cents, feeCents, cp, balanceCents, body, epochMs)
        }
        receivedIn.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[1]) ?: return null
            val id = tailTxId ?: "IN-${sha256(body).take(10).uppercase()}"
            val cp = m.groupValues[2].trim()
            return entity(id, provider, "IN", detectChannel(cp, "IN"), cents, feeCents, cp, balanceCents, body, epochMs)
        }
        return null
    }

    private fun cleanCounterpartyAndChannel(rawCounterparty: String, direction: String): Pair<String, String> {
        val match = forAccountRegex.find(rawCounterparty)
        if (match != null) {
            val merchant = match.groupValues[1].replace(Regex("\\s+"), " ").trim()
            val account = match.groupValues[2].replace(Regex("\\s+"), " ").trim()
            val isBundle = "$merchant $account".contains("BUNDLE", ignoreCase = true) ||
                "$merchant $account".contains("DATA", ignoreCase = true)
            val label = if (merchant.equals(account, ignoreCase = true)) {
                merchant
            } else {
                "$merchant ($account)"
            }
            return label to if (isBundle) "BUNDLE" else "PAYBILL"
        }
        return rawCounterparty to detectChannel(rawCounterparty, direction)
    }

    private fun detectChannel(counterparty: String, direction: String): String = when {
        counterparty.contains("bundle", ignoreCase = true) || counterparty.contains("data", ignoreCase = true) -> "BUNDLE"
        counterparty.contains("account", ignoreCase = true) -> "PAYBILL"
        counterparty.contains("bank", ignoreCase = true) -> "BANK"
        direction == "IN" -> "RECEIVED"
        else -> "SEND"
    }

    private fun entity(
        txId: String,
        provider: String,
        direction: String,
        channel: String,
        amountCents: Long,
        feeCents: Long,
        counterparty: String,
        balanceCents: Long?,
        body: String,
        epochMs: Long
    ) = TransactionEntity(
        txId = txId,
        provider = provider,
        direction = direction,
        channel = channel,
        amountCents = amountCents,
        feeCents = feeCents,
        counterparty = counterparty.replace(Regex("\\s+"), " ").trim(),
        balanceCents = balanceCents,
        rawBodyHash = sha256(body),
        createdAtEpochMs = epochMs
    )

    private fun extractAmountCents(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val bd = raw.replace(",", "").trim().toBigDecimalOrNull() ?: return null
        return bd.multiply(BigDecimal(100)).longValueExact()
    }

    private fun sha256(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
