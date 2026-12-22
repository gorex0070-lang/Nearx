package com.example.domain

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin Geohash encoder/decoder + approximate distance calculator.
 * Ensures exact GPS coordinates never leave the device: all coordinates are
 * snapped to the center of their rounded geohash cell before storing or sharing.
 */
object GeoHashUtil {
    private const val BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz"
    private const val EARTH_RADIUS_KM = 6371.0

    // Default fallback zone (San Francisco downtown coarse cell) when location is skipped
    const val DEFAULT_LAT = 37.7749
    const val DEFAULT_LNG = -122.4194
    const val DEFAULT_AREA_LABEL = "Metro Area"

    data class GeoZone(
        val geohash4: String,
        val geohash5: String,
        val geohash6: String,
        val approxLat: Double,
        val approxLng: Double,
        val areaLabel: String
    )

    enum class RadiusBucket(val km: Int, val label: String, val geohashPrecision: Int) {
        ONE_KM(1, "1 km", 6),
        FIVE_KM(5, "5 km", 5),
        TWENTY_FIVE_KM(25, "25 km", 4),
        CITY(50, "City", 4);

        companion object {
            fun fromKm(km: Int): RadiusBucket =
                entries.firstOrNull { it.km == km } ?: FIVE_KM
        }
    }

    fun encode(latitude: Double, longitude: Double, precision: Int = 6): String {
        val lat = latitude.coerceIn(-90.0, 90.0)
        val lng = longitude.coerceIn(-180.0, 180.0)
        var minLat = -90.0
        var maxLat = 90.0
        var minLng = -180.0
        var maxLng = 180.0
        var isEven = true
        var bit = 0
        var ch = 0
        val hash = StringBuilder()

        while (hash.length < precision) {
            if (isEven) {
                val mid = (minLng + maxLng) / 2.0
                if (lng >= mid) {
                    ch = ch or (1 shl (4 - bit))
                    minLng = mid
                } else {
                    maxLng = mid
                }
            } else {
                val mid = (minLat + maxLat) / 2.0
                if (lat >= mid) {
                    ch = ch or (1 shl (4 - bit))
                    minLat = mid
                } else {
                    maxLat = mid
                }
            }
            isEven = !isEven
            if (bit < 4) {
                bit++
            } else {
                hash.append(BASE32[ch])
                bit = 0
                ch = 0
            }
        }
        return hash.toString()
    }

    /** Returns the center latitude/longitude of a geohash bounding box (never exact GPS). */
    fun decodeCenter(geohash: String): Pair<Double, Double> {
        var minLat = -90.0
        var maxLat = 90.0
        var minLng = -180.0
        var maxLng = 180.0
        var isEven = true

        for (c in geohash.lowercase()) {
            val idx = BASE32.indexOf(c)
            if (idx == -1) continue
            for (mask in listOf(16, 8, 4, 2, 1)) {
                if (isEven) {
                    val mid = (minLng + maxLng) / 2.0
                    if ((idx and mask) != 0) minLng = mid else maxLng = mid
                } else {
                    val mid = (minLat + maxLat) / 2.0
                    if ((idx and mask) != 0) minLat = mid else maxLat = mid
                }
                isEven = !isEven
            }
        }
        return Pair((minLat + maxLat) / 2.0, (minLng + maxLng) / 2.0)
    }

    fun toApproximateZone(lat: Double, lng: Double, areaLabel: String = "Nearby Zone"): GeoZone {
        val gh6 = encode(lat, lng, 6)
        val gh5 = gh6.take(5)
        val gh4 = gh6.take(4)
        // Round stored coordinates to the coarse geohash5 center (~4.9km x 4.9km box) for privacy
        val (centerLat, centerLng) = decodeCenter(gh5)
        val safeLabel = areaLabel.ifBlank { "Zone #${gh5.uppercase()}" }
        return GeoZone(
            geohash4 = gh4,
            geohash5 = gh5,
            geohash6 = gh6,
            approxLat = centerLat,
            approxLng = centerLng,
            areaLabel = safeLabel
        )
    }

    fun defaultZone(): GeoZone = toApproximateZone(DEFAULT_LAT, DEFAULT_LNG, DEFAULT_AREA_LABEL)

    fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val a = sin(dLat / 2).pow(2) + cos(rLat1) * cos(rLat2) * sin(dLng / 2).pow(2)
        val c = 2 * asin(sqrt(a.coerceIn(0.0, 1.0)))
        return EARTH_RADIUS_KM * c
    }

    /** Formats a privacy-safe rounded distance label (never sub-500m pinpoint). */
    fun formatApproximateDistance(distanceKm: Double): String {
        return when {
            distanceKm < 1.0 -> "< 1 km"
            distanceKm < 10.0 -> "~${((distanceKm * 2).roundToInt() / 2.0)} km"
            else -> "~${distanceKm.roundToInt()} km"
        }
    }

    /** Deterministic auto-join public room ID for a zone + radius bucket. */
    fun autoRoomId(zone: GeoZone, radius: RadiusBucket): String {
        val hash = when (radius) {
            RadiusBucket.ONE_KM -> zone.geohash6
            RadiusBucket.FIVE_KM -> zone.geohash5
            RadiusBucket.TWENTY_FIVE_KM -> zone.geohash4
            RadiusBucket.CITY -> zone.geohash4
        }
        return "auto_${hash}_${radius.km}km"
    }

    fun autoRoomName(zone: GeoZone, radius: RadiusBucket): String {
        return when (radius) {
            RadiusBucket.ONE_KM -> "${zone.areaLabel} · Block"
            RadiusBucket.FIVE_KM -> "${zone.areaLabel} · Local"
            RadiusBucket.TWENTY_FIVE_KM -> "${zone.areaLabel} · District"
            RadiusBucket.CITY -> "${zone.areaLabel} · City Hub"
        }
    }

    /** Deterministic 1-to-1 private chat ID from sorted participant UIDs. */
    fun privateChatId(uidA: String, uidB: String): String {
        val sorted = listOf(uidA, uidB).sorted()
        return "dm_${sorted[0]}_${sorted[1]}"
    }
}
