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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch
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
    initialAmountPaise: Long? = null,
    onSave: suspend (ExpenseDraft) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
    /** Open days from the last week, oldest first, for the catch-up row. */
    openDays: List<String> = emptyList(),
    onCloseDay: ((String) -> Unit)? = null,
    /** Create a For option / category from the sheet; returns the new id so it can be selected. */
    onAddFor: (suspend (name: String, personId: Long) -> Long)? = null,
    onAddCategory: (suspend (name: String, kind: String) -> Long)? = null
) {
    // Swiping down, tapping outside or Back with unsaved input asks first instead of losing it.
    var askDiscard by remember { mutableStateOf(false) }
    val dirtyRef = remember { mutableStateOf({ false }) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            if (target == SheetValue.Hidden && dirtyRef.value()) { askDiscard = true; false } else true
        }
    )
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var newItem by remember { mutableStateOf<NewItem?>(null) }
    val isEdit = existing != null
    val today = remember { FinanceDates.today() }

    var amount by remember { mutableStateOf(existing?.let { paiseToInput(it.amountPaise) } ?: initialAmountPaise?.let(::paiseToInput) ?: "") }
    var day by remember { mutableStateOf(existing?.spentOn ?: initialDay) }
    var methodId by remember {
        mutableStateOf(existing?.methodId ?: defaultMethodId?.takeIf { id -> setup.methods.any { it.id == id } } ?: setup.methods.firstOrNull()?.id)
    }
    var forId by remember { mutableStateOf(existing?.forId) }
    var categoryId by remember { mutableStateOf(existing?.categoryId) }
    val selfId = setup.people.firstOrNull { it.isSelf }?.id
    var bearerId by remember {
        mutableStateOf(existing?.let { e -> e.bearer(setup.forOptions.associate { it.id to it.personId }) } ?: selfId)
    }
    var vehicleId by remember { mutableStateOf(existing?.vehicleId) }
    var tripKm by remember { mutableStateOf(existing?.tripKm?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var odometer by remember { mutableStateOf(existing?.odometerKm?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    var savedCount by remember { mutableStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<Pair<ExpenseDraft, Boolean>?>(null) }

    fun moveTo(newDay: String) { day = newDay }

    val amountFocus = remember { FocusRequester() }
    // Focus the amount only after "Save & add another", not when the sheet opens: an
    // instantly raised keyboard covers the chips, and dismissing it used to close the sheet.
    LaunchedEffect(savedCount) { if (savedCount > 0) runCatching { amountFocus.requestFocus() } }
    dirtyRef.value = {
        !isEdit && (amount.isNotBlank() || note.isNotBlank() || forId != null || categoryId != null || tripKm.isNotBlank() || odometer.isNotBlank())
    }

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
        tripKmText = if (isFuel) tripKm else "", odometerText = if (isFuel) odometer else "", note = note, bearerId = bearerId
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
            amount = ""; note = ""; tripKm = ""; odometer = ""; vehicleId = null; categoryId = null; forId = null; bearerId = selfId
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
                PenPicker(
                    setup.methods.firstOrNull { it.id == methodId }?.name ?: "Paid with",
                    setup.methods, { it.name }, Modifier.padding(start = 12.dp)
                ) { focusManager.clearFocus(); methodId = it.id; error = null }
            }

            // Day: ‹ Today ›, never into the future.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Arrow("‹") { moveTo(FinanceDates.shift(day, -1)) }
                FinBody(FinanceDates.label(day, today), modifier = Modifier.weight(1f))
                if (day < today) Arrow("›") { moveTo(FinanceDates.shift(day, 1)) }
            }

            // Catch-up: other open days from the last week, oldest first.
            val otherOpen = if (isEdit) emptyList() else openDays.filter { it != day }
            if (otherOpen.isNotEmpty()) {
                Section("Still open") {
                    ChipRow(otherOpen, { false }, { d -> FinanceDates.label(d, today) }) { moveTo(it) }
                }
            }

            OutlinedTextField(
                value = amount,
                onValueChange = { amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }; error = null },
                label = { Text("Amount (₹)", fontFamily = FontFamily.Monospace) },
                singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 22.sp, color = TextPrimary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth().focusRequester(amountFocus),
                colors = finFieldColors()
            )

            Section("For") {
                ChipRow(setup.forOptions, { it.id == forId }, { it.name }, { Color(it.colorArgb) },
                    trailing = onAddFor?.let { { AddChip { newItem = NewItem.For } } }) {
                    focusManager.clearFocus()
                    if (forId != it.id) vehicleId = null
                    forId = it.id; error = null
                }
            }
            Section("Borne by") {
                ChipRow(setup.people, { it.id == bearerId }, { it.name }) { focusManager.clearFocus(); bearerId = it.id }
            }
            Section("What") {
                ChipRow(setup.categories, { it.id == categoryId }, { it.name }, { Color(it.colorArgb) },
                    trailing = onAddCategory?.let { { AddChip { newItem = NewItem.Category } } }) {
                    focusManager.clearFocus()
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
                    value = odometer,
                    onValueChange = { odometer = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Odometer km (optional)", fontFamily = FontFamily.Monospace) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    colors = finFieldColors()
                )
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
            if (!isEdit && onCloseDay != null) {
                Text(
                    if (day == today) "Done for today" else "Done for ${FinanceDates.label(day, today)}",
                    color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clickable {
                        onCloseDay(day)
                        val next = openDays.firstOrNull { it != day }
                        if (next != null) moveTo(next) else onDismiss()
                    }.padding(vertical = 10.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            containerColor = DarkSurface,
            title = { Text("Discard this payment?", fontFamily = FontFamily.Monospace, color = TextPrimary, fontSize = 15.sp) },
            confirmButton = {
                TextButton(onClick = { askDiscard = false; onDismiss() }) { Text("Discard", color = AccentRed, fontFamily = FontFamily.Monospace) }
            },
            dismissButton = {
                TextButton(onClick = { askDiscard = false }) { Text("Keep editing", color = AccentBlue, fontFamily = FontFamily.Monospace) }
            }
        )
    }

    newItem?.let { kind ->
        NewItemDialog(kind, setup.people, onDismiss = { newItem = null }) { name, personId, catKind ->
            newItem = null
            scope.launch {
                when (kind) {
                    NewItem.For -> onAddFor?.invoke(name, personId)?.let { forId = it; vehicleId = null }
                    NewItem.Category -> onAddCategory?.invoke(name, catKind)?.let { categoryId = it }
                }
                error = null
            }
        }
    }
}

internal enum class NewItem { For, Category }

@Composable
private fun AddChip(onClick: () -> Unit) = FinChip("+ New", selected = false, onClick = onClick)

/** Name plus whose it is (For) or what kind it is (category). */
@Composable
internal fun NewItemDialog(kind: NewItem, people: List<PersonEntity>, onDismiss: () -> Unit, onCreate: (String, Long, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var personId by remember { mutableStateOf(people.firstOrNull { it.isSelf }?.id ?: people.firstOrNull()?.id ?: 0L) }
    var catKind by remember { mutableStateOf(CategoryKind.NORMAL) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = {
            Text(if (kind == NewItem.For) "New \"For\" option" else "New category", fontFamily = FontFamily.Monospace, color = TextPrimary, fontSize = 15.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text(if (kind == NewItem.For) "e.g. Me + Sister" else "e.g. Snacks", fontFamily = FontFamily.Monospace) },
                    colors = finFieldColors()
                )
                if (kind == NewItem.For) {
                    FinLabel("Whose (picks their vehicle)")
                    ChipRow(people, { it.id == personId }, { it.name }) { personId = it.id }
                } else {
                    FinLabel("Kind")
                    ChipRow(
                        listOf(CategoryKind.NORMAL, CategoryKind.FUEL, CategoryKind.VEHICLE_UPKEEP), { it == catKind },
                        { when (it) { CategoryKind.FUEL -> "Fuel"; CategoryKind.VEHICLE_UPKEEP -> "Vehicle upkeep"; else -> "Normal" } }
                    ) { catKind = it }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onCreate(name.trim(), personId, catKind) }) {
                Text("Add", color = AccentBlue, fontFamily = FontFamily.Monospace)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = TextSecondary, fontFamily = FontFamily.Monospace) } }
    )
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

