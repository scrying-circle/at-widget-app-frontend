package nz.atboard.core

data class Stop(
    val id: String,          // GTFS stop_id (changes when AT republishes the feed)
    val code: String,        // number printed on the sign (stable; may equal id)
    val name: String,
    val lat: Double,
    val lon: Double,
)

/** A stop the user configured. Empty [routes] means show every route. */
data class StopConfig(
    val stopId: String,
    val code: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val routes: Set<String> = emptySet(),
)

data class Departure(
    val tripId: String,
    val route: String,
    val destination: String,
    val epochSec: Long,
    val isRealtime: Boolean,
    val cancelled: Boolean = false,
)

/** What we last heard about a stop, and when. Unfiltered: route filters apply at display time. */
data class DepartureSnapshot(
    val departures: List<Departure>,
    val fetchedAtSec: Long,
)

data class BoardSettings(
    val pollSeconds: Int = 30,     // while live tracking
    val textScale: Float = 1.0f,   // accessibility: 0.75 .. 2.0
    val rows: Int = 4,
    val serverUrl: String = "",    // blank = the build's server; only debug builds may differ
    val restMinutes: Int = 15,     // refresh interval when not tracking
    val trackMinutes: Int = 15,    // length of a live tracking session
) {
    companion object {
        const val MIN_POLL = 15
        const val MAX_POLL = 600
        const val MIN_REST = 10
        const val MAX_REST = 120
        const val MIN_TRACK = 5
        const val MAX_TRACK = 60
        fun clampPoll(v: Int) = v.coerceIn(MIN_POLL, MAX_POLL)
        fun clampScale(v: Float) = v.coerceIn(0.75f, 2.0f)
        fun clampRest(v: Int) = v.coerceIn(MIN_REST, MAX_REST)
        fun clampTrack(v: Int) = v.coerceIn(MIN_TRACK, MAX_TRACK)
    }
}
