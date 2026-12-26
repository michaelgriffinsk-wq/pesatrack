package com.example.pesatrack

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.pesatrack.data.AppDatabase

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = AppDatabase.getInstance(applicationContext)

        setContent {
            PesaTrackPhase1Screen(db = db)
        }
    }
}

@Composable
private fun PesaTrackPhase1Screen(db: AppDatabase) {
    val txCount by remember(db) { db.transactionDao().observeAll() }
        .collectAsState(initial = emptyList())
    val feesCents by remember(db) { db.transactionDao().observeTotalFeesSince(0L) }
        .collectAsState(initial = 0L)

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("PesaTrack — Phase 1", style = MaterialTheme.typography.headlineMedium)
            Text("Room DB initialized. Stored transactions: ${txCount.size}")
            Text("Total fees tracked: KES ${"%.2f".format(feesCents / 100.0)}")
        }
    }
}
