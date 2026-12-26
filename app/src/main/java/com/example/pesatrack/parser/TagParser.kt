package com.example.pesatrack.parser

import java.util.Locale

data class ParsedTag(
    val parentName: String,
    val subTag: String?,
    val rawFormatted: String
)

object TagParser {
    private val bracketRegex = Regex("""^(.+?)\s*\[(.+?)]\s*$""")

    fun parse(rawInput: String?): ParsedTag? {
        val cleaned = rawInput?.trim().orEmpty()
        if (cleaned.isEmpty()) return null

        val match = bracketRegex.find(cleaned)
        return if (match != null) {
            val parent = normalizeTitle(match.groupValues[1])
            val sub = match.groupValues[2].trim().takeIf { it.isNotEmpty() }
            ParsedTag(
                parentName = parent,
                subTag = sub,
                rawFormatted = if (sub != null) "$parent [$sub]" else parent
            )
        } else {
            val parent = normalizeTitle(cleaned)
            ParsedTag(parentName = parent, subTag = null, rawFormatted = parent)
        }
    }

    private fun normalizeTitle(value: String): String =
        value.trim()
            .replace(Regex("\\s+"), " ")
            .lowercase(Locale.US)
            .replaceFirstChar { it.titlecase(Locale.US) }
}

