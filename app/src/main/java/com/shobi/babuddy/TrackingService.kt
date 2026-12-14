package com.shobi.babuddy

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Live location: runs only while the BA's day is running (Day start to Day end).
 * Keeps recording positions with the screen off and sends them to Odoo in batches.
 */
class TrackingService : Service() {

    companion object {
        private const val CHANNEL_ID = "live_location"
        private const val NOTIFICATION_ID = 2001

        @Volatile
        var running = false
            private set

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, TrackingService::class.java))
            } catch (e: Exception) {
                // Android may refuse to start it from the background; the app retries when opened.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TrackingService::class.java))
        }

        /** Sends waiting positions (blocking: never on the main thread). false = logged out. */
        fun upload(context: Context): Boolean {
            val prefs = Prefs(context)
            if (prefs.token.isEmpty()) return true
            val queue = PointQueue.get(context)
            repeat(20) {
                val items = queue.peek(200)
                if (items.isEmpty()) return true
                val arr = JSONArray()
                for (it in items) {
                    val j = it.json
                    arr.put(JSONObject().put("t", j.optLong("t")).put("lat", j.optDouble("lat"))
                        .put("lng", j.optDouble("lon")).put("acc", j.optDouble("acc"))
                        .put("bat", j.optInt("bat")).put("mock", j.optBoolean("mock")))
                }
                try {
                    Api.post(prefs, Api.POINTS, JSONObject().put("points", arr))
                    queue.delete(items.map { it.id })
                } catch (e: ApiException) {
                    if (e.httpCode == 401) return false
                    queue.delete(items.map { it.id })   // refused by Odoo: do not retry forever
                } catch (e: IOException) {
                    return true                         // no internet: keep them for later
                }
            }
            return true
        }
    }

    private lateinit var prefs: Prefs
    private lateinit var queue: PointQueue
    private lateinit var fused: FusedLocationProviderClient
    private lateinit var executor: ExecutorService
    private var lastFlushAt = 0L
    private var intervalSec = 120

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.locations.forEach { onLocation(it) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        queue = PointQueue.get(this)
        fused = LocationServices.getFusedLocationProviderClient(this)
        executor = Executors.newSingleThreadExecutor()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!prefs.liveTracking || prefs.token.isEmpty() || !hasLocationPermission()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            intervalSec = (prefs.profile().optJSONObject("settings")?.optInt("track_interval", 120) ?: 120).coerceAtLeast(30)
            requestUpdates()
            running = true
        }
        return START_STICKY
    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestUpdates() {
        val ms = intervalSec * 1000L
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, ms)
            .setMinUpdateIntervalMillis(ms / 2)
            .setMaxUpdateDelayMillis(ms * 2)
            .build()
        try {
            fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            stopSelf()
        }
    }

    private fun onLocation(loc: Location) {
        val mock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) loc.isMock
        else @Suppress("DEPRECATION") loc.isFromMockProvider
        queue.add(t = loc.time, lat = loc.latitude, lon = loc.longitude,
            acc = if (loc.hasAccuracy()) loc.accuracy else 0f, spdKmh = if (loc.hasSpeed()) loc.speed * 3.6f else 0f,
            battery = batteryLevel(), mock = mock)
        prefs.lastLiveFix = System.currentTimeMillis()
        val now = System.currentTimeMillis()
        if (now - lastFlushAt >= intervalSec * 1000L - 2000L) {
            lastFlushAt = now
            if (!executor.isShutdown) executor.execute {
                if (!upload(this)) { prefs.liveTracking = false; stopSelf() }
            }
        }
    }

    private fun batteryLevel(): Int {
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL_ID, "Live location", NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pin)
            .setContentTitle("Live location active")
            .setContentText("Your location is shared with the office until Day end.")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        running = false
        fused.removeLocationUpdates(callback)
        executor.execute { upload(this) }
        executor.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
