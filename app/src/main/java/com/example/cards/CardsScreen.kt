package com.example.cards

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.finance.FinBody
import com.example.finance.FinCard
import com.example.finance.FinChip
import com.example.finance.FinHint
import com.example.finance.FinLabel
import com.example.finance.FinanceRepository
import com.example.finance.formatRupees
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AccentGreen
import com.example.ui.theme.AccentOrange
import com.example.ui.theme.AccentRed
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.DarkSurfaceElevated
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val REVEAL_SECONDS = 15
private val writeLock = Mutex()

private sealed interface Load {
    data object Busy : Load
    data class Ready(val cards: List<CreditCard>) : Load
    data object Unreadable : Load
}

@Composable
fun CardsScreen() {
    val context = LocalContext.current
    val vault = remember { CardVault.of(context.applicationContext) }
    SecureWindow()
    CardsContent(vault)
}

/** No screenshots or recents preview while card numbers are on screen. */
@Composable
private fun SecureWindow() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
internal fun CardsContent(vault: CardVault) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var load by remember { mutableStateOf<Load>(Load.Busy) }

    LaunchedEffect(vault) {
        load = withContext(Dispatchers.IO) {
            writeLock.withLock {
                runCatching { vault.load() ?: seedCards().also(vault::save) }
                    .fold({ Load.Ready(it) }, { Load.Unreadable })
            }
        }
    }

    when (val state = load) {
        Load.Busy -> Unit
        // Never overwrite a file we could not read: it may be the only copy of the cards.
        Load.Unreadable -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            FinBody("Your saved cards could not be opened. Nothing has been changed; close the app and try again.")
        }
        is Load.Ready -> CardsList(state.cards) { updated ->
            load = Load.Ready(updated)
            scope.launch(Dispatchers.IO) {
                writeLock.withLock {
                    runCatching { vault.save(updated) }.onFailure {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "Could not save the card", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardsList(cards: List<CreditCard>, onChange: (List<CreditCard>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { FinanceRepository.getInstance(context) }
    val methods by remember { repo.observeMethods() }.collectAsState(emptyList())
    val expenses by remember { repo.observeExpenses() }.collectAsState(emptyList())

    /** Position on the ring, in cards. Unbounded; wraps by modulo. */
    val position = remember { Animatable(0f) }
    var flippedId by remember { mutableStateOf<String?>(null) }
    var revealedId by remember { mutableStateOf<String?>(null) }
    var secondsLeft by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<CreditCard?>(null) }
    var deleting by remember { mutableStateOf<CreditCard?>(null) }

    val n = cards.size
    val current = if (n == 0) 0 else position.value.roundToInt().mod(n)
    val card = cards.getOrNull(current)

    fun hide() { flippedId = null; revealedId = null }
    fun spinTo(target: Float) { hide(); scope.launch { position.animateTo(target, tween(420)) } }
    fun jumpTo(index: Int) { hide(); scope.launch { position.snapTo(index.toFloat()) } }

    LaunchedEffect(revealedId) {
        if (revealedId == null) return@LaunchedEffect
        secondsLeft = REVEAL_SECONDS
        while (secondsLeft > 0) { delay(1000); secondsLeft-- }
        revealedId = null
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) hide() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    fun flip(target: CreditCard) {
        revealedId = null
        flippedId = if (flippedId == target.id) null else target.id
    }

    fun unlockCvv(target: CreditCard) {
        if (revealedId != target.id) askFingerprint(context, "To show the CVV") { revealedId = target.id }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                FinBody("My cards")
                val banks = cards.map { it.bank }.distinct().size
                FinHint("$n ${if (n == 1) "card" else "cards"} · $banks ${if (banks == 1) "bank" else "banks"}")
            }

            if (card == null) {
                Box(Modifier.fillMaxWidth().height(230.dp), contentAlignment = Alignment.Center) {
                    FinHint("No cards yet. Tap “Add card”.")
                }
            } else {
                Carousel(
                    cards = cards,
                    position = position.value,
                    flippedId = flippedId,
                    revealedId = revealedId,
                    secondsLeft = secondsLeft,
                    onDrag = { delta -> hide(); scope.launch { position.snapTo(position.value + delta) } },
                    onDragEnd = { velocity ->
                        // A flick carries to the next card even if the drag itself was short.
                        val target = (position.value - velocity.coerceIn(-1500f, 1500f) / 3000f).roundToInt()
                        spinTo(target.toFloat())
                    },
                    onTap = { index, offset ->
                        if (index == current) flip(cards[index]) else spinTo((position.value + offset).roundToInt().toFloat())
                    },
                    onCvv = ::unlockCvv
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    cards.indices.forEach { i ->
                        Box(
                            Modifier.padding(horizontal = 3.dp).size(if (i == current) 18.dp else 6.dp, 6.dp)
                                .background(if (i == current) AccentBlue else DarkSurfaceElevated, CircleShape)
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    FinChip("Flip", false) { flip(card) }
                    FinChip("Copy", false) { copyNumber(context, card) }
                    FinChip("Edit", false) { hide(); editing = card }
                    FinChip("Delete", false) { hide(); deleting = card }
                }
                Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FeeCard(card, waiverSpendPaise(card, expenses))
                    DetailsCard(card, methods.firstOrNull { it.id == card.methodId }?.let { it.name to it.statementDay })
                }
            }
            Spacer(Modifier.height(96.dp).navigationBarsPadding())
        }

        ExtendedFloatingActionButton(
            onClick = { hide(); editing = CreditCard() },
            containerColor = AccentBlue, contentColor = Color.White,
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp)
        ) { Text("+ Add card", fontFamily = FontFamily.Monospace) }
    }

    editing?.let { open ->
        val index = cards.indexOfFirst { it.id == open.id }
        CardEditor(open, isNew = index < 0, methods = methods, onDismiss = { editing = null }, onSave = { saved ->
            editing = null
            if (index < 0) {
                onChange(cards + saved)
                jumpTo(cards.size)
            } else {
                onChange(cards.map { if (it.id == saved.id) saved else it })
            }
        })
    }

    deleting?.let { doomed ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = DarkSurface,
            title = { Text("Delete ${doomed.name}?", color = TextPrimary, fontFamily = FontFamily.Monospace) },
            text = { FinBody("It is removed from this phone. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    val index = cards.indexOfFirst { it.id == doomed.id }
                    onChange(cards.filterNot { it.id == doomed.id })
                    jumpTo((index - 1).coerceAtLeast(0))
                }) { Text("Delete", color = AccentRed, fontFamily = FontFamily.Monospace) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Keep it", color = TextSecondary, fontFamily = FontFamily.Monospace) }
            }
        )
    }
}

/** Cards on a ring: the front one faces you, neighbours turn away and fade. */
@Composable
private fun Carousel(
    cards: List<CreditCard>,
    position: Float,
    flippedId: String?,
    revealedId: String?,
    secondsLeft: Int,
    onDrag: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onTap: (index: Int, offset: Float) -> Unit,
    onCvv: (CreditCard) -> Unit
) {
    val density = LocalDensity.current
    val step = with(density) { 200.dp.toPx() }
    val spacing = with(density) { 205.dp.toPx() }
    val n = cards.size

    val sway by rememberInfiniteTransition(label = "sway").animateFloat(
        initialValue = -1f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4400, easing = LinearEasing), RepeatMode.Reverse), label = "sway"
    )

    Box(
        Modifier.fillMaxWidth().height(240.dp).draggable(
            orientation = Orientation.Horizontal,
            state = rememberDraggableState { onDrag(-it / step) },
            onDragStopped = { velocity -> onDragEnd(velocity) }
        ),
        contentAlignment = Alignment.Center
    ) {
        cards.forEachIndexed { index, card ->
            // Shortest way round the ring.
            val offset = (index - position + n / 2f).mod(n.toFloat()) - n / 2f
            val away = abs(offset)
            if (away < 1.8f) key(card.id) {
                val flip by animateFloatAsState(if (flippedId == card.id) 180f else 0f, tween(600), label = "flip")
                val resting = away < 0.01f && flippedId != card.id
                Box(
                    Modifier
                        .zIndex(-away)
                        .graphicsLayer {
                            translationX = offset * spacing
                            val scale = 1100f / (1100f + 170f * away)
                            scaleX = scale
                            scaleY = scale
                            alpha = 1f - away * 0.42f
                            rotationY = -offset.coerceIn(-1.5f, 1.5f) * 42f + flip + if (resting) sway * 6f else 0f
                            cameraDistance = 14f * this.density
                        }
                        .clickable(remember { MutableInteractionSource() }, indication = null) { onTap(index, offset) }
                ) {
                    if (flip <= 90f) {
                        CardFront(card)
                    } else {
                        Box(Modifier.graphicsLayer { rotationY = 180f }) {
                            CardBack(card, card.cvv.takeIf { revealedId == card.id }, secondsLeft) {
                                if (flippedId == card.id) onCvv(card)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeeCard(card: CreditCard, spentPaise: Long) {
    FinCard {
        FinLabel("Fee")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (card.feeRupees == 0L) Pill("Lifetime free", AccentGreen)
            else Pill("${formatRupees(card.feeRupees * 100)} + GST a year", AccentOrange)
            if (card.secured) Pill("Secured card", AccentBlue)
            if (card.waiverRupees > 0) Pill("Waived at ${formatRupees(card.waiverRupees * 100)}", TextSecondary)
        }
        if (card.waiverRupees > 0) {
            val target = card.waiverRupees * 100
            if (card.methodId == null) {
                FinHint("To track the waiver, tap Edit and pick the Finance method for this card.")
            } else {
                Box(Modifier.fillMaxWidth().height(8.dp).background(DarkSurfaceElevated, CircleShape)) {
                    Box(
                        Modifier.fillMaxWidth((spentPaise.toFloat() / target).coerceIn(0f, 1f)).height(8.dp)
                            .background(if (spentPaise >= target) AccentGreen else AccentOrange, CircleShape)
                    )
                }
                val since = card.yearStartMonth?.let { "since " + Month.of(it).getDisplayName(TextStyle.SHORT, Locale.US) } ?: "in the last 12 months"
                FinHint(
                    if (spentPaise >= target) "${formatRupees(spentPaise)} logged $since. Waiver reached."
                    else "${formatRupees(spentPaise)} logged $since · ${formatRupees(target - spentPaise)} to go. The bank may not count every spend."
                )
            }
        }
    }
}

@Composable
private fun Pill(text: String, color: Color) {
    val shape = RoundedCornerShape(14.dp)
    Text(
        text, color = TextPrimary, fontFamily = FontFamily.Monospace,
        fontSize = with(LocalDensity.current) { 12.dp.toSp() },
        modifier = Modifier.background(color.copy(alpha = 0.2f), shape).padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

/** [method] is the linked Finance method's name and statement day. */
@Composable
private fun DetailsCard(card: CreditCard, method: Pair<String, Int?>?) {
    val statement = card.statementDay ?: method?.second
    val rows = listOf(
        "Bank" to card.bank.label,
        "Network" to card.network,
        "Credit limit" to card.limit,
        "Statement day" to (statement?.let { "Day $it of the month" } ?: ""),
        "Finance method" to (method?.first ?: ""),
        "Notes" to card.notes
    ).filter { it.second.isNotEmpty() }
    FinCard {
        FinLabel("Details")
        rows.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FinHint(label)
                Text(
                    value, color = TextPrimary, fontFamily = FontFamily.Monospace,
                    fontSize = with(LocalDensity.current) { 13.dp.toSp() },
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

private fun copyNumber(context: Context, card: CreditCard) {
    if (card.number.isEmpty()) {
        Toast.makeText(context, "No card number yet. Tap Edit to add it.", Toast.LENGTH_SHORT).show()
        return
    }
    val clip = ClipData.newPlainText("Card number", card.number)
    // Keeps the number out of the clipboard preview (Android 13+).
    clip.description.extras = PersistableBundle().apply {
        putBoolean("android.content.extra.IS_SENSITIVE", true)
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    Toast.makeText(context, "Card number copied", Toast.LENGTH_SHORT).show()
}
