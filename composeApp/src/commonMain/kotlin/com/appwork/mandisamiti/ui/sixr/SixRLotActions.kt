package com.appwork.mandisamiti.ui.sixr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.appwork.mandisamiti.domain.sixr.SixRRecord
import com.appwork.mandisamiti.domain.sixr.SixRStatus
import com.appwork.mandisamiti.ui.components.MandiCard
import com.appwork.mandisamiti.ui.components.MandiOutlinedButton
import com.appwork.mandisamiti.ui.theme.MandiGreenText
import com.appwork.mandisamiti.ui.theme.MandiRedText
import com.appwork.mandisamiti.ui.theme.MandiTextPrimary

data class LotSixR(val lotId: String, val title: String, val record: SixRRecord?, val differs: Boolean)

@Composable
fun SixRLotActions(lots: List<LotSixR>, isEnglish: Boolean, onClick: (String) -> Unit) {
    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
            lots.forEach { lot ->
                Text(lot.title, color = MandiTextPrimary)
                when (lot.record?.status) {
                    SixRStatus.ISSUED -> {
                        Text("6R: ${lot.record.serialNumber.orEmpty()}", color = MandiGreenText)
                        DuplicateSixRWarning(lot.record, isEnglish)
                        if (lot.differs) Text(
                            if (isEnglish) "Differs from issued 6R" else "जारी 6R से अलग",
                            color = MandiRedText,
                        )
                    }
                    SixRStatus.SENT -> MandiOutlinedButton(
                        text = if (isEnglish) "Check result" else "नतीजा जांचें",
                        onClick = { onClick(lot.lotId) },
                    )
                    else -> MandiOutlinedButton(
                        text = if (isEnglish) "Issue 6R" else "6R जारी करें",
                        onClick = { onClick(lot.lotId) },
                    )
                }
            }
        }
    }
}

/** Shown wherever an issued 6R is shown, when the same lot has more than one voucher on the portal. */
@Composable
fun DuplicateSixRWarning(record: SixRRecord, isEnglish: Boolean) {
    if (record.otherSerials.isEmpty()) return
    val count = record.otherSerials.size + 1
    val others = record.otherSerials.joinToString(", ")
    Text(
        if (isEnglish) "$count 6Rs issued for this lot. Also issued: $others. Check the portal and cancel the extra one."
        else "इस लॉट के $count 6R जारी हैं। दूसरा नंबर: $others। पोर्टल पर जांचकर अतिरिक्त 6R रद्द करें।",
        color = MandiRedText,
    )
}
