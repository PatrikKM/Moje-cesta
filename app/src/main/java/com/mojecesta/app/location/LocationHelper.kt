package com.mojecesta.app.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

data class UserLocationInfo(
    val latitude: Double,
    val longitude: Double,
    val city: String,
    val streetAddress: String
) {
    val coordinatesString: String
        get() = String.format(Locale.US, "%.6f,%.6f", latitude, longitude)
}

class LocationHelper(private val context: Context) {

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    @SuppressLint("MissingPermission")
    suspend fun getCurrentLocationInfo(): UserLocationInfo? {
        val location = getBestLocation() ?: return null
        val (city, street) = reverseGeocode(location.latitude, location.longitude)
        return UserLocationInfo(
            latitude = location.latitude,
            longitude = location.longitude,
            city = city,
            streetAddress = street
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun getBestLocation(): Location? {
        val providers = locationManager.getProviders(true)
        var bestLastKnown: Location? = null
        for (provider in providers) {
            val loc = locationManager.getLastKnownLocation(provider) ?: continue
            if (bestLastKnown == null || loc.accuracy < bestLastKnown.accuracy) {
                bestLastKnown = loc
            }
        }

        val fresh = withTimeoutOrNull(6000L) {
            suspendCancellableCoroutine<Location?> { cont ->
                val targetProvider = when {
                    locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ->
                        LocationManager.GPS_PROVIDER
                    locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ->
                        LocationManager.NETWORK_PROVIDER
                    else -> null
                }

                if (targetProvider == null) {
                    cont.resume(null)
                    return@suspendCancellableCoroutine
                }

                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        locationManager.removeUpdates(this)
                        if (cont.isActive) cont.resume(location)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }

                locationManager.requestLocationUpdates(
                    targetProvider,
                    0L,
                    0f,
                    listener,
                    Looper.getMainLooper()
                )

                cont.invokeOnCancellation {
                    locationManager.removeUpdates(listener)
                }
            }
        }

        return fresh ?: bestLastKnown
    }

    private suspend fun reverseGeocode(lat: Double, lon: Double): Pair<String, String> =
        withContext(Dispatchers.IO) {
            try {
                val geocoder = Geocoder(context, Locale("cs", "CZ"))
                val addresses: List<Address> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    suspendCancellableCoroutine { cont ->
                        geocoder.getFromLocation(lat, lon, 1) { list ->
                            if (cont.isActive) cont.resume(list)
                        }
                    }
                } else {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(lat, lon, 1) ?: emptyList()
                }

                val addr = addresses.firstOrNull()
                val city = addr?.locality
                    ?: addr?.subAdminArea
                    ?: addr?.adminArea
                    ?: ""
                val street = addr?.getAddressLine(0) ?: city
                Pair(city, street)
            } catch (e: Exception) {
                Pair("", String.format(Locale.US, "%.5f, %.5f", lat, lon))
            }
        }
}
