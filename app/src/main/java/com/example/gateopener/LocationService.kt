package com.example.gateopener

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*

class LocationService : Service() {
    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var fusedCallback: LocationCallback
    private lateinit var locationManager: LocationManager
    private var wakeLock: PowerManager.WakeLock? = null

    private val enteredZoneTime = mutableMapOf<String, Long>()
    private val triggeredInVisit = mutableMapOf<String, Boolean>()
    private val lastCallTime = mutableMapOf<String, Long>()

    private val gpsListener = LocationListener { loc -> checkGates(loc) }

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GateOpener::BgGps").apply { acquire() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("gate_ch", "Фоновый GPS шлагбаумов", NotificationManager.IMPORTANCE_LOW)
            )
        }
        fusedCallback = object : LocationCallback() {
            override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { checkGates(it) } }
        }
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val n = buildNotification("Отслеживание в фоне активно")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(101, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(101, n)
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
                .setMinUpdateIntervalMillis(1000L)
                .setWaitForAccurateLocation(false)
                .build()
            fusedClient.requestLocationUpdates(req, fusedCallback, Looper.getMainLooper())
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 1f, gpsListener, Looper.getMainLooper())
            }
        } else stopSelf()
        return START_STICKY
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "gate_ch")
            .setContentTitle("Шлагбаум: Авто-GPS")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun checkGates(loc: Location) {
        val now = System.currentTimeMillis()
        val nm = getSystemService(NotificationManager::class.java)

        for (g in GateStorage.getGates(this)) {
            if (!g.autoOpenEnabled) continue
            val dist = loc.distanceTo(Location("").apply { latitude = g.lat; longitude = g.lon })

            if (dist <= g.radiusMeters) {
                val enterTime = enteredZoneTime.getOrPut(g.id) { now }
                val alreadyCalled = triggeredInVisit[g.id] ?: false
                val delayMs = g.delaySeconds * 1000L
                val elapsed = now - enterTime

                if (!alreadyCalled) {
                    if (elapsed >= delayMs && (now - (lastCallTime[g.id] ?: 0L) > 40000L)) {
                        triggeredInVisit[g.id] = true
                        lastCallTime[g.id] = now
                        nm.notify(101, buildNotification("Открываю: ${g.name}"))
                        CallHelper.makeCall(this, g.phone)
                    } else if (elapsed < delayMs) {
                        val left = ((delayMs - elapsed) / 1000L) + 1
                        nm.notify(101, buildNotification("${g.name}: звонок через ${left}с..."))
                    }
                }
            } else if (dist > g.radiusMeters + 15f) {
                if (enteredZoneTime.containsKey(g.id)) {
                    enteredZoneTime.remove(g.id)
                    triggeredInVisit[g.id] = false
                    nm.notify(101, buildNotification("Отслеживание в фоне активно"))
                }
            }
        }
    }

    override fun onDestroy() {
        fusedClient.removeLocationUpdates(fusedCallback)
        locationManager.removeUpdates(gpsListener)
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    override fun onBind(i: Intent?): IBinder? = null
}
