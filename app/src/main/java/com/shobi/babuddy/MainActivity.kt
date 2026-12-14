package com.shobi.babuddy

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/** BA Buddy - author Shobi (A4 Technology). */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var backView: TextView
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView

    private enum class Screen { LOGIN, HOME, STORE, SALES, SALES_EDIT }
    private var screen = Screen.LOGIN
    private var currentStoreId = 0
    private var goBack: () -> Unit = { showHome() }

    // Camera
    private var cameraFile: File? = null
    private var cameraStamp: List<String> = emptyList()
    private var cameraDone: ((File?) -> Unit)? = null
    // Location permission
    private var afterPermission: (() -> Unit)? = null

    // Colours: one per process, used for its icon and button everywhere in the app.
    private val navy = Color.parseColor("#1E3A8A")        // top bar, headings
    private val amber = Color.parseColor("#E98A15")       // day start
    private val indigo = Color.parseColor("#4F46E5")      // day end
    private val teal = Color.parseColor("#0E9F84")        // check in, attendance, live location
    private val blue = Color.parseColor("#3B6FE0")        // sales
    private val purple = Color.parseColor("#7C5CDB")      // photos
    private val green = Color.parseColor("#16A34A")       // check out, done
    private val red = Color.parseColor("#E5484D")         // targets, warnings
    private val slate = Color.parseColor("#475467")       // sync, log out, pending
    private val ink = Color.parseColor("#101828")
    private val grey = Color.parseColor("#667085")
    private val line = Color.parseColor("#E4E7EC")
    private val page = Color.parseColor("#F4F6FA")

    private val periodic = object : Runnable {
        override fun run() {
            if (prefs.token.isNotEmpty()) syncNow(refresh = true)
            ui.postDelayed(this, 60_000)
        }
    }

    // ------------------------------------------------------------------ lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        buildFrame()
        if (prefs.token.isEmpty()) showLogin() else showHome()
    }

    override fun onResume() {
        super.onResume()
        ui.removeCallbacks(periodic)
        ui.postDelayed(periodic, 1_000)
        if (prefs.token.isNotEmpty()) ensureTracking()
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(periodic)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (screen == Screen.HOME || screen == Screen.LOGIN) @Suppress("DEPRECATION") super.onBackPressed()
        else goBack()
    }

    // ------------------------------------------------------------------ small UI helpers
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun soft(c: Int): Int = Color.argb(30, Color.red(c), Color.green(c), Color.blue(c))
    private fun round(color: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); if (stroke != 0) setStroke(dp(1), stroke)
    }
    private fun wrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun full(h: Int = ViewGroup.LayoutParams.WRAP_CONTENT) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h)
    private fun row(parent: LinearLayout): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        parent.addView(r, full())
        return r
    }
    private fun column(parent: LinearLayout, weight: Float = 1f): LinearLayout {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        parent.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight))
        return c
    }

    private fun buildFrame() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(page) }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(navy)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        backView = TextView(this).apply {
            text = "‹"
            textSize = 30f
            setTextColor(Color.WHITE)
            setPadding(dp(2), 0, dp(14), dp(2))
            visibility = View.GONE
            setOnClickListener { goBack() }
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleView = TextView(this).apply {
            textSize = 19f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setSingleLine(true)
        }
        subtitleView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#C7D2FE"))
            setSingleLine(true)
        }
        titles.addView(titleView)
        titles.addView(subtitleView)
        bar.addView(backView)
        bar.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        scroll = ScrollView(this).apply { isFillViewport = true }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(28))
        }
        scroll.addView(body)
        root.addView(bar)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun page(title: String, subtitle: String, back: (() -> Unit)?) {
        titleView.text = title
        subtitleView.text = subtitle
        subtitleView.visibility = if (subtitle.isEmpty()) View.GONE else View.VISIBLE
        backView.visibility = if (back != null) View.VISIBLE else View.GONE
        goBack = back ?: { showHome() }
        body.removeAllViews()
        scroll.scrollTo(0, 0)
    }

    private fun text(s: String, size: Float = 15f, color: Int = ink, bold: Boolean = false,
                     parent: LinearLayout = body): TextView {
        val t = TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(1), 0, dp(1))
        }
        parent.addView(t)
        return t
    }

    private fun card(parent: LinearLayout = body, accentColor: Int = 0): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = round(Color.WHITE, 16, if (accentColor != 0) accentColor else line)
            elevation = dp(1).toFloat()
        }
        parent.addView(c, full().apply { bottomMargin = dp(12) })
        return c
    }

    /** Coloured rounded square with a white icon (solid) or a coloured icon on a light tint (soft). */
    private fun icon(parent: LinearLayout, res: Int, color: Int, size: Int = 40, solid: Boolean = false): ImageView {
        val v = ImageView(this).apply {
            setImageResource(res)
            if (!solid) setColorFilter(color)
            background = round(if (solid) color else soft(color), size * 3 / 10)
            val pad = dp(size / 5)
            setPadding(pad, pad, pad, pad)
        }
        parent.addView(v, LinearLayout.LayoutParams(dp(size), dp(size)).apply { rightMargin = dp(12) })
        return v
    }

    private class Btn(val root: LinearLayout, val label: TextView) {
        fun busy(text: String) { root.isEnabled = false; root.alpha = 0.6f; label.text = text }
        fun ready(text: String) { root.isEnabled = true; root.alpha = 1f; label.text = text }
    }

    /** Full-width button with an icon: filled in the process colour, or outlined. */
    private fun button(label: String, iconRes: Int, color: Int, filled: Boolean = true, parent: LinearLayout = body,
                       onClick: () -> Unit): Btn {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = if (filled) round(color, 12) else round(Color.WHITE, 12, color)
            isClickable = true
            setOnClickListener { onClick() }
        }
        val img = ImageView(this).apply { setImageResource(iconRes); if (!filled) setColorFilter(color) }
        b.addView(img, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(10) })
        val t = TextView(this).apply {
            text = label
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (filled) Color.WHITE else color)
        }
        b.addView(t)
        parent.addView(b, full(dp(52)).apply { topMargin = dp(10) })
        return Btn(b, t)
    }

    /** Big coloured tile for the main step of a screen (title + one line). */
    private fun bigAction(title: String, sub: String, iconRes: Int, color: Int, parent: LinearLayout = body,
                          onClick: () -> Unit) {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = round(color, 16)
            isClickable = true
            setOnClickListener { onClick() }
        }
        icon(b, iconRes, Color.WHITE, 46, solid = false).apply { background = round(Color.argb(45, 255, 255, 255), 14) }
        val c = column(b)
        text(title, 18f, Color.WHITE, true, c)
        text(sub, 13f, Color.argb(225, 255, 255, 255), parent = c)
        text("›", 28f, Color.WHITE, parent = b)
        parent.addView(b, full().apply { topMargin = dp(10) })
    }

    private fun chip(label: String, color: Int, parent: LinearLayout): TextView {
        val t = TextView(this).apply {
            text = label
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color)
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = round(soft(color), 12)
        }
        parent.addView(t, wrap())
        return t
    }

    private fun section(label: String, iconRes: Int, color: Int, extra: String = "") {
        val r = row(body)
        r.setPadding(0, dp(8), 0, dp(8))
        icon(r, iconRes, color, 28)
        text(label, 16f, ink, true, r)
        if (extra.isNotEmpty()) {
            r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            chip(extra, color, r)
        }
    }

    private fun input(hint: String, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT,
                      parent: LinearLayout = body): EditText {
        val e = EditText(this).apply {
            this.hint = hint
            setText(value)
            inputType = type
            textSize = 16f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = round(Color.parseColor("#F9FAFB"), 10, line)
            setSingleLine(type != (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
        }
        parent.addView(e, full().apply { topMargin = dp(4); bottomMargin = dp(8) })
        return e
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun alert(title: String, msg: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show()
    }

    private fun confirm(title: String, msg: String, yes: String, action: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg)
            .setPositiveButton(yes) { _, _ -> action() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun bg(work: () -> Unit) = io.execute(work)
    private fun onUi(r: () -> Unit) = ui.post(r)

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    private fun clock(ms: Long): String = SimpleDateFormat("hh:mm a", Locale.US).format(Date(ms))
    private fun stampTime(): String = SimpleDateFormat("dd-MM-yyyy hh:mm:ss a", Locale.US).format(Date())

    private fun odooMillis(s: String): Long = try {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(s)!!.time
    } catch (e: Exception) { 0L }

    private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 4..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        else -> "Good evening"
    }

    private fun hm(ms: Long): String {
        val m = (ms / 60_000).coerceAtLeast(0)
        return String.format(Locale.US, "%d:%02d", m / 60, m % 60)
    }

    // ------------------------------------------------------------------ login
    private fun showLogin(message: String = "") {
        screen = Screen.LOGIN
        page("BA Buddy", "Brand Ambassador app", null)
        val top = row(body)
        top.setPadding(0, dp(4), 0, dp(12))
        icon(top, R.drawable.ic_user, navy, 52, solid = true)
        val tc = column(top)
        text("Log in", 22f, ink, true, tc)
        text("Use the username and PIN your manager gave you.", 14f, grey, parent = tc)
        if (message.isNotEmpty()) {
            val w = card(accentColor = red)
            val r = row(w)
            icon(r, R.drawable.ic_warning, red, 32)
            text(message, 14f, red, parent = column(r))
        }
        val c = card()
        text("Server address", 13f, grey, parent = c)
        val server = input("e.g. 182.180.81.170:8069", prefs.serverUrl, parent = c)
        text("Database (leave empty if only one)", 13f, grey, parent = c)
        val db = input("e.g. psm", prefs.dbName, parent = c)
        text("Username", 13f, grey, parent = c)
        val user = input("Username", prefs.username, parent = c)
        text("PIN", 13f, grey, parent = c)
        val pin = input("PIN", "", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, parent = c)
        val err = text("", 14f, red)
        lateinit var go: Btn
        go = button("Log in", R.drawable.ic_send, navy) {
            val url = Api.normalizeUrl(server.text.toString())
            if (url.isEmpty() || user.text.isBlank() || pin.text.isBlank()) {
                err.text = "Fill in the server, username and PIN."
                return@button
            }
            if (url != prefs.serverUrl || db.text.toString().trim() != prefs.dbName) prefs.sessionCookie = ""
            prefs.serverUrl = url
            prefs.dbName = db.text.toString()
            prefs.username = user.text.toString().trim()
            go.busy("Logging in…")
            val req = JSONObject().put("login", prefs.username).put("pin", pin.text.toString())
                .put("device", Build.MANUFACTURER + " " + Build.MODEL)
            bg {
                try {
                    val res = Api.post(prefs, Api.LOGIN, req)
                    prefs.token = res.getString("token")
                    saveProfile(res)
                    onUi { showHome(); ensureTracking() }
                } catch (e: ApiException) {
                    onUi { err.text = e.message; go.ready("Log in") }
                } catch (e: IOException) {
                    onUi { err.text = "Could not reach the server. Check the address and your internet."; go.ready("Log in") }
                }
            }
        }
    }

    /** Saves the profile; sales already in Odoo fill the phone's carts once (e.g. after logging in again). */
    private fun saveProfile(res: JSONObject) {
        res.remove("ok")
        res.remove("token")
        prefs.profileJson = res.toString()
        val names = products().associate { it.optInt("id") to it.optString("name") }
        val done = prefs.restoredCarts.split(",").filter { it.isNotEmpty() }.toMutableSet()
        for (s in stores()) {
            val uid = s.optString("visit_uid")
            val lines = s.optJSONArray("lines") ?: continue
            if (uid.isEmpty() || uid in done) continue
            done.add(uid)
            if (prefs.cart(uid).length() > 0 || lines.length() == 0) continue
            val out = JSONArray()
            for (i in 0 until lines.length()) {
                val l = lines.getJSONObject(i)
                out.put(JSONObject().put("product_id", l.optInt("product_id"))
                    .put("name", names[l.optInt("product_id")] ?: "").put("qty", l.optDouble("qty")))
            }
            prefs.saveCart(uid, out)
        }
        prefs.restoredCarts = done.joinToString(",")
    }

    private fun loggedOut(msg: String) {
        prefs.logout()
        TrackingService.stop(this)
        PointQueue.get(this).clear()
        showLogin(msg)
    }

    // ------------------------------------------------------------------ state helpers
    private fun dayStarted(): Boolean =
        prefs.localDayStart > 0 || prefs.profile().optJSONObject("day")?.optBoolean("started") == true

    private fun dayEnded(): Boolean =
        prefs.localDayEnd > 0 || prefs.profile().optJSONObject("day")?.optBoolean("ended") == true

    private fun dayRunning() = dayStarted() && !dayEnded()

    private fun startMillis(): Long = if (prefs.localDayStart > 0) prefs.localDayStart
        else odooMillis(prefs.profile().optJSONObject("day")?.optString("start_time") ?: "")

    private fun endMillis(): Long = if (prefs.localDayEnd > 0) prefs.localDayEnd
        else odooMillis(prefs.profile().optJSONObject("day")?.optString("end_time") ?: "")

    private fun stores(): List<JSONObject> {
        val arr = prefs.profile().optJSONArray("stores") ?: JSONArray()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun store(id: Int): JSONObject? = stores().firstOrNull { it.optInt("id") == id }

    /** (status, visit uid): what this phone did today wins over the last Odoo profile. */
    private fun visitState(s: JSONObject): Pair<String, String> {
        val local = prefs.visits().optJSONObject(s.optInt("id").toString())
        return if (local != null) local.optString("status") to local.optString("uid")
        else s.optString("status", "pending") to s.optString("visit_uid")
    }

    private fun visitedStores(): List<JSONObject> = stores().filter {
        val (st, uid) = visitState(it)
        uid.isNotEmpty() && (st == "in_store" || st == "done")
    }

    private fun products(): List<JSONObject> {
        val arr = prefs.profile().optJSONArray("products") ?: JSONArray()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun cartQty(uid: String): Double {
        val cart = prefs.cart(uid)
        var t = 0.0
        for (i in 0 until cart.length()) t += cart.getJSONObject(i).optDouble("qty")
        return t
    }

    private fun todayPieces(): Double = visitedStores().sumOf { cartQty(visitState(it).second) }

    private fun todayPhotos(): Int = maxOf(prefs.photosToday, prefs.profile().optJSONObject("day")?.optInt("photos") ?: 0)

    // ------------------------------------------------------------------ live location
    /** Live location runs from Day start to Day end, also after the app was closed and opened again. */
    private fun ensureTracking() {
        if (prefs.token.isNotEmpty() && dayRunning()) {
            prefs.liveTracking = true
            if (!TrackingService.running && hasLocation()) TrackingService.start(this)
        } else if (prefs.liveTracking || TrackingService.running) {
            prefs.liveTracking = false
            TrackingService.stop(this)
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
        }
    }

    private fun liveBadge() {
        val on = TrackingService.running
        val color = if (on) teal else amber
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = round(soft(color), 12, color)
        }
        val dot = View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) } }
        b.addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(10) })
        val c = column(b)
        text(if (on) "Live location active" else "Live location is off", 14f, color, true, c)
        val last = prefs.lastLiveFix
        text(if (on) (if (last > 0 && last > startMillis()) "Shared with the office · last update ${clock(last)}"
                      else "Shared with the office until Day end")
             else "Tap to turn it on. It is needed during your working day.", 12f, grey, parent = c)
        if (!on) b.setOnClickListener { askLocationPermission { askNotificationPermission(); ensureTracking(); ui.postDelayed({ if (screen == Screen.HOME) showHome() }, 1500) } }
        body.addView(b, full().apply { bottomMargin = dp(12) })
    }

    // ------------------------------------------------------------------ home
    private fun showHome() {
        screen = Screen.HOME
        prefs.rollDay(today())
        val p = prefs.profile()
        val emp = p.optJSONObject("employee") ?: JSONObject()
        val first = emp.optString("name").split(" ").firstOrNull { it.isNotBlank() } ?: ""
        page(p.optJSONObject("company")?.optString("name")?.ifEmpty { null } ?: "BA Buddy",
            "${greeting()}${if (first.isNotEmpty()) ", $first" else ""}", null)

        // Who and when
        val head = card()
        val hr = row(head)
        icon(hr, R.drawable.ic_user, navy, 46, solid = true)
        val hc = column(hr)
        text(emp.optString("name"), 18f, ink, true, hc)
        text(listOf(emp.optString("job"), SimpleDateFormat("EEE dd MMM yyyy", Locale.US).format(Date()))
            .filter { it.isNotBlank() }.joinToString(" · "), 13f, grey, parent = hc)

        if (dayRunning()) liveBadge()

        // Today
        val day = card()
        when {
            dayEnded() -> {
                val r = row(day)
                icon(r, R.drawable.ic_moon, indigo, 40, solid = true)
                val c = column(r)
                text("Day ended ${clock(endMillis())}", 17f, indigo, true, c)
                text("Started ${clock(startMillis())}. Well done today!", 13f, grey, parent = c)
                summaryTiles(day, endMillis() - startMillis())
            }
            dayStarted() -> {
                val r = row(day)
                icon(r, R.drawable.ic_sun, amber, 40, solid = true)
                val c = column(r)
                text("Day started ${clock(startMillis())}", 17f, ink, true, c)
                text("Working for ${hm(System.currentTimeMillis() - startMillis())} hours", 13f, grey, parent = c)
                bigAction("Enter sales", "Add or change today's sales until Day end", R.drawable.ic_cart, blue, day) { showSales() }
                button("Day end", R.drawable.ic_moon, indigo, filled = false, parent = day) { dayEnd() }
            }
            else -> {
                text("Your day has not started", 15f, grey, parent = day)
                bigAction("Day start", "Selfie and location to mark attendance", R.drawable.ic_sun, amber, day) { dayStart() }
            }
        }

        // My month: attendance and targets vs achievement (month to date, from Odoo)
        p.optJSONObject("dashboard")?.let { d -> monthDashboard(d) }

        // Stores
        val list = stores()
        val done = list.count { visitState(it).first == "done" }
        section("My stores today", R.drawable.ic_store, teal, "$done / ${list.size} done")
        if (list.isEmpty()) text("No store is assigned to you today.", 14f, grey)
        for (s in list) storeCard(s)

        // Sync
        val waiting = prefs.queue().length()
        val sc = card()
        val sr = row(sc)
        icon(sr, if (waiting == 0) R.drawable.ic_check else R.drawable.ic_sync, if (waiting == 0) green else slate, 36)
        val scc = column(sr)
        text(if (waiting == 0) "Everything is sent to Odoo" else "$waiting item(s) waiting to be sent",
            14f, if (waiting == 0) green else ink, true, scc)
        if (prefs.lastSyncError.isNotEmpty()) text("Last problem: " + prefs.lastSyncError, 12f, red, parent = scc)
        button("Sync now", R.drawable.ic_sync, slate, filled = false, parent = sc) { syncNow(refresh = true, toastResult = true) }

        button("Log out", R.drawable.ic_logout, slate, filled = false) {
            if (prefs.queue().length() > 0) {
                alert("Not sent yet", "Some items are still waiting to be sent. Connect to the internet and tap Sync now first.")
            } else confirm("Log out", "Log out of BA Buddy?" + if (dayRunning()) " Live location will stop." else "", "Log out") {
                bg {
                    TrackingService.upload(this)
                    try { Api.post(prefs, Api.LOGOUT, JSONObject()) } catch (e: Exception) { }
                    onUi { loggedOut("") }
                }
            }
        }
        askLocationPermission(null)
    }

    private fun storeCard(s: JSONObject) {
        val (status, uid) = visitState(s)
        val color = when (status) { "done" -> green; "in_store" -> teal; else -> slate }
        val c = card()
        val r = row(c)
        icon(r, if (status == "done") R.drawable.ic_check else R.drawable.ic_store, color, 40, solid = status != "pending")
        val names = column(r)
        text(s.optString("name"), 16f, ink, true, names)
        val q = if (uid.isNotEmpty()) cartQty(uid) else 0.0
        text(when (status) {
            "done" -> if (q > 0) "Visit done · ${fmtQty(q)} pcs sold" else "Visit done · no sales entered"
            "in_store" -> if (q > 0) "Checked in · ${fmtQty(q)} pcs so far" else "Checked in"
            else -> "Tap to check in"
        }, 13f, grey, parent = names)
        chip(when (status) { "done" -> "Done"; "in_store" -> "In store"; else -> "Pending" }, color, r)
        c.setOnClickListener { showStore(s.optInt("id")) }
    }

    /** Hours, visits, pieces and photos of today. */
    private fun summaryTiles(parent: LinearLayout, workedMs: Long) {
        val visits = visitedStores().size
        tileRow(parent, R.drawable.ic_calendar, teal, "Hours", hm(workedMs),
            R.drawable.ic_store, teal, "Visits", "$visits / ${stores().size}")
        tileRow(parent, R.drawable.ic_cart, blue, "Pieces sold", fmtQty(todayPieces()),
            R.drawable.ic_camera, purple, "Photos", todayPhotos().toString())
    }

    // ------------------------------------------------------------------ dashboard
    private fun monthDashboard(d: JSONObject) {
        section("My month · " + d.optString("month"), R.drawable.ic_calendar, teal)

        val att = card()
        text("Attendance", 13f, grey, parent = att)
        val h = d.optDouble("hours")
        val hours = String.format(Locale.US, "%d:%02d", h.toInt(), Math.round((h - h.toInt()) * 60).toInt() % 60)
        val pct = d.optInt("attendance_pct")
        tileRow(att, R.drawable.ic_calendar, teal, "Present", "${d.optInt("present_days")} / ${d.optInt("planned_days")} days",
            R.drawable.ic_check, if (pct >= 90) green else if (pct >= 70) amber else red, "Attendance", "$pct%")
        tileRow(att, R.drawable.ic_sun, amber, "Hours", hours,
            R.drawable.ic_store, teal, "Visits", "${d.optInt("done_visits")} / ${d.optInt("planned_visits")}")

        val tg = card()
        val tr = row(tg)
        icon(tr, R.drawable.ic_target, red, 30)
        text("Targets vs achievement", 14f, ink, true, tr)
        var any = false
        if (d.optDouble("target_qty") > 0) {
            progress(tg, "My sales (pcs)", d.optDouble("sale_qty"), d.optDouble("target_qty"), money = false); any = true
        }
        if (d.optDouble("target_amount") > 0) {
            progress(tg, "My sales value", d.optDouble("sale_amount"), d.optDouble("target_amount"), money = true); any = true
        }
        if (d.has("dist_target") && d.optDouble("dist_target") > 0) {
            progress(tg, "Store sales (distribution)", d.optDouble("dist_amount"), d.optDouble("dist_target"), money = true); any = true
        }
        if (!any) text("No target is set for you this month yet. Sold so far: ${fmtQty(d.optDouble("sale_qty"))} pcs.", 14f, parent = tg)
        text("Month to date. Updates when your work reaches Odoo.", 12f, grey, parent = tg).setPadding(0, dp(8), 0, 0)
    }

    private fun tileRow(parent: LinearLayout, i1: Int, c1: Int, l1: String, v1: String,
                        i2: Int, c2: Int, l2: String, v2: String) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        parent.addView(r, full().apply { topMargin = dp(8) })
        for ((i, t) in listOf(listOf(i1, c1, l1, v1), listOf(i2, c2, l2, v2)).withIndex()) {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(8), dp(8))
                background = round(Color.parseColor("#F5F7FB"), 12)
            }
            icon(tile, t[0] as Int, t[1] as Int, 30).apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(8) }
            val c = column(tile)
            text(t[2] as String, 12f, grey, parent = c)
            text(t[3] as String, 16f, ink, true, c)
            r.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                if (i == 0) rightMargin = dp(8)
            })
        }
    }

    private fun short(v: Double): String = when {
        v >= 1_000_000 -> String.format(Locale.US, "%.1fM", v / 1_000_000)
        v >= 1_000 -> String.format(Locale.US, "%.0fK", v / 1_000)
        else -> String.format(Locale.US, "%.0f", v)
    }

    private fun progress(parent: LinearLayout, label: String, done: Double, target: Double, money: Boolean) {
        val pct = if (target > 0) (100 * done / target).toInt() else 0
        val color = if (pct >= 100) green else if (pct >= 60) blue else red
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, dp(4)) }
        val l = TextView(this).apply { text = label; textSize = 14f; setTextColor(ink) }
        r.addView(l, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = TextView(this).apply {
            text = (if (money) short(done) + " / " + short(target) else fmtQty(done) + " / " + fmtQty(target)) + "  ·  $pct%"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color)
        }
        r.addView(v)
        parent.addView(r)
        val bar = LinearLayout(this).apply { background = round(line, 5) }
        val fill = pct.coerceIn(0, 100)
        bar.addView(View(this).apply { background = round(color, 5) },
            LinearLayout.LayoutParams(0, dp(10), fill.coerceAtLeast(1).toFloat()))
        bar.addView(View(this), LinearLayout.LayoutParams(0, dp(10), (100 - fill).coerceAtLeast(0).toFloat() + 0.001f))
        parent.addView(bar, full(dp(10)))
    }

    // ------------------------------------------------------------------ attendance
    private fun dayStart() {
        withLocation("Day start") { loc ->
            val emp = prefs.profile().optJSONObject("employee")?.optString("name") ?: ""
            takePhoto(front = true, stamp = listOf("Day start · $emp", stampTime(), coords(loc))) { file ->
                if (file == null) return@takePhoto
                val ts = System.currentTimeMillis()
                prefs.enqueue(action(Api.DAY_START, "Day start", JSONObject().put("ts", ts)
                    .put("lat", loc.latitude).put("lng", loc.longitude).put("acc", loc.accuracy.toDouble()), file, "photo"))
                prefs.localDayStart = ts
                prefs.photosToday = 0
                askNotificationPermission()
                ensureTracking()
                toast("Day started. Live location is on.")
                showHome()
                syncNow(refresh = true)
            }
        }
    }

    private fun dayEnd() {
        val visited = visitedStores()
        val open = stores().filter { visitState(it).first == "in_store" }.map { it.optString("name") }
        val noSales = visited.filter { cartQty(visitState(it).second) <= 0 }.map { it.optString("name") }
        val msg = StringBuilder()
        msg.append("Today's summary\n\n")
        msg.append("Hours worked:  ${hm(System.currentTimeMillis() - startMillis())}\n")
        msg.append("Stores visited:  ${visited.size} of ${stores().size}\n")
        msg.append("Pieces sold:  ${fmtQty(todayPieces())}\n")
        msg.append("Photos shared:  ${todayPhotos()}\n")
        if (noSales.isNotEmpty()) msg.append("\nNo sales entered for: ${noSales.joinToString()}. After Day end sales cannot be changed.\n")
        if (open.isNotEmpty()) msg.append("\nStill checked in at: ${open.joinToString()}.\n")
        msg.append("\nEnd your working day now? Live location will stop.")
        AlertDialog.Builder(this).setTitle("Day end").setMessage(msg.toString())
            .setPositiveButton("Day end") { _, _ ->
                withLocation("Day end") { loc ->
                    val ts = System.currentTimeMillis()
                    prefs.enqueue(action(Api.DAY_END, "Day end", JSONObject().put("ts", ts)
                        .put("lat", loc.latitude).put("lng", loc.longitude).put("acc", loc.accuracy.toDouble())))
                    prefs.localDayEnd = ts
                    ensureTracking()
                    toast("Day ended")
                    showHome()
                    syncNow(refresh = true)
                }
            }
            .setNeutralButton(if (noSales.isNotEmpty()) "Enter sales" else "Cancel") { _, _ -> if (noSales.isNotEmpty()) showSales() }
            .apply { if (noSales.isNotEmpty()) setNegativeButton("Cancel", null) }
            .show()
    }

    private fun action(path: String, label: String, body: JSONObject, file: File? = null, field: String = ""): JSONObject {
        val a = JSONObject().put("uid", UUID.randomUUID().toString()).put("path", path).put("label", label).put("body", body)
        if (file != null) a.put("file", file.absolutePath).put("file_field", field)
        return a
    }

    private fun coords(loc: Location?): String =
        if (loc == null) "Location not available"
        else String.format(Locale.US, "%.6f, %.6f  ±%d m", loc.latitude, loc.longitude, loc.accuracy.toInt())

    // ------------------------------------------------------------------ store
    private fun showStore(storeId: Int) {
        val s = store(storeId) ?: return showHome()
        screen = Screen.STORE
        currentStoreId = storeId
        val (status, visitUid) = visitState(s)
        page(s.optString("name"), when (status) { "done" -> "Visit done"; "in_store" -> "Checked in"; else -> "Not visited yet" }) { showHome() }
        val radius = s.optInt("radius", 150)
        val hasLoc = s.optDouble("lat", 0.0) != 0.0 || s.optDouble("lng", 0.0) != 0.0

        val head = card()
        val hr = row(head)
        icon(hr, R.drawable.ic_store, teal, 44, solid = true)
        val hc = column(hr)
        text(s.optString("name"), 18f, ink, true, hc)
        text(if (hasLoc) "Check in is allowed within $radius m of the store."
             else "Store location is not set yet: your first check-in sets it.", 13f, grey, parent = hc)

        when (status) {
            "in_store" -> {
                salesEditor(s, visitUid, body)
                button("Share a photo", R.drawable.ic_camera, purple, filled = false) { sharePhoto(s, visitUid) }
                button("Check out", R.drawable.ic_check, green) { checkOut(s, visitUid) }
            }
            "done" -> {
                val c = card(accentColor = green)
                val r = row(c)
                icon(r, R.drawable.ic_check, green, 40, solid = true)
                val cc = column(r)
                text("Visit done", 17f, green, true, cc)
                val q = cartQty(visitUid)
                text(if (q > 0) "${fmtQty(q)} pcs sold here today" else "No sales entered yet", 13f, grey, parent = cc)
                if (!dayEnded()) button("Enter or change sales", R.drawable.ic_cart, blue, parent = c) {
                    showSalesFor(s.optInt("id")) { showStore(storeId) }
                }
                button("Share a photo", R.drawable.ic_camera, purple, filled = false, parent = c) { sharePhoto(s, visitUid) }
                if (!dayEnded()) button("Visit again (new check-in)", R.drawable.ic_pin, teal, filled = false, parent = c) { checkIn(s) }
            }
            else -> {
                if (!dayStarted()) {
                    val w = card(accentColor = amber)
                    val r = row(w)
                    icon(r, R.drawable.ic_sun, amber, 32)
                    text("Start your day on the home screen before checking in.", 14f, ink, parent = column(r))
                }
                bigAction("Check in", "Location and selfie at the store", R.drawable.ic_pin, teal) { checkIn(s) }
            }
        }
    }

    private fun checkIn(s: JSONObject) {
        if (!dayStarted()) {
            alert("Day not started", "Start your day first (home screen › Day start).")
            return
        }
        if (dayEnded()) {
            alert("Day ended", "Your day is already ended.")
            return
        }
        withLocation("Check in") { loc ->
            val lat = s.optDouble("lat", 0.0)
            val lng = s.optDouble("lng", 0.0)
            val radius = s.optInt("radius", 150)
            if (lat != 0.0 || lng != 0.0) {
                val d = FloatArray(1)
                Location.distanceBetween(loc.latitude, loc.longitude, lat, lng, d)
                if (d[0] > radius) {
                    alert("Too far from the store", "You are ${d[0].toInt()} m from ${s.optString("name")}. " +
                            "Check in is allowed within $radius m. Go to the store and try again.")
                    return@withLocation
                }
            }
            val needSelfie = prefs.profile().optJSONObject("settings")?.optBoolean("checkin_selfie", true) ?: true
            val go: (File?) -> Unit = { file -> sendCheckIn(s, loc, file) }
            if (needSelfie) {
                takePhoto(front = true, stamp = listOf("Check in · " + s.optString("name"), stampTime(), coords(loc))) { f ->
                    if (f != null) go(f)
                }
            } else go(null)
        }
    }

    private fun sendCheckIn(s: JSONObject, loc: Location, file: File?) {
        val storeId = s.optInt("id")
        val uid = UUID.randomUUID().toString()
        val bodyJson = JSONObject().put("uid", uid).put("store_id", storeId).put("ts", System.currentTimeMillis())
            .put("lat", loc.latitude).put("lng", loc.longitude).put("acc", loc.accuracy.toDouble())
        toast("Checking in…")
        bg {
            val live = JSONObject(bodyJson.toString()).put("live", true)
            if (file != null) live.put("photo", android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP))
            try {
                Api.post(prefs, Api.CHECKIN, live)
                file?.delete()
                prefs.setVisit(storeId, uid, "in_store")
                onUi { toast("Checked in"); showStore(storeId) }
            } catch (e: IOException) {
                // No signal: keep it and send later (Odoo marks it as sent offline).
                prefs.enqueue(action(Api.CHECKIN, "Check in " + s.optString("name"), bodyJson.put("live", false), file, "photo"))
                prefs.setVisit(storeId, uid, "in_store")
                onUi { toast("No signal: check-in saved, it will be sent later."); showStore(storeId) }
            } catch (e: ApiException) {
                file?.delete()
                onUi {
                    if (e.httpCode == 401) loggedOut("Please log in again.")
                    else alert("Check in not accepted", e.message ?: "")
                }
            }
        }
    }

    private fun cartLines(visitUid: String): JSONArray {
        val cart = prefs.cart(visitUid)
        val out = JSONArray()
        for (i in 0 until cart.length()) {
            val l = cart.getJSONObject(i)
            out.put(JSONObject().put("product_id", l.optInt("product_id")).put("qty", l.optDouble("qty")))
        }
        return out
    }

    private fun checkOut(s: JSONObject, visitUid: String) {
        val cart = prefs.cart(visitUid)
        val send = {
            prefs.enqueue(action(Api.CHECKOUT, "Check out " + s.optString("name"), JSONObject()
                .put("visit_uid", visitUid).put("ts", System.currentTimeMillis())
                .put("lines", cartLines(visitUid)).put("note", pendingNote)))
            pendingNote = ""
            prefs.setVisit(s.optInt("id"), visitUid, "done")
            toast("Checked out. You can still change the sales until Day end.")
            syncNow(refresh = true)
            showHome()
        }
        if (cart.length() == 0) confirm("No sales yet", "No sales are entered. Check out anyway? You can enter them later with the Enter sales button until Day end.", "Check out") { send() }
        else confirm("Check out", "${fmtQty(cartQty(visitUid))} pcs in ${cart.length()} product(s). Check out now?", "Check out") { send() }
    }

    // ------------------------------------------------------------------ sales (any time before Day end)
    private var pendingNote = ""

    private fun showSales() {
        screen = Screen.SALES
        page("Enter sales", "Today's visited stores", { showHome() })
        if (dayEnded()) {
            infoCard(R.drawable.ic_moon, indigo, "Your day has ended", "Sales can only be entered or changed before Day end.")
            return
        }
        val visited = visitedStores()
        if (visited.isEmpty()) {
            infoCard(R.drawable.ic_pin, teal, "No store visited yet", "Check in at a store first. Then you can enter its sales here at any time until Day end.")
            button("Go to my stores", R.drawable.ic_store, teal, filled = false) { showHome() }
            return
        }
        if (visited.size == 1) {
            showSalesFor(visited[0].optInt("id")) { showHome() }
            return
        }
        text("Choose the store to enter or change its sales.", 14f, grey).setPadding(0, 0, 0, dp(8))
        for (s in visited) {
            val (status, uid) = visitState(s)
            val q = cartQty(uid)
            val c = card()
            val r = row(c)
            icon(r, R.drawable.ic_cart, blue, 40, solid = q > 0)
            val cc = column(r)
            text(s.optString("name"), 16f, ink, true, cc)
            text((if (status == "done") "Visit done" else "In store") + " · " +
                    (if (q > 0) "${fmtQty(q)} pcs entered" else "no sales entered"), 13f, grey, parent = cc)
            text("›", 26f, blue, parent = r)
            c.setOnClickListener { showSalesFor(s.optInt("id")) { showSales() } }
        }
        val total = todayPieces()
        val t = card(accentColor = blue)
        val tr = row(t)
        icon(tr, R.drawable.ic_cart, blue, 32)
        text("Today's total: ${fmtQty(total)} pcs", 15f, blue, true, tr)
    }

    private fun showSalesFor(storeId: Int, back: () -> Unit) {
        val s = store(storeId) ?: return showHome()
        val (_, visitUid) = visitState(s)
        if (visitUid.isEmpty()) return showStore(storeId)
        screen = Screen.SALES_EDIT
        currentStoreId = storeId
        page(s.optString("name"), "Enter sales · until Day end", back)
        salesEditor(s, visitUid, body)
        button("Save sales", R.drawable.ic_send, blue) {
            if (dayEnded()) { alert("Day ended", "Sales can only be changed before Day end."); return@button }
            val b = JSONObject().put("visit_uid", visitUid).put("lines", cartLines(visitUid)).put("ts", System.currentTimeMillis())
            if (pendingNote.isNotBlank()) b.put("note", pendingNote)
            prefs.enqueue(action(Api.SALES, "Sales " + s.optString("name"), b))
            pendingNote = ""
            toast("Sales saved (${fmtQty(cartQty(visitUid))} pcs). Sending…")
            syncNow(refresh = true)
            back()
        }
    }

    private fun infoCard(iconRes: Int, color: Int, title: String, msg: String) {
        val c = card(accentColor = color)
        val r = row(c)
        icon(r, iconRes, color, 40)
        val cc = column(r)
        text(title, 16f, color, true, cc)
        text(msg, 14f, grey, parent = cc)
    }

    /** Product list with pieces per product (kept on the phone until Day end). */
    private fun salesEditor(s: JSONObject, visitUid: String, parent: LinearLayout) {
        val c = card(parent)
        val hr = row(c)
        icon(hr, R.drawable.ic_cart, blue, 36, solid = true)
        val hc = column(hr)
        text("Today's sales", 17f, ink, true, hc)
        text("Tap a product to enter the pieces sold.", 13f, grey, parent = hc)
        val all = products()
        if (all.isEmpty()) text("No products are set for BA sales in Odoo yet. Ask your manager.", 14f, red, parent = c)
        val search = EditText(this).apply {
            hint = "Search product, code or barcode"
            setSingleLine(true)
            textSize = 15f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = round(Color.parseColor("#F5F7FB"), 10, line)
        }
        if (all.size > 6) c.addView(search, full().apply { topMargin = dp(10) })
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(listBox)
        val totalBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = round(soft(blue), 12)
        }
        val totalView = TextView(this).apply { textSize = 15f; setTextColor(blue); setTypeface(typeface, Typeface.BOLD) }
        totalBox.addView(totalView)
        c.addView(totalBox, full().apply { topMargin = dp(10) })

        fun qtyOf(pid: Int): Double {
            val cart = prefs.cart(visitUid)
            for (i in 0 until cart.length()) if (cart.getJSONObject(i).optInt("product_id") == pid) return cart.getJSONObject(i).optDouble("qty")
            return 0.0
        }
        fun refreshTotal() {
            val n = prefs.cart(visitUid).length()
            totalView.text = if (n == 0) "No sales entered yet" else "Total: ${fmtQty(cartQty(visitUid))} pcs · $n product(s)"
        }
        lateinit var render: (String) -> Unit
        render = { q ->
            listBox.removeAllViews()
            val query = q.trim().lowercase(Locale.ROOT)
            val shown = if (query.isEmpty()) all else all.filter {
                it.optString("name").lowercase(Locale.ROOT).contains(query) ||
                        it.optString("code").lowercase(Locale.ROOT).contains(query) || it.optString("barcode") == query
            }
            var lastCateg = "\u0000"
            for (pr in shown) {
                val categ = pr.optString("categ")
                if (categ != lastCateg && categ.isNotEmpty()) {
                    text(categ.uppercase(Locale.ROOT), 12f, blue, true, listBox).setPadding(0, dp(12), 0, dp(2))
                }
                lastCateg = categ
                val pid = pr.optInt("id")
                val q2 = qtyOf(pid)
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(9), 0, dp(9))
                }
                val names = column(r)
                text(pr.optString("name"), 15f, ink, q2 > 0, names)
                text("Rs. " + String.format(Locale.US, "%,.0f", pr.optDouble("price")), 12f, grey, parent = names)
                val badge = TextView(this).apply {
                    text = if (q2 > 0) fmtQty(q2) else "+"
                    textSize = 15f
                    gravity = Gravity.CENTER
                    minWidth = dp(46)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (q2 > 0) Color.WHITE else blue)
                    background = if (q2 > 0) round(blue, 14) else round(Color.WHITE, 14, blue)
                }
                r.addView(badge, wrap())
                r.setOnClickListener {
                    askQty(visitUid, pid, pr.optString("name"), q2) { render(search.text.toString()); refreshTotal() }
                }
                listBox.addView(r)
                listBox.addView(View(this).apply { setBackgroundColor(line) }, full(dp(1)))
            }
            if (shown.isEmpty() && all.isNotEmpty()) text("No product matches \"$q\".", 14f, grey, parent = listBox)
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c2: Int) {}
            override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c2: Int) {}
            override fun afterTextChanged(e: Editable?) { render(e.toString()) }
        })
        render("")
        refreshTotal()

        val nc = card(parent)
        text("Note (optional)", 13f, grey, parent = nc)
        pendingNote = ""
        val note = input("Anything the office should know", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, nc)
        note.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c2: Int) {}
            override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c2: Int) {}
            override fun afterTextChanged(e: Editable?) { pendingNote = e.toString() }
        })
    }

    private fun fmtQty(q: Double): String = if (q == Math.floor(q)) q.toLong().toString() else q.toString()

    private fun setLine(visitUid: String, productId: Int, name: String, qty: Double) {
        val cart = prefs.cart(visitUid)
        val out = JSONArray()
        var found = false
        for (i in 0 until cart.length()) {
            val l = cart.getJSONObject(i)
            if (l.optInt("product_id") == productId) {
                found = true
                if (qty > 0) out.put(l.put("qty", qty))
            } else out.put(l)
        }
        if (!found && qty > 0) out.put(JSONObject().put("product_id", productId).put("name", name).put("qty", qty))
        prefs.saveCart(visitUid, out)
    }

    private fun askQty(visitUid: String, productId: Int, name: String, current: Double, after: () -> Unit) {
        val e = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "Pieces sold"
            textSize = 20f
            if (current > 0) setText(fmtQty(current))
            setSelectAllOnFocus(true)
        }
        val box = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e, full()) }
        AlertDialog.Builder(this).setTitle(name).setMessage("Pieces sold today (0 removes it)").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val q = e.text.toString().toDoubleOrNull() ?: 0.0
                setLine(visitUid, productId, name, q)
                after()
            }
            .setNegativeButton("Cancel", null).show()
        e.requestFocus()
    }

    // ------------------------------------------------------------------ photos
    private fun sharePhoto(s: JSONObject, visitUid: String) {
        val kinds = arrayOf("Shelf", "Display", "Competitor", "Stock", "Other")
        AlertDialog.Builder(this).setTitle("What is the photo of?").setItems(kinds) { _, which ->
            val kind = kinds[which].lowercase(Locale.ROOT)
            val note = EditText(this).apply { hint = "Note (optional)" }
            val box = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(note, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            AlertDialog.Builder(this).setTitle(kinds[which] + " photo").setView(box)
                .setPositiveButton("Open camera") { _, _ ->
                    withLocationOrNull("Photo", false) { loc ->
                        takePhoto(front = false, stamp = listOf(s.optString("name") + " · " + kinds[which], stampTime(), coords(loc))) { f ->
                            if (f == null) return@takePhoto
                            val b = JSONObject().put("uid", UUID.randomUUID().toString()).put("visit_uid", visitUid)
                                .put("store_id", s.optInt("id")).put("ts", System.currentTimeMillis())
                                .put("kind", kind).put("note", note.text.toString())
                                .put("lat", loc?.latitude ?: 0.0).put("lng", loc?.longitude ?: 0.0)
                            val a = action(Api.PHOTO, "Photo " + s.optString("name"), b, f, "image")
                            a.put("uid", b.getString("uid"))
                            prefs.enqueue(a)
                            prefs.photosToday = prefs.photosToday + 1
                            toast("Photo saved. Sending…")
                            syncNow(refresh = false)
                        }
                    }
                }
                .setNegativeButton("Cancel", null).show()
        }.show()
    }

    private fun takePhoto(front: Boolean, stamp: List<String>, done: (File?) -> Unit) {
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "cap_" + System.currentTimeMillis() + ".jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (front) {
                putExtra("android.intent.extras.CAMERA_FACING", 1)
                putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
            }
        }
        cameraFile = f
        cameraStamp = stamp
        cameraDone = done
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_CAMERA)
        } catch (e: Exception) {
            cameraDone = null
            alert("Camera", "The camera could not be opened.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAMERA) return
        val src = cameraFile
        val done = cameraDone ?: return
        cameraDone = null
        if (resultCode != RESULT_OK || src == null || !src.exists() || src.length() == 0L) {
            done(null)
            return
        }
        val dest = File(File(filesDir, "photos"), UUID.randomUUID().toString() + ".jpg")
        val stamp = cameraStamp
        toast("Saving photo…")
        bg {
            val ok = Photos.process(src, dest, stamp)
            onUi {
                if (ok) done(dest) else { alert("Photo", "The photo could not be saved. Try again."); done(null) }
            }
        }
    }

    // ------------------------------------------------------------------ location
    private fun hasLocation() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun askLocationPermission(then: (() -> Unit)?) {
        if (hasLocation()) { then?.invoke(); return }
        afterPermission = then
        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOCATION)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCATION) {
            val next = afterPermission
            afterPermission = null
            if (hasLocation()) { ensureTracking(); next?.invoke() }
            else if (next != null) alert("Location needed", "BA Buddy needs your location for attendance and store check-in. " +
                    "Allow it in Settings › Apps › BA Buddy › Permissions.")
        }
    }

    /** Fresh GPS position (up to 25 seconds). required=false still continues without a fix. */
    private fun withLocation(what: String, required: Boolean = true, then: (Location) -> Unit) {
        withLocationOrNull(what, required) { loc -> if (loc != null) then(loc) }
    }

    private fun withLocationOrNull(what: String, required: Boolean, then: (Location?) -> Unit) {
        askLocationPermission {
            toast("Getting your location…")
            val client = LocationServices.getFusedLocationProviderClient(this)
            val cts = CancellationTokenSource()
            var finished = false
            val finish: (Location?) -> Unit = { loc ->
                if (!finished) {
                    finished = true
                    if (loc == null && required) {
                        alert(what, "Your location could not be found. Turn on GPS (Location) and try again in the open.")
                    } else then(loc)
                }
            }
            ui.postDelayed({ if (!finished) { cts.cancel(); finish(null) } }, 25_000)
            try {
                client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                    .addOnSuccessListener { loc -> finish(loc) }
                    .addOnFailureListener { finish(null) }
            } catch (e: SecurityException) {
                finish(null)
            }
        }
    }

    // ------------------------------------------------------------------ sync
    private fun syncNow(refresh: Boolean, toastResult: Boolean = false) {
        if (prefs.token.isEmpty()) return
        bg {
            val r = Sync.run(this, prefs)
            if (!r.loggedOut && !TrackingService.upload(this)) {
                onUi { loggedOut("Your login has ended. Please log in again.") }
                return@bg
            }
            if (r.loggedOut) {
                onUi { loggedOut("Your login has ended. Please log in again.") }
                return@bg
            }
            var err = ""
            if (refresh) {
                try {
                    saveProfile(Api.post(prefs, Api.PROFILE, JSONObject()))
                } catch (e: ApiException) {
                    if (e.httpCode == 401) { onUi { loggedOut("Please log in again.") }; return@bg }
                    err = e.message ?: ""
                } catch (e: IOException) {
                    err = "No internet connection."
                }
            }
            onUi {
                if (toastResult) toast(if (err.isNotEmpty()) err else if (r.waiting == 0) "Everything is sent" else "${r.waiting} item(s) still waiting")
                ensureTracking()
                if (screen == Screen.HOME) showHome()
            }
        }
    }

    companion object {
        private const val REQ_CAMERA = 41
        private const val REQ_LOCATION = 42
        private const val REQ_NOTIFY = 43
    }
}
