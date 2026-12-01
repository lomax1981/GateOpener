package com.example.gateopener

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.UUID

data class Gate(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val phone: String,
    val lat: Double,
    val lon: Double,
    val radiusMeters: Float = 40f,
    val autoOpenEnabled: Boolean = true
)

object GateStorage {
    private const val PREFS_NAME = "gates_prefs"
    private const val KEY_GATES = "gates_list"
    private const val KEY_SERVICE_ACTIVE = "service_active"
    private val gson = Gson()

    fun getGates(context: Context): List<Gate> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY_GATES, null) ?: return emptyList()
        val type = object : TypeToken<List<Gate>>() {}.type
        return gson.fromJson(json, type) ?: emptyList()
    }

    fun saveGates(context: Context, gates: List<Gate>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_GATES, gson.toJson(gates)).apply()
    }

    fun isServiceActive(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SERVICE_ACTIVE, false)
    }

    fun setServiceActive(context: Context, active: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SERVICE_ACTIVE, active).apply()
    }
}

