package com.example.finance

import android.content.Context
import android.provider.Telephony
import android.util.Log
import com.example.DebitParser
import com.example.PayeeParser
import java.security.MessageDigest

/**
 * Bank SMS shown as tap-to-confirm memory aids while logging (plan §7).
 *
 * Hints are computed on demand from the SMS store. They are never stored and never become
 * expenses by themselves: the owner taps one to prefill the sheet and still picks For and What.
 */
object SmsHints {
    private const val TAG = "SmsHints"
    private const val DEDUPE_WINDOW_MS = 10 * 60 * 1000L

    data class RawSms(val sender: String, val body: String, val receivedAt: Long)

    data class Hint(
        val key: String,
        val amountPaise: Long,
        /** Normalised sender, e.g. "HDFCBK". Also the key for remembering which method it maps to. */
        val sender: String,
        val receivedAt: Long,
        val payee: String?
    )

    /**
     * Wording that means a payment is pending, requested or being verified rather than done.
     * "Never share OTP with anyone" boilerplate on real debit alerts deliberately does not match.
     */
    private val intentPatterns = listOf(
        Regex("""(?i)\b(otp|one[- ]time password|verification code)\b[^.]{0,40}?\b(is|for|to)\b"""),
        Regex("""(?i)\b(otp|one[- ]time password|verification code)\s*[:=-]?\s*\d{4,8}\b"""),
        Regex("""(?i)\bto pay\b"""),
        Regex("""(?i)\bwill be (debited|deducted|charged)\b"""),
        Regex("""(?i)\b(payment|money|collect)\s+request\b"""),
        Regex("""(?i)\brequested\b"""),
        Regex("""(?i)\bmandate\b"""),
        Regex("""(?i)\bauto[- ]?pay\b[^.]{0,30}\b(set ?up|registered|created|activated)\b"""),
        Regex("""(?i)\bdue (on|date|by)\b"""),
        Regex("""(?i)\b(declined|failed|unsuccessful|reversed)\b""")
    )

    fun isIntentOnly(body: String): Boolean = intentPatterns.any { it.containsMatchIn(body) }

    /** "VM-HDFCBK-S" → "HDFCBK". Phone numbers are kept as-is (minus spaces). */
    fun normaliseSender(sender: String): String {
        val key = DebitParser.normalizeSenderKey(sender)
        val parts = key.split('-').filter { it.isNotEmpty() }
        return when {
            parts.size >= 2 && parts[0].length == 2 -> parts[1]
            else -> parts.firstOrNull() ?: key
        }
    }

    /** Debit SMS → deduped hints, oldest first. Pure, so it is unit-tested directly. */
    fun extract(messages: List<RawSms>): List<Hint> {
        val hints = mutableListOf<Hint>()
        for (sms in messages.sortedBy { it.receivedAt }) {
            if (isIntentOnly(sms.body)) continue
            val debit = DebitParser.parse(sms.body, sms.sender) ?: continue
            val sender = normaliseSender(sms.sender)
            val duplicate = hints.any {
                it.sender == sender && it.amountPaise == debit.amountPaise &&
                    sms.receivedAt - it.receivedAt in 0..DEDUPE_WINDOW_MS
            }
            if (duplicate) continue
            hints += Hint(
                key = key(sender, debit.amountPaise, sms.receivedAt),
                amountPaise = debit.amountPaise,
                sender = sender,
                receivedAt = sms.receivedAt,
                payee = runCatching { PayeeParser.parse(sms.body)?.name }.getOrNull()
            )
        }
        return hints
    }

    /** Hides hints already dismissed, already used, or matched by an expense of the same amount that day. */
    fun visible(hints: List<Hint>, dayExpenses: List<ExpenseEntity>, dismissed: Set<String>): List<Hint> {
        val usedKeys = dayExpenses.mapNotNull { it.hintKey }.toSet()
        // Each expense can absorb one hint of its amount, so two ₹40 teas need two entries.
        val unmatched = dayExpenses.filter { it.hintKey == null }.map { it.amountPaise }.toMutableList()
        return hints.filter { h ->
            when {
                h.key in dismissed || h.key in usedKeys -> false
                unmatched.remove(h.amountPaise) -> false
                else -> true
            }
        }
    }

    fun key(sender: String, amountPaise: Long, receivedAt: Long): String {
        val minute = receivedAt / 60_000
        val digest = MessageDigest.getInstance("SHA-256").digest("$sender|$amountPaise|$minute".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    /** Inbox SMS received between [fromMillis] (inclusive) and [toMillis] (exclusive). Empty without permission. */
    fun readInbox(context: Context, fromMillis: Long, toMillis: Long): List<RawSms> = try {
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.DATE} < ?",
            arrayOf(fromMillis.toString(), toMillis.toString()),
            "${Telephony.Sms.DATE} ASC"
        )?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(RawSms(c.getString(0).orEmpty(), c.getString(1).orEmpty(), c.getLong(2)))
                }
            }
        } ?: emptyList()
    } catch (e: Exception) {
        Log.w(TAG, "inbox read failed", e)
        emptyList()
    }

    /** All raw hints per day for the given days (before hiding). */
    fun forDays(context: Context, days: List<String>): Map<String, List<Hint>> {
        if (days.isEmpty()) return emptyMap()
        val sorted = days.sorted()
        val messages = readInbox(context, FinanceDates.startOfDay(sorted.first()), FinanceDates.startOfDay(FinanceDates.shift(sorted.last(), 1)))
        val byDay = messages.groupBy { FinanceDates.dayOf(it.receivedAt) }
        return sorted.associateWith { extract(byDay[it].orEmpty()) }
    }
}
