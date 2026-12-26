package nz.atboard

import android.content.Context
import nz.atboard.core.BoardSettings
import nz.atboard.core.RefreshPolicy
import nz.atboard.core.StopConfig
import org.json.JSONArray
import org.json.JSONObject

/** All persisted state. Widget selection is per appWidgetId; "" means auto (nearest / temp). */
class SettingsStore(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("atboard", Context.MODE_PRIVATE)

    init { // up to 1.0.1 there were settings for these; don't leave an unused key lying around
        if (!BuildConfig.DEBUG && (p.contains("key") || p.contains("server"))) p.edit().remove("key").remove("server").apply()
    }

    var settings: BoardSettings
        get() = BoardSettings(
            pollSeconds = BoardSettings.clampPoll(p.getInt("poll", 30)),
            textScale = BoardSettings.clampScale(p.getFloat("scale", 1.0f)),
            rows = p.getInt("rows", 4).coerceIn(1, 8),
            serverUrl = p.getString("server", "") ?: "",
            restMinutes = BoardSettings.clampRest(p.getInt("rest", 15)),
            trackMinutes = BoardSettings.clampTrack(p.getInt("track", 15)),
        )
        set(v) = p.edit()
            .putInt("poll", BoardSettings.clampPoll(v.pollSeconds))
            .putFloat("scale", BoardSettings.clampScale(v.textScale))
            .putInt("rows", v.rows.coerceIn(1, 8))
            .putInt("rest", BoardSettings.clampRest(v.restMinutes))
            .putInt("track", BoardSettings.clampTrack(v.trackMinutes))
            .apply { if (BuildConfig.DEBUG) putString("server", v.serverUrl.trim().trimEnd('/')) }
            .apply()

    var stops: List<StopConfig>
        get() = decode(p.getString("stops", "[]") ?: "[]")
        set(v) = p.edit().putString("stops", encode(v)).apply()

    /** Temporary stop: shown until cleared. Not part of [stops]. */
    var tempStop: StopConfig?
        get() = p.getString("temp", null)?.let { decode("[$it]").firstOrNull() }
        set(v) = p.edit().apply { if (v == null) remove("temp") else putString("temp", obj(v).toString()) }.apply()

    /** Nearest stop as of the last time location was readable (it usually isn't in the background). */
    var lastNearest: String
        get() = p.getString("nearest", "") ?: ""
        set(v) = p.edit().putString("nearest", v).apply()

    fun wasAsked(permission: String) = p.getBoolean("asked_$permission", false)
    fun markAsked(permission: String) = p.edit().putBoolean("asked_$permission", true).apply()

    /** The stop picked with the arrows, or "" once it has gone unused for [RefreshPolicy.IDLE_SEC]. */
    fun selection(widgetId: Int): String =
        if (RefreshPolicy.stillPicked(nowSec(), p.getLong("at_$widgetId", 0))) p.getString("sel_$widgetId", "") ?: "" else ""
    fun setSelection(widgetId: Int, stopId: String) =
        p.edit().putString("sel_$widgetId", stopId).putLong("at_$widgetId", nowSec()).apply()

    /** Tracking a stop counts as using it: restart the idle clock of every widget it was picked on. */
    fun touchSelections(stopId: String) {
        val e = p.edit()
        p.all.forEach { (k, v) -> if (k.startsWith("sel_") && v == stopId) e.putLong("at_" + k.removePrefix("sel_"), nowSec()) }
        e.apply()
    }
    private fun nowSec() = System.currentTimeMillis() / 1000

    fun clearAllSelections() {
        val e = p.edit(); p.all.keys.filter { it.startsWith("sel_") }.forEach { e.remove(it) }; e.apply()
    }
    fun forgetWidget(id: Int) = p.edit().remove("sel_$id").remove("at_$id").apply()

    companion object {
        private fun obj(s: StopConfig) = JSONObject()
            .put("id", s.stopId).put("code", s.code).put("name", s.name)
            .put("lat", s.lat).put("lon", s.lon).put("routes", JSONArray(s.routes.toList()))

        fun encode(l: List<StopConfig>) = JSONArray().also { a -> l.forEach { a.put(obj(it)) } }.toString()

        fun decode(json: String): List<StopConfig> {
            val a = JSONArray(json)
            return (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val r = o.optJSONArray("routes")
                StopConfig(
                    o.getString("id"), o.optString("code", o.getString("id")), o.optString("name", ""),
                    o.optDouble("lat", 0.0), o.optDouble("lon", 0.0),
                    (0 until (r?.length() ?: 0)).map { r!!.getString(it) }.toSet(),
                )
            }
        }
    }
}
