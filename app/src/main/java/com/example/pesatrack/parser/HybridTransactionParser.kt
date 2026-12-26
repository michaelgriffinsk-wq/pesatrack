package com.example.pesatrack.parser

import com.example.pesatrack.data.TransactionEntity
import java.math.BigDecimal
import java.security.MessageDigest

object HybridTransactionParser {

    data class AiFallbackConfig(
        val endpointUrl: String = "",
        val apiKey: String = "",
        val enabled: Boolean = false
    )

    private val amountPattern = """([\d,]+(?:\.\d{1,2})?)"""

    // 1. Classic M-Pesa: ULQ1M72X2L Confirmed. Ksh250.00 sent to ...
    private val mpesaConfirmedOut = Regex(
        """\b([A-Z0-9]{8,12})\s+Confirmed\.\s*(?:Ksh|KES)\s*$amountPattern\s+(?:sent to|paid to)\s+(.+?)\s+on\s+""",
        RegexOption.IGNORE_CASE
    )

    // 2. Classic M-Pesa In: ... Confirmed. You have received Ksh... from ...
    private val mpesaConfirmedIn = Regex(
        """\b([A-Z0-9]{8,12})\s+Confirmed\.\s+You have received\s+(?:Ksh|KES)\s*$amountPattern\s+from\s+(.+?)\s+on\s+""",
        RegexOption.IGNORE_CASE
    )

    // 3. Interop / Airtel-style Out: Ksh 5 sent to ... MPESA ID: ULQ1M73...
    private val interopOut = Regex(
        """(?:Ksh|KES)\s*$amountPattern\s+(?:sent to|paid to)\s+(.+?)\s+on\s+\d{1,2}/\d{1,2}/\d{2,4}""",
        RegexOption.IGNORE_CASE
    )

    // 4. Bundle purchase: Bundle purchase successful of Ksh 20 via Airtel ...
    private val bundleOut = Regex(
        """Bundle purchase successful of\s+(?:Ksh|KES)\s*$amountPattern\s+via\s+(.+?)\s+on\s+\d{1,2}/\d{1,2}/\d{2,4}""",
        RegexOption.IGNORE_CASE
    )

    // 5. Received variants: Received Ksh 500 from ... / You have received Ksh 100 from ...
    private val receivedIn = Regex(
        """(?:You have\s+)?received\s+(?:Ksh|KES)\s*$amountPattern\s+from\s+(.+?)\s+on\s+\d{1,2}/\d{1,2}/\d{2,4}""",
        RegexOption.IGNORE_CASE
    )

    // 6. Legacy Airtel Trans ID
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

    suspend fun parse(
        providerHint: String,
        rawBody: String,
        nowEpochMs: Long = System.currentTimeMillis(),
        aiConfig: AiFallbackConfig = AiFallbackConfig()
    ): TransactionEntity? {
        val body = normalizeBody(rawBody)
        if (body.isBlank()) return null

        val provider = detectProvider(providerHint, body)
        val feeCents = extractAmountCents(feeRegex.find(body)?.groupValues?.getOrNull(1)) ?: 0L
        val balanceCents = extractAmountCents(balanceRegex.find(body)?.groupValues?.getOrNull(1))
        val tailTxId = txIdTailRegex.find(body)?.groupValues?.getOrNull(1)?.uppercase()

        parseRegex(provider, body, feeCents, balanceCents, tailTxId, nowEpochMs)?.let { return it }

        if (aiConfig.enabled && aiConfig.endpointUrl.isNotBlank()) {
            return parseWithAiFallback(provider, body, feeCents, balanceCents, nowEpochMs, aiConfig)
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
        nowEpochMs: Long
    ): TransactionEntity? {
        mpesaConfirmedOut.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[2]) ?: return null
            return entity(m.groupValues[1].uppercase(), provider, "OUT", cents, feeCents, m.groupValues[3], balanceCents, body, nowEpochMs)
        }

        mpesaConfirmedIn.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[2]) ?: return null
            return entity(m.groupValues[1].uppercase(), provider, "IN", cents, feeCents, m.groupValues[3], balanceCents, body, nowEpochMs)
        }

        airtelTransId.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[2]) ?: return null
            val dir = if (m.groupValues[3].contains("received", ignoreCase = true)) "IN" else "OUT"
            return entity(m.groupValues[1].uppercase(), "AIRTEL", dir, cents, feeCents, m.groupValues[4], balanceCents, body, nowEpochMs)
        }

        bundleOut.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[1]) ?: return null
            val id = tailTxId ?: "BNDL-${sha256(body).take(10).uppercase()}"
            return entity(id, provider, "OUT", cents, feeCents, "Bundle: ${m.groupValues[2]}", balanceCents, body, nowEpochMs)
        }

        interopOut.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[1]) ?: return null
            val id = tailTxId ?: "TX-${sha256(body).take(10).uppercase()}"
            return entity(id, provider, "OUT", cents, feeCents, m.groupValues[2], balanceCents, body, nowEpochMs)
        }

        receivedIn.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[1]) ?: return null
            val id = tailTxId ?: "IN-${sha256(body).take(10).uppercase()}"
            return entity(id, provider, "IN", cents, feeCents, m.groupValues[2], balanceCents, body, nowEpochMs)
        }

        return null
    }

    private fun entity(
        txId: String,
        provider: String,
        direction: String,
        amountCents: Long,
        feeCents: Long,
        counterparty: String,
        balanceCents: Long?,
        body: String,
        nowEpochMs: Long
    ) = TransactionEntity(
        txId = txId,
        provider = provider,
        direction = direction,
        amountCents = amountCents,
        feeCents = feeCents,
        counterparty = counterparty.replace(Regex("\\s+"), " ").trim(),
        balanceCents = balanceCents,
        rawBodyHash = sha256(body),
        createdAtEpochMs = nowEpochMs
    )

    private suspend fun parseWithAiFallback(
        provider: String,
        body: String,
        feeCents: Long,
        balanceCents: Long?,
        nowEpochMs: Long,
        aiConfig: AiFallbackConfig
    ): TransactionEntity? = null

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
