package com.example.finance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AccentRed
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/** Everything the sheet needs to render choices. Archived items are already filtered out. */
data class FinanceSetup(
    val people: List<PersonEntity>,
    val forOptions: List<ForOptionEntity>,
    val categories: List<CategoryEntity>,
    val methods: List<PaymentMethodEntity>,
    val vehicles: List<VehicleEntity>
) {
    companion object {
        fun of(
            people: List<PersonEntity>, forOptions: List<ForOptionEntity>, categories: List<CategoryEntity>,
            methods: List<PaymentMethodEntity>, vehicles: List<VehicleEntity>
        ) = FinanceSetup(
            people.filterNot { it.archived }, forOptions.filterNot { it.archived }, categories.filterNot { it.archived },
            methods.filterNot { it.archived }, vehicles.filterNot { it.archived }
        )
    }
}

/**
 * Amount, then three taps: paid with, for, what. Vehicle and trip km appear only for
 * fuel/upkeep. "Save & add another" keeps the sheet open with the same method and day.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(
    setup: FinanceSetup,
    existing: ExpenseEntity?,
    initialDay: String,
    defaultMethodId: Long?,
    onSave: suspend (ExpenseDraft) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isEdit = existing != null
    val today = remember { FinanceDates.today() }

    var amount by remember { mutableStateOf(existing?.let { paiseToInput(it.amountPaise) } ?: "") }
    var day by remember { mutableStateOf(existing?.spentOn ?: initialDay) }
    var methodId by remember {
        mutableStateOf(existing?.methodId ?: defaultMethodId?.takeIf { id -> setup.methods.any { it.id == id } } ?: setup.methods.firstOrNull()?.id)
    }
    var forId by remember { mutableStateOf(existing?.forId) }
    var categoryId by remember { mutableStateOf(existing?.categoryId) }
    var vehicleId by remember { mutableStateOf(existing?.vehicleId) }
    var tripKm by remember { mutableStateOf(existing?.tripKm?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    var savedCount by remember { mutableStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<Pair<ExpenseDraft, Boolean>?>(null) }

    val amountFocus = remember { FocusRequester() }
    LaunchedEffect(savedCount) { runCatching { amountFocus.requestFocus() } }

    val category = setup.categories.firstOrNull { it.id == categoryId }
    val usesVehicle = category?.kind == CategoryKind.FUEL || category?.kind == CategoryKind.VEHICLE_UPKEEP
    val isFuel = category?.kind == CategoryKind.FUEL

    // Preselect the vehicle when the person this is for owns exactly one.
    LaunchedEffect(forId, categoryId) {
        if (usesVehicle && vehicleId == null) {
            val personId = setup.forOptions.firstOrNull { it.id == forId }?.personId
            setup.vehicles.filter { it.ownerPersonId == personId }.singleOrNull()?.let { vehicleId = it.id }
        }
    }

    fun draft() = ExpenseDraft(
        id = existing?.id, amountText = amount, spentOn = day, methodId = methodId, forId = forId,
        categoryId = categoryId, vehicleId = if (usesVehicle) vehicleId else null,
        tripKmText = if (isFuel) tripKm else "", note = note
    )

    fun submit(addAnother: Boolean) {
        val d = draft()
        error = d.validate()
        if (error == null && !saving) pendingSave = d to addAnother
    }

    LaunchedEffect(pendingSave) {
        val (d, addAnother) = pendingSave ?: return@LaunchedEffect
        saving = true
        onSave(d)
        saving = false
        pendingSave = null
        if (addAnother) {
            amount = ""; note = ""; tripKm = ""; vehicleId = null; categoryId = null; forId = null
            savedCount++
        } else {
            onDismiss()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = DarkSurface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (isEdit) "Edit payment" else "Log payment",
                    color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (savedCount > 0) FinHint("$savedCount saved")
            }

            // Day: ‹ Today ›, never into the future.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Arrow("‹") { day = FinanceDates.shift(day, -1) }
                FinBody(FinanceDates.label(day, today), modifier = Modifier.weight(1f))
                if (day < today) Arrow("›") { day = FinanceDates.shift(day, 1) }
            }

            OutlinedTextField(
                value = amount,
                onValueChange = { amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }; error = null },
                label = { Text("Amount (₹)", fontFamily = FontFamily.Monospace) },
                singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 22.sp, color = TextPrimary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().focusRequester(amountFocus),
                colors = finFieldColors()
            )

            Section("Paid with") {
                ChipRow(setup.methods, { it.id == methodId }, { it.name }) { methodId = it.id; error = null }
            }
            Section("For") {
                if (setup.forOptions.isEmpty()) FinHint("Add For options in Setup.")
                ChipRow(setup.forOptions, { it.id == forId }, { it.name }, { Color(it.colorArgb) }) {
                    if (forId != it.id) vehicleId = null
                    forId = it.id; error = null
                }
            }
            Section("What") {
                ChipRow(setup.categories, { it.id == categoryId }, { it.name }, { Color(it.colorArgb) }) {
                    categoryId = it.id; error = null
                }
            }
            if (usesVehicle && setup.vehicles.isNotEmpty()) {
                Section("Vehicle") {
                    ChipRow(setup.vehicles, { it.id == vehicleId }, { it.name }) {
                        vehicleId = if (vehicleId == it.id) null else it.id
                    }
                }
            }
            if (isFuel) {
                OutlinedTextField(
                    value = tripKm,
                    onValueChange = { tripKm = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Trip km since last fill (optional)", fontFamily = FontFamily.Monospace) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    colors = finFieldColors()
                )
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note (optional)", fontFamily = FontFamily.Monospace) },
                placeholder = { Text("pani puri at Kothapet", fontFamily = FontFamily.Monospace, color = TextSecondary) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = finFieldColors()
            )

            error?.let { FinBody(it, color = AccentRed) }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (isEdit && onDelete != null) {
                    SheetButton("Delete", AccentRed, filled = false, modifier = Modifier.weight(1f)) { onDelete() }
                } else {
                    SheetButton("Save & add another", AccentBlue, filled = false, modifier = Modifier.weight(1f)) { submit(addAnother = true) }
                }
                SheetButton(if (saving) "Saving…" else "Save", AccentBlue, filled = true, modifier = Modifier.weight(1f)) { submit(addAnother = false) }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FinLabel(title)
        content()
    }
}

@Composable
private fun Arrow(symbol: String, onClick: () -> Unit) {
    Text(
        symbol, color = AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 22.sp,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 4.dp)
    )
}

@Composable
internal fun SheetButton(text: String, color: Color, filled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Text(
        text = text,
        color = if (filled) Color.Black else color,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = modifier
            .then(
                if (filled) Modifier.background(color, shape)
                else Modifier.border(1.dp, color.copy(alpha = 0.6f), shape)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp)
    )
}

