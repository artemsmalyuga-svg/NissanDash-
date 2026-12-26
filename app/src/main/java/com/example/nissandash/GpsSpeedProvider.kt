package com.example.nissandash

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Скорость из GPS (1 Гц и чаще) для плавного спидометра, пока Consult 1
 * отдаёт кадры с задержкой. При отсутствии свежего фикса используется
 * скорость из ЭБУ.
 */
class GpsSpeedProvider(context: Context) {
    private val appContext = context.applicationContext
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val _speedKmh = MutableStateFlow<Float?>(null)
    val speedKmh: StateFlow<Float?> = _speedKmh

    @Volatile
    private var lastFixMs = 0L
    val isFresh: Boolean
        get() = System.currentTimeMillis() - lastFixMs <= 3000L && _speedKmh.value != null

    private var listening = false
    private var smoothed: Float? = null

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!location.hasSpeed()) return
            val raw = (location.speed * 3.6f).coerceAtLeast(0f)
            // Убираем дребезг на месте и сглаживаем рывки между фиксами.
            val value = if (raw < 1.5f) {
                0f
            } else {
                val prev = smoothed
                if (prev == null) raw else prev + (raw - prev) * 0.35f
            }
            smoothed = value
            lastFixMs = System.currentTimeMillis()
            _speedKmh.value = value
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) {
            smoothed = null
            lastFixMs = 0L
            _speedKmh.value = null
        }
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun start(): Boolean {
        if (listening || !hasPermission()) return listening
        return try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 100L, 0f, listener)
            listening = true
            true
        } catch (_: Exception) {
            false
        }
    }

    fun stop() {
        if (!listening) return
        listening = false
        locationManager.removeUpdates(listener)
        smoothed = null
        lastFixMs = 0L
        _speedKmh.value = null
    }

    /** Возвращает скорость только если фикс не старше 3 секунд. */
    fun freshSpeedKmh(): Float? = if (isFresh) _speedKmh.value else null
}
