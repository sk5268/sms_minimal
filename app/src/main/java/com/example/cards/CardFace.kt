package com.example.cards

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Flat, muted two-tone colours; a card stores the index. */
internal val CARD_THEMES = listOf(
    0xFF17131F to 0xFF261C38, 0xFF111926 to 0xFF1D2A3D, 0xFF2A1114 to 0xFF43191F,
    0xFF0D2224 to 0xFF143538, 0xFF24111F to 0xFF3A1B31, 0xFF101C36 to 0xFF182C54, 0xFF17181B to 0xFF25272C
).map { (a, b) -> Color(a) to Color(b) }

internal fun cardBrush(theme: Int): Brush {
    val (a, b) = CARD_THEMES.getOrElse(theme) { CARD_THEMES.last() }
    return Brush.linearGradient(listOf(a, b), start = Offset.Zero, end = Offset.Infinite)
}

internal val CARD_WIDTH = 312.dp
internal val CARD_HEIGHT = 197.dp
private val cardShape = RoundedCornerShape(18.dp)

/** Card text keeps its size whatever the system font scale, so it cannot spill off the card. */
@Composable
private fun CardText(text: String, size: Int, modifier: Modifier = Modifier, alpha: Float = 1f, style: TextStyle = TextStyle.Default) {
    val fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { size.dp.toSp() }
    Text(
        text, modifier = modifier, color = Color.White.copy(alpha = alpha), fontSize = fontSize,
        maxLines = 1, overflow = TextOverflow.Ellipsis, style = style
    )
}

@Composable
internal fun BankBadge(bank: Bank, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.height(28.dp).background(Color.White, RoundedCornerShape(7.dp)).padding(horizontal = 7.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(painterResource(bank.logo), contentDescription = bank.label, contentScale = ContentScale.Fit, modifier = Modifier.height(18.dp).widthIn(max = 92.dp))
        // The SBI mark has no wordmark of its own.
        if (bank == Bank.SBI) Text(" SBI", color = Color(0xFF14244A), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun CardBase(card: CreditCard, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Box(
        Modifier.size(CARD_WIDTH, CARD_HEIGHT).clip(cardShape).background(cardBrush(card.theme))
            .border(1.dp, Color.White.copy(alpha = 0.08f), cardShape),
        content = content
    )
}

@Composable
internal fun CardFront(card: CreditCard) = CardBase(card) {
    BankBadge(card.bank, Modifier.align(Alignment.TopStart).padding(start = 18.dp, top = 16.dp))
    CardText(card.name, 12, Modifier.align(Alignment.TopEnd).padding(top = 22.dp, end = 18.dp).widthIn(max = 160.dp), alpha = 0.75f)
    CardText(
        card.groupedNumber, 18,
        Modifier.align(Alignment.BottomStart).padding(start = 22.dp, bottom = 46.dp),
        style = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Light, letterSpacing = 1.sp)
    )
    CardText(card.expiry.ifEmpty { "MM/YY" }, 12, Modifier.align(Alignment.BottomStart).padding(start = 22.dp, bottom = 18.dp), alpha = 0.7f)
    CardText(
        card.network, 15, Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 16.dp), alpha = 0.85f,
        style = TextStyle(fontStyle = FontStyle.Italic, fontWeight = FontWeight.SemiBold)
    )
}

/** [cvv] is null while locked. */
@Composable
internal fun CardBack(card: CreditCard, cvv: String?, secondsLeft: Int, onCvv: () -> Unit) = CardBase(card) {
    Box(Modifier.offset(y = 22.dp).fillMaxWidth().height(40.dp).background(Color.Black))
    Box(
        Modifier.align(Alignment.TopEnd).padding(top = 84.dp, end = 22.dp).size(88.dp, 36.dp)
            .background(Color.White, RoundedCornerShape(5.dp)).clickable(onClickLabel = "Show CVV", onClick = onCvv),
        contentAlignment = Alignment.Center
    ) {
        Text(
            when {
                cvv == null -> "🔒 •••"
                cvv.isEmpty() -> "not set"
                else -> cvv
            },
            color = Color(0xFF111111), fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold
        )
    }
    CardText(
        if (cvv == null) "CVV · tap to unlock" else "CVV · hides in ${secondsLeft}s", 9,
        Modifier.align(Alignment.TopEnd).padding(top = 126.dp, end = 22.dp), alpha = 0.6f
    )
    BankBadge(card.bank, Modifier.align(Alignment.BottomStart).padding(start = 18.dp, bottom = 14.dp))
    CardText(card.network, 9, Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 16.dp), alpha = 0.8f)
}
