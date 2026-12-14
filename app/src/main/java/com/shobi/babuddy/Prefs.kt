package com.shobi.babuddy

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Small wrapper around SharedPreferences. */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("ba_buddy", Context.MODE_PRIVATE)

    private fun str(key: String, def: String = "") = sp.getString(key, def) ?: def
    private fun put(key: String, v: String) = sp.edit().putString(key, v).apply()

    var serverUrl: String get() = str("server_url"); set(v) = put("server_url", v)
    var dbName: String get() = str("db_name"); set(v) = put("db_name", v.trim())
    var sessionCookie: String get() = str("session_cookie"); set(v) = put("session_cookie", v)
    var token: String get() = str("token"); set(v) = put("token", v)
    var username: String get() = str("username"); set(v) = put("username", v)

    /** Last profile received from Odoo: stores, products, day state (JSON). */
    var profileJson: String get() = str("profile", "{}"); set(v) = put("profile", v)
    fun profile(): JSONObject = try { JSONObject(profileJson) } catch (e: Exception) { JSONObject() }

    /** Actions waiting to be sent to Odoo, in order (JSON array). */
    var queueJson: String get() = str("queue", "[]"); set(v) = put("queue", v)
    fun queue(): JSONArray = try { JSONArray(queueJson) } catch (e: Exception) { JSONArray() }

    @Synchronized
    fun enqueue(action: JSONObject) {
        val q = queue()
        q.put(action)
        queueJson = q.toString()
    }

    @Synchronized
    fun removeFromQueue(uid: String) {
        val q = queue()
        val out = JSONArray()
        for (i in 0 until q.length()) {
            val a = q.getJSONObject(i)
            if (a.optString("uid") != uid) out.put(a)
        }
        queueJson = out.toString()
    }

    var lastSyncError: String get() = str("last_sync_error"); set(v) = put("last_sync_error", v)

    /** What this phone did today, so the screens are right even before Odoo has heard about it. */
    var localDate: String get() = str("local_date"); set(v) = put("local_date", v)
    var localDayStart: Long get() = sp.getLong("local_day_start", 0L); set(v) = sp.edit().putLong("local_day_start", v).apply()
    var localDayEnd: Long get() = sp.getLong("local_day_end", 0L); set(v) = sp.edit().putLong("local_day_end", v).apply()

    /** storeId -> {"uid": visit uid, "status": "in_store"|"done"} for today. */
    var localVisits: String get() = str("local_visits", "{}"); set(v) = put("local_visits", v)
    fun visits(): JSONObject = try { JSONObject(localVisits) } catch (e: Exception) { JSONObject() }
    fun setVisit(storeId: Int, uid: String, status: String) {
        val v = visits()
        v.put(storeId.toString(), JSONObject().put("uid", uid).put("status", status))
        localVisits = v.toString()
    }

    /** Sales lines being entered for a visit: visit uid -> [{product_id, name, qty}]. */
    var cartsJson: String get() = str("carts", "{}"); set(v) = put("carts", v)
    fun cart(uid: String): JSONArray = try { JSONObject(cartsJson).optJSONArray(uid) ?: JSONArray() } catch (e: Exception) { JSONArray() }
    fun saveCart(uid: String, lines: JSONArray) {
        val all = try { JSONObject(cartsJson) } catch (e: Exception) { JSONObject() }
        all.put(uid, lines)
        cartsJson = all.toString()
    }
    fun dropCart(uid: String) {
        val all = try { JSONObject(cartsJson) } catch (e: Exception) { JSONObject() }
        all.remove(uid)
        cartsJson = all.toString()
    }

    /** Live location: on from Day start to Day end. */
    var liveTracking: Boolean get() = sp.getBoolean("live_tracking", false); set(v) = sp.edit().putBoolean("live_tracking", v).apply()
    var lastLiveFix: Long get() = sp.getLong("last_live_fix", 0L); set(v) = sp.edit().putLong("last_live_fix", v).apply()
    /** Photos shared today on this phone (for the day-end summary). */
    var photosToday: Int get() = sp.getInt("photos_today", 0); set(v) = sp.edit().putInt("photos_today", v).apply()
    /** Visit uids whose sales were already taken from Odoo (so they are restored only once). */
    var restoredCarts: String get() = str("restored_carts", ""); set(v) = put("restored_carts", v)

    /** Clears yesterday's local state when the date changes. */
    fun rollDay(today: String) {
        if (localDate != today) {
            localDate = today
            localDayStart = 0L
            localDayEnd = 0L
            localVisits = "{}"
            cartsJson = "{}"
            restoredCarts = ""
            photosToday = 0
            liveTracking = false
        }
    }

    fun logout() {
        token = ""
        profileJson = "{}"
        localVisits = "{}"
        cartsJson = "{}"
        localDayStart = 0L
        localDayEnd = 0L
        lastSyncError = ""
        liveTracking = false
        photosToday = 0
        restoredCarts = ""
    }
}
