package com.example.bike

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.finance.Bike
import com.example.finance.ExpenseDraft
import com.example.finance.FinBody
import com.example.finance.FinanceRepository
import com.example.finance.Fuel
import com.example.finance.finFieldColors
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AccentGreen
import com.example.ui.theme.AccentRed
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * "Add fuel": amount and (optionally) the odometer, nothing else. Method, vehicle and who-it-is-for come from
 * [FinanceRepository.quickFuelDefaults]. Used by the floating [AddFuelActivity] and by the Bike tab.
 */
@Composable
fun AddFuelCard(onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val repo = remember { FinanceRepository.getInstance(context) }
    val scope = rememberCoroutineScope()
    var defaults by remember { mutableStateOf<FinanceRepository.QuickFuelDefaults?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var amount by remember { mutableStateOf("") }
    var odometer by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val amountFocus = remember { FocusRequester() }
    val odoFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { defaults = repo.quickFuelDefaults(); loaded = true }
    LaunchedEffect(loaded) { if (loaded) runCatching { amountFocus.requestFocus() } }

    val d = defaults
    val paise = ExpenseDraft.parsePaise(amount)?.takeIf { it > 0 }
    val odo = ExpenseDraft.parseNumber(odometer)
    val odoError = if (d == null) null else Bike.odometerError(odo, d.vehicle.odometerKm)
    val litres = if (d != null && paise != null) Fuel.litres(paise, d.pricePerLitre) else null
    val trip = if (d != null && odoError == null) Bike.tripKm(odo, d.vehicle.odometerKm) else null
    val kmpl = Bike.kmPerLitre(trip, d?.previousLitres)
    val canSave = d != null && paise != null && odoError == null && !saving

    fun save() {
        if (!canSave) return
        saving = true; error = null
        scope.launch {
            when (val r = repo.saveQuickFuel(amount, odometer)) {
                is FinanceRepository.QuickFuelResult.Saved -> {
                    val parts = buildList {
                        add("Saved ₹${amount.trim()}")
                        add(String.format(Locale.US, "%.1f L", r.litres))
                        r.kmPerLitre?.let { add(String.format(Locale.US, "%.1f km/L", it)) }
                    }
                    Toast.makeText(context.applicationContext, parts.joinToString(" · "), Toast.LENGTH_SHORT).show()
                    onFinished()
                }
                is FinanceRepository.QuickFuelResult.Failed -> { error = r.message; saving = false }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(DarkSurface, RoundedCornerShape(26.dp))
            .border(1.dp, Color(0x18FFFFFF), RoundedCornerShape(26.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("⛽ Add fuel", color = TextPrimary, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            if (d != null) {
                Text(
                    buildString {
                        append(d.vehicle.name)
                        d.vehicle.odometerKm?.let { append(" · last ${km(it)} km") }
                    },
                    color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 10.sp
                )
            }
        }

        if (loaded && d == null) {
            FinBody("Add a vehicle and a Fuel category in Finance setup first.", color = AccentRed)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter { c -> c.isDigit() || c == '.' }; error = null },
                    label = { Text("Amount ₹", fontFamily = FontFamily.Monospace) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { odoFocus.requestFocus() }),
                    modifier = Modifier.weight(1f).focusRequester(amountFocus),
                    colors = finFieldColors()
                )
                OutlinedTextField(
                    value = odometer,
                    onValueChange = { odometer = it.filter { c -> c.isDigit() || c == '.' }; error = null },
                    label = { Text("Odometer km", fontFamily = FontFamily.Monospace) },
                    singleLine = true,
                    isError = odoError != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.weight(1f).focusRequester(odoFocus),
                    colors = finFieldColors()
                )
            }
            when {
                odoError != null -> FinBody("$odoError (${d?.vehicle?.odometerKm?.let(::km)} km)", color = AccentRed)
                error != null -> FinBody(error!!, color = AccentRed)
                litres != null -> Column {
                    FinBody(String.format(Locale.US, "%.2f L @ ₹%s/L", litres, trimZero(d!!.pricePerLitre)))
                    when {
                        trip != null && kmpl != null -> FinBody("trip ${km(trip)} km · ${String.format(Locale.US, "%.1f", kmpl)} km/L", color = AccentGreen)
                        trip != null -> FinBody("trip ${km(trip)} km")
                        else -> Text("odometer is optional", color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    }
                }
                else -> Text("Enter the amount you filled", color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Cancel", filled = false, enabled = true, modifier = Modifier.weight(1f)) { onFinished() }
            PillButton(if (saving) "Saving…" else "Save", filled = true, enabled = canSave, modifier = Modifier.weight(1.6f)) { save() }
        }
    }
}

@Composable
internal fun PillButton(text: String, filled: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(23.dp)
    Box(
        modifier = modifier
            .height(46.dp)
            .background(if (!filled) Color.Transparent else if (enabled) AccentBlue else Color(0xFF2A2D36), shape)
            .border(1.dp, if (filled) Color.Transparent else Color(0xFF3A3D46), shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp,
            color = if (filled) (if (enabled) Color.White else Color(0xFF6D707A)) else TextSecondary
        )
    }
}

internal fun km(v: Double): String = String.format(Locale("en", "IN"), "%,d", Math.round(v))
private fun trimZero(v: Double) = if (v % 1.0 == 0.0) v.toLong().toString() else String.format(Locale.US, "%.1f", v)
