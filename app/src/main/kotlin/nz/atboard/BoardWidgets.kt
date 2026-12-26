package nz.atboard

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.widget.RemoteViews
import nz.atboard.core.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Draws the widgets and decides when they refresh. Drawing only ever reads the cache;
 * [update] fetches at rest, [LiveTrackingService] fetches while tracking.
 */
object BoardWidgets {
    /** Space the layout takes around the board: button columns and padding. */
    private const val SIDES_DP = 96f
    private const val EDGES_DP = 8f
    const val PREVIEW_W = 300f
    const val PREVIEW_H = 150f
    /** After a tap someone is definitely looking, so accept only recent data. */
    const val TAP_MAX_AGE = 60L
    /** Most other stops fetched ahead after a tap. */
    private const val MAX_READY = 5

    fun clock(): (Long) -> String {
        val fmt = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("Pacific/Auckland") }
        return { fmt.format(Date(it * 1000)) }
    }

    fun nowSec() = System.currentTimeMillis() / 1000

    fun isInteractive(ctx: Context) = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    fun ids(ctx: Context): IntArray =
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, BoardWidgetProvider::class.java))

    // ---- Which stop ---------------------------------------------------------------------

    /** The stop shown when nothing is picked: the one being tracked, else temporary, else nearest. */
    fun autoStop(ctx: Context, s: SettingsStore = SettingsStore(ctx)): StopConfig? {
        val list = displayStops(s.stops, s.tempStop)
        LiveSession.current?.let { live -> list.firstOrNull { it.stopId == live.stopId }?.let { return it } }
        if (list.isEmpty() || s.tempStop != null) return list.firstOrNull()
        val loc = lastLocation(ctx)
            ?: return list.firstOrNull { it.stopId == s.lastNearest } ?: list.first()
        return list[nearestIndex(list, loc.first, loc.second)].also { if (it.stopId != s.lastNearest) s.lastNearest = it.stopId }
    }

    fun stopFor(ctx: Context, s: SettingsStore, widgetId: Int): StopConfig? {
        val sel = s.selection(widgetId)
        return displayStops(s.stops, s.tempStop).firstOrNull { it.stopId == sel } ?: autoStop(ctx, s)
    }

    @Suppress("MissingPermission")
    private fun lastLocation(ctx: Context): Pair<Double, Double>? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() } // SecurityException = no permission
            .maxByOrNull { it.time }?.let { it.latitude to it.longitude }
    }

    /**
     * Ask for a new approximate fix if the last one is old, waiting a few seconds at most. Android
     * allows this while the widget is on the visible home screen; otherwise it fails and the last
     * known nearest stop stands. Blocking.
     */
    @Suppress("MissingPermission")
    private fun refreshLocation(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val provider = listOf("fused", LocationManager.NETWORK_PROVIDER).firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) } ?: return
        val done = CountDownLatch(1)
        runCatching {
            val last = lm.getLastKnownLocation(provider)
            if (last != null && System.currentTimeMillis() - last.time < 2 * 60_000) return
            lm.getCurrentLocation(provider, null, Executor { it.run() }) { done.countDown() } // also updates "last known"
            done.await(5, TimeUnit.SECONDS)
        }
    }

    // ---- Drawing ------------------------------------------------------------------------

    private fun live(stop: StopConfig?) = LiveSession.current?.takeIf { it.stopId == stop?.stopId }

    fun model(ctx: Context, stop: StopConfig?, s: SettingsStore = SettingsStore(ctx)): BoardModel {
        val st = s.settings; val repo = BoardRepository.get(ctx)
        val snap = stop?.let { repo.cached(it) }; val now = nowSec()
        val state = live(stop)?.let { BoardState.Live(it.untilSec) } ?: BoardState.AtRest(snap?.fetchedAtSec)
        val status = stop?.let { repo.error(it)?.message } ?: ""
        return layoutBoard(
            stop, visible(stop, snap, now), now, clock(), st.rows, state,
            isTemp = stop != null && stop.stopId == s.tempStop?.stopId,
            status = status, empty = emptyMessage(snap, now, st.restMinutes * 60L, status),
        )
    }

    private fun visible(stop: StopConfig?, snap: DepartureSnapshot?, now: Long) =
        if (stop == null || snap == null) emptyList() else upcoming(snap.departures, stop.routes, now)

    /** The board's share of the widget as currently placed and sized, in dp. */
    private fun boardSize(ctx: Context, id: Int): Pair<Float, Float> {
        val o = AppWidgetManager.getInstance(ctx).getAppWidgetOptions(id)
        val portrait = ctx.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        val w = o.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        val h = o.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        return if (w <= 0 || h <= 0) PREVIEW_W to PREVIEW_H
        else (w - SIDES_DP).coerceAtLeast(120f) to (h - EDGES_DP).coerceAtLeast(60f)
    }

    /** Redraw from cache; never touches the network. One at a time, so an older drawing can't land on a newer one. */
    @Synchronized
    fun draw(ctx: Context, ids: IntArray = ids(ctx)) {
        val mgr = AppWidgetManager.getInstance(ctx)
        for (id in ids) mgr.updateAppWidget(id, views(ctx, id))
    }

    fun views(ctx: Context, id: Int): RemoteViews {
        val store = SettingsStore(ctx)
        val several = displayStops(store.stops, store.tempStop).size > 1
        val stop = stopFor(ctx, store, id)
        val isLive = live(stop) != null
        val v = RemoteViews(ctx.packageName, R.layout.widget_board)
        val (w, h) = boardSize(ctx, id)
        v.setImageViewBitmap(R.id.board, BoardRenderer.render(ctx, model(ctx, stop, store), w, h, store.settings.textScale))
        v.setContentDescription(R.id.board, spoken(ctx, stop, isLive))
        v.setViewVisibility(R.id.btn_clear, if (stop != null && stop.stopId == store.tempStop?.stopId) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.btn_prev, if (several) View.VISIBLE else View.INVISIBLE)
        v.setViewVisibility(R.id.btn_next, if (several) View.VISIBLE else View.INVISIBLE)
        v.setTextViewText(R.id.btn_live, if (isLive) "STOP" else "LIVE")
        v.setContentDescription(R.id.btn_live, if (isLive) "Stop live tracking" else "Start live tracking")
        v.setOnClickPendingIntent(R.id.btn_prev, broadcast(ctx, BoardWidgetProvider.ACTION_PREV, id))
        v.setOnClickPendingIntent(R.id.btn_next, broadcast(ctx, BoardWidgetProvider.ACTION_NEXT, id))
        v.setOnClickPendingIntent(R.id.btn_clear, broadcast(ctx, BoardWidgetProvider.ACTION_CLEAR_TEMP, id))
        v.setOnClickPendingIntent(R.id.btn_map, AtMobile.pendingIntent(ctx))
        if (stop == null) {
            val setUp = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.board, setUp); v.setOnClickPendingIntent(R.id.btn_live, setUp)
        } else {
            // Straight to the service: a widget tap is allowed to start one from the background.
            val start = PendingIntent.getForegroundService(ctx, id, LiveTrackingService.startIntent(ctx, stop.stopId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.board, start)
            v.setOnClickPendingIntent(R.id.btn_live, if (isLive) broadcast(ctx, BoardWidgetProvider.ACTION_STOP_LIVE, id) else start)
        }
        return v
    }

    /** The board is a picture, so give screen readers the words. */
    private fun spoken(ctx: Context, stop: StopConfig?, live: Boolean): String {
        if (stop == null) return "No stop set. Tap to open AKL Live Departure Widget."
        val now = nowSec(); val snap = BoardRepository.get(ctx).cached(stop)
        val deps = visible(stop, snap, now).take(SettingsStore(ctx).settings.rows)
        val list = if (deps.isEmpty()) model(ctx, stop).message.ifEmpty { "Departures unavailable" } else deps.joinToString(". ") { describe(it, now, live, clock()) }
        return "${stop.name}. $list." + if (live) " Live." else " Tap for live times."
    }

    fun broadcast(ctx: Context, action: String, id: Int = 0): PendingIntent = PendingIntent.getBroadcast(
        ctx, id, Intent(ctx, BoardWidgetProvider::class.java).setAction(action).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            // Taps go in the system's fast queue; the timer can wait.
            .addFlags(if (action == BoardWidgetProvider.ACTION_TICK) 0 else Intent.FLAG_RECEIVER_FOREGROUND),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    // ---- Refreshing ---------------------------------------------------------------------

    /** Redraw everything now, then [refresh]. Blocking: call off the main thread. */
    fun update(ctx: Context) { draw(ctx); refresh(ctx) }

    /**
     * Fetch what has aged out and redraw. [maxAgeSec] is given after a tap, when someone is looking:
     * the stop shown must be at most that old, and the other stops are readied for the next tap.
     * Blocking, possibly for many seconds.
     */
    fun refresh(ctx: Context, maxAgeSec: Long? = null) {
        val ids = ids(ctx)
        if (ids.isEmpty()) { cancelTick(ctx); return }
        val store = SettingsStore(ctx); val repo = BoardRepository.get(ctx)
        val rest = store.settings.restMinutes * 60L; val awake = isInteractive(ctx)
        val follow = store.stops.size > 1 && store.tempStop == null
        if (follow && awake && LiveSession.current == null && ids.any { store.selection(it).isEmpty() }) { refreshLocation(ctx); draw(ctx, ids) }
        val stops = ids.toList().mapNotNull { stopFor(ctx, store, it) }.distinctBy { it.stopId }
        val stale = stops.filter {
            // The live service fetches its own stop, but may still be busy with the previous one after a tap.
            (maxAgeSec != null || live(it) == null) && RefreshPolicy.shouldFetchAtRest(nowSec(), repo.cached(it)?.fetchedAtSec, maxAgeSec ?: rest, awake)
        }
        try {
            if (stale.isNotEmpty()) { stale.forEach { repo.fetch(it) }; draw(ctx, ids) }
            if (maxAgeSec != null) displayStops(store.stops, store.tempStop)
                .filter { it !in stops && RefreshPolicy.shouldFetchAtRest(nowSec(), repo.cached(it)?.fetchedAtSec, rest, awake) }
                .take(MAX_READY).forEach { if (repo.fetch(it)) draw(ctx, ids) }
        } finally {
            val now = nowSec()
            val next = stops.minOfOrNull {
                val snap = repo.cached(it)
                RefreshPolicy.nextTick(now, visible(it, snap, now).firstOrNull()?.epochSec, snap?.fetchedAtSec, rest, awake, follow)
            }
            if (next == null) cancelTick(ctx)
            // RTC, not RTC_WAKEUP: never wakes a sleeping phone, but fires as soon as it wakes. That is
            // also how the board catches up on unlock, as manifest receivers don't get USER_PRESENT.
            else alarms(ctx).set(AlarmManager.RTC, next * 1000, broadcast(ctx, BoardWidgetProvider.ACTION_TICK))
        }
    }

    fun cancelTick(ctx: Context) = alarms(ctx).cancel(broadcast(ctx, BoardWidgetProvider.ACTION_TICK))

    private fun alarms(ctx: Context) = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
}
