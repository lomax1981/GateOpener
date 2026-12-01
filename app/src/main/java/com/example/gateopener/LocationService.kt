package com.example.gateopener

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*

class LocationService : Service() {
    private lateinit var client: FusedLocationProviderClient
    private lateinit var cb: LocationCallback
    private val lastMap = mutableMapOf<String, Long>()

    override fun onCreate() {
        super.onCreate()
        client = LocationServices.getFusedLocationProviderClient(this)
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
            .setContentText("Слежение по GPS...")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi).setOngoing(true).build()
        startForeground(101, n)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            client.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L).setMinUpdateIntervalMillis(2000L).build(), cb, Looper.getMainLooper())
        } else stopSelf()
        return START_STICKY
    }

    private fun checkGates(loc: Location) {
        val now = System.currentTimeMillis()
        for (g in GateStorage.getGates(this)) {
            if (!g.autoOpenEnabled) continue
            val dist = loc.distanceTo(Location("").apply { latitude = g.lat; longitude = g.lon })
            if (dist <= g.radiusMeters && now - (lastMap[g.id] ?: 0L) > 180000L) {
                lastMap[g.id] = now
                CallHelper.makeCall(this, g.phone)
            }
        }
    }

    override fun onDestroy() { client.removeLocationUpdates(cb); super.onDestroy() }
    override fun onBind(i: Intent?): IBinder? = null
}
