package com.appwork.mandisamiti.ui.parchi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.appwork.mandisamiti.domain.parchi.CashDay
import com.appwork.mandisamiti.ui.theme.MandiTextPrimary
import com.appwork.mandisamiti.ui.theme.MandiTextSecondary
import androidx.compose.material3.MaterialTheme
import kotlinx.datetime.LocalDate

/**
 * Asks which day the cash for an old-dated parchi belongs to. Nothing is preselected.
 * Shown only when the parchi date is old and cash is entered.
 */
@Composable
fun CashDayChips(
    parchiDate: LocalDate,
    selected: CashDay?,
    isEnglish: Boolean,
    onSelect: (CashDay) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = if (isEnglish) "Cash on which day?" else "नकद कब?",
            style = MaterialTheme.typography.bodyMedium,
            color = MandiTextSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = selected == CashDay.PARCHI_DATE,
                onClick = { onSelect(CashDay.PARCHI_DATE) },
                label = { Text(formatParchiDateShort(parchiDate), color = MandiTextPrimary) },
            )
            FilterChip(
                selected = selected == CashDay.TODAY,
                onClick = { onSelect(CashDay.TODAY) },
                label = { Text(if (isEnglish) "Today" else "आज", color = MandiTextPrimary) },
            )
        }
    }
}
