package com.example.domain

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Fetches device location solely to compute a rounded approximate GeoZone.
 * Exact latitude/longitude values are discarded immediately inside this helper.
 */
object LocationHelper {

    fun hasLocationPermission(context: Context): Boolean {
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    @SuppressLint("MissingPermission")
    suspend fun fetchApproximateZone(context: Context): GeoHashUtil.GeoZone {
        if (!hasLocationPermission(context)) {
            return GeoHashUtil.defaultZone()
        }
        return try {
            val client = LocationServices.getFusedLocationProviderClient(context)
            val cts = CancellationTokenSource()
            val location = client.lastLocation.await()
                ?: client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token).await()
            if (location == null) {
                GeoHashUtil.defaultZone()
            } else {
                val label = resolveAreaLabel(context, location.latitude, location.longitude)
                GeoHashUtil.toApproximateZone(location.latitude, location.longitude, label)
            }
        } catch (_: Exception) {
            GeoHashUtil.defaultZone()
        }
    }

    private suspend fun resolveAreaLabel(context: Context, lat: Double, lng: Double): String =
        withContext(Dispatchers.IO) {
            try {
                if (!Geocoder.isPresent()) return@withContext "Zone #${GeoHashUtil.encode(lat, lng, 5).uppercase()}"
                val geocoder = Geocoder(context, Locale.getDefault())
                val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    suspendCancellableCoroutine { cont ->
                        geocoder.getFromLocation(lat, lng, 1) { addresses ->
                            cont.resume(addresses.firstOrNull())
                        }
                    }
                } else {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(lat, lng, 1)?.firstOrNull()
                }
                val sub = address?.subLocality ?: address?.locality ?: address?.subAdminArea
                sub?.take(40)?.ifBlank { null }
                    ?: "Zone #${GeoHashUtil.encode(lat, lng, 5).uppercase()}"
            } catch (_: Exception) {
                "Zone #${GeoHashUtil.encode(lat, lng, 5).uppercase()}"
            }
        }
}
