package com.appwork.mandisamiti.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.SellEntry
import com.appwork.mandisamiti.ui.components.MandiCard
import com.appwork.mandisamiti.ui.theme.MandiBorder
import com.appwork.mandisamiti.ui.theme.MandiGreenReceivable
import com.appwork.mandisamiti.ui.theme.MandiPrimaryAction
import com.appwork.mandisamiti.ui.theme.MandiPrimaryActionText
import com.appwork.mandisamiti.ui.theme.MandiRedPayable
import com.appwork.mandisamiti.ui.theme.MandiSurfaceElevated
import com.appwork.mandisamiti.ui.theme.MandiTextMuted
import com.appwork.mandisamiti.ui.theme.MandiTextPrimary
import com.appwork.mandisamiti.ui.theme.MandiTextSecondary
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs

enum class KarobarTimeframe {
    TODAY,
    WEEK,
    TOTAL
}

@Composable
fun KarobarHeroCard(
    rokdiBalancePaisa: Long,
    buys: List<BuyEntry>,
    sells: List<SellEntry>,
    selectedDate: LocalDate,
    todayDate: LocalDate,
    timeZone: TimeZone,
    isEnglish: Boolean,
    onNavigateToGalla: () -> Unit,
    onNavigateToBuyList: () -> Unit,
    onNavigateToSellList: () -> Unit,
    onNavigateToStockSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTimeframe by remember { mutableStateOf(KarobarTimeframe.TODAY) }

    val rangeBounds = remember(selectedTimeframe, selectedDate, todayDate, timeZone) {
        when (selectedTimeframe) {
            KarobarTimeframe.TODAY -> {
                val startMs = selectedDate.atStartOfDayIn(timeZone).toEpochMilliseconds()
                val endMs = selectedDate.plus(1, DateTimeUnit.DAY).atStartOfDayIn(timeZone).toEpochMilliseconds()
                startMs to endMs
            }
            KarobarTimeframe.WEEK -> {
                val startMs = todayDate.minus(6, DateTimeUnit.DAY).atStartOfDayIn(timeZone).toEpochMilliseconds()
                val endMs = todayDate.plus(1, DateTimeUnit.DAY).atStartOfDayIn(timeZone).toEpochMilliseconds()
                startMs to endMs
            }
            KarobarTimeframe.TOTAL -> null
        }
    }

    val filteredBuys = remember(buys, rangeBounds) {
        buys.filter { entry ->
            !entry.isVoid && (rangeBounds == null || entry.entryDate in rangeBounds.first until rangeBounds.second)
        }
    }

    val filteredSells = remember(sells, rangeBounds) {
        sells.filter { entry ->
            !entry.isVoid && (rangeBounds == null || entry.entryDate in rangeBounds.first until rangeBounds.second)
        }
    }

    val buyCount = filteredBuys.size
    val buyTotalPaisa = remember(filteredBuys) {
        filteredBuys.sumOf { (it.grossPaisa - it.commissionPaisa - it.labourPaisa).coerceAtLeast(0L) }
    }
    val buyWeightGrams = remember(filteredBuys) {
        filteredBuys.sumOf { it.totalWeightGrams }
    }
    val buyPendingPaisa = remember(filteredBuys) {
        filteredBuys.sumOf { (it.netPayablePaisa - it.paidPaisa).coerceAtLeast(0L) }
    }

    val sellCount = filteredSells.size
    val sellTotalPaisa = remember(filteredSells) {
        filteredSells.sumOf { it.totalReceivablePaisa }
    }
    val sellWeightGrams = remember(filteredSells) {
        filteredSells.sumOf { it.totalWeightGrams }
    }
    val sellPendingPaisa = remember(filteredSells) {
        filteredSells.sumOf { it.balanceDuePaisa.coerceAtLeast(0L) }
    }

    val stockDiffGrams = buyWeightGrams - sellWeightGrams

    MandiCard(
        modifier = modifier,
        padding = 14.dp,
        spacing = 12.dp
    ) {
        // Header Row: Rokdi Balance (left) + View Galla action (right)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val rokdiPrefix = if (isEnglish) "Rokdi Balance" else "रोकड़ शेष"
            Text(
                text = "$rokdiPrefix: ${MandiMathEngine.formatRupees(rokdiBalancePaisa)}",
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MandiTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onNavigateToGalla)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = if (isEnglish) "View Galla" else "गल्ला देखें",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MandiTextSecondary,
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = MandiTextSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        // Timeframe Segmented Toggle (TODAY, WEEK, TOTAL)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MandiSurfaceElevated,
            border = BorderStroke(1.dp, MandiBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                KarobarTimeframe.entries.forEach { timeframe ->
                    val isSelected = timeframe == selectedTimeframe
                    val label = when (timeframe) {
                        KarobarTimeframe.TODAY -> if (isEnglish) "Today" else "आज"
                        KarobarTimeframe.WEEK -> if (isEnglish) "Week" else "हफ्ता"
                        KarobarTimeframe.TOTAL -> if (isEnglish) "Total" else "कुल"
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) MandiPrimaryAction else Color.Transparent)
                            .clickable { selectedTimeframe = timeframe }
                            .padding(vertical = 7.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) MandiPrimaryActionText else MandiTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = MandiBorder)

        // 2-Column Split: Khareed Saude | Total Bikree
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.Top
        ) {
            // Left Column: Khareed Saude
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onNavigateToBuyList)
                    .padding(vertical = 4.dp, horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = if (isEnglish) "Khareed Saude" else "खरीद सौदे",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MandiTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = MandiMathEngine.formatRupees(buyTotalPaisa),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MandiTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isEnglish) {
                        "$buyCount slips • ${formatQtl(buyWeightGrams)} Qtl"
                    } else {
                        "$buyCount सौदे • ${formatQtl(buyWeightGrams)} Qtl"
                    },
                    fontSize = 11.sp,
                    color = MandiTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${if (isEnglish) "Due" else "बाकी"}: ₹${MandiMathEngine.paisaToRupeesString(buyPendingPaisa)}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (buyPendingPaisa > 0L) MandiRedPayable else MandiTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp)
                    .background(MandiBorder)
            )

            Spacer(Modifier.width(8.dp))

            // Right Column: Total Bikree
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onNavigateToSellList)
                    .padding(vertical = 4.dp, horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = if (isEnglish) "Total Bikree" else "कुल बिक्री",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MandiTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = MandiMathEngine.formatRupees(sellTotalPaisa),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MandiGreenReceivable,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isEnglish) {
                        "$sellCount bills • ${formatQtl(sellWeightGrams)} Qtl"
                    } else {
                        "$sellCount बिल • ${formatQtl(sellWeightGrams)} Qtl"
                    },
                    fontSize = 11.sp,
                    color = MandiTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${if (isEnglish) "Due" else "बाकी"}: ₹${MandiMathEngine.paisaToRupeesString(sellPendingPaisa)}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (sellPendingPaisa > 0L) MandiGreenReceivable else MandiTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Bottom Elevated Insight Bar: Est. Stock Balance
        Surface(
            onClick = onNavigateToStockSheet,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MandiSurfaceElevated,
            border = BorderStroke(1.dp, MandiBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Inventory2,
                    contentDescription = null,
                    tint = MandiTextSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (isEnglish) {
                        "Est. Stock Balance: ${formatQtl(stockDiffGrams)} Qtl"
                    } else {
                        "अनुमानित स्टॉक शेष: ${formatQtl(stockDiffGrams)} Qtl"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MandiTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = MandiTextSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/** Grams to quintals with exactly 2 decimals (half-up), sign-safe integer math. */
private fun formatQtl(grams: Long): String =
    com.appwork.mandisamiti.domain.math.MandiMathEngine.formatQuintals(grams)
