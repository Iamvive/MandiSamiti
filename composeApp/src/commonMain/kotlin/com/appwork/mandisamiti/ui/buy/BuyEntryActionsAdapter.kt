package com.appwork.mandisamiti.ui.buy

import com.appwork.mandisamiti.ui.sell.filterDecimalRateInput

fun buyEntryActions(
    formState: BuyEntryFormState,
    onSaveTriggered: () -> Unit,
    onPartySelected: ((String) -> Unit)? = null
): BuyEntryActions = object : BuyEntryActions {
    override fun onPhoneChange(value: String) {
        formState.updatePhone(value)
    }

    override fun onNameChange(value: String) {
        formState.farmerName = value
    }

    override fun onVillageChange(value: String) {
        formState.village = value
    }

    override fun onPickParty(id: String) {
        formState.selectedFarmerId = id
        onPartySelected?.invoke(id)
    }

    override fun onLotChange(id: String, field: BuyLotField, value: String) {
        val lot = formState.lots.firstOrNull { it.id == id } ?: return
        when (field) {
            BuyLotField.Crop -> lot.cropName = value
            BuyLotField.Bags -> lot.bags = value.filter { it.isDigit() }.take(4)
            BuyLotField.WeightPerBag -> lot.weightPerBagKg = filterDecimalRateInput(value, maxIntDigits = 3)
            BuyLotField.ExtraWeight -> lot.extraWeightKg = value.take(5)
            BuyLotField.Rate -> lot.ratePerQuintal = value.filter { it.isDigit() }.take(6)
            BuyLotField.LabMode -> lot.labMode = value == "1"
            BuyLotField.LabValue -> lot.labValueQuintals = value.take(7)
            BuyLotField.BaseValue -> lot.baseValueQuintals = value.take(7)
        }
    }

    override fun onAddLot() {
        formState.addLot()
    }

    override fun onRemoveLot(id: String) {
        val index = formState.lots.indexOfFirst { it.id == id }
        if (index >= 0) formState.removeLot(index)
    }

    override fun onCommissionChange(value: String) {
        formState.commissionPercent = value
    }

    override fun onLabourChange(value: String) {
        formState.labourPerBag = value
    }

    override fun onAdvanceChange(value: String) {
        formState.advancePaid = value.filter { it.isDigit() }
    }

    override fun onLoanCutChange(value: String) {
        formState.loanCut = value.filter { it.isDigit() }.take(9)
    }

    override fun onDepositUseChange(value: String) {
        // Deposit is not used on Buy slip per Vivek decision 2026-11-01
    }

    override fun onConfirmRateOutlier() {
        formState.showRateOutlierConfirmation = false
    }

    override fun onKhaateChange(value: Boolean) {
        formState.isKhaate = value
    }

    override fun onSave() {
        onSaveTriggered()
    }
}
