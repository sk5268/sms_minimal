package com.example

import com.example.finance.ExpenseEntity
import com.example.finance.ForOptionEntity
import com.example.finance.MethodType
import com.example.finance.PaymentMethodEntity
import com.example.finance.PersonEntity
import com.example.finance.Settlement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FinanceSettlementTest {
    private val me = PersonEntity(1, "Me", isSelf = true)
    private val dad = PersonEntity(2, "Dad")
    private val sis = PersonEntity(3, "Sister")
    private val people = listOf(me, dad, sis)
    private val forMe = ForOptionEntity(1, "Me", 1, 0)
    private val forHome = ForOptionEntity(2, "Home", 2, 0)
    private val forSis = ForOptionEntity(3, "Sister", 3, 0)
    private val fors = listOf(forMe, forHome, forSis)
    private val cc = PaymentMethodEntity(1, "CC", MethodType.CREDIT, statementDay = 22, isSettlementCard = true)
    private val cc2 = PaymentMethodEntity(2, "Other CC", MethodType.CREDIT, statementDay = 5)
    private val debit = PaymentMethodEntity(3, "Debit", MethodType.DEBIT)
    private val methods = listOf(cc, cc2, debit)
    private val cycle = Settlement.cycleFor("2026-11-10", 22)
    private var n = 0
    private fun e(rupees: Long, method: PaymentMethodEntity, f: ForOptionEntity, day: String = "2026-11-10", deleted: Boolean = false) =
        ExpenseEntity("${n++}", rupees * 100, day, method.id, f.id, 1, deletedAt = if (deleted) 1L else null)

    @Test
    fun ownersExample() {
        val ex = listOf(e(5_000, cc, forMe), e(10_000, cc, forHome), e(2_000, debit, forHome))
        val r = Settlement.compute(cc, cycle, ex, methods, fors, people, billPaise = 1_500_000)
        assertEquals(1_200_000L, r.shares.single().totalPaise)
        assertEquals(dad, r.shares.single().person)
        assertEquals(300_000L, r.selfPaysPaise)
        assertEquals(0L, r.gapPaise)
    }

    @Test
    fun multiplePeopleIgnoresOtherCardsDeletedAndOutOfCycle() {
        val ex = listOf(
            e(1_000, cc, forHome), e(400, cc, forSis), e(600, cc, forMe),
            e(300, debit, forSis), e(9_999, cc2, forHome), e(50, cc, forHome, deleted = true),
            e(700, cc, forHome, day = "2026-11-23"), e(80, debit, forMe)
        )
        val r = Settlement.compute(cc, cycle, ex, methods, fors, people, billPaise = 210_000)
        assertEquals(listOf(100_000L, 70_000L), r.shares.map { it.totalPaise })
        assertEquals(40_000L, r.shares[1].cardPaise)
        assertEquals(30_000L, r.shares[1].debitPaise)
        assertEquals(40_000L, r.selfPaysPaise)
        assertEquals(10_000L, r.gapPaise) // bill 2,100 vs 2,000 logged on the card
    }

    @Test
    fun gapCasesAndNoBill() {
        val ex = listOf(e(1_000, cc, forMe))
        assertEquals(-30_000L, Settlement.compute(cc, cycle, ex, methods, fors, people, 70_000).gapPaise)
        val noBill = Settlement.compute(cc, cycle, ex, methods, fors, people, null)
        assertNull(noBill.gapPaise)
        assertEquals(100_000L, noBill.selfPaysPaise)
    }

    @Test
    fun frontingOverTheBillMeansOwnerIsOwed() {
        val ex = listOf(e(500, cc, forHome), e(800, debit, forHome))
        val r = Settlement.compute(cc, cycle, ex, methods, fors, people, 50_000)
        assertEquals(-80_000L, r.selfPaysPaise)
    }

    @Test
    fun nonSettlementCardDoesNotCountDebitFronting() {
        val ex = listOf(e(500, cc2, forHome), e(800, debit, forHome))
        val r = Settlement.compute(cc2, Settlement.cycleFor("2026-11-03", 5), ex.map { it.copy(spentOn = "2026-11-03") }, methods, fors, people, null)
        assertEquals(50_000L, r.shares.single().totalPaise)
    }

    @Test
    fun cycleBounds() {
        assertEquals(Settlement.Cycle("2026-10-23", "2026-11-22"), Settlement.cycleFor("2026-11-22", 22))
        assertEquals(Settlement.Cycle("2026-11-23", "2026-12-22"), Settlement.cycleFor("2026-11-23", 22))
        // Day 31 clamps to month length.
        assertEquals(Settlement.Cycle("2026-10-01", "2026-10-31"), Settlement.cycleFor("2026-10-15", 31))
        assertEquals(Settlement.Cycle("2026-11-01", "2026-11-30"), Settlement.cycleFor("2026-11-30", 31))
        assertEquals(Settlement.Cycle("2027-01-01", "2027-01-31"), Settlement.cycleFor("2027-01-01", 31))
        assertEquals(Settlement.Cycle("2027-01-31", "2027-02-28"), Settlement.cycleFor("2027-02-10", 30))
        assertEquals(Settlement.Cycle("2027-03-01", "2027-03-29"), Settlement.cycleFor("2027-03-01", 29))
        assertEquals(Settlement.Cycle("2028-01-30", "2028-02-29"), Settlement.cycleFor("2028-02-29", 29))
        // Navigation is contiguous.
        val c = Settlement.cycleFor("2026-11-10", 31)
        assertEquals("2026-10-31", Settlement.previous(c, 31).end)
        assertEquals("2026-12-01", Settlement.next(c, 31).start)
    }
}
