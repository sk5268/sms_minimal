package com.example.finance

import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.OLEDBlack
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val whenFormat = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.US)

private fun BankDebitEntity.whenText() = Instant.ofEpochMilli(occurredAt).atZone(ZoneId.systemDefault()).format(whenFormat)

/** The card at the top of Finance: how much is waiting, and the newest few. */
@Composable
fun ToSortCard(debits: List<BankDebitEntity>, onOpen: () -> Unit) {
    FinCard(Modifier.clickable(onClick = onOpen)) {
        Row {
            FinBody("${debits.size} to sort", Modifier.weight(1f))
            FinBody("Sort →", color = AccentBlue)
        }
        FinHint("${formatRupees(debits.sumOf { it.amountPaise })} not in your totals yet")
        debits.take(3).forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    FinBody(d.payee ?: d.source)
                    FinHint("${d.source} · ${d.whenText()}")
                }
                FinBody(formatRupees(d.amountPaise))
            }
        }
    }
}

/**
 * One debit at a time. The bank supplies amount and time; tapping the last of Paid with, For and
 * What saves. A merchant seen before gets a one-tap suggestion, never an automatic save.
 */
@Composable
fun SorterScreen(repo: FinanceRepository, setup: FinanceSetup, onClose: () -> Unit, popup: Boolean = false) {
    val debits by repo.observePendingDebits().collectAsState(initial = emptyList())
    val rules by repo.observeMerchantRules().collectAsState(initial = emptyList())
    val links by repo.observeSourceMethods().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var later by remember { mutableStateOf(listOf<String>()) }
    var repeat by remember { mutableStateOf<Repeat?>(null) }

    // "Later" sends a debit to the back, in the order it was deferred.
    val queue = debits.filter { it.id !in later } + later.mapNotNull { id -> debits.firstOrNull { it.id == id } }
    val current = queue.firstOrNull()

    fun showUndo(message: String, undo: suspend () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }

    fun save(debit: BankDebitEntity, draft: ExpenseDraft) {
        scope.launch {
            val id = repo.sortDebit(debit.id, draft) ?: return@launch
            val kind = setup.categories.firstOrNull { it.id == draft.categoryId }?.kind
            // Fuel and upkeep need their own vehicle and reading, so they are never repeated in bulk.
            repeat = if (kind == CategoryKind.NORMAL) {
                DebitQueue.merchantKey(debit.payee)?.let { Repeat(it, debit.payee!!, draft.forId!!, draft.categoryId!!, draft.bearerId) }
            } else null
            showUndo("Saved ${formatRupees(debit.amountPaise)}") {
                repeat = null
                repo.deleteExpense(id)
            }
        }
    }

    // The pop-up closes itself a moment after the last debit is sorted.
    var seenAny by remember { mutableStateOf(false) }
    LaunchedEffect(current) {
        if (current != null) seenAny = true
        else if (popup && seenAny) { delay(700); onClose() }
    }

    val body: @Composable ColumnScope.() -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "To sort · ${queue.size}", color = TextPrimary, fontFamily = FontFamily.Monospace,
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onClose) { Text(if (popup) "Later" else "Done", color = AccentBlue, fontFamily = FontFamily.Monospace) }
                }

                repeat?.let { r ->
                    val same = queue.filter { DebitQueue.merchantKey(it.payee) == r.merchant }
                    val methods = links.associate { it.source to it.methodId }
                    val ready = same.filter { methods[it.source] != null }
                    if (ready.isNotEmpty()) {
                        FinChip("Same for ${ready.size} more from ${r.name}", selected = true) {
                            repeat = null
                            scope.launch {
                                val ids = ready.mapNotNull { d ->
                                    repo.sortDebit(
                                        d.id,
                                        ExpenseDraft(
                                            amountText = "", spentOn = d.spentOn, methodId = methods[d.source],
                                            forId = r.forId, categoryId = r.categoryId, bearerId = r.bearerId
                                        )
                                    )
                                }
                                showUndo("Saved ${ids.size} more") { ids.forEach { repo.deleteExpense(it) } }
                            }
                        }
                    }
                }

                if (current == null) {
                    Spacer(Modifier.height(32.dp))
                    FinBody("All sorted.")
                    FinHint("New bank debits show up here after the next sync.")
                } else {
                    DebitForm(
                        debit = current,
                        setup = setup,
                        rule = rules.firstOrNull { it.merchant == DebitQueue.merchantKey(current.payee) },
                        linkedMethodId = links.firstOrNull { it.source == current.source }?.methodId,
                        onSave = { save(current, it) },
                        onAddFor = { name, personId -> repo.addForOption(name, personId) },
                        onAddCategory = { name, kind -> repo.addCategory(name, kind) },
                        onLater = if (queue.size > 1) ({ later = later - current.id + current.id }) else null,
                        onNotSpend = { always ->
                            repeat = null
                            scope.launch {
                                val ids = repo.markNotSpend(current.id, always)
                                showUndo(if (always) "Won't ask about ${current.payee} again" else "Removed from the queue") {
                                    repo.undoNotSpend(ids)
                                }
                            }
                        }
                    )
                }
                Spacer(Modifier.height(if (popup) 4.dp else 72.dp))
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        if (popup) {
            PopupFrame(onClose, snackbar, body)
        } else {
            Box(Modifier.fillMaxSize().background(OLEDBlack).statusBarsPadding().navigationBarsPadding().imePadding()) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    content = body
                )
                SnackbarHost(snackbar, modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp))
            }
        }
    }
}

/** A small card in the middle of a blurred, dimmed screen. Tapping outside the card is "Later". */
@Composable
private fun PopupFrame(onClose: () -> Unit, snackbar: SnackbarHostState, body: @Composable ColumnScope.() -> Unit) {
    val view = LocalView.current
    SideEffect {
        (view.parent as? DialogWindowProvider)?.window?.let { w ->
            w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.5f)
            w.attributes = w.attributes.also { it.blurBehindRadius = 60 }
        }
    }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.82f).dp
    val shape = RoundedCornerShape(24.dp)
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val pop by animateFloatAsState(if (entered) 1f else 0.85f, tween(220), label = "popup")
    Box(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .graphicsLayer { scaleX = pop; scaleY = pop; alpha = pop.coerceIn(0f, 1f) }
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                // A glow with no offset reaches out on all four sides, so the card floats above the blur.
                .shadow(32.dp, shape, ambientColor = AccentBlue, spotColor = AccentBlue)
                .background(Color(0xFF23262E), shape)
                .border(1.5.dp, Color.White.copy(alpha = 0.28f), shape)
                // Swallow taps on the card so they do not count as "outside".
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = body
        )
        SnackbarHost(snackbar, modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp))
    }
}

private data class Repeat(val merchant: String, val name: String, val forId: Long, val categoryId: Long, val bearerId: Long?)

@Composable
private fun DebitForm(
    debit: BankDebitEntity,
    setup: FinanceSetup,
    rule: MerchantRuleEntity?,
    linkedMethodId: Long?,
    onSave: (ExpenseDraft) -> Unit,
    onAddFor: suspend (String, Long) -> Long,
    onAddCategory: suspend (String, String) -> Long,
    onLater: (() -> Unit)?,
    onNotSpend: (always: Boolean) -> Unit
) {
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    // All keyed on the debit, so moving on starts from a clean form.
    var pickedMethod by remember(debit.id) { mutableStateOf<Long?>(null) }
    var forId by remember(debit.id) { mutableStateOf<Long?>(null) }
    var categoryId by remember(debit.id) { mutableStateOf<Long?>(null) }
    var pickedBearer by remember(debit.id) { mutableStateOf<Long?>(null) }
    val bearerId = pickedBearer ?: setup.people.firstOrNull { it.isSelf }?.id
    var vehicleId by remember(debit.id) { mutableStateOf<Long?>(null) }
    var tripKm by remember(debit.id) { mutableStateOf("") }
    var note by remember(debit.id) { mutableStateOf("") }
    var error by remember(debit.id) { mutableStateOf<String?>(null) }
    var newItem by remember(debit.id) { mutableStateOf<NewItem?>(null) }
    val linked = setup.methods.firstOrNull { it.id == linkedMethodId }
    val methodId = pickedMethod ?: linked?.id

    fun kindOf(id: Long?) = setup.categories.firstOrNull { it.id == id }?.kind
    fun usesVehicle(id: Long?) = kindOf(id).let { it == CategoryKind.FUEL || it == CategoryKind.VEHICLE_UPKEEP }

    fun draft(method: Long?, who: Long?, what: Long?, payer: Long? = bearerId) = ExpenseDraft(
        amountText = paiseToInput(debit.amountPaise), spentOn = debit.spentOn, methodId = method, forId = who,
        categoryId = what, vehicleId = vehicleId, tripKmText = if (kindOf(what) == CategoryKind.FUEL) tripKm else "",
        note = note, bearerId = payer
    )

    /** Saves as soon as nothing is missing, except where a vehicle and reading come first. */
    fun saveWhenComplete(method: Long?, who: Long?, what: Long?, payer: Long? = bearerId) {
        error = null
        if (method != null && who != null && what != null && !usesVehicle(what)) onSave(draft(method, who, what, payer))
    }

    // Preselect the vehicle when the person this is for owns exactly one.
    fun defaultVehicle(who: Long?) {
        val personId = setup.forOptions.firstOrNull { it.id == who }?.personId
        vehicleId = setup.vehicles.filter { it.ownerPersonId == personId }.singleOrNull()?.id
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(formatRupees(debit.amountPaise), color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
        Text(debit.payee ?: "Unknown merchant", color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { FinHint("${debit.source} · ${debit.whenText()}") }
            // A known card needs no question; the pen is there to correct it.
            if (linked != null) {
                PenPicker(setup.methods.firstOrNull { it.id == methodId }?.name ?: linked.name, setup.methods, { it.name }) {
                    focus.clearFocus()
                    pickedMethod = it.id
                    saveWhenComplete(it.id, forId, categoryId)
                }
            }
        }
    }

    val suggestedFor = setup.forOptions.firstOrNull { it.id == rule?.forId }
    val suggestedWhat = setup.categories.firstOrNull { it.id == rule?.categoryId }
    val suggestedBearer = setup.people.firstOrNull { it.id == rule?.bearerId }
    if (suggestedFor != null && suggestedWhat != null) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(AccentBlue.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
                .clickable {
                    forId = suggestedFor.id
                    categoryId = suggestedWhat.id
                    suggestedBearer?.let { pickedBearer = it.id }
                    if (usesVehicle(suggestedWhat.id)) defaultVehicle(suggestedFor.id)
                    saveWhenComplete(methodId, suggestedFor.id, suggestedWhat.id, suggestedBearer?.id ?: bearerId)
                }
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            FinBody(listOfNotNull(suggestedFor.name, suggestedWhat.name, suggestedBearer?.takeIf { !it.isSelf }?.let { "${it.name} pays" }).joinToString(" · "))
            FinHint("Same as last time")
        }
    }

    if (linked == null && setup.methods.isNotEmpty()) {
        FinLabel("Which of these is ${debit.source}? Asked once.")
        ChipRow(setup.methods, { it.id == methodId }, { it.name }) {
            focus.clearFocus()
            pickedMethod = it.id
            saveWhenComplete(it.id, forId, categoryId)
        }
    }
    if (setup.methods.isEmpty()) FinHint("Add your cards under Setup → Paid with.")

    FinLabel("For")
    ChipRow(setup.forOptions, { it.id == forId }, { it.name }, { Color(it.colorArgb) },
        trailing = { FinChip("+ New", selected = false) { newItem = NewItem.For } }) {
        focus.clearFocus()
        forId = it.id
        if (usesVehicle(categoryId)) defaultVehicle(it.id)
        saveWhenComplete(methodId, it.id, categoryId)
    }

    FinLabel("Borne by")
    ChipRow(setup.people, { it.id == bearerId }, { it.name }) { focus.clearFocus(); pickedBearer = it.id }

    FinLabel("What")
    ChipRow(setup.categories, { it.id == categoryId }, { it.name }, { Color(it.colorArgb) },
        trailing = { FinChip("+ New", selected = false) { newItem = NewItem.Category } }) {
        focus.clearFocus()
        categoryId = it.id
        if (usesVehicle(it.id)) defaultVehicle(forId)
        saveWhenComplete(methodId, forId, it.id)
    }

    if (usesVehicle(categoryId)) {
        if (setup.vehicles.isNotEmpty()) {
            FinLabel("Vehicle")
            ChipRow(setup.vehicles, { it.id == vehicleId }, { it.name }) { vehicleId = it.id }
        }
        if (kindOf(categoryId) == CategoryKind.FUEL) {
            OutlinedTextField(
                value = tripKm,
                onValueChange = { tripKm = it.filter { c -> c.isDigit() || c == '.' } },
                label = { Text("Trip km (optional)", fontFamily = FontFamily.Monospace) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
                colors = finFieldColors()
            )
        }
    }

    OutlinedTextField(
        value = note,
        onValueChange = { note = it },
        label = { Text("Note (optional, type before the last tap)", fontFamily = FontFamily.Monospace) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        colors = finFieldColors()
    )

    if (usesVehicle(categoryId)) {
        FinChip("Save", selected = true) {
            val d = draft(methodId, forId, categoryId)
            error = d.validate()
            if (error == null) onSave(d)
        }
    }
    error?.let { FinHint(it) }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        onLater?.let { FinChip("Later", selected = false, onClick = it) }
        FinChip("Not a spend", selected = false) { onNotSpend(false) }
    }
    if (DebitQueue.merchantKey(debit.payee) != null) {
        Text(
            "Never a spend from this merchant", color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
            modifier = Modifier.clickable { onNotSpend(true) }.padding(vertical = 8.dp)
        )
    }

    newItem?.let { kind ->
        NewItemDialog(kind, setup.people, onDismiss = { newItem = null }) { name, personId, catKind ->
            newItem = null
            scope.launch {
                when (kind) {
                    NewItem.For -> {
                        val id = onAddFor(name, personId)
                        forId = id
                        saveWhenComplete(methodId, id, categoryId)
                    }
                    NewItem.Category -> {
                        val id = onAddCategory(name, catKind)
                        categoryId = id
                        // Not in `setup` yet, so its kind is passed in rather than looked up.
                        val method = methodId
                        val who = forId
                        if (catKind == CategoryKind.NORMAL && method != null && who != null) onSave(draft(method, who, id))
                    }
                }
            }
        }
    }
}

/** Decides when the pop-up shows: debits waiting, a card set up, and not within 30 minutes of the last time. */
object SortPopupGate {
    private const val PREFS = "sort_popup"
    private const val KEY_LAST = "last_shown"
    const val COOLDOWN_MS = 30 * 60 * 1000L

    @Volatile var skipNext = false

    fun due(lastShown: Long, now: Long) = now - lastShown >= COOLDOWN_MS || lastShown > now

    fun lastShown(context: android.content.Context) =
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getLong(KEY_LAST, 0L)

    fun markShown(context: android.content.Context, now: Long = System.currentTimeMillis()) {
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putLong(KEY_LAST, now).apply()
    }
}

/**
 * Pops the sorter up as a card when the app is opened with payments waiting. [openTick] changes on
 * every app open; [enabled] is false while an SMS conversation is being opened from a notification.
 */
@Composable
fun SortPopup(openTick: Int, enabled: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val repo = remember { FinanceRepository.getInstance(context) }
    val pending by repo.observePendingDebits().collectAsState(initial = emptyList())
    val people by repo.observePeople().collectAsState(initial = emptyList())
    val forOptions by repo.observeForOptions().collectAsState(initial = emptyList())
    val categories by repo.observeCategories().collectAsState(initial = emptyList())
    val methods by repo.observeMethods().collectAsState(initial = emptyList())
    val vehicles by repo.observeVehicles().collectAsState(initial = emptyList())
    var showing by remember { mutableStateOf(false) }
    // One decision per app open: later arrivals wait for the next open.
    var decidedFor by remember { mutableStateOf(-1) }

    LaunchedEffect(openTick, pending.isNotEmpty(), methods.isNotEmpty(), enabled) {
        if (decidedFor == openTick || !enabled) return@LaunchedEffect
        if (SortPopupGate.skipNext) { SortPopupGate.skipNext = false; decidedFor = openTick; return@LaunchedEffect }
        if (pending.isEmpty() || methods.isEmpty()) return@LaunchedEffect
        decidedFor = openTick
        if (SortPopupGate.due(SortPopupGate.lastShown(context), System.currentTimeMillis())) {
            SortPopupGate.markShown(context)
            showing = true
        }
    }

    if (showing) {
        SorterScreen(
            repo, FinanceSetup.of(people, forOptions, categories, methods, vehicles),
            onClose = { SortPopupGate.markShown(context); showing = false }, popup = true
        )
    }
}
