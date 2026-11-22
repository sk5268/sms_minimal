package com.example.finance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.AccentRed
import com.example.ui.theme.BorderColor
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
private val shortMonthFmt = DateTimeFormatter.ofPattern("MMM", Locale.US)

/** Stable per-person colours without asking the owner to pick them. Self is always blue. */
internal fun personColor(person: PersonEntity?, index: Int): Color = when {
    person?.isSelf == true -> AccentBlue
    else -> listOf(Color(0xFFE0A84F), Color(0xFF7FC77A), Color(0xFFC77AB8), Color(0xFF6FC3C9), Color(0xFFD9776B))[index % 5]
}

@Composable
internal fun MonthHeader(month: YearMonth, canGoNext: Boolean, onPrev: () -> Unit, onNext: () -> Unit, onSetup: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Nav("‹", onPrev)
        Text(month.format(monthFmt), color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (canGoNext) Nav("›", onNext) else Spacer(Modifier.width(36.dp))
        Spacer(Modifier.weight(1f))
        Text(
            "Setup", color = AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
            modifier = Modifier.clickable(onClick = onSetup).padding(8.dp)
        )
    }
}

@Composable
private fun Nav(s: String, onClick: () -> Unit) = Text(
    s, color = AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 22.sp,
    modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 10.dp)
)

/** "Me ₹8,240 · Dad ₹11,900", each split into credit and debit. Tap to filter the entries. */
@Composable
internal fun PersonTotals(
    totals: List<FinanceSummary.PersonTotal>, colorOf: (PersonEntity) -> Color,
    selectedPersonId: Long?, onPick: (Long?) -> Unit
) {
    FinCard {
        FinLabel("Borne by")
        totals.forEach { t ->
            val selected = selectedPersonId == t.person.id
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (selected) Modifier.border(1.dp, colorOf(t.person).copy(alpha = 0.7f), RoundedCornerShape(10.dp)) else Modifier)
                    .clickable { onPick(if (selected) null else t.person.id) }
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Spacer(Modifier.size(10.dp).background(colorOf(t.person), CircleShape))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    FinBody(t.person.name)
                    FinHint("credit ${formatRupees(t.creditPaise)} · debit ${formatRupees(t.debitPaise)}")
                }
                Text(formatRupees(t.totalPaise), color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
            }
        }
    }
}

/** A dot per day: logged, nothing, open, or not tracked yet. */
@Composable
internal fun DayStrip(marks: List<Pair<String, FinanceSummary.DayMark>>, onDay: (String) -> Unit) {
    FinCard {
        FinLabel("Days")
        val weeks = marks.chunked(7)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            weeks.forEach { week ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    week.forEach { (day, mark) ->
                        val (fill, ring) = when (mark) {
                            FinanceSummary.DayMark.LOGGED -> AccentBlue to AccentBlue
                            FinanceSummary.DayMark.NOTHING -> TextSecondary.copy(alpha = 0.5f) to TextSecondary.copy(alpha = 0.5f)
                            FinanceSummary.DayMark.OPEN -> Color.Transparent to AccentRed
                            FinanceSummary.DayMark.NOT_TRACKED, FinanceSummary.DayMark.FUTURE -> Color.Transparent to BorderColor
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(30.dp)
                                .background(fill.copy(alpha = if (fill == AccentBlue) 0.25f else fill.alpha), CircleShape)
                                .border(1.dp, ring, CircleShape)
                                .clickable(enabled = mark != FinanceSummary.DayMark.FUTURE) { onDay(day) }
                        ) {
                            Text(day.takeLast(2).trimStart('0'), color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
        FinHint("Blue logged · grey nothing · red open. Tap an open day to log it.")
    }
}

/** Horizontal bars by category for one person. */
@Composable
internal fun WhereItWent(
    people: List<PersonEntity>, personId: Long, onPerson: (Long) -> Unit,
    bars: List<Pair<CategoryEntity, Long>>
) {
    FinCard {
        FinLabel("Where it went")
        if (people.size > 1) ChipRow(people, { it.id == personId }, { it.name }) { onPerson(it.id) }
        if (bars.isEmpty()) FinHint("Nothing this month.")
        val max = bars.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
        bars.forEach { (c, paise) ->
            Column(Modifier.padding(vertical = 3.dp)) {
                Row {
                    FinBody(c.name, modifier = Modifier.weight(1f))
                    FinBody(formatRupees(paise))
                }
                Box(Modifier.fillMaxWidth().height(6.dp).background(BorderColor.copy(alpha = 0.4f), RoundedCornerShape(3.dp))) {
                    Box(
                        Modifier.fillMaxWidth(paise.toFloat() / max).height(6.dp)
                            .background(Color(c.colorArgb), RoundedCornerShape(3.dp))
                    )
                }
            }
        }
    }
}

/** Six months, stacked by person. */
@Composable
internal fun Trend(stacks: List<FinanceSummary.MonthStack>, people: List<PersonEntity>, colorOf: (Long) -> Color, selected: YearMonth, onMonth: (YearMonth) -> Unit) {
    FinCard {
        FinLabel("Last 6 months")
        val max = stacks.maxOfOrNull { it.totalPaise }?.coerceAtLeast(1) ?: 1
        val order = people.map { it.id } + (-1L)
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.fillMaxWidth().height(140.dp)
        ) {
            stacks.forEach { s ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f).fillMaxHeight().clickable { onMonth(s.month) }
                ) {
                    Spacer(Modifier.weight(1f))
                    val frac = s.totalPaise.toFloat() / max
                    Column(Modifier.fillMaxWidth().height((110 * frac).dp.coerceAtLeast(if (s.totalPaise > 0) 2.dp else 0.dp))) {
                        order.reversed().forEach { pid ->
                            val v = s.byPerson[pid] ?: 0L
                            if (v > 0 && s.totalPaise > 0) {
                                Box(Modifier.fillMaxWidth().weight(v.toFloat() / s.totalPaise).background(colorOf(pid)))
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        s.month.format(shortMonthFmt), fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                        color = if (s.month == selected) TextPrimary else TextSecondary,
                        fontWeight = if (s.month == selected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
        val compact = stacks.lastOrNull()?.totalPaise ?: 0
        if (compact == 0L && stacks.all { it.totalPaise == 0L }) FinHint("Nothing logged yet.")
    }
}

@Composable
internal fun FuelCard(vehicle: VehicleEntity, stats: Fuel.Stats) {
    FinCard {
        FinLabel("Fuel · ${vehicle.name}")
        if (stats.fills == 0) {
            FinHint("No fills logged.")
            return@FinCard
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stat("this month", formatRupees(stats.monthSpendPaise))
            Stat("km/L", stats.avgKmpl?.let { "%.1f".format(Locale.US, it) } ?: "–")
            Stat("days/fill", stats.avgDaysBetweenFills?.let { "%.1f".format(Locale.US, it) } ?: "–")
            Stat("fills", stats.fills.toString())
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(value, color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 15.sp)
        FinHint(label)
    }
}

/** Person / method / category filter chips for the entries list. */
@Composable
internal fun EntryFilters(
    filter: FinanceSummary.Filter, people: List<PersonEntity>, methods: List<PaymentMethodEntity>,
    categories: List<CategoryEntity>, onChange: (FinanceSummary.Filter) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (people.size > 1) ChipRow(people, { it.id == filter.personId }, { it.name }) {
            onChange(filter.copy(personId = if (filter.personId == it.id) null else it.id))
        }
        if (methods.size > 1) ChipRow(methods, { it.id == filter.methodId }, { it.name }) {
            onChange(filter.copy(methodId = if (filter.methodId == it.id) null else it.id))
        }
        ChipRow(categories, { it.id == filter.categoryId }, { it.name }, { Color(it.colorArgb) }) {
            onChange(filter.copy(categoryId = if (filter.categoryId == it.id) null else it.id))
        }
        if (filter.active) {
            Text(
                "Clear filters", color = AccentBlue, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                modifier = Modifier.clickable { onChange(FinanceSummary.Filter()) }.padding(vertical = 4.dp)
            )
        }
    }
}
