package com.appwork.mandisamiti.ui.deal

import com.appwork.mandisamiti.domain.id.IdGenerator
import com.appwork.mandisamiti.domain.math.DeductionsInput
import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.math.SettlementCalculation
import com.appwork.mandisamiti.domain.model.Commodity
import com.appwork.mandisamiti.domain.model.Deal
import com.appwork.mandisamiti.domain.model.DealStatus
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.domain.model.PartyType
import com.appwork.mandisamiti.domain.repository.DealRepository
import com.appwork.mandisamiti.domain.repository.PartyRepository
import com.appwork.mandisamiti.domain.repository.ShopProfileRepository
import com.appwork.mandisamiti.platform.SoundboxTtsManager
import com.appwork.mandisamiti.ui.components.KeypadAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

internal const val SETTLED_DEAL_INCOMPLETE_ERROR = "यह सौदा सेटल हो चुका है। पूरा हिसाब भरें (Settled deal: fill in the full settlement)"

enum class ActiveInputField {
    BAGS_COUNT,
    GROSS_WEIGHT,
    RATE_PER_QUINTAL,
    COMMISSION_PERCENT,
    BUYER_COMMISSION_PERCENT,
    LABOUR_CHARGES
}

data class DealEntryUiState(
    val dealId: String? = null,
    val shopId: String = "",
    val isEditMode: Boolean = false,
    val isSoundEnabled: Boolean = true,
    val selectedFarmer: Party? = null,
    val selectedBuyer: Party? = null,
    val selectedCommodity: Commodity? = null,
    val availableFarmers: List<Party> = emptyList(),
    val availableBuyers: List<Party> = emptyList(),
    val availableCommodities: List<Commodity> = emptyList(),

    // Field strings for calculator keypad
    val bagsCountText: String = "",
    val grossWeightText: String = "", // in Quintals, e.g. "18.40"
    val ratePerQuintalText: String = "", // in Rs/Quintal, e.g. "2450"
    val labourChargesText: String = "150", // in Rs
    val commissionPercentText: String = "1.5", // %
    val buyerCommissionPercentText: String = "1.5", // %
    val buyerCommissionPaisa: Long = 0L,

    val activeField: ActiveInputField = ActiveInputField.GROSS_WEIGHT,
    val receiptPhotoUri: String? = null,

    // Real-time calculated preview fields
    val netWeightQuintals: String = "0.00",
    val grossAmountPaisa: Long = 0L,
    val netFarmerPayablePaisa: Long = 0L,
    val netBuyerReceivablePaisa: Long = 0L,
    val isSettledStage: Boolean = false, // false = Stage 1 arrival, true = Stage 2 rate entry
    val isSaving: Boolean = false,
    val error: String? = null,
    val saveState: DealSaveState = DealSaveState.Idle
)

sealed interface DealEntryEvent {
    data class DealSavedSuccess(val deal: Deal, val ttsSpeechText: String) : DealEntryEvent
    data class Error(val message: String) : DealEntryEvent
}

private const val MAX_KEYPAD_LENGTH = 9

class DealEntryViewModel(
    private val shopId: String,
    private val existingDealId: String? = null,
    private val dealRepository: DealRepository,
    private val partyRepository: PartyRepository,
    private val shopProfileRepository: ShopProfileRepository,
    private val tradeSettingsRepository: com.appwork.mandisamiti.domain.repository.TradeSettingsRepository? = null,
    private val quotaRepository: com.appwork.mandisamiti.data.repository.QuotaRepository? = null,
    private val ttsManager: SoundboxTtsManager,
    private val viewModelScope: CoroutineScope = CoroutineScope(Dispatchers.Main)
) {

    private val _uiState = MutableStateFlow(DealEntryUiState(dealId = existingDealId, shopId = shopId, isEditMode = existingDealId != null))
    val uiState: StateFlow<DealEntryUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<DealEntryEvent>()
    val events: SharedFlow<DealEntryEvent> = _events.asSharedFlow()

    private var originalDeal: Deal? = null

    init {
        loadShopProfileAndParties()
        loadTradeSettingsDefaults()
        if (existingDealId != null) {
            loadExistingDeal(existingDealId)
        }
    }

    private fun loadTradeSettingsDefaults() {
        if (existingDealId == null && tradeSettingsRepository != null) {
            tradeSettingsRepository.getTradeSettingsStream()
                .onEach { settings ->
                    if (originalDeal == null) {
                        _uiState.value = _uiState.value.copy(
                            commissionPercentText = MandiMathEngine.paisaToInputString(settings.farmerCommissionBps),
                            buyerCommissionPercentText = MandiMathEngine.paisaToInputString(settings.buyerCommissionBps),
                            labourChargesText = MandiMathEngine.paisaToInputString(settings.defaultLabourPaisa)
                        )
                        recalculate()
                    }
                }
                .launchIn(viewModelScope)
        }
    }

    private fun loadShopProfileAndParties() {
        shopProfileRepository.getShopProfileStream()
            .onEach { profile ->
                if (profile != null) {
                    _uiState.value = _uiState.value.copy(isSoundEnabled = profile.isSoundEnabled)
                }
            }
            .launchIn(viewModelScope)

        partyRepository.getPartiesStream(shopId)
            .onEach { parties ->
                val farmers = parties
                val buyers = parties
                _uiState.value = _uiState.value.copy(
                    availableFarmers = farmers,
                    availableBuyers = buyers,
                    selectedFarmer = _uiState.value.selectedFarmer ?: farmers.firstOrNull()
                )
            }
            .launchIn(viewModelScope)
    }

    private fun loadExistingDeal(dealId: String) {
        viewModelScope.launch {
            val deal = dealRepository.getDealById(dealId)
            if (deal != null) {
                val farmer = partyRepository.getPartyById(deal.farmerId)
                val buyer = deal.buyerId?.let { partyRepository.getPartyById(it) }

                originalDeal = deal
                val grossQ = MandiMathEngine.gramsToQuintalsInputString(deal.grossWeightGrams)
                val rate = deal.ratePaisaPerUnit?.let { MandiMathEngine.paisaToInputString(it) } ?: ""

                val buyerCommPercent = if (deal.grossAmountPaisa > 0L && deal.buyerCommissionPaisa > 0L) {
                    val bps = (deal.buyerCommissionPaisa * 10000L + deal.grossAmountPaisa / 2) / deal.grossAmountPaisa
                    MandiMathEngine.paisaToInputString(bps)
                } else "1.5"

                _uiState.value = _uiState.value.copy(
                    dealId = deal.id,
                    isEditMode = true,
                    selectedFarmer = farmer,
                    selectedBuyer = buyer,
                    bagsCountText = deal.bagsCount.toString(),
                    grossWeightText = grossQ,
                    ratePerQuintalText = rate,
                    labourChargesText = MandiMathEngine.paisaToInputString(deal.labourChargePaisa),
                    commissionPercentText = MandiMathEngine.paisaToInputString(deal.farmerCommissionBps),
                    buyerCommissionPercentText = buyerCommPercent,
                    buyerCommissionPaisa = deal.buyerCommissionPaisa,
                    receiptPhotoUri = deal.receiptPhotoUri,
                    isSettledStage = deal.dealStatus == DealStatus.SETTLED
                )
                recalculate()
            }
        }
    }

    fun onSelectFarmer(farmer: Party) {
        _uiState.value = _uiState.value.copy(selectedFarmer = farmer)
    }

    fun onSelectBuyer(buyer: Party?) {
        _uiState.value = _uiState.value.copy(selectedBuyer = buyer)
        recalculate()
    }

    fun onSelectCommodity(commodity: Commodity) {
        _uiState.value = _uiState.value.copy(selectedCommodity = commodity)
    }

    fun onFocusField(field: ActiveInputField) {
        _uiState.value = _uiState.value.copy(activeField = field)
    }

    fun onReceiptPhotoCaptured(uri: String) {
        _uiState.value = _uiState.value.copy(receiptPhotoUri = uri)
    }

    fun onKeypadAction(action: KeypadAction) {
        when (action) {
            KeypadAction.CLEAR -> onKeypadClear()
            KeypadAction.BACKSPACE -> onKeypadBackspace()
            KeypadAction.NEXT -> moveToNextField()
            KeypadAction.SUBMIT -> saveDeal()
            KeypadAction.DIGIT_0 -> appendKey("0")
            KeypadAction.DIGIT_1 -> appendKey("1")
            KeypadAction.DIGIT_2 -> appendKey("2")
            KeypadAction.DIGIT_3 -> appendKey("3")
            KeypadAction.DIGIT_4 -> appendKey("4")
            KeypadAction.DIGIT_5 -> appendKey("5")
            KeypadAction.DIGIT_6 -> appendKey("6")
            KeypadAction.DIGIT_7 -> appendKey("7")
            KeypadAction.DIGIT_8 -> appendKey("8")
            KeypadAction.DIGIT_9 -> appendKey("9")
            KeypadAction.DOUBLE_ZERO -> appendKey("00")
            KeypadAction.DECIMAL -> appendKey(".")
        }
    }

    private fun moveToNextField() {
        if (_uiState.value.activeField == ActiveInputField.GROSS_WEIGHT && !_uiState.value.isSettledStage) {
            toggleSettlementStage(true)
            _uiState.value = _uiState.value.copy(activeField = ActiveInputField.RATE_PER_QUINTAL)
            return
        }
        val next = when (_uiState.value.activeField) {
            ActiveInputField.BAGS_COUNT -> ActiveInputField.GROSS_WEIGHT
            ActiveInputField.GROSS_WEIGHT -> ActiveInputField.RATE_PER_QUINTAL
            ActiveInputField.RATE_PER_QUINTAL -> ActiveInputField.COMMISSION_PERCENT
            ActiveInputField.COMMISSION_PERCENT -> ActiveInputField.BUYER_COMMISSION_PERCENT
            ActiveInputField.BUYER_COMMISSION_PERCENT -> ActiveInputField.LABOUR_CHARGES
            ActiveInputField.LABOUR_CHARGES -> ActiveInputField.RATE_PER_QUINTAL
        }
        _uiState.value = _uiState.value.copy(activeField = next)
    }

    private fun appendKey(key: String) {
        val current = _uiState.value
        val updatedText = when (current.activeField) {
            ActiveInputField.BAGS_COUNT -> applyKeypad(current.bagsCountText, key, maxDecimals = 0)
            ActiveInputField.GROSS_WEIGHT -> applyKeypad(current.grossWeightText, key, maxDecimals = 5)
            ActiveInputField.RATE_PER_QUINTAL -> applyKeypad(current.ratePerQuintalText, key, maxDecimals = 2)
            ActiveInputField.LABOUR_CHARGES -> applyKeypad(current.labourChargesText, key, maxDecimals = 2)
            ActiveInputField.COMMISSION_PERCENT -> applyKeypad(current.commissionPercentText, key, maxDecimals = 2)
            ActiveInputField.BUYER_COMMISSION_PERCENT -> applyKeypad(current.buyerCommissionPercentText, key, maxDecimals = 2)
        }

        _uiState.value = when (current.activeField) {
            ActiveInputField.BAGS_COUNT -> current.copy(bagsCountText = updatedText)
            ActiveInputField.GROSS_WEIGHT -> current.copy(grossWeightText = updatedText)
            ActiveInputField.RATE_PER_QUINTAL -> current.copy(ratePerQuintalText = updatedText)
            ActiveInputField.LABOUR_CHARGES -> current.copy(labourChargesText = updatedText)
            ActiveInputField.COMMISSION_PERCENT -> current.copy(commissionPercentText = updatedText)
            ActiveInputField.BUYER_COMMISSION_PERCENT -> current.copy(buyerCommissionPercentText = updatedText)
        }
        recalculate()
    }

    fun onKeypadBackspace() {
        val current = _uiState.value
        val updatedText = when (current.activeField) {
            ActiveInputField.BAGS_COUNT -> current.bagsCountText.dropLast(1)
            ActiveInputField.GROSS_WEIGHT -> current.grossWeightText.dropLast(1)
            ActiveInputField.RATE_PER_QUINTAL -> current.ratePerQuintalText.dropLast(1)
            ActiveInputField.LABOUR_CHARGES -> current.labourChargesText.dropLast(1)
            ActiveInputField.COMMISSION_PERCENT -> current.commissionPercentText.dropLast(1)
            ActiveInputField.BUYER_COMMISSION_PERCENT -> current.buyerCommissionPercentText.dropLast(1)
        }

        _uiState.value = when (current.activeField) {
            ActiveInputField.BAGS_COUNT -> current.copy(bagsCountText = updatedText)
            ActiveInputField.GROSS_WEIGHT -> current.copy(grossWeightText = updatedText)
            ActiveInputField.RATE_PER_QUINTAL -> current.copy(ratePerQuintalText = updatedText)
            ActiveInputField.LABOUR_CHARGES -> current.copy(labourChargesText = updatedText)
            ActiveInputField.COMMISSION_PERCENT -> current.copy(commissionPercentText = updatedText)
            ActiveInputField.BUYER_COMMISSION_PERCENT -> current.copy(buyerCommissionPercentText = updatedText)
        }
        recalculate()
    }

    fun onKeypadClear() {
        val current = _uiState.value
        _uiState.value = when (current.activeField) {
            ActiveInputField.BAGS_COUNT -> current.copy(bagsCountText = "")
            ActiveInputField.GROSS_WEIGHT -> current.copy(grossWeightText = "")
            ActiveInputField.RATE_PER_QUINTAL -> current.copy(ratePerQuintalText = "")
            ActiveInputField.LABOUR_CHARGES -> current.copy(labourChargesText = "")
            ActiveInputField.COMMISSION_PERCENT -> current.copy(commissionPercentText = "")
            ActiveInputField.BUYER_COMMISSION_PERCENT -> current.copy(buyerCommissionPercentText = "")
        }
        recalculate()
    }

    fun toggleSettlementStage(isSettled: Boolean) {
        _uiState.value = _uiState.value.copy(isSettledStage = isSettled)
        recalculate()
    }

    /** Appends [key]; digits after "." are capped at [maxDecimals] (0 = no decimal point) and the text at [MAX_KEYPAD_LENGTH]. Extra keys are ignored. */
    private fun applyKeypad(current: String, key: String, maxDecimals: Int): String {
        val next = when (key) {
            "." -> if (maxDecimals > 0 && !current.contains(".")) (if (current.isEmpty()) "0." else "$current.") else current
            "00" -> if (current.isNotEmpty() && current != "0") current + "00" else current
            else -> if (current == "0") key else current + key
        }
        if (next == current) return current
        val decimals = next.substringAfter('.', "").length
        return if (next.length > MAX_KEYPAD_LENGTH || decimals > maxDecimals) current else next
    }

    private fun recalculate() {
        val state = _uiState.value
        val grossGrams = MandiMathEngine.parseQuintalsStringToGrams(state.grossWeightText)
        val netGrams = grossGrams

        val netQuintalsStr = MandiMathEngine.gramsToQuintalsInputString(netGrams)

        val calc = computeSettlement(state)
        _uiState.value = _uiState.value.copy(
            netWeightQuintals = netQuintalsStr,
            grossAmountPaisa = calc?.grossAmountPaisa ?: 0L,
            buyerCommissionPaisa = calc?.buyerCommissionPaisa ?: 0L,
            netFarmerPayablePaisa = calc?.netFarmerPayablePaisa ?: 0L,
            netBuyerReceivablePaisa = calc?.netBuyerReceivablePaisa ?: 0L
        )
    }

    private fun computeSettlement(state: DealEntryUiState): SettlementCalculation? {
        val grossGrams = MandiMathEngine.parseQuintalsStringToGrams(state.grossWeightText)
        val netGrams = grossGrams
        val ratePaisa = MandiMathEngine.parseRupeesToPaisa(state.ratePerQuintalText)
        if (ratePaisa <= 0L || netGrams <= 0L) return null
        val commissionBps = MandiMathEngine.parsePercentToBasisPoints(state.commissionPercentText)
        val buyerCommissionBps = MandiMathEngine.parsePercentToBasisPoints(state.buyerCommissionPercentText)
        val grossAmt = MandiMathEngine.grossAmountPaisa(netGrams, ratePaisa)
        val original = originalDeal
        val buyerCommPaisa = if (original != null && original.buyerCommissionPaisa > 0L && state.buyerCommissionPercentText == "1.5") {
            original.buyerCommissionPaisa
        } else if (state.selectedBuyer != null || buyerCommissionBps > 0L) {
            MandiMathEngine.percentageOf(grossAmt, buyerCommissionBps)
        } else {
            original?.buyerCommissionPaisa ?: 0L
        }
        return MandiMathEngine.calculateSettlement(
            grossWeightGrams = grossGrams,
            ratePaisaPerQuintal = ratePaisa,
            deductions = DeductionsInput(
                farmerCommissionPaisa = MandiMathEngine.percentageOf(grossAmt, commissionBps),
                buyerCommissionPaisa = buyerCommPaisa,
                labourChargePaisa = MandiMathEngine.parseRupeesToPaisa(state.labourChargesText),
                weighingChargePaisa = original?.weighingChargePaisa ?: 0L,
                otherDeductionsPaisa = original?.otherDeductionsPaisa ?: 0L
            )
        )
    }

    fun saveDeal() {
        val state = _uiState.value
        if (state.isSaving) return // a second tap while the first save is in flight must not save twice
        if (state.isEditMode && originalDeal == null) return // edit target not loaded yet: never save it as a new deal
        val farmer = state.selectedFarmer
        if (farmer == null) {
            _uiState.value = state.copy(error = "कृपया किसान का चयन करें")
            return
        }

        val grossGrams = MandiMathEngine.parseQuintalsStringToGrams(state.grossWeightText)
        val netGrams = grossGrams
        val bags = state.bagsCountText.toIntOrNull() ?: 0

        if (grossGrams <= 0L) {
            _uiState.value = state.copy(error = "कृपया कुल वजन (Gross Weight) दर्ज करें")
            return
        }

        val calc = computeSettlement(state)
        val wasSettled = originalDeal?.dealStatus == DealStatus.SETTLED
        if (wasSettled && calc == null) {
            _uiState.value = state.copy(error = SETTLED_DEAL_INCOMPLETE_ERROR)
            return
        }
        val isSettled = (state.isSettledStage || wasSettled) && calc != null
        val now = Clock.System.now().toEpochMilliseconds()
        val original = originalDeal

        val commodityId = state.selectedCommodity?.id ?: original?.commodityId ?: "comm_wheat"
        val dealStatus = if (isSettled) DealStatus.SETTLED else DealStatus.PENDING_SETTLEMENT
        val ratePaisa = MandiMathEngine.parseRupeesToPaisa(state.ratePerQuintalText).takeIf { it > 0L }
        val commissionBps = MandiMathEngine.parsePercentToBasisPoints(state.commissionPercentText)
        val labourPaisa = MandiMathEngine.parseRupeesToPaisa(state.labourChargesText)
        val deal = if (original != null) {
            // Edit: override only what this screen holds, so remarks, voice note and the other charges survive.
            original.copy(
                farmerId = farmer.id,
                buyerId = state.selectedBuyer?.id,
                commodityId = commodityId,
                dealStatus = dealStatus,
                bagsCount = bags,
                grossWeightGrams = grossGrams,
                netWeightGrams = netGrams,
                ratePaisaPerUnit = ratePaisa,
                grossAmountPaisa = if (isSettled) calc!!.grossAmountPaisa else 0L,
                farmerCommissionPaisa = if (isSettled) calc!!.farmerCommissionPaisa else 0L,
                buyerCommissionPaisa = if (isSettled) calc!!.buyerCommissionPaisa else 0L,
                farmerCommissionBps = commissionBps,
                labourChargePaisa = labourPaisa,
                netFarmerPayablePaisa = if (isSettled) calc!!.netFarmerPayablePaisa else 0L,
                netBuyerReceivablePaisa = if (isSettled) calc!!.netBuyerReceivablePaisa else 0L,
                receiptPhotoUri = state.receiptPhotoUri,
                updatedAt = now
            )
        } else {
            Deal(
                id = IdGenerator.newId(),
                shopId = state.shopId,
                farmerId = farmer.id,
                buyerId = state.selectedBuyer?.id,
                commodityId = commodityId,
                dealStatus = dealStatus,
                dealDate = now,
                bagsCount = bags,
                grossWeightGrams = grossGrams,
                netWeightGrams = netGrams,
                ratePaisaPerUnit = ratePaisa,
                grossAmountPaisa = if (isSettled) calc!!.grossAmountPaisa else 0L,
                farmerCommissionPaisa = if (isSettled) calc!!.farmerCommissionPaisa else 0L,
                buyerCommissionPaisa = if (isSettled) calc!!.buyerCommissionPaisa else 0L,
                farmerCommissionBps = commissionBps,
                labourChargePaisa = labourPaisa,
                netFarmerPayablePaisa = if (isSettled) calc!!.netFarmerPayablePaisa else 0L,
                netBuyerReceivablePaisa = if (isSettled) calc!!.netBuyerReceivablePaisa else 0L,
                receiptPhotoUri = state.receiptPhotoUri,
                createdAt = now,
                updatedAt = now
            )
        }

        val quotaRepo = quotaRepository
        if (original == null && quotaRepo != null) {
            viewModelScope.launch {
                try {
                    val quota = quotaRepo.getQuotaStatus(state.shopId).first()
                    if (!quota.canCreateBill) {
                        if (quota.canClaimEmergencyExtension) {
                            _uiState.value = state.copy(saveState = DealSaveState.EmergencyExtensionPrompt(quota))
                        } else {
                            _uiState.value = state.copy(saveState = DealSaveState.QuotaExhaustedUpgradeRequired(quota))
                        }
                        return@launch
                    }
                    executeSave(deal, farmer, bags, state, isSettled)
                } catch (e: Throwable) {
                    _uiState.value = _uiState.value.copy(error = e.message ?: "सौदा सहेजने में विफल")
                }
            }
        } else {
            executeSave(deal, farmer, bags, state, isSettled)
        }
    }

    fun claimEmergencyAndSave() {
        val state = _uiState.value
        val quotaRepo = quotaRepository ?: return
        _uiState.value = state.copy(isSaving = true)
        viewModelScope.launch {
            try {
                val claimResult = quotaRepo.claimEmergencyExtension(state.shopId)
                if (claimResult.isSuccess) {
                    saveDeal()
                } else {
                    val err = claimResult.exceptionOrNull()?.message ?: "Emergency extension failed"
                    _uiState.value = _uiState.value.copy(isSaving = false, error = err)
                }
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(isSaving = false, error = e.message ?: "Emergency extension failed")
            }
        }
    }

    fun dismissQuotaSheet() {
        _uiState.value = _uiState.value.copy(saveState = DealSaveState.Idle)
    }

    private fun executeSave(
        deal: Deal,
        farmer: Party,
        bags: Int,
        state: DealEntryUiState,
        isSettled: Boolean
    ) {
        val original = originalDeal
        _uiState.value = _uiState.value.copy(isSaving = true)
        viewModelScope.launch {
            try {
                if (original == null) {
                    dealRepository.saveDeal(deal)
                    quotaRepository?.incrementLocalBillCount(state.shopId)
                } else {
                    dealRepository.editDeal(deal)
                }

                // Hindi Soundbox Voice Announcement Text
                val hindiVoiceText = if (isSettled) {
                    val farmerName = farmer.name
                    val bagsStr = if (bags > 0) "$bags बोरी " else ""
                    val payable = state.netFarmerPayablePaisa
                    val amountRs = MandiMathEngine.paisaToRupeesString(kotlin.math.abs(payable))
                    if (payable < 0) "$farmerName, ${bagsStr}किसान से ₹$amountRs लेना है।"
                    else "$farmerName, $bagsStr, ₹$amountRs पक्के हिसाब में दर्ज हुए।"
                } else {
                    val farmerName = farmer.name
                    val quintalsStr = state.netWeightQuintals
                    "$farmerName, $quintalsStr कुंतल आवक दर्ज हुई।"
                }

                ttsManager.speak(hindiVoiceText, state.isSoundEnabled)
                _uiState.value = _uiState.value.copy(saveState = DealSaveState.Success(deal.id))
                _events.emit(DealEntryEvent.DealSavedSuccess(deal, hindiVoiceText))
            } catch (e: Throwable) {
                _uiState.value = _uiState.value.copy(error = e.message ?: "सौदा सहेजने में विफल")
            } finally {
                _uiState.value = _uiState.value.copy(isSaving = false)
            }
        }
    }
}
