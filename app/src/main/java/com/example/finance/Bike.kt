package com.example.finance

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Bike tab maths: oil-change progress, service countdown and the km/L of a fill typed with an odometer.
 * Pure functions, no Android, so they are unit-tested directly.
 */
object Bike {
    const val DEFAULT_OIL_INTERVAL_KM = 5000
    /** The oil gauge turns orange from this share of the interval. */
    const val OIL_WARN_SHARE = 0.75

    enum class Level { OK, SOON, OVERDUE }

    data class OilStatus(
        /** Odometer at which the oil is next due. */
        val nextKm: Double,
        /** Negative once overdue. */
        val kmLeft: Double,
        val usedKm: Double,
        val intervalKm: Double,
        /** 0..1 progress through the interval (clamped). */
        val share: Double,
        val level: Level
    )

    /** Null until both the current odometer and the last oil change reading are known. */
    fun oilStatus(v: VehicleEntity): OilStatus? {
        val odo = v.odometerKm ?: return null
        val last = v.lastOilKm ?: return null
        val interval = v.oilIntervalKm.coerceAtLeast(1).toDouble()
        val next = v.nextOilKm ?: (last + interval)
        val span = (next - last).takeIf { it > 0 } ?: interval
        val used = odo - last
        val share = (used / span).coerceIn(0.0, 1.0)
        val left = next - odo
        val level = when {
            left < 0 -> Level.OVERDUE
            share >= OIL_WARN_SHARE -> Level.SOON
            else -> Level.OK
        }
        return OilStatus(next, left, used, span, share, level)
    }

    /** Whole days from [today] to the service date; negative once overdue. Null when no date is set. */
    fun daysToService(v: VehicleEntity, today: LocalDate = LocalDate.now()): Long? =
        v.serviceDueDate?.let { runCatching { ChronoUnit.DAYS.between(today, LocalDate.parse(it)) }.getOrNull() }

    fun daysSinceOil(v: VehicleEntity, today: LocalDate = LocalDate.now()): Long? =
        v.lastOilDate?.let { runCatching { ChronoUnit.DAYS.between(LocalDate.parse(it), today) }.getOrNull() }

    /** Service countdown colours: due within two weeks is "soon". */
    fun serviceLevel(days: Long): Level = when {
        days < 0 -> Level.OVERDUE
        days <= 14 -> Level.SOON
        else -> Level.OK
    }

    /** An odometer reading must be above the last one to mean anything. */
    fun odometerError(typed: Double?, current: Double?): String? = when {
        typed == null -> null
        typed <= 0 -> "Enter the odometer reading"
        current != null && typed <= current -> "Must be above the last reading"
        else -> null
    }

    /** km ridden since the last reading, or null when either side is unknown or not increasing. */
    fun tripKm(newOdometer: Double?, lastOdometer: Double?): Double? {
        if (newOdometer == null || lastOdometer == null) return null
        val trip = newOdometer - lastOdometer
        return trip.takeIf { it > 0 }
    }

    /** The trip is paired with the litres of the fill before it (the fuel actually burned). */
    fun kmPerLitre(tripKm: Double?, previousLitres: Double?): Double? {
        if (tripKm == null || previousLitres == null || previousLitres <= 0.0) return null
        return tripKm / previousLitres
    }
}
