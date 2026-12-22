package com.example.finance

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/** Reads a bank's debit email. One strict pattern per bank, so OTPs, statements and declines never match. */
object EmailDebitParser {

    data class Debit(
        val bank: String,
        val amountPaise: Long,
        val occurredAt: Long,
        val payee: String?,
        /** Last four digits of the card or account. */
        val last4: String? = null
    )

    private class Match(
        val amount: String,
        val last4: String?,
        val payee: String? = null,
        val date: LocalDate? = null,
        val time: LocalTime? = null
    )

    private class Bank(val label: String, val read: (subject: String, body: String) -> Match?)

    private const val AMOUNT = """([\d,]+(?:\.\d{1,2})?)"""

    private fun formatter(pattern: String): DateTimeFormatter =
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(Locale.US)

    private fun date(raw: String, pattern: String) = runCatching { LocalDate.parse(raw, formatter(pattern)) }.getOrNull()
    private fun time(raw: String, pattern: String) = runCatching { LocalTime.parse(raw, formatter(pattern)) }.getOrNull()

    private val sbi = Regex(
        """(?i)Rs\.?\s*$AMOUNT spent on your SBI Credit Card ending (?:with )?\w*?(\d{4}) at (.+?) on (\d{2}[-/]\d{2}[-/]\d{2})\b"""
    )
    private val idfc = Regex(
        """(?i)INR $AMOUNT was spent using your IDFC FIRST Bank Credit Card ending \w*?(\d{4}) at (.+?) on (\d{2} [A-Z]{3} \d{4}) at (\d{2}:\d{2} [AP]M)"""
    )
    private val indus = Regex(
        """(?i)IndusInd Bank Credit Card ending \w*?(\d{4}) for INR $AMOUNT on (\d{2}-\d{2}-\d{4}) (\d{2}:\d{2}:\d{2} [ap]m) at (.+?) is Approved"""
    )
    private val axis = Regex("""(?i)INR $AMOUNT was debited from your A/c(?: no\. \w*?(\d{4}))?""")
    private val axisWhen = Regex("""Date & Time: (?:\[[^\]]*] )?(\d{2}-\d{2}-\d{2}), (\d{2}:\d{2}:\d{2})""")
    private val axisInfo = Regex("""Transaction Info: (.+?)(?= If this transaction| Feel free| \[|$)""")

    /** "UPI/P2M/<ref>/NAME" → "NAME"; other kinds of transaction info are kept whole. */
    private fun axisPayee(info: String) =
        if (info.startsWith("UPI/")) info.split('/').getOrNull(3) else info.take(40)

    private val banks = mapOf(
        "onlinesbicard@sbicard.com" to Bank("SBI CC") { _, body ->
            sbi.find(body)?.destructured?.let { (amount, last4, payee, day) -> Match(amount, last4, payee, date(day.replace('/', '-'), "dd-MM-yy")) }
        },
        "noreply@idfcfirstbank.com" to Bank("IDFC CC") { _, body ->
            idfc.find(body)?.destructured?.let { (amount, last4, payee, day, at) ->
                Match(amount, last4, payee, date(day, "dd MMM yyyy"), time(at, "hh:mm a"))
            }
        },
        "transactionalert@indusind.com" to Bank("IndusInd CC") { _, body ->
            indus.find(body)?.destructured?.let { (last4, amount, day, at, payee) ->
                Match(amount, last4, payee, date(day, "dd-MM-yyyy"), time(at, "hh:mm:ss a"))
            }
        },
        "alerts@axis.bank.in" to Bank("Axis") { subject, body ->
            axis.find(subject)?.let { found ->
                val at = axisWhen.find(body)
                Match(
                    amount = found.groupValues[1],
                    last4 = found.groupValues[2].ifEmpty { null },
                    payee = axisInfo.find(body)?.let { axisPayee(it.groupValues[1]) },
                    date = at?.let { date(it.groupValues[1], "dd-MM-yy") },
                    time = at?.let { time(it.groupValues[2], "HH:mm:ss") }
                )
            }
        }
    )

    fun isBankSender(address: String) = address.trim().lowercase() in banks

    private fun clean(text: String) = text.replace(Regex("[\\s\\u00a0\\u200b\\u200c]+"), " ").trim()

    fun parse(
        from: String,
        subject: String,
        body: String,
        receivedAt: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): Debit? {
        val bank = banks[from.trim().lowercase()] ?: return null
        val match = bank.read(clean(subject), clean(body)) ?: return null
        val paise = runCatching { BigDecimal(match.amount.replace(",", "")).movePointRight(2).toLong() }.getOrNull()
        if (paise == null || paise <= 0) return null
        return Debit(bank.label, paise, occurredAt(match, receivedAt, zone), match.payee?.trim(), match.last4)
    }

    /** The transaction's own date and time when the email states them, else when the email arrived. */
    private fun occurredAt(match: Match, receivedAt: Long, zone: ZoneId): Long {
        val day = match.date ?: return receivedAt
        val at = match.time
            ?: if (Instant.ofEpochMilli(receivedAt).atZone(zone).toLocalDate() == day) return receivedAt else LocalTime.NOON
        return LocalDateTime.of(day, at).atZone(zone).toInstant().toEpochMilli()
    }
}
