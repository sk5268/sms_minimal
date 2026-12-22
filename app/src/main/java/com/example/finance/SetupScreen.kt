package com.example.finance

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AccentRed
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.OLEDBlack
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch

/** What the edit dialog is working on. A null entity means "add new". */
private sealed interface Editing {
    data class Person(val item: PersonEntity?) : Editing
    data class For(val item: ForOptionEntity?) : Editing
    data class Category(val item: CategoryEntity?) : Editing
    data class Method(val item: PaymentMethodEntity?) : Editing
    data class Vehicle(val item: VehicleEntity?) : Editing
}

/**
 * Full-screen editor for people, For options, categories, payment methods and vehicles.
 * Nothing is deleted: items are archived so past entries keep their labels.
 */
@Composable
fun SetupScreen(
    repo: FinanceRepository,
    people: List<PersonEntity>,
    forOptions: List<ForOptionEntity>,
    categories: List<CategoryEntity>,
    methods: List<PaymentMethodEntity>,
    vehicles: List<VehicleEntity>,
    onClose: () -> Unit
) {
    var editing by remember { mutableStateOf<Editing?>(null) }
    val personName = people.associate { it.id to it.name }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().background(OLEDBlack).statusBarsPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                    Text(
                        "Finance setup", color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onClose) { Text("Done", color = AccentBlue, fontFamily = FontFamily.Monospace) }
                }
            }
            item {
                SetupSection(
                    title = "People",
                    hint = "Who ends up bearing a cost. You are always one of them.",
                    rows = people.map { SetupRow(it.name, if (it.isSelf) "you" else null, it.archived, null) { editing = Editing.Person(it) } },
                    onAdd = { editing = Editing.Person(null) }
                )
            }
            item {
                SetupSection(
                    title = "For",
                    hint = "Who a purchase is for. Who pays is picked on each payment.",
                    rows = forOptions.map {
                        SetupRow(it.name, "belongs to ${personName[it.personId] ?: "?"}", it.archived, Color(it.colorArgb)) { editing = Editing.For(it) }
                    },
                    onAdd = { editing = Editing.For(null) }
                )
            }
            item {
                SetupSection(
                    title = "Categories",
                    hint = "What the money bought. Fuel and Vehicle upkeep ask for a vehicle.",
                    rows = categories.map {
                        SetupRow(it.name, kindLabel(it.kind), it.archived, Color(it.colorArgb)) { editing = Editing.Category(it) }
                    },
                    onAdd = { editing = Editing.Category(null) }
                )
            }
            item {
                SetupSection(
                    title = "Paid with",
                    hint = "Credit methods have a statement day. Debit spends for others are settled against the settlement card.",
                    rows = methods.map {
                        val detail = buildList {
                            add(if (it.type == MethodType.CREDIT) "credit" else "debit")
                            it.statementDay?.let { d -> add("statement day $d") }
                            if (it.isSettlementCard) add("settlement card")
                        }.joinToString(" · ")
                        SetupRow(it.name, detail, it.archived, null) { editing = Editing.Method(it) }
                    },
                    onAdd = { editing = Editing.Method(null) }
                )
            }
            item {
                SetupSection(
                    title = "Vehicles",
                    hint = "Optional. Fuel stats are kept per vehicle.",
                    rows = vehicles.map {
                        SetupRow(it.name, "owned by ${personName[it.ownerPersonId] ?: "?"}", it.archived, null) { editing = Editing.Vehicle(it) }
                    },
                    onAdd = { editing = Editing.Vehicle(null) }
                )
            }
            item { OutlookSection() }
            item { ReminderSection() }
            item { Spacer(Modifier.height(32.dp)) }
        }

        editing?.let { e ->
            EditDialog(
                editing = e,
                repo = repo,
                people = people.filterNot { it.archived },
                onClose = { editing = null }
            )
        }
    }
}

private class SetupRow(val title: String, val detail: String?, val archived: Boolean, val color: Color?, val onClick: () -> Unit)

@Composable
private fun SetupSection(title: String, hint: String, rows: List<SetupRow>, onAdd: () -> Unit) {
    FinCard {
        FinLabel(title)
        FinHint(hint)
        rows.forEach { row ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable(onClick = row.onClick).padding(vertical = 8.dp)
            ) {
                if (row.color != null) {
                    Spacer(Modifier.size(10.dp).background(row.color, CircleShape))
                    Spacer(Modifier.size(10.dp))
                }
                FinBody(row.title, modifier = Modifier.weight(1f), color = if (row.archived) TextSecondary else TextPrimary)
                val detail = listOfNotNull(row.detail, if (row.archived) "archived" else null).joinToString(" · ")
                if (detail.isNotEmpty()) FinHint(detail)
            }
        }
        Text(
            "+ Add", color = AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
            modifier = Modifier.clickable(onClick = onAdd).padding(vertical = 6.dp)
        )
    }
}

private fun kindLabel(kind: String) = when (kind) {
    CategoryKind.FUEL -> "fuel"
    CategoryKind.VEHICLE_UPKEEP -> "vehicle upkeep"
    else -> null
}

@Composable
private fun EditDialog(editing: Editing, repo: FinanceRepository, people: List<PersonEntity>, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val initialName = when (editing) {
        is Editing.Person -> editing.item?.name
        is Editing.For -> editing.item?.name
        is Editing.Category -> editing.item?.name
        is Editing.Method -> editing.item?.name
        is Editing.Vehicle -> editing.item?.name
    }.orEmpty()
    val isNew = when (editing) {
        is Editing.Person -> editing.item == null
        is Editing.For -> editing.item == null
        is Editing.Category -> editing.item == null
        is Editing.Method -> editing.item == null
        is Editing.Vehicle -> editing.item == null
    }
    val archived = when (editing) {
        is Editing.Person -> editing.item?.archived
        is Editing.For -> editing.item?.archived
        is Editing.Category -> editing.item?.archived
        is Editing.Method -> editing.item?.archived
        is Editing.Vehicle -> editing.item?.archived
    } ?: false
    val canArchive = !isNew && !(editing is Editing.Person && editing.item?.isSelf == true)

    var name by remember { mutableStateOf(initialName) }
    var personId by remember {
        mutableStateOf(
            when (editing) {
                is Editing.For -> editing.item?.personId
                is Editing.Vehicle -> editing.item?.ownerPersonId
                else -> null
            } ?: people.firstOrNull { it.isSelf }?.id
        )
    }
    var kind by remember { mutableStateOf((editing as? Editing.Category)?.item?.kind ?: CategoryKind.NORMAL) }
    var methodType by remember { mutableStateOf((editing as? Editing.Method)?.item?.type ?: MethodType.CREDIT) }
    var statementDay by remember { mutableStateOf((editing as? Editing.Method)?.item?.statementDay?.toString() ?: "1") }
    var settlement by remember { mutableStateOf((editing as? Editing.Method)?.item?.isSettlementCard ?: false) }
    var error by remember { mutableStateOf<String?>(null) }

    val title = (if (isNew) "Add " else "Edit ") + when (editing) {
        is Editing.Person -> "person"
        is Editing.For -> "For option"
        is Editing.Category -> "category"
        is Editing.Method -> "payment method"
        is Editing.Vehicle -> "vehicle"
    }

    fun save(archive: Boolean? = null) {
        val n = name.trim()
        if (n.isEmpty()) { error = "Name it"; return }
        val day = statementDay.trim().toIntOrNull()
        if (editing is Editing.Method && methodType == MethodType.CREDIT && (day == null || day !in 1..31)) {
            error = "Statement day is 1 to 31"; return
        }
        if ((editing is Editing.For || editing is Editing.Vehicle) && personId == null) { error = "Pick a person"; return }
        scope.launch {
            when (editing) {
                is Editing.Person -> editing.item?.let { repo.updatePerson(it.copy(name = n, archived = archive ?: it.archived)) } ?: repo.addPerson(n)
                is Editing.For -> editing.item?.let { repo.updateForOption(it.copy(name = n, personId = personId!!, archived = archive ?: it.archived)) }
                    ?: repo.addForOption(n, personId!!)
                is Editing.Category -> editing.item?.let { repo.updateCategory(it.copy(name = n, kind = kind, archived = archive ?: it.archived)) }
                    ?: repo.addCategory(n, kind)
                is Editing.Method -> {
                    val id = editing.item?.let {
                        repo.updateMethod(it.copy(name = n, type = methodType, statementDay = day, archived = archive ?: it.archived)); it.id
                    } ?: repo.addMethod(n, methodType, day)
                    if (settlement && methodType == MethodType.CREDIT) repo.setSettlementCard(id)
                }
                is Editing.Vehicle -> editing.item?.let { repo.updateVehicle(it.copy(name = n, ownerPersonId = personId!!, archived = archive ?: it.archived)) }
                    ?: repo.addVehicle(n, personId!!)
            }
            onClose()
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        containerColor = DarkSurface,
        title = { Text(title, color = TextPrimary, fontFamily = FontFamily.Monospace) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it; error = null }, singleLine = true,
                    label = { Text("Name", fontFamily = FontFamily.Monospace) }, colors = finFieldColors()
                )
                when (editing) {
                    is Editing.For, is Editing.Vehicle -> {
                        FinLabel(if (editing is Editing.For) "Belongs to (picks their vehicle)" else "Owned by")
                        ChipRow(people, { it.id == personId }, { it.name }) { personId = it.id }
                    }
                    is Editing.Category -> {
                        FinLabel("Kind")
                        ChipRow(
                            listOf(CategoryKind.NORMAL, CategoryKind.FUEL, CategoryKind.VEHICLE_UPKEEP),
                            { it == kind }, { kindLabel(it) ?: "normal" }
                        ) { kind = it }
                    }
                    is Editing.Method -> {
                        FinLabel("Type")
                        ChipRow(listOf(MethodType.CREDIT, MethodType.DEBIT), { it == methodType }, { it.lowercase() }) { methodType = it }
                        if (methodType == MethodType.CREDIT) {
                            OutlinedTextField(
                                value = statementDay, onValueChange = { statementDay = it.filter(Char::isDigit).take(2); error = null },
                                singleLine = true, label = { Text("Statement day (1–31)", fontFamily = FontFamily.Monospace) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), colors = finFieldColors()
                            )
                            FinChip("Settle others' debit spends against this card", settlement) { settlement = !settlement }
                        }
                    }
                    is Editing.Person -> Unit
                }
                error?.let { FinBody(it, color = AccentRed) }
            }
        },
        confirmButton = { TextButton(onClick = { save() }) { Text("Save", color = AccentBlue, fontFamily = FontFamily.Monospace) } },
        dismissButton = {
            Row {
                if (canArchive) {
                    TextButton(onClick = { save(archive = !archived) }) {
                        Text(if (archived) "Unarchive" else "Archive", color = if (archived) AccentBlue else AccentRed, fontFamily = FontFamily.Monospace)
                    }
                }
                TextButton(onClick = onClose) { Text("Cancel", color = TextSecondary, fontFamily = FontFamily.Monospace) }
            }
        }
    )
}

/** Daily reminder toggle and time (plan §6). */
@Composable
private fun ReminderSection() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var enabled by remember { mutableStateOf(DailyNudge.isEnabled(context)) }
    var minutes by remember { mutableStateOf(DailyNudge.minutesOfDay(context)) }
    val timeLabel = java.time.LocalTime.of(minutes / 60, minutes % 60)
        .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US))
    FinCard {
        FinLabel("Daily reminder")
        FinHint("One notification a day to log what you paid, with that day's bank messages as hints. Skipped if you already closed the day.")
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            FinBody(if (enabled) "On at $timeLabel" else "Off", modifier = Modifier.weight(1f))
            if (enabled) {
                Text(
                    "Change time", color = AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                    modifier = Modifier.clickable {
                        android.app.TimePickerDialog(context, { _, h, m ->
                            minutes = h * 60 + m
                            DailyNudge.configure(context, enabled, minutes)
                        }, minutes / 60, minutes % 60, false).show()
                    }.padding(8.dp)
                )
            }
            androidx.compose.material3.Switch(
                checked = enabled,
                onCheckedChange = { enabled = it; DailyNudge.configure(context, it, minutes) }
            )
        }
    }
}
