package com.example

import com.example.InboxLifecycle.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxLifecycleTest {
    private val h = 60 * 60 * 1000L
    private val now = 1_000 * 24 * h

    @Test
    fun stagesFollowNewestMessageAndUnreadStaysInInbox() {
        assertEquals(Stage.INBOX, InboxLifecycle.stage(now - 11 * h, unread = false, now = now))
        assertEquals(Stage.HIDDEN, InboxLifecycle.stage(now - 12 * h, unread = false, now = now))
        assertEquals(Stage.HIDDEN, InboxLifecycle.stage(now - 7 * 24 * h + 1, unread = false, now = now))
        assertEquals(Stage.DELETED, InboxLifecycle.stage(now - 7 * 24 * h, unread = false, now = now))
        assertEquals(Stage.INBOX, InboxLifecycle.stage(now - 30 * 24 * h, unread = true, now = now))
    }

    @Test
    fun purgeOnlyBeforeCycleAndAfterSevenDaysAndNeverStarredArchivedOrPreFeature() {
        val cycleStart = now - 10 * 24 * h // cycle began ten days ago: the cycle start is the stricter bound
        val cutoff = InboxLifecycle.purgeCutoff(cycleStart, now)
        assertEquals(cycleStart, cutoff)
        // On the first day of a cycle, last week's messages are still protected by the 7-day rule.
        assertEquals(now - 7 * 24 * h, InboxLifecycle.purgeCutoff(now - 1 * h, now))

        val started = now - 60 * 24 * h
        val old = now - 20 * 24 * h
        assertTrue(InboxLifecycle.shouldPurge(old, cutoff, started, starred = false, archivedThread = false))
        assertFalse(InboxLifecycle.shouldPurge(old, cutoff, started, starred = true, archivedThread = false))
        assertFalse(InboxLifecycle.shouldPurge(old, cutoff, started, starred = false, archivedThread = true))
        assertFalse(InboxLifecycle.shouldPurge(now - 1 * 24 * h, cutoff, started, starred = false, archivedThread = false))
        assertFalse(InboxLifecycle.shouldPurge(started - 1, cutoff, started, starred = false, archivedThread = false))
    }
}
