package nz.atboard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import nz.atboard.core.*
import kotlin.concurrent.thread
import kotlin.random.Random

/** The stop being tracked right now. In memory only: if the process dies, so has the tracking. */
object LiveSession {
    class Live(val stopId: String, val untilSec: Long, val endElapsedMs: Long)
    @Volatile var current: Live? = null

    fun end(ctx: Context) {
        current?.let { SettingsStore(ctx).touchSelections(it.stopId) }
        current = null
    }
}

/**
 * A short, user-started tracking session: polls one stop while the screen is on, updating the
 * widgets and an ongoing notification, and ends itself when the time is up.
 */
class LiveTrackingService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val looper = HandlerThread("live-tracking").apply { start() }
    private val worker = Handler(looper.looper)
    private var failures = 0      // worker thread only
    private var nextPollMs = 0L   // worker thread only

    private val poll = Runnable { pollOnce() }
    private val expire = Runnable { stopSelf() }
    private val screen = object : BroadcastReceiver() {
        // Pocketed phone: polling simply stops. Screen back on: catch up, but no sooner than was due.
        override fun onReceive(c: Context, i: Intent) { worker.post {
            worker.removeCallbacks(poll)
            worker.postDelayed(poll, (nextPollMs - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        } }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel("live") // up to 0.2: IMPORTANCE_LOW, which an app can't raise later
        // DEFAULT but mute: Android hides "silent" (LOW) notifications from the lock screen on many phones.
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Live tracking", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { setSound(null, null); enableVibration(false) })
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val store = SettingsStore(this)
        val stop = displayStops(store.stops, store.tempStop).firstOrNull { it.stopId == i?.getStringExtra(EXTRA_STOP) }
        // Must happen even if we are about to stop, or the system treats it as a crash.
        show(notification(stop))
        if (stop == null) { stopSelf(); return START_NOT_STICKY }

        val old = LiveSession.current
        val ms = store.settings.trackMinutes * 60_000L
        LiveSession.current = if (old != null && i?.getBooleanExtra(EXTRA_EXTEND, true) == false)
            LiveSession.Live(stop.stopId, old.untilSec, old.endElapsedMs)
        else LiveSession.Live(stop.stopId, BoardWidgets.nowSec() + ms / 1000, SystemClock.elapsedRealtime() + ms)

        main.removeCallbacks(expire)
        main.postDelayed(expire, (LiveSession.current!!.endElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        worker.removeCallbacks(poll)
        worker.post { failures = 0; BoardWidgets.draw(this); pollOnce() }
        return START_NOT_STICKY
    }

    /** For updates too: a plain notify() can land just after the service stops and leave a stuck notification. */
    private fun show(note: Notification) =
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTE_ID, note)

    private fun pollOnce() {
        val live = LiveSession.current ?: return
        // Checked here too: the expiry timer stands still while the phone is asleep.
        if (SystemClock.elapsedRealtime() >= live.endElapsedMs) { main.post(expire); return }
        if (!BoardWidgets.isInteractive(this)) return
        val store = SettingsStore(this)
        val stop = displayStops(store.stops, store.tempStop).firstOrNull { it.stopId == live.stopId }
        if (stop == null) { main.post(expire); return } // removed in the app
        val repo = BoardRepository.get(this)
        val ok = repo.fetch(stop)
        if (LiveSession.current !== live) return // stopped or moved to another stop meanwhile
        failures = if (ok) 0 else failures + 1
        BoardWidgets.draw(this)
        val note = notification(stop)
        main.post { if (LiveSession.current === live) show(note) }
        val delay = RefreshPolicy.liveDelay(store.settings.pollSeconds.toLong(), failures, repo.error(stop)?.retryAfterSec) * 1000
        val wait = delay + Random.nextLong(delay / 10 + 1) // jitter, so phones don't poll in step
        nextPollMs = SystemClock.elapsedRealtime() + wait
        worker.removeCallbacks(poll)
        worker.postDelayed(poll, wait)
    }

    private fun notification(stop: StopConfig?): Notification {
        val now = BoardWidgets.nowSec(); val clock = BoardWidgets.clock()
        val repo = BoardRepository.get(this)
        val deps = stop?.let { s -> repo.cached(s)?.let { upcoming(it.departures, s.routes, now) } }
        val lines = deps.orEmpty().take(4).map { describe(it, now, true, clock) }
        val problem = stop?.let { repo.error(it)?.message }
        val title = lines.firstOrNull() ?: stop?.let {
            emptyMessage(repo.cached(it), now, SettingsStore(this).settings.restMinutes * 60L, problem ?: "").ifEmpty { "Departures unavailable" }
        } ?: "No departures soon"
        val body = (lines.drop(1) + listOfNotNull(problem)).joinToString("\n")
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stopIt = BoardWidgets.broadcast(this, BoardWidgetProvider.ACTION_STOP_LIVE)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_board).setColor(FREQUENT_FILL)
            .setContentTitle(title).setContentText(body.lineSequence().first()).setSubText(stop?.name)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_TRANSPORT)
            // Bus times aren't private; the default hides them on phones set to hide sensitive content when locked.
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open).setDeleteIntent(stopIt) // swiping it away means "stop"
            .addAction(Notification.Action.Builder(null, "Stop", stopIt).build())
            .addAction(Notification.Action.Builder(null, "Map in AT Mobile", AtMobile.pendingIntent(this)).build())
            // Live Update on Android 16+ (lock screen and status-bar chip); ignored elsewhere.
            // Literal key because the constant is not in SDK 36.0.
            .addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
        // The chip counts down to "when" by itself, even between polls.
        val next = deps?.firstOrNull { !it.cancelled && it.epochSec > now }
        if (next != null) b.setWhen(next.epochSec * 1000).setShowWhen(true) else b.setShowWhen(false)
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    /** Android 15+ caps dataSync services at 6 h a day; not stopping here would crash the app. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        LiveSession.end(this)
        main.removeCallbacksAndMessages(null)
        unregisterReceiver(screen); looper.quitSafely()
        val app = applicationContext
        thread { BoardWidgets.update(app) } // back to the resting board
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "tracking"
        private const val NOTE_ID = 1
        private const val EXTRA_STOP = "stop"
        private const val EXTRA_EXTEND = "extend"

        /** Starts tracking; if already tracking, [extend] restarts the clock. */
        fun startIntent(ctx: Context, stopId: String, extend: Boolean = true): Intent =
            Intent(ctx, LiveTrackingService::class.java).putExtra(EXTRA_STOP, stopId).putExtra(EXTRA_EXTEND, extend)

        /** Track another stop for the time that is left. The session moves now, so nothing is drawn as "not live" meanwhile. */
        fun moveTo(ctx: Context, stopId: String) {
            val old = LiveSession.current ?: return
            LiveSession.current = LiveSession.Live(stopId, old.untilSec, old.endElapsedMs)
            runCatching { ctx.startForegroundService(startIntent(ctx, stopId, extend = false)) }
        }

        fun stop(ctx: Context) {
            LiveSession.end(ctx)
            ctx.stopService(Intent(ctx, LiveTrackingService::class.java))
        }
    }
}
