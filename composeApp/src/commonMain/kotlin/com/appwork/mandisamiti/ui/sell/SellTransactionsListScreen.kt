package com.appwork.mandisamiti.ui.sell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.model.SellEntry
import com.appwork.mandisamiti.domain.model.slipLabel
import com.appwork.mandisamiti.domain.model.VoidReason
import com.appwork.mandisamiti.domain.search.BilingualSearchEngine
import com.appwork.mandisamiti.ui.components.VoidEntryDialog
import com.appwork.mandisamiti.ui.parchi.ParchiStatusFilter
import com.appwork.mandisamiti.ui.parchi.ParchiTimeframe
import com.appwork.mandisamiti.ui.parchi.ParchiTimeframeSelector
import com.appwork.mandisamiti.ui.parchi.ParchiTotalsAndFilterBar
import com.appwork.mandisamiti.ui.parchi.formatQtl
import com.appwork.mandisamiti.ui.theme.MandiBorder
import com.appwork.mandisamiti.ui.theme.MandiSurface
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SellTransactionsListScreen(
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onBack: () -> Unit,
    entries: List<SellEntry> = emptyList(),
    partyNamesById: Map<String, String> = emptyMap(),
    partyPhonesById: Map<String, String> = emptyMap(),
    onVoid: ((id: String, reason: VoidReason) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var voidTarget by remember { mutableStateOf<SellEntry?>(null) }
    var selectedTimeframe by remember { mutableStateOf(ParchiTimeframe.TODAY) }
    var statusFilter by remember { mutableStateOf(ParchiStatusFilter.ALL) }

    val tz = TimeZone.currentSystemDefault()
    val today = Clock.System.now().toLocalDateTime(tz).date
    val todayStartMs = remember(today, tz) { today.atStartOfDayIn(tz).toEpochMilliseconds() }
    val tomorrowStartMs = remember(today, tz) { today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(tz).toEpochMilliseconds() }
    val weekStartMs = remember(today, tz) { today.minus(6, DateTimeUnit.DAY).atStartOfDayIn(tz).toEpochMilliseconds() }

    val nonVoidEntries = remember(entries) { entries.filter { !it.isVoid } }
    val timeframeEntries = remember(nonVoidEntries, selectedTimeframe, todayStartMs, weekStartMs, tomorrowStartMs) {
        when (selectedTimeframe) {
            ParchiTimeframe.TODAY -> nonVoidEntries.filter { it.entryDate in todayStartMs until tomorrowStartMs }
            ParchiTimeframe.WEEK -> nonVoidEntries.filter { it.entryDate in weekStartMs until tomorrowStartMs }
            ParchiTimeframe.TOTAL -> nonVoidEntries
        }
    }

    val totalSellPaisa = remember(timeframeEntries) { timeframeEntries.sumOf { it.totalReceivablePaisa } }
    val totalWeightGrams = remember(timeframeEntries) { timeframeEntries.sumOf { it.totalWeightGrams } }
    val pendingEntries = remember(timeframeEntries) {
        timeframeEntries.filter { !it.isKhaate && it.balanceDuePaisa > 0L }
    }
    val paidEntries = remember(timeframeEntries) {
        timeframeEntries.filter { it.isKhaate || it.balanceDuePaisa <= 0L }
    }
    val pendingPaisa = remember(pendingEntries) {
        pendingEntries.sumOf { it.balanceDuePaisa.coerceAtLeast(0L) }
    }
    val paidPaisa = remember(paidEntries) {
        paidEntries.sumOf { it.receivedPaisa.coerceAtLeast(0L) }
    }

    val statusFilteredEntries = remember(timeframeEntries, pendingEntries, paidEntries, statusFilter) {
        when (statusFilter) {
            ParchiStatusFilter.ALL -> timeframeEntries
            ParchiStatusFilter.PENDING -> pendingEntries
            ParchiStatusFilter.PAID -> paidEntries
        }
    }

    val filteredEntries = remember(statusFilteredEntries, searchQuery, partyNamesById) {
        statusFilteredEntries
            .filter {
                if (searchQuery.isBlank()) return@filter true
                val buyer = if (it.isKhaate) "खाते" else (partyNamesById[it.buyerId] ?: it.buyerId)
                BilingualSearchEngine.matchesAny(
                    searchQuery,
                    buyer,
                    it.slipNo?.toString(),
                    it.invoiceNumber,
                )
            }
            .sortedByDescending { it.entryDate }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("बिक्री बिल") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "पीछे")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNew,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(Icons.Default.Add, contentDescription = "नई बिक्री")
            }
        }
    ) { paddingValues ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Search),
                    singleLine = true,
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("खरीदार या बिल नंबर खोजें") },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            ParchiTimeframeSelector(
                selected = selectedTimeframe,
                onSelect = { selectedTimeframe = it },
                isEnglish = false
            )

            ParchiTotalsAndFilterBar(
                totalLabel = "कुल बिक्री",
                totalPaisa = totalSellPaisa,
                countUnitText = "${timeframeEntries.size} बिल • ${formatQtl(totalWeightGrams)} Qtl",
                totalCount = timeframeEntries.size,
                pendingCount = pendingEntries.size,
                pendingPaisa = pendingPaisa,
                paidCount = paidEntries.size,
                paidPaisa = paidPaisa,
                selectedFilter = statusFilter,
                onSelectFilter = { statusFilter = it },
                isEnglish = false
            )

            if (filteredEntries.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("कोई बिक्री रिकॉर्ड नहीं मिला", style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredEntries, key = { it.id }) { entry ->
                        SellEntryCard(
                            entry = entry,
                            buyerName = partyNamesById[entry.buyerId] ?: entry.buyerId,
                            buyerPhone = partyPhonesById[entry.buyerId],
                            onClick = { onOpen(entry.id) },
                            onLongClick = { voidTarget = entry }
                        )
                    }
                }
            }
        }
    }

    voidTarget?.let { target ->
        VoidEntryDialog(
            title = "बिक्री बिल रद्द करें?",
            subtitle = "रद्द बिल सूची से हट जाएगा और खरीदार का हिसाब शून्य हो जाएगा।",
            onConfirm = { reason ->
                onVoid?.invoke(target.id, reason)
                voidTarget = null
            },
            onDismiss = { voidTarget = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SellEntryCard(
    entry: SellEntry,
    buyerName: String,
    buyerPhone: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MandiSurface),
        border = BorderStroke(1.dp, MandiBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (entry.isKhaate) "खाते" else buyerName.ifBlank { "खरीदार" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (entry.isKhaate) {
                            com.appwork.mandisamiti.ui.khaate.KhaateChip()
                        }
                    }
                    Text(
                        text = "बिल #${slipLabel(entry.slipNo, entry.id)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val phone = if (entry.isKhaate) null else buyerPhone?.takeIf { it.isNotBlank() }
                    if (phone != null) {
                        Text(
                            text = phone,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!entry.isKhaate) {
                    if (entry.billMode == com.appwork.mandisamiti.domain.model.BillMode.BILL_OF_SUPPLY) {
                        SuggestionChip(
                            onClick = {},
                            label = { Text("सप्लाई बिल") },
                            colors = androidx.compose.material3.SuggestionChipDefaults.suggestionChipColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer
                            )
                        )
                    } else {
                        SuggestionChip(
                            onClick = {},
                            label = { Text(if (entry.partyKind == com.appwork.mandisamiti.domain.model.SellPartyKind.MERCHANT) "व्यापारी" else "ग्राहक") },
                            colors = androidx.compose.material3.SuggestionChipDefaults.suggestionChipColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${entry.bagsCount} बोरी • ${formatQuintals2(entry.totalWeightGrams)} क्विंटल",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = if (entry.isKhaate) "असल: ₹${MandiMathEngine.paisaToRupeesString(entry.grossPaisa)}" else "देय: ₹${MandiMathEngine.paisaToRupeesString(entry.totalReceivablePaisa)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
