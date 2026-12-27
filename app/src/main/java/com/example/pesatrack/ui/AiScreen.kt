package com.example.pesatrack.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.pesatrack.ai.GeminiSpendClient
import com.example.pesatrack.ai.SpendQueryEngine
import com.example.pesatrack.data.TransactionEntity
import kotlinx.coroutines.launch

@Composable
fun AiScreen(
    transactions: List<TransactionEntity>,
    categoryNamesById: Map<Long, String>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) {
        context.getSharedPreferences("pesatrack_prefs", Context.MODE_PRIVATE)
    }

    var apiKey by remember { mutableStateOf(prefs.getString("gemini_api_key", "").orEmpty()) }
    var showKeyField by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "AI Spend Q&A",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            TextButton(onClick = { showKeyField = !showKeyField }) {
                Text(if (showKeyField) "Hide key" else "API key")
            }
        }

        if (showKeyField) {
            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = it
                    prefs.edit().putString("gemini_api_key", it.trim()).apply()
                },
                label = { Text("Gemini API key (optional, saved locally)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
        }

        OutlinedTextField(
            value = question,
            onValueChange = { question = it },
            label = { Text("Ask about your spend (e.g. How much did I spend on eating out this month?)") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2
        )

        Button(
            enabled = !isLoading && question.isNotBlank(),
            onClick = {
                val q = question.trim()
                scope.launch {
                    isLoading = true
                    try {
                        val localSummary = SpendQueryEngine.answer(
                            question = q,
                            transactions = transactions,
                            categoryNamesById = categoryNamesById
                        )
                        answer = if (apiKey.isBlank()) {
                            localSummary
                        } else {
                            GeminiSpendClient.ask(
                                apiKey = apiKey.trim(),
                                question = q,
                                groundedContext = localSummary
                            )
                        }
                    } finally {
                        isLoading = false
                    }
                }
            }
        ) {
            Text(if (isLoading) "Thinking..." else "Ask")
        }

        if (answer.isNotBlank()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = answer,
                    modifier = Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}
