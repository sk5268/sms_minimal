package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.finance.BankDebitEntity
import com.example.finance.DebitQueue
import com.example.finance.DebitStatus
import com.example.finance.ExpenseDraft
import com.example.finance.ExpenseEntity
import com.example.finance.FinanceDatabase
import com.example.finance.FinanceRepository
import com.example.finance.MerchantRuleEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DebitQueueTest {

    private val day = "2026-12-08"
    private fun debit(id: String, paise: Long, payee: String?, at: Long = 0) =
        BankDebitEntity(id, "SBI CC 1111", paise, at, day, payee)

    @Test
    fun classifiesBillsHandLoggedAndWaiting() {
        val logged = ExpenseEntity(id = "e1", amountPaise = 4_000, spentOn = day, methodId = 1, forId = 1, categoryId = 1)
        val result = DebitQueue.classify(
            listOf(
                debit("bill", 50_000, "CRED Club", 1),
                debit("tea1", 4_000, "Tea", 2),
                debit("tea2", 4_000, "Tea", 3),
                debit("own", 900, "My  Own Account", 4)
            ),
            rules = listOf(MerchantRuleEntity("my own account", notSpend = true)),
            expenses = listOf(logged),
            linkedExpenseIds = emptySet()
        ).associate { it.id to it.status }

        // One hand-logged ₹40 claims one ₹40 debit, not both.
        assertEquals(
            mapOf("bill" to DebitStatus.NOT_SPEND, "tea1" to DebitStatus.SORTED, "tea2" to DebitStatus.NEW, "own" to DebitStatus.NOT_SPEND),
            result
        )
    }

    @Test
    fun sortingSavesOnceRemembersAndDeletingRequeues() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = FinanceRepository.getInstance(context)
        repo.init()
        val dao = FinanceDatabase.getInstance(context).financeDao()
        dao.clearDebits()
        repo.addDebits(listOf(debit("a", 12_345, "Kirana"), debit("b", 777, "Kirana")))
        repo.addDebits(listOf(debit("a", 12_345, "Kirana"))) // the same email again
        assertEquals(2, repo.pendingCount())

        val draft = ExpenseDraft(
            amountText = "", spentOn = day, methodId = dao.getMethods().first().id,
            forId = dao.getForOptions().first().id, categoryId = dao.getCategories().first().id
        )
        val id = repo.sortDebit("a", draft)!!
        assertNull(repo.sortDebit("a", draft)) // a double tap saves nothing more
        assertEquals(12_345L, dao.getExpense(id)?.amountPaise)
        assertEquals(draft.categoryId, dao.getMerchantRules().single { it.merchant == "kirana" }.categoryId)
        assertEquals(1, repo.pendingCount())

        repo.deleteExpense(id)
        assertEquals(2, repo.pendingCount())
        repo.restoreExpense(id)
        assertEquals(1, repo.pendingCount())

        // Logging the other one by hand takes it off the queue too.
        repo.saveExpense(draft.copy(amountText = "7.77"))
        assertEquals(0, repo.pendingCount())

        // The database is shared with other tests.
        dao.resetAll(includeSetup = false)
        dao.clearMerchantRules()
        dao.clearSourceMethods()
    }
}
