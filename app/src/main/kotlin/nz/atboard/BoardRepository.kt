package nz.atboard

import android.content.Context
import android.os.SystemClock
import nz.atboard.core.*
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Last known departures per stop (memory + disk) and the stop list. Shared by the widget, the
 * live service and the app, so several widgets on one stop cost one request. Fetches block.
 */
class BoardRepository private constructor(ctx: Context) {
    private val store = SettingsStore(ctx)
    private val dir = File(ctx.cacheDir, "boards").apply { mkdirs() }
    private val stopsFile = File(ctx.cacheDir, "stops_v2.json")
    private val memory = ConcurrentHashMap<String, DepartureSnapshot>()
    private val errors = ConcurrentHashMap<String, ApiException>()
    private class Quiet(val why: ApiException, val untilMs: Long)
    @Volatile private var quiet: Quiet? = null // the server asked us to wait; applies to every stop and every caller
    private val locks = ConcurrentHashMap<String, Any>()

    // ---- Departures --------------------------------------------------------------------

    fun cached(stop: StopConfig): DepartureSnapshot? = memory[stop.code] ?: runCatching {
        val o = JSONObject(fileFor(stop).readText())
        DepartureSnapshot(ServerApi.parseDepartures(o.toString()), o.getLong("fetched_at"))
    }.getOrNull()?.also { memory[stop.code] = it }

    /** Why the last fetch for this stop failed, or null if it worked. */
    fun error(stop: StopConfig): ApiException? = errors[stop.code]

    /**
     * Refetch unless another caller just did. Returns true if the cache is now fresh. One request at a
     * time per stop, but a slow one doesn't hold up other stops.
     */
    fun fetch(stop: StopConfig): Boolean = synchronized(locks.getOrPut(stop.code) { Any() }) { fetchLocked(stop) }

    private fun fetchLocked(stop: StopConfig): Boolean {
        val now = System.currentTimeMillis() / 1000
        cached(stop)?.let { if (now - it.fetchedAtSec in 0 until RefreshPolicy.MIN_FETCH_GAP && errors[stop.code] == null) return true }
        quiet?.let { if (SystemClock.elapsedRealtime() < it.untilMs) { errors[stop.code] = it.why; return false } }
        return try {
            val src = store.settings.source() ?: throw ApiException("No server set")
            val deps = src.departures(stop)
            memory[stop.code] = DepartureSnapshot(deps, now)
            errors.remove(stop.code)
            runCatching { fileFor(stop).writeText(ServerApi.encodeDepartures(deps).put("fetched_at", now).toString()) }
            true
        } catch (e: ApiException) {
            errors[stop.code] = e
            e.retryAfterSec?.let { quiet = Quiet(e, SystemClock.elapsedRealtime() + it * 1000) }
            false
        }
        catch (_: IOException) { errors[stop.code] = ApiException("Offline"); false }
        catch (_: Exception) { errors[stop.code] = ApiException("Bad response"); false }
    }

    private fun fileFor(stop: StopConfig) = File(dir, stop.code.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    /** Call when the source changes: data from the old one shouldn't linger. */
    @Synchronized
    fun clear() {
        memory.clear(); errors.clear(); quiet = null
        dir.listFiles()?.forEach { it.delete() }; stopsFile.delete()
    }

    // ---- Stops -------------------------------------------------------------------------

    /**
     * Checked daily with If-None-Match, so an unchanged list costs an empty 304 rather than a
     * re-download. If the check fails the old list is still good enough to search.
     */
    @Synchronized
    fun allStops(): List<Stop> {
        val old = runCatching { JSONObject(stopsFile.readText()) }.getOrNull()
        fun oldStops() = ServerApi.parseStops(old!!.toString())
        if (old != null && System.currentTimeMillis() - stopsFile.lastModified() in 0 until DAY_MS) return oldStops()
        val src = store.settings.source() ?: throw ApiException("This build has no server (see README)")
        val new = try { src.stops(old?.optString("etag")?.ifEmpty { null }) }
        catch (e: IOException) { if (old != null) return oldStops() else throw e }
        if (new == null) { // 304
            stopsFile.setLastModified(System.currentTimeMillis())
            return if (old != null) oldStops() else emptyList()
        }
        stopsFile.writeText(ServerApi.encodeStops(new.stops).put("etag", new.etag ?: "").toString())
        return new.stops
    }

    fun searchStops(query: String): List<Stop> = if (query.isBlank()) emptyList() else searchStops(allStops(), query)

    companion object {
        private const val DAY_MS = 86_400_000L
        @Volatile private var instance: BoardRepository? = null
        fun get(ctx: Context): BoardRepository = instance ?: synchronized(this) {
            instance ?: BoardRepository(ctx.applicationContext).also { instance = it }
        }
    }
}
