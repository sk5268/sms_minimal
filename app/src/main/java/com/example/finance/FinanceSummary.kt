package com.example.finance

import java.time.YearMonth

/** Numbers behind the Finance screen sections (plan §9). Pure; unit-tested. */
object FinanceSummary {

    fun monthOf(day: String): YearMonth = YearMonth.parse(day.take(7))
    fun inMonth(day: String, month: YearMonth) = day.startsWith(month.toString())

    data class PersonTotal(val person: PersonEntity, val creditPaise: Long, val debitPaise: Long) {
        val totalPaise get() = creditPaise + debitPaise
    }

    /** Who bore the month's spending, split by credit/debit. Self always first; others only if non-zero. */
    fun personTotals(
        expenses: List<ExpenseEntity>, month: YearMonth, people: List<PersonEntity>,
        forOptions: List<ForOptionEntity>, methods: List<PaymentMethodEntity>
    ): List<PersonTotal> {
        val bearer = forOptions.associate { it.id to it.personId }
        val credit = methods.filter { it.type == MethodType.CREDIT }.map { it.id }.toSet()
        val list = expenses.filter { it.deletedAt == null && inMonth(it.spentOn, month) }
        return people.sortedWith(compareByDescending<PersonEntity> { it.isSelf }.thenBy { it.sortOrder }.thenBy { it.id })
            .map { p ->
                val mine = list.filter { it.bearer(bearer) == p.id }
                PersonTotal(p, mine.filter { it.methodId in credit }.sumOf { it.amountPaise }, mine.filter { it.methodId !in credit }.sumOf { it.amountPaise })
            }
            .filter { it.person.isSelf || it.totalPaise > 0 }
    }

    /** Category totals for one person's month, largest first. */
    fun categoryBars(
        expenses: List<ExpenseEntity>, month: YearMonth, personId: Long,
        forOptions: List<ForOptionEntity>, categories: List<CategoryEntity>
    ): List<Pair<CategoryEntity, Long>> {
        val bearer = forOptions.associate { it.id to it.personId }
        val byId = categories.associateBy { it.id }
        return expenses
            .filter { it.deletedAt == null && inMonth(it.spentOn, month) && it.bearer(bearer) == personId }
            .groupBy { it.categoryId }
            .mapNotNull { (id, list) -> byId[id]?.let { it to list.sumOf { e -> e.amountPaise } } }
            .sortedByDescending { it.second }
    }

    data class MonthStack(val month: YearMonth, val byPerson: Map<Long, Long>) {
        val totalPaise get() = byPerson.values.sum()
    }

    /** The [months] months ending at [end], oldest first, each split by bearing person. */
    fun trend(expenses: List<ExpenseEntity>, end: YearMonth, forOptions: List<ForOptionEntity>, months: Int = 6): List<MonthStack> {
        val bearer = forOptions.associate { it.id to it.personId }
        val live = expenses.filter { it.deletedAt == null }
        return (months - 1 downTo 0).map { back ->
            val m = end.minusMonths(back.toLong())
            val byPerson = live.filter { inMonth(it.spentOn, m) }
                .groupBy { it.bearer(bearer) ?: -1L }
                .mapValues { (_, l) -> l.sumOf { it.amountPaise } }
            MonthStack(m, byPerson)
        }
    }

    enum class DayMark { LOGGED, NOTHING, OPEN, NOT_TRACKED, FUTURE }

    /** One mark per day of [month]. Days before manual logging started are NOT_TRACKED. */
    fun dayStrip(
        month: YearMonth, today: String, firstDay: String,
        daysWithEntries: Set<String>, statuses: Map<String, String>
    ): List<Pair<String, DayMark>> = (1..month.lengthOfMonth()).map { d ->
        val day = month.atDay(d).toString()
        day to when {
            day > today -> DayMark.FUTURE
            day in daysWithEntries -> DayMark.LOGGED
            statuses[day] == DayState.CLOSED_NOTHING -> DayMark.NOTHING
            statuses[day] == DayState.CLOSED_DONE -> DayMark.LOGGED
            day < firstDay -> DayMark.NOT_TRACKED
            else -> DayMark.OPEN
        }
    }

    /** Fuel stats per vehicle from the in-memory ledger. */
    fun fuel(
        expenses: List<ExpenseEntity>, vehicles: List<VehicleEntity>, categories: List<CategoryEntity>, month: YearMonth
    ): List<Pair<VehicleEntity, Fuel.Stats>> {
        val fuelIds = categories.filter { it.kind == CategoryKind.FUEL }.map { it.id }.toSet()
        val start = FinanceDates.startOfDay(month.atDay(1).toString())
        val end = FinanceDates.startOfDay(month.plusMonths(1).atDay(1).toString())
        return vehicles.mapNotNull { v ->
            val fills = expenses.filter { it.deletedAt == null && it.vehicleId == v.id && it.categoryId in fuelIds }
                .map { Fuel.Fill(FinanceDates.startOfDay(it.spentOn) + (it.createdAt % 86_400_000L), it.amountPaise, it.litres, it.tripKm) }
            if (fills.isEmpty() && v.archived) null else v to Fuel.stats(fills, start, end)
        }
    }

    data class Filter(val personId: Long? = null, val methodId: Long? = null, val categoryId: Long? = null) {
        val active get() = personId != null || methodId != null || categoryId != null
    }

    fun apply(expenses: List<ExpenseEntity>, filter: Filter, forOptions: List<ForOptionEntity>): List<ExpenseEntity> {
        val bearer = forOptions.associate { it.id to it.personId }
        return expenses.filter {
            (filter.personId == null || it.bearer(bearer) == filter.personId) &&
                (filter.methodId == null || it.methodId == filter.methodId) &&
                (filter.categoryId == null || it.categoryId == filter.categoryId)
        }
    }
}
