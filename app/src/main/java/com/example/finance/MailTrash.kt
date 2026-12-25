package com.example.finance

import android.net.Uri
import org.json.JSONObject

/**
 * Puts debit emails in Outlook's Deleted Items. It only ever moves: nothing here sends a DELETE,
 * so a mail can always be dragged back.
 */
object MailTrash {
    private const val ROOT = "https://graph.microsoft.com/v1.0/me"
    private const val TRASH = "deleteditems"

    class Reply(val code: Int, val body: String)

    /** Sends one Graph request; a non-null body means a JSON POST. */
    fun interface Http {
        fun send(url: String, body: String?): Reply
    }

    class Failed(val code: Int) : Exception("Outlook returned HTTP $code")

    /** Calls [done] for each mail that needs nothing more, so a failure part-way keeps the progress. */
    suspend fun move(ids: List<String>, http: Http, done: suspend (String) -> Unit) {
        if (ids.isEmpty()) return
        val trashId = read(http.send("$ROOT/mailFolders/$TRASH?\$select=id", null)).getString("id")
        for (id in ids) {
            val url = "$ROOT/messages/${Uri.encode(id)}"
            val found = http.send("$url?\$select=parentFolderId", null)
            // 404: the owner already removed it.
            if (found.code != 404 && read(found).getString("parentFolderId") != trashId) {
                val moved = http.send("$url/move", JSONObject().put("destinationId", TRASH).toString())
                if (moved.code != 404) read(moved)
            }
            done(id)
        }
    }

    private fun read(reply: Reply): JSONObject {
        if (reply.code !in 200..299) throw Failed(reply.code)
        return JSONObject(reply.body)
    }
}
