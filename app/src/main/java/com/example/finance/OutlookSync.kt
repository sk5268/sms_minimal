package com.example.finance

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * Pulls bank debit emails from Outlook through Microsoft Graph and keeps what it parsed.
 * `/me/messages` covers every folder, so alerts already moved to Deleted Items are still found.
 * Once a debit is sorted into a payment, its email is moved to Deleted Items ([MailTrash]).
 */
object OutlookSync {
    private const val TAG = "OutlookSync"
    private const val PREFS = "outlook_sync"
    private const val KEY_CONNECTED = "connected"
    private const val KEY_SIGN_IN_NEEDED = "sign_in_needed"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val KEY_LAST_ERROR = "last_error"
    private const val KEY_QUEUE_FROM = "queue_from"
    private const val KEY_MOVE_SIGN_IN_NEEDED = "move_sign_in_needed"
    private const val KEY_MOVE_ERROR = "move_error"
    private const val SOON_WORK_NAME = "outlook_sync_soon"
    private const val WORK_NAME = "outlook_sync"
    private const val GRAPH = "https://graph.microsoft.com/v1.0/me/messages"
    private const val DAY_MS = 86_400_000L
    private const val INTERVAL_HOURS = 6L

    private val mutex = Mutex()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isConnected(context: Context) = prefs(context).getBoolean(KEY_CONNECTED, false)
    fun needsSignIn(context: Context) = prefs(context).getBoolean(KEY_SIGN_IN_NEEDED, false)
    fun lastSync(context: Context) = prefs(context).getLong(KEY_LAST_SYNC, 0L)
    fun lastError(context: Context): String? = prefs(context).getString(KEY_LAST_ERROR, null)

    fun moveNeedsSignIn(context: Context) = prefs(context).getBoolean(KEY_MOVE_SIGN_IN_NEEDED, false)
    fun moveError(context: Context): String? = prefs(context).getString(KEY_MOVE_ERROR, null)

    /** Debits older than this are never queued. Set the first time the queue is used. */
    private fun queueFrom(context: Context): Long {
        val p = prefs(context)
        val saved = p.getLong(KEY_QUEUE_FROM, 0L)
        return if (saved > 0) saved else FinanceDates.startOfDay(FinanceDates.today())
            .also { p.edit().putLong(KEY_QUEUE_FROM, it).apply() }
    }

    /** After a data reset, only debits from now on come back. */
    fun restartQueue(context: Context) {
        prefs(context).edit().putLong(KEY_QUEUE_FROM, System.currentTimeMillis()).apply()
    }

    fun onConnected(context: Context) {
        prefs(context).edit().putBoolean(KEY_CONNECTED, true).putBoolean(KEY_SIGN_IN_NEEDED, false)
            .putBoolean(KEY_MOVE_SIGN_IN_NEEDED, false).apply()
        schedule(context)
    }

    fun disconnect(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        WorkManager.getInstance(context).cancelUniqueWork(SOON_WORK_NAME)
        prefs(context).edit().clear().apply()
    }

    private fun schedule(context: Context) {
        val work = PeriodicWorkRequestBuilder<OutlookSyncWorker>(INTERVAL_HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    /** Syncs a minute after the last sorting, so a run of them is moved in one go. */
    fun syncSoon(context: Context) {
        if (!isConnected(context)) return
        val work = OneTimeWorkRequestBuilder<OutlookSyncWorker>()
            .setInitialDelay(1, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(SOON_WORK_NAME, ExistingWorkPolicy.REPLACE, work)
    }

    /** True when the sync completed. Failures are recorded for the setup screen and the reminder. */
    suspend fun sync(context: Context): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        if (!isConnected(app)) return@withContext false
        mutex.withLock {
            try {
                pull(app, OutlookAuth.accessToken(app))
                prefs(app).edit().putBoolean(KEY_SIGN_IN_NEEDED, false).remove(KEY_LAST_ERROR).apply()
                moveSorted(app)
                true
            } catch (e: Exception) {
                Log.w(TAG, "sync failed", e)
                prefs(app).edit()
                    .putBoolean(KEY_SIGN_IN_NEEDED, e is OutlookAuth.SignInNeeded)
                    .putString(KEY_LAST_ERROR, e.message ?: e.javaClass.simpleName)
                    .apply()
                false
            }
        }
    }

    private suspend fun pull(context: Context, token: String) {
        val started = System.currentTimeMillis()
        val repo = FinanceRepository.getInstance(context)
        val from = queueFrom(context)
        // A day of overlap; the immutable message id keeps repeats from being counted twice.
        val since = Instant.ofEpochMilli(maxOf(from, lastSync(context)) - DAY_MS).truncatedTo(ChronoUnit.SECONDS)
        val known = repo.knownDebitIds()
        val found = mutableListOf<BankDebitEntity>()
        var next: String? = "$GRAPH?\$select=id,subject,from,receivedDateTime&\$top=100" +
            "&\$filter=" + Uri.encode("receivedDateTime ge $since")
        while (next != null) {
            val page = get(next, token)
            val messages = page.getJSONArray("value")
            for (i in 0 until messages.length()) {
                val m = messages.getJSONObject(i)
                val id = m.getString("id")
                val sender = m.optJSONObject("from")?.optJSONObject("emailAddress")?.optString("address").orEmpty()
                if (id in known || !EmailDebitParser.isBankSender(sender)) continue
                val body = get("$GRAPH/${Uri.encode(id)}?\$select=body", token).getJSONObject("body").optString("content")
                val receivedAt = Instant.parse(m.getString("receivedDateTime")).toEpochMilli()
                val debit = EmailDebitParser.parse(sender, m.optString("subject"), body, receivedAt) ?: continue
                if (debit.occurredAt >= from) found += DebitQueue.entity(id, debit)
            }
            next = page.optString("@odata.nextLink").ifEmpty { null }
        }
        repo.addDebits(found)
        // "debits" is the cache the first email build kept here.
        prefs(context).edit().remove("debits").putLong(KEY_LAST_SYNC, started).apply()
    }

    /** A failure here never fails the sync; whatever was not moved is tried again next time. */
    private suspend fun moveSorted(context: Context) {
        val repo = FinanceRepository.getInstance(context)
        try {
            val ids = repo.sortedMailIds()
            if (ids.isNotEmpty()) {
                val token = OutlookAuth.accessToken(context, toMove = true)
                MailTrash.move(ids, { url, body -> send(url, token, body) }, repo::markMailTrashed)
            }
            prefs(context).edit().putBoolean(KEY_MOVE_SIGN_IN_NEEDED, false).remove(KEY_MOVE_ERROR).apply()
        } catch (e: Exception) {
            Log.w(TAG, "moving sorted mails failed", e)
            val refused = e is OutlookAuth.SignInNeeded || (e is MailTrash.Failed && (e.code == 401 || e.code == 403))
            prefs(context).edit()
                .putBoolean(KEY_MOVE_SIGN_IN_NEEDED, refused)
                .putString(KEY_MOVE_ERROR, e.message ?: e.javaClass.simpleName)
                .apply()
        }
    }

    private fun send(url: String, token: String, body: String?): MailTrash.Reply {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Prefer", "IdType=\"ImmutableId\"")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            return MailTrash.Reply(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            connection.disconnect()
        }
    }

    private fun get(url: String, token: String): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Prefer", "IdType=\"ImmutableId\", outlook.body-content-type=\"text\"")
            val code = connection.responseCode
            if (code == 401) throw OutlookAuth.SignInNeeded()
            check(code == 200) { "Outlook returned HTTP $code" }
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }
}

class OutlookSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = FinanceRepository.getInstance(applicationContext)
        val before = repo.pendingCount()
        val ok = OutlookSync.sync(applicationContext)
        val after = repo.pendingCount()
        if (after > before) DailyNudge.postToSort(applicationContext, after)
        // A missing sign-in will not fix itself, so only other failures are retried.
        return if (ok || OutlookSync.needsSignIn(applicationContext)) Result.success() else Result.retry()
    }
}
