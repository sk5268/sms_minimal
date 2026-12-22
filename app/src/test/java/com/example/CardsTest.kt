package com.example

import android.content.Context
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.cards.Bank
import com.example.cards.CardVault
import com.example.cards.CardsContent
import com.example.cards.CreditCard
import com.example.cards.cardYearStart
import com.example.cards.seedCards
import com.example.cards.waiverSpendPaise
import com.example.finance.ExpenseEntity
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class CardsTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun tempFile() = File(context.cacheDir, "cards-${System.nanoTime()}.bin")

    @Test
    fun vaultKeepsCardsEncryptedAndNeverReadsWithAnotherKey() {
        val file = tempFile()
        val key = newKey()
        val vault = CardVault(file) { key }
        assertNull(vault.load())

        val card = CreditCard(bank = Bank.SBI, name = "Test", number = "4111111111111111", expiry = "08/30", cvv = "987", methodId = 3, statementDay = 18)
        vault.save(listOf(card))
        assertEquals(listOf(card), vault.load())
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("4111111111111111"))

        val other = newKey()
        assertThrows(Exception::class.java) { CardVault(file) { other }.load() }

        vault.save(emptyList())
        assertNotNull("an emptied wallet must not be re-seeded", vault.load())
    }

    @Test
    fun filledFieldsMustBeWellFormed() {
        val card = seedCards().first()
        assertNull(card.validate())
        assertNotNull(card.copy(number = "1234").validate())
        assertNotNull(card.copy(expiry = "13/30").validate())
        assertNotNull(card.copy(cvv = "12").validate())
    }

    @Test
    fun waiverCountsThisCardYearOnTheLinkedMethod() {
        val today = LocalDate.of(2026, 3, 10)
        assertEquals(LocalDate.of(2025, 4, 1), cardYearStart(4, today))
        assertEquals(LocalDate.of(2026, 3, 1), cardYearStart(3, today))

        fun spend(id: String, day: String, method: Long, deleted: Long? = null) =
            ExpenseEntity(id, 10_000, day, method, forId = 1, categoryId = 1, deletedAt = deleted)
        val card = CreditCard(name = "x", methodId = 1, yearStartMonth = 3)
        val spends = listOf(
            spend("in", "2026-03-05", 1), spend("lastYear", "2026-02-28", 1),
            spend("otherCard", "2026-03-05", 2), spend("gone", "2026-03-05", 1, deleted = 1)
        )
        assertEquals(10_000, waiverSpendPaise(card, spends, today))
    }

    @Test
    fun screenSeedsTheSixCardsAndDeletesOneAfterAsking() {
        val key = newKey()
        val vault = CardVault(tempFile()) { key }
        compose.setContent { MyApplicationTheme { Surface(Modifier.fillMaxSize()) { CardsContent(vault) } } }
        fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

        waitFor("6 cards · 5 banks")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/cards.png")

        compose.onNodeWithText("Flip").performClick()
        waitFor("CVV · tap to unlock")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/cards-back.png")

        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Keep it").performClick()
        assertEquals(6, vault.load()!!.size)

        compose.onNodeWithText("Delete").performClick()
        compose.onAllNodesWithText("Delete")[1].performClick()
        waitFor("5 cards · 4 banks")
        compose.waitUntil(5_000) { vault.load()!!.size == 5 }
    }

    @Test
    fun editorOpensFromAddCard() {
        val key = newKey()
        val vault = CardVault(tempFile()) { key }
        compose.setContent { MyApplicationTheme { Surface(Modifier.fillMaxSize()) { CardsContent(vault) } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("+ Add card").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("+ Add card").performClick()
        compose.onNodeWithText("Card number").assertExists()
    }
}
