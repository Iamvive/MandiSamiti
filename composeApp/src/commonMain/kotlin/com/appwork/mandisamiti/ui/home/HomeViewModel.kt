package com.appwork.mandisamiti.ui.home

import com.appwork.mandisamiti.analytics.recordAction
import com.appwork.mandisamiti.data.analytics.Analytics
import com.appwork.mandisamiti.data.analytics.AnalyticsEventName
import com.appwork.mandisamiti.data.repository.QuotaRepository
import com.appwork.mandisamiti.data.repository.ShopQuota
import com.appwork.mandisamiti.domain.id.IdGenerator
import com.appwork.mandisamiti.domain.search.BilingualSearchEngine
import com.appwork.mandisamiti.domain.model.CashTransaction
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.domain.model.PartyType
import com.appwork.mandisamiti.domain.model.PaymentMode
import com.appwork.mandisamiti.domain.model.TransactionType
import com.appwork.mandisamiti.domain.model.normalizePhone
import com.appwork.mandisamiti.domain.model.ShopProfile
import com.appwork.mandisamiti.domain.model.StockAudit
import com.appwork.mandisamiti.domain.model.StockLine
import com.appwork.mandisamiti.domain.repository.StockAuditRepository
import kotlinx.datetime.Clock
import com.appwork.mandisamiti.domain.repository.BuyRepository
import com.appwork.mandisamiti.domain.repository.ExpenseRepository
import com.appwork.mandisamiti.domain.repository.LendRepository
import com.appwork.mandisamiti.domain.repository.PartyRepository
import com.appwork.mandisamiti.domain.repository.SellRepository
import com.appwork.mandisamiti.domain.repository.ShopProfileRepository
import com.appwork.mandisamiti.domain.repository.TradeSettingsRepository
import com.appwork.mandisamiti.domain.usecase.StockInventoryUseCase
import com.appwork.mandisamiti.ui.dashboard.DashboardKpis
import com.appwork.mandisamiti.ui.dashboard.computeKpis
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

import com.appwork.mandisamiti.ui.navigation.NavigationTab

enum class PartyFilter {
    ALL,
    RECEIVABLE, // 🔴 लेना है
    PAYABLE     // 🟢 देना है
}

enum class PartyTypeFilter {
    ALL,
    KISAAN,  // PartyType.FARMER
    VYAPARI  // PartyType.BUYER
}

data class PartyWithBalance(
    val party: Party,
    val balancePaisa: Long
)

data class OutlierEntryInfo(
    val entryId: String,
    val partyName: String,
    val description: String,
    val isBuy: Boolean = true
)

data class HomeUiState(
    val shopProfile: ShopProfile? = null,
    val tradeSettings: com.appwork.mandisamiti.domain.model.TradeSettings = com.appwork.mandisamiti.domain.model.TradeSettings(),
    val totalMarketReceivablePaisa: Long = 0L,
    val totalFarmerPayablePaisa: Long = 0L,
    val udhaarGivenTotalPaisa: Long = 0L,
    val udhaarTakenTotalPaisa: Long = 0L,
    val isUdhaarLoading: Boolean = true,
    val kpis: DashboardKpis = DashboardKpis(0L, 0L, 0L, 0L, 0L),
    val stockLines: List<StockLine> = emptyList(),
    val searchQuery: String = "",
    val activeFilter: PartyFilter = PartyFilter.ALL,
    val activeTypeFilter: PartyTypeFilter = PartyTypeFilter.ALL,
    val allParties: List<PartyWithBalance> = emptyList(),
    val filteredParties: List<PartyWithBalance> = emptyList(),
    val currentTab: NavigationTab = NavigationTab.DASHBOARD,
    val pendingSyncCount: Int = 0,
    val isEnglish: Boolean = false,
    val outlierEntry: OutlierEntryInfo? = null,
    val isLoading: Boolean = true,
    val rokdiBalancePaisa: Long = 0L,
    val buys: List<com.appwork.mandisamiti.domain.model.BuyEntry> = emptyList(),
    val sells: List<com.appwork.mandisamiti.domain.model.SellEntry> = emptyList(),
    val expenses: List<com.appwork.mandisamiti.domain.model.ExpenseEntry> = emptyList(),
    val lends: List<com.appwork.mandisamiti.domain.model.LendEntry> = emptyList(),
    val shopQuota: ShopQuota? = null
) {
    val isSoundEnabled: Boolean get() = shopProfile?.isSoundEnabled ?: true
    val allPartiesWithBalance: List<PartyWithBalance> get() = allParties
}

private const val PENDING_SYNC_POLL_MS = 5_000L

class HomeViewModel(
    private val shopId: String,
    private val shopProfileRepository: ShopProfileRepository,
    private val partyRepository: PartyRepository,
    private val tradeSettingsRepository: TradeSettingsRepository? = null,
    private val buyRepository: BuyRepository? = null,
    private val sellRepository: SellRepository? = null,
    private val lendRepository: LendRepository? = null,
    private val expenseRepository: ExpenseRepository? = null,
    private val cashRepository: com.appwork.mandisamiti.domain.repository.CashTransactionRepository? = null,
    private val quotaRepository: QuotaRepository? = null,
    private val stockUseCase: StockInventoryUseCase? = null,
    private val stockAuditRepository: StockAuditRepository? = null,
    private val viewModelScope: CoroutineScope = CoroutineScope(Dispatchers.Main),
    private val backgroundDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onLocalWrite: () -> Unit = {},
    /** Entries saved on this phone that have not reached the server yet; null in tests and previews. */
    private val pendingSyncCountProvider: (suspend () -> Int)? = null,
    private val nowMsProvider: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    initialTab: NavigationTab = NavigationTab.DASHBOARD,
    initialSearchQuery: String = "",
    initialFilter: PartyFilter = PartyFilter.ALL,
    initialTypeFilter: PartyTypeFilter = PartyTypeFilter.ALL,
    private val analytics: Analytics? = null,
) {

    private val stockRevision = MutableStateFlow(0L)
    private val _uiState = MutableStateFlow(
        HomeUiState(
            currentTab = initialTab,
            searchQuery = initialSearchQuery,
            activeFilter = initialFilter,
            activeTypeFilter = initialTypeFilter,
        )
    )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        loadShopProfileAndParties()
        observeDashboardData()
        observeQuota()
        observePendingSyncCount()
        observeUdhaarTotals()
    }

    private fun observeQuota() {
        quotaRepository?.getQuotaStatus(shopId)
            ?.onEach { quota ->
                _uiState.value = _uiState.value.copy(shopQuota = quota)
            }
            ?.launchIn(viewModelScope)
    }

    /** A cheap count query every few seconds, so the "waiting to upload" line clears soon after a sync lands. */
    private fun observePendingSyncCount() {
        val provider = pendingSyncCountProvider ?: return
        viewModelScope.launch {
            while (isActive) {
                runCatching { provider() }.onSuccess { count ->
                    if (count != _uiState.value.pendingSyncCount) {
                        _uiState.value = _uiState.value.copy(pendingSyncCount = count)
                    }
                }
                delay(PENDING_SYNC_POLL_MS)
            }
        }
    }

    /** Parties always follow the session's [shopId]; the profile row is only used for display. */
    private fun loadShopProfileAndParties() {
        shopProfileRepository.getShopProfileStream()
            .onEach { profile -> _uiState.value = _uiState.value.copy(shopProfile = profile) }
            .launchIn(viewModelScope)

        tradeSettingsRepository?.getTradeSettingsStream()
            ?.onEach { settings ->
                _uiState.value = _uiState.value.copy(
                    tradeSettings = settings,
                    isEnglish = settings.isEnglish
                )
            }
            ?.launchIn(viewModelScope)

        observeParties(shopId)
    }

    private fun observeDashboardData() {
        if (buyRepository == null && sellRepository == null && lendRepository == null && expenseRepository == null) {
            return
        }

        val buysFlow = buyRepository?.getBuyEntriesStream(shopId) ?: flowOf(emptyList())
        val sellsFlow = sellRepository?.getSellEntriesStream(shopId) ?: flowOf(emptyList())
        val lendsFlow = lendRepository?.getLendEntriesStream(shopId) ?: flowOf(emptyList())
        val settlementsFlow = lendRepository?.getSettlementsStream(shopId) ?: flowOf(emptyList())
        val expensesFlow = expenseRepository?.getExpensesStream(shopId) ?: flowOf(emptyList())
        val cashFlow = cashRepository?.getTransactionsByShopStream(shopId) ?: flowOf(emptyList())

        val coreFlow = combine(buysFlow, sellsFlow, lendsFlow, expensesFlow, settlementsFlow) { buys, sells, lends, expenses, settlements ->
            CoreDashboardData(buys, sells, lends, expenses, settlements)
        }

        combine(coreFlow, cashFlow, stockRevision) { core, cashTxs, _ ->
            val buys = core.buys
            val sells = core.sells
            val lends = core.lends
            val expenses = core.expenses
            val settlements = core.settlements

            val computedKpis = computeKpis(buys, sells, lends, expenses, settlements)
            val lines = stockUseCase?.lines(shopId) ?: emptyList()
            val rokdi = com.appwork.mandisamiti.domain.cash.CashDrawer.balancePaisa(cashTxs, buys, sells)

            val outlierBuy = buys.firstOrNull { buy ->
                !buy.isVoid && buy.ratePaisaPerQuintal > com.appwork.mandisamiti.domain.validation.MandiValidators.RATE_OUTLIER_THRESHOLD_PAISA
            }
            val outlierSell = if (outlierBuy == null) {
                sells.firstOrNull { sell ->
                    !sell.isVoid && sell.ratePaisaPerQuintal > com.appwork.mandisamiti.domain.validation.MandiValidators.RATE_OUTLIER_THRESHOLD_PAISA
                }
            } else null

            val outlierInfo = when {
                outlierBuy != null -> {
                    val farmerName = _uiState.value.allParties.find { it.party.id == outlierBuy.farmerId }?.party?.name ?: outlierBuy.farmerId
                    val rateRupees = outlierBuy.ratePaisaPerQuintal / 100
                    val rateStr = if (rateRupees >= 1_00_000) "₹${rateRupees / 1_00_000} लाख/qtl" else "₹${com.appwork.mandisamiti.domain.math.MandiMathEngine.formatIndianGrouping(rateRupees)}/qtl"
                    val qtlStr = com.appwork.mandisamiti.domain.math.MandiMathEngine.gramsToQuintals(outlierBuy.totalWeightGrams)
                    OutlierEntryInfo(
                        entryId = outlierBuy.id,
                        partyName = farmerName,
                        description = "$qtlStr qtl @ $rateStr",
                        isBuy = true
                    )
                }
                outlierSell != null -> {
                    val buyerName = _uiState.value.allParties.find { it.party.id == outlierSell.buyerId }?.party?.name ?: outlierSell.buyerId
                    val rateRupees = outlierSell.ratePaisaPerQuintal / 100
                    val rateStr = if (rateRupees >= 1_00_000) "₹${rateRupees / 1_00_000} लाख/qtl" else "₹${com.appwork.mandisamiti.domain.math.MandiMathEngine.formatIndianGrouping(rateRupees)}/qtl"
                    val qtlStr = com.appwork.mandisamiti.domain.math.MandiMathEngine.gramsToQuintals(outlierSell.totalWeightGrams)
                    OutlierEntryInfo(
                        entryId = outlierSell.id,
                        partyName = buyerName,
                        description = "$qtlStr qtl @ $rateStr",
                        isBuy = false
                    )
                }
                else -> null
            }

            DashboardPayload(
                kpis = computedKpis,
                lines = lines,
                lends = lends,
                outlier = outlierInfo,
                rokdiBalancePaisa = rokdi,
                buys = buys,
                sells = sells,
                expenses = expenses
            )
        }.onEach { payload ->
            var partyRec = 0L
            _uiState.value.allParties.forEach {
                if (it.balancePaisa > 0) partyRec += it.balancePaisa
            }

            _uiState.value = _uiState.value.copy(
                kpis = payload.kpis,
                stockLines = payload.lines,
                outlierEntry = payload.outlier,
                totalMarketReceivablePaisa = partyRec,
                rokdiBalancePaisa = payload.rokdiBalancePaisa,
                buys = payload.buys,
                sells = payload.sells,
                expenses = payload.expenses,
                lends = payload.lends
            )
        }.launchIn(viewModelScope)
    }

    private fun observeUdhaarTotals() {
        val lendRepo = lendRepository ?: run {
            _uiState.value = _uiState.value.copy(isUdhaarLoading = false)
            return
        }
        val lendsFlow = lendRepo.getLendEntriesStream(shopId)
        val settlementsFlow = lendRepo.getSettlementsStream(shopId)
        val partiesFlow = partyRepository.getPartiesStream(shopId)

        combine(lendsFlow, settlementsFlow, partiesFlow) { lends, settlements, parties ->
            val nowMs = nowMsProvider()
            val diyaRows = com.appwork.mandisamiti.ui.udhaar.buildUdhaarRows(
                direction = com.appwork.mandisamiti.domain.model.LendDirection.GIVEN,
                parties = parties,
                loans = lends,
                settlements = settlements,
                nowMs = nowMs
            )
            val liyaRows = com.appwork.mandisamiti.ui.udhaar.buildUdhaarRows(
                direction = com.appwork.mandisamiti.domain.model.LendDirection.TAKEN,
                parties = parties,
                loans = lends,
                settlements = settlements,
                nowMs = nowMs
            )
            val given = diyaRows.sumOf { it.principalDuePaisa + it.interestDuePaisa }
            val taken = liyaRows.sumOf { it.principalDuePaisa + it.interestDuePaisa }
            given to taken
        }.onEach { (given, taken) ->
            _uiState.value = _uiState.value.copy(
                udhaarGivenTotalPaisa = given,
                udhaarTakenTotalPaisa = taken,
                isUdhaarLoading = false
            )
        }.launchIn(viewModelScope)
    }

    private var partyBalanceJobs = mutableListOf<kotlinx.coroutines.Job>()
    private var pendingFilterJob: kotlinx.coroutines.Job? = null

    private fun observeParties(shopId: String) {
        partyRepository.getPartiesStream(shopId)
            .onEach { parties ->
                partyBalanceJobs.forEach { it.cancel() }
                partyBalanceJobs.clear()

                val partyWithBalances = parties.map { party ->
                    PartyWithBalance(
                        party = party,
                        balancePaisa = 0L
                    )
                }

                _uiState.value = _uiState.value.copy(
                    allParties = partyWithBalances,
                    filteredParties = filterList(partyWithBalances, _uiState.value.searchQuery, _uiState.value.activeFilter, _uiState.value.activeTypeFilter),
                    isLoading = false
                )

                parties.forEach { party ->
                    val job = viewModelScope.launch(backgroundDispatcher) {
                        partyRepository.getPartyBalanceStream(party.id).collect { balance ->
                            if (balance != null) {
                                val currentList = _uiState.value.allParties.toMutableList()
                                val index = currentList.indexOfFirst { it.party.id == party.id }
                                val pWithB = PartyWithBalance(party, balance.slipBalancePaisa)
                                if (index >= 0) {
                                    currentList[index] = pWithB
                                } else {
                                    currentList.add(pWithB)
                                }

                                var rec = 0L
                                var pay = 0L
                                currentList.forEach {
                                    if (it.balancePaisa > 0) rec += it.balancePaisa
                                    if (it.balancePaisa < 0) pay += -it.balancePaisa
                                }

                                val filtered = filterList(currentList, _uiState.value.searchQuery, _uiState.value.activeFilter, _uiState.value.activeTypeFilter)

                                _uiState.value = _uiState.value.copy(
                                    allParties = currentList,
                                    totalMarketReceivablePaisa = rec,
                                    totalFarmerPayablePaisa = pay,
                                    filteredParties = filtered,
                                    isLoading = false
                                )
                            }
                        }
                    }
                    partyBalanceJobs.add(job)
                }
            }
            .launchIn(viewModelScope)
    }

    fun onSearchQueryChanged(query: String) {
        val currentParties = _uiState.value.allParties
        val currentFilter = _uiState.value.activeFilter
        val currentType = _uiState.value.activeTypeFilter

        _uiState.value = _uiState.value.copy(
            searchQuery = query,
            filteredParties = filterList(currentParties, query, currentFilter, currentType)
        )
    }

    fun onFilterSelected(filter: PartyFilter) {
        val currentParties = _uiState.value.allParties
        val query = _uiState.value.searchQuery
        val currentType = _uiState.value.activeTypeFilter

        _uiState.value = _uiState.value.copy(
            activeFilter = filter,
            filteredParties = filterList(currentParties, query, filter, currentType)
        )
    }

    fun onTypeFilterSelected(typeFilter: PartyTypeFilter) {
        val currentParties = _uiState.value.allParties
        val query = _uiState.value.searchQuery
        val currentFilter = _uiState.value.activeFilter

        _uiState.value = _uiState.value.copy(
            activeTypeFilter = typeFilter,
            filteredParties = filterList(currentParties, query, currentFilter, typeFilter)
        )
    }

    fun selectTab(tab: NavigationTab) {
        _uiState.value = _uiState.value.copy(currentTab = tab)
    }

    fun setLanguage(isEnglish: Boolean) {
        _uiState.value = _uiState.value.copy(isEnglish = isEnglish)
        val currentSettings = _uiState.value.tradeSettings
        viewModelScope.launch {
            tradeSettingsRepository?.saveTradeSettings(currentSettings.copy(isEnglish = isEnglish))
            onLocalWrite()
        }
    }

    fun toggleSoundSetting() {
        val currentProfile = _uiState.value.shopProfile ?: return
        val newSoundState = !currentProfile.isSoundEnabled
        viewModelScope.launch {
            shopProfileRepository.updateSoundSetting(currentProfile.id, newSoundState)
        }
    }

    fun updateTradeSettings(settings: com.appwork.mandisamiti.domain.model.TradeSettings) {
        viewModelScope.launch(backgroundDispatcher) {
            tradeSettingsRepository?.saveTradeSettings(settings)
            onLocalWrite()
        }
    }

    fun updateShopProfile(profile: ShopProfile) {
        viewModelScope.launch(backgroundDispatcher) {
            shopProfileRepository.saveShopProfile(profile)
            onLocalWrite()
        }
    }

    suspend fun createParty(
        name: String,
        village: String?,
        phoneNumber: String?,
        partyType: PartyType,
        gstin: String? = null,
        mandiLicense: String? = null
    ): Party {
        val cleanName = name.trim()
        require(cleanName.isNotBlank()) { "Party name cannot be blank" }
        val cleanPhone = normalizePhone(phoneNumber)
        require(cleanPhone != null) { "10-digit mobile number required" }
        val now = Clock.System.now().toEpochMilliseconds()
        val newParty = Party(
            id = IdGenerator.newId(),
            shopId = shopId,
            name = cleanName,
            village = village?.trim()?.ifBlank { null },
            phone = cleanPhone,
            partyType = partyType,
            gstin = if (partyType == PartyType.BUYER) gstin?.trim()?.uppercase()?.ifBlank { null } else null,
            mandiLicense = if (partyType == PartyType.BUYER) mandiLicense?.trim()?.ifBlank { null } else null,
            createdAt = now,
            updatedAt = now
        )
        partyRepository.saveParty(newParty)
        onLocalWrite()
        return newParty
    }

    suspend fun updatePartyPhone(party: Party, phoneNumber: String): Party {
        val cleanPhone = normalizePhone(phoneNumber)
        require(cleanPhone != null) { "10-digit mobile number required" }
        val updated = party.copy(
            phone = cleanPhone,
            updatedAt = Clock.System.now().toEpochMilliseconds(),
            syncStatus = 0,
        )
        partyRepository.saveParty(updated)
        onLocalWrite()
        return updated
    }

    fun saveStockAudit(
        commodityId: String,
        physicalBags: Long,
        bagKg: Double,
        reason: String,
        farmerCustodyBags: Long,
        khaatePhysicalBags: Long = 0L
    ) {
        viewModelScope.launch {
            val bagWeightGrams = kotlin.math.round(bagKg * 1000.0).toLong()
            val physicalGrams = physicalBags * bagWeightGrams
            val currentLine = _uiState.value.stockLines.firstOrNull { it.commodityId == commodityId }
            val bookGrams = currentLine?.bookOnHandGrams ?: 0L
            val diffGrams = physicalGrams - bookGrams
            val khaatePhysicalGrams = khaatePhysicalBags * bagWeightGrams
            val khaateBookGrams = currentLine?.let { it.khaateBoughtGrams - it.khaateSoldGrams } ?: 0L
            val khaateDiffGrams = khaatePhysicalGrams - khaateBookGrams

            val audit = StockAudit(
                commodityId = commodityId,
                physicalBags = physicalBags,
                bagWeightKg = bagKg,
                physicalGrams = physicalGrams,
                diffGrams = diffGrams,
                reason = reason,
                auditedAt = Clock.System.now().toEpochMilliseconds(),
                farmerCustodyBags = farmerCustodyBags,
                khaatePhysicalBags = khaatePhysicalBags,
                khaateDiffGrams = khaateDiffGrams
            )

            stockAuditRepository?.saveAudit(shopId, audit)
            onLocalWrite()
            stockRevision.value += 1
        }
    }

    fun deleteBuySlip(buyId: String) {
        val buyRepo = buyRepository ?: return
        viewModelScope.launch {
            recordAction(analytics, AnalyticsEventName.ENTRY_DELETED, viewModelScope) {
                buyRepo.voidBuyEntry(buyId, com.appwork.mandisamiti.domain.model.VoidReason.WRONG_ENTRY)
            }
            onLocalWrite()
        }
    }

    fun deleteSellSlip(sellId: String) {
        val sellRepo = sellRepository ?: return
        viewModelScope.launch {
            recordAction(analytics, AnalyticsEventName.ENTRY_DELETED, viewModelScope) {
                sellRepo.voidSellEntry(sellId, com.appwork.mandisamiti.domain.model.VoidReason.WRONG_ENTRY)
            }
            onLocalWrite()
        }
    }

    fun settleBuySlipCash(
        buyId: String,
        cashAmountPaisa: Long,
        onComplete: (() -> Unit)? = null
    ) {
        if (cashAmountPaisa <= 0L) return
        val currentShopId = shopId
        val buyRepo = buyRepository ?: return
        val cashRepo = cashRepository ?: return

        viewModelScope.launch {
            val currentBuy = buyRepo.getBuyEntryById(buyId) ?: return@launch
            if (currentBuy.isVoid) return@launch

            val newPaidPaisa = currentBuy.paidPaisa + cashAmountPaisa
            buyRepo.editBuyEntry(currentBuy.copy(paidPaisa = newPaidPaisa))

            val now = Clock.System.now().toEpochMilliseconds()
            val isFullPaid = newPaidPaisa >= currentBuy.netPayablePaisa
            val isTodaySlip = com.appwork.mandisamiti.domain.cash.CashDrawer.isSameDay(currentBuy.entryDate, now)
            val slipRef = currentBuy.slipNo?.let { "#$it" } ?: buyId.takeLast(5)
            val tx = CashTransaction(
                id = IdGenerator.newId(),
                shopId = currentShopId,
                partyId = currentBuy.farmerId,
                transactionType = TransactionType.UDHAR_GIVEN,
                amountPaisa = cashAmountPaisa,
                paymentMode = PaymentMode.CASH,
                transactionDate = now,
                remarks = if (isFullPaid && isTodaySlip) "खरीद पर्ची $slipRef भुगतान (मोहरी)" else "खरीद पर्ची $slipRef भुगतान",
                createdAt = now,
                updatedAt = now,
                sourceEntryType = "BUY",
                sourceEntryId = buyId
            )
            recordAction(analytics, AnalyticsEventName.PAYMENT_SAVED, viewModelScope) {
                cashRepo.recordTransaction(tx)
            }
            onLocalWrite()
            onComplete?.invoke()
        }
    }

    fun settleSellSlipCash(
        sellId: String,
        cashAmountPaisa: Long,
        onComplete: (() -> Unit)? = null
    ) {
        if (cashAmountPaisa <= 0L) return
        val currentShopId = shopId
        val sellRepo = sellRepository ?: return
        val cashRepo = cashRepository ?: return

        viewModelScope.launch {
            val currentSell = sellRepo.getSellEntryById(sellId) ?: return@launch
            if (currentSell.isVoid) return@launch
            // Never take more than what is still due on the slip.
            val applied = minOf(cashAmountPaisa, currentSell.balanceDuePaisa)
            if (applied <= 0L) return@launch

            val now = Clock.System.now().toEpochMilliseconds()
            sellRepo.editSellEntry(
                currentSell.copy(
                    receivedPaisa = currentSell.receivedPaisa + applied,
                    balanceDuePaisa = currentSell.balanceDuePaisa - applied,
                    updatedAt = now,
                    revision = currentSell.revision + 1
                )
            )

            val slipRef = currentSell.slipNo?.let { "#$it" } ?: sellId.takeLast(5)
            recordAction(analytics, AnalyticsEventName.PAYMENT_SAVED, viewModelScope) {
                cashRepo.recordTransaction(
                    CashTransaction(
                        id = IdGenerator.newId(),
                        shopId = currentShopId,
                        partyId = currentSell.buyerId,
                        transactionType = TransactionType.JAMA_RECEIVED,
                        amountPaisa = applied,
                        paymentMode = PaymentMode.CASH,
                        transactionDate = now,
                        remarks = "बिक्री पर्ची $slipRef नकद प्राप्त",
                        createdAt = now,
                        updatedAt = now,
                        sourceEntryType = "SELL",
                        sourceEntryId = sellId
                    )
                )
            }
            onLocalWrite()
            onComplete?.invoke()
        }
    }
}

private data class CoreDashboardData(
    val buys: List<com.appwork.mandisamiti.domain.model.BuyEntry>,
    val sells: List<com.appwork.mandisamiti.domain.model.SellEntry>,
    val lends: List<com.appwork.mandisamiti.domain.model.LendEntry>,
    val expenses: List<com.appwork.mandisamiti.domain.model.ExpenseEntry>,
    val settlements: List<com.appwork.mandisamiti.domain.model.LendSettlement>
)

private data class DashboardPayload(
    val kpis: DashboardKpis,
    val lines: List<StockLine>,
    val lends: List<com.appwork.mandisamiti.domain.model.LendEntry>,
    val outlier: OutlierEntryInfo?,
    val rokdiBalancePaisa: Long = 0L,
    val buys: List<com.appwork.mandisamiti.domain.model.BuyEntry> = emptyList(),
    val sells: List<com.appwork.mandisamiti.domain.model.SellEntry> = emptyList(),
    val expenses: List<com.appwork.mandisamiti.domain.model.ExpenseEntry> = emptyList()
)

internal fun filterList(
    list: List<PartyWithBalance>,
    query: String,
    filter: PartyFilter,
    typeFilter: PartyTypeFilter
): List<PartyWithBalance> {
    val cleanQuery = query.trim()
    val phoneQuery = cleanQuery.filter { it.isDigit() }
    val isQueryEmpty = cleanQuery.isEmpty()

    return list.filter { item ->
        val matchesType = when (typeFilter) {
            PartyTypeFilter.ALL -> true
            PartyTypeFilter.KISAAN -> item.party.partyType == PartyType.FARMER
            PartyTypeFilter.VYAPARI -> item.party.partyType == PartyType.BUYER
        }
        if (!matchesType) return@filter false

        val matchesFilter = when (filter) {
            PartyFilter.ALL -> true
            PartyFilter.RECEIVABLE -> item.balancePaisa > 0
            PartyFilter.PAYABLE -> item.balancePaisa < 0
        }
        if (!matchesFilter) return@filter false

        if (isQueryEmpty) return@filter true

        if (phoneQuery.length >= 4 && item.party.phone?.contains(phoneQuery) == true) {
            return@filter true
        }

        BilingualSearchEngine.matchesAny(
            cleanQuery,
            item.party.name,
            item.party.village,
            item.party.phone
        )
    }
}
