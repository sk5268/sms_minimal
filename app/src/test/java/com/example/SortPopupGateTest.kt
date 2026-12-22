package com.example

import com.example.finance.SortPopupGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SortPopupGateTest {
    private val min = 60_000L

    @Test fun neverShownBefore_isDue() = assertTrue(SortPopupGate.due(0L, 1_000_000_000L))

    @Test fun within30Minutes_isNotDue() = assertFalse(SortPopupGate.due(100 * min, 120 * min))

    @Test fun after30Minutes_isDue() = assertTrue(SortPopupGate.due(100 * min, 130 * min))

    @Test fun clockMovedBack_isDue() = assertTrue(SortPopupGate.due(500 * min, 100 * min))
}
