package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.finance.DailyNudge
import com.example.finance.DayPlanner
import com.example.finance.DayState
import com.example.finance.ExpenseEntity
import com.example.finance.FinanceRepository
import com.example.finance.SmsHints
import com.example.finance.SmsHints.RawSms
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FinanceNudgeHintsTest {

    private val t0 = 1_763_800_000_000L
    private fun min(m: Int) = t0 + m * 60_000L

    @Test
    fun excludesOtpIntentAndCredits() {
        val msgs = listOf(
            RawSms("VM-HDFCBK-S", "Spent Rs.450.00 On HDFC Bank Card 1234 At SWIGGY on 2026-11-22. Never share OTP with anyone.", min(0)),
            RawSms("VM-HDFCBK-S", "OTP for txn of Rs 999 at AMAZON is 482913. Valid for 5 mins.", min(1)),
            RawSms("AX-ICICIT-S", "Rs 1,200 will be debited from your account for autopay on 25-Nov.", min(2)),
            RawSms("AX-PAYTMB-S", "Payment request of Rs 300 from Ravi. Approve to pay.", min(3)),
            RawSms("AX-SBIUPI-S", "Rs 500 credited to your a/c via UPI.", min(4)),
            RawSms("AX-SBIUPI-S", "UPI txn of Rs 250 failed.", min(5)),
            RawSms("JD-AXISBK-T", "INR 80 debited from A/c XX12 via UPI to TEA STALL.", min(6))
        )
        val hints = SmsHints.extract(msgs)
        assertEquals(listOf(45_000L, 8_000L), hints.map { it.amountPaise })
        assertEquals(listOf("HDFCBK", "AXISBK"), hints.map { it.sender })
    }

    @Test
    fun collapsesDuplicatesWithinTenMinutes() {
        val body = "Rs 120 debited via UPI to CAFE"
        val hints = SmsHints.extract(
            listOf(
                RawSms("VM-HDFCBK-S", body, min(0)),
                RawSms("BZ-HDFCBK-T", body, min(4)), // same bank, different route prefix
                RawSms("VM-HDFCBK-S", body, min(30)) // a genuine second purchase
            )
        )
        assertEquals(2, hints.size)
        assertEquals(SmsHints.key("HDFCBK", 12_000, min(0)), hints[0].key)
    }

    @Test
    fun hidesUsedDismissedAndAmountMatchedHints() {
        val a = SmsHints.Hint("a", 4_000, "HDFCBK", min(0), null)
        val b = SmsHints.Hint("b", 4_000, "HDFCBK", min(30), null)
        val c = SmsHints.Hint("c", 9_900, "AXISBK", min(40), null)
        val d = SmsHints.Hint("d", 15_000, "AXISBK", min(50), null)
        fun exp(amount: Long, hintKey: String? = null) =
            ExpenseEntity(id = "$amount$hintKey", amountPaise = amount, spentOn = "2026-11-22", methodId = 1, forId = 1, categoryId = 1, hintKey = hintKey)

        // One manual ₹40 absorbs one ₹40 hint, not both; c was used; d was dismissed.
        val visible = SmsHints.visible(listOf(a, b, c, d), listOf(exp(4_000), exp(9_900, "c")), dismissed = setOf("d"))
        assertEquals(listOf("b"), visible.map { it.key })
    }

    @Test
    fun openDaysAndSubtitle() {
        val today = "2026-11-22"
        val open = DayPlanner.openDays(
            today,
            closed = setOf("2026-11-21"),
            daysWithEntries = setOf("2026-11-20", today),
            firstDay = "2026-11-18"
        )
        // 16–17 are before logging started; 20 has entries; 21 is closed; today stays open.
        assertEquals(listOf("2026-11-18", "2026-11-19", today), open)
        assertEquals("3 bank messages today · 2 days pending", DayPlanner.subtitle(3, 2))
        assertEquals("1 day pending", DayPlanner.subtitle(0, 1))
        assertNull(DayPlanner.subtitle(0, 0))
    }

    @Test
    fun nextTriggerRollsToTomorrowAfterTheTime() {
        val nine = 21 * 60
        assertEquals(LocalDateTime.of(2026, 11, 22, 21, 0), DailyNudge.nextTrigger(LocalDateTime.of(2026, 11, 22, 20, 59), nine))
        assertEquals(LocalDateTime.of(2026, 11, 23, 21, 0), DailyNudge.nextTrigger(LocalDateTime.of(2026, 11, 22, 21, 0), nine))
    }

    @Test
    fun closingADayRemovesItFromOpenDays() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = FinanceRepository.getInstance(context)
        repo.init()
        val today = "2026-11-22"
        assertTrue(today in repo.openDays(today, firstDay = today))
        repo.closeDay(today, DayState.CLOSED_NOTHING)
        assertFalse(today in repo.openDays(today, firstDay = today))
        repo.reopenDay(today)
        assertTrue(today in repo.openDays(today, firstDay = today))
    }
}
