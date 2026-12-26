package com.example.pesatrack.query

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object GeminiSpendClient {

    suspend fun ask(
        question: String,
        snapshot: SpendContextSnapshot,
        apiKey: String
    ): String = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext SpendQueryEngine.answerOffline(question, snapshot)
        }

        val prompt = buildString {
            appendLine("You are a concise personal finance assistant for a user in Kenya (currency: KES).")
            appendLine("Answer the user's question strictly using the pre-aggregated summary below. Do not invent numbers.")
            appendLine()
            appendLine("SUMMARY:")
            appendLine(SpendQueryEngine.toPromptContext(snapshot))
            appendLine()
            appendLine("QUESTION: $question")
        }

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$trimmedKey")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }

        try {
            val payload = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", prompt))
                        )
                    )
                )
            }

            connection.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()

            if (code !in 200..299) {
                return@withContext "${SpendQueryEngine.answerOffline(question, snapshot)} (Offline fallback: HTTP $code)"
            }

            val root = JSONObject(responseText)
            val text = root
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.trim()

            if (!text.isNullOrEmpty()) text else SpendQueryEngine.answerOffline(question, snapshot)
        } catch (_: Exception) {
            "${SpendQueryEngine.answerOffline(question, snapshot)} (Offline fallback)"
        } finally {
            connection.disconnect()
        }
    }
}
