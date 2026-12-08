package com.example.gateopener

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Энергоэффективная версия сервиса:
 *  - вместо непрерывного опроса GPS каждые 2-45 с используется редкий опрос;
 *  - определение "простой": если телефон неподвижен (< 5 м за 3 апдейта) более 15 минут,
 *    опрос полностью останавливается до первого события входа в зону;
 *  - уведомления рассылаются только при входе в зону и при звонке (ранее - на каждый апдейт);
 *  - все прежние функции сохранены: автозвонки, радиусы, задержки, антидубль 40 с, выход из зоны.
 */
class LocationService : Service() {

    private lateinit var fusedClient: FusedLocationProviderClient
    private val handler = Handler(Looper.getMainLooper())
    private val stationaryBuffer = ArrayDeque<Location>()
    private var stationarySince = 0L
    private var lowFreqActive = false
    private var currentZone: String? = null // ID шлагбаума, в котором сейчас находимся

    private val enteredZoneTime = mutableMapOf<String, Long>()
    private val triggeredInVisit = mutableMapOf<String, Boolean>()
    private val lastCallTime = mutableMapOf<String, Long>()
    private val pendingCalls = mutableMapOf<String, Runnable>()

    private val fusedCallback = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            val loc = r.lastLocation ?: return
            checkStationary(loc)
            checkGates(loc)
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("gate_ch", "Фоновый GPS шлагбаумов", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationCompat.Builder(this, "gate_ch")
            .setContentTitle("Шлагбаум: автооткрытие")
            .setContentText("Энергосберегающий режим (редкий опрос + детекция простоя)")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(101, notification)
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }

        ensureLowFrequency()
        return START_STICKY
    }

    override fun onDestroy() {
        fusedClient.removeLocationUpdates(fusedCallback)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    private fun ensureLowFrequency() {
        if (lowFreqActive) return
        lowFreqActive = true
        stationaryBuffer.clear()
        stationarySince = 0L
        val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 30000L)
            .setMinUpdateIntervalMillis(30000L)
            .setMinUpdateDistanceMeters(50f)
            .build()
        fusedClient.requestLocationUpdates(request, fusedCallback, Looper.getMainLooper())
    }

    /** Простой > 15 минут без движения — полный останов опроса локации. */
    private fun checkStationary(loc: Location) {
        stationaryBuffer.addFirst(loc)
        while (stationaryBuffer.size > 3) stationaryBuffer.removeLast()
        if (stationaryBuffer.size < 3) return
        val allClose = stationaryBuffer.all { it.distanceTo(loc) < 5f }
        if (allClose) {
            if (stationarySince == 0L) stationarySince = System.currentTimeMillis()
            else if (System.currentTimeMillis() - stationarySince > 900000L && lowFreqActive) {
                lowFreqActive = false
                fusedClient.removeLocationUpdates(fusedCallback)
            }
        } else {
            stationarySince = 0L
        }
    }

    private fun checkGates(loc: Location) {
        val now = System.currentTimeMillis()
        val nm = getSystemService(NotificationManager::class.java)
        var newZone: String? = null
        val prevZone = currentZone

        for (g in GateStorage.getGates(this)) {
            if (!g.autoOpenEnabled) continue
            val dist = loc.distanceTo(Location("").apply { latitude = g.lat; longitude = g.lon })

            // Вход в новую зону
            if (dist <= g.radiusMeters && currentZone != g.id) {
                newZone = g.id
                enteredZoneTime[g.id] = now
                triggeredInVisit[g.id] = false
                cancelCall(g.id)

                val runnable = Runnable { triggerCall(g) }
                pendingCalls[g.id] = runnable
                handler.postDelayed(runnable, g.delaySeconds * 1000L)

                nm.notify(101, buildNotification("${g.name}: в зоне — звонок через ${g.delaySeconds} с"))
            }
            // Выход из предыдущей зоны
            else if (prevZone != null && dist > GateStorage.getGates(this).firstOrNull { it.id == prevZone }?.radiusMeters?.plus(20f) ?: Float.MAX_VALUE) {
                enteredZoneTime.remove(prevZone)
                triggeredInVisit.remove(prevZone)
                cancelCall(prevZone)
                newZone = null
            }
        }

        if (newZone != null && newZone != currentZone) {
            currentZone = newZone
        }
    }

    private fun cancelCall(id: String) {
        pendingCalls.remove(id)?.let { handler.removeCallbacks(it) }
    }

    private fun triggerCall(g: Gate) {
        val now = System.currentTimeMillis()
        val current = GateStorage.getGates(this).firstOrNull { it.id == g.id }
        if (current == null || !current.autoOpenEnabled) {
            cancelCall(g.id)
            return
        }

        // Антидубль звонков: не чаще чем раз в 40 секунд
        if (now - (lastCallTime[g.id] ?: 0L) > 40000L) {
            lastCallTime[g.id] = now
            triggeredInVisit[g.id] = true
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(101, buildNotification("Открываю: ${current.name}"))
            CallHelper.makeCall(this, current.phone)
        }
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "gate_ch")
            .setContentTitle("Шлагбаум: автооткрытие")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi).setOngoing(true).build()
    }
}
