package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.finance.BankDebitEntity
import com.example.finance.DebitStatus
import com.example.finance.FinanceDatabase
import com.example.finance.MailTrash
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MailTrashTest {

    private fun debit(id: String, status: String, expenseId: String? = null, trashed: Boolean = false) =
        BankDebitEntity(id, "SBI CC 1111", 100, 0, "2026-12-24", "SHOP", status, expenseId, trashed)

    @Test
    fun onlySortedPaymentsNotYetMovedQualify() = runBlocking {
        val db = FinanceDatabase.inMemory(ApplicationProvider.getApplicationContext<Context>())
        val dao = db.financeDao()
        dao.insertDebits(
            listOf(
                debit("waiting", DebitStatus.NEW),
                debit("requeued", DebitStatus.NEW, "e0"),
                debit("notSpend", DebitStatus.NOT_SPEND),
                debit("sorted", DebitStatus.SORTED, "e1"),
                debit("moved", DebitStatus.SORTED, "e2", trashed = true)
            )
        )
        assertEquals(listOf("sorted"), dao.sortedMailIds())
        dao.markMailTrashed("sorted")
        assertEquals(emptyList<String>(), dao.sortedMailIds())
        db.close()
    }

    /** Records every request; "gone" no longer exists and "binned" is already in Deleted Items. */
    private class FakeOutlook(private val moveCode: Int = 201) : MailTrash.Http {
        val posts = mutableListOf<Pair<String, String>>()
        override fun send(url: String, body: String?): MailTrash.Reply {
            if (body != null) {
                posts += url.substringAfter("/me/") to body
                return MailTrash.Reply(moveCode, "{}")
            }
            return when {
                "/mailFolders/deleteditems" in url -> MailTrash.Reply(200, """{"id":"TRASH"}""")
                "/messages/gone" in url -> MailTrash.Reply(404, "")
                "/messages/binned" in url -> MailTrash.Reply(200, """{"parentFolderId":"TRASH"}""")
                else -> MailTrash.Reply(200, """{"parentFolderId":"INBOX"}""")
            }
        }
    }

    @Test
    fun movesOnlyWhatIsStillOutsideDeletedItems() = runBlocking {
        val outlook = FakeOutlook()
        val done = mutableListOf<String>()
        MailTrash.move(listOf("inbox", "gone", "binned"), outlook) { done += it }
        assertEquals(listOf("messages/inbox/move" to """{"destinationId":"deleteditems"}"""), outlook.posts)
        assertEquals(listOf("inbox", "gone", "binned"), done)
    }

    @Test
    fun aRefusedMoveIsNotMarkedDone() {
        val done = mutableListOf<String>()
        val failure = assertThrows(MailTrash.Failed::class.java) {
            runBlocking { MailTrash.move(listOf("inbox"), FakeOutlook(moveCode = 403)) { done += it } }
        }
        assertEquals(403, failure.code)
        assertEquals(emptyList<String>(), done)
    }
}
