package com.appwork.mandisamiti.ui.buy

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.appwork.mandisamiti.domain.id.IdGenerator
import com.appwork.mandisamiti.domain.math.BuyMathResult
import com.appwork.mandisamiti.domain.math.BuySellMath
import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.model.BuyCropLot
import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.Khaate
import com.appwork.mandisamiti.domain.model.LendSettlement
import com.appwork.mandisamiti.ui.ledger.repayPreview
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

class BuyLotItemState(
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
    /** Lab slip mode: effective rate = round((lab / base) * basePrice), bags and weights stay active. */
    var labMode by mutableStateOf(false)
    var labValueQuintals by mutableStateOf("")
    var baseValueQuintals by mutableStateOf("")

    fun calculateLot(): BuyCropLot {
        val b = bags.toLongOrNull() ?: 0L
        val wGrams = MandiMathEngine.parseKgToGrams(weightPerBagKg.ifBlank { "0" })
        val extraGrams = MandiMathEngine.parseKgToGrams(extraWeightKg.ifBlank { "0" })
        val ratePaisa = MandiMathEngine.parseRupeesToPaisa(ratePerQuintal.ifBlank { "0" })
        if (labMode) {
            return BuyCropLot.create(
                id = id,
                cropName = cropName.ifBlank { "गेहूं" },
                bags = b,
                weightPerBagGrams = wGrams,
                extraWeightGrams = extraGrams,
                ratePaisaPerQuintal = ratePaisa,
                labValueBps = MandiMathEngine.parsePercentToBasisPoints(labValueQuintals.ifBlank { "0" }),
                baseValueBps = MandiMathEngine.parsePercentToBasisPoints(baseValueQuintals.ifBlank { "0" }),
                baseRatePaisaPerQuintal = ratePaisa,
            )
        }
        return BuyCropLot.create(
            id = id,
            cropName = cropName.ifBlank { "गेहूं" },
            bags = b,
            weightPerBagGrams = wGrams,
            extraWeightGrams = extraGrams,
            ratePaisaPerQuintal = ratePaisa
        )
    }

    fun validate(): LotValidation {
        val bagsVal = MandiValidators.validatePositiveNumber(bags, "बोरी संख्या")
        val weightVal = MandiValidators.validatePositiveNumber(weightPerBagKg, "वजन/बोरी")
        val rateVal = MandiValidators.validatePositiveNumber(ratePerQuintal, "भाव")
        val extraVal = MandiValidators.validateNonNegativeNumber(extraWeightKg, "अतिरिक्त वजन")
        val bagGrams = MandiMathEngine.parseKgToGrams(weightPerBagKg.ifBlank { "0" })
        val extraGrams = MandiMathEngine.parseKgToGrams(extraWeightKg.ifBlank { "0" })
        val ratePaisa = MandiMathEngine.parseRupeesToPaisa(ratePerQuintal.ifBlank { "0" })
        val bagsError = bagsVal.errorOrNull
            ?: if ((bags.toLongOrNull() ?: 0L) > MAX_BAGS) "बोरी संख्या अधिकतम $MAX_BAGS" else null
        val weightError = weightVal.errorOrNull
            ?: if (bagGrams % 10L != 0L || bagGrams > MAX_BAG_WEIGHT_KG * 1000L + 990L) "वजन/बोरी 2 दशमलव तक, अधिकतम $MAX_BAG_WEIGHT_KG.99" else null
        val rateError = rateVal.errorOrNull
            ?: if (ratePaisa % 100L != 0L || ratePaisa > MAX_RATE_RUPEES * 100L) "भाव पूरे रुपये में, अधिकतम $MAX_RATE_RUPEES" else null
        val extraError = extraVal.errorOrNull
            ?: if (bagGrams > 0L && extraGrams >= bagGrams) "अतिरिक्त वजन बोरी के वजन से कम होना चाहिए" else null
        val labErr = if (labMode) MandiValidators.validatePositiveNumber(labValueQuintals, "लैब वैल्यू").errorOrNull else null
        val baseErr = if (labMode) MandiValidators.validatePositiveNumber(baseValueQuintals, "बेस वैल्यू").errorOrNull else null
        return LotValidation(
            bagsError = bagsError,
            weightError = weightError,
            rateError = rateError,
            extraError = extraError,
            labError = labErr,
            baseError = baseErr,
            isValid = bagsError == null && weightError == null && rateError == null && extraError == null && labErr == null && baseErr == null
        )
    }
}

const val MAX_BAGS = 9_999L
const val MAX_BAG_WEIGHT_KG = 999L
const val MAX_RATE_RUPEES = 100_000L

data class LotValidation(
    val bagsError: String?,
    val weightError: String?,
    val rateError: String?,
    val extraError: String?,
    val isValid: Boolean,
    val labError: String? = null,
    val baseError: String? = null,
)

data class AggregatedBuyPreview(
    val lotsCalculations: List<Pair<BuyLotItemState, BuyCropLot>>,
    val totalBags: Long,
    val totalWeightGrams: Long,
    val totalGrossPaisa: Long,
    val commissionPaisa: Long,
    val labourPaisa: Long,
    val advancePaidPaisa: Long,
    val netPayablePaisa: Long,
    val loanCutPaisa: Long = 0L
) {
    /** Still to hand over after the advance and the loan cut. */
    val payoutPaisa: Long get() = netPayablePaisa - advancePaidPaisa - loanCutPaisa
}

class BuyEntryFormState(
    tradeSettings: TradeSettings? = null,
    needsSixR: Boolean = false,
) {
    /** Spare crop booked to the hidden khaate party: no party, commission, labour or payment. */
    var isKhaate by mutableStateOf(false)
    var needsSixR by mutableStateOf(needsSixR)
    var farmerName by mutableStateOf("")
    var selectedFarmerId: String? by mutableStateOf(null)
    var phone by mutableStateOf("")
    // Raw text while typing so spaces survive; sanitizeVillage runs on validate/save.
    var village by mutableStateOf("")

    val lots = mutableStateListOf<BuyLotItemState>()

    /** Set when remarks lots failed validation. Cleared once a lot field changes. */
    private var unparsedLedger: BuyEntry? = null
    private var unparsedHeader: UnparsedHeader? = null
    private var unparsedLotFingerprint: List<String>? = null

    var commissionPercent by mutableStateOf(
        tradeSettings?.let { MandiMathEngine.paisaToInputString(it.farmerCommissionBps) } ?: "0.7"
    )
    var labourPerBag by mutableStateOf(
        tradeSettings?.let { MandiMathEngine.paisaToRupeesString(it.defaultLabourPaisa) } ?: "10"
    )
    var advancePaid by mutableStateOf("") // Optional, default blank
    var showRateOutlierConfirmation by mutableStateOf(false)

    // Loan section: the caller sets the person's open money loan; the cut is typed in whole rupees.
    var loanLendId: String? by mutableStateOf(null)
        private set
    var loanPrincipalPaisa by mutableStateOf(0L)
        private set
    var loanInterestDuePaisa by mutableStateOf(0L)
        private set
    var hasPesgi by mutableStateOf(false)
        private set
    var loanCut by mutableStateOf("")

    var depositPaisa by mutableStateOf(0L)
        private set

    /** Picked parchi date. Null means आज, resolved against the clock at save time. */
    var parchiDatePick: LocalDate? by mutableStateOf(null)
        private set

    /** Which day the cash of an old-dated parchi belongs to. Nothing is preselected. */
    var cashDay: CashDay? by mutableStateOf(null)
        private set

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
        return isOld && MandiMathEngine.parseRupeesToPaisa(advancePaid.ifBlank { "0" }) > 0L
    }

    /** Changing the date clears the cash-day choice and any typed loan cut. */
    fun setParchiDate(date: LocalDate?) {
        parchiDatePick = date
        cashDay = null
        loanCut = ""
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

    fun setDeposit(paisa: Long) {
        depositPaisa = paisa
    }

    fun setLoan(lendId: String?, principalPaisa: Long, interestDuePaisa: Long, pesgi: Boolean = false) {
        loanLendId = lendId
        loanPrincipalPaisa = principalPaisa
        loanInterestDuePaisa = interestDuePaisa
        hasPesgi = pesgi
        loanCut = ""
    }

    /** True when a later repayment on this farmer's loans turns the loan cut off for this parchi date. */
    var loanCutIsBlocked by mutableStateOf(false)
        private set

    fun setLoanCutBlocked(blocked: Boolean) {
        loanCutIsBlocked = blocked
    }

    fun loanCutPaisa(): Long =
        if (isKhaate || loanCutIsBlocked) 0L else (loanCut.toLongOrNull() ?: 0L) * 100L

    /** Interest first, then principal, as in RepayLoanDialog. */
    fun loanCutSplit() = repayPreview(loanCutPaisa(), loanInterestDuePaisa, loanPrincipalPaisa)

    fun loanCutError(): String? {
        val cut = loanCutPaisa()
        if (cut == 0L) return null
        if (loanPrincipalPaisa + loanInterestDuePaisa == 0L && loanLendId == null) return "इस पार्टी का कोई उधार नहीं है"
        if (cut > loanPrincipalPaisa + loanInterestDuePaisa) return "कटौती बकाया उधार से अधिक है"
        return null
    }

    /** The settlement saved with the slip, or null when no cut was entered. */
    fun buildLoanCut(shopId: String, now: Long): LendSettlement? {
        val cut = loanCutPaisa()
        val lendId = loanLendId
        if (cut <= 0L || lendId == null) return null
        val split = loanCutSplit()
        return LendSettlement(
            id = IdGenerator.newId(), shopId = shopId, lendId = lendId, settledAt = now,
            amountPaisa = split.interestPaisa + split.principalPaisa,
            createdAt = now, updatedAt = now,
            principalPaisa = split.principalPaisa, interestPaisa = split.interestPaisa,
            calculatedInterestPaisa = loanInterestDuePaisa,
        )
    }

    fun applySettings(settings: TradeSettings) {
        commissionPercent = MandiMathEngine.paisaToInputString(settings.farmerCommissionBps)
        labourPerBag = MandiMathEngine.paisaToRupeesString(settings.defaultLabourPaisa)
    }

    fun hasRateOutlier(): Boolean {
        return lots.any { lot ->
            val ratePaisa = MandiMathEngine.parseRupeesToPaisa(lot.ratePerQuintal.ifBlank { "0" })
            ratePaisa > 0L && MandiValidators.isRateOutlier(ratePaisa)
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

    init {
        if (lots.isEmpty()) {
            lots.add(BuyLotItemState())
        }
    }

    // Single-lot legacy accessors for backwards compatibility
    var bags: String
        get() = ensureLot().bags
        set(value) { ensureLot().bags = value.filter { it.isDigit() } }

    var weightPerBagKg: String
        get() = ensureLot().weightPerBagKg
        set(value) { ensureLot().weightPerBagKg = value }

    var extraWeightKg: String
        get() = ensureLot().extraWeightKg
        set(value) { ensureLot().extraWeightKg = value }

    var ratePerQuintal: String
        get() = ensureLot().ratePerQuintal
        set(value) { ensureLot().ratePerQuintal = value }

    private fun ensureLot(): BuyLotItemState {
        if (lots.isEmpty()) {
            lots.add(BuyLotItemState())
        }
        return lots[0]
    }

    fun addLot(cropName: String = "गेहूं") {
        if (lots.size >= ReceiptLotParser.MAX_LOTS) return
        lots.add(BuyLotItemState(initialCropName = cropName, initialWeightPerBagKg = "50"))
    }

    fun removeLot(index: Int) {
        if (lots.size > 1 && index in lots.indices) {
            lots.removeAt(index)
        }
    }

    fun updatePhone(input: String) {
        // Indian phone numbers: max 10 digits
        phone = input.filter { it.isDigit() }.take(10)
    }

    fun aggregatePreview(): AggregatedBuyPreview {
        val lotResults = lots.map { it to it.calculateLot() }
        // Untouched unparsed lots: the ledger totals are the truth, the flat lot is only for display.
        val ledger = unparsedLedger?.takeIf { ledgerLotsUntouched() }
        val totalBags = ledger?.bagsCount ?: lotResults.sumOf { it.second.bags }
        val totalWeight = ledger?.totalWeightGrams ?: lotResults.sumOf { it.second.totalWeightGrams }
        val totalGross = ledger?.grossPaisa ?: lotResults.sumOf { it.second.grossPaisa }

        if (isKhaate) {
            return AggregatedBuyPreview(
                lotsCalculations = lotResults,
                totalBags = totalBags,
                totalWeightGrams = totalWeight,
                totalGrossPaisa = totalGross,
                commissionPaisa = 0L,
                labourPaisa = 0L,
                advancePaidPaisa = 0L,
                netPayablePaisa = totalGross,
            )
        }

        val commBps = MandiMathEngine.parsePercentToBasisPoints(commissionPercent.ifBlank { "0" })
        val labourPaisaPerBag = MandiMathEngine.parseRupeesToPaisa(labourPerBag.ifBlank { "0" })
        val advancePaisa = if (ledger != null && advancePaid == unparsedHeader?.advance) {
            ledger.advancePaidPaisa
        } else {
            MandiMathEngine.parseRupeesToPaisa(advancePaid.ifBlank { "0" })
        }

        // Same rates as saved: keep the saved charges, so an old rounding is not rewritten.
        if (ledger != null && unparsedHeader?.sameRates(commissionPercent, labourPerBag) == true) {
            return AggregatedBuyPreview(
                lotsCalculations = lotResults,
                totalBags = totalBags,
                totalWeightGrams = totalWeight,
                totalGrossPaisa = totalGross,
                commissionPaisa = ledger.commissionPaisa,
                labourPaisa = ledger.labourPaisa,
                advancePaidPaisa = advancePaisa,
                netPayablePaisa = ledger.netPayablePaisa,
                loanCutPaisa = loanCutPaisa()
            )
        }

        // Sheet Rule 2: Extra loose weight > 20kg adds 1 billed bag for labour (labour-half-unit-rule)
        val totalExtraGrams = ledger?.extraWeightGrams ?: lotResults.sumOf { it.second.extraWeightGrams }
        // A saved multi-lot row keeps only the first lot's loose weight, so take its billed bags from the saved labour.
        val billedBags = ledger?.takeIf { it.labourPerBagPaisa > 0L }?.let { it.labourPaisa / it.labourPerBagPaisa }
            ?: (totalBags + if (totalExtraGrams > BuySellMath.EXTRA_BAG_THRESHOLD_GRAMS) 1L else 0L)
        val labourPaisa = billedBags * labourPaisaPerBag

        // Sheet Rule 3 & 4: Final rounded to nearest Rs 10, commission absorbs rounding
        val commRaw = MandiMathEngine.percentageOf(totalGross, commBps)
        val unroundedFinal = totalGross - labourPaisa - commRaw
        var roundedFinal = ((unroundedFinal + 500L) / 1000L) * 1000L
        // Rounding up must never turn commission negative (blank or 0% rate): round down instead.
        if (totalGross - labourPaisa - roundedFinal < 0L) roundedFinal = (unroundedFinal / 1000L) * 1000L
        val commissionPaisa = totalGross - labourPaisa - roundedFinal
        // Net is the commodity value only (Vivek's sheet, 2026-11-01). Advance is money already paid, tracked in paid.
        val netPayable = roundedFinal

        return AggregatedBuyPreview(
            lotsCalculations = lotResults,
            totalBags = totalBags,
            totalWeightGrams = totalWeight,
            totalGrossPaisa = totalGross,
            commissionPaisa = commissionPaisa,
            labourPaisa = labourPaisa,
            advancePaidPaisa = advancePaisa,
            netPayablePaisa = netPayable,
            loanCutPaisa = loanCutPaisa()
        )
    }

    fun preview(): BuyMathResult {
        val agg = aggregatePreview()
        return BuyMathResult(
            totalWeightGrams = agg.totalWeightGrams,
            grossPaisa = agg.totalGrossPaisa,
            commissionPaisa = agg.commissionPaisa,
            labourPaisa = agg.labourPaisa,
            netPayablePaisa = agg.netPayablePaisa
        )
    }

    fun validateFarmerName(): ValidationResult = MandiValidators.validateFarmerName(farmerName)
    fun validatePhone(): ValidationResult = MandiValidators.validatePhone(phone, isRequired = true)
    fun validateVillage(): ValidationResult =
        if (MandiValidators.sanitizeVillage(village).isBlank()) ValidationResult.Invalid("गाँव का नाम दर्ज करें") else ValidationResult.Valid
    fun validateLots(): List<LotValidation> = lots.map { it.validate() }

    fun advancePaidError(): String? {
        val raw = advancePaid.trim()
        if (raw.isEmpty()) return null
        if (unparsedLedger != null && advancePaid == unparsedHeader?.advance) return null
        val paisa = MandiMathEngine.parseRupeesToPaisa(raw)
        return if (raw.contains('.') || paisa % 100L != 0L) {
            "अग्रिम राशि पूरे रुपये में दर्ज करें"
        } else null
    }

    fun canSave(
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Boolean {
        if (!isKhaate) {
            if (!validateFarmerName().isValid) return false
            if (!validatePhone().isValid) return false
            if (!validateVillage().isValid) return false
        }
        val lotsVal = validateLots()
        if (lotsVal.isEmpty() || lotsVal.any { !it.isValid }) return false
        val agg = aggregatePreview()
        if (agg.totalGrossPaisa <= 0) return false
        if (agg.payoutPaisa < 0) return false
        if (loanCutError() != null) return false
        if (advancePaidError() != null) return false
        if (parchiDateError(clock, timeZone) != null) return false
        if (cashDayError(clock, timeZone) != null) return false
        return true
    }

    fun validationReason(
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): String? {
        parchiDateError(clock, timeZone)?.let { return it }
        if (!isKhaate) {
            val nameVal = validateFarmerName()
            if (!nameVal.isValid) return nameVal.errorOrNull
            val phoneVal = validatePhone()
            if (!phoneVal.isValid) return phoneVal.errorOrNull
            val villageVal = validateVillage()
            if (!villageVal.isValid) return villageVal.errorOrNull
        }
        val lotsVal = validateLots()
        val firstInvalidIdx = lotsVal.indexOfFirst { !it.isValid }
        if (firstInvalidIdx != -1) {
            val err = lotsVal[firstInvalidIdx]
            return "फसल #${firstInvalidIdx + 1}: ${err.bagsError ?: err.weightError ?: err.extraError ?: err.rateError ?: "विवरण सही करें"}"
        }
        val agg = aggregatePreview()
        if (agg.totalGrossPaisa <= 0) return "कुल राशि शून्य से अधिक होनी चाहिए"
        loanCutError()?.let { return it }
        advancePaidError()?.let { return it }
        cashDayError(clock, timeZone)?.let { return it }
        if (agg.payoutPaisa < 0) return "चेतावनी: पेशगी और उधार कटौती कुल हिसाब से अधिक है"
        return null
    }

    fun toBuyEntry(
        shopId: String,
        existingId: String? = null,
        existingEntry: BuyEntry? = null,
        clock: Clock = Clock.System,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): BuyEntry {
        val agg = aggregatePreview()
        val nowInstant = clock.now()
        val now = nowInstant.toEpochMilliseconds()
        val commBps = if (isKhaate) 0L else MandiMathEngine.parsePercentToBasisPoints(commissionPercent.ifBlank { "0" })
        val labourPaisaPerBag = if (isKhaate) 0L else MandiMathEngine.parseRupeesToPaisa(labourPerBag.ifBlank { "0" })
        val advancePaisa = agg.advancePaidPaisa
        val primaryLot = lots.firstOrNull()?.calculateLot()

        // Build lots domain list
        val domainLots = lots.map { it.calculateLot() }
        val lotsJson = Json.encodeToString(domainLots)
        val cleanVillage = if (isKhaate) "" else MandiValidators.sanitizeVillage(village)
        val cutPaisa = if (agg.loanCutPaisa > 0) agg.loanCutPaisa else extractLoanCut(existingEntry?.remarks)
        val combinedRemarks = buildString {
            if (cleanVillage.isNotBlank()) append("गाँव: $cleanVillage | ")
            if (cutPaisa > 0) append("उधार कटौती: $cutPaisa | ")
            append("DATA: $lotsJson")
        }

        return BuyEntry(
            id = existingId ?: existingEntry?.id ?: IdGenerator.newId(),
            shopId = shopId,
            farmerId = if (isKhaate) Khaate.partyId(shopId) else selectedFarmerId ?: farmerName.trim().ifBlank { "अज्ञात किसान" },
            commodityId = lots.firstOrNull()?.cropName ?: "गेहूं",
            entryDate = existingEntry?.entryDate
                ?: ParchiDate.parchiTimestamp(parchiDateOn(clock, timeZone), nowInstant, timeZone),
            bagsCount = agg.totalBags,
            weightPerBagGrams = primaryLot?.weightPerBagGrams ?: 50_000L,
            extraWeightGrams = primaryLot?.extraWeightGrams ?: 0L,
            totalWeightGrams = agg.totalWeightGrams,
            ratePaisaPerQuintal = primaryLot?.ratePaisaPerQuintal ?: 0L,
            commissionBps = commBps,
            labourPerBagPaisa = labourPaisaPerBag,
            advancePaidPaisa = advancePaisa,
            grossPaisa = agg.totalGrossPaisa,
            commissionPaisa = agg.commissionPaisa,
            labourPaisa = agg.labourPaisa,
            netPayablePaisa = agg.netPayablePaisa,
            paidPaisa = advancePaisa + agg.loanCutPaisa,
            vehicleNumber = if (isKhaate) null else phone.ifBlank { null },
            slipNumber = existingEntry?.slipNumber,
            remarks = combinedRemarks,
            createdAt = existingEntry?.createdAt ?: now,
            updatedAt = now,
            revision = (existingEntry?.revision ?: 0L) + 1L,
            isVoid = false,
            voidReason = null,
            syncStatus = 0L,
            isKhaate = isKhaate,
        ).let { built -> if (ledgerLotsUntouched()) keepUnparsedLedger(built) else built }
    }

    private fun lotFingerprint(): List<String> = lots.map { lot ->
        listOf(
            lot.cropName, lot.bags, lot.weightPerBagKg, lot.extraWeightKg, lot.ratePerQuintal,
            lot.labMode.toString(), lot.labValueQuintals, lot.baseValueQuintals,
        ).joinToString("\u0000")
    }

    private fun ledgerLotsUntouched(): Boolean {
        val fingerprint = unparsedLotFingerprint ?: return false
        return unparsedLedger != null && fingerprint == lotFingerprint()
    }

    /**
     * The flat fallback lot is only for display. Until a lot field changes, saving keeps the ledger lot line
     * and its saved lot detail. Header edits (village, rates, advance) are already in [built].
     */
    private fun keepUnparsedLedger(built: BuyEntry): BuyEntry {
        val ledger = unparsedLedger ?: return built
        return built.copy(
            commodityId = ledger.commodityId,
            bagsCount = ledger.bagsCount,
            weightPerBagGrams = ledger.weightPerBagGrams,
            extraWeightGrams = ledger.extraWeightGrams,
            ratePaisaPerQuintal = ledger.ratePaisaPerQuintal,
            // Apply only what changed, so money paid after the slip was made is not lost.
            paidPaisa = ledger.paidPaisa + (built.advancePaidPaisa - ledger.advancePaidPaisa) +
                (extractLoanCut(built.remarks) - extractLoanCut(ledger.remarks)),
            remarks = headerOverLedgerRemarks(built.remarks, ledger.remarks),
        )
    }

    fun populateFrom(entry: BuyEntry) {
        isKhaate = entry.isKhaate
        if (entry.isKhaate) needsSixR = false
        selectedFarmerId = entry.farmerId
        farmerName = entry.farmerId
        phone = entry.vehicleNumber ?: ""
        commissionPercent = if (entry.commissionBps > 0) MandiMathEngine.paisaToInputString(entry.commissionBps) else "0"
        labourPerBag = if (entry.labourPerBagPaisa > 0) MandiMathEngine.paisaToRupeesString(entry.labourPerBagPaisa) else "0"
        advancePaid = if (entry.advancePaidPaisa > 0) MandiMathEngine.paisaToInputString(entry.advancePaidPaisa) else ""

        // Village stays. Lots are used only when they match the ledger gross and weight.
        entry.remarks?.let { rem -> extractVillage(rem)?.let { village = it } }
        val parsedLots = ReceiptLotParser.readBuy(entry.remarks, entry.grossPaisa, entry.totalWeightGrams).lots
        if (parsedLots.isNotEmpty()) {
            unparsedLedger = null
            unparsedLotFingerprint = null
            lots.clear()
            parsedLots.forEach { lot ->
                lots.add(
                    BuyLotItemState(
                        id = lot.id,
                        initialCropName = lot.cropName,
                        initialBags = if (lot.bags > 0) lot.bags.toString() else "",
                        initialWeightPerBagKg = if (lot.weightPerBagGrams > 0) MandiMathEngine.paisaToInputString(lot.weightPerBagGrams / 10) else "50",
                        initialExtraWeightKg = if (lot.extraWeightGrams > 0) (lot.extraWeightGrams / 1000.0).toString() else "",
                        initialRatePerQuintal = when {
                            lot.baseRatePaisaPerQuintal > 0L -> MandiMathEngine.paisaToInputString(lot.baseRatePaisaPerQuintal)
                            lot.ratePaisaPerQuintal > 0L -> MandiMathEngine.paisaToInputString(lot.ratePaisaPerQuintal)
                            else -> ""
                        }
                    ).also {
                        if (lot.labValueBps > 0L && lot.baseValueBps > 0L && lot.baseRatePaisaPerQuintal > 0L) {
                            it.labMode = true
                            it.labValueQuintals = MandiMathEngine.paisaToInputString(lot.labValueBps).let { s -> if ('.' in s) s.trimEnd('0').trimEnd('.') else s }
                            it.baseValueQuintals = MandiMathEngine.paisaToInputString(lot.baseValueBps).let { s -> if ('.' in s) s.trimEnd('0').trimEnd('.') else s }
                        } else if (lot.labValueGrams > 0L && lot.baseValueGrams > 0L) {
                            it.labMode = true
                            it.labValueQuintals = MandiMathEngine.gramsToQuintalsInputString(lot.labValueGrams)
                            it.baseValueQuintals = MandiMathEngine.gramsToQuintalsInputString(lot.baseValueGrams)
                        }
                    }
                )
            }
            return
        }

        // Fallback to single lot
        lots.clear()
        lots.add(
            BuyLotItemState(
                id = entry.id, // the id SixRLots gives this lot, so its 6R still matches after the edit
                initialCropName = entry.commodityId,
                initialBags = if (entry.bagsCount > 0) entry.bagsCount.toString() else "",
                initialWeightPerBagKg = if (entry.weightPerBagGrams > 0) MandiMathEngine.paisaToInputString(entry.weightPerBagGrams / 10) else "50",
                initialExtraWeightKg = if (entry.extraWeightGrams > 0) (entry.extraWeightGrams / 1000.0).toString() else "",
                initialRatePerQuintal = if (entry.ratePaisaPerQuintal > 0) MandiMathEngine.paisaToInputString(entry.ratePaisaPerQuintal) else ""
            )
        )
        unparsedLedger = entry
        unparsedLotFingerprint = lotFingerprint()
        unparsedHeader = UnparsedHeader(commissionPercent, labourPerBag, advancePaid)
    }

    fun hasUnsavedChanges(
        originalEntry: BuyEntry? = null,
        prefilledParty: com.appwork.mandisamiti.domain.model.Party? = null
    ): Boolean {
        if (originalEntry == null) {
            val basePhone = prefilledParty?.phone.orEmpty().filter { it.isDigit() }.take(10)
            val baseVillage = MandiValidators.sanitizeVillage(prefilledParty?.village.orEmpty())
            val partyChanged = if (prefilledParty != null) {
                farmerName != prefilledParty.name ||
                    phone != basePhone ||
                    MandiValidators.sanitizeVillage(village) != baseVillage
            } else {
                farmerName.isNotBlank() || phone.isNotBlank() || village.isNotBlank()
            }
            return partyChanged ||
                parchiDatePick != null ||
                advancePaid.isNotBlank() ||
                loanCut.isNotBlank() ||
                lots.any { it.bags.isNotBlank() || it.ratePerQuintal.isNotBlank() || (it.weightPerBagKg.isNotBlank() && it.weightPerBagKg != "50") || it.extraWeightKg.isNotBlank() }
        }
        val origVillage = extractVillage(originalEntry.remarks) ?: ""
        val origPhone = originalEntry.vehicleNumber ?: ""
        val origAdvance = if (originalEntry.advancePaidPaisa > 0) MandiMathEngine.paisaToInputString(originalEntry.advancePaidPaisa) else ""
        val headerChanged = farmerName != originalEntry.farmerId ||
            phone != origPhone ||
            village != origVillage ||
            advancePaid != origAdvance
        if (ledgerLotsUntouched()) {
            return headerChanged || unparsedHeader?.sameRates(commissionPercent, labourPerBag) == false
        }
        return headerChanged || preview().grossPaisa != originalEntry.grossPaisa
    }
}

fun extractVillage(remarks: String?): String? {
    if (remarks.isNullOrBlank()) return null
    if (remarks.contains("गाँव:")) {
        val v = remarks.substringAfter("गाँव:").substringBefore("|").trim()
        if (v.isNotBlank()) return v
    }
    return null
}

fun extractLoanCut(remarks: String?): Long {
    if (remarks.isNullOrBlank()) return 0L
    if (remarks.contains("उधार कटौती:")) {
        val cutStr = remarks.substringAfter("उधार कटौती:").substringBefore("|").trim()
        val paisa = cutStr.toLongOrNull()
        if (paisa != null && paisa > 0L) return paisa
    }
    val match = Regex("""(?:उधार कटौती|Loan cut|LOAN_CUT):\s*([0-9]+)""").find(remarks)
    return match?.groupValues?.get(1)?.toLongOrNull() ?: 0L
}


