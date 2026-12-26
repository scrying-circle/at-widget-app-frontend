package nz.atboard.core

/** A departure stays on the board this long after its time, so "Now" doesn't vanish early. */
const val GRACE_SEC = 30L

/** The departures to display now: route filter applied, departed ones dropped. */
fun upcoming(all: List<Departure>, routes: Set<String>, nowEpochSec: Long): List<Departure> {
    val wanted = routes.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
    return all.filter { it.epochSec >= nowEpochSec - GRACE_SEC && (wanted.isEmpty() || it.route.trim().uppercase() in wanted) }
        .sortedBy { it.epochSec }
}

/** "Now" under 1 min, bare minutes under 60 (like the signs), otherwise HH:MM (24h, local offset applied by caller). */
fun formatDue(epochSec: Long, nowEpochSec: Long, clock: (Long) -> String): String {
    val mins = (epochSec - nowEpochSec) / 60
    return when {
        epochSec - nowEpochSec < 60 -> "Now"
        mins < 60 -> "$mins"
        else -> clock(epochSec)
    }
}
