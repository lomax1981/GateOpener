package com.example.gateopener

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent

/**
 * Получает события геозон (вход/выход из зоны шлагбаума) и будит основной сервис.
 * Не держит GPS: работает только в момент события.
 */
class GeofenceTransitionsIntentService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val event = GeofencingEvent.fromIntent(intent)
        if (event != null && !event.hasError()) {
            for (geofenceTransition in event.geofenceTransitions) {
                val gate = GateStorage.getGates(this).firstOrNull { it.id == geofenceTransition.geofence.requestId }
                if (gate != null) {
                    when (geofenceTransition.geofenceTransition) {
                        Geofence.GEOFENCE_TRANSITION_ENTER -> ZoneState.onZoneEnter(gate, this)
                        Geofence.GEOFENCE_TRANSITION_EXIT -> ZoneState.onZoneExit(gate)
                        else -> {}
                    }
                }
            }
        }
        // Разбудить основной сервис, чтобы возобновить редкие обновления локации
        startForegroundService(Intent(this, LocationService::class.java))
        stopSelf()
        return START_NOT_STICKY
    }
}
