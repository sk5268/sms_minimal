package com.example.finance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.BorderColor
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.DarkSurfaceElevated
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/** Small shared building blocks for the finance screens. */

@Composable
internal fun FinCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(DarkSurface, RoundedCornerShape(20.dp))
            .border(1.dp, BorderColor, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = { content() }
    )
}

@Composable
internal fun FinLabel(text: String) =
    Text(text, color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Medium)

@Composable
internal fun FinBody(text: String, modifier: Modifier = Modifier, color: Color = TextPrimary) =
    Text(text, modifier = modifier, color = color, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
internal fun FinHint(text: String) =
    Text(text, color = TextSecondary.copy(alpha = 0.8f), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)

@Composable
internal fun FinChip(text: String, selected: Boolean, accent: Color = AccentBlue, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Text(
        text = text,
        color = if (selected) TextPrimary else TextSecondary,
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .background(if (selected) accent.copy(alpha = 0.22f) else DarkSurfaceElevated, shape)
            .border(1.dp, if (selected) accent.copy(alpha = 0.8f) else BorderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

/** One row of single-choice chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChipRow(
    items: List<T>,
    selected: (T) -> Boolean,
    label: (T) -> String,
    accent: (T) -> Color = { AccentBlue },
    trailing: (@Composable () -> Unit)? = null,
    onPick: (T) -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item -> FinChip(label(item), selected(item), accent(item)) { onPick(item) } }
        trailing?.invoke()
    }
}

/** A value with a pen; tapping opens a dropdown. Sits on an existing line, so it costs no height. */
@Composable
internal fun <T> PenPicker(
    text: String,
    items: List<T>,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    onPick: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.clickable { open = true }
        ) {
            FinBody(text, color = AccentBlue)
            Icon(Icons.Filled.Edit, contentDescription = "Change", tint = AccentBlue, modifier = Modifier.size(14.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.background(DarkSurfaceElevated)) {
            items.forEach { item ->
                DropdownMenuItem(text = { FinBody(label(item)) }, onClick = { open = false; onPick(item) })
            }
        }
    }
}

@Composable
internal fun finFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    focusedBorderColor = AccentBlue,
    unfocusedBorderColor = BorderColor,
    focusedLabelColor = AccentBlue,
    unfocusedLabelColor = TextSecondary,
    cursorColor = AccentBlue
)

internal fun formatRupees(paise: Long): String {
    val sign = if (paise < 0) "-" else ""
    val abs = kotlin.math.abs(paise)
    val rupees = abs / 100
    val rest = abs % 100
    // Indian grouping (1,50,000) by hand: the JVM's en-IN NumberFormat groups in threes.
    val digits = rupees.toString()
    val grouped = if (digits.length <= 3) digits else {
        val head = digits.dropLast(3)
        head.reversed().chunked(2).joinToString(",").reversed() + "," + digits.takeLast(3)
    }
    return if (rest == 0L) "$sign₹$grouped" else "$sign₹$grouped.${"%02d".format(rest)}"
}

/** Paise back to the text the amount field shows ("1200.5" style, no grouping). */
internal fun paiseToInput(paise: Long): String {
    val rupees = paise / 100
    val rest = paise % 100
    return if (rest == 0L) rupees.toString() else "$rupees.${"%02d".format(rest)}"
}
