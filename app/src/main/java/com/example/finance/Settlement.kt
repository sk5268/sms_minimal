package com.example.finance

import java.time.LocalDate
import java.time.YearMonth

/**
 * Credit-card cycle settlement (plan §8). Pure functions; the owner's example
 * (bill 15,000 = 5,000 mine + 10,000 Dad's, plus Dad's 2,000 on debit → Dad 12,000, me 3,000)
 * is a unit test.
 */
object Settlement {

    /** Inclusive day range. Cycles end on the statement day and start the day after the previous one. */
    data class Cycle(val start: String, val end: String) {
        fun contains(day: String) = day in start..end
    }

    /** Statement day [d] in that month, clamped to its length (31 → 30 Nov, 28/29 Feb). */
    private fun statementDate(month: YearMonth, d: Int): LocalDate = month.atDay(minOf(d, month.lengthOfMonth()))

    private fun endFor(day: LocalDate, d: Int): LocalDate {
        val thisMonth = statementDate(YearMonth.from(day), d)
        return if (!day.isAfter(thisMonth)) thisMonth else statementDate(YearMonth.from(day).plusMonths(1), d)
    }

    private fun startFor(end: LocalDate, d: Int): LocalDate =
        statementDate(YearMonth.from(end).minusMonths(1), d).plusDays(1)

    /** The cycle that [day] falls in for a card whose statement is generated on day [statementDay]. */
    fun cycleFor(day: String, statementDay: Int): Cycle {
        val d = statementDay.coerceIn(1, 31)
        val end = endFor(LocalDate.parse(day), d)
        return Cycle(startFor(end, d).toString(), end.toString())
    }

    fun previous(cycle: Cycle, statementDay: Int) = cycleFor(FinanceDates.shift(cycle.start, -1), statementDay)
    fun next(cycle: Cycle, statementDay: Int) = cycleFor(FinanceDates.shift(cycle.end, 1), statementDay)

    data class Share(val person: PersonEntity, val cardPaise: Long, val debitPaise: Long) {
        val totalPaise get() = cardPaise + debitPaise
    }

    data class Result(
        val cycle: Cycle,
        /** Other people, in setup order, only those with something to pay. */
        val shares: List<Share>,
        val loggedOnCardPaise: Long,
        val billPaise: Long?,
        /** bill − logged on card. Null without a bill. */
        val gapPaise: Long?,
        /** What the owner pays: bill (or the logged total when no bill is typed yet) − others. Negative = others owe the owner. */
        val selfPaysPaise: Long
    )

    /**
     * @param fronting when true (the settlement card), other people's debit-card spends in the
     * cycle are added to what they pay, so they are counted against exactly one card.
     */
    fun compute(
        method: PaymentMethodEntity,
        cycle: Cycle,
        expenses: List<ExpenseEntity>,
        methods: List<PaymentMethodEntity>,
        forOptions: List<ForOptionEntity>,
        people: List<PersonEntity>,
        billPaise: Long?,
        fronting: Boolean = method.isSettlementCard
    ): Result {
        val debitIds = methods.filter { it.type == MethodType.DEBIT }.map { it.id }.toSet()
        val bearer = forOptions.associate { it.id to it.personId }
        val inCycle = expenses.filter { it.deletedAt == null && cycle.contains(it.spentOn) }
        val onCard = inCycle.filter { it.methodId == method.id }
        val onDebit = if (fronting) inCycle.filter { it.methodId in debitIds } else emptyList()

        val shares = people.filterNot { it.isSelf }.map { p ->
            Share(
                p,
                cardPaise = onCard.filter { it.bearer(bearer) == p.id }.sumOf { it.amountPaise },
                debitPaise = onDebit.filter { it.bearer(bearer) == p.id }.sumOf { it.amountPaise }
            )
        }.filter { it.totalPaise > 0 }

        val logged = onCard.sumOf { it.amountPaise }
        val base = billPaise ?: logged
        return Result(
            cycle = cycle,
            shares = shares,
            loggedOnCardPaise = logged,
            billPaise = billPaise,
            gapPaise = billPaise?.let { it - logged },
            selfPaysPaise = base - shares.sumOf { it.totalPaise }
        )
    }
}
