package com.example.finance

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AccentRed
import com.example.ui.theme.BorderColor
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.OLEDBlack
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch

/**
 * Finance v2, milestone 1: the ledger on the new schema, the current setup, and Reset.
 * Quick-add, the daily nudge, settlement and charts arrive in later milestones.
 */
@Composable
fun FinanceScreen() {
    val context = LocalContext.current
    val repo = remember { FinanceRepository.getInstance(context) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { repo.init() }

    val expenses by repo.observeExpenses().collectAsState(initial = emptyList())
    val people by repo.observePeople().collectAsState(initial = emptyList())
    val forOptions by repo.observeForOptions().collectAsState(initial = emptyList())
    val categories by repo.observeCategories().collectAsState(initial = emptyList())
    val methods by repo.observeMethods().collectAsState(initial = emptyList())

    var showReset by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(OLEDBlack).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            Card {
                Label("Payments")
                if (expenses.isEmpty()) {
                    Hint("No payments logged yet. Quick logging and the 9 PM reminder come in the next update.")
                } else {
                    val categoryNames = categories.associate { it.id to it.name }
                    val forNames = forOptions.associate { it.id to it.name }
                    expenses.take(50).forEach { e ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Body("${categoryNames[e.categoryId] ?: "?"} · ${forNames[e.forId] ?: "?"}")
                                Hint(listOfNotNull(e.spentOn, e.note).joinToString(" · "))
                            }
                            Body(formatRupees(e.amountPaise))
                        }
                    }
                }
            }
        }

        item {
            Card {
                Label("Setup")
                Body("People: " + people.joinToString { if (it.isSelf) "${it.name} (you)" else it.name })
                Body("For: " + forOptions.filterNot { it.archived }.joinToString { it.name })
                Body("Paid with: " + methods.filterNot { it.archived }.joinToString {
                    if (it.type == MethodType.CREDIT && it.statementDay != null) "${it.name} (statement day ${it.statementDay})" else it.name
                })
                Body("Categories: " + categories.filterNot { it.archived }.joinToString { it.name })
                Hint("Editing setup comes with quick-add.")
            }
        }

        item {
            Card {
                Label("Danger zone")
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

        item { Spacer(Modifier.height(24.dp)) }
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
                Body(
                    "This permanently deletes $expenseCount logged payment${if (expenseCount == 1) "" else "s"}, " +
                        "closed days, statements and dismissed hints on this phone and in the cloud copy. " +
                        "It cannot be undone."
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { includeSetup = !includeSetup }
                ) {
                    Checkbox(
                        checked = includeSetup,
                        onCheckedChange = { includeSetup = it },
                        colors = CheckboxDefaults.colors(checkedColor = AccentRed, uncheckedColor = TextSecondary)
                    )
                    Body("Also reset setup (people, For options, categories, payment methods, vehicles)")
                }
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    singleLine = true,
                    label = { Text("Type RESET to confirm", fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedBorderColor = AccentRed,
                        unfocusedBorderColor = BorderColor,
                        focusedLabelColor = AccentRed,
                        unfocusedLabelColor = TextSecondary
                    )
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(includeSetup) }, enabled = armed) {
                Text(
                    "Delete everything",
                    color = if (armed) AccentRed else TextSecondary,
                    fontFamily = FontFamily.Monospace
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextPrimary, fontFamily = FontFamily.Monospace) }
        }
    )
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DarkSurface, RoundedCornerShape(20.dp))
            .border(1.dp, BorderColor, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = { content() }
    )
}

@Composable
private fun Label(text: String) =
    Text(text, color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Medium)

@Composable
private fun Body(text: String) =
    Text(text, color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
private fun Hint(text: String) =
    Text(text, color = TextSecondary.copy(alpha = 0.8f), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)

internal fun formatRupees(paise: Long): String {
    val rupees = paise / 100
    val rest = paise % 100
    // Indian grouping (1,50,000) by hand: the JVM's en-IN NumberFormat groups in threes.
    val digits = rupees.toString()
    val grouped = if (digits.length <= 3) digits else {
        val head = digits.dropLast(3)
        head.reversed().chunked(2).joinToString(",").reversed() + "," + digits.takeLast(3)
    }
    return if (rest == 0L) "₹$grouped" else "₹$grouped.${"%02d".format(rest)}"
}
