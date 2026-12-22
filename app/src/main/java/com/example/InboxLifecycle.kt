package com.example

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.finance.FinanceDatabase
import com.example.finance.MethodType
import com.example.finance.FinanceDates
import com.example.finance.Settlement

/**
 * Keeps the inbox at zero without losing messages too early:
 *
 * - newer than 12 hours (or unread): shown in the inbox;
 * - 12 hours to 7 days old: folded into **Hidden** at the bottom of the inbox;
 * - older than 7 days: soft-deleted, still openable under Hidden → Deleted;
 * - at the start of a new card statement cycle, soft-deleted messages from before the new
 *   cycle are deleted for good.
 *
 * A conversation's stage follows its newest message, so a new SMS brings it back to the top.
 * Starred messages and archived conversations are never deleted. Messages older than the
 * day this feature was switched on are never purged by it either.
 */
object InboxLifecycle {
    private const val TAG = "InboxLifecycle"
    const val HIDE_AFTER_MS = 12 * 60 * 60 * 1000L
    const val SOFT_DELETE_AFTER_MS = 7 * 24 * 60 * 60 * 1000L

    private const val PREFS = "inbox_lifecycle"
    private const val KEY_STARTED_AT = "started_at"
    private const val KEY_LAST_PURGE_CYCLE = "last_purge_cycle_start"

    enum class Stage { INBOX, HIDDEN, DELETED }

    fun stage(newestMessageAt: Long, unread: Boolean, now: Long): Stage {
        val age = now - newestMessageAt
        return when {
            unread || age < HIDE_AFTER_MS -> Stage.INBOX
            age < SOFT_DELETE_AFTER_MS -> Stage.HIDDEN
            else -> Stage.DELETED
        }
    }

    /** When the lifecycle was first switched on. Nothing older than this is ever purged by it. */
    fun startedAt(context: Context): Long {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getLong(KEY_STARTED_AT, 0L).takeIf { it > 0 }
            ?: System.currentTimeMillis().also { p.edit().putLong(KEY_STARTED_AT, it).apply() }
    }

    /**
     * Messages strictly older than the returned instant may be purged: before the current
     * cycle's first day, at least 7 days old, and not older than [startedAt].
     */
    fun purgeCutoff(cycleStartMillis: Long, now: Long): Long = minOf(cycleStartMillis, now - SOFT_DELETE_AFTER_MS)

    fun shouldPurge(messageAt: Long, cutoff: Long, startedAt: Long, starred: Boolean, archivedThread: Boolean): Boolean =
        messageAt in startedAt until cutoff && !starred && !archivedThread

    /** The settlement card's statement day, or null when none is set up (then nothing is purged). */
    private suspend fun statementDay(context: Context): Int? = runCatching {
        FinanceDatabase.getInstance(context).financeDao().getMethods()
            .firstOrNull { it.isSettlementCard && !it.archived && it.type == MethodType.CREDIT }?.statementDay
    }.getOrNull()

    /** Runs at most once per cycle. Safe to call often (app open, daily alarm). */
    suspend fun purgeIfNewCycle(context: Context) {
        val app = context.applicationContext
        val day = statementDay(app) ?: return
        val cycle = Settlement.cycleFor(FinanceDates.today(), day)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_LAST_PURGE_CYCLE, null) == cycle.start) return
        val now = System.currentTimeMillis()
        val cutoff = purgeCutoff(FinanceDates.startOfDay(cycle.start), now)
        val started = startedAt(app)
        val starred = StarManager(app).getStarredMessageIds()
        val archived = ArchiveManager(app).getArchivedThreadIds()
        var deleted = 0
        try {
            app.contentResolver.query(
                Uri.parse("content://sms"), arrayOf("_id", "thread_id", "date"),
                "date >= ? AND date < ?", arrayOf(started.toString(), cutoff.toString()), null
            )?.use { c ->
                val victims = buildList {
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        if (shouldPurge(normalizeProviderDate(c.getLong(2)), cutoff, started, id in starred, c.getLong(1) in archived)) add(id)
                    }
                }
                victims.forEach { if (deleteSmsById(app, it)) deleted++ }
            }
            prefs.edit().putString(KEY_LAST_PURGE_CYCLE, cycle.start).apply()
            if (deleted > 0) FirestoreSyncHelper.scheduleDebouncedSync(app)
            Log.i(TAG, "purged $deleted messages before ${cycle.start}")
        } catch (e: Exception) {
            Log.e(TAG, "purge failed", e)
        }
    }
}
