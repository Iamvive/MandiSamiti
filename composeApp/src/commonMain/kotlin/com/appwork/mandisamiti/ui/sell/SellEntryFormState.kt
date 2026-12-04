package com.appwork.mandisamiti.ui.sell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.appwork.mandisamiti.domain.id.IdGenerator
import com.appwork.mandisamiti.domain.math.BuySellMath
import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.math.roundUpToRupee
import com.appwork.mandisamiti.domain.math.sellSlipAmounts
import com.appwork.mandisamiti.domain.model.BillMode
import com.appwork.mandisamiti.domain.model.Khaate
import com.appwork.mandisamiti.domain.model.SellCropLot
import com.appwork.mandisamiti.domain.model.SellEntry
import com.appwork.mandisamiti.domain.model.SellPartyKind
import com.appwork.mandisamiti.domain.model.TradeSettings
import com.appwork.mandisamiti.domain.parchi.CashDay
import com.appwork.mandisamiti.domain.parchi.ParchiDate
import com.appwork.mandisamiti.domain.validation.MandiValidators
import com.appwork.mandisamiti.ui.slip.ReceiptLotParser
import com.appwork.mandisamiti.ui.slip.headerOverLedgerRemarks
import com.appwork.mandisamiti.ui.slip.UnparsedHeader
import com.appwork.mandisamiti.domain.validation.ValidationResult
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val MAX_BAGS = 9_999L
const val MAX_BAG_WEIGHT_KG = 999L
const val MAX_RATE_RUPEES = 100_000L

/** Keeps digits and at most one decimal point with up to [maxDecimals] decimal places (for Bill of Supply rates). */
fun filterDecimalRateInput(
    input: String,
    maxIntDigits: Int = 6,
    maxDecimals: Int = 2,
): String {
    val sb = StringBuilder()
    var seenDot = false
    var intCount = 0
    var decCount = 0
    for (ch in input) {
        when {
            ch.isDigit() -> {
                if (!seenDot) {
                    if (intCount < maxIntDigits) {
                        sb.append(ch)
                        intCount++
                    }
                } else if (decCount < maxDecimals) {
                    sb.append(ch)
                    decCount++
                }
            }
            ch == '.' && !seenDot && maxDecimals > 0 -> {
                sb.append(ch)
                seenDot = true
            }
        }
    }
    return sb.toString()
}

data class SellLotValidation(
    val bagsError: String?,
    val weightError: String?,
    val rateError: String?,
    val extraError: String?,
    val isValid: Boolean,
)

class SellLotItemState(
    val id: String = IdGenerator.newId(),
    initialCropName: String = "गेहूं",
    initialBags: String = "",
    initialWeightPerBagKg: String = "50",
    initialExtraWeightKg: String = "",
    initialRatePerQuintal: String = "",
) {
    var cropName by mutableStateOf(initialCropName)
    var bags by mutableStateOf(initialBags)
    var weightPerBagKg by mutableStateOf(initialWeightPerBagKg)
    var extraWeightKg by mutableStateOf(initialExtraWeightKg)
    var ratePerQuintal by mutableStateOf(initialRatePerQuintal)

    val bagsValidation: ValidationResult
        get() = MandiValidators.validatePositiveNumber(bags, "बोरी संख्या")

    val weightValidation: ValidationResult
        get() = MandiValidators.validatePositiveNumber(weightPerBagKg, "वजन प्रति बोरी")

    val rateValidation: ValidationResult
        get() = MandiValidators.validatePositiveNumber(ratePerQuintal, "भाव")

    fun validate(allowDecimalRate: Boolean = false): SellLotValidation {
        val bagsVal = MandiValidators.validatePositiveNumber(bags, "बोरी संख्या")
        val weightVal = MandiValidators.validatePositiveNumber(weightPerBagKg, "वजन/बोरी")
        val rateVal = MandiValidators.validatePositiveNumber(ratePerQuintal, "भाव")
        val extraVal = MandiValidators.validateNonNegativeNumber(extraWeightKg, "अतिरिक्त वजन")
        val bagGrams = MandiMathEngine.parseKgToGrams(weightPerBagKg.ifBlank { "0" })
        val extraGrams = MandiMathEngine.parseKgToGrams(extraWeightKg.ifBlank { "0" })
        val ratePaisa = MandiMathEngine.parseRupeesToPaisa(ratePerQuintal.ifBlank { "0" })
        val cleanRate = ratePerQuintal.trim()
        val rateDecimalDigits = cleanRate.substringAfter('.', "").length

        val bagsError = bagsVal.errorOrNull
            ?: if ((bags.toLongOrNull() ?: 0L) > MAX_BAGS) "बोरी संख्या अधिकतम $MAX_BAGS" else null
        val weightError = weightVal.errorOrNull
            ?: if (bagGrams % 10L != 0L || bagGrams > MAX_BAG_WEIGHT_KG * 1000L + 990L) "वजन/बोरी 2 दशमलव तक, अधिकतम $MAX_BAG_WEIGHT_KG.99" else null
        val rateError = rateVal.errorOrNull
            ?: if (allowDecimalRate) {
                when {
                    cleanRate.count { it == '.' } > 1 -> "भाव सही दर्ज करें"
                    rateDecimalDigits > 2 -> "भाव अधिकतम 2 दशमलव स्थान तक दर्ज करें"
                    ratePaisa <= 0L -> "भाव शून्य से अधिक होना चाहिए"
                    ratePaisa > MAX_RATE_RUPEES * 100L -> "भाव अधिकतम $MAX_RATE_RUPEES"
                    else -> null
                }
            } else {
                if (ratePaisa % 100L != 0L || ratePaisa > MAX_RATE_RUPEES * 100L) "भाव पूरे रुपये में, अधिकतम $MAX_RATE_RUPEES" else null
            }
        val extraError = extraVal.errorOrNull
            ?: if (bagGrams > 0L && extraGrams >= bagGrams) "अतिरिक्त वजन बोरी के वजन से कम होना चाहिए" else null

        return SellLotValidation(
            bagsError = bagsError,
            weightError = weightError,
            rateError = rateError,
            extraError = extraError,
            isValid = bagsError == null && weightError == null && rateError == null && extraError == null
        )
    }

    fun toCropLot(): SellCropLot {
        val bagsCount = bags.toLongOrNull() ?: 0L
        val weightGrams = MandiMathEngine.parseKgToGrams(weightPerBagKg.ifBlank { "0" })
        val extraGrams = MandiMathEngine.parseKgToGrams(extraWeightKg.ifBlank { "0" })
        val ratePaisa = MandiMathEngine.parseRupeesToPaisa(ratePerQuintal.ifBlank { "0" })
        return SellCropLot.create(
            id = id,
            cropName = cropName.ifBlank { "गेहूं" },
            bags = bagsCount,
            weightPerBagGrams = weightGrams,
            extraWeightGrams = extraGrams,
            ratePaisaPerQuintal = ratePaisa
        )
    }
}

data class SellAggregateResult(
    val totalBags: Long,
    val totalWeightGrams: Long,
    val grossPaisa: Long,
    val commissionPaisa: Long,
    val labourPaisa: Long,
    val mandiShulkPaisa: Long,
    val krishakCessPaisa: Long,
    val tulakPaisa: Long,
    val totalReceivablePaisa: Long,
    val advanceReceivedPaisa: Long,
    val balanceDuePaisa: Long,
    val lots: List<SellCropLot>,
)

class SellEntryFormState(
    tradeSettings: TradeSettings? = null
) {
    /** Spare crop sold from the khaate pile: no party, charges or payment. Short stock only warns. */
    var isKhaate by mutableStateOf(false)
    /** Khaate pile on hand per crop (lowercase name to grams); the screen sets it from the stock register. */
    var khaateOnHandByCrop by mutableStateOf<Map<String, Long>>(emptyMap())
    /** Grams this entry already holds per crop when editing a khaate sale; the pile has them subtracted. */
    private var khaateOwnByCrop by mutableStateOf<Map<String, Long>>(emptyMap())
    var buyerName by mutableStateOf("")
    var selectedBuyerId: String? by mutableStateOf(null)
    var phone by mutableStateOf("")

    private var _village by mutableStateOf("")
    var village: String
        get() = _village
        set(value) {
            _village = MandiValidators.sanitizeVillage(value)
        }

    var partyKind by mutableStateOf(SellPartyKind.CUSTOMER)
    var billMode by mutableStateOf(BillMode.NORMAL)

    // Bill of Supply specific fields
    var gstin by mutableStateOf("")
    var stateCode by mutableStateOf("23")
    var invoiceDate by mutableStateOf("")

    // Deductions & charges
    private var settings: TradeSettings? = tradeSettings

    private fun defaultCommissionFor(kind: SellPartyKind): String = when (kind) {
        SellPartyKind.MERCHANT -> settings?.let { MandiMathEngine.paisaToInputString(it.buyerCommissionBps) } ?: "1.5"
        SellPartyKind.CUSTOMER -> settings?.let { MandiMathEngine.paisaToInputString(it.customerCommissionBps) } ?: "1.5"
    }

    var commissionPercent by mutableStateOf(defaultCommissionFor(SellPartyKind.CUSTOMER))
    var labourPerBag by mutableStateOf(
        tradeSettings?.let { MandiMathEngine.paisaToRupeesString(it.defaultLabourPaisa) } ?: "10"
    )
    var labourPerQuintal by mutableStateOf(
        tradeSettings?.sellLabourPaisaPerQuintal?.let {
            if (it > 0L) MandiMathEngine.paisaToInputString(it) else ""
        } ?: ""
    )

    // Advance received now (अग्रिम / प्राप्त राशि)
    var advanceReceived by mutableStateOf("")

    /** Picked parchi date. Null means आज, resolved against the clock at save time. */
    var parchiDatePick: LocalDate? by mutableStateOf(null)
        private set

    /** Which day the cash of an old-dated parchi belongs to. Nothing is preselected. */
    var cashDay: CashDay? by mutableStateOf(null)
        private set

    /** entryDate of the parchi being edited. Edits keep it. Null for a new parchi. */
    private var originalEntryDate: Long? = null

    fun parchiDateOn(
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): LocalDate = parchiDatePick ?: ParchiDate.today(clock.now(), timeZone)

    /** Cash chips show only for an earlier day with an advance entered. Khata parchi records no cash. */
    fun needsCashDay(
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Boolean {
        if (isKhaate) return false
        val isOld = parchiDateOn(clock, timeZone) != ParchiDate.today(clock.now(), timeZone)
        return isOld && MandiMathEngine.parseRupeesToPaisa(advanceReceived.ifBlank { "0" }) > 0L
    }

    /** Changing the date clears the cash-day choice. */
    fun setParchiDate(date: LocalDate?) {
        parchiDatePick = date
        cashDay = null
    }

    fun chooseCashDay(day: CashDay) {
        cashDay = day
    }

    fun parchiDateError(
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): String? =
        if (ParchiDate.isAllowed(parchiDateOn(clock, timeZone), ParchiDate.today(clock.now(), timeZone))) null
        else "तारीख आज से 30 दिन पहले तक ही चुनें"

    fun cashDayError(
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): String? = if (needsCashDay(clock, timeZone) && cashDay == null) "नकद कब दी, यह चुनें" else null

    /** C: the cash row is dated the parchi day only when that chip is chosen; otherwise now. */
    fun cashRowTimestamp(
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Long {
        val now = clock.now()
        return if (needsCashDay(clock, timeZone) && cashDay == CashDay.PARCHI_DATE) {
            ParchiDate.parchiTimestamp(parchiDateOn(clock, timeZone), now, timeZone)
        } else {
            now.toEpochMilliseconds()
        }
    }

    // Read-only balances (existing debt / deposit)
    var loanDebtPaisa by mutableStateOf(0L)
        private set
    var depositPaisa by mutableStateOf(0L)
        private set

    fun setLoan(debtPaisa: Long) {
        loanDebtPaisa = debtPaisa
    }

    fun setDeposit(paisa: Long) {
        depositPaisa = paisa
    }

    fun updatePhone(input: String) {
        phone = input.filter { it.isDigit() }.take(10)
    }

    fun applySettings(settings: TradeSettings) {
        this.settings = settings
        commissionPercent = defaultCommissionFor(partyKind)
        labourPerBag = MandiMathEngine.paisaToRupeesString(settings.defaultLabourPaisa)
        labourPerQuintal = if (settings.sellLabourPaisaPerQuintal > 0L) {
            MandiMathEngine.paisaToInputString(settings.sellLabourPaisaPerQuintal)
        } else ""
    }

    val lots: SnapshotStateList<SellLotItemState> = mutableStateListOf(
        SellLotItemState(initialCropName = "गेहूं", initialWeightPerBagKg = "50")
    )

    /** Set when remarks lots failed validation. Cleared once a lot field changes. */
    private var unparsedLedger: SellEntry? = null
    private var unparsedLotFingerprint: List<String>? = null
    private var unparsedHeader: UnparsedHeader? = null

    fun setParty(newParty: SellPartyKind) {
        // Move to the new party's default rate, unless the owner typed a custom one.
        if (newParty != partyKind && commissionPercent == defaultCommissionFor(partyKind)) {
            commissionPercent = defaultCommissionFor(newParty)
        }
        partyKind = newParty
        // Guardrail: Bill of Supply is strictly for Merchants
        if (newParty == SellPartyKind.CUSTOMER && billMode == BillMode.BILL_OF_SUPPLY) {
            billMode = BillMode.NORMAL
        }
    }

    fun setMode(newMode: BillMode) {
        if (partyKind == SellPartyKind.CUSTOMER && newMode == BillMode.BILL_OF_SUPPLY) {
            return
        }
        billMode = newMode
    }

    fun addLot(defaultCrop: String = "गेहूं") {
        if (lots.size >= ReceiptLotParser.MAX_LOTS) return
        lots.add(SellLotItemState(initialCropName = defaultCrop, initialWeightPerBagKg = "50"))
    }

    fun removeLot(index: Int) {
        if (lots.size > 1 && index in lots.indices) {
            lots.removeAt(index)
        }
    }

    fun hasSanityWarning(): Boolean {
        return lots.any { lot ->
            val b = lot.bags.toLongOrNull() ?: 0L
            val w = lot.weightPerBagKg.toDoubleOrNull() ?: 0.0
            val ratePaisa = MandiMathEngine.parseRupeesToPaisa(lot.ratePerQuintal.ifBlank { "0" })
            MandiValidators.isBagsOutlier(b) ||
                (w > 0.0 && MandiValidators.isWeightPerBagOutlier(w)) ||
                (ratePaisa > 0L && MandiValidators.isRateOutlier(ratePaisa))
        }
    }

    fun sanityWarningMessage(): String? {
        val warnings = mutableListOf<String>()
        lots.forEachIndexed { idx, lot ->
            val lotNum = if (lots.size > 1) "फसल #${idx + 1}: " else ""
            val b = lot.bags.toLongOrNull() ?: 0L
            if (MandiValidators.isBagsOutlier(b)) {
                warnings.add("${lotNum}बोरी संख्या (${MandiMathEngine.formatIndianGrouping(b)}) 2,000 से अधिक है।")
            }
            val w = lot.weightPerBagKg.toDoubleOrNull() ?: 0.0
            if (w > 0.0 && MandiValidators.isWeightPerBagOutlier(w)) {
                warnings.add("${lotNum}वजन प्रति बोरी ($w किग्रा) सामान्य सीमा (20-120 किग्रा) से बाहर है।")
            }
            val ratePaisa = MandiMathEngine.parseRupeesToPaisa(lot.ratePerQuintal.ifBlank { "0" })
            if (ratePaisa > 0L && MandiValidators.isRateOutlier(ratePaisa)) {
                warnings.add("${lotNum}भाव (₹${MandiMathEngine.paisaToRupeesString(ratePaisa)}/क्विंटल) सामान्य सीमा (₹500 - ₹20,000) से बाहर है।")
            }
        }
        return if (warnings.isEmpty()) null else warnings.joinToString("\n")
    }

    val khaateShortWarning: Boolean
        get() = isKhaate && lots.map { it.toCropLot() }
            .groupBy { it.cropName.trim().ifBlank { "गेहूं" }.lowercase() }
            .any { (crop, l) ->
                l.sumOf { it.totalWeightGrams } >
                    (khaateOnHandByCrop[crop] ?: 0L) + (khaateOwnByCrop[crop] ?: 0L)
            }

    fun aggregatePreview(): SellAggregateResult {
        val calculatedLots = lots.map { it.toCropLot() }
        // Untouched unparsed lots: the ledger totals are the truth, the flat lot is only for display.
        val ledger = unparsedLedger?.takeIf { ledgerLotsUntouched() }
        val totalBags = ledger?.bagsCount ?: calculatedLots.sumOf { it.bags }
        val totalWeight = ledger?.totalWeightGrams ?: calculatedLots.sumOf { it.totalWeightGrams }
        val gross = ledger?.grossPaisa ?: calculatedLots.sumOf { it.grossPaisa }

        if (isKhaate) {
            val rounded = roundUpToRupee(gross)
            return SellAggregateResult(
                totalBags = totalBags, totalWeightGrams = totalWeight, grossPaisa = gross,
                commissionPaisa = 0L, labourPaisa = rounded.diffPaisa, mandiShulkPaisa = 0L, krishakCessPaisa = 0L,
                tulakPaisa = 0L, totalReceivablePaisa = rounded.roundedPaisa, advanceReceivedPaisa = 0L,
                balanceDuePaisa = rounded.roundedPaisa, lots = calculatedLots,
            )
        }

        // Same rates and bill type as saved: keep the saved charges, so an old rounding is not rewritten.
        if (ledger != null && unparsedHeader?.sameRates(commissionPercent, labourPerQuintal) == true &&
            billMode == ledger.billMode && partyKind == ledger.partyKind
        ) {
            val advanceSame = advanceReceived == unparsedHeader?.advance
            val received = if (advanceSame) ledger.receivedPaisa else MandiMathEngine.parseRupeesToPaisa(advanceReceived.ifBlank { "0" })
            return SellAggregateResult(
                totalBags = totalBags, totalWeightGrams = totalWeight, grossPaisa = gross,
                commissionPaisa = ledger.aratPaisa, labourPaisa = sellSlipAmounts(ledger).labourPaisa,
                mandiShulkPaisa = ledger.mandiShulkPaisa, krishakCessPaisa = 0L, tulakPaisa = ledger.tulakPaisa,
                totalReceivablePaisa = ledger.totalReceivablePaisa, advanceReceivedPaisa = received,
                balanceDuePaisa = if (advanceSame) ledger.balanceDuePaisa else (ledger.totalReceivablePaisa - received).coerceAtLeast(0L),
                lots = calculatedLots,
            )
        }

        val isBos = (billMode == BillMode.BILL_OF_SUPPLY && partyKind == SellPartyKind.MERCHANT)
        val commBps = MandiMathEngine.parsePercentToBasisPoints(commissionPercent.ifBlank { "0" })

        val commissionPaisa = MandiMathEngine.percentageOf(gross, commBps)
        val mandiShulkPaisa = if (isBos) MandiMathEngine.percentageOf(gross, BuySellMath.MANDI_SHULK_BPS) else 0L
        val krishakCessPaisa: Long = 0L
        val tulakPaisa: Long = 0L
        val totalReceivable: Long
        val labourPaisa: Long

        // Labour on every sell slip is per quintal (farmer, customer and trader). 0 = rate not set.
        val labourRatePaisa = MandiMathEngine.parseRupeesToPaisa(labourPerQuintal.ifBlank { "0" })
        val nominalLabour = if (labourRatePaisa > 0L) MandiMathEngine.grossAmountPaisa(totalWeight, labourRatePaisa) else 0L

        if (isBos) {
            // Bill of Supply to vyapari keeps exact 2-decimal paisa amounts (O1 blocked).
            labourPaisa = nominalLabour
            totalReceivable = gross + commissionPaisa + mandiShulkPaisa + labourPaisa
        } else {
            val raw = gross + commissionPaisa + nominalLabour
            val rounded = roundUpToRupee(raw)
            totalReceivable = rounded.roundedPaisa
            labourPaisa = nominalLabour + rounded.diffPaisa
        }

        val advancePaisa = if (ledger != null && advanceReceived == unparsedHeader?.advance) {
            ledger.receivedPaisa
        } else {
            MandiMathEngine.parseRupeesToPaisa(advanceReceived.ifBlank { "0" })
        }
        val balanceDue = (totalReceivable - advancePaisa).coerceAtLeast(0L)

        return SellAggregateResult(
            totalBags = totalBags,
            totalWeightGrams = totalWeight,
            grossPaisa = gross,
            commissionPaisa = commissionPaisa,
            labourPaisa = labourPaisa,
            mandiShulkPaisa = mandiShulkPaisa,
            krishakCessPaisa = krishakCessPaisa,
            tulakPaisa = tulakPaisa,
            totalReceivablePaisa = totalReceivable,
            advanceReceivedPaisa = advancePaisa,
            balanceDuePaisa = balanceDue,
            lots = calculatedLots,
        )
    }

    val buyerNameValidation: ValidationResult
        get() = MandiValidators.validateBuyerName(buyerName, partyKind == SellPartyKind.MERCHANT)

    val phoneValidation: ValidationResult
        get() = MandiValidators.validatePhone(phone, isRequired = true)

    val villageValidation: ValidationResult
        get() = if (MandiValidators.sanitizeVillage(village).isBlank()) {
            ValidationResult.Invalid("गाँव / शहर का नाम दर्ज करें")
        } else {
            ValidationResult.Valid
        }

    val gstinValidation: ValidationResult
        get() = MandiValidators.validateGstin(
            gstin = gstin,
            isRequired = (billMode == BillMode.BILL_OF_SUPPLY && partyKind == SellPartyKind.MERCHANT)
        )

    val stateCodeValidation: ValidationResult
        get() = MandiValidators.validateStateCode(
            stateCode = stateCode,
            isRequired = (billMode == BillMode.BILL_OF_SUPPLY && partyKind == SellPartyKind.MERCHANT)
        )

    /** All Sell modes allow decimal rates up to 2 decimal places (Normal, Khaate, Customer, and Vyapari BoS). */
    val allowDecimalRate: Boolean
        get() = true

    fun advanceReceivedError(): String? {
        val raw = advanceReceived.trim()
        if (raw.isEmpty()) return null
        if (unparsedLedger != null && advanceReceived == unparsedHeader?.advance) return null
        val paisa = MandiMathEngine.parseRupeesToPaisa(raw)
        return if (raw.contains('.') || paisa % 100L != 0L) {
            "अग्रिम राशि पूरे रुपये में दर्ज करें"
        } else null
    }

    fun validateLots(): List<SellLotValidation> = lots.map { it.validate(allowDecimalRate = allowDecimalRate) }

    fun validationReason(
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): String? {
        if (isKhaate) return khaateValidationReason()
        parchiDateError(clock, timeZone)?.let { return it }
        val nameErr = buyerNameValidation.errorOrNull
        if (nameErr != null) return nameErr

        val phoneErr = phoneValidation.errorOrNull
        if (phoneErr != null) return phoneErr

        val villageErr = villageValidation.errorOrNull
        if (villageErr != null) return villageErr

        if (billMode == BillMode.BILL_OF_SUPPLY && partyKind == SellPartyKind.MERCHANT) {
            val gstinErr = gstinValidation.errorOrNull
            if (gstinErr != null) return gstinErr

            val stateErr = stateCodeValidation.errorOrNull
            if (stateErr != null) return stateErr
        }

        val lotsVal = validateLots()
        val firstInvalidIdx = lotsVal.indexOfFirst { !it.isValid }
        if (firstInvalidIdx != -1) {
            val err = lotsVal[firstInvalidIdx]
            return "फसल #${firstInvalidIdx + 1}: ${err.bagsError ?: err.weightError ?: err.extraError ?: err.rateError ?: "विवरण सही करें"}"
        }

        val preview = aggregatePreview()
        if (preview.grossPaisa <= 0) return "कम से कम 1 फसल का वजन और भाव दर्ज करें"

        advanceReceivedError()?.let { return it }
        cashDayError(clock, timeZone)?.let { return it }
        return null
    }

    private fun khaateValidationReason(): String? {
        val lotsVal = validateLots()
        val firstInvalidIdx = lotsVal.indexOfFirst { !it.isValid }
        if (firstInvalidIdx != -1) {
            val err = lotsVal[firstInvalidIdx]
            return "फसल #${firstInvalidIdx + 1}: ${err.bagsError ?: err.weightError ?: err.extraError ?: err.rateError ?: "विवरण सही करें"}"
        }
        if (aggregatePreview().grossPaisa <= 0) return "कम से कम 1 फसल का वजन और भाव दर्ज करें"
        return null
    }

    fun canSave(
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Boolean = validationReason(clock, timeZone) == null

    fun toSellEntry(
        existingId: String? = null,
        shopId: String = "shop-default",
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): SellEntry {
        val preview = aggregatePreview()
        val nowInstant = clock.now()
        val now = nowInstant.toEpochMilliseconds()
        val parchiTime = ParchiDate.parchiTimestamp(parchiDateOn(clock, timeZone), nowInstant, timeZone)
        val lotsJson = Json.encodeToString(preview.lots)

        val firstLot = preview.lots.firstOrNull()
        val singleBags = preview.totalBags
        val singleWeightPerBag = if (preview.totalBags > 0) preview.totalWeightGrams / preview.totalBags else 50_000L
        val effectiveRate = if (preview.lots.size == 1 && firstLot != null) {
            firstLot.ratePaisaPerQuintal
        } else if (preview.totalWeightGrams > 0) {
            (preview.grossPaisa * 100_000L) / preview.totalWeightGrams
        } else {
            firstLot?.ratePaisaPerQuintal ?: 0L
        }

        val cleanVillage = if (isKhaate) "" else MandiValidators.sanitizeVillage(village)
        val combinedRemarks = buildString {
            if (cleanVillage.isNotBlank()) append("गाँव: $cleanVillage | ")
            append("DATA: $lotsJson")
        }

        return SellEntry(
            id = existingId ?: "sell-${IdGenerator.newId()}",
            shopId = shopId,
            buyerId = if (isKhaate) Khaate.partyId(shopId) else selectedBuyerId ?: buyerName.trim(),
            commodityId = if (preview.lots.size > 1) "विविध जिंस" else (firstLot?.cropName ?: "गेहूं"),
            entryDate = originalEntryDate ?: parchiTime,
            billMode = if (isKhaate) BillMode.NORMAL else billMode,
            partyKind = partyKind,
            gstin = if (!isKhaate && billMode == BillMode.BILL_OF_SUPPLY) gstin.trim().uppercase() else null,
            bagsCount = singleBags,
            weightPerBagGrams = singleWeightPerBag,
            totalWeightGrams = preview.totalWeightGrams,
            ratePaisaPerQuintal = effectiveRate,
            aratBps = if (isKhaate) 0L else MandiMathEngine.parsePercentToBasisPoints(commissionPercent.ifBlank { "0" }),
            tulakPaisa = preview.tulakPaisa,
            grossPaisa = preview.grossPaisa,
            aratPaisa = preview.commissionPaisa,
            mandiShulkPaisa = preview.mandiShulkPaisa + preview.krishakCessPaisa,
            totalReceivablePaisa = preview.totalReceivablePaisa,
            receivedPaisa = preview.advanceReceivedPaisa,
            balanceDuePaisa = preview.balanceDuePaisa,
            vehicleNumber = if (isKhaate) null else phone.trim().ifBlank { null },
            invoiceNumber = if (!isKhaate && billMode == BillMode.BILL_OF_SUPPLY) {
                "BOS-${(now % 100000).toString().padStart(5, '0')}"
            } else {
                null
            },
            remarks = combinedRemarks,
            createdAt = now,
            updatedAt = now,
            revision = 1L,
            isKhaate = isKhaate,
        ).let { built -> if (ledgerLotsUntouched()) keepUnparsedLedger(built) else built }
    }

    private fun lotFingerprint(): List<String> = lots.map { lot ->
        listOf(lot.cropName, lot.bags, lot.weightPerBagKg, lot.extraWeightKg, lot.ratePerQuintal).joinToString("\u0000")
    }

    private fun ledgerLotsUntouched(): Boolean {
        val fingerprint = unparsedLotFingerprint ?: return false
        return unparsedLedger != null && fingerprint == lotFingerprint()
    }

    /**
     * The flat fallback lot is only for display. Until a lot field changes, saving keeps the ledger lot line
     * and its saved lot detail. Header edits (village, rates, advance) are already in [built].
     */
    private fun keepUnparsedLedger(built: SellEntry): SellEntry {
        val ledger = unparsedLedger ?: return built
        return built.copy(
            commodityId = ledger.commodityId,
            weightPerBagGrams = ledger.weightPerBagGrams,
            ratePaisaPerQuintal = ledger.ratePaisaPerQuintal,
            remarks = headerOverLedgerRemarks(built.remarks, ledger.remarks),
        )
    }

    fun populateFrom(entry: SellEntry) {
        originalEntryDate = entry.entryDate
        fillFrom(entry)
        khaateOwnByCrop = if (entry.isKhaate) {
            lots.map { it.toCropLot() }.groupBy { it.cropName.trim().ifBlank { "गेहूं" }.lowercase() }
                .mapValues { (_, l) -> l.sumOf { it.totalWeightGrams } }
        } else emptyMap()
    }

    private fun fillFrom(entry: SellEntry) {
        isKhaate = entry.isKhaate
        selectedBuyerId = entry.buyerId
        buyerName = entry.buyerId
        phone = entry.vehicleNumber ?: ""
        partyKind = entry.partyKind
        billMode = entry.billMode
        gstin = entry.gstin ?: ""
        commissionPercent = if (entry.aratBps > 0) MandiMathEngine.paisaToInputString(entry.aratBps) else "0"

        val slip = sellSlipAmounts(entry)
        if (slip.labourPaisa > 0L && entry.totalWeightGrams > 0L) {
            val rate = (slip.labourPaisa * MandiMathEngine.GRAMS_PER_QUINTAL) / entry.totalWeightGrams
            labourPerQuintal = MandiMathEngine.paisaToInputString(rate)
        }

        val rem = entry.remarks
        if (rem != null) {
            extractVillage(rem)?.let { village = it }
        }
        if (entry.receivedPaisa > 0L) {
            advanceReceived = MandiMathEngine.paisaToRupeesString(entry.receivedPaisa)
        }

        lots.clear()
        val savedLots = ReceiptLotParser.readSell(rem, entry.grossPaisa, entry.totalWeightGrams).lots

        if (savedLots.isNotEmpty()) {
            unparsedLedger = null
            unparsedLotFingerprint = null
            savedLots.forEach { lot ->
                lots.add(
                    SellLotItemState(
                        id = lot.id,
                        initialCropName = lot.cropName,
                        initialBags = if (lot.bags > 0) lot.bags.toString() else "",
                        initialWeightPerBagKg = if (lot.weightPerBagGrams > 0) MandiMathEngine.paisaToInputString(lot.weightPerBagGrams / 10) else "50",
                        initialExtraWeightKg = if (lot.extraWeightGrams > 0) (lot.extraWeightGrams / 1000.0).toString() else "",
                        initialRatePerQuintal = if (lot.ratePaisaPerQuintal > 0) MandiMathEngine.paisaToInputString(lot.ratePaisaPerQuintal) else "",
                    )
                )
            }
        } else {
            lots.add(
                SellLotItemState(
                    initialCropName = entry.commodityId,
                    initialBags = if (entry.bagsCount > 0) entry.bagsCount.toString() else "",
                    initialWeightPerBagKg = if (entry.weightPerBagGrams > 0) MandiMathEngine.paisaToInputString(entry.weightPerBagGrams / 10) else "50",
                    initialRatePerQuintal = if (entry.ratePaisaPerQuintal > 0) MandiMathEngine.paisaToInputString(entry.ratePaisaPerQuintal) else "",
                )
            )
            unparsedLedger = entry
            unparsedLotFingerprint = lotFingerprint()
            unparsedHeader = UnparsedHeader(commissionPercent, labourPerQuintal, advanceReceived)
        }
    }

    fun hasUnsavedChanges(
        originalEntry: SellEntry? = null,
        prefilledParty: com.appwork.mandisamiti.domain.model.Party? = null
    ): Boolean {
        if (originalEntry == null) {
            val basePhone = prefilledParty?.phone.orEmpty().filter { it.isDigit() }.take(10)
            val baseVillage = MandiValidators.sanitizeVillage(prefilledParty?.village.orEmpty())
            val baseGstin = prefilledParty?.gstin.orEmpty().trim().uppercase()
            val partyChanged = if (prefilledParty != null) {
                buyerName != prefilledParty.name ||
                    phone != basePhone ||
                    MandiValidators.sanitizeVillage(village) != baseVillage ||
                    gstin.trim().uppercase() != baseGstin
            } else {
                buyerName.isNotBlank() || phone.isNotBlank() || village.isNotBlank() || gstin.isNotBlank()
            }
            return partyChanged ||
                parchiDatePick != null ||
                advanceReceived.isNotBlank() ||
                invoiceDate.isNotBlank() ||
                lots.any { it.bags.isNotBlank() || it.ratePerQuintal.isNotBlank() || (it.weightPerBagKg.isNotBlank() && it.weightPerBagKg != "50") || it.extraWeightKg.isNotBlank() || it.cropName != "गेहूं" }
        }
        val headerChanged = buyerName != originalEntry.buyerId ||
            phone != (originalEntry.vehicleNumber ?: "")
        if (ledgerLotsUntouched()) {
            val now = aggregatePreview()
            return headerChanged ||
                village != extractVillage(originalEntry.remarks).orEmpty() ||
                now.totalReceivablePaisa != originalEntry.totalReceivablePaisa ||
                now.advanceReceivedPaisa != originalEntry.receivedPaisa
        }
        return headerChanged || aggregatePreview().grossPaisa != originalEntry.grossPaisa
    }
}

fun extractVillage(remarks: String?): String? {
    if (remarks == null || !remarks.contains("गाँव: ")) return null
    return remarks.substringAfter("गाँव: ").substringBefore(" |").trim().ifBlank { null }
}
