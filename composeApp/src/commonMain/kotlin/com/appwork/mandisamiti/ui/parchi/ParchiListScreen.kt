package com.appwork.mandisamiti.ui.parchi

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Agriculture
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.input.ImeAction
import com.appwork.mandisamiti.domain.model.Party
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appwork.mandisamiti.domain.math.MandiCurrencyFormatter
import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.math.sellSlipAmounts
import com.appwork.mandisamiti.domain.model.BillMode
import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.SellEntry
import com.appwork.mandisamiti.domain.model.SellPartyKind
import com.appwork.mandisamiti.domain.model.slipLabel
import com.appwork.mandisamiti.ui.components.DeleteConfirmDialog
import com.appwork.mandisamiti.ui.theme.MandiAmberBorder
import com.appwork.mandisamiti.ui.theme.MandiAmberDark
import com.appwork.mandisamiti.ui.theme.MandiAmberLight
import com.appwork.mandisamiti.ui.theme.MandiBackground
import com.appwork.mandisamiti.ui.theme.MandiBlueSell
import com.appwork.mandisamiti.ui.theme.MandiBorder
import com.appwork.mandisamiti.ui.theme.MandiGreenBorder
import com.appwork.mandisamiti.ui.theme.MandiGreenLight
import com.appwork.mandisamiti.ui.theme.MandiGreenText
import com.appwork.mandisamiti.ui.theme.MandiPrimaryAction
import com.appwork.mandisamiti.ui.theme.MandiPrimaryActionText
import com.appwork.mandisamiti.ui.theme.MandiRedBorder
import com.appwork.mandisamiti.ui.theme.MandiRedLight
import com.appwork.mandisamiti.ui.theme.MandiRedText
import com.appwork.mandisamiti.ui.theme.MandiSurface
import com.appwork.mandisamiti.ui.theme.MandiSurfaceElevated
import com.appwork.mandisamiti.ui.theme.MandiTextMuted
import com.appwork.mandisamiti.ui.theme.MandiTextPrimary
import com.appwork.mandisamiti.ui.theme.MandiTextSecondary
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

enum class ParchiTab(
    val titleHi: String,
    val titleEn: String,
    val icon: ImageVector
) {
    KISAAN(
        titleHi = "किसान पर्ची",
        titleEn = "Farmer Slips",
        icon = Icons.Default.Agriculture
    ),
    VYAPARI(
        titleHi = "व्यापारी पर्ची",
        titleEn = "Buyer Slips",
        icon = Icons.Default.Store
    );

    fun getTitle(isEnglish: Boolean): String = if (isEnglish) titleEn else titleHi
}

enum class ParchiTimeframe(
    val labelHi: String,
    val labelEn: String
) {
    TODAY("आज", "Today"),
    WEEK("हफ्ता", "Week"),
    TOTAL("कुल", "Total");

    fun label(isEnglish: Boolean): String = if (isEnglish) labelEn else labelHi
}

enum class ParchiStatusFilter {
    ALL,
    PENDING,
    PAID
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ParchiListScreen(
    buys: List<BuyEntry>,
    sells: List<SellEntry>,
    partyNamesById: Map<String, String>,
    parties: List<Party> = emptyList(),
    gallaCashPaisa: Long = 0L,
    onOpenBuyReceipt: (String) -> Unit,
    onOpenSellReceipt: (String) -> Unit,
    onNavigateToNewBuy: () -> Unit,
    onNavigateToNewSell: () -> Unit,
    onSettleBuySlipCash: ((buyId: String, amountPaisa: Long) -> Unit)? = null,
    onSettleSellSlipCash: ((sellId: String, amountPaisa: Long) -> Unit)? = null,
    onDeleteBuy: ((String) -> Unit)? = null,
    onDeleteSell: ((String) -> Unit)? = null,
    onOpenPartyKhata: ((Party) -> Unit)? = null,
    isEnglish: Boolean = false,
    initialPage: Int = 0,
    initialTimeframe: ParchiTimeframe = ParchiTimeframe.TODAY,
    initialStatusFilter: ParchiStatusFilter = ParchiStatusFilter.ALL,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = initialPage.coerceIn(0, 1), pageCount = { 2 })
    var query by rememberSaveable { mutableStateOf("") }
    var timeframe by rememberSaveable(initialTimeframe) { mutableStateOf(initialTimeframe) }
    var lastPartyClickMs by remember { mutableStateOf(0L) }
    val debouncedOpenPartyKhata: ((Party) -> Unit)? = if (onOpenPartyKhata != null) {
        { party ->
            val now = Clock.System.now().toEpochMilliseconds()
            if (now - lastPartyClickMs > 800L) {
                lastPartyClickMs = now
                onOpenPartyKhata(party)
            }
        }
    } else null

    val tz = TimeZone.currentSystemDefault()
    val today = Clock.System.now().toLocalDateTime(tz).date
    val todayStartMs = remember(today, tz) { today.atStartOfDayIn(tz).toEpochMilliseconds() }
    val tomorrowStartMs = remember(today, tz) { today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(tz).toEpochMilliseconds() }
    val weekStartMs = remember(today, tz) { today.minus(6, DateTimeUnit.DAY).atStartOfDayIn(tz).toEpochMilliseconds() }

    Scaffold(
        topBar = {
            if (onBack != null) {
                TopAppBar(
                    title = {
                        Text(
                            if (pagerState.currentPage == 0) {
                                if (isEnglish) "Buy Slips" else "खरीद सौदे"
                            } else {
                                if (isEnglish) "Sell Bills" else "बिक्री बिल"
                            }
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = if (isEnglish) "Back" else "पीछे"
                            )
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (pagerState.currentPage == 0) onNavigateToNewBuy() else onNavigateToNewSell()
                },
                containerColor = MandiPrimaryAction,
                contentColor = MandiPrimaryActionText,
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = if (pagerState.currentPage == 0) {
                        if (isEnglish) "New Buy Slip" else "नई किसान पर्ची"
                    } else {
                        if (isEnglish) "New Buyer Slip" else "नई व्यापारी पर्ची"
                    }
                )
            }
        },
        containerColor = MandiBackground,
        modifier = modifier.fillMaxSize()
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // ViewPager Tab Row (Pinned Party Switcher)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                TabRow(
                    selectedTabIndex = pagerState.currentPage,
                    containerColor = MandiSurface,
                    contentColor = MandiPrimaryAction,
                    indicator = { tabPositions ->
                        if (pagerState.currentPage < tabPositions.size) {
                            TabRowDefaults.SecondaryIndicator(
                                Modifier.tabIndicatorOffset(tabPositions[pagerState.currentPage]),
                                color = MandiPrimaryAction
                            )
                        }
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, MandiBorder, RoundedCornerShape(12.dp))
                ) {
                    ParchiTab.entries.forEachIndexed { index, tab ->
                        val isSelected = pagerState.currentPage == index
                        Tab(
                            selected = isSelected,
                            onClick = {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(index)
                                }
                            },
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = if (isSelected) MandiPrimaryAction else MandiTextMuted
                                    )
                                    Text(
                                        text = tab.getTitle(isEnglish),
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 14.sp,
                                        color = if (isSelected) MandiTextPrimary else MandiTextMuted
                                    )
                                }
                            }
                        )
                    }
                }
            }

            ParchiSearchBox(query = query, onQueryChange = { query = it }, isEnglish = isEnglish)

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) { page ->
                when (page) {
                    0 -> KisaanParchiView(
                        buys = buys,
                        query = query,
                        timeframe = timeframe,
                        onSelectTimeframe = { timeframe = it },
                        todayStartMs = todayStartMs,
                        weekStartMs = weekStartMs,
                        tomorrowStartMs = tomorrowStartMs,
                        parties = parties,
                        partyNamesById = partyNamesById,
                        gallaCashPaisa = gallaCashPaisa,
                        onOpenReceipt = onOpenBuyReceipt,
                        onSettleBuySlipCash = onSettleBuySlipCash,
                        onDeleteBuy = onDeleteBuy,
                        onOpenPartyKhata = debouncedOpenPartyKhata,
                        initialStatusFilter = if (initialPage == 0) initialStatusFilter else ParchiStatusFilter.ALL,
                        isEnglish = isEnglish
                    )
                    1 -> VyapariParchiView(
                        sells = sells,
                        query = query,
                        timeframe = timeframe,
                        onSelectTimeframe = { timeframe = it },
                        todayStartMs = todayStartMs,
                        weekStartMs = weekStartMs,
                        tomorrowStartMs = tomorrowStartMs,
                        parties = parties,
                        partyNamesById = partyNamesById,
                        gallaCashPaisa = gallaCashPaisa,
                        onOpenReceipt = onOpenSellReceipt,
                        onSettleSellSlipCash = onSettleSellSlipCash,
                        onDeleteSell = onDeleteSell,
                        onOpenPartyKhata = debouncedOpenPartyKhata,
                        initialStatusFilter = if (initialPage == 1) initialStatusFilter else ParchiStatusFilter.ALL,
                        isEnglish = isEnglish
                    )
                }
            }
        }
    }
}

@Composable
private fun KisaanParchiView(
    buys: List<BuyEntry>,
    query: String,
    timeframe: ParchiTimeframe,
    onSelectTimeframe: (ParchiTimeframe) -> Unit,
    todayStartMs: Long,
    weekStartMs: Long,
    tomorrowStartMs: Long,
    parties: List<Party>,
    partyNamesById: Map<String, String>,
    gallaCashPaisa: Long,
    onOpenReceipt: (String) -> Unit,
    onSettleBuySlipCash: ((buyId: String, amountPaisa: Long) -> Unit)? = null,
    onDeleteBuy: ((String) -> Unit)? = null,
    onOpenPartyKhata: ((Party) -> Unit)? = null,
    initialStatusFilter: ParchiStatusFilter = ParchiStatusFilter.ALL,
    isEnglish: Boolean
) {
    val nonVoidBuys = remember(buys) { buys.filter { !it.isVoid } }
    val timeframeBuys = remember(nonVoidBuys, timeframe, todayStartMs, weekStartMs, tomorrowStartMs) {
        nonVoidBuys.filterByTimeframe(timeframe, todayStartMs, weekStartMs, tomorrowStartMs) { it.entryDate }
    }

    var statusFilter by rememberSaveable(initialStatusFilter) { mutableStateOf(initialStatusFilter) }

    val totalBuyPaisa = remember(timeframeBuys) {
        timeframeBuys.sumOf { (it.grossPaisa - it.commissionPaisa - it.labourPaisa).coerceAtLeast(0L) }
    }
    val totalWeightGrams = remember(timeframeBuys) { timeframeBuys.sumOf { it.totalWeightGrams } }
    val pendingBuys = remember(timeframeBuys) { timeframeBuys.filter { buyDuePaisa(it) > 0L } }
    val paidBuys = remember(timeframeBuys) { timeframeBuys.filter { buyDuePaisa(it) <= 0L } }
    val pendingPaisa = remember(pendingBuys) { pendingBuys.sumOf { buyDuePaisa(it) } }
    val paidPaisa = remember(paidBuys) { paidBuys.sumOf { it.paidPaisa.coerceAtLeast(0L) } }

    val filteredBuys = remember(timeframeBuys, pendingBuys, paidBuys, statusFilter) {
        when (statusFilter) {
            ParchiStatusFilter.ALL -> timeframeBuys
            ParchiStatusFilter.PENDING -> pendingBuys
            ParchiStatusFilter.PAID -> paidBuys
        }
    }

    var settlingBuy by remember { mutableStateOf<BuyEntry?>(null) }
    var pendingDeleteBuy by remember { mutableStateOf<BuyEntry?>(null) }

    val dateGroupedEntries = remember(filteredBuys) {
        filteredBuys
            .sortedByDescending { it.entryDate }
            .groupBy { epochToLocalDate(it.entryDate) }
    }
    val searchGroups = remember(query, filteredBuys, parties) {
        filterSlipsByParty(query, filteredBuys, parties, { it.farmerId }, ::buyDuePaisa, { it.entryDate })
    }
    val expandedPaid = remember(query) { mutableStateMapOf<String, Boolean>() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "kisaan_dates_totals_card") {
            ParchiDatesTotalsCard(
                selectedTimeframe = timeframe,
                onSelectTimeframe = onSelectTimeframe,
                totalLabel = if (isEnglish) "Total Buy" else "कुल खरीद",
                totalPaisa = totalBuyPaisa,
                countUnitText = if (isEnglish) {
                    "${timeframeBuys.size} deals • ${formatQtl(totalWeightGrams)} Qtl"
                } else {
                    "${timeframeBuys.size} सौदे • ${formatQtl(totalWeightGrams)} Qtl"
                },
                isEnglish = isEnglish
            )
        }
        item(key = "kisaan_status_filters") {
            ParchiStatusFilterRow(
                totalCount = timeframeBuys.size,
                pendingCount = pendingBuys.size,
                pendingPaisa = pendingPaisa,
                paidCount = paidBuys.size,
                paidPaisa = paidPaisa,
                selectedFilter = statusFilter,
                onSelectFilter = { statusFilter = it },
                isEnglish = isEnglish
            )
        }
        if (query.isNotBlank()) {
                if (searchGroups.isEmpty()) {
                    item(key = "kisaan_search_empty") { SearchEmptyState(isEnglish) }
                } else {
                    searchGroups.forEach { g ->
                        item(key = "ks_sum_${g.party.id}") {
                            PartySearchSummary(
                                name = g.party.name,
                                village = g.party.village,
                                phone = g.party.phone,
                                unpaidCount = g.unpaid.size,
                                totalDuePaisa = g.totalDuePaisa,
                                isReceivable = false,
                                isEnglish = isEnglish
                            )
                        }
                        items(g.unpaid, key = { "ks_u_${it.id}" }) { buy ->
                            KisaanSlipCard(
                                buy = buy,
                                farmerName = g.party.name,
                                onOpenReceipt = { onOpenReceipt(buy.id) },
                                onSettleCash = { settlingBuy = buy },
                                onDelete = if (onDeleteBuy != null) ({ pendingDeleteBuy = buy }) else null,
                                parties = parties,
                                onOpenPartyKhata = onOpenPartyKhata,
                                isEnglish = isEnglish
                            )
                        }
                        if (g.paid.isNotEmpty()) {
                            val open = statusFilter == ParchiStatusFilter.PAID || expandedPaid[g.party.id] == true
                            if (statusFilter != ParchiStatusFilter.PAID) {
                                item(key = "ks_fold_${g.party.id}") {
                                    PaidSlipsFold(g.paid.size, open, { expandedPaid[g.party.id] = !open }, isEnglish)
                                }
                            }
                            if (open) {
                                items(g.paid, key = { "ks_p_${it.id}" }) { buy ->
                                    Box(Modifier.alpha(0.6f)) {
                                        KisaanSlipCard(
                                            buy = buy,
                                            farmerName = g.party.name,
                                            onOpenReceipt = { onOpenReceipt(buy.id) },
                                            onSettleCash = { settlingBuy = buy },
                                            onDelete = if (onDeleteBuy != null) ({ pendingDeleteBuy = buy }) else null,
                                            parties = parties,
                                            onOpenPartyKhata = onOpenPartyKhata,
                                            isEnglish = isEnglish
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (dateGroupedEntries.isEmpty()) {
                item(key = "kisaan_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = emptySlipsMessage(
                                timeframe = timeframe,
                                statusFilter = statusFilter,
                                hasTimeframeSlips = timeframeBuys.isNotEmpty(),
                                isBuy = true,
                                isEnglish = isEnglish
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MandiTextMuted
                        )
                    }
                }
            } else {
                dateGroupedEntries.forEach { (date, slips) ->
                    item(key = "header_buy_${date}") {
                        DateSectionHeader(date = date, isEnglish = isEnglish)
                    }
                    items(slips, key = { it.id }) { buy ->
                        KisaanSlipCard(
                            buy = buy,
                            farmerName = partyNamesById[buy.farmerId] ?: buy.farmerId,
                            onOpenReceipt = { onOpenReceipt(buy.id) },
                            onSettleCash = { settlingBuy = buy },
                            onDelete = if (onDeleteBuy != null) ({ pendingDeleteBuy = buy }) else null,
                            parties = parties,
                            onOpenPartyKhata = onOpenPartyKhata,
                            isEnglish = isEnglish
                        )
                    }
                }
            }
        }

    settlingBuy?.let { buy ->
        FarmerSlipCashSettlementSheet(
            buy = buy,
            farmerName = partyNamesById[buy.farmerId] ?: buy.farmerId,
            gallaCashPaisa = gallaCashPaisa,
            onDismiss = { settlingBuy = null },
            onConfirmPayment = { amountPaisa ->
                onSettleBuySlipCash?.invoke(buy.id, amountPaisa)
                settlingBuy = null
            },
            isEnglish = isEnglish
        )
    }

    pendingDeleteBuy?.let { buy ->
        DeleteConfirmDialog(
            isEnglish = isEnglish,
            onConfirm = {
                val id = buy.id
                pendingDeleteBuy = null
                onDeleteBuy?.invoke(id)
            },
            onDismiss = { pendingDeleteBuy = null }
        )
    }
}

@Composable
private fun VyapariParchiView(
    sells: List<SellEntry>,
    query: String,
    timeframe: ParchiTimeframe,
    onSelectTimeframe: (ParchiTimeframe) -> Unit,
    todayStartMs: Long,
    weekStartMs: Long,
    tomorrowStartMs: Long,
    parties: List<Party>,
    partyNamesById: Map<String, String>,
    gallaCashPaisa: Long,
    onOpenReceipt: (String) -> Unit,
    onSettleSellSlipCash: ((sellId: String, amountPaisa: Long) -> Unit)? = null,
    onDeleteSell: ((String) -> Unit)? = null,
    onOpenPartyKhata: ((Party) -> Unit)? = null,
    initialStatusFilter: ParchiStatusFilter = ParchiStatusFilter.ALL,
    isEnglish: Boolean
) {
    var settlingSell by remember { mutableStateOf<SellEntry?>(null) }
    var pendingDeleteSell by remember { mutableStateOf<SellEntry?>(null) }
    val nonVoidSells = remember(sells) { sells.filter { !it.isVoid } }
    val timeframeSells = remember(nonVoidSells, timeframe, todayStartMs, weekStartMs, tomorrowStartMs) {
        nonVoidSells.filterByTimeframe(timeframe, todayStartMs, weekStartMs, tomorrowStartMs) { it.entryDate }
    }

    var statusFilter by rememberSaveable(initialStatusFilter) { mutableStateOf(initialStatusFilter) }

    val totalSellPaisa = remember(timeframeSells) { timeframeSells.sumOf { it.totalReceivablePaisa } }
    val totalVolumeGrams = remember(timeframeSells) { timeframeSells.sumOf { it.totalWeightGrams } }
    val pendingSells = remember(timeframeSells) { timeframeSells.filter { sellDuePaisa(it) > 0L } }
    val paidSells = remember(timeframeSells) { timeframeSells.filter { sellDuePaisa(it) <= 0L } }
    val pendingPaisa = remember(pendingSells) { pendingSells.sumOf { sellDuePaisa(it) } }
    val paidPaisa = remember(paidSells) { paidSells.sumOf { it.receivedPaisa.coerceAtLeast(0L) } }

    val filteredSells = remember(timeframeSells, pendingSells, paidSells, statusFilter) {
        when (statusFilter) {
            ParchiStatusFilter.ALL -> timeframeSells
            ParchiStatusFilter.PENDING -> pendingSells
            ParchiStatusFilter.PAID -> paidSells
        }
    }

    val normalSells = remember(filteredSells) {
        filteredSells.filter { it.isKhaate || it.billMode != BillMode.BILL_OF_SUPPLY }
    }
    val bosSells = remember(filteredSells) {
        filteredSells.filter { !it.isKhaate && it.billMode == BillMode.BILL_OF_SUPPLY }
    }
    val normalTotalPaisa = remember(normalSells) { normalSells.sumOf { it.totalReceivablePaisa } }
    val normalWeightGrams = remember(normalSells) { normalSells.sumOf { it.totalWeightGrams } }
    val bosTotalPaisa = remember(bosSells) { bosSells.sumOf { it.totalReceivablePaisa } }
    val bosShulkPaisa = remember(bosSells) { bosSells.sumOf { it.mandiShulkPaisa } }

    val dateGroupedEntries = remember(filteredSells) {
        filteredSells
            .sortedByDescending { it.entryDate }
            .groupBy { epochToLocalDate(it.entryDate) }
    }
    val searchGroups = remember(query, filteredSells, parties) {
        filterSlipsByParty(query, filteredSells, parties, { it.buyerId }, ::sellDuePaisa, { it.entryDate })
    }
    val expandedPaid = remember(query) { mutableStateMapOf<String, Boolean>() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "vyapari_dates_totals_card") {
            ParchiDatesTotalsCard(
                selectedTimeframe = timeframe,
                onSelectTimeframe = onSelectTimeframe,
                totalLabel = if (isEnglish) "Total Sell" else "कुल बिक्री",
                totalPaisa = totalSellPaisa,
                countUnitText = if (isEnglish) {
                    "${timeframeSells.size} bills • ${formatQtl(totalVolumeGrams)} Qtl"
                } else {
                    "${timeframeSells.size} बिल • ${formatQtl(totalVolumeGrams)} Qtl"
                },
                isEnglish = isEnglish
            )
        }
        item(key = "vyapari_status_filters") {
            ParchiStatusFilterRow(
                totalCount = timeframeSells.size,
                pendingCount = pendingSells.size,
                pendingPaisa = pendingPaisa,
                paidCount = paidSells.size,
                paidPaisa = paidPaisa,
                selectedFilter = statusFilter,
                onSelectFilter = { statusFilter = it },
                isEnglish = isEnglish
            )
        }
        if (filteredSells.isNotEmpty()) {
            item(key = "vyapari_bos_bifurcation") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        modifier = Modifier.weight(1f),
                        color = MandiSurfaceElevated,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MandiBorder)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = if (isEnglish) "Normal" else "सामान्य बिल",
                                style = MaterialTheme.typography.labelMedium,
                                color = MandiTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = MandiMathEngine.formatRupees(normalTotalPaisa),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MandiTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isEnglish) {
                                    "${normalSells.size} bills • ${formatQtl(normalWeightGrams)} Qtl"
                                } else {
                                    "${normalSells.size} बिल • ${formatQtl(normalWeightGrams)} Qtl"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MandiTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier.weight(1f),
                        color = MandiSurfaceElevated,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.5.dp, MandiBlueSell.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = if (isEnglish) "Bill of Supply" else "सप्लाई बिल (BoS)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MandiTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = MandiMathEngine.formatRupees(bosTotalPaisa),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MandiTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isEnglish) {
                                    "${bosSells.size} bills • Fee ${MandiMathEngine.formatRupees(bosShulkPaisa)}"
                                } else {
                                    "${bosSells.size} बिल • शुल्क ${MandiMathEngine.formatRupees(bosShulkPaisa)}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MandiTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
        if (query.isNotBlank()) {
                if (searchGroups.isEmpty()) {
                    item(key = "vyapari_search_empty") { SearchEmptyState(isEnglish) }
                } else {
                    searchGroups.forEach { g ->
                        item(key = "vs_sum_${g.party.id}") {
                            PartySearchSummary(
                                name = g.party.name,
                                village = g.party.village,
                                phone = g.party.phone,
                                unpaidCount = g.unpaid.size,
                                totalDuePaisa = g.totalDuePaisa,
                                isReceivable = true,
                                isEnglish = isEnglish
                            )
                        }
                        items(g.unpaid, key = { "vs_u_${it.id}" }) { sell ->
                            VyapariSlipCard(
                                sell = sell,
                                buyerName = g.party.name,
                                onOpenReceipt = { onOpenReceipt(sell.id) },
                                onSettleCash = if (onSettleSellSlipCash != null) { { settlingSell = sell } } else null,
                                onDelete = if (onDeleteSell != null) ({ pendingDeleteSell = sell }) else null,
                                parties = parties,
                                onOpenPartyKhata = onOpenPartyKhata,
                                isEnglish = isEnglish
                            )
                        }
                        if (g.paid.isNotEmpty()) {
                            val open = statusFilter == ParchiStatusFilter.PAID || expandedPaid[g.party.id] == true
                            if (statusFilter != ParchiStatusFilter.PAID) {
                                item(key = "vs_fold_${g.party.id}") {
                                    PaidSlipsFold(g.paid.size, open, { expandedPaid[g.party.id] = !open }, isEnglish)
                                }
                            }
                            if (open) {
                                items(g.paid, key = { "vs_p_${it.id}" }) { sell ->
                                    Box(Modifier.alpha(0.6f)) {
                                        VyapariSlipCard(
                                            sell = sell,
                                            buyerName = g.party.name,
                                            onOpenReceipt = { onOpenReceipt(sell.id) },
                                            onSettleCash = null,
                                            onDelete = if (onDeleteSell != null) ({ pendingDeleteSell = sell }) else null,
                                            parties = parties,
                                            onOpenPartyKhata = onOpenPartyKhata,
                                            isEnglish = isEnglish
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (dateGroupedEntries.isEmpty()) {
                item(key = "vyapari_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = emptySlipsMessage(
                                timeframe = timeframe,
                                statusFilter = statusFilter,
                                hasTimeframeSlips = timeframeSells.isNotEmpty(),
                                isBuy = false,
                                isEnglish = isEnglish
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MandiTextMuted
                        )
                    }
                }
            } else {
                dateGroupedEntries.forEach { (date, slips) ->
                    item(key = "header_sell_${date}") {
                        DateSectionHeader(date = date, isEnglish = isEnglish)
                    }
                    items(slips, key = { it.id }) { sell ->
                        VyapariSlipCard(
                            sell = sell,
                            buyerName = partyNamesById[sell.buyerId] ?: sell.buyerId,
                            onOpenReceipt = { onOpenReceipt(sell.id) },
                            onSettleCash = if (onSettleSellSlipCash != null) { { settlingSell = sell } } else null,
                            onDelete = if (onDeleteSell != null) ({ pendingDeleteSell = sell }) else null,
                            parties = parties,
                            onOpenPartyKhata = onOpenPartyKhata,
                            isEnglish = isEnglish
                        )
                    }
                }
            }
        }

    settlingSell?.let { sell ->
        TraderSlipCashSettlementSheet(
            sell = sell,
            traderName = partyNamesById[sell.buyerId] ?: sell.buyerId,
            gallaCashPaisa = gallaCashPaisa,
            onDismiss = { settlingSell = null },
            onConfirmReceipt = { amountPaisa ->
                onSettleSellSlipCash?.invoke(sell.id, amountPaisa)
                settlingSell = null
            },
            isEnglish = isEnglish
        )
    }

    pendingDeleteSell?.let { sell ->
        DeleteConfirmDialog(
            isEnglish = isEnglish,
            onConfirm = {
                val id = sell.id
                pendingDeleteSell = null
                onDeleteSell?.invoke(id)
            },
            onDismiss = { pendingDeleteSell = null }
        )
    }
}

@Composable
internal fun ParchiDatesTotalsCard(
    selectedTimeframe: ParchiTimeframe,
    onSelectTimeframe: (ParchiTimeframe) -> Unit,
    totalLabel: String,
    totalPaisa: Long,
    countUnitText: String,
    isEnglish: Boolean,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MandiSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MandiBorder),
        shadowElevation = 1.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MandiSurfaceElevated)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ParchiTimeframe.entries.forEach { tf ->
                    val isSelected = selectedTimeframe == tf
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSelected) MandiPrimaryAction else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { onSelectTimeframe(tf) }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tf.label(isEnglish),
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) MandiPrimaryActionText else MandiTextSecondary,
                            maxLines = 1
                        )
                    }
                }
            }

            HorizontalDivider(color = MandiBorder)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = totalLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MandiTextSecondary
                    )
                    Text(
                        text = MandiMathEngine.formatRupees(totalPaisa),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MandiTextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = countUnitText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MandiTextSecondary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
internal fun ParchiStatusFilterRow(
    totalCount: Int,
    pendingCount: Int,
    pendingPaisa: Long,
    paidCount: Int,
    paidPaisa: Long,
    selectedFilter: ParchiStatusFilter,
    onSelectFilter: (ParchiStatusFilter) -> Unit,
    isEnglish: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StatusFilterPill(
            label = if (isEnglish) "All ($totalCount)" else "सभी ($totalCount)",
            selected = selectedFilter == ParchiStatusFilter.ALL,
            selectedBg = MandiPrimaryAction,
            selectedFg = MandiPrimaryActionText,
            selectedBorder = MandiPrimaryAction,
            unselectedBg = MandiSurface,
            unselectedFg = MandiTextSecondary,
            unselectedBorder = MandiBorder,
            onClick = { onSelectFilter(ParchiStatusFilter.ALL) }
        )
        StatusFilterPill(
            label = if (isEnglish) {
                "Due: ${MandiCurrencyFormatter.formatCompactRupees(pendingPaisa, true)} ($pendingCount)"
            } else {
                "बाकी: ${MandiCurrencyFormatter.formatCompactRupees(pendingPaisa, false)} ($pendingCount)"
            },
            selected = selectedFilter == ParchiStatusFilter.PENDING,
            selectedBg = MandiRedLight,
            selectedFg = MandiRedText,
            selectedBorder = MandiRedText,
            unselectedBg = MandiSurface,
            unselectedFg = MandiRedText,
            unselectedBorder = MandiRedBorder,
            onClick = { onSelectFilter(ParchiStatusFilter.PENDING) }
        )
        StatusFilterPill(
            label = if (isEnglish) {
                "Paid: ${MandiCurrencyFormatter.formatCompactRupees(paidPaisa, true)} ($paidCount)"
            } else {
                "चुकता: ${MandiCurrencyFormatter.formatCompactRupees(paidPaisa, false)} ($paidCount)"
            },
            selected = selectedFilter == ParchiStatusFilter.PAID,
            selectedBg = MandiGreenLight,
            selectedFg = MandiGreenText,
            selectedBorder = MandiGreenText,
            unselectedBg = MandiSurface,
            unselectedFg = MandiGreenText,
            unselectedBorder = MandiGreenBorder,
            onClick = { onSelectFilter(ParchiStatusFilter.PAID) }
        )
    }
}

@Composable
internal fun ParchiTimeframeSelector(
    selected: ParchiTimeframe,
    onSelect: (ParchiTimeframe) -> Unit,
    isEnglish: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ParchiTimeframe.entries.forEach { tf ->
            val isSelected = selected == tf
            val shape = RoundedCornerShape(8.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(if (isSelected) MandiPrimaryAction else MandiSurface)
                    .border(1.dp, if (isSelected) MandiPrimaryAction else MandiBorder, shape)
                    .clickable { onSelect(tf) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tf.label(isEnglish),
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) MandiPrimaryActionText else MandiTextSecondary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
internal fun ParchiTotalsAndFilterBar(
    totalLabel: String,
    totalPaisa: Long,
    countUnitText: String,
    totalCount: Int,
    pendingCount: Int,
    pendingPaisa: Long,
    paidCount: Int,
    paidPaisa: Long,
    selectedFilter: ParchiStatusFilter,
    onSelectFilter: (ParchiStatusFilter) -> Unit,
    isEnglish: Boolean
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        color = MandiSurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MandiBorder),
        shadowElevation = 1.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Row 1: Compact Totals
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$totalLabel: ${MandiMathEngine.formatRupees(totalPaisa)}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MandiTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = countUnitText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MandiTextSecondary,
                    maxLines = 1
                )
            }

            // Row 2: 3 Interactive Status Filter Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusFilterPill(
                    label = if (isEnglish) "All ($totalCount)" else "सभी ($totalCount)",
                    selected = selectedFilter == ParchiStatusFilter.ALL,
                    selectedBg = MandiPrimaryAction,
                    selectedFg = MandiPrimaryActionText,
                    selectedBorder = MandiPrimaryAction,
                    unselectedBg = MandiSurface,
                    unselectedFg = MandiTextSecondary,
                    unselectedBorder = MandiBorder,
                    onClick = { onSelectFilter(ParchiStatusFilter.ALL) }
                )
                StatusFilterPill(
                    label = if (isEnglish) {
                        "Due: ${MandiCurrencyFormatter.formatCompactRupees(pendingPaisa, true)} ($pendingCount)"
                    } else {
                        "बाकी: ${MandiCurrencyFormatter.formatCompactRupees(pendingPaisa, false)} ($pendingCount)"
                    },
                    selected = selectedFilter == ParchiStatusFilter.PENDING,
                    selectedBg = MandiRedLight,
                    selectedFg = MandiRedText,
                    selectedBorder = MandiRedText,
                    unselectedBg = MandiSurface,
                    unselectedFg = MandiRedText,
                    unselectedBorder = MandiRedBorder,
                    onClick = { onSelectFilter(ParchiStatusFilter.PENDING) }
                )
                StatusFilterPill(
                    label = if (isEnglish) {
                        "Paid: ${MandiCurrencyFormatter.formatCompactRupees(paidPaisa, true)} ($paidCount)"
                    } else {
                        "चुकता: ${MandiCurrencyFormatter.formatCompactRupees(paidPaisa, false)} ($paidCount)"
                    },
                    selected = selectedFilter == ParchiStatusFilter.PAID,
                    selectedBg = MandiGreenLight,
                    selectedFg = MandiGreenText,
                    selectedBorder = MandiGreenText,
                    unselectedBg = MandiSurface,
                    unselectedFg = MandiGreenText,
                    unselectedBorder = MandiGreenBorder,
                    onClick = { onSelectFilter(ParchiStatusFilter.PAID) }
                )
            }
        }
    }
}

@Composable
private fun StatusFilterPill(
    label: String,
    selected: Boolean,
    selectedBg: Color,
    selectedFg: Color,
    selectedBorder: Color,
    unselectedBg: Color,
    unselectedFg: Color,
    unselectedBorder: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) selectedBg else unselectedBg)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) selectedBorder else unselectedBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) selectedFg else unselectedFg,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun <T> List<T>.filterByTimeframe(
    timeframe: ParchiTimeframe,
    todayStartMs: Long,
    weekStartMs: Long,
    tomorrowStartMs: Long,
    dateOf: (T) -> Long
): List<T> = when (timeframe) {
    ParchiTimeframe.TODAY -> filter { dateOf(it) in todayStartMs until tomorrowStartMs }
    ParchiTimeframe.WEEK -> filter { dateOf(it) in weekStartMs until tomorrowStartMs }
    ParchiTimeframe.TOTAL -> this
}

private fun emptySlipsMessage(
    timeframe: ParchiTimeframe,
    statusFilter: ParchiStatusFilter,
    hasTimeframeSlips: Boolean,
    isBuy: Boolean,
    isEnglish: Boolean
): String {
    if (hasTimeframeSlips) {
        return when (statusFilter) {
            ParchiStatusFilter.PENDING -> if (isEnglish) "No pending slips" else "कोई बाकी पर्ची नहीं है"
            ParchiStatusFilter.PAID -> if (isEnglish) "No paid slips" else "कोई चुक्ता पर्ची नहीं है"
            ParchiStatusFilter.ALL -> if (isEnglish) "No slips found" else "कोई पर्ची नहीं है"
        }
    }
    return when (timeframe) {
        ParchiTimeframe.TODAY -> if (isBuy) {
            if (isEnglish) "No farmer slips today" else "आज कोई किसान पर्ची दर्ज नहीं है"
        } else {
            if (isEnglish) "No buyer slips today" else "आज कोई व्यापारी पर्ची दर्ज नहीं है"
        }
        ParchiTimeframe.WEEK -> if (isBuy) {
            if (isEnglish) "No farmer slips in last 7 days" else "पिछले 7 दिनों में कोई किसान पर्ची नहीं है"
        } else {
            if (isEnglish) "No buyer slips in last 7 days" else "पिछले 7 दिनों में कोई व्यापारी पर्ची नहीं है"
        }
        ParchiTimeframe.TOTAL -> if (isBuy) {
            if (isEnglish) "No farmer slips recorded" else "कोई किसान पर्ची दर्ज नहीं है"
        } else {
            if (isEnglish) "No buyer slips recorded" else "कोई व्यापारी पर्ची दर्ज नहीं है"
        }
    }
}

@Composable
private fun DateSectionHeader(
    date: LocalDate,
    isEnglish: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formatLocalDate(date, isEnglish),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MandiTextSecondary
        )
        Spacer(modifier = Modifier.size(8.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(MandiBorder)
        )
    }
}

@Composable
private fun KisaanSlipCard(
    buy: BuyEntry,
    farmerName: String,
    onOpenReceipt: () -> Unit,
    onSettleCash: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    parties: List<Party> = emptyList(),
    onOpenPartyKhata: ((Party) -> Unit)? = null,
    isEnglish: Boolean
) {
    val party = remember(parties, buy.farmerId) { parties.find { it.id == buy.farmerId } }
    val displayFarmerName = if (buy.isKhaate) {
        if (isEnglish) "Khaate" else "खाते"
    } else {
        farmerName.ifBlank { if (isEnglish) "Farmer" else "किसान" }
    }
    val cropLabel = buy.commodityId.ifBlank { if (isEnglish) "Crop" else "फसल" }
    val quintals = formatQtl(buy.totalWeightGrams)
    val rateRupees = buy.ratePaisaPerQuintal / 100
    val isFullyPaid = buy.paidPaisa >= buy.netPayablePaisa
    val remainingPaisa = (buy.netPayablePaisa - buy.paidPaisa).coerceAtLeast(0L)
    val remainingRupees = remainingPaisa / 100

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpenReceipt),
        colors = CardDefaults.cardColors(containerColor = MandiSurface),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MandiBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header Row: Farmer Name & Slip # (Left), Net Amount & Status Badge (Right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = displayFarmerName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MandiTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(enabled = onOpenPartyKhata != null && party != null) {
                                    party?.let { onOpenPartyKhata?.invoke(it) }
                                }
                                .padding(vertical = 2.dp, horizontal = 2.dp)
                        )
                        if (buy.isKhaate) {
                            com.appwork.mandisamiti.ui.khaate.KhaateChip(isEnglish = isEnglish)
                        }
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MandiSurfaceElevated
                        ) {
                            Text(
                                text = "#${slipLabel(buy.slipNo, buy.id)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MandiTextSecondary,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                    party?.phone?.takeIf { it.isNotBlank() }?.let {
                        Text(text = it, style = MaterialTheme.typography.bodySmall, color = MandiTextSecondary)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "$cropLabel • ${buy.bagsCount} बोरी ($quintals Q @ ₹${MandiMathEngine.formatIndianGrouping(rateRupees)}/Q)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MandiTextSecondary
                    )
                }

                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "₹${MandiMathEngine.formatIndianGrouping(buy.netPayablePaisa / 100)}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MandiTextPrimary
                        )
                        Spacer(Modifier.height(2.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = when {
                                buy.isKhaate -> MandiAmberLight
                                isFullyPaid -> MandiGreenLight
                                buy.paidPaisa > 0 -> MandiAmberLight
                                else -> MandiRedLight
                            },
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                when {
                                    buy.isKhaate -> MandiAmberBorder
                                    isFullyPaid -> MandiGreenBorder
                                    buy.paidPaisa > 0 -> MandiAmberBorder
                                    else -> MandiRedBorder
                                }
                            )
                        ) {
                            Text(
                                text = when {
                                    buy.isKhaate -> if (isEnglish) "Mohari (Asal)" else "मोहरी (असल)"
                                    isFullyPaid -> if (isEnglish) "✓ Paid" else "✓ चुक्ता"
                                    else -> if (isEnglish) "Due ₹${MandiMathEngine.formatIndianGrouping(remainingRupees)}" else "बाकी ₹${MandiMathEngine.formatIndianGrouping(remainingRupees)}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    buy.isKhaate -> MandiAmberDark
                                    isFullyPaid -> MandiGreenText
                                    buy.paidPaisa > 0 -> MandiAmberDark
                                    else -> MandiRedText
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (onDelete != null) {
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = if (isEnglish) "Delete slip" else "पर्ची हटाएं",
                                tint = MandiRedText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // Bottom Action Row if unpaid / partial
            if (!buy.isKhaate && !isFullyPaid && onSettleCash != null) {
                HorizontalDivider(color = MandiBorder, thickness = 1.dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (buy.paidPaisa > 0) {
                        Text(
                            text = if (isEnglish) "Paid: ₹${MandiMathEngine.formatIndianGrouping(buy.paidPaisa / 100)}" else "पूर्व भुगतान: ₹${MandiMathEngine.formatIndianGrouping(buy.paidPaisa / 100)}",
                            fontSize = 11.sp,
                            color = MandiTextSecondary
                        )
                    } else {
                        Text(
                            text = if (isEnglish) "Tap card for details" else "विवरण देखने के लिए पर्चा खोलें",
                            fontSize = 11.sp,
                            color = MandiTextMuted
                        )
                    }

                    Button(
                        onClick = onSettleCash,
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MandiPrimaryAction,
                            contentColor = MandiPrimaryActionText
                        ),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text(
                            text = if (isEnglish) "Pay Cash →" else "नकद दें →",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VyapariSlipCard(
    sell: SellEntry,
    buyerName: String,
    onOpenReceipt: () -> Unit,
    onSettleCash: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    parties: List<Party> = emptyList(),
    onOpenPartyKhata: ((Party) -> Unit)? = null,
    isEnglish: Boolean
) {
    val party = remember(parties, sell.buyerId) { parties.find { it.id == sell.buyerId } }
    val isFullyReceived = sell.receivedPaisa >= sell.totalReceivablePaisa
    val remainingPaisa = (sell.totalReceivablePaisa - sell.receivedPaisa).coerceAtLeast(0L)
    val remainingRupees = remainingPaisa / 100
    // Slip amount WITHOUT majdoori and commission:
    // This is grossPaisa (base weight x rate), excluding arat, mandi shulk and tulak
    val baseValueWithoutChargesPaisa = sell.grossPaisa
    val displayBuyerName = if (sell.isKhaate) {
        if (isEnglish) "Khaate" else "खाते"
    } else {
        buyerName.ifBlank { if (isEnglish) "Buyer" else "व्यापारी" }
    }
    val cropLabel = sell.commodityId.ifBlank { if (isEnglish) "Crop" else "फसल" }
    val quintals = formatQtl(sell.totalWeightGrams)
    val rateRupees = sell.ratePaisaPerQuintal / 100
    val isBos = !sell.isKhaate && sell.billMode == BillMode.BILL_OF_SUPPLY

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpenReceipt),
        colors = CardDefaults.cardColors(containerColor = MandiSurface),
        shape = RoundedCornerShape(12.dp),
        border = if (isBos) {
            BorderStroke(1.5.dp, MandiBlueSell.copy(alpha = 0.55f))
        } else {
            BorderStroke(1.dp, MandiBorder)
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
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
                            text = displayBuyerName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MandiTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(enabled = onOpenPartyKhata != null && party != null) {
                                    party?.let { onOpenPartyKhata?.invoke(it) }
                                }
                                .padding(vertical = 2.dp, horizontal = 2.dp)
                        )
                        if (sell.isKhaate) {
                            com.appwork.mandisamiti.ui.khaate.KhaateChip(isEnglish = isEnglish)
                        } else if (isBos) {
                            Surface(
                                color = MandiBlueSell,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Description,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = if (isEnglish) "Bill of Supply" else "सप्लाई बिल",
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        } else {
                            Surface(
                                color = MandiSurfaceElevated,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, MandiBorder)
                            ) {
                                Text(
                                    text = if (sell.partyKind == SellPartyKind.MERCHANT) {
                                        if (isEnglish) "Merchant" else "व्यापारी"
                                    } else {
                                        if (isEnglish) "Customer" else "ग्राहक"
                                    },
                                    color = MandiTextSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "पर्चा #${slipLabel(sell.slipNo, sell.id)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MandiTextMuted
                    )
                    if (isBos && !sell.gstin.isNullOrBlank()) {
                        Text(
                            text = "GSTIN: ${sell.gstin}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MandiTextSecondary
                        )
                    }
                    party?.phone?.takeIf { it.isNotBlank() }?.let {
                        Text(text = it, style = MaterialTheme.typography.bodySmall, color = MandiTextSecondary)
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "₹${MandiMathEngine.formatIndianGrouping(baseValueWithoutChargesPaisa / 100)}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MandiPrimaryAction
                        )
                        Text(
                            text = if (isEnglish) "Base (excl. cuts)" else "बिना आढ़त/पल्लेदारी",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = MandiTextMuted
                        )
                    }
                    if (onDelete != null) {
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = if (isEnglish) "Delete slip" else "पर्ची हटाएं",
                                tint = MandiRedText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$cropLabel • ${sell.bagsCount} बोरी • $quintals क्विंटल",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MandiTextSecondary
                )
                Text(
                    text = "@ ₹${MandiMathEngine.formatIndianGrouping(rateRupees)}/Q",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MandiTextMuted
                )
            }

            val kharchaAmounts = sellSlipAmounts(sell)
            val kharchaPaisa = kharchaAmounts.kharchaPaisa
            Text(
                text = (if (isEnglish) "Kharcha (arat + labour${if (kharchaAmounts.mandiShulkPaisa > 0L) " + mandi shulk" else ""}): ₹" else "खर्चा (आढ़त + पल्लेदारी${if (kharchaAmounts.mandiShulkPaisa > 0L) " + मंडी शुल्क" else ""}): ₹") +
                    MandiMathEngine.formatIndianGrouping(kharchaPaisa / 100),
                style = MaterialTheme.typography.bodySmall,
                color = MandiTextSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (sell.receivedPaisa > 0L) {
                        if (isEnglish) "Received: ₹${MandiMathEngine.formatIndianGrouping(sell.receivedPaisa / 100)}" else "पूर्व प्राप्त: ₹${MandiMathEngine.formatIndianGrouping(sell.receivedPaisa / 100)}"
                    } else {
                        if (isEnglish) "Total ₹${MandiMathEngine.formatIndianGrouping(sell.totalReceivablePaisa / 100)}" else "कुल ₹${MandiMathEngine.formatIndianGrouping(sell.totalReceivablePaisa / 100)}"
                    },
                    fontSize = 11.sp,
                    color = MandiTextSecondary
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = when {
                        sell.isKhaate -> MandiAmberLight
                        isFullyReceived -> MandiGreenLight
                        sell.receivedPaisa > 0 -> MandiAmberLight
                        else -> MandiRedLight
                    },
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        when {
                            sell.isKhaate -> MandiAmberBorder
                            isFullyReceived -> MandiGreenBorder
                            sell.receivedPaisa > 0 -> MandiAmberBorder
                            else -> MandiRedBorder
                        }
                    )
                ) {
                    Text(
                        text = when {
                            sell.isKhaate -> if (isEnglish) "Mohari (Asal)" else "मोहरी (असल)"
                            isFullyReceived -> if (isEnglish) "✓ Received" else "✓ चुक्ता"
                            else -> if (isEnglish) "Due ₹${MandiMathEngine.formatIndianGrouping(remainingRupees)}" else "बाकी ₹${MandiMathEngine.formatIndianGrouping(remainingRupees)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            sell.isKhaate -> MandiAmberDark
                            isFullyReceived -> MandiGreenText
                            sell.receivedPaisa > 0 -> MandiAmberDark
                            else -> MandiRedText
                        },
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (!sell.isKhaate && !isFullyReceived && onSettleCash != null) {
                HorizontalDivider(color = MandiBorder, thickness = 1.dp)
                Button(
                    onClick = onSettleCash,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MandiPrimaryAction,
                        contentColor = MandiPrimaryActionText
                    ),
                    modifier = Modifier
                        .align(Alignment.End)
                        .height(34.dp)
                ) {
                    Text(
                        text = if (isEnglish) "Receive Cash →" else "नकद लें →",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ParchiSearchBox(query: String, onQueryChange: (String) -> Unit, isEnglish: Boolean) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = MandiTextMuted) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = if (isEnglish) "Clear search" else "खोज साफ़ करें",
                        tint = MandiTextMuted
                    )
                }
            }
        },
        placeholder = {
            Text(
                if (isEnglish) "Search name, village or phone" else "नाम, गाँव या फ़ोन खोजें",
                color = MandiTextMuted
            )
        },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    )
}

@Composable
private fun PartySearchSummary(
    name: String,
    village: String?,
    phone: String?,
    unpaidCount: Int,
    totalDuePaisa: Long,
    isReceivable: Boolean,
    isEnglish: Boolean
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MandiSurface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MandiBorder),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MandiTextPrimary)
                val sub = listOfNotNull(village, phone).joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, fontSize = 12.sp, color = MandiTextMuted)
                Text(
                    if (isEnglish) "$unpaidCount unpaid ${if (unpaidCount == 1) "slip" else "slips"}" else "$unpaidCount पर्ची बाकी",
                    fontSize = 12.sp,
                    color = MandiTextMuted
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (isReceivable) {
                        if (isEnglish) "Total to receive" else "कुल लेना है"
                    } else {
                        if (isEnglish) "Total to pay" else "कुल देना है"
                    },
                    fontSize = 12.sp,
                    color = MandiTextMuted
                )
                Text(
                    "₹${MandiMathEngine.formatIndianGrouping(totalDuePaisa / 100)}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = MandiTextPrimary
                )
            }
        }
    }
}

@Composable
private fun PaidSlipsFold(count: Int, expanded: Boolean, onToggle: () -> Unit, isEnglish: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MandiBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (isEnglish) "Paid slips ($count)" else "चुक्ता पर्ची ($count)",
            fontSize = 13.sp,
            color = MandiTextMuted
        )
        Icon(
            if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = MandiTextMuted
        )
    }
}

@Composable
private fun SearchEmptyState(isEnglish: Boolean) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (isEnglish) "No slips found for this name or phone" else "इस नाम/फ़ोन से कोई पर्ची नहीं मिली",
            style = MaterialTheme.typography.bodyLarge,
            color = MandiTextMuted
        )
    }
}

private fun epochToLocalDate(epochMillis: Long): LocalDate {
    return Instant.fromEpochMilliseconds(epochMillis)
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .date
}

private fun formatLocalDate(date: LocalDate, isEnglish: Boolean): String {
    val monthNamesEn = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    val monthNamesHi = listOf("जनवरी", "फरवरी", "मार्च", "अप्रैल", "मई", "जून", "जुलाई", "अगस्त", "सितंबर", "अक्टूबर", "नवंबर", "दिसंबर")
    val monthStr = if (isEnglish) {
        monthNamesEn.getOrElse(date.monthNumber - 1) { date.month.name.take(3) }
    } else {
        monthNamesHi.getOrElse(date.monthNumber - 1) { date.month.name }
    }
    return "${date.dayOfMonth} $monthStr ${date.year}"
}


/** Grams to quintals with exactly 2 decimals (half-up), integer math only: 1_250_000 -> "12.50". */
internal fun formatQtl(grams: Long): String {
    val c = (grams + 500) / 1000
    return "${c / 100}.${(c % 100).toString().padStart(2, '0')}"
}
