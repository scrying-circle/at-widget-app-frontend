package nz.atboard.core

/**
 * The list the widget cycles through: the temporary stop (if any) first,
 * then configured stops. Clearing the temp stop drops it from the cycle.
 */
fun displayStops(configured: List<StopConfig>, temp: StopConfig?): List<StopConfig> =
    if (temp == null) configured else listOf(temp) + configured.filter { it.stopId != temp.stopId }

fun step(index: Int, size: Int, delta: Int): Int =
    if (size <= 0) 0 else ((index + delta) % size + size) % size

/** The list with the item at [index] moved by [delta] places; unchanged if that would leave the list. */
fun <T> moved(list: List<T>, index: Int, delta: Int): List<T> =
    if (index !in list.indices || index + delta !in list.indices) list
    else list.toMutableList().apply { add(index + delta, removeAt(index)) }
