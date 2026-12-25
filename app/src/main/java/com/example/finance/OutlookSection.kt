package com.example.finance

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** Connect Outlook, see when it last synced, sync by hand. */
@Composable
fun OutlookSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var signInError by remember { mutableStateOf<String?>(null) }

    val repo = remember { FinanceRepository.getInstance(context) }
    val waiting by repo.observePendingDebits().collectAsState(initial = emptyList())
    val connected = remember(version) { OutlookSync.isConnected(context) }
    val status = remember(version, waiting.size) {
        val error = OutlookSync.lastError(context)
        val last = OutlookSync.lastSync(context)
        when {
            !connected -> "Not connected. Bank debit emails fill in your payments once you sign in. " +
                "Sorted ones are moved to Deleted Items."
            error == null && OutlookSync.moveNeedsSignIn(context) ->
                "Sign in again to let sorted debit emails move to Deleted Items."
            error == null && OutlookSync.moveError(context) != null ->
                "Synced, but sorted emails were not moved: ${OutlookSync.moveError(context)}"
            error != null -> "Last sync failed: $error"
            last == 0L -> "Connected, not synced yet."
            else -> "Synced ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(last))} · " +
                "${waiting.size} to sort"
        }
    }

    fun run(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            signInError = null
            try {
                block()
            } catch (e: Exception) {
                signInError = e.message ?: e.javaClass.simpleName
            }
            busy = false
            version++
        }
    }

    fun connect() = run {
        val activity = context.activity() ?: error("No screen to sign in from")
        if (OutlookAuth.signIn(activity)) {
            OutlookSync.onConnected(context)
            OutlookSync.sync(context)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FinLabel("Outlook alerts")
        FinHint(if (busy) "Working…" else signInError ?: status)
        Row {
            if (!connected || OutlookSync.needsSignIn(context) || OutlookSync.moveNeedsSignIn(context)) {
                TextButton(enabled = !busy, onClick = { connect() }) {
                    Text(if (connected) "Sign in again" else "Connect", color = AccentBlue, fontFamily = FontFamily.Monospace)
                }
            }
            if (connected) {
                TextButton(enabled = !busy, onClick = { run { OutlookSync.sync(context) } }) {
                    Text("Sync now", color = AccentBlue, fontFamily = FontFamily.Monospace)
                }
                TextButton(enabled = !busy, onClick = { run { OutlookAuth.signOut(context); OutlookSync.disconnect(context) } }) {
                    Text("Disconnect", color = TextSecondary, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}
