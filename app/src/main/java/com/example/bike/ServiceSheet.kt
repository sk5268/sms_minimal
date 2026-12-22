package com.example.bike

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.finance.Bike
import com.example.finance.ExpenseDraft
import com.example.finance.FinBody
import com.example.finance.FinChip
import com.example.finance.FinLabel
import com.example.finance.VehicleEntity
import com.example.finance.finFieldColors
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.BorderColor
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Service & oil: current odometer, last oil change (date + km), the interval, the next change (auto = last + interval,
 * or typed) and the general service due date.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ServiceSheet(vehicle: VehicleEntity, onSave: (VehicleEntity) -> Unit, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var odometer by remember { mutableStateOf(vehicle.odometerKm?.let(::plain) ?: "") }
    var lastDate by remember { mutableStateOf(vehicle.lastOilDate) }
    var lastKm by remember { mutableStateOf(vehicle.lastOilKm?.let(::plain) ?: "") }
    var interval by remember { mutableStateOf(vehicle.oilIntervalKm.toString()) }
    var nextKm by remember { mutableStateOf(vehicle.nextOilKm?.let(::plain) ?: "") }
    var nextTyped by remember { mutableStateOf(vehicle.nextOilKm != null) }
    var serviceDue by remember { mutableStateOf(vehicle.serviceDueDate) }
    var picking by remember { mutableStateOf<Picking?>(null) }

    val last = ExpenseDraft.parseNumber(lastKm)
    val step = interval.toIntOrNull()
    // While the next change is not typed by hand it follows last + interval.
    val autoNext = if (last != null && step != null && step > 0) plain(last + step) else ""
    val shownNext = if (nextTyped) nextKm else autoNext

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = DarkSurface) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Service & oil", color = TextPrimary, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 16.sp)

            NumberField("Current odometer km", odometer) { odometer = it }

            FinLabel("ENGINE OIL")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DateField("Last changed", lastDate, Modifier.weight(1f)) { picking = Picking.LastOil }
                NumberField("At odometer km", lastKm, Modifier.weight(1f)) { lastKm = it }
            }
            FinLabel("CHANGE EVERY")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2000, 3000, 4000, 5000).forEach { v ->
                    FinChip("${km(v.toDouble())} km", selected = step == v) { interval = v.toString(); nextTyped = false }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField("Interval km", interval, Modifier.weight(1f)) { interval = it.filter(Char::isDigit); nextTyped = false }
                NumberField(
                    "Next change at km", shownNext, Modifier.weight(1f),
                    supporting = if (nextTyped) "custom — edit the interval to reset" else "auto: last + interval"
                ) { nextKm = it; nextTyped = true }
            }

            FinLabel("GENERAL SERVICE")
            DateField("Service due date", serviceDue, Modifier.fillMaxWidth(), onClear = { serviceDue = null }) { picking = Picking.Service }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
                PillButton("Cancel", filled = false, enabled = true, modifier = Modifier.weight(1f)) { onDismiss() }
                PillButton("Save", filled = true, enabled = true, modifier = Modifier.weight(1.6f)) {
                    onSave(
                        vehicle.copy(
                            odometerKm = ExpenseDraft.parseNumber(odometer),
                            lastOilDate = lastDate,
                            lastOilKm = last,
                            oilIntervalKm = step?.takeIf { it > 0 } ?: Bike.DEFAULT_OIL_INTERVAL_KM,
                            nextOilKm = if (nextTyped) ExpenseDraft.parseNumber(nextKm) else null,
                            serviceDueDate = serviceDue
                        )
                    )
                }
            }
        }
    }

    picking?.let { which ->
        val initial = (if (which == Picking.LastOil) lastDate else serviceDue)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val state = rememberDatePickerState(initialSelectedDateMillis = (initial ?: LocalDate.now()).toPickerMillis())
        DatePickerDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        val day = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        if (which == Picking.LastOil) lastDate = day else serviceDue = day
                    }
                    picking = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Cancel") } }
        ) { DatePicker(state = state) }
    }
}

private enum class Picking { LastOil, Service }

private fun LocalDate.toPickerMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun plain(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier = Modifier, supporting: String? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { c -> c.isDigit() || c == '.' }) },
        label = { Text(label, fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
        supportingText = supporting?.let { { Text(it, fontFamily = FontFamily.Monospace, fontSize = 10.sp) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.fillMaxWidth(),
        colors = finFieldColors()
    )
}

/** A read-only field that opens the date picker when tapped. */
@Composable
private fun DateField(label: String, value: String?, modifier: Modifier, onClear: (() -> Unit)? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier = modifier
            .border(1.dp, BorderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Column {
                Text(label, color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                Text(
                    value?.let { prettyDate(it) } ?: "Not set",
                    color = if (value == null) TextSecondary else TextPrimary,
                    fontFamily = FontFamily.Monospace, fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
            }
            if (onClear != null && value != null) {
                Text("✕", color = TextSecondary, modifier = Modifier.clickable(onClick = onClear).padding(8.dp))
            }
        }
    }
}

internal fun prettyDate(iso: String): String =
    runCatching { LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)) }.getOrDefault(iso)
