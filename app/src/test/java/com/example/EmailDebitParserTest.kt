package com.example

import com.example.finance.EmailDebitParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class EmailDebitParserTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: Int, hour: Int, minute: Int, month: Int = 12, second: Int = 0) =
        LocalDateTime.of(2026, month, day, hour, minute, second).atZone(zone).toInstant().toEpochMilli()

    private fun parse(from: String, body: String, received: Long, subject: String = "") =
        EmailDebitParser.parse(from, subject, body, received, zone)

    private val sbiBody = "Dear Cardholder,\n\n\nThis is to inform you that,\nRs.3,646.46 spent on your SBI Credit Card " +
        "ending with 1111 at JioRecharge on 07-12-26 via UPI (Ref No. 000000000000). Trxn. not done by you?"

    @Test
    fun sbiUsesArrivalTimeOnTheSameDayAndTheBodyDateOtherwise() {
        val sameDay = parse("onlinesbicard@sbicard.com", sbiBody, at(7, 18, 30))!!
        assertEquals(EmailDebitParser.Debit("SBI CC", 364_646, at(7, 18, 30), "JioRecharge", "1111"), sameDay)
        assertEquals(at(7, 12, 0), parse("onlinesbicard@sbicard.com", sbiBody, at(8, 0, 5))!!.occurredAt)
    }

    @Test
    fun sbiSlashDateWithoutViaUpi() {
        val body = "Dear Cardholder, This is to inform you that, Rs.603.00 spent on your SBI Credit Card ending 1111 " +
            "at MYNTRADESIGNSPVTLTD on 10/12/26. Trxn. not done by you? Report at https://sbicard.com/Dispute ."
        assertEquals(
            EmailDebitParser.Debit("SBI CC", 60_300, at(10, 8, 10), "MYNTRADESIGNSPVTLTD", "1111"),
            parse("onlinesbicard@sbicard.com", body, at(10, 8, 10))
        )
    }

    @Test
    fun idfc() {
        val body = "Your transaction was successful!\n\nINR 2.00 was spent using your IDFC FIRST Bank Credit Card ending " +
            "XX1111 at MICROSOFT INDIA on 08 DEC 2026 at 09:32 PM.\n\nAvailable Limit: INR 24998"
        assertEquals(
            EmailDebitParser.Debit("IDFC CC", 200, at(8, 21, 32), "MICROSOFT INDIA", "1111"),
            parse("noreply@idfcfirstbank.com", body, at(8, 21, 35))
        )
    }

    @Test
    fun indusIndApprovedOnly() {
        val body = "The transaction on your IndusInd Bank Credit Card ending 1111 for INR 580.86 on 27-11-2026 " +
            "12:14:03 pm at Book My Show Smart G is Approved. Available Limit: INR 127,419.14."
        assertEquals(
            EmailDebitParser.Debit("IndusInd CC", 58_086, at(27, 12, 14, month = 11, second = 3), "Book My Show Smart G", "1111"),
            parse("TransactionAlert@indusind.com", body, at(27, 12, 15, month = 11))
        )
        assertNull(parse("transactionalert@indusind.com", body.replace("is Approved", "is Declined"), at(27, 12, 15)))
    }

    @Test
    fun axisReadsPayeeAndTimeFromTheBody() {
        val subject = "INR 1970.00 was debited from your A/c no. XX1111."
        val body = "Amount Debited:\r\nINR 1970.00\r\n[https://example.com/a.png]\r\nDate & Time:\r\n07-12-26, 15:11:28 IST\r\n" +
            "[https://example.com/b.png]\r\nTransaction Info:\r\nUPI/P2M/000000000000/SOME KIRANA STORE\r\n\r\nIf this transaction was not initiated by you:"
        assertEquals(
            EmailDebitParser.Debit("Axis", 197_000, at(7, 15, 11, second = 28), "SOME KIRANA STORE", "1111"),
            parse("alerts@axis.bank.in", body, at(7, 15, 12), subject)
        )
        assertNull(parse("alerts@axis.bank.in", body, at(7, 15, 12), "INR 1970.00 was credited to your A/c."))
    }

    @Test
    fun otherSendersAreIgnored() {
        assertNull(parse("alerts@example.com", sbiBody, at(7, 18, 30)))
        assertNull(parse("onlinesbicard@sbicard.com", "Your OTP for Rs.500 is 123456", at(7, 18, 30)))
    }
}
