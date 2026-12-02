package com.example.gateopener

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*

class LocationService : Service() {
    private lateinit var client: FusedLocationProviderClient
    private lateinit var cb: LocationCallback
    private var wakeLock: PowerManager.WakeLock? = null
    private val lastCallTime = mutableMapOf<String, Long>()
    private val isInsideZone = mutableMapOf<String, Boolean>()

    override fun onCreate() {
        super.onCreate()
        client = LocationServices.getFusedLocationProviderClient(this)
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GateOpener::GpsWakeLock").apply { acquire() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("gate_ch", "GPS шлагбаумов", NotificationManager.IMPORTANCE_LOW)
            )
        }
        cb = object : LocationCallback() {
            override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { checkGates(it) } }
        }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "gate_ch")
            .setContentTitle("Автооткрытие шлагбаума активно")
            .setContentText("Отслеживание приближения в фоне...")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi).setOngoing(true).build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(101, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(101, n)
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L)
                .setMinUpdateIntervalMillis(2000L)
                .setWaitForAccurateLocation(false)
                .build()
            client.requestLocationUpdates(req, cb, Looper.getMainLooper())
        } else stopSelf()
        return START_STICKY
    }

    private fun checkGates(loc: Location) {
        val now = System.currentTimeMillis()
        for (g in GateStorage.getGates(this)) {
            if (!g.autoOpenEnabled) continue
            val dist = loc.distanceTo(Location("").apply { latitude = g.lat; longitude = g.lon })
            val wasInside = isInsideZone[g.id] ?: false

            if (dist <= g.radiusMeters) {
                if (!wasInside && now - (lastCallTime[g.id] ?: 0L) > 60000L) {
                    isInsideZone[g.id] = true
                    lastCallTime[g.id] = now
                    CallHelper.makeCall(this, g.phone)
                }
            } else if (dist > g.radiusMeters + 15f) {
                isInsideZone[g.id] = false
            }
        }
    }

    override fun onDestroy() {
        client.removeLocationUpdates(cb)
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    override fun onBind(i: Intent?): IBinder? = null
}
