package com.example.finance

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.ACTION_LOG_PAYMENT
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Which days still need logging, and what the nudge should say. Pure; unit-tested. */
object DayPlanner {
    const val CATCH_UP_DAYS = 7

    /**
     * Days from the last week that are still open, oldest first. Today is open until closed.
     * An earlier day counts only if it is not closed and has nothing logged: a day with entries
     * is treated as handled, so forgetting "Done" never turns into a week of nagging.
     * Days before [firstDay] (when manual logging started) are never listed.
     */
    fun openDays(today: String, closed: Set<String>, daysWithEntries: Set<String>, firstDay: String): List<String> =
        (CATCH_UP_DAYS - 1 downTo 0)
            .map { FinanceDates.shift(today, -it.toLong()) }
            .filter { it >= firstDay && it !in closed }
            .filter { it == today || it !in daysWithEntries }

    /** Second line of the notification, or null when there is nothing to add. */
    fun subtitle(hintsToday: Int, olderOpenDays: Int): String? = listOfNotNull(
        when (hintsToday) { 0 -> null; 1 -> "1 bank message today"; else -> "$hintsToday bank messages today" },
        when (olderOpenDays) { 0 -> null; 1 -> "1 day pending"; else -> "$olderOpenDays days pending" }
    ).joinToString(" · ").ifEmpty { null }
}

/**
 * The once-a-day "log today's payments" reminder (plan §6). An inexact window alarm, so no
 * exact-alarm permission. Shown at most once per day, and not at all if today is closed.
 */
object DailyNudge {
    const val CHANNEL_ID = "finance_daily_nudge"
    const val NOTIFICATION_ID = 7_421
    const val EXTRA_DAY = "com.example.finance.EXTRA_DAY"
    const val ACTION_FIRE = "com.example.finance.ACTION_NUDGE_FIRE"
    const val ACTION_NOTHING_TODAY = "com.example.finance.ACTION_NOTHING_TODAY"

    private const val PREFS = "finance_nudge"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_MINUTES = "minutes"
    private const val KEY_FIRST_DAY = "first_day"
    private const val KEY_LAST_SHOWN = "last_shown_day"
    private const val WINDOW_MS = 10 * 60 * 1000L
    const val DEFAULT_MINUTES = 21 * 60

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context) = prefs(context).getBoolean(KEY_ENABLED, true)
    fun minutesOfDay(context: Context) = prefs(context).getInt(KEY_MINUTES, DEFAULT_MINUTES)

    /** The day manual logging started; catch-up never reaches further back. */
    fun firstDay(context: Context): String {
        val p = prefs(context)
        return p.getString(KEY_FIRST_DAY, null) ?: FinanceDates.today().also { p.edit().putString(KEY_FIRST_DAY, it).apply() }
    }

    fun configure(context: Context, enabled: Boolean, minutesOfDay: Int) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).putInt(KEY_MINUTES, minutesOfDay).apply()
        schedule(context)
    }

    /** Next trigger strictly after [now]. */
    fun nextTrigger(now: LocalDateTime, minutesOfDay: Int): LocalDateTime {
        val todayAt = now.toLocalDate().atTime(LocalTime.of(minutesOfDay / 60, minutesOfDay % 60))
        return if (todayAt.isAfter(now)) todayAt else todayAt.plusDays(1)
    }

    fun schedule(context: Context) {
        val app = context.applicationContext
        firstDay(app)
        val alarm = app.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            app, 0, Intent(app, DailyNudgeReceiver::class.java).setAction(ACTION_FIRE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarm.cancel(pi)
        if (!isEnabled(app)) return
        val zone = ZoneId.systemDefault()
        val at = nextTrigger(LocalDateTime.now(zone), minutesOfDay(app)).atZone(zone).toInstant().toEpochMilli()
        alarm.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, pi)
    }

    /** Builds and posts the reminder unless today is closed or it was already shown today. */
    suspend fun fire(context: Context) {
        val app = context.applicationContext
        val today = FinanceDates.today()
        val p = prefs(app)
        if (!isEnabled(app) || p.getString(KEY_LAST_SHOWN, null) == today) return
        val repo = FinanceRepository.getInstance(app)
        repo.init()
        val open = repo.openDays(today, firstDay(app))
        if (today !in open) return
        val hintsToday = repo.visibleHints(listOf(today))[today].orEmpty().size
        post(app, oldest = open.first(), subtitle = DayPlanner.subtitle(hintsToday, open.size - 1))
        p.edit().putString(KEY_LAST_SHOWN, today).apply()
    }

    private fun post(context: Context, oldest: String, subtitle: String?) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Daily payment reminder", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "One reminder a day to log what you paid" }
        )
        val log = PendingIntent.getActivity(
            context, 1,
            Intent(context, MainActivity::class.java).setAction(ACTION_LOG_PAYMENT).putExtra(EXTRA_DAY, oldest)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nothing = PendingIntent.getBroadcast(
            context, 2, Intent(context, DailyNudgeReceiver::class.java).setAction(ACTION_NOTHING_TODAY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Log today's payments")
            .apply { subtitle?.let { setContentText(it) } }
            .setContentIntent(log)
            .addAction(0, "Log", log)
            .addAction(0, "Nothing today", nothing)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, n)
    }

    fun cancelNotification(context: Context) = NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
}

class DailyNudgeReceiver : BroadcastReceiver() {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        scope.launch {
            try {
                when (intent.action) {
                    DailyNudge.ACTION_FIRE -> DailyNudge.fire(app)
                    DailyNudge.ACTION_NOTHING_TODAY -> {
                        FinanceRepository.getInstance(app).closeDay(LocalDate.now().toString(), DayState.CLOSED_NOTHING)
                        DailyNudge.cancelNotification(app)
                    }
                }
            } finally {
                // Every path (fire, boot, clock/zone change, app update) re-arms the next reminder.
                DailyNudge.schedule(app)
                pending.finish()
            }
        }
    }
}
