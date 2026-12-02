package com.appwork.mandisamiti.ui.register

import com.appwork.mandisamiti.analytics.recordAction
import com.appwork.mandisamiti.data.analytics.Analytics
import com.appwork.mandisamiti.data.analytics.AnalyticsEventName
import com.appwork.mandisamiti.domain.cash.CashDrawer
import com.appwork.mandisamiti.domain.bahi.BahiDayEntry
import com.appwork.mandisamiti.domain.bahi.BahiDayPage
import com.appwork.mandisamiti.domain.bahi.BahiDayPageBuilder
import com.appwork.mandisamiti.domain.bahi.BahiEntryKind
import com.appwork.mandisamiti.domain.bahi.BahiPaymentMode
import com.appwork.mandisamiti.domain.id.IdGenerator
import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.model.CashTransaction
import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.ExpenseEntry
import com.appwork.mandisamiti.domain.model.LendSettlement
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.domain.model.PaymentMode
import com.appwork.mandisamiti.domain.model.SellEntry
import com.appwork.mandisamiti.domain.model.ShopProfile
import com.appwork.mandisamiti.domain.model.TransactionType
import com.appwork.mandisamiti.domain.model.VoidReason
import com.appwork.mandisamiti.domain.repository.CashTransactionRepository
import com.appwork.mandisamiti.domain.repository.DrawerCount
import com.appwork.mandisamiti.domain.repository.DrawerCountRepository
import com.appwork.mandisamiti.domain.repository.BuyRepository
import com.appwork.mandisamiti.domain.repository.ExpenseRepository
import com.appwork.mandisamiti.domain.repository.LendRepository
import com.appwork.mandisamiti.domain.repository.PartyRepository
import com.appwork.mandisamiti.domain.repository.SellRepository
import com.appwork.mandisamiti.domain.repository.ShopProfileRepository
import com.appwork.mandisamiti.platform.SoundboxTtsManager
import com.appwork.mandisamiti.ui.lend.LendPartyResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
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

data class TransactionWithParty(
    val transaction: CashTransaction,
    val partyName: String,
    val village: String?,
    val isMohari: Boolean = false
)

private data class DayInputs(
    val parties: List<Party>,
    val transactions: List<CashTransaction>,
    val date: LocalDate,
    val buys: List<BuyEntry>,
    val sells: List<SellEntry>,
    val settlements: List<LendSettlement>,
    val expenses: List<ExpenseEntry>,
)

private fun PaymentMode.toBahiMode(): BahiPaymentMode = name.toBahiMode()

private fun String.toBahiMode(): BahiPaymentMode = when (this) {
    "CASH" -> BahiPaymentMode.CASH
    "RTGS" -> BahiPaymentMode.RTGS
    "NEFT" -> BahiPaymentMode.NEFT
    "CHEQUE" -> BahiPaymentMode.CHEQUE
    "UPI" -> BahiPaymentMode.UPI
    else -> BahiPaymentMode.ONLINE
}

data class DailyRegisterUiState(
    val shopProfile: ShopProfile? = null,
    val isSoundEnabled: Boolean = true,
    val selectedDate: LocalDate = LocalDate(2026, 1, 1),
    val selectedInstant: Instant = Clock.System.now(),
    val isToday: Boolean = true,
    val isReadOnly: Boolean = false,
    val openingCashPaisa: Long = 0L,
    val todayCashInPaisa: Long = 0L,
    val todayCreditInPaisa: Long = 0L,
    val todayCashOutPaisa: Long = 0L,
    val todayRtgsPaisa: Long = 0L,
    val todayChequePaisa: Long = 0L,
    val todayOnlinePaisa: Long = 0L,
    val inHandCashDrawerPaisa: Long = 0L,
    val physicalCountPaisa: Long? = null,
    val physicalCountReason: String? = null,
    val drawerCount: DrawerCount? = null,
    val cashFingerprint: Long = 0L,
    val countError: String? = null,
    val bahiDayPage: BahiDayPage? = null,
    val todayTransactions: List<TransactionWithParty> = emptyList(),
    val availableParties: List<Party> = emptyList(),
    val isAddEntryDialogOpen: Boolean = false,
    val isDayClosingSummaryOpen: Boolean = false,
    val isSaving: Boolean = false
) {
    val isPastDate: Boolean
        get() = isReadOnly
    val reconciliationStatus: BahiReconciliationStatus
        get() = when {
            physicalCountPaisa == null -> BahiReconciliationStatus.NOT_COUNTED
            needsRecount -> BahiReconciliationStatus.RECOUNT_REQUIRED
            physicalCountPaisa == inHandCashDrawerPaisa -> BahiReconciliationStatus.BALANCED
            else -> BahiReconciliationStatus.DISCREPANCY
        }

    val needsRecount: Boolean
        get() = drawerCount?.let { it.cashFingerprint != cashFingerprint } ?: false
    val isDayClosed: Boolean
        get() = drawerCount?.closedAt != null && !needsRecount

    val mohariBuyAsalPaisa: Long
        get() = bahiDayPage?.mohariBuyAsalPaisa ?: 0L

    val mohariSellAsalPaisa: Long
        get() = bahiDayPage?.mohariSellAsalPaisa ?: 0L

    val discrepancyPaisa: Long
        get() = (physicalCountPaisa ?: inHandCashDrawerPaisa) - inHandCashDrawerPaisa

    val effectiveClosingCashPaisa: Long
        get() = physicalCountPaisa ?: inHandCashDrawerPaisa

    val totalJamaSidePaisa: Long
        get() = openingCashPaisa + todayCashInPaisa + todayCreditInPaisa

    val totalNaamePaisa: Long
        get() = todayCashOutPaisa + mohariBuyAsalPaisa

    val totalNameSidePaisa: Long
        get() = totalNaamePaisa + effectiveClosingCashPaisa

    val isNegativeCash: Boolean
        get() = inHandCashDrawerPaisa < 0L
}

sealed interface DailyRegisterEvent {
    data object EntryRecorded : DailyRegisterEvent
}

enum class CashReconciliationStatus { MATCH, SURPLUS, SHORTAGE }

enum class BahiReconciliationStatus { NOT_COUNTED, BALANCED, DISCREPANCY, RECOUNT_REQUIRED }

data class CashReconciliation(
    val expectedPaisa: Long,
    val countedPaisa: Long,
    val differencePaisa: Long,
    val status: CashReconciliationStatus
)

class DailyRegisterViewModel(
    private val shopId: String,
    private val cashRepository: CashTransactionRepository,
    private val partyRepository: PartyRepository,
    private val shopProfileRepository: ShopProfileRepository,
    private val ttsManager: SoundboxTtsManager,
    private val buyRepository: BuyRepository? = null,
    private val sellRepository: SellRepository? = null,
    private val lendRepository: LendRepository? = null,
    private val expenseRepository: ExpenseRepository? = null,
    private val viewModelScope: CoroutineScope = CoroutineScope(Dispatchers.Main),
    private val clock: Clock = Clock.System,
    private val timeZone: TimeZone = TimeZone.currentSystemDefault(),
    private val onLocalWrite: () -> Unit = {},
    private val drawerCountRepository: DrawerCountRepository? = null,
    private val onDayClosed: () -> Unit = {},
    private val analytics: Analytics? = null,
) {

    private val todayDate: LocalDate get() = clock.now().toLocalDateTime(timeZone).date
    private val _selectedDate = MutableStateFlow(clock.now().toLocalDateTime(timeZone).date)
    private val _countRevision = MutableStateFlow(0L)

    private val _uiState = MutableStateFlow(
        DailyRegisterUiState(
            selectedDate = clock.now().toLocalDateTime(timeZone).date,
            selectedInstant = clock.now()
        )
    )
    val uiState: StateFlow<DailyRegisterUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<DailyRegisterEvent>()
    val events: SharedFlow<DailyRegisterEvent> = _events.asSharedFlow()
    private val sessionCounts = mutableMapOf<LocalDate, DrawerCount>()

    init {
        loadDailyData()
    }

    private fun loadDailyData() {
        shopProfileRepository.getShopProfileStream()
            .onEach { profile ->
                if (profile != null) {
                    _uiState.value = _uiState.value.copy(
                        shopProfile = profile,
                        isSoundEnabled = profile.isSoundEnabled
                    )
                }
            }
            .launchIn(viewModelScope)

        // Combined so a party list that loads after the cash list still renames the rows.
        val baseFlow = combine(
            partyRepository.getPartiesStream(shopId),
            cashRepository.getTransactionsByShopStream(shopId),
            _selectedDate,
            _countRevision,
        ) { parties, allTx, date, _ ->
            Triple(parties, allTx, date)
        }
        combine(
            baseFlow,
            buyRepository?.getBuyEntriesStream(shopId) ?: flowOf(emptyList()),
            sellRepository?.getSellEntriesStream(shopId) ?: flowOf(emptyList()),
            lendRepository?.getSettlementsStream(shopId) ?: flowOf(emptyList()),
            expenseRepository?.getExpensesStream(shopId) ?: flowOf(emptyList()),
        ) { base, buys, sells, settlements, expenses ->
            DayInputs(base.first, base.second, base.third, buys, sells, settlements, expenses)
        }
            .onEach { inputs ->
                val (parties, allTx, date) = inputs
                val window = CashDrawer.dayWindow(date, timeZone)
                val summary = CashDrawer.summarize(allTx, window, inputs.buys, inputs.sells, timeZone)
                val count = drawerCountRepository?.load(shopId, date.toString()) ?: sessionCounts[date]
                val fingerprint = drawerCashFingerprint(allTx, window.endMs, inputs.buys, inputs.sells, timeZone)
                val partyMap = parties.associateBy { it.id }
                val buysById = inputs.buys.associateBy { it.id }
                val sellsById = inputs.sells.associateBy { it.id }
                val todays = allTx
                    .filter { !it.isDeleted && !it.isVoid && it.transactionDate >= window.startMs && it.transactionDate < window.endMs }
                    .map { tx ->
                        val party = partyMap[tx.partyId]
                        val cleanRemarks = com.appwork.mandisamiti.domain.util.RemarksFormatter.cleanForDisplay(tx.remarks)
                        val resolvedName = when {
                            !party?.name.isNullOrBlank() -> party!!.name
                            !cleanRemarks.isNullOrBlank() -> cleanRemarks
                            tx.transactionType == TransactionType.JAMA_RECEIVED -> "नकद जमा"
                            else -> "विविध निकासी"
                        }
                        val isMohari = CashDrawer.isMohariBuyTransaction(tx, buysById, timeZone) ||
                            CashDrawer.isMohariSellTransaction(tx, sellsById, timeZone)
                        TransactionWithParty(
                            transaction = tx,
                            partyName = resolvedName,
                            village = party?.village,
                            isMohari = isMohari
                        )
                    }
                val currentToday = todayDate
                val isCurrentToday = (date == currentToday)
                val bahiEntries = buildList {
                    allTx.filter { it.transactionDate >= window.startMs && it.transactionDate < window.endMs }
                        .filter { it.transactionType in drawerMovementTypes }
                        .filterNot { it.remarks?.contains("[EXPENSE:") == true || it.remarks?.contains("[SETTLE:") == true }
                        .filterNot { CashDrawer.isMohariBuyTransaction(it, buysById, timeZone) }
                        .filterNot { CashDrawer.isMohariSellTransaction(it, sellsById, timeZone) }
                        .forEach { tx ->
                            add(BahiDayEntry(
                                id = tx.id,
                                kind = when (tx.transactionType) {
                                    TransactionType.INTEREST_RECEIVED -> BahiEntryKind.LOAN_INTEREST
                                    TransactionType.JAMA_RECEIVED -> BahiEntryKind.BUYER_PAYMENT
                                    else -> BahiEntryKind.ADVANCE_PAID
                                },
                                label = com.appwork.mandisamiti.domain.util.RemarksFormatter.cleanForDisplay(tx.remarks) ?: partyMap[tx.partyId]?.name ?: "Cash entry",
                                amountPaisa = tx.amountPaisa,
                                paymentMode = tx.paymentMode.toBahiMode(),
                                occurredAt = tx.transactionDate,
                                isVoid = tx.isVoid || tx.isDeleted,
                            ))
                        }
                    // Buy slips are not drawer movements: cash paid to a farmer is a cash row above,
                    // and a credit purchase moves nothing. Listing gross/net here opened the day with a false अंतर.
                    inputs.settlements.filter { it.settledAt in window.startMs until window.endMs && it.amountPaisa > 0L }.forEach { settlement ->
                        // Legacy rows carry only amountPaisa and count fully as principal.
                        val split = settlement.principalPaisa != 0L || settlement.interestPaisa != 0L
                        val principal = if (split) settlement.principalPaisa else settlement.amountPaisa
                        if (principal > 0L) add(BahiDayEntry(settlement.id, BahiEntryKind.LOAN_PRINCIPAL_REPAID, "Loan principal repaid", principal, occurredAt = settlement.settledAt, isVoid = settlement.isVoid))
                        if (settlement.interestPaisa > 0L) add(BahiDayEntry("${settlement.id}:interest", BahiEntryKind.LOAN_INTEREST, "Loan interest received", settlement.interestPaisa, occurredAt = settlement.settledAt, isVoid = settlement.isVoid))
                    }
                    inputs.expenses.filter { it.entryDate in window.startMs until window.endMs }.forEach { expense ->
                        val label = expense.remarks?.substringBefore('\n')?.takeIf { it.isNotBlank() } ?: expense.category.name
                        add(BahiDayEntry(expense.id, BahiEntryKind.EXPENSE, label, expense.amountPaisa, expense.paymentMode.name.toBahiMode(), expense.entryDate, expense.isVoid))
                    }
                }
                val page = BahiDayPageBuilder.build(
                    dateEpochDay = date.year * 10_000L + date.monthNumber * 100L + date.dayOfMonth,
                    openingPaisa = summary.openingPaisa.coerceAtLeast(0L),
                    closingPaisa = (count?.countedPaisa ?: summary.closingPaisa).coerceAtLeast(0L),
                    entries = bahiEntries,
                    buys = inputs.buys.filter { it.entryDate in window.startMs until window.endMs },
                    sells = inputs.sells.filter { it.entryDate in window.startMs until window.endMs },
                )
                val windowTx = allTx.filter {
                    !it.isDeleted && !it.isVoid &&
                        it.transactionDate >= window.startMs && it.transactionDate < window.endMs
                }
                val creditInPaisa = windowTx
                    .filter { it.paymentMode == PaymentMode.BOOK_ENTRY && it.transactionType == TransactionType.JAMA_RECEIVED }
                    .sumOf { it.amountPaisa }
                val rtgsPaisa = windowTx
                    .filter { it.paymentMode == PaymentMode.RTGS }
                    .sumOf { it.amountPaisa }
                val chequePaisa = windowTx
                    .filter { it.paymentMode == PaymentMode.CHEQUE }
                    .sumOf { it.amountPaisa }
                val onlinePaisa = windowTx
                    .filter { it.paymentMode in setOf(PaymentMode.UPI, PaymentMode.ONLINE, PaymentMode.NEFT, PaymentMode.BANK) }
                    .sumOf { it.amountPaisa }

                _uiState.value = _uiState.value.copy(
                    selectedDate = date,
                    selectedInstant = date.atStartOfDayIn(timeZone),
                    isToday = isCurrentToday,
                    isReadOnly = false,
                    availableParties = parties,
                    openingCashPaisa = summary.openingPaisa,
                    todayCashInPaisa = summary.cashInPaisa,
                    todayCreditInPaisa = creditInPaisa,
                    todayCashOutPaisa = summary.cashOutPaisa,
                    todayRtgsPaisa = rtgsPaisa,
                    todayChequePaisa = chequePaisa,
                    todayOnlinePaisa = onlinePaisa,
                    inHandCashDrawerPaisa = summary.closingPaisa,
                    physicalCountPaisa = count?.countedPaisa,
                    physicalCountReason = count?.reason,
                    drawerCount = count,
                    cashFingerprint = fingerprint,
                    bahiDayPage = page,
                    todayTransactions = todays.sortedByDescending { it.transaction.transactionDate }
                )
            }
            .launchIn(viewModelScope)
    }

    val earliestSelectableDate: LocalDate get() = todayDate.minus(3, DateTimeUnit.MONTH)
    val latestSelectableDate: LocalDate get() = todayDate

    fun selectDate(date: LocalDate) {
        if (date <= todayDate && date >= earliestSelectableDate) {
            _selectedDate.value = date
        }
    }

    fun selectDate(instant: Instant) {
        selectDate(instant.toLocalDateTime(timeZone).date)
    }

    fun navigateToToday() {
        _selectedDate.value = todayDate
    }

    fun openAddEntryDialog() {
        _uiState.value = _uiState.value.copy(isAddEntryDialogOpen = true)
    }

    fun closeAddEntryDialog() {
        _uiState.value = _uiState.value.copy(isAddEntryDialogOpen = false)
    }

    fun openDayClosingSummary() {
        _uiState.value = _uiState.value.copy(isDayClosingSummaryOpen = true)
    }

    fun closeDayClosingSummary() {
        _uiState.value = _uiState.value.copy(isDayClosingSummaryOpen = false)
    }

    fun setPhysicalCashCount(countRs: Long?, reason: String? = null) {
        if (countRs != null && (countRs < 0 || countRs > Long.MAX_VALUE / 100)) return
        saveDrawerCount(countRs?.times(100), reason, close = false)
    }

    fun setPhysicalCashCountPaisa(countPaisa: Long?) {
        saveDrawerCount(countPaisa, null, close = false)
    }

    private fun saveDrawerCount(countPaisa: Long?, reason: String?, close: Boolean) {
        val state = _uiState.value
        if (state.isReadOnly || state.isSaving || (countPaisa != null && countPaisa < 0)) return
        val date = state.selectedDate
        val now = clock.now().toEpochMilliseconds()
        val count = countPaisa?.let {
            DrawerCount(it, now, state.cashFingerprint, if (close) now else null, reason?.trim()?.takeIf(String::isNotEmpty))
        }
        _uiState.value = _uiState.value.copy(isSaving = true, countError = null)
        viewModelScope.launch {
            try {
                drawerCountRepository?.save(shopId, date.toString(), count)
                if (count == null) sessionCounts.remove(date) else sessionCounts[date] = count
                _countRevision.value += 1
                if (_uiState.value.selectedDate == date) {
                    _uiState.value = _uiState.value.copy(
                        physicalCountPaisa = count?.countedPaisa,
                        physicalCountReason = count?.reason,
                        drawerCount = count,
                        isDayClosingSummaryOpen = false,
                    )
                }
                onLocalWrite()
                if (close) {
                    onDayClosed()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(countError = "COUNT_SAVE_FAILED")
            } finally {
                _uiState.value = _uiState.value.copy(isSaving = false)
            }
        }
    }

    fun closeDay(countedRs: Long, reason: String? = null) {
        if (countedRs < 0 || countedRs > Long.MAX_VALUE / 100) return
        // A count is an observation. Closing never invents a cash transaction to force a match.
        saveDrawerCount(countedRs * 100, reason, close = true)
    }

    fun reconcilePhysicalCash(countedRs: Long): CashReconciliation {
        val expected = _uiState.value.inHandCashDrawerPaisa
        val countedPaisa = countedRs * 100L
        val diff = countedPaisa - expected
        val status = when {
            diff == 0L -> CashReconciliationStatus.MATCH
            diff > 0L -> CashReconciliationStatus.SURPLUS
            else -> CashReconciliationStatus.SHORTAGE
        }
        return CashReconciliation(
            expectedPaisa = expected,
            countedPaisa = countedPaisa,
            differencePaisa = diff,
            status = status
        )
    }

    fun generateDayClosingReportText(physicalCountRs: Long? = null): String {
        val profile = _uiState.value.shopProfile
        val shopName = profile?.shopName ?: "मंडी आढ़त"
        val mandiLocation = profile?.mandiName ?: "मंडी समिति"
        val opening = MandiMathEngine.paisaToRupeesString(_uiState.value.openingCashPaisa)
        val cashIn = MandiMathEngine.paisaToRupeesString(_uiState.value.todayCashInPaisa + _uiState.value.todayCreditInPaisa)
        val cashOut = MandiMathEngine.paisaToRupeesString(_uiState.value.totalNaamePaisa)
        val closing = MandiMathEngine.paisaToRupeesString(_uiState.value.inHandCashDrawerPaisa)
        val txnCount = _uiState.value.todayTransactions.size

        val dateStr = _uiState.value.selectedDate.toString()

        val reconciliationPart = if (physicalCountRs != null) {
            val recon = reconcilePhysicalCash(physicalCountRs)
            val countedStr = MandiMathEngine.paisaToRupeesString(recon.countedPaisa)
            val diffStr = MandiMathEngine.paisaToRupeesString(if (recon.differencePaisa >= 0) recon.differencePaisa else -recon.differencePaisa)
            when (recon.status) {
                CashReconciliationStatus.MATCH -> "\n🔍 *गल्ला मिलान:* ₹$countedStr (बिल्कुल बराबर)"
                CashReconciliationStatus.SURPLUS -> "\n🔍 *गल्ला मिलान:* ₹$countedStr (फालतू: +₹$diffStr)"
                CashReconciliationStatus.SHORTAGE -> "\n🔍 *गल्ला मिलान:* ₹$countedStr (कमी: -₹$diffStr)"
            }
        } else ""

        return """
            🌾 *दैनिक गल्ला रोकड़ बही — रोज़नामा*
            🏪 *दुकान:* $shopName ($mandiLocation)
            📅 *दिनांक:* $dateStr
            ━━━━━━━━━━━━━━━━━━
            💵 *पिछला शेष (Opening):* ₹$opening
            🟢 *आज की कुल आवक (Cash In):* ₹$cashIn
            🔴 *आज की कुल निकासी (Cash Out):* ₹$cashOut
            ━━━━━━━━━━━━━━━━━━
            💰 *गल्ले में शुद्ध नकदी (Closing In Hand):* ₹$closing$reconciliationPart
            📝 *कुल लेन-देन संख्या:* $txnCount प्रविष्टियाँ
            ━━━━━━━━━━━━━━━━━━
            _मंडी समिति डिजिटल बहीखाता_
        """.trimIndent()
    }

    fun recordDailyEntry(
        partyId: String,
        transactionType: TransactionType,
        amountRs: Long,
        paymentMode: PaymentMode = PaymentMode.CASH,
        remarks: String? = null,
        newKisan: NewKisan? = null,
    ) {
        if (_uiState.value.isReadOnly) return
        if (amountRs <= 0L) return

        val now = clock.now().toEpochMilliseconds()
        val amountPaisa = amountRs * 100L

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true)
            // A kisan added from the popup is saved first so the entry lands in its khata.
            val resolvedPartyId = newKisan?.let { k ->
                LendPartyResolver.partyToSave(
                    k.name,
                    k.phone,
                    k.village,
                    shopId,
                    existing = null,
                    now = now,
                    partyType = k.partyType,
                )
                    ?.also { partyRepository.saveParty(it) }?.id
            } ?: partyId
            val tx = CashTransaction(
                id = IdGenerator.newId(),
                shopId = shopId,
                partyId = resolvedPartyId,
                transactionType = transactionType,
                amountPaisa = amountPaisa,
                paymentMode = paymentMode,
                transactionDate = now,
                remarks = remarks,
                createdAt = now,
                updatedAt = now
            )
            recordAction(analytics, AnalyticsEventName.PAYMENT_SAVED, viewModelScope) {
                cashRepository.recordTransaction(tx)
            }
            onLocalWrite()

            val party = partyRepository.getPartyById(partyId)
            val partyName = when {
                !party?.name.isNullOrBlank() -> party!!.name
                !remarks.isNullOrBlank() -> remarks
                transactionType == TransactionType.JAMA_RECEIVED -> "नकद जमा"
                else -> "विविध निकासी"
            }
            val typeHindi = if (transactionType == TransactionType.JAMA_RECEIVED) "जमा मिला" else "उधार दिया"
            _uiState.value = _uiState.value.copy(isSaving = false, isAddEntryDialogOpen = false)
            _events.emit(DailyRegisterEvent.EntryRecorded)
        }
    }

    /** Edits a direct Galla-Rokad entry's amount, payment mode and note. Linked rows (lend, expense, settlement) are rejected by the repository. */
    fun editDailyEntry(transaction: CashTransaction, amountRs: Long, paymentMode: PaymentMode, remarks: String?) {
        if (_uiState.value.isReadOnly || amountRs <= 0L) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true)
            try {
                cashRepository.editTransaction(
                    transaction.id, amountRs * 100L, paymentMode, transaction.transactionDate, remarks
                )
                onLocalWrite()
            } finally {
                _uiState.value = _uiState.value.copy(isSaving = false)
            }
        }
    }

    fun voidCashEntry(transactionId: String) {
        if (_uiState.value.isReadOnly) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true)
            try {
                recordAction(analytics, AnalyticsEventName.ENTRY_DELETED, viewModelScope) {
                    cashRepository.voidTransaction(transactionId, VoidReason.WRONG_ENTRY)
                }
                onLocalWrite()
            } finally {
                _uiState.value = _uiState.value.copy(isSaving = false)
            }
        }
    }

    fun setOrAdjustOpeningBalance(targetOpeningRs: Long, remarks: String? = null) {
        if (_uiState.value.isReadOnly) return
        val targetPaisa = targetOpeningRs * 100L
        val currentOpening = _uiState.value.openingCashPaisa
        val deltaPaisa = targetPaisa - currentOpening
        if (deltaPaisa == 0L) return

        val window = CashDrawer.dayWindow(clock.now(), timeZone)
        val txDate = window.startMs - 1000L
        val now = clock.now().toEpochMilliseconds()
        val isPositive = deltaPaisa > 0L
        val amountPaisa = if (isPositive) deltaPaisa else -deltaPaisa
        val type = if (isPositive) TransactionType.JAMA_RECEIVED else TransactionType.UDHAR_GIVEN
        val defaultRemarks = if (isPositive) {
            remarks ?: "प्रारंभिक रोकड़ शेष (Opening Float)"
        } else {
            remarks ?: "प्रारंभिक रोकड़ समायोजन (Opening Adjustment)"
        }

        val tx = CashTransaction(
            id = IdGenerator.newId(),
            shopId = shopId,
            partyId = _uiState.value.availableParties.firstOrNull()?.id ?: "GALLA_DRAWER",
            transactionType = type,
            amountPaisa = amountPaisa,
            paymentMode = PaymentMode.CASH,
            transactionDate = txDate,
            remarks = defaultRemarks,
            createdAt = now,
            updatedAt = now
        )

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true)
            cashRepository.recordTransaction(tx)
            onLocalWrite()
            _uiState.value = _uiState.value.copy(isSaving = false)
            _events.emit(DailyRegisterEvent.EntryRecorded)
        }
    }

    fun recordCashWithdrawalHome(amountRs: Long, remarks: String? = null) {
        if (_uiState.value.isReadOnly) return
        if (amountRs <= 0L) return
        val now = clock.now().toEpochMilliseconds()
        val amountPaisa = amountRs * 100L

        val tx = CashTransaction(
            id = IdGenerator.newId(),
            shopId = shopId,
            partyId = _uiState.value.availableParties.firstOrNull()?.id ?: "GALLA_DRAWER",
            transactionType = TransactionType.UDHAR_GIVEN,
            amountPaisa = amountPaisa,
            paymentMode = PaymentMode.CASH,
            transactionDate = now,
            remarks = remarks ?: "घर ले गए / गल्ला निकासी (Owner Cash Home)",
            createdAt = now,
            updatedAt = now
        )

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true)
            cashRepository.recordTransaction(tx)
            onLocalWrite()
            _uiState.value = _uiState.value.copy(isSaving = false)
            _events.emit(DailyRegisterEvent.EntryRecorded)
        }
    }

    fun recordDiscrepancyAdjustment(differencePaisa: Long) {
        if (_uiState.value.isReadOnly) return
        if (differencePaisa == 0L) return
        val now = clock.now().toEpochMilliseconds()
        val isSurplus = differencePaisa > 0L
        val amountPaisa = if (isSurplus) differencePaisa else -differencePaisa
        val type = if (isSurplus) TransactionType.JAMA_RECEIVED else TransactionType.UDHAR_GIVEN
        val remarks = if (isSurplus) "गल्ला मिलान बचत (Cash Surplus Adjustment)" else "गल्ला मिलान कमी (Cash Shortage Adjustment)"

        val tx = CashTransaction(
            id = IdGenerator.newId(),
            shopId = shopId,
            partyId = _uiState.value.availableParties.firstOrNull()?.id ?: "GALLA_DRAWER",
            transactionType = type,
            amountPaisa = amountPaisa,
            paymentMode = PaymentMode.CASH,
            transactionDate = now,
            remarks = remarks,
            createdAt = now,
            updatedAt = now
        )

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true)
            cashRepository.recordTransaction(tx)
            onLocalWrite()
            _uiState.value = _uiState.value.copy(isSaving = false)
            _events.emit(DailyRegisterEvent.EntryRecorded)
        }
    }
}

fun dayClosingCountLabel(countedPaisa: Long, expectedPaisa: Long, isEnglish: Boolean): String {
    val difference = countedPaisa - expectedPaisa
    val counted = MandiMathEngine.formatIndianGrouping(countedPaisa / 100L)
    val absoluteDifference = MandiMathEngine.formatIndianGrouping(kotlin.math.abs(difference) / 100L)
    val result = when {
        difference < 0L -> if (isEnglish) "short ₹$absoluteDifference" else "कमी ₹$absoluteDifference"
        difference > 0L -> if (isEnglish) "over ₹$absoluteDifference" else "अधिक ₹$absoluteDifference"
        else -> if (isEnglish) "matches" else "मिलान सही"
    }
    return if (isEnglish) "Count: ₹$counted · $result" else "गिनती: ₹$counted · $result"
}
