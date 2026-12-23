package com.example.bike

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.finance.Bike
import com.example.finance.ExpenseEntity
import com.example.finance.FinBody
import com.example.finance.FinCard
import com.example.finance.FinChip
import com.example.finance.FinLabel
import com.example.finance.FinanceDates
import com.example.finance.FinanceRepository
import com.example.finance.Fuel
import com.example.finance.CategoryKind
import com.example.finance.VehicleEntity
import com.example.finance.formatRupees
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AccentGreen
import com.example.ui.theme.AccentOrange
import com.example.ui.theme.AccentRed
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.BorderColor
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Which vehicles get the Xtreme 125R turntable: a lone vehicle, or any whose name says so. */
internal object BikeModel {
    fun appliesTo(vehicle: VehicleEntity, activeCount: Int): Boolean =
        activeCount == 1 || vehicle.name.contains("xtreme", ignoreCase = true)
}

/** One fill with the km/L it earned: the trip typed at this fill over the litres of the fill before it. */
internal data class FillRow(val expense: ExpenseEntity, val kmPerLitre: Double?)

internal fun fillRows(fuelExpenses: List<ExpenseEntity>): List<FillRow> {
    val asc = fuelExpenses.sortedWith(compareBy({ it.spentOn }, { it.createdAt }))
    return asc.mapIndexed { i, e -> FillRow(e, Bike.kmPerLitre(e.tripKm, asc.getOrNull(i - 1)?.litres)) }.reversed()
}

@Composable
fun BikeScreen() {
    val context = LocalContext.current
    val repo = remember { FinanceRepository.getInstance(context) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { repo.init() }

    val vehicles by repo.observeVehicles().collectAsState(initial = emptyList())
    val expenses by repo.observeExpenses().collectAsState(initial = emptyList())
    val categories by repo.observeCategories().collectAsState(initial = emptyList())

    val active = vehicles.filterNot { it.archived }
    var selectedId by rememberSaveable { mutableLongStateOf(-1L) }
    val vehicle = active.firstOrNull { it.id == selectedId } ?: active.firstOrNull()
    var showService by rememberSaveable { mutableStateOf(false) }
    var showAddFuel by rememberSaveable { mutableStateOf(false) }

    if (vehicle == null) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            FinBody("Add your bike under Finance → Setup → Vehicles and it shows up here.", color = TextSecondary)
        }
        return
    }

    val fuelCategoryIds = remember(categories) { categories.filter { it.kind == CategoryKind.FUEL }.map { it.id }.toSet() }
    val fills = remember(expenses, vehicle.id, fuelCategoryIds) {
        expenses.filter { it.deletedAt == null && it.vehicleId == vehicle.id && it.categoryId in fuelCategoryIds }
    }
    val rows = remember(fills) { fillRows(fills) }
    val stats = remember(fills) {
        val monthStart = LocalDate.now().withDayOfMonth(1)
        Fuel.stats(
            fills.map { Fuel.Fill(FinanceDates.startOfDay(it.spentOn), it.amountPaise, it.litres, it.tripKm) },
            FinanceDates.startOfDay(monthStart.toString()), FinanceDates.startOfDay(monthStart.plusMonths(1).toString())
        )
    }
    val oil = Bike.oilStatus(vehicle)

    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(top = 6.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (active.size > 1) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    active.forEach { v -> FinChip(v.name, selected = v.id == vehicle.id) { selectedId = v.id } }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top
            ) {
                Text(vehicle.name, color = TextPrimary, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.clickable { showService = true }) {
                    Text(
                        vehicle.odometerKm?.let { "${km(it)} km" } ?: "— km",
                        color = TextPrimary, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 20.sp
                    )
                    Text(if (vehicle.odometerKm == null) "tap to set odometer" else "odometer", color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }

            if (BikeModel.appliesTo(vehicle, active.size)) BikeTurntable(Modifier.padding(horizontal = 4.dp), scrollPx = { scroll.value })

            FinCard(Modifier.padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    FinLabel("ENGINE OIL")
                    Text(
                        "Edit", color = AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(AccentBlue.copy(alpha = 0.12f))
                            .clickable { showService = true }.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
                if (oil == null) {
                    FinBody("Set your odometer and the last oil change to see when the next one is due.", color = TextSecondary)
                } else {
                    val color = levelColor(oil.level)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                        Text(
                            if (oil.kmLeft < 0) "${km(-oil.kmLeft)} km overdue" else "${km(oil.kmLeft)} km left",
                            color = if (oil.level == Bike.Level.OVERDUE) AccentRed else TextPrimary,
                            fontFamily = FontFamily.Monospace, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp
                        )
                        Text("next at ${km(oil.nextKm)} km", color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    }
                    ProgressBar(oil.share.toFloat(), color)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${km(oil.usedKm)} km since change", color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        Text("every ${km(oil.intervalKm)} km", color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    }
                }
                val daysSince = Bike.daysSinceOil(vehicle)
                KeyValue(
                    if (daysSince != null) "Changed $daysSince d ago" else "Last changed",
                    listOfNotNull(vehicle.lastOilDate?.let(::prettyDate), vehicle.lastOilKm?.let { "${km(it)} km" }).joinToString(" · ").ifBlank { "Not set" }
                )
                val days = Bike.daysToService(vehicle)
                KeyValue(
                    "Service due",
                    if (vehicle.serviceDueDate == null || days == null) "Not set"
                    else "${prettyDate(vehicle.serviceDueDate)} · " + when {
                        days < 0 -> "${-days} d overdue"
                        days == 0L -> "today"
                        else -> "in $days d"
                    },
                    valueColor = days?.let { levelColor(Bike.serviceLevel(it)) } ?: TextSecondary
                )
            }

            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("LAST", stats.lastKmpl?.let { "%.1f".format(Locale.US, it) } ?: "–", "km/L", Modifier.weight(1f))
                StatTile("AVERAGE", stats.avgKmpl?.let { "%.1f".format(Locale.US, it) } ?: "–", "km/L", Modifier.weight(1f))
                StatTile("THIS MONTH", formatRupees(stats.monthSpendPaise), null, Modifier.weight(1f))
            }

            FinCard(Modifier.padding(horizontal = 16.dp)) {
                FinLabel("RECENT FILLS")
                if (rows.isEmpty()) FinBody("No fills yet. Tap Add fuel.", color = TextSecondary)
                rows.take(5).forEachIndexed { i, r ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(BorderColor))
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            FinBody(buildString {
                                append(formatRupees(r.expense.amountPaise))
                                r.expense.litres?.let { append(" · ${"%.2f".format(Locale.US, it)} L") }
                            })
                            Text(
                                listOfNotNull(shortDate(r.expense.spentOn), r.expense.odometerKm?.let { "${km(it)} km" }).joinToString(" · "),
                                color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 10.sp
                            )
                        }
                        r.kmPerLitre?.let { Text("%.1f km/L".format(Locale.US, it), color = AccentGreen, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { showAddFuel = true },
            containerColor = AccentBlue, contentColor = Color.White,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)
        ) {
            Text("⛽ Add fuel", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
        }
    }

    if (showAddFuel) {
        Dialog(onDismissRequest = { showAddFuel = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.padding(14.dp)) { AddFuelCard(onFinished = { showAddFuel = false }) }
        }
    }
    if (showService) {
        ServiceSheet(
            vehicle = vehicle,
            onSave = { updated -> scope.launch { repo.saveVehicleService(updated) }; showService = false },
            onDismiss = { showService = false }
        )
    }
}

internal fun levelColor(level: Bike.Level): Color = when (level) {
    Bike.Level.OK -> AccentGreen
    Bike.Level.SOON -> AccentOrange
    Bike.Level.OVERDUE -> AccentRed
}

private fun shortDate(iso: String): String =
    runCatching { LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)) }.getOrDefault(iso)

@Composable
private fun ProgressBar(share: Float, color: Color) {
    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF0E0F12))) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(8.dp).clip(RoundedCornerShape(4.dp)).background(color))
    }
}

@Composable
private fun KeyValue(key: String, value: String, valueColor: Color = TextPrimary) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(BorderColor))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(key, color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        Text(value, color = valueColor, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
}

@Composable
private fun StatTile(label: String, value: String, unit: String?, modifier: Modifier) {
    Column(
        modifier.background(DarkSurface, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(label, color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 9.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = TextPrimary, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            if (unit != null) Text(" $unit", color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        }
    }
}
