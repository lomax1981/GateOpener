package com.example.gateopener

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Geofence
import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Энергоэффективная версия сервиса:
 *  - вместо непрерывного опроса GPS каждые 2-45 с используется Geofencing API:
 *    события приходят только при входе/выходе из зоны, между ними GPS не опрашивается;
 *  - фоновые обновления локации — редкие (BALANCED, раз в минуту, порог 100 м);
 *  - определение "простой": если телефон неподвижен (< 5 м за 3 апдейта) более 15 минут,
 *    опрос полностью останавливается до первого события геозоны;
 *  - уведомления рассылаются только при входе в зону и при звонке (ранее - на каждый апдейт);
 *  - все прежние функции сохранены: автозвонки, радиусы, задержки, антидубль 40 с, выход из зоны.
 */
class LocationService : Service() {

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var geofenceClient: GeofenceClient
    private val handler = Handler(Looper.getMainLooper())
    private val stationaryBuffer = ArrayDeque<Location>()
    private var stationarySince = 0L
    private var lowFreqActive = false

    private val fusedCallback = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            val loc = r.lastLocation ?: return
            ZoneState.lastLocation = loc
            checkStationary(loc)
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        geofenceClient = LocationServices.getGeofenceClient(this)
        ZoneState.handler = handler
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
            .setContentText("Энергосберегающий режим (геозоны)")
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

        registerGeofences()
        ensureLowFrequency()
        return START_STICKY
    }

    override fun onDestroy() {
        fusedClient.removeLocationUpdates(fusedCallback)
        geofenceClient.removeGeofences()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    private fun registerGeofences() {
        val gates = GateStorage.getGates(this).filter { it.autoOpenEnabled }
        if (gates.isEmpty()) {
            geofenceClient.removeGeofences()
            return
        }

        val geofences = gates.map { g ->
            Geofence.Builder()
                .setRequestId(g.id)
                .setCircularRegion(g.lat, g.lon, g.radiusMeters + 50f) // буфер на погрешность GPS
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .build()
        }

        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
            .addGeofences(geofences)
            .build()

        val pendingIntent = PendingIntent.getService(
            this, 0,
            Intent(this, GeofenceTransitionsIntentService::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        @SuppressLint("MissingPermission")
        geofenceClient.addGeofences(request, pendingIntent)
    }

    @SuppressLint("MissingPermission")
    private fun ensureLowFrequency() {
        if (lowFreqActive) return
        lowFreqActive = true
        stationaryBuffer.clear()
        stationarySince = 0L
        val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 60000L)
            .setMinUpdateIntervalMillis(60000L)
            .setMinUpdateDistanceMeters(100f)
            .build()
        fusedClient.requestLocationUpdates(request, fusedCallback, Looper.getMainLooper())
    }

    /** Простой > 15 минут без движения — полный останов опроса локации. */
    private fun checkStationary(loc: Location) {
        stationaryBuffer.addFirst(loc)
        while (stationaryBuffer.size > 3) stationaryBuffer.removeLast()
        if (stationaryBuffer.size < 3) return
        val allClose = stationaryBuffer.all { it.distanceTo(stationaryBuffer.first) < 5f }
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
}

/** Состояние зон и логики звонков (общее для сервиса и сервиса геозон). */
object ZoneState {
    internal lateinit var handler: Handler
    var lastLocation: Location? = null

    private val enteredZoneTime = mutableMapOf<String, Long>()
    private val triggeredInVisit = mutableMapOf<String, Boolean>()
    private val lastCallTime = mutableMapOf<String, Long>()
    private val pendingCalls = mutableMapOf<String, Runnable>()

    fun onZoneEnter(gate: Gate, context: Context) {
        enteredZoneTime[gate.id] = System.currentTimeMillis()
        triggeredInVisit[gate.id] = false
        cancelCall(gate.id)
        val runnable = Runnable { triggerCall(context, gate) }
        pendingCalls[gate.id] = runnable
        handler.postDelayed(runnable, gate.delaySeconds * 1000L)
        notify(context, "${gate.name}: в зоне — звонок через ${gate.delaySeconds} c")
    }

    fun onZoneExit(gate: Gate) {
        enteredZoneTime.remove(gate.id)
        triggeredInVisit.remove(gate.id)
        cancelCall(gate.id)
    }

    private fun cancelCall(id: String) {
        pendingCalls.remove(id)?.let { handler.removeCallbacks(it) }
    }

    private fun triggerCall(context: Context, gate: Gate) {
        val now = System.currentTimeMillis()
        val current = GateStorage.getGates(context).firstOrNull { it.id == gate.id }
        if (current == null || !current.autoOpenEnabled) {
            cancelCall(gate.id)
            return
        }
        val loc = lastLocation
        val dist = loc?.distanceTo(Location("").apply { latitude = current.lat; longitude = current.lon })
        // Звонок только если пользователь все еще в зоне (допуск 30 м на погрешность GPS)
        if (loc == null || dist == null || dist > current.radiusMeters + 30f) {
            triggeredInVisit[gate.id] = false
            return
        }
        // Антидубль звонков: не чаще чем раз в 40 секунд
        if (now - (lastCallTime[gate.id] ?: 0L) > 40000L) {
            lastCallTime[gate.id] = now
            triggeredInVisit[gate.id] = true
            notify(context, "Открываю: ${current.name}")
            CallHelper.makeCall(context, current.phone)
        }
    }

    private fun notify(context: Context, text: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val pi = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        nm.notify(101, NotificationCompat.Builder(context, "gate_ch")
            .setContentTitle("Шлагбаум: автооткрытие")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi)
            .build())
    }
}
