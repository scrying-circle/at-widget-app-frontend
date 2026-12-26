package nz.atboard.core

import java.text.Normalizer

/** What the board says; the renderer decides how much of it fits. */
data class BoardModel(
    val title: String,          // stop name
    val code: String,           // number on the sign
    val rows: List<BoardRow>,
    val maxRows: Int,
    val message: String,        // shown in place of the rows when there are none
    val footers: List<String>,  // same status, longest first; use the first that fits
    val isTemp: Boolean,
)

data class BoardRow(val route: String, val destination: String, val due: String, val kind: Kind) {
    enum class Kind { REALTIME, SCHEDULED, CANCELLED }
}

/** How current the board is, which decides how times are shown. */
sealed interface BoardState {
    /** Not polling: show clock times, since a countdown would go wrong as the board ages. */
    data class AtRest(val fetchedAtSec: Long?) : BoardState
    /** Polling every few seconds: show countdowns. */
    data class Live(val untilSec: Long) : BoardState
}

private val marks = Regex("\\p{Mn}+")

/** For matching names however they are typed: uppercase, no macrons ("otahuhu" finds Ōtāhuhu). */
fun searchText(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").uppercase()

/** AT sends destinations in capitals; the signs show "City Centre". Mixed-case text is left alone. */
fun signCase(s: String): String {
    if (s.any { it.isLowerCase() }) return s
    var start = true
    return buildString {
        for (ch in s) {
            append(if (start) ch else ch.lowercaseChar())
            start = !ch.isLetterOrDigit() && ch != '\'' && ch != '’'
        }
    }
}

/**
 * Why there are no rows. "No departures" is only claimed on data recent enough to trust: with none,
 * or old data whose departures have all gone, we don't know yet. Blank if [status] says what's wrong.
 */
fun emptyMessage(snap: DepartureSnapshot?, nowEpochSec: Long, restSec: Long, status: String): String = when {
    RefreshPolicy.shouldFetchAtRest(nowEpochSec, snap?.fetchedAtSec, restSec, true) -> if (status.isEmpty()) "Loading…" else ""
    upcoming(snap!!.departures, emptySet(), nowEpochSec).isNotEmpty() -> "None of your routes soon"
    else -> "No departures soon"
}

/** [departures] should already be filtered with [upcoming]; [empty] is shown if there are none. */
fun layoutBoard(
    stop: StopConfig?,
    departures: List<Departure>,
    nowEpochSec: Long,
    clock: (Long) -> String,
    maxRows: Int = 4,
    state: BoardState = BoardState.AtRest(nowEpochSec),
    isTemp: Boolean = false,
    status: String = "",
    empty: String = "No departures soon",
): BoardModel {
    val rows = departures.take(maxRows).map { d ->
        val kind = when {
            d.cancelled -> BoardRow.Kind.CANCELLED
            d.isRealtime -> BoardRow.Kind.REALTIME
            else -> BoardRow.Kind.SCHEDULED
        }
        // Timetable-only stays a clock time even when live, like the real signs.
        val due = if (state is BoardState.Live && kind == BoardRow.Kind.REALTIME) formatDue(d.epochSec, nowEpochSec, clock)
        else clock(d.epochSec)
        BoardRow(d.route, signCase(d.destination), due, kind)
    }
    val asOf = (state as? BoardState.AtRest)?.fetchedAtSec?.let(clock)
    val footers = when {
        stop == null -> emptyList()
        status.isNotEmpty() -> listOfNotNull(asOf?.let { "$status · from $it" }, status)
        state is BoardState.Live -> listOf("Live until ${clock(state.untilSec)}", "Live")
        asOf == null -> emptyList()
        else -> listOf("Updated $asOf · tap for live", "Updated $asOf", asOf)
    }
    val message = if (stop == null) "Tap to add a stop" else empty
    return BoardModel(stop?.name ?: "AKL Live Departure Widget", stop?.code ?: "", rows, maxRows, message, footers, isTemp)
}

/** One departure in words, for the notification and screen readers. */
fun describe(d: Departure, nowEpochSec: Long, live: Boolean, clock: (Long) -> String): String {
    val due = when {
        d.cancelled -> "cancelled (${clock(d.epochSec)})"
        live && d.isRealtime -> formatDue(d.epochSec, nowEpochSec, clock).let { if (it.toIntOrNull() != null) "$it min" else it.lowercase() }
        else -> clock(d.epochSec)
    }
    return "${d.route} ${signCase(d.destination)}".trim() + ": " + due
}
