package com.example

import com.example.finance.CategoryEntity
import com.example.finance.CategoryKind
import com.example.finance.DayState
import com.example.finance.ExpenseEntity
import com.example.finance.FinanceSummary
import com.example.finance.FinanceSummary.DayMark
import com.example.finance.ForOptionEntity
import com.example.finance.MethodType
import com.example.finance.PaymentMethodEntity
import com.example.finance.PersonEntity
import com.example.finance.VehicleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FinanceSummaryTest {
    private val me = PersonEntity(1, "Me", isSelf = true)
    private val dad = PersonEntity(2, "Dad", sortOrder = 1)
    private val sis = PersonEntity(3, "Sister", sortOrder = 2)
    private val people = listOf(dad, me, sis)
    private val fors = listOf(ForOptionEntity(1, "Me", 1, 0), ForOptionEntity(2, "Home", 2, 0))
    private val methods = listOf(PaymentMethodEntity(1, "CC", MethodType.CREDIT), PaymentMethodEntity(2, "Debit", MethodType.DEBIT))
    private val food = CategoryEntity(1, "Food", 0)
    private val petrol = CategoryEntity(2, "Petrol", 0, kind = CategoryKind.FUEL)
    private val cats = listOf(food, petrol)
    private val nov = YearMonth.of(2026, 11)
    private var n = 0
    private fun e(rupees: Long, day: String, method: Long = 1, forId: Long = 1, cat: Long = 1, vehicle: Long? = null, deleted: Boolean = false) =
        ExpenseEntity("${n++}", rupees * 100, day, method, forId, cat, vehicleId = vehicle, litres = vehicle?.let { rupees / 100.0 }, deletedAt = if (deleted) 1 else null)

    private val ledger = listOf(
        e(500, "2026-11-02"), e(200, "2026-11-03", method = 2), e(1_000, "2026-11-03", forId = 2),
        e(300, "2026-11-04", forId = 2, method = 2, cat = 2, vehicle = 9), e(999, "2026-11-05", deleted = true),
        e(400, "2026-10-30"), e(250, "2026-06-01", forId = 2)
    )

    @Test
    fun personTotalsSelfFirstSplitByMethod() {
        val t = FinanceSummary.personTotals(ledger, nov, people, fors, methods)
        assertEquals(listOf("Me", "Dad"), t.map { it.person.name }) // Sister has nothing, so hidden
        assertEquals(50_000L to 20_000L, t[0].creditPaise to t[0].debitPaise)
        assertEquals(100_000L to 30_000L, t[1].creditPaise to t[1].debitPaise)
    }

    @Test
    fun perPaymentBearerOverridesTheForOption() {
        val paidByDad = e(700, "2026-11-02").copy(bearerId = 2)
        val t = FinanceSummary.personTotals(listOf(paidByDad), nov, people, fors, methods)
        assertEquals(70_000L, t.single { it.person.id == 2L }.totalPaise)
        assertEquals(0L, t.single { it.person.id == 1L }.totalPaise)
        assertEquals(listOf(paidByDad), FinanceSummary.apply(listOf(paidByDad), FinanceSummary.Filter(personId = 2), fors))
    }

    @Test
    fun categoryBarsLargestFirst() {
        val bars = FinanceSummary.categoryBars(ledger, nov, 2, fors, cats)
        assertEquals(listOf("Food" to 100_000L, "Petrol" to 30_000L), bars.map { it.first.name to it.second })
    }

    @Test
    fun trendSixMonthsOldestFirst() {
        val t = FinanceSummary.trend(ledger, nov, fors)
        assertEquals(YearMonth.of(2026, 6), t.first().month)
        assertEquals(nov, t.last().month)
        assertEquals(mapOf(1L to 70_000L, 2L to 130_000L), t.last().byPerson)
        assertEquals(25_000L, t.first().totalPaise)
    }

    @Test
    fun dayStripMarks() {
        val marks = FinanceSummary.dayStrip(
            nov, today = "2026-11-06", firstDay = "2026-11-02",
            daysWithEntries = setOf("2026-11-02", "2026-11-03"),
            statuses = mapOf("2026-11-04" to DayState.CLOSED_NOTHING)
        ).toMap()
        assertEquals(DayMark.NOT_TRACKED, marks["2026-11-01"])
        assertEquals(DayMark.LOGGED, marks["2026-11-02"])
        assertEquals(DayMark.NOTHING, marks["2026-11-04"])
        assertEquals(DayMark.OPEN, marks["2026-11-05"])
        assertEquals(DayMark.FUTURE, marks["2026-11-07"])
        assertEquals(30, marks.size)
    }

    @Test
    fun fuelPerVehicleAndFilters() {
        val fuel = FinanceSummary.fuel(ledger, listOf(VehicleEntity(9, "Scooter", 2), VehicleEntity(8, "Bike", 1)), cats, nov)
        assertEquals(1, fuel[0].second.fills)
        assertEquals(30_000L, fuel[0].second.monthSpendPaise)
        assertEquals(0, fuel[1].second.fills)

        val dadDebit = FinanceSummary.apply(ledger, FinanceSummary.Filter(personId = 2, methodId = 2), fors)
        assertEquals(listOf(30_000L), dadDebit.map { it.amountPaise })
        assertTrue(FinanceSummary.Filter(categoryId = 1).active)
    }
}
