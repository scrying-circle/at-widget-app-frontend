package nz.atboard

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nz.atboard.core.BoardSettings
import nz.atboard.core.StopConfig
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * The real service, network stack and widget layout against a tiny in-process server. Works on a
 * locked phone, but the screen must be on. Pictures land in the app's files/shots.
 *
 * Don't use connectedAndroidTest on a phone you use the app on: it uninstalls the app afterwards.
 * See README for the commands that keep it.
 */
@RunWith(AndroidJUnit4::class)
class LiveTrackingTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = inst.targetContext
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val prefs = ctx.getSharedPreferences("atboard", Context.MODE_PRIVATE)
    private lateinit var saved: Map<String, *>
    private lateinit var server: ServerSocket
    private val requests = CopyOnWriteArrayList<String>()
    @Volatile private var failing = false
    @Volatile private var slowMs = 0L

    private val a = StopConfig("7001", "7001", "Britomart Station", -36.8442, 174.7677)
    private val b = StopConfig("1060", "1060", "Ōtāhuhu Station", -36.9469, 174.8330)

    @Before fun setUp() {
        saved = HashMap(prefs.all); prefs.edit().clear().commit()
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) { runCatching { while (true) { val s = server.accept(); thread(isDaemon = true) { runCatching { serve(s) } } } } }
        SettingsStore(ctx).apply {
            settings = BoardSettings(pollSeconds = 15, serverUrl = "http://127.0.0.1:${server.localPort}")
            stops = listOf(a, b)
        }
        BoardRepository.get(ctx).clear()
    }

    @After fun tearDown() = try {
        LiveTrackingService.stop(ctx)
        waitFor("service to stop") { nm.activeNotifications.isEmpty() }
    } finally { restore() } // whatever happened: these are someone's real settings

    private fun restore() {
        server.close()
        BoardRepository.get(ctx).clear()
        val e = prefs.edit().clear()
        saved.forEach { (k, v) ->
            when (v) {
                is String -> e.putString(k, v); is Int -> e.putInt(k, v); is Float -> e.putFloat(k, v)
                is Boolean -> e.putBoolean(k, v); is Long -> e.putLong(k, v)
            }
        }
        e.commit()
    }

    private fun serve(socket: java.net.Socket) = socket.use { s ->
        val delay = slowMs
        val r = s.getInputStream().bufferedReader()
        requests += r.readLine().split(" ")[1]
        while (!r.readLine().isNullOrEmpty()) { /* headers */ }
        Thread.sleep(delay)
        val now = System.currentTimeMillis() / 1000
        val body = """{"departures":[
            {"trip_id":"1","route":"NX1","headsign":"HIBISCUS COAST","scheduled":${now + 200},"expected":${now + 290}},
            {"trip_id":"2","route":"253","headsign":"CITY CENTRE","scheduled":${now + 500},"expected":null,"cancelled":true},
            {"trip_id":"3","route":"OUT","headsign":"WYNYARD Q","scheduled":${now + 900},"expected":${now + 900}},
            {"trip_id":"4","route":"923","headsign":"ALBANY STATION","scheduled":${now + 1500},"expected":null}]}""".toByteArray()
        val head = if (failing) "HTTP/1.1 503 Unavailable\r\nRetry-After: 60" else "HTTP/1.1 200 OK"
        s.getOutputStream().write("$head\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray() + body)
    }

    private fun waitFor(what: String, seconds: Int = 10, ok: () -> Boolean) {
        repeat(seconds * 10) { if (ok()) return; Thread.sleep(100) }
        fail("Timed out waiting for $what; requests=$requests; live=${LiveSession.current?.stopId}; notifications=${nm.activeNotifications.map { "${it.id} ${it.notification.flags.toString(16)} ${it.notification.extras.getString(Notification.EXTRA_TITLE)}" }}")
    }

    private fun shoot(name: String) = inst.runOnMainSync {
        val d = ctx.resources.displayMetrics.density
        val w = (340 * d).toInt(); val h = (140 * d).toInt() // about 4x2 cells
        val v = BoardWidgets.views(ctx, 1).apply(ctx, FrameLayout(ctx))
        v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); v.draw(Canvas(bmp))
        val dir = File(ctx.filesDir, "shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun title() = nm.activeNotifications.firstOrNull()?.notification?.extras?.getString(Notification.EXTRA_TITLE)

    @Test fun trackingPollsNotifiesAndStops() {
        shoot("empty")
        assertTrue(BoardRepository.get(ctx).fetch(a)); shoot("resting")
        assertTrue(BoardRepository.get(ctx).fetch(a))
        assertEquals("back-to-back fetches share one request", 1, requests.size)

        ctx.startForegroundService(LiveTrackingService.startIntent(ctx, a.stopId))
        waitFor("notification") { title()?.contains("NX1") == true }
        assertEquals("NX1 Hibiscus Coast: 4 min", title())
        shoot("live")
        val n = nm.activeNotifications.single().notification
        assertEquals("readable on the lock screen", Notification.VISIBILITY_PUBLIC, n.visibility)
        val ch = nm.getNotificationChannel(n.channelId)
        assertTrue("not a 'silent' one, which lock screens hide", ch.importance >= NotificationManager.IMPORTANCE_DEFAULT)
        assertNull("but makes no sound", ch.sound); assertFalse(ch.shouldVibrate())
        if (android.os.Build.VERSION.SDK_INT >= 36) assertTrue("eligible as a Live Update",
            Notification::class.java.getMethod("hasPromotableCharacteristics").invoke(n) as Boolean)

        waitFor("second poll", 25) { requests.size >= 2 }
        val until = LiveSession.current!!.untilSec
        ctx.startForegroundService(LiveTrackingService.startIntent(ctx, b.stopId, extend = false))
        waitFor("move to the other stop") { requests.last() == "/v1/stops/1060/departures" }
        assertEquals("moving stops doesn't extend the session", until, LiveSession.current!!.untilSec)
        shoot("other-stop")

        LiveTrackingService.stop(ctx)
        waitFor("notification to go") { nm.activeNotifications.isEmpty() }
        assertNull(LiveSession.current)
        val count = requests.size; Thread.sleep(18_000)
        assertEquals("no polling after stopping", count, requests.size)
    }

    /** What the app does after "Routes…" and "Remove". */
    @Test fun editingTheTrackedStopShowsAtOnce() {
        ctx.startForegroundService(LiveTrackingService.startIntent(ctx, a.stopId))
        waitFor("notification") { title()?.startsWith("NX1") == true }
        val until = LiveSession.current!!.untilSec
        val store = SettingsStore(ctx)
        store.stops = listOf(a.copy(routes = setOf("OUT")), b)
        LiveTrackingService.moveTo(ctx, a.stopId)
        waitFor("only the chosen route", 3) { title()?.startsWith("OUT") == true }
        assertEquals("doesn't extend the session", until, LiveSession.current!!.untilSec)

        store.stops = listOf(b)
        LiveTrackingService.moveTo(ctx, a.stopId)
        waitFor("tracking to end with its stop", 3) { LiveSession.current == null && nm.activeNotifications.isEmpty() }
    }

    @Test fun failuresKeepTheOldBoardAndBackOff() {
        assertTrue(BoardRepository.get(ctx).fetch(a)); Thread.sleep(11_000)
        failing = true
        ctx.startForegroundService(LiveTrackingService.startIntent(ctx, a.stopId))
        waitFor("failed poll") { BoardRepository.get(ctx).error(a) != null }
        assertEquals(4, BoardRepository.get(ctx).cached(a)!!.departures.size)
        shoot("server-error")
        val count = requests.size; Thread.sleep(20_000)
        assertEquals("Retry-After respected", count, requests.size)
    }

    @Test fun stoppingDuringAnUpdateLeavesNoNotification() {
        assertTrue(BoardRepository.get(ctx).fetch(a))
        repeat(25) { i ->
            ctx.startForegroundService(LiveTrackingService.startIntent(ctx, a.stopId))
            waitFor("start $i") { nm.activeNotifications.isNotEmpty() }
            Thread.sleep(i * 4L) // sweep the stop across the moment the first poll reports back
            LiveTrackingService.stop(ctx)
            waitFor("stop $i") { nm.activeNotifications.isEmpty() }
            Thread.sleep(150)
            assertTrue("notification came back, round $i", nm.activeNotifications.isEmpty())
        }
    }

    @Test fun pickedStopGivesWayWhenIdle() {
        val s = SettingsStore(ctx)
        s.lastNearest = a.stopId; s.setSelection(1, b.stopId)
        assertEquals(b.stopId, s.selection(1))
        prefs.edit().putLong("at_1", System.currentTimeMillis() / 1000 - 301).commit()
        assertEquals("expired pick", "", s.selection(1))
        s.touchSelections(b.stopId)
        assertEquals("tracking it counts as use", b.stopId, s.selection(1))
    }

    @Test fun slowStopDoesntHoldUpAnother() {
        val repo = BoardRepository.get(ctx)
        slowMs = 3000
        val slow = thread { repo.fetch(a) }
        waitFor("slow request") { requests.isNotEmpty() }
        slowMs = 0
        assertEquals("not known yet", "Loading…", BoardWidgets.model(ctx, b).message)
        val t = System.currentTimeMillis()
        assertTrue(repo.fetch(b))
        assertTrue("waited for the other stop", System.currentTimeMillis() - t < 1500)
        slow.join()
    }

    /** Real taps on a real widget: Android delivers them one by one, so one slow download must not delay the next. */
    @Test fun arrowsStayQuickOnASlowNetwork() {
        fun shell(cmd: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
        val host = android.appwidget.AppWidgetHost(ctx, 77)
        val id = host.allocateAppWidgetId()
        try {
            shell("appwidget grantbind --package ${ctx.packageName} --user 0")
            assertTrue("widget bound", android.appwidget.AppWidgetManager.getInstance(ctx)
                .bindAppWidgetIdIfAllowed(id, android.content.ComponentName(ctx, BoardWidgetProvider::class.java)))
            Thread.sleep(2000) // its first update
            BoardRepository.get(ctx).clear(); requests.clear()
            val s = SettingsStore(ctx); s.setSelection(id, a.stopId)
            slowMs = 3000
            val times = listOf(b, a, b, a).map { want ->
                val t = System.currentTimeMillis()
                BoardWidgets.broadcast(ctx, BoardWidgetProvider.ACTION_NEXT, id).send()
                waitFor("tap", 15) { s.selection(id) == want.stopId }
                System.currentTimeMillis() - t
            }
            android.util.Log.i("ArrowTimes", "$times ms")
            assertTrue("taps took $times ms", times.all { it < 1000 })
            waitFor("both stops loaded", 15) { listOf(a, b).all { BoardRepository.get(ctx).cached(it) != null } }
            assertEquals("one request per stop, however many taps: $requests", 2, requests.size)
        } finally {
            host.deleteAppWidgetId(id)
            shell("appwidget revokebind --package ${ctx.packageName} --user 0")
        }
    }

    @Test fun drawsAwkwardBoards() {
        fun shot(name: String, w: Float, h: Float, scale: Float, m: nz.atboard.core.BoardModel) {
            val dir = File(ctx.filesDir, "shots").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { BoardRenderer.render(ctx, m, w, h, scale).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val now = 1_000_000L; val clock: (Long) -> String = { "12:29" }
        val deps = listOf("27H" to "BRITOMART", "CTY" to "WYNYARD Q", "INN" to "KARANGAHAPE RD", "TMK" to "MISSION BAY", "253" to "CITY CENTRE", "MTIA" to "MATIATIA")
            .mapIndexed { i, (r, d) -> nz.atboard.core.Departure("$i", r, d, now + i * 400, i < 3) }
        val live = nz.atboard.core.BoardState.Live(now)
        fun model(rows: Int, temp: Boolean = false) = nz.atboard.core.layoutBoard(a, deps, now, clock, rows, live, temp)
        shot("sign", 300f, 170f, 1f, model(5)); shot("tall", 300f, 330f, 1f, model(6)); shot("small-temp", 160f, 100f, 1f, model(4, true))
        shot("big-text", 300f, 170f, 2f, model(4))
        shot("none", 300f, 150f, 1f, nz.atboard.core.layoutBoard(b, emptyList(), now, clock))
    }
}
