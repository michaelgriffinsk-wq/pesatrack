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

    // M-Pesa Sent / Paid (with optional transaction cost)
    private val mpesaOutRegex = Regex(
        """\b([A-Z0-9]{10})\s+Confirmed\.\s*(?:Ksh|KES)\s*([\d,]+(?:\.\d{2})?)\s+(?:sent to|paid to)\s+(.+?)\s+on\s+""",
        RegexOption.IGNORE_CASE
    )

    // M-Pesa Received
    private val mpesaInRegex = Regex(
        """\b([A-Z0-9]{10})\s+Confirmed\.\s+You have received\s+(?:Ksh|KES)\s*([\d,]+(?:\.\d{2})?)\s+from\s+(.+?)\s+on\s+""",
        RegexOption.IGNORE_CASE
    )

    // Airtel Money Sent / Received
    private val airtelRegex = Regex(
        """(?:Trans(?:action)?\s*ID[:\s]*)([A-Z0-9.-]+).*?(?:KES|Ksh)\s*([\d,]+(?:\.\d{2})?)\s+(sent to|received from)\s+(.+?)(?:\.|,\s*new balance|\s+on\s+)""",
        RegexOption.IGNORE_CASE
    )

    // Balance extraction (handles "New M-PESA balance is Ksh..." or "balance is KES...")
    private val balanceRegex = Regex(
        """(?:balance\s+is|new\s+balance[:\s]*)\s*(?:Ksh|KES)\s*([\d,]+(?:\.\d{2})?)""",
        RegexOption.IGNORE_CASE
    )

    // Transaction cost / fee extraction (handles "Transaction cost, Ksh13.00" or "Fee KES 0.00")
    private val feeRegex = Regex(
        """(?:transaction\s+cost|charge|fee)[,:\s]*(?:Ksh|KES)\s*([\d,]+(?:\.\d{2})?)""",
        RegexOption.IGNORE_CASE
    )

    suspend fun parse(
        providerHint: String,
        rawBody: String,
        nowEpochMs: Long = System.currentTimeMillis(),
        aiConfig: AiFallbackConfig = AiFallbackConfig()
    ): TransactionEntity? {
        val body = rawBody.replace(Regex("\\s+"), " ").trim()
        if (body.isBlank()) return null

        val provider = detectProvider(providerHint, body)
        val feeCents = extractAmountCents(feeRegex.find(body)?.groupValues?.getOrNull(1)) ?: 0L
        val balanceCents = extractAmountCents(balanceRegex.find(body)?.groupValues?.getOrNull(1))

        parseRegex(provider, body, feeCents, balanceCents, nowEpochMs)?.let { return it }

        if (aiConfig.enabled && aiConfig.endpointUrl.isNotBlank()) {
            return parseWithAiFallback(provider, body, feeCents, balanceCents, nowEpochMs, aiConfig)
        }
        return null
    }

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
        nowEpochMs: Long
    ): TransactionEntity? {
        mpesaOutRegex.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[2]) ?: return null
            return TransactionEntity(
                txId = m.groupValues[1].uppercase(),
                provider = provider,
                direction = "OUT",
                amountCents = cents,
                feeCents = feeCents,
                counterparty = m.groupValues[3].trim(),
                balanceCents = balanceCents,
                rawBodyHash = sha256(body),
                createdAtEpochMs = nowEpochMs
            )
        }

        mpesaInRegex.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[2]) ?: return null
            return TransactionEntity(
                txId = m.groupValues[1].uppercase(),
                provider = provider,
                direction = "IN",
                amountCents = cents,
                feeCents = feeCents,
                counterparty = m.groupValues[3].trim(),
                balanceCents = balanceCents,
                rawBodyHash = sha256(body),
                createdAtEpochMs = nowEpochMs
            )
        }

        airtelRegex.find(body)?.let { m ->
            val cents = extractAmountCents(m.groupValues[2]) ?: return null
            val dir = if (m.groupValues[3].contains("received", ignoreCase = true)) "IN" else "OUT"
            return TransactionEntity(
                txId = m.groupValues[1].uppercase(),
                provider = "AIRTEL",
                direction = dir,
                amountCents = cents,
                feeCents = feeCents,
                counterparty = m.groupValues[4].trim(),
                balanceCents = balanceCents,
                rawBodyHash = sha256(body),
                createdAtEpochMs = nowEpochMs
            )
        }

        return null
    }

    private suspend fun parseWithAiFallback(
        provider: String,
        body: String,
        feeCents: Long,
        balanceCents: Long?,
        nowEpochMs: Long,
        aiConfig: AiFallbackConfig
    ): TransactionEntity? {
        // Wire HTTP POST + strict JSON schema validation here only for SMS bodies
        // that miss all deterministic regexes above.
        return null
    }

    private fun extractAmountCents(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.replace(",", "").trim()
        val bd = cleaned.toBigDecimalOrNull() ?: return null
        return bd.multiply(BigDecimal(100)).longValueExact()
    }

    private fun sha256(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
