package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.finance.DayStatusEntity
import com.example.finance.DayState
import com.example.finance.ExpenseEntity
import com.example.finance.FinanceDatabase
import com.example.finance.FinanceSeeds
import com.example.finance.MethodType
import com.example.finance.formatRupees
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FinanceV2SchemaTest {
    private lateinit var db: FinanceDatabase

    @Before
    fun setUp() {
        db = FinanceDatabase.inMemory(ApplicationProvider.getApplicationContext<Context>())
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun seedsGenericSetupOnce() = runBlocking {
        val dao = db.financeDao()
        FinanceSeeds.seedIfEmpty(dao, statementDay = 18)
        FinanceSeeds.seedIfEmpty(dao, statementDay = 5) // no-op the second time

        val people = dao.getPeople()
        assertEquals(1, people.size)
        assertTrue(people.single().isSelf)
        assertEquals(listOf("Me"), dao.getForOptions().map { it.name })
        assertEquals(FinanceSeeds.categories.size, dao.getCategories().size)

        val methods = dao.getMethods()
        val credit = methods.single { it.type == MethodType.CREDIT }
        assertEquals(18, credit.statementDay)
        assertTrue(credit.isSettlementCard)
        assertEquals(1, methods.count { it.type == MethodType.DEBIT })
    }

    @Test
    fun resetKeepsSetupUnlessAsked() = runBlocking {
        val dao = db.financeDao()
        FinanceSeeds.seedIfEmpty(dao, statementDay = 18)
        val forId = dao.getForOptions().single().id
        val categoryId = dao.getCategories().first().id
        val methodId = dao.getMethods().first().id
        dao.upsertExpense(ExpenseEntity("e1", 45_000, "2026-11-22", methodId, forId, categoryId))
        dao.setDayStatus(DayStatusEntity("2026-11-22", DayState.CLOSED_DONE))

        dao.resetAll(includeSetup = false)
        assertTrue(dao.observeExpenses().first().isEmpty())
        assertTrue(dao.observeDayStatus().first().isEmpty())
        assertEquals(1, dao.getPeople().size)

        dao.resetAll(includeSetup = true)
        assertTrue(dao.getPeople().isEmpty())
        assertTrue(dao.getMethods().isEmpty())
        FinanceSeeds.seedIfEmpty(dao, statementDay = 18)
        assertEquals(1, dao.getPeople().size)
    }

    @Test
    fun softDeletedExpensesLeaveTheLedgerButStayForSync() = runBlocking {
        val dao = db.financeDao()
        FinanceSeeds.seedIfEmpty(dao, statementDay = 18)
        dao.upsertExpense(ExpenseEntity("e1", 12_300, "2026-11-22", 1, 1, 1))
        dao.softDeleteExpense("e1", now = 1L)
        assertTrue(dao.observeExpenses().first().isEmpty())
        assertEquals(1L, dao.allExpensesIncludingDeleted().single().deletedAt)
    }

    @Test
    fun formatsRupeesIndianGrouping() {
        assertEquals("₹1,50,000", formatRupees(15_000_000))
        assertEquals("₹450.50", formatRupees(45_050))
    }
}
