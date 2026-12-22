package com.example.cards

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.finance.FinBody
import com.example.finance.FinChip
import com.example.finance.FinHint
import com.example.finance.FinLabel
import com.example.finance.PaymentMethodEntity
import com.example.finance.finFieldColors
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AccentRed
import com.example.ui.theme.DarkSurface
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/** Shows digits in groups of four while the value stays digits only. */
private val cardNumberGroups = VisualTransformation { text ->
    val length = text.length
    TransformedText(
        androidx.compose.ui.text.AnnotatedString(groupDigits(text.text)),
        object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset + if (offset == 0) 0 else (offset - 1) / 4
            override fun transformedToOriginal(offset: Int) = (offset - offset / 5).coerceIn(0, length)
        }
    )
}

@Composable
private fun Field(
    value: String,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    number: Boolean = false,
    secret: Boolean = false,
    visual: VisualTransformation = VisualTransformation.None,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier, singleLine = true,
        label = { Text(label, fontFamily = FontFamily.Monospace) },
        keyboardOptions = KeyboardOptions(
            keyboardType = when {
                secret -> KeyboardType.NumberPassword
                number -> KeyboardType.Number
                else -> KeyboardType.Text
            },
            autoCorrectEnabled = false
        ),
        visualTransformation = if (secret) PasswordVisualTransformation() else visual,
        colors = finFieldColors()
    )
}

private fun digits(text: String, max: Int) = text.filter { it in '0'..'9' }.take(max)

/** Add ([isNew]) or edit a card. The stored CVV is only loaded into the field after a fingerprint. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CardEditor(
    card: CreditCard,
    isNew: Boolean,
    methods: List<PaymentMethodEntity>,
    onSave: (CreditCard) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    // Plain remember, never rememberSaveable: card details must not land in the saved instance state.
    var draft by remember { mutableStateOf(card) }
    var expiry by remember { mutableStateOf(card.expiry.filter(Char::isDigit)) }
    var fee by remember { mutableStateOf(card.feeRupees.takeIf { it > 0 }?.toString().orEmpty()) }
    var waiver by remember { mutableStateOf(card.waiverRupees.takeIf { it > 0 }?.toString().orEmpty()) }
    var statement by remember { mutableStateOf(card.statementDay?.toString().orEmpty()) }
    var paid by remember { mutableStateOf(card.feeRupees > 0) }
    var cvvUnlocked by remember { mutableStateOf(isNew || card.cvv.isEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    fun save() {
        if (paid && (fee.toLongOrNull() ?: 0) <= 0) { error = "Enter the yearly fee"; return }
        val result = draft.copy(
            name = draft.name.trim(),
            expiry = if (expiry.length > 2) expiry.take(2) + "/" + expiry.drop(2) else expiry,
            feeRupees = if (paid) fee.toLong() else 0,
            waiverRupees = if (paid) waiver.toLongOrNull() ?: 0 else 0,
            statementDay = statement.toIntOrNull(),
            limit = draft.limit.trim(),
            notes = draft.notes.trim()
        )
        error = result.validate()
        if (error == null) onSave(result)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = DarkSurface
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FinBody(if (isNew) "Add card" else "Edit card")

            FinLabel("Bank")
            Bank.entries.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { bank ->
                        val shape = RoundedCornerShape(12.dp)
                        Box(
                            Modifier.weight(1f).height(42.dp).background(Color.White, shape)
                                .border(3.dp, if (draft.bank == bank) AccentBlue else Color.White, shape)
                                .clickable { draft = draft.copy(bank = bank) }.padding(7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(painterResource(bank.logo), bank.label, contentScale = ContentScale.Fit)
                        }
                    }
                }
            }

            Field(draft.name, "Card name") { draft = draft.copy(name = it); error = null }
            Field(draft.number, "Card number", number = true, visual = cardNumberGroups) {
                draft = draft.copy(number = digits(it, 19)); error = null
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Field(
                    expiry, "Expiry MMYY", Modifier.weight(1f), number = true,
                    visual = { t ->
                        TransformedText(
                            androidx.compose.ui.text.AnnotatedString(if (t.length > 2) t.text.take(2) + "/" + t.text.drop(2) else t.text),
                            object : OffsetMapping {
                                override fun originalToTransformed(offset: Int) = if (offset > 2) offset + 1 else offset
                                override fun transformedToOriginal(offset: Int) = if (offset > 2) offset - 1 else offset
                            }
                        )
                    }
                ) { expiry = digits(it, 4); error = null }
                if (cvvUnlocked) {
                    Field(draft.cvv, "CVV", Modifier.weight(1f), secret = true) { draft = draft.copy(cvv = digits(it, 4)); error = null }
                } else {
                    Box(Modifier.weight(1f)) {
                        FinChip("🔒 CVV ••• unlock", false) { askFingerprint(context, "To change the CVV") { cvvUnlocked = true } }
                    }
                }
            }

            FinLabel("Network")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CARD_NETWORKS.forEach { n ->
                    FinChip(n, draft.network == n) { draft = draft.copy(network = if (draft.network == n) "" else n) }
                }
            }

            FinLabel("Fee")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FinChip("Lifetime free", !paid) { paid = false; error = null }
                FinChip("Annual fee", paid) { paid = true }
            }
            if (paid) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(fee, "Fee ₹ (+ GST)", Modifier.weight(1f), number = true) { fee = digits(it, 7); error = null }
                    Field(waiver, "Waived at ₹", Modifier.weight(1f), number = true) { waiver = digits(it, 9) }
                }
                if (waiver.isNotEmpty()) {
                    FinLabel("Card year starts in")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..12).forEach { m ->
                            FinChip(Month.of(m).getDisplayName(TextStyle.SHORT, Locale.US), draft.yearStartMonth == m) {
                                draft = draft.copy(yearStartMonth = if (draft.yearStartMonth == m) null else m)
                            }
                        }
                    }
                    FinLabel("Count spends logged in Finance as")
                    val credit = methods.filter { it.type == com.example.finance.MethodType.CREDIT && (!it.archived || it.id == draft.methodId) }
                    if (credit.isEmpty()) FinHint("Add a credit method in Finance setup to track the waiver.")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        credit.forEach { m ->
                            FinChip(m.name, draft.methodId == m.id) {
                                draft = draft.copy(methodId = if (draft.methodId == m.id) null else m.id)
                            }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(draft.limit, "Credit limit", Modifier.weight(1f)) { draft = draft.copy(limit = it) }
                Field(statement, "Statement day", Modifier.weight(1f), number = true) { statement = digits(it, 2); error = null }
            }
            FinChip("Secured card", draft.secured) { draft = draft.copy(secured = !draft.secured) }

            FinLabel("Colour")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CARD_THEMES.indices.forEach { i ->
                    val shape = RoundedCornerShape(7.dp)
                    Box(
                        Modifier.size(36.dp, 26.dp).background(cardBrush(i), shape)
                            .border(2.dp, if (draft.theme == i) Color.White else Color.White.copy(alpha = 0.15f), shape)
                            .clickable { draft = draft.copy(theme = i) }
                    )
                }
            }

            Field(draft.notes, "Notes") { draft = draft.copy(notes = it) }
            error?.let { FinBody(it, color = AccentRed) }
            Button(
                onClick = ::save, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
            ) { Text("Save card", fontFamily = FontFamily.Monospace) }
        }
    }
}
