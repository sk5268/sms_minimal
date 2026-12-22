package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.finance.BankDebitEntity
import com.example.finance.FinanceDatabase
import com.example.finance.FinanceRepository
import com.example.finance.FinanceSetup
import com.example.finance.SorterScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SorterScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun firstDebitTakesThreeTapsAndTheNextFromThatMerchantOne() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = FinanceRepository.getInstance(context)
        val dao = FinanceDatabase.getInstance(context).financeDao()
        val setup = runBlocking {
            repo.init()
            dao.resetAll(includeSetup = false)
            dao.clearMerchantRules()
            dao.clearSourceMethods()
            repo.addDebits(
                listOf(
                    BankDebitEntity("new", "SBI CC 1111", 5_000, 2_000, "2026-12-08", "Coconut Shop"),
                    BankDebitEntity("old", "SBI CC 1111", 6_000, 1_000, "2026-12-07", "Coconut Shop")
                )
            )
            FinanceSetup.of(dao.getPeople(), dao.getForOptions(), dao.getCategories(), dao.getMethods(), dao.getVehicles())
        }
        compose.setContent { SorterScreen(repo, setup, onClose = {}) }
        fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

        waitFor("To sort · 2")
        tap("Credit card")
        compose.onAllNodesWithText("Me")[0].performScrollTo().performClick() // For; the second "Me" is Borne by
        tap("Groceries")

        // Saved without a Save button; the next one from the same shop offers the same answer.
        waitFor("To sort · 1")
        waitFor("Me · Groceries")
        // The card is known now, so it is not asked about again.
        compose.onNodeWithText("Which of these is SBI CC 1111? Asked once.").assertDoesNotExist()
        compose.onNodeWithText("Debit card").assertDoesNotExist()
        tap("Me · Groceries")
        waitFor("All sorted.")

        runBlocking {
            assertEquals(listOf(5_000L, 6_000L), dao.allExpensesIncludingDeleted().map { it.amountPaise }.sorted())
            dao.resetAll(includeSetup = false)
            dao.clearMerchantRules()
            dao.clearSourceMethods()
        }
    }
}
