package nz.atboard

import nz.atboard.core.Departure
import nz.atboard.core.Stop
import nz.atboard.core.StopConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Client for our caching server. The contract is BACKEND.md; keep the two in step. */
class ServerApi(baseUrl: String) {
    private val base = baseUrl.trim().trimEnd('/')

    /** Every departure in the next couple of hours, not filtered by route. Blocking. */
    // By stop code, not stop_id: AT's stop_ids change between feed versions, the number on the sign doesn't.
    fun departures(stop: StopConfig): List<Departure> =
        parseDepartures(httpGet("$base/v1/stops/${enc(stop.code)}/departures")!!.body)

    /** The full stop list, or null if it still matches [etag]. Blocking. */
    fun stops(etag: String?): StopList? =
        httpGet("$base/v1/stops", etag = etag, readTimeoutMs = 20_000)?.let { StopList(parseStops(it.body), it.etag) }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    companion object {
        fun parseDepartures(json: String): List<Departure> {
            val a = JSONObject(json).getJSONArray("departures")
            return (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val cancelled = o.optBoolean("cancelled")
                val live = !cancelled && !o.isNull("expected")
                Departure(
                    o.optString("trip_id"), o.getString("route"), o.optString("headsign"),
                    if (live) o.getLong("expected") else o.getLong("scheduled"), live, cancelled,
                )
            }.sortedBy { it.epochSec }
        }

        fun parseStops(json: String): List<Stop> {
            val a = JSONObject(json).getJSONArray("stops")
            return (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val code = o.getString("code")
                Stop(o.optString("id", code), code, o.getString("name"), o.optDouble("lat", 0.0), o.optDouble("lon", 0.0))
            }
        }

        /** Same shape as the server sends, so the on-disk caches share one parser. */
        fun encodeDepartures(l: List<Departure>): JSONObject = JSONObject().put("departures", JSONArray().also { a ->
            l.forEach {
                a.put(JSONObject().put("trip_id", it.tripId).put("route", it.route).put("headsign", it.destination)
                    .put("scheduled", it.epochSec).put("expected", if (it.isRealtime) it.epochSec else JSONObject.NULL)
                    .put("cancelled", it.cancelled))
            }
        })

        fun encodeStops(l: List<Stop>): JSONObject = JSONObject().put("stops", JSONArray().also { a ->
            l.forEach { a.put(JSONObject().put("id", it.id).put("code", it.code).put("name", it.name).put("lat", it.lat).put("lon", it.lon)) }
        })
    }
}
