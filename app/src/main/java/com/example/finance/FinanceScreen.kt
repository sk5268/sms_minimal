package com.example.finance

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AccentRed
import com.example.ui.theme.BorderColor
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.OLEDBlack
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Requests to open the quick-add sheet from outside the Finance tab (launcher shortcut now,
 * the daily reminder later). The value is a day (`yyyy-MM-dd`) to log for, or null for none.
 */
object FinanceLaunch {
    private val _quickAdd = MutableStateFlow<String?>(null)
    val quickAdd: StateFlow<String?> = _quickAdd

    fun requestQuickAdd(day: String = FinanceDates.today()) { _quickAdd.value = day }
    fun consume() { _quickAdd.value = null }

    private val _sort = MutableStateFlow(false)
    val sort: StateFlow<Boolean> = _sort

    fun requestSort() { _sort.value = true }
    fun consumeSort() { _sort.value = false }
}

/** The sheet is either closed, adding (for a day), or editing one expense. */
private sealed interface SheetState {
    data class Add(val day: String, val amountPaise: Long? = null, val methodId: Long? = null) : SheetState
    data class Edit(val expense: ExpenseEntity) : SheetState
}

/**
 * Finance v2, milestone 2: log, edit and delete payments; edit setup; reset.
 * The daily nudge, settlement and charts arrive in later milestones.
 */
@Composable
fun FinanceScreen() {
    val context = LocalContext.current
    val repo = remember { FinanceRepository.getInstance(context) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { repo.init() }

    val expenses by repo.observeExpenses().collectAsState(initial = emptyList())
    val people by repo.observePeople().collectAsState(initial = emptyList())
    val forOptions by repo.observeForOptions().collectAsState(initial = emptyList())
    val categories by repo.observeCategories().collectAsState(initial = emptyList())
    val methods by repo.observeMethods().collectAsState(initial = emptyList())
    val vehicles by repo.observeVehicles().collectAsState(initial = emptyList())
    val setup = FinanceSetup.of(people, forOptions, categories, methods, vehicles)

    val dayStatus by repo.observeDayStatus().collectAsState(initial = emptyList())
    val pendingDebits by repo.observePendingDebits().collectAsState(initial = emptyList())
    var showSorter by remember { mutableStateOf(false) }
    var openDays by remember { mutableStateOf<List<String>>(emptyList()) }

    var sheet by remember { mutableStateOf<SheetState?>(null) }
    var showSetup by remember { mutableStateOf(false) }
    var showReset by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }

    val launchDay by FinanceLaunch.quickAdd.collectAsState()
    LaunchedEffect(launchDay) {
        launchDay?.let { sheet = SheetState.Add(it); FinanceLaunch.consume() }
    }

    fun delete(expense: ExpenseEntity) {
        scope.launch {
            repo.deleteExpense(expense.id)
            val result = snackbar.showSnackbar(
                "Deleted ${formatRupees(expense.amountPaise)}", actionLabel = "Undo", duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) repo.restoreExpense(expense.id)
        }
    }

    // The queue is observed, so a sync only has to run.
    LaunchedEffect(Unit) { OutlookSync.sync(context) }

    val sortRequested by FinanceLaunch.sort.collectAsState()
    LaunchedEffect(sortRequested) {
        if (sortRequested) { showSorter = true; FinanceLaunch.consumeSort() }
    }

    // Recompute open days whenever the ledger or day status changes while the sheet is up.
    LaunchedEffect(sheet != null, expenses, dayStatus) {
        if (sheet != null) openDays = repo.openDays(FinanceDates.today(), DailyNudge.firstDay(context))
    }

    val statements by repo.observeStatements().collectAsState(initial = emptyList())
    val settlementMethod = methods.firstOrNull { it.isSettlementCard && !it.archived && it.type == MethodType.CREDIT }
    val statementDay = settlementMethod?.statementDay ?: 1
    var cycle by remember(settlementMethod?.id, statementDay) { mutableStateOf(Settlement.cycleFor(FinanceDates.today(), statementDay)) }

    val categoryById = categories.associateBy { it.id }
    val forById = forOptions.associateBy { it.id }
    val methodById = methods.associateBy { it.id }
    val today = FinanceDates.today()

    // --- Month view (plan §9) ---
    val thisMonth = FinanceSummary.monthOf(today)
    var month by remember { mutableStateOf(thisMonth) }
    var filter by remember { mutableStateOf(FinanceSummary.Filter()) }
    val activePeople = people.filterNot { it.archived }
    val selfId = people.firstOrNull { it.isSelf }?.id ?: 0L
    var chartPersonId by remember { mutableStateOf<Long?>(null) }
    val colorIndex = people.filterNot { it.isSelf }.mapIndexed { i, p -> p.id to i }.toMap()
    fun colorOf(pid: Long): Color = people.firstOrNull { it.id == pid }.let { personColor(it, colorIndex[pid] ?: 0) }.let {
        if (pid == -1L) TextSecondary else it
    }
    val firstDay = remember { DailyNudge.firstDay(context) }
    val monthExpenses = expenses.filter { FinanceSummary.inMonth(it.spentOn, month) }
    val shown = FinanceSummary.apply(monthExpenses, filter, forOptions)
    val byDay = shown.groupBy { it.spentOn }.toSortedMap(compareByDescending { it })

    Box(Modifier.fillMaxSize().background(OLEDBlack)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "month") {
                MonthHeader(
                    month, canGoNext = month < thisMonth,
                    onPrev = { month = month.minusMonths(1) }, onNext = { month = month.plusMonths(1) },
                    onSetup = { showSetup = true }
                )
            }
            if (pendingDebits.isNotEmpty()) {
                item(key = "to_sort") { ToSortCard(pendingDebits) { showSorter = true } }
            }
            item(key = "totals") {
                PersonTotals(
                    FinanceSummary.personTotals(expenses, month, people, forOptions, methods),
                    colorOf = { colorOf(it.id) },
                    selectedPersonId = filter.personId,
                    onPick = { filter = filter.copy(personId = it) }
                )
            }

            settlementMethod?.let { m ->
                item(key = "settlement") {
                    val statement = statements.firstOrNull { it.methodId == m.id && it.cycleStart == cycle.start }
                    val result = Settlement.compute(m, cycle, expenses, methods, forOptions, people, statement?.billAmountPaise)
                    val current = Settlement.cycleFor(today, statementDay)
                    SettlementCard(
                        method = m, cycle = cycle, result = result, statement = statement,
                        cycleEntries = expenses.filter { it.methodId == m.id && cycle.contains(it.spentOn) },
                        labelFor = { e -> listOfNotNull(categoryById[e.categoryId]?.name, forById[e.forId]?.name, e.note).joinToString(" · ") },
                        isCurrent = cycle == current,
                        onPrev = { cycle = Settlement.previous(cycle, statementDay) },
                        onNext = if (cycle.end < current.end) ({ cycle = Settlement.next(cycle, statementDay) }) else null,
                        onSetBill = { bill -> scope.launch { repo.setBill(m.id, cycle, bill) } },
                        onLogDifference = { gap -> sheet = SheetState.Add(minOf(cycle.end, today), gap, m.id) },
                        onSettled = { s -> scope.launch { repo.setSettled(m.id, cycle, s) } }
                    )
                }
            }

            item(key = "days") {
                DayStrip(
                    FinanceSummary.dayStrip(month, today, firstDay, expenses.map { it.spentOn }.toSet(), dayStatus.associate { it.date to it.status }),
                    onDay = { d -> sheet = SheetState.Add(d) }
                )
            }
            item(key = "where") {
                val pid = chartPersonId ?: selfId
                WhereItWent(activePeople, pid, { chartPersonId = it }, FinanceSummary.categoryBars(expenses, month, pid, forOptions, categories))
            }
            item(key = "trend") {
                Trend(FinanceSummary.trend(expenses, minOf(thisMonth, month.plusMonths(5)), forOptions), people, ::colorOf, month) { month = it }
            }
            FinanceSummary.fuel(expenses, vehicles, categories, month).forEach { (v, stats) ->
                item(key = "fuel_${v.id}") { FuelCard(v, stats) }
            }
            item(key = "filters") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    FinLabel("Entries · ${formatRupees(shown.sumOf { it.amountPaise })}")
                    EntryFilters(filter, activePeople, setup.methods, setup.categories) { filter = it }
                }
            }

            if (shown.isEmpty()) {
                item {
                    FinCard {
                        FinBody(if (filter.active) "Nothing matches these filters." else "Nothing logged this month.")
                        FinHint("Tap + to log a payment. Set up who you pay for (family, siblings) and your cards in Setup first.")
                    }
                }
            }

            byDay.forEach { (day, list) ->
                item(key = "h_$day") {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        FinLabel(FinanceDates.label(day, today))
                        Spacer(Modifier.weight(1f))
                        FinLabel(formatRupees(list.sumOf { it.amountPaise }))
                    }
                }
                items(list, key = { it.id }) { e ->
                    ExpenseRow(
                        expense = e,
                        category = categoryById[e.categoryId],
                        forOption = forById[e.forId],
                        method = methodById[e.methodId],
                        onClick = { sheet = SheetState.Edit(e) },
                        onDelete = { delete(e) }
                    )
                }
            }

            item {
                Spacer(Modifier.height(16.dp))
                FinCard {
                    FinLabel("Danger zone")
                    Text(
                        text = if (resetting) "Resetting…" else "Reset all finance data",
                        color = AccentRed,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, AccentRed.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                            .clickable(enabled = !resetting) { showReset = true }
                            .padding(14.dp)
                    )
                }
            }
            item { Spacer(Modifier.height(96.dp)) }
        }

        FloatingActionButton(
            onClick = { sheet = SheetState.Add(today) },
            containerColor = AccentBlue,
            contentColor = Color.Black,
            shape = CircleShape,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp)
        ) { Icon(Icons.Filled.Add, contentDescription = "Log payment") }

        SnackbarHost(snackbar, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 88.dp))
    }

    sheet?.let { s ->
        val existing = (s as? SheetState.Edit)?.expense
        QuickAddSheet(
            setup = setup,
            existing = existing,
            initialDay = (s as? SheetState.Add)?.day ?: today,
            defaultMethodId = (s as? SheetState.Add)?.methodId ?: repo.lastMethodId,
            initialAmountPaise = (s as? SheetState.Add)?.amountPaise,
            onSave = { repo.saveExpense(it) },
            onDelete = existing?.let { e -> { sheet = null; delete(e) } },
            onDismiss = { sheet = null },
            openDays = openDays,
            onCloseDay = { d ->
                scope.launch {
                    repo.closeDay(d)
                    if (d == FinanceDates.today()) DailyNudge.cancelNotification(context)
                }
            },
            onAddFor = { name, personId -> repo.addForOption(name, personId) },
            onAddCategory = { name, kind -> repo.addCategory(name, kind) }
        )
    }

    if (showSorter) {
        SorterScreen(repo, setup, onClose = { showSorter = false })
    }

    if (showSetup) {
        SetupScreen(repo, people, forOptions, categories, methods, vehicles, onClose = { showSetup = false })
    }

    if (showReset) {
        ResetDialog(
            expenseCount = expenses.size,
            onDismiss = { showReset = false },
            onConfirm = { includeSetup ->
                showReset = false
                resetting = true
                scope.launch {
                    val cloudOk = repo.resetAll(includeSetup)
                    resetting = false
                    Toast.makeText(
                        context,
                        if (cloudOk) "Finance data reset" else "Reset on this phone. Cloud copy failed; try again when online.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
    }
}

@Composable
private fun ExpenseRow(
    expense: ExpenseEntity,
    category: CategoryEntity?,
    forOption: ForOptionEntity?,
    method: PaymentMethodEntity?,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) onDelete()
            false // the row disappears via the list; snapping back avoids a stuck state on undo
        }
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(AccentRed.copy(alpha = 0.25f), RoundedCornerShape(16.dp)).padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd
            ) { FinBody("Delete", color = AccentRed) }
        }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkSurface, RoundedCornerShape(16.dp))
                .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Spacer(Modifier.size(10.dp).background(Color(category?.colorArgb ?: 0xFF8E8E93.toInt()), CircleShape))
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                FinBody(listOfNotNull(category?.name, forOption?.name).joinToString(" · "))
                FinHint(listOfNotNull(method?.name, expense.note).joinToString(" · "))
            }
            Text(
                formatRupees(expense.amountPaise), color = TextPrimary, fontFamily = FontFamily.Monospace,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ResetDialog(expenseCount: Int, onDismiss: () -> Unit, onConfirm: (includeSetup: Boolean) -> Unit) {
    var typed by remember { mutableStateOf("") }
    var includeSetup by remember { mutableStateOf(false) }
    val armed = typed.trim() == "RESET"

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = { Text("Reset finance data?", color = TextPrimary, fontFamily = FontFamily.Monospace) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FinBody(
                    "This permanently deletes $expenseCount logged payment${if (expenseCount == 1) "" else "s"}, " +
                        "closed days, statements and dismissed hints on this phone and in the cloud copy. " +
                        "It cannot be undone."
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { includeSetup = !includeSetup }) {
                    Checkbox(
                        checked = includeSetup,
                        onCheckedChange = { includeSetup = it },
                        colors = CheckboxDefaults.colors(checkedColor = AccentRed, uncheckedColor = TextSecondary)
                    )
                    FinBody("Also reset setup (people, For options, categories, payment methods, vehicles)")
                }
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    singleLine = true,
                    label = { Text("Type RESET to confirm", fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
                    colors = finFieldColors()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(includeSetup) }, enabled = armed) {
                Text("Delete everything", color = if (armed) AccentRed else TextSecondary, fontFamily = FontFamily.Monospace)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextPrimary, fontFamily = FontFamily.Monospace) }
        }
    )
}
