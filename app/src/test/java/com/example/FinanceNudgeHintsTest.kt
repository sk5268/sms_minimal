package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.finance.DailyNudge
import com.example.finance.DayPlanner
import com.example.finance.DayState
import com.example.finance.FinanceRepository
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
        assertEquals("2 days pending", DayPlanner.subtitle(2))
        assertEquals("1 day pending", DayPlanner.subtitle(1))
        assertNull(DayPlanner.subtitle(0))
        assertEquals("1 payment to sort", DayPlanner.toSortTitle(1))
        assertEquals("3 payments to sort", DayPlanner.toSortTitle(3))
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
