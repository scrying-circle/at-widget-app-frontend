package nz.atboard.core

import kotlin.math.*

fun haversineMetres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
    return 2 * r * asin(sqrt(a))
}

/** Index of the closest stop, or 0 when location is unknown / list empty. */
fun nearestIndex(stops: List<StopConfig>, lat: Double?, lon: Double?): Int {
    if (stops.isEmpty() || lat == null || lon == null) return 0
    return stops.indices.minBy { haversineMetres(lat, lon, stops[it].lat, stops[it].lon) }
}
