package com.example.pesatrack

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.pesatrack.data.AppDatabase
import com.example.pesatrack.data.CategoryEntity
import com.example.pesatrack.data.DailyBalanceEntity
import com.example.pesatrack.data.InboxBackfillImporter
import com.example.pesatrack.data.MerchantRuleEntity
import com.example.pesatrack.data.OwnLineEntity
import com.example.pesatrack.data.SmsRawExporter
import com.example.pesatrack.data.TransactionEntity
import com.example.pesatrack.parser.HybridTransactionParser
import com.example.pesatrack.parser.TagParser
import com.example.pesatrack.ui.AiScreen
import com.example.pesatrack.ui.AnalyticsScreen
import com.example.pesatrack.ui.HistoryScreen
import com.example.pesatrack.ui.LedgerScreen
import com.example.pesatrack.ui.ReviewSmsItem
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AppTab(val label: String) {
    LEDGER("Ledger"),
    HISTORY("History"),
    ANALYTICS("Analytics"),
    AI("AI")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = AppDatabase.getInstance(applicationContext)

        setContent {
            PesaTrackApp(db = db)
        }
    }
}

@Composable
private fun PesaTrackApp(db: AppDatabase) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember(db) { db.transactionDao() }

    val transactions by dao.observeAll().collectAsState(initial = emptyList())
    val categories by dao.observeCategories().collectAsState(initial = emptyList())
    val ownLines by dao.observeOwnLines().collectAsState(initial = emptyList())
    val dailyBalances by dao.observeDailyBalances().collectAsState(initial = emptyList())
    val categoryMap = remember(categories) { categories.associate { it.id to it.name } }
    val ownSuffixes = remember(ownLines) { ownLines.map { it.normalizedSuffix }.toSet() }
    val dailyBalancesByDay = remember(dailyBalances) { dailyBalances.associateBy { it.dayKey } }

    var readSmsGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var smsGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var notifGranted by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        readSmsGranted = result[Manifest.permission.READ_SMS] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
                PackageManager.PERMISSION_GRANTED
        smsGranted = result[Manifest.permission.RECEIVE_SMS] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
                PackageManager.PERMISSION_GRANTED
        notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            result[Manifest.permission.POST_NOTIFICATIONS] == true ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun requestSmsPermissions() {
        val perms = buildList {
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.RECEIVE_SMS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }

    var activeTab by remember { mutableStateOf(AppTab.LEDGER) }
    var showTester by remember { mutableStateOf(true) }
    var isImporting by remember { mutableStateOf(false) }
    var smsInput by remember { mutableStateOf("") }
    var lineInput by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val reviewQueue = remember { mutableStateListOf<ReviewSmsItem>() }

    var activeTxForTagging by remember { mutableStateOf<TransactionEntity?>(null) }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                val lines = buildExportLines(transactions, categoryMap)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        BufferedWriter(OutputStreamWriter(out)).use { writer ->
                            lines.forEach { line ->
                                writer.write(line)
                                writer.newLine()
                            }
                        }
                    } ?: error("Could not open output stream")
                }
                "Exported ${transactions.size} records to TXT"
            } catch (e: Exception) {
                "TXT export failed: ${e.message ?: "unknown error"}"
            }
        }
    }

    val exportPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                val lines = buildExportLines(transactions, categoryMap)
                withContext(Dispatchers.IO) {
                    writeTransactionsPdf(
                        outputStream = context.contentResolver.openOutputStream(uri)
                            ?: error("Could not open output stream"),
                        lines = lines
                    )
                }
                "Exported ${transactions.size} records to PDF"
            } catch (e: Exception) {
                "PDF export failed: ${e.message ?: "unknown error"}"
            }
        }
    }

    val exportRawSmsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (!readSmsGranted) {
            requestSmsPermissions()
            status = "Grant READ_SMS first to dump raw SMS history"
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            isImporting = true
            status = "Exporting raw SMS..."
            try {
                val res = SmsRawExporter.exportToTxt(
                    context = context,
                    outputUri = uri,
                    onlyFinancialSenders = false,
                    onProgress = { count -> status = "Exporting raw SMS... $count messages" }
                )
                status = "Dumped ${res.exportedCount} raw SMS (${res.skippedCount} skipped)"
            } catch (e: Exception) {
                status = "Raw SMS export failed: ${e.message ?: "unknown error"}"
            } finally {
                isImporting = false
            }
        }
    }

    LaunchedEffect(Unit) {
        listOf(
            "Savings",
            "Investments",
            "Groceries",
            "Transport",
            "Family",
            "Bills",
            "Eating out",
            "Airtime & data",
            "Fuel",
            "Miscellaneous"
        ).forEach { name ->
            dao.insertCategory(CategoryEntity(name = name))
        }

        if (!readSmsGranted || !smsGranted || !notifGranted) {
            requestSmsPermissions()
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = {},
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        when (activeTab) {
            AppTab.LEDGER -> {
                Column(modifier = Modifier.padding(innerPadding)) {
                    if (showTester) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Read: ${if (readSmsGranted) "ON" else "OFF"} · Live: ${if (smsGranted) "ON" else "OFF"} · Alerts: ${if (notifGranted) "ON" else "OFF"}",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    if (!readSmsGranted || !smsGranted || !notifGranted) {
                                        TextButton(onClick = { requestSmsPermissions() }) {
                                            Text("Grant")
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = lineInput,
                                        onValueChange = { lineInput = it },
                                        label = { Text("My Safaricom / Airtel #") },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true
                                    )
                                    Button(onClick = {
                                        val suffix = HybridTransactionParser.normalizePhoneSuffix(lineInput)
                                        if (suffix == null) {
                                            status = "Enter a valid 9+ digit phone number"
                                        } else {
                                            val provider = if (lineInput.trim().startsWith("01") || lineInput.contains("airtel", true)) "AIRTEL" else "MPESA"
                                            scope.launch {
                                                dao.upsertOwnLine(OwnLineEntity(suffix, lineInput.trim(), provider))
                                                status = "Saved own line ending $suffix"
                                                lineInput = ""
                                            }
                                        }
                                    }) {
                                        Text("Add")
                                    }
                                }

                                if (ownLines.isNotEmpty()) {
                                    Text("Own lines: ${ownLines.joinToString { it.rawPhone }}")
                                }

                                OutlinedTextField(
                                    value = smsInput,
                                    onValueChange = { smsInput = it },
                                    label = { Text("Test paste (1 SMS)") },
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 2
                                )
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(onClick = {
                                        val raw = smsInput.trim()
                                        if (raw.isEmpty()) return@Button
                                        scope.launch {
                                            val parsed = HybridTransactionParser.parse(
                                                providerHint = "MPESA",
                                                rawBody = raw,
                                                ownLineSuffixes = ownSuffixes
                                            )
                                            if (parsed == null) {
                                                reviewQueue.add(0, ReviewSmsItem(System.currentTimeMillis(), raw))
                                                status = "Sent to Needs review"
                                            } else {
                                                val ruleCatId = dao.findCategoryForMerchant(parsed.counterparty.lowercase())
                                                val toSave = if (ruleCatId != null && !parsed.isInternalTransfer) {
                                                    parsed.copy(categoryId = ruleCatId, needsTagging = false, isHistoricalImport = false)
                                                } else {
                                                    parsed.copy(isHistoricalImport = false)
                                                }
                                                val inserted = dao.insertIgnore(toSave)
                                                status = when {
                                                    inserted == -1L -> "Duplicate ${parsed.txId}"
                                                    parsed.isInternalTransfer -> "Saved SELF-TRANSFER ${parsed.txId} (excluded from Out)"
                                                    else -> "Saved ${parsed.txId}"
                                                }
                                                smsInput = ""
                                            }
                                        }
                                    }) { Text("Parse") }

                                    OutlinedButton(
                                        enabled = !isImporting,
                                        onClick = {
                                            if (!readSmsGranted) {
                                                requestSmsPermissions()
                                                status = "Grant READ_SMS first to import inbox history"
                                                return@OutlinedButton
                                            }
                                            scope.launch {
                                                isImporting = true
                                                status = "Scanning SMS inbox..."
                                                try {
                                                    val res = InboxBackfillImporter.importInbox(
                                                        context = context,
                                                        dao = dao,
                                                        ownLineSuffixes = ownSuffixes,
                                                        onProgress = { scanned, imported ->
                                                            status = "Importing... scanned $scanned, saved $imported"
                                                        }
                                                    )
                                                    status = "Imported ${res.imported} (${res.historicalCount} history, ${res.duplicatesOrSkipped} skipped)"
                                                } finally {
                                                    isImporting = false
                                                }
                                            }
                                        }
                                    ) {
                                        Text(if (isImporting) "Importing..." else "Import SMS history")
                                    }

                                    OutlinedButton(
                                        enabled = !isImporting,
                                        onClick = { exportRawSmsLauncher.launch("pesatrack_raw_sms_dump.txt") }
                                    ) {
                                        Text("Dump Raw SMS")
                                    }

                                    OutlinedButton(
                                        onClick = { exportTxtLauncher.launch("pesatrack_imported_sms.txt") }
                                    ) {
                                        Text("Export TXT")
                                    }

                                    OutlinedButton(
                                        onClick = { exportPdfLauncher.launch("pesatrack_imported_sms.pdf") }
                                    ) {
                                        Text("Export PDF")
                                    }

                                    TextButton(onClick = { showTester = false }) { Text("Hide") }
                                }
                                if (status.isNotEmpty()) Text(status)
                            }
                        }
                    }

                    LedgerScreen(
                        transactions = transactions,
                        categoryNamesById = categoryMap,
                        dailyBalancesByDay = dailyBalancesByDay,
                        reviewQueue = reviewQueue,
                        onOpenSavingsAndInvestments = { activeTab = AppTab.HISTORY },
                        onTagTransaction = { tx -> activeTxForTagging = tx },
                        onSaveOpeningBalance = { dayKey, amountCents ->
                            scope.launch {
                                dao.upsertDailyBalance(
                                    DailyBalanceEntity(
                                        dayKey = dayKey,
                                        openingBalanceCents = amountCents,
                                        isManualOverride = true
                                    )
                                )
                            }
                        },
                        onClearOpeningBalance = { dayKey ->
                            scope.launch {
                                dao.deleteDailyBalance(dayKey)
                            }
                        },
                        onMarkReviewed = { id -> reviewQueue.removeAll { it.id == id } },
                        onEnterByHand = { item ->
                            smsInput = item.preview
                            showTester = true
                            reviewQueue.removeAll { it.id == item.id }
                        }
                    )
                }
            }

            AppTab.HISTORY -> {
                HistoryScreen(
                    transactions = transactions,
                    categoryNamesById = categoryMap,
                    modifier = Modifier.padding(innerPadding)
                )
            }

            AppTab.ANALYTICS -> {
                AnalyticsScreen(
                    transactions = transactions,
                    categoryNamesById = categoryMap,
                    modifier = Modifier.padding(innerPadding)
                )
            }

            AppTab.AI -> {
                AiScreen(
                    transactions = transactions,
                    categoryNamesById = categoryMap,
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }
    }

    activeTxForTagging?.let { tx ->
        TagTransactionDialog(
            tx = tx,
            categories = categories,
            onDismiss = { activeTxForTagging = null },
            onSave = { selectedCatId, customTag, isTransfer, rememberMerchant ->
                val parsedTag = TagParser.parse(customTag)
                val matchedParentCatId = parsedTag?.let { tag ->
                    categories.firstOrNull { it.name.equals(tag.parentName, ignoreCase = true) }?.id
                }
                val finalCatId = selectedCatId ?: matchedParentCatId
                val finalCustomTag = parsedTag?.rawFormatted

                scope.launch {
                    dao.saveTag(
                        txId = tx.txId,
                        categoryId = finalCatId,
                        customTag = finalCustomTag
                    )
                    if (isTransfer != tx.isInternalTransfer) {
                        dao.setTransferState(
                            txId = tx.txId,
                            direction = if (isTransfer) "TRANSFER_OUT" else if (tx.direction == "TRANSFER_OUT") "OUT" else tx.direction,
                            isTransfer = isTransfer,
                            groupId = if (isTransfer) "SELF-${tx.txId}" else null
                        )
                    }
                    if (rememberMerchant && finalCatId != null && !isTransfer) {
                        dao.upsertMerchantRule(
                            MerchantRuleEntity(
                                matchKey = tx.counterparty.lowercase(),
                                categoryId = finalCatId
                            )
                        )
                    }
                    activeTxForTagging = null
                }
            }
        )
    }
}

private fun buildExportLines(
    transactions: List<TransactionEntity>,
    categoryMap: Map<Long, String>
): List<String> {
    val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.systemDefault())
    return buildList {
        add("PesaTrack Export (${transactions.size} records)")
        add("==========================================")
        transactions.forEach { tx ->
            val stamp = formatter.format(Instant.ofEpochMilli(tx.createdAtEpochMs))
            val cat = tx.categoryId?.let { categoryMap[it] } ?: "Untagged"
            val tagPart = tx.customTag?.let { " | tag=$it" } ?: ""
            val transferPart = if (tx.isInternalTransfer) " | SELF_TRANSFER" else ""
            val histPart = if (tx.isHistoricalImport) " | HIST" else ""
            add(
                "$stamp | ${tx.txId} | ${tx.direction} | KES ${"%.2f".format(tx.amountCents / 100.0)} | ${tx.counterparty} | cat=$cat$tagPart$transferPart$histPart"
            )
        }
    }
}

private fun writeTransactionsPdf(
    outputStream: java.io.OutputStream,
    lines: List<String>
) {
    val pdf = PdfDocument()
    val paint = Paint().apply {
        textSize = 9.5f
        isAntiAlias = true
    }
    val pageWidth = 595
    val pageHeight = 842
    val marginX = 28f
    val lineHeight = 14f
    val maxLinesPerPage = ((pageHeight - 56f) / lineHeight).toInt().coerceAtLeast(1)

    var pageNumber = 1
    var index = 0
    while (index < lines.size) {
        val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
        val page = pdf.startPage(pageInfo)
        val canvas = page.canvas
        var y = 36f
        val end = (index + maxLinesPerPage).coerceAtMost(lines.size)
        for (i in index until end) {
            canvas.drawText(lines[i].take(115), marginX, y, paint)
            y += lineHeight
        }
        pdf.finishPage(page)
        index = end
        pageNumber++
    }

    outputStream.use { out ->
        pdf.writeTo(out)
    }
    pdf.close()
}

@Composable
private fun TagTransactionDialog(
    tx: TransactionEntity,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (categoryId: Long?, customTag: String, isTransfer: Boolean, rememberMerchant: Boolean) -> Unit
) {
    var customTag by remember(tx.txId) { mutableStateOf(tx.customTag.orEmpty()) }
    var selectedCatId by remember(tx.txId) { mutableStateOf(tx.categoryId) }
    var isTransfer by remember(tx.txId) { mutableStateOf(tx.isInternalTransfer) }
    var rememberMerchant by remember(tx.txId) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tag Transaction") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${tx.counterparty} • KES ${"%.2f".format(tx.amountCents / 100.0)}")

                OutlinedTextField(
                    value = customTag,
                    onValueChange = { customTag = it },
                    label = { Text("What was this transaction?") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCatId == cat.id,
                            onClick = {
                                selectedCatId = cat.id
                                if (customTag.isBlank()) customTag = cat.name
                            },
                            label = { Text(cat.name) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Self-transfer (exclude from Out)")
                    Switch(checked = isTransfer, onCheckedChange = { isTransfer = it })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = rememberMerchant, onCheckedChange = { rememberMerchant = it })
                    Text("Remember category for this merchant")
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(selectedCatId, customTag, isTransfer, rememberMerchant) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
