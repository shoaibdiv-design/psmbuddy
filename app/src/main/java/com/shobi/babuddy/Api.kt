package com.shobi.babuddy

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Error message sent back by Odoo (or a clear message about the connection). */
class ApiException(message: String, val httpCode: Int) : Exception(message)

object Api {
    const val LOGIN = "/ba_buddy/api/login"
    const val LOGOUT = "/ba_buddy/api/logout"
    const val PROFILE = "/ba_buddy/api/profile"
    const val DAY_START = "/ba_buddy/api/day/start"
    const val DAY_END = "/ba_buddy/api/day/end"
    const val CHECKIN = "/ba_buddy/api/checkin"
    const val CHECKOUT = "/ba_buddy/api/checkout"
    const val PHOTO = "/ba_buddy/api/photo"
    const val SALES = "/ba_buddy/api/sales"
    const val POINTS = "/ba_buddy/api/points"

    private class NoDatabaseException : Exception()
    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    /** Blocking call: never on the main thread. */
    @Throws(IOException::class, ApiException::class)
    fun post(prefs: Prefs, path: String, body: JSONObject): JSONObject {
        if (prefs.dbName.isNotEmpty() && prefs.sessionCookie.isEmpty()) {
            prefs.sessionCookie = openDatabaseSession(prefs.serverUrl, prefs.dbName)
        }
        try {
            return once(prefs.serverUrl, path, prefs.token, body, prefs.sessionCookie)
        } catch (e: NoDatabaseException) {
            if (prefs.dbName.isEmpty()) {
                throw ApiException("This server has more than one database. Enter the database name, " +
                        "or check that the BA Buddy module is installed.", 404)
            }
            // Odoo forgot the database session (they expire): open a new one and try again.
            prefs.sessionCookie = openDatabaseSession(prefs.serverUrl, prefs.dbName)
            try {
                return once(prefs.serverUrl, path, prefs.token, body, prefs.sessionCookie)
            } catch (e2: NoDatabaseException) {
                throw ApiException("Database \"${prefs.dbName}\" was not found, or the BA Buddy module isn't installed in it.", 404)
            }
        }
    }

    private fun once(baseUrl: String, path: String, token: String, body: JSONObject, cookie: String): JSONObject {
        val conn = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.doOutput = true
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            if (token.isNotEmpty()) conn.setRequestProperty("X-Buddy-Token", token)
            if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", "session_id=$cookie")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val json = try {
                JSONObject(text)
            } catch (e: Exception) {
                if (code == 404 || code in 300..399) throw NoDatabaseException()
                throw ApiException("The server gave an unexpected reply (HTTP $code). Check the server address.", code)
            }
            if (code !in 200..299 || !json.optBoolean("ok", false)) {
                throw ApiException(json.optString("error", "Server error (HTTP $code)."), code)
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

    /** Opens /web/login?db=NAME and returns the session_id cookie Odoo sets for that database. */
    private fun openDatabaseSession(baseUrl: String, db: String): String {
        val conn = URL(baseUrl.trimEnd('/') + "/web/login?db=" + URLEncoder.encode(db, "UTF-8"))
            .openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.responseCode
            for ((key, values) in conn.headerFields) {
                if (key == null || !key.equals("Set-Cookie", ignoreCase = true)) continue
                for (c in values) {
                    val first = c.substringBefore(';').trim()
                    if (first.startsWith("session_id=")) {
                        val v = first.removePrefix("session_id=")
                        if (v.isNotEmpty()) return v
                    }
                }
            }
            throw ApiException("Database \"$db\" was not found on this server. Check the spelling.", 404)
        } finally {
            conn.disconnect()
        }
    }

    /** Without http:// or https://, an IP address gets http://, a domain gets https://. */
    fun normalizeUrl(input: String): String {
        var url = input.trim().trimEnd('/')
        if (url.isEmpty()) return url
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            val host = url.substringBefore('/').substringBefore(':')
            url = if (IPV4.matches(host) || host == "localhost") "http://$url" else "https://$url"
        }
        val start = url.indexOf("//") + 2
        for (suffix in listOf("/odoo", "/web")) {
            val idx = url.indexOf(suffix, startIndex = start)
            if (idx > 0) url = url.substring(0, idx)
        }
        return url
    }
}
