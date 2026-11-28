package com.appwork.mandisamiti.ui.parchi

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.appwork.mandisamiti.domain.parchi.ParchiDate
import com.appwork.mandisamiti.domain.util.MandiTimeFormatter
import com.appwork.mandisamiti.ui.theme.MandiAmber50
import com.appwork.mandisamiti.ui.theme.MandiAmberBorder
import com.appwork.mandisamiti.ui.theme.MandiAmberDark
import com.appwork.mandisamiti.ui.theme.MandiBorder
import com.appwork.mandisamiti.ui.theme.MandiSurfaceElevated
import com.appwork.mandisamiti.ui.theme.MandiTextPrimary
import com.appwork.mandisamiti.ui.theme.MandiTextSecondary
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime

/** "26 Nov" in the device time zone. */
internal fun formatParchiDateShort(date: LocalDate): String =
    MandiTimeFormatter.formatDateShort(
        date.atStartOfDayIn(TimeZone.currentSystemDefault()).toEpochMilliseconds()
    )

/** Converts a Material picker value (UTC midnight millis) to its calendar date. Never adds time. */
internal fun pickerMillisToDate(utcMillis: Long): LocalDate =
    Instant.fromEpochMilliseconds(utcMillis).toLocalDateTime(TimeZone.UTC).date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParchiDateRow(
    selected: LocalDate,
    today: LocalDate,
    isEnglish: Boolean,
    onChange: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showPicker by remember { mutableStateOf(false) }
    val isOld = selected != today
    val rowText = if (isOld) {
        "${formatParchiDateShort(selected)} ${selected.year}"
    } else {
        (if (isEnglish) "Today, " else "आज, ") + formatParchiDateShort(today)
    }
    val label = if (isEnglish) "Date" else "तारीख"

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isOld) MandiAmber50 else MandiSurfaceElevated,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (isOld) MandiAmberBorder else MandiBorder),
        modifier = modifier
            .fillMaxWidth()
            .clickable { showPicker = true },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    imageVector = Icons.Default.DateRange,
                    contentDescription = null,
                    tint = if (isOld) MandiAmberDark else MandiTextSecondary,
                )
                Column {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MandiTextSecondary,
                    )
                    Text(
                        text = rowText,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MandiTextPrimary,
                    )
                }
            }
            Text(
                text = if (isEnglish) "Change" else "बदलें",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MandiTextPrimary,
            )
        }
    }

    if (showPicker) {
        val selectableDates = remember(today) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                    ParchiDate.isAllowed(pickerMillisToDate(utcTimeMillis), today)
            }
        }
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = selected.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
            selectableDates = selectableDates,
        )
        AlertDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { onChange(pickerMillisToDate(it)) }
                    showPicker = false
                }) { Text(if (isEnglish) "OK" else "ठीक है") }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text(if (isEnglish) "Cancel" else "रद्द करें") }
            },
            text = {
                DatePicker(state = pickerState)
            },
        )
    }
}
