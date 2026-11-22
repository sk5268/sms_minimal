package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.finance.CategoryEntity
import com.example.finance.CategoryKind
import com.example.finance.ExpenseDraft
import com.example.finance.ExpenseEntity
import com.example.finance.FinanceDates
import com.example.finance.FinanceDatabase
import com.example.finance.FinanceSeeds
import com.example.finance.FinanceRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FinanceQuickAddTest {

    private val ok = ExpenseDraft(amountText = "450", spentOn = "2026-11-22", methodId = 1, forId = 1, categoryId = 1)

    @Test
    fun parsesAmounts() {
        assertEquals(120_050L, ExpenseDraft.parsePaise("1,200.50"))
        assertEquals(45_000L, ExpenseDraft.parsePaise("₹ 450"))
        assertNull(ExpenseDraft.parsePaise("abc"))
        assertNull(ExpenseDraft.parsePaise(""))
    }

    @Test
    fun validatesInOrder() {
        assertNull(ok.validate())
        assertEquals("Enter an amount", ok.copy(amountText = "0").validate())
        assertEquals("Pick how you paid", ok.copy(methodId = null).validate())
        assertEquals("Pick who it was for", ok.copy(forId = null).validate())
        assertEquals("Pick what it was", ok.copy(categoryId = null).validate())
        assertEquals("Trip km is not a number", ok.copy(tripKmText = "1.2.3").validate())
    }

    @Test
    fun labelsDays() {
        assertEquals("Today", FinanceDates.label("2026-11-22", today = "2026-11-22"))
        assertEquals("Yesterday", FinanceDates.label("2026-11-21", today = "2026-11-22"))
        assertEquals("Tue, 17 Nov", FinanceDates.label("2026-11-17", today = "2026-11-22"))
        assertEquals("2026-03-01", FinanceDates.shift("2026-02-28", 1))
    }

    @Test
    fun savesFuelWithLitresAndDropsVehicleForOtherCategories() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = FinanceRepository.getInstance(context)
        repo.init()
        val dao = FinanceDatabase.getInstance(context).financeDao()
        val fuel = dao.getCategories().single { it.kind == CategoryKind.FUEL }
        val food = dao.getCategories().first { it.kind == CategoryKind.NORMAL }
        val me = dao.getForOptions().single()
        val method = dao.getMethods().first()
        val bike = repo.addVehicle("Bike", ownerPersonId = me.personId)

        val fuelId = repo.saveExpense(
            ExpenseDraft(amountText = "500", spentOn = "2026-11-20", methodId = method.id, forId = me.id,
                categoryId = fuel.id, vehicleId = bike, tripKmText = "180")
        )
        val saved = dao.getExpense(fuelId)!!
        assertEquals(bike, saved.vehicleId)
        assertEquals(180.0, saved.tripKm!!, 0.0)
        assertEquals(500.0 / saved.pricePerLitre!!, saved.litres!!, 1e-9)
        assertEquals(method.id, repo.lastMethodId)

        val foodId = repo.saveExpense(
            ExpenseDraft(amountText = "80", spentOn = "2026-11-20", methodId = method.id, forId = me.id,
                categoryId = food.id, vehicleId = bike, tripKmText = "99")
        )
        val meal = dao.getExpense(foodId)!!
        assertNull(meal.vehicleId)
        assertNull(meal.tripKm)
        assertNull(meal.litres)

        // Editing keeps identity and creation time.
        repo.saveExpense(ExpenseDraft(id = foodId, amountText = "90", spentOn = "2026-11-20", methodId = method.id,
            forId = me.id, categoryId = food.id, note = "  pani puri "))
        val edited = dao.getExpense(foodId)!!
        assertEquals(9_000L, edited.amountPaise)
        assertEquals("pani puri", edited.note)
        assertEquals(meal.createdAt, edited.createdAt)

        repo.deleteExpense(foodId)
        assertEquals(listOf(fuelId), dao.observeExpenses().first().map(ExpenseEntity::id))
        repo.restoreExpense(foodId)
        assertEquals(2, dao.observeExpenses().first().size)
        assertEquals(listOf(fuelId), dao.fuelFills(bike).map { it.id })
    }
}
