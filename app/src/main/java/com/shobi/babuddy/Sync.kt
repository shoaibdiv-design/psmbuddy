package com.shobi.babuddy

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Sends the queued actions to Odoo, oldest first. Each action carries a unique id, so sending
 * one twice (bad signal, app closed half-way) never creates doubles in Odoo.
 */
object Sync {
    class Result(val sent: Int, val waiting: Int, val loggedOut: Boolean)

    private val lock = Any()

    fun run(context: Context, prefs: Prefs): Result = synchronized(lock) {
        var sent = 0
        val q = prefs.queue()
        for (i in 0 until q.length()) {
            val action = q.getJSONObject(i)
            val uid = action.optString("uid")
            val body = JSONObject(action.optJSONObject("body")?.toString() ?: "{}")
            val file = action.optString("file")
            if (file.isNotEmpty()) {
                val f = File(file)
                if (f.exists()) {
                    body.put(action.optString("file_field", "photo"),
                        Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
                }
            }
            try {
                Api.post(prefs, action.getString("path"), body)
                prefs.removeFromQueue(uid)
                if (file.isNotEmpty()) File(file).delete()
                sent++
            } catch (e: IOException) {
                break   // no signal: try again later, in the same order
            } catch (e: ApiException) {
                if (e.httpCode == 401) {
                    return Result(sent, prefs.queue().length(), true)
                }
                // Odoo refused it (e.g. a store removed from the BA): drop it, keep the reason.
                prefs.lastSyncError = (action.optString("label") + ": " + e.message).trim()
                prefs.removeFromQueue(uid)
                if (file.isNotEmpty()) File(file).delete()
            }
        }
        Result(sent, prefs.queue().length(), false)
    }
}
