package com.appwork.mandisamiti.ui.sixr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appwork.mandisamiti.domain.parchi.ParchiDate
import com.appwork.mandisamiti.domain.repository.BuyRepository
import com.appwork.mandisamiti.domain.repository.PartyRepository
import com.appwork.mandisamiti.domain.repository.SixRRepository
import com.appwork.mandisamiti.domain.sixr.*
import com.appwork.mandisamiti.ui.components.*
import com.appwork.mandisamiti.ui.register.DrawerDatePickerSheet
import com.appwork.mandisamiti.ui.theme.*
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate

/** Lots without an issued 6R: the picked purchase date, plus every SENT row. */
@Composable
fun PendingSixRScreen(
    shopId: String,
    buyRepository: BuyRepository,
    partyRepository: PartyRepository,
    sixRRepository: SixRRepository,
    isEnglish: Boolean,
    onOpen: (entryId: String, lotId: String) -> Unit,
    onBack: () -> Unit,
) {
    val today = ParchiDate.today(Clock.System.now(), SIXR_TIME_ZONE)
    var date by remember { mutableStateOf(today) }
    var picking by remember { mutableStateOf(false) }
    // null until loaded, so the empty state is never shown early.
    val entries by remember(shopId) { buyRepository.getBuyEntriesStream(shopId) }.collectAsState(initial = null)
    val rows by remember(shopId) { sixRRepository.stream(shopId) }.collectAsState(initial = null)
    val requiredIds by remember { sixRRepository.observeRequiredSixREntryIds() }.collectAsState(initial = null)
    val parties by remember(shopId) { partyRepository.getPartiesStream(shopId) }.collectAsState(initial = emptyList())
    val names = parties.associate { it.id to it.name }
    val pending = entries?.let { e ->
        rows?.let { r ->
            requiredIds?.let { req -> PendingSixR.compute(e, r, date, req) }
        }
    }

    if (picking) {
        DrawerDatePickerSheet(
            selected = date,
            earliest = LocalDate(2020, 1, 1),
            latest = today,
            isEnglish = isEnglish,
            onPick = { date = it },
            onDismiss = { picking = false },
        )
    }

    Column(modifier = Modifier.fillMaxSize().background(MandiBackground)) {
        MandiScreenHeader(
            title = if (isEnglish) "Pending 6R" else "बाकी 6R",
            onBack = onBack,
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                MandiOutlinedButton(
                    text = "${if (isEnglish) "Date: " else "तारीख: "}" +
                        "${date.dayOfMonth.toString().padStart(2, '0')}/" +
                        "${date.monthNumber.toString().padStart(2, '0')}/${date.year}",
                    onClick = { picking = true },
                    fullWidth = true,
                )
            }
            if (pending != null && pending.isEmpty()) {
                item {
                    Text(
                        if (isEnglish) "No pending 6R for this day" else "इस दिन का कोई 6R बाकी नहीं",
                        color = MandiTextSecondary,
                    )
                }
            }
            items(pending.orEmpty(), key = { sixRId(it.entry.id, it.lot.id) }) { item ->
                MandiCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            names[item.entry.farmerId] ?: item.entry.farmerId,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MandiTextPrimary,
                        )
                        Text(
                            "${item.lot.cropName}, ${formatScaled(item.lot.totalWeightGrams, 5)} Qtl, " +
                                "₹${formatScaled(item.lot.ratePaisaPerQuintal, 2)}",
                            color = MandiTextSecondary,
                        )
                        MandiPrimaryButton(
                            text = if (item.record?.status == SixRStatus.SENT) {
                                if (isEnglish) "Check result" else "नतीजा जांचें"
                            } else {
                                if (isEnglish) "Issue" else "जारी करें"
                            },
                            onClick = { onOpen(item.entry.id, item.lot.id) },
                            fullWidth = true,
                        )
                    }
                }
            }
        }
    }
}
