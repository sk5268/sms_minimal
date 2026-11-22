package com.example.finance

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Expenses store their day as `yyyy-MM-dd` in local time. */
object FinanceDates {
    private val label = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.US)

    fun today(zone: ZoneId = ZoneId.systemDefault()): String = LocalDate.now(zone).toString()

    fun shift(day: String, days: Long): String = LocalDate.parse(day).plusDays(days).toString()

    fun startOfDay(day: String, zone: ZoneId = ZoneId.systemDefault()): Long =
        LocalDate.parse(day).atStartOfDay(zone).toInstant().toEpochMilli()

    /** The local day a timestamp falls on. */
    fun dayOf(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toString()

    /** "Today", "Yesterday", or "Mon, 17 Nov". */
    fun label(day: String, today: String = today()): String = when (day) {
        today -> "Today"
        shift(today, -1) -> "Yesterday"
        else -> LocalDate.parse(day).format(label)
    }
}
