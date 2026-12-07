package com.appwork.mandisamiti.ui.sell

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.math.sellSlipAmounts
import com.appwork.mandisamiti.ui.slip.slipEquation
import com.appwork.mandisamiti.domain.model.BillMode
import com.appwork.mandisamiti.domain.model.SellCropLot
import com.appwork.mandisamiti.domain.model.SellEntry
import com.appwork.mandisamiti.domain.model.SellPartyKind
import com.appwork.mandisamiti.domain.model.ShopProfile
import com.appwork.mandisamiti.domain.model.receiptDateTime
import com.appwork.mandisamiti.domain.model.slipLabel
import com.appwork.mandisamiti.ui.components.DeleteConfirmDialog
import com.appwork.mandisamiti.ui.components.ReceiptAmountRow
import com.appwork.mandisamiti.ui.components.ReceiptCard
import com.appwork.mandisamiti.ui.components.ReceiptDivider
import com.appwork.mandisamiti.ui.components.ReceiptHero
import com.appwork.mandisamiti.ui.components.ReceiptLot
import com.appwork.mandisamiti.ui.components.ReceiptLotRow
import com.appwork.mandisamiti.ui.components.MandiPrimaryButton
import com.appwork.mandisamiti.ui.components.MandiSecondaryButton
import com.appwork.mandisamiti.platform.WhatsAppApp
import com.appwork.mandisamiti.ui.components.ReceiptScaffold
import com.appwork.mandisamiti.ui.parchi.TraderSlipCashSettlementSheet
import com.appwork.mandisamiti.ui.slip.ReceiptHtmlRenderer
import com.appwork.mandisamiti.ui.slip.LOT_DETAIL_UNAVAILABLE
import com.appwork.mandisamiti.ui.slip.ReceiptLotParser
import com.appwork.mandisamiti.ui.slip.SlipSendBar
import com.appwork.mandisamiti.ui.slip.slipRecipientPhone

@Composable
fun SellTransactionReceiptScreen(
    id: String,
    onBack: () -> Unit,
    onEdit: ((String) -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onNewSell: (() -> Unit)? = null,
    entry: SellEntry? = null,
    buyerName: String = "खरीदार",
    shopName: String = "",
    mandiName: String = "",
    shopAddress: String? = null,
    shopGstin: String? = null,
    shopLicenceNo: String? = null,
    shopPhone: String? = null,
    partyVillage: String? = null,
    partyPhone: String? = null,
    whatsAppApps: () -> List<WhatsAppApp> = { emptyList() },
    onShareWhatsApp: ((text: String, html: String, phone: String?, app: WhatsAppApp?) -> Unit)? = null,
    onPrint: ((String) -> Unit)? = null,
    isEnglish: Boolean = false,
    gallaCashPaisa: Long = 0L,
    onSettleCash: ((amountPaisa: Long) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showSettlementSheet by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val name = buyerName.takeIf { it.isNotBlank() && it != "खरीदार" } ?: entry?.buyerId?.ifBlank { "खरीदार" } ?: "खरीदार"
    val lots = entry?.let { extractSellLots(it.remarks, it.grossPaisa) }.orEmpty()
    val billText = entry?.let { buildSellBillText(it, name, shopName, mandiName, shopAddress, shopGstin, shopLicenceNo, partyPhone, shopPhone = shopPhone, partyVillage = partyVillage) } ?: ""
    val billHtml = entry?.let {
        sellReceiptPrintHtml(
            entry = it,
            buyerName = name,
            shopName = shopName,
            mandiName = mandiName,
            shopAddress = shopAddress,
            shopGstin = shopGstin,
            shopLicenceNo = shopLicenceNo,
            shopPhone = shopPhone,
            partyPhone = partyPhone,
        )
    } ?: ""
    val isBos = entry?.billMode == BillMode.BILL_OF_SUPPLY
    ReceiptScaffold(
        title = when {
            isBos -> "सप्लाई बिल"
            entry?.partyKind == SellPartyKind.MERCHANT -> "व्यापारी बिल"
            else -> "ग्राहक बिल"
        },
        onBack = onBack,
        onEdit = if (entry != null && !entry.isVoid && onEdit != null) ({ onEdit(entry.id) }) else null,
        onPrint = if (entry != null && onPrint != null) ({ onPrint(billHtml) }) else null,
        printLabel = if (isEnglish) "Print bill" else "प्रिंट करें",
        onDelete = if (entry != null && !entry.isVoid && onDelete != null) ({ showDeleteConfirm = true }) else null,
        deleteContentDescription = if (isEnglish) "Delete bill" else "बिल हटाएं",
        shareContent = if (entry != null && onShareWhatsApp != null) {
            {
                SlipSendBar(
                    recipientName = name,
                    recipientPhone = if (entry.isKhaate) null
                    else slipRecipientPhone(partyPhone, entry.vehicleNumber),
                    isEnglish = isEnglish,
                    installedApps = whatsAppApps,
                    onSend = { phone, app -> onShareWhatsApp(billText, billHtml, phone, app) }
                )
            }
        } else null,
        modifier = modifier
    ) {
        if (entry == null) {
            Text("बिल लोड हो रहा है...")
            return@ReceiptScaffold
        }
        val meta = listOfNotNull(
            "#${slipLabel(entry.slipNo, entry.id)}",
            receiptDateTime(entry.entryDate),
            partyVillage?.takeIf { it.isNotBlank() },
            entry.vehicleNumber?.takeIf { it.isNotBlank() && it != partyPhone && !it.all { c -> c.isDigit() || c == '+' || c == ' ' || c == '-' } }
        ).joinToString(" • ")
        val shop = listOfNotNull(
            shopName.takeIf { it.isNotBlank() },
            mandiName.takeIf { it.isNotBlank() },
            shopAddress?.takeIf { it.isNotBlank() }
        ).joinToString(", ")

        ReceiptCard {
            if (shop.isNotBlank()) Text(shop)
            if (!shopGstin.isNullOrBlank()) ReceiptAmountRow("दुकान GSTIN", shopGstin)
            if (!shopLicenceNo.isNullOrBlank()) ReceiptAmountRow(if (isEnglish) "Shop Licence" else "मंडी लाइसेंस", shopLicenceNo)
            ReceiptHero(
                partyName = name,
                meta = meta,
                amountLabel = "कुल देय राशि",
                amount = MandiMathEngine.formatRupees(entry.totalReceivablePaisa),
                isVoid = entry.isVoid
            )
            if (!entry.gstin.isNullOrBlank()) ReceiptAmountRow("GSTIN", entry.gstin!!)
            if (!partyPhone.isNullOrBlank()) ReceiptAmountRow(if (isEnglish) "Mobile" else "मोबाइल", partyPhone)

            if (lots.isNotEmpty()) {
                lots.forEachIndexed { i, lot ->
                    ReceiptLotRow(
                        ReceiptLot(
                            title = if (lots.size > 1) "${i + 1}" else "",
                            detail = slipEquation(lot.bags, lot.weightPerBagGrams, lot.totalWeightGrams, lot.ratePaisaPerQuintal),
                            amount = "₹${MandiMathEngine.paisaToRupeesString(lot.grossPaisa)}"
                        )
                    )
                }
                if (lots.size > 1) {
                    ReceiptAmountRow(
                        if (isEnglish) "Crops total" else "कुल फसल",
                        "₹${MandiMathEngine.paisaToRupeesString(entry.grossPaisa)}"
                    )
                }
            } else {
                ReceiptLotRow(
                    ReceiptLot(
                        title = "",
                        detail = slipEquation(entry.bagsCount, entry.weightPerBagGrams, entry.totalWeightGrams, entry.ratePaisaPerQuintal),
                        amount = "₹${MandiMathEngine.paisaToRupeesString(entry.grossPaisa)}"
                    )
                )
            }

            ReceiptDivider()
            ReceiptAmountRow(if (isEnglish) "Total weight" else "कुल वजन", "${formatQuintals2(entry.totalWeightGrams)} ${if (isEnglish) "Qtl" else "क्विंटल"}")
            if (entry.grossPaisa > 0L && lots.size <= 1) {
                ReceiptAmountRow(if (isEnglish) "Goods value" else "कुल असल राशि", "₹${MandiMathEngine.paisaToRupeesString(entry.grossPaisa)}")
            }
            val amounts = sellSlipAmounts(entry)
            if (entry.billMode == BillMode.BILL_OF_SUPPLY || entry.partyKind == SellPartyKind.MERCHANT) {
                if (amounts.mandiShulkPaisa > 0L) ReceiptAmountRow("मंडी शुल्क (1.5%)", "+ ₹${MandiMathEngine.paisaToRupeesString(amounts.mandiShulkPaisa)}")
                if (amounts.commissionPaisa > 0L) ReceiptAmountRow("आढ़त", "+ ₹${MandiMathEngine.paisaToRupeesString(amounts.commissionPaisa)}")
                if (amounts.labourPaisa > 0L) ReceiptAmountRow("पल्लेदारी", "+ ₹${MandiMathEngine.paisaToRupeesString(amounts.labourPaisa)}")
                if (amounts.tulakPaisa > 0L) ReceiptAmountRow("तुलाई", "+ ₹${MandiMathEngine.paisaToRupeesString(amounts.tulakPaisa)}")
                if (amounts.kharchaPaisa > 0L) ReceiptAmountRow(if (isEnglish) amounts.kharchaLabelEn else amounts.kharchaLabelHi, "+ ₹${MandiMathEngine.paisaToRupeesString(amounts.kharchaPaisa)}")
            } else {
                if (amounts.commissionPaisa > 0L) ReceiptAmountRow("आढ़त", "+ ₹${MandiMathEngine.paisaToRupeesString(amounts.commissionPaisa)}")
                if (amounts.labourPaisa > 0L) ReceiptAmountRow("पल्लेदारी", "+ ₹${MandiMathEngine.paisaToRupeesString(amounts.labourPaisa)}")
                if (amounts.kharchaPaisa > 0L) ReceiptAmountRow(if (isEnglish) amounts.kharchaLabelEn else amounts.kharchaLabelHi, "+ ₹${MandiMathEngine.paisaToRupeesString(amounts.kharchaPaisa)}")
            }
            ReceiptDivider()
            ReceiptAmountRow("कुल देय राशि", MandiMathEngine.formatRupees(entry.totalReceivablePaisa), emphasized = true)
            if (entry.receivedPaisa > 0L) {
                ReceiptAmountRow("अग्रिम", "- ₹${MandiMathEngine.paisaToRupeesString(entry.receivedPaisa)}")
                if (entry.balanceDuePaisa > 0L) {
                    ReceiptAmountRow("बाकी देय", MandiMathEngine.formatRupees(entry.balanceDuePaisa), emphasized = true)
                }
            }
        }

        if (!entry.isVoid && entry.balanceDuePaisa > 0L && onSettleCash != null) {
            MandiPrimaryButton(
                text = if (isEnglish) "Cash in →" else "नकद लें →",
                onClick = { showSettlementSheet = true },
                height = 52.dp
            )
        }
        if (onNewSell != null) {
            MandiSecondaryButton(
                text = if (isEnglish) "New sale" else "नई बिक्री",
                height = 48.dp,
                onClick = onNewSell,
            )
        }
        if (showSettlementSheet) {
            TraderSlipCashSettlementSheet(
                sell = entry,
                traderName = name,
                gallaCashPaisa = gallaCashPaisa,
                isEnglish = isEnglish,
                onDismiss = { showSettlementSheet = false },
                onConfirmReceipt = { amountPaisa ->
                    onSettleCash?.invoke(amountPaisa)
                    showSettlementSheet = false
                }
            )
        }
    }
    if (showDeleteConfirm) {
        DeleteConfirmDialog(
            isEnglish = isEnglish,
            onConfirm = {
                showDeleteConfirm = false
                onDelete?.invoke()
            },
            onDismiss = { showDeleteConfirm = false }
        )
    }
}

/** Lots saved as `DATA: [...]` after the village note. A raw JSON array is the older shape. Anything else is one line. */
internal fun extractSellLots(remarks: String?, expectedGrossPaisa: Long): List<SellCropLot> =
    ReceiptLotParser.sellLots(remarks, expectedGrossPaisa)

internal fun sellReceiptPrintHtml(
    entry: SellEntry,
    buyerName: String,
    shopName: String,
    mandiName: String,
    shopAddress: String?,
    shopGstin: String?,
    shopLicenceNo: String?,
    shopPhone: String?,
    partyPhone: String?,
): String {
    val shop = ShopProfile(
        id = "",
        shopName = shopName,
        ownerName = "",
        mandiName = mandiName,
        phoneNumber = shopPhone.orEmpty(),
        pinHash = "",
        createdAt = 0L,
        updatedAt = 0L,
        address = shopAddress,
        gstin = shopGstin,
        licenceNo = shopLicenceNo,
    )
    return ReceiptHtmlRenderer.renderSellReceiptHtml(
        entry,
        shop,
        buyerName,
        extractSellLots(entry.remarks, entry.grossPaisa),
        partyPhone = partyPhone,
    )
}

fun buildSellBillText(
    entry: SellEntry,
    buyerName: String,
    shopName: String = "",
    mandiName: String = "",
    shopAddress: String? = null,
    shopGstin: String? = null,
    shopLicenceNo: String? = null,
    buyerPhone: String? = null,
    shopPhone: String? = null,
    partyVillage: String? = null
): String {
    val readLots = ReceiptLotParser.readSell(entry.remarks, entry.grossPaisa)
    val lots = readLots.lots
    val isBos = entry.billMode == BillMode.BILL_OF_SUPPLY
    val title = if (isBos) "सप्लाई बिल (Bill of Supply)" else "बिक्री पर्चा (Mandi Sale Bill)"

    val shopHeader = listOfNotNull(
        shopName.takeIf { it.isNotBlank() },
        mandiName.takeIf { it.isNotBlank() },
        shopAddress?.takeIf { it.isNotBlank() }
    ).joinToString(", ")
    val shopLine = if (shopHeader.isNotBlank()) "विक्रेता: $shopHeader\n" else ""
    val shopGstinLine = if (!shopGstin.isNullOrBlank()) "विक्रेता GSTIN: $shopGstin\n" else ""
    val shopLicLine = if (!shopLicenceNo.isNullOrBlank()) "विक्रेता लाइसेंस: $shopLicenceNo\n" else ""
    val shopPhoneLine = if (!shopPhone.isNullOrBlank()) "मो.: $shopPhone\n" else ""

    val lotsText = if (lots.isNotEmpty()) {
        buildString {
            append(
                lots.mapIndexed { i, lot ->
                    val prefix = if (lots.size > 1) "${i + 1}. " else ""
                    "${prefix}${slipEquation(lot.bags, lot.weightPerBagGrams, lot.totalWeightGrams, lot.ratePaisaPerQuintal)}\nरकम: ₹${MandiMathEngine.paisaToRupeesString(lot.grossPaisa)}"
                }.joinToString("\n")
            )
            if (lots.size > 1) {
                append("\nकुल फसल: ₹${MandiMathEngine.paisaToRupeesString(entry.grossPaisa)}")
            }
        }
    } else {
        buildString {
            append(slipEquation(entry.bagsCount, entry.weightPerBagGrams, entry.totalWeightGrams, entry.ratePaisaPerQuintal))
            append("\nरकम: ₹${MandiMathEngine.paisaToRupeesString(entry.grossPaisa)}")
            if (readLots.dropped) append("\n$LOT_DETAIL_UNAVAILABLE")
        }
    }

    val amounts = sellSlipAmounts(entry)
    val amountLines = buildString {
        if (isBos || entry.partyKind == SellPartyKind.MERCHANT) {
            if (amounts.mandiShulkPaisa > 0L) appendLine("मंडी शुल्क (1.5%): +₹${MandiMathEngine.paisaToRupeesString(amounts.mandiShulkPaisa)}")
            if (amounts.commissionPaisa > 0L) appendLine("आढ़त: +₹${MandiMathEngine.paisaToRupeesString(amounts.commissionPaisa)}")
            if (amounts.labourPaisa > 0L) appendLine("पल्लेदारी: +₹${MandiMathEngine.paisaToRupeesString(amounts.labourPaisa)}")
            if (amounts.tulakPaisa > 0L) appendLine("तुलाई: +₹${MandiMathEngine.paisaToRupeesString(amounts.tulakPaisa)}")
            if (amounts.kharchaPaisa > 0L) appendLine("${amounts.kharchaLabelHi}: +₹${MandiMathEngine.paisaToRupeesString(amounts.kharchaPaisa)}")
        } else {
            // Customer share shows only the kharcha total; the breakup stays in-app.
            if (amounts.kharchaPaisa > 0L) appendLine("${amounts.kharchaLabelHi}: +₹${MandiMathEngine.paisaToRupeesString(amounts.kharchaPaisa)}")
        }
    }

    val receivedLines = if (entry.receivedPaisa > 0L) {
        buildString {
            append("\nअग्रिम: -₹${MandiMathEngine.paisaToRupeesString(entry.receivedPaisa)}")
            if (entry.balanceDuePaisa > 0L) {
                append("\n*बाकी देय: ${MandiMathEngine.formatRupees(entry.balanceDuePaisa)}*")
            }
        }
    } else ""

    return """
*$title*
$shopLine$shopGstinLine${shopLicLine}${shopPhoneLine}बिल #: ${slipLabel(entry.slipNo, entry.id)}
दिनांक: ${receiptDateTime(entry.entryDate)}
क्रेता: ${buyerName.takeIf { it.isNotBlank() && it != "खरीदार" } ?: entry.buyerId.ifBlank { "खरीदार" }}
${if (!partyVillage.isNullOrBlank()) "गाँव: $partyVillage\n" else ""}${if (!entry.gstin.isNullOrBlank()) "GSTIN: ${entry.gstin}\n" else ""}${if (!buyerPhone.isNullOrBlank()) "मोबाइल: $buyerPhone\n" else ""}--------------------
$lotsText
--------------------
कुल बोरी: ${entry.bagsCount}
कुल वजन: ${formatQuintals2(entry.totalWeightGrams)} क्विंटल
${if (entry.grossPaisa > 0L && lots.size <= 1) "कुल असल राशि: ₹${MandiMathEngine.paisaToRupeesString(entry.grossPaisa)}\n" else ""}$amountLines--------------------
*कुल देय राशि: ${MandiMathEngine.formatRupees(entry.totalReceivablePaisa)}*$receivedLines
    """.trimIndent()
}

/** Grams to quintals with exactly 2 decimals (half-up), integer math: 1_250_000 g -> "12.50". */
internal fun formatQuintals2(grams: Long): String = MandiMathEngine.formatQuintals(grams)
