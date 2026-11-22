package com.example.finance

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AccentRed
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val cycleFmt = DateTimeFormatter.ofPattern("d MMM", Locale.US)
private fun cycleLabel(c: Settlement.Cycle) =
    "${LocalDate.parse(c.start).format(cycleFmt)} – ${LocalDate.parse(c.end).format(cycleFmt)}"

/**
 * One card per settlement-card cycle: who pays what toward the bill, the gap between the
 * bill and what was logged, and Mark settled (only when the gap is zero).
 */
@Composable
fun SettlementCard(
    method: PaymentMethodEntity,
    cycle: Settlement.Cycle,
    result: Settlement.Result,
    statement: StatementEntity?,
    cycleEntries: List<ExpenseEntity>,
    labelFor: (ExpenseEntity) -> String,
    isCurrent: Boolean,
    onPrev: () -> Unit,
    onNext: (() -> Unit)?,
    onSetBill: (Long?) -> Unit,
    onLogDifference: (Long) -> Unit,
    onSettled: (Boolean) -> Unit
) {
    var editingBill by remember { mutableStateOf(false) }
    var showEntries by remember { mutableStateOf(false) }
    val settled = statement?.settledAt != null

    FinCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { FinLabel("Settlement · ${method.name}") }
            NavText("‹", onPrev)
            FinHint(cycleLabel(cycle) + if (isCurrent) " · now" else "")
            if (onNext != null) NavText("›", onNext) else Spacer(Modifier.padding(horizontal = 14.dp))
        }

        Line("Logged on card", formatRupees(result.loggedOnCardPaise), onClick = { showEntries = true })
        Line(
            "Bill",
            result.billPaise?.let(::formatRupees) ?: "add",
            valueColor = if (result.billPaise == null) AccentBlue else TextPrimary,
            onClick = { editingBill = true }
        )

        result.gapPaise?.takeIf { it != 0L }?.let { gap ->
            FinBody(
                if (gap > 0) "${formatRupees(gap)} unaccounted" else "Logged ${formatRupees(-gap)} more than the bill",
                color = AccentRed
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ActionText("See entries") { showEntries = true }
                if (gap > 0) ActionText("Log the difference") { onLogDifference(gap) }
            }
        }

        Spacer(Modifier.padding(top = 2.dp))
        val bill = result.billPaise ?: result.loggedOnCardPaise
        result.shares.forEach { s ->
            val detail = if (s.debitPaise > 0) "card ${formatRupees(s.cardPaise)} + debit ${formatRupees(s.debitPaise)}" else null
            if (s.totalPaise > bill && bill > 0) {
                Line("${s.person.name} pays the full bill", formatRupees(bill), detail = "and owes you ${formatRupees(s.totalPaise - bill)}")
            } else {
                Line("${s.person.name} pays", formatRupees(s.totalPaise), detail = detail)
            }
        }
        when {
            result.selfPaysPaise >= 0 -> Line("You pay", formatRupees(result.selfPaysPaise), bold = true)
            result.shares.none { it.totalPaise > bill } -> Line("You are owed", formatRupees(-result.selfPaysPaise), bold = true)
        }
        if (result.billPaise == null) FinHint("Based on what you logged. Add the bill when the statement arrives.")

        val canSettle = result.gapPaise == 0L
        Text(
            when {
                settled -> "Settled · reopen"
                canSettle -> "Mark settled"
                else -> "Mark settled (add the bill and clear the gap first)"
            },
            color = if (settled || canSettle) AccentBlue else TextSecondary,
            fontFamily = FontFamily.Monospace, fontSize = 13.sp,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, (if (settled || canSettle) AccentBlue else TextSecondary).copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                .clickable(enabled = settled || canSettle) { onSettled(!settled) }
                .padding(12.dp)
        )
    }

    if (editingBill) BillDialog(result.billPaise, onDismiss = { editingBill = false }) { onSetBill(it); editingBill = false }

    if (showEntries) {
        AlertDialog(
            onDismissRequest = { showEntries = false },
            containerColor = DarkSurface,
            title = { Text("${method.name} · ${cycleLabel(cycle)}", fontFamily = FontFamily.Monospace, color = TextPrimary, fontSize = 15.sp) },
            text = {
                if (cycleEntries.isEmpty()) FinBody("Nothing logged on this card in this cycle.")
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(cycleEntries, key = { it.id }) { e ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Column(Modifier.weight(1f)) {
                                FinBody(labelFor(e))
                                FinHint(FinanceDates.label(e.spentOn))
                            }
                            FinBody(formatRupees(e.amountPaise))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showEntries = false }) { Text("Close", color = AccentBlue, fontFamily = FontFamily.Monospace) } }
        )
    }
}

@Composable
private fun BillDialog(current: Long?, onDismiss: () -> Unit, onSave: (Long?) -> Unit) {
    var text by remember { mutableStateOf(current?.let(::paiseToInput) ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkSurface,
        title = { Text("Statement amount", fontFamily = FontFamily.Monospace, color = TextPrimary, fontSize = 15.sp) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                label = { Text("Bill (₹)", fontFamily = FontFamily.Monospace) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = finFieldColors()
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(ExpenseDraft.parsePaise(text)?.takeIf { it > 0 }) }) {
                Text("Save", color = AccentBlue, fontFamily = FontFamily.Monospace)
            }
        },
        dismissButton = {
            if (current != null) TextButton(onClick = { onSave(null) }) { Text("Clear", color = AccentRed, fontFamily = FontFamily.Monospace) }
        }
    )
}

@Composable
private fun Line(
    label: String, value: String, detail: String? = null, bold: Boolean = false,
    valueColor: androidx.compose.ui.graphics.Color = TextPrimary, onClick: (() -> Unit)? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 4.dp)
    ) {
        Column(Modifier.weight(1f)) {
            FinBody(label, color = if (bold) TextPrimary else TextSecondary)
            detail?.let { FinHint(it) }
        }
        Text(value, color = valueColor, fontFamily = FontFamily.Monospace, fontSize = if (bold) 17.sp else 15.sp)
    }
}

@Composable
private fun NavText(s: String, onClick: () -> Unit) = Text(
    s, color = AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 20.sp,
    modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 10.dp)
)

@Composable
private fun ActionText(s: String, onClick: () -> Unit) = Text(
    s, color = AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
    modifier = Modifier.clickable(onClick = onClick).padding(vertical = 4.dp)
)
