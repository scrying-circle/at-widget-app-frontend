package nz.atboard.core

/**
 * When the widget touches the network and when it only redraws. Kept free of Android so the
 * battery/quota behaviour is unit-testable. All times are epoch seconds.
 */
object RefreshPolicy {
    /** Shared by several widgets, arrow taps, etc: never refetch a stop more often than this. */
    const val MIN_FETCH_GAP = 10L
    /** A stop picked with the arrows gives way to the closest one after this long unused. */
    const val IDLE_SEC = 300L
    private const val SCREEN_OFF_RETRY = 120L
    private const val MIN_TICK = 15L
    private const val MAX_BACKOFF = 300L

    /** At rest: fetch only when someone could be looking and the data has aged out. */
    fun shouldFetchAtRest(now: Long, fetchedAt: Long?, restSec: Long, interactive: Boolean): Boolean =
        interactive && (fetchedAt == null || now - fetchedAt >= restSec || fetchedAt > now + 60)

    /**
     * Next at-rest wake-up: when the top departure leaves (redraw only) or the data ages out,
     * whichever is first. The alarm is non-wakeup, so with the screen off this costs nothing
     * until the phone next wakes. [follow]: several stops, so also look every few minutes whether
     * a picked stop has expired or another one is now closest.
     */
    fun nextTick(now: Long, firstDeparture: Long?, fetchedAt: Long?, restSec: Long, interactive: Boolean, follow: Boolean = false): Long {
        if (!interactive) return now + SCREEN_OFF_RETRY
        // Overdue data here means the fetch just failed: wait a full interval, don't spin.
        val stale = fetchedAt?.plus(restSec)?.takeIf { it > now } ?: (now + restSec)
        val departs = firstDeparture?.plus(GRACE_SEC + 1) ?: Long.MAX_VALUE
        val move = if (follow) now + IDLE_SEC else Long.MAX_VALUE
        return minOf(stale, departs, move).coerceAtLeast(now + MIN_TICK)
    }

    fun stillPicked(now: Long, pickedAt: Long): Boolean = now - pickedAt in 0 until IDLE_SEC

    /** Delay before the next live poll: doubles per consecutive failure, honours Retry-After. */
    fun liveDelay(pollSec: Long, failures: Int, retryAfterSec: Long?): Long {
        val backoff = if (failures <= 0) pollSec
        else (pollSec shl failures.coerceAtMost(5)).coerceAtMost(maxOf(MAX_BACKOFF, pollSec))
        return maxOf(backoff, retryAfterSec ?: 0)
    }
}
