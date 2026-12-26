package nz.atboard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.*
import nz.atboard.core.BoardSettings
import nz.atboard.core.FREQUENT_FILL
import nz.atboard.core.StopConfig
import nz.atboard.core.displayStops
import nz.atboard.core.moved
import kotlin.concurrent.thread

/** Config screen: a working preview of the board, then tabs. */
class MainActivity : Activity() {
    private lateinit var store: SettingsStore
    private lateinit var preview: ImageView
    private lateinit var track: Button
    private lateinit var stopsBox: LinearLayout   // rebuilt whenever the stops change
    private lateinit var scroll: ScrollView
    private lateinit var pages: List<View>
    private lateinit var tabs: List<TextView>
    private var tab = 0
    private val handler = Handler(Looper.getMainLooper())
    private val redraw = object : Runnable {
        override fun run() { drawPreview(); handler.postDelayed(this, 2000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // Opened from the launcher's "widget settings": tell it the widget is fine to keep.
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))

        store = SettingsStore(this)
        fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        preview = ImageView(this).apply { adjustViewBounds = true; contentDescription = "Board preview" }
        track = Button(this)
        stopsBox = column()
        pages = listOf(stopsBox, column().also(::buildSettings), column().also(::buildAbout))
        scroll = ScrollView(this).apply {
            addView(column().apply {
                setPadding(32, 32, 32, 32)
                addView(preview); addView(track); pages.forEach { addView(it) }
            })
        }
        setContentView(column().apply {
            fitsSystemWindows = true
            addView(buildTabs()); addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        })
        select(b?.getInt(TAB) ?: 0)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt(TAB, tab) }

    // ---- Tabs ---------------------------------------------------------------------------

    private fun buildTabs(): View {
        actionBar?.elevation = 0f // so the tabs look like part of it
        val height = (48 * resources.displayMetrics.density).toInt()
        tabs = listOf("Stops", "Settings", "About").mapIndexed { i, name ->
            TextView(this).apply {
                text = name; textSize = 15f; gravity = Gravity.CENTER; minHeight = height
                setTextColor(Color.WHITE); setOnClickListener { select(i) }
            }
        }
        val bar = TypedValue().also { theme.resolveAttribute(android.R.attr.colorPrimary, it, true) }.data
        return LinearLayout(this).apply {
            setBackgroundColor(bar)
            tabs.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
        }
    }

    private fun select(i: Int) {
        if (i != tab) (currentFocus as? EditText)?.let {
            it.clearFocus(); getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
        }
        tab = i
        pages.forEachIndexed { n, page -> page.visibility = if (n == i) View.VISIBLE else View.GONE }
        val line = (3 * resources.displayMetrics.density).toInt()
        tabs.forEachIndexed { n, t ->
            t.isSelected = n == i; t.alpha = if (n == i) 1f else 0.7f
            t.foreground = if (n != i) null else LayerDrawable(arrayOf(ColorDrawable(FREQUENT_FILL)))
                .apply { setLayerGravity(0, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL); setLayerHeight(0, line) }
        }
        drawPreview(); scroll.scrollTo(0, 0)
    }

    override fun onResume() {
        super.onResume()
        buildStops(); refreshBoards()
        handler.post(redraw)
    }

    override fun onPause() { super.onPause(); handler.removeCallbacks(redraw) }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        // Twice denied means Android no longer asks, so send them to the app's settings instead.
        val p = perms.firstOrNull() ?: return
        if (results.firstOrNull() != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(p) && code == ASKED_BEFORE)
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        buildStops()
    }

    // ---- Preview ------------------------------------------------------------------------

    private fun drawPreview() {
        val stop = BoardWidgets.autoStop(this, store)
        preview.setImageBitmap(BoardRenderer.render(this, BoardWidgets.model(this, stop, store),
            BoardWidgets.PREVIEW_W, BoardWidgets.PREVIEW_H, store.settings.textScale))
        val live = LiveSession.current
        preview.visibility = if (tab == ABOUT) View.GONE else View.VISIBLE
        track.visibility = if (tab == ABOUT || stop == null && live == null) View.GONE else View.VISIBLE
        track.text = if (live != null) "Stop live tracking" else "Track live"
        track.setOnClickListener {
            if (live != null) LiveTrackingService.stop(this)
            else stop?.let { startForegroundService(LiveTrackingService.startIntent(this, it.stopId)) }
            handler.postDelayed({ drawPreview() }, 300)
        }
    }

    /**
     * After any change: redraw at once with what we have, then refetch every stop without recent data,
     * so a new one is ready before it is looked at. [edited] is refetched even if its data is recent.
     */
    private fun refreshBoards(edited: StopConfig? = null) {
        drawPreview()
        val app = applicationContext
        thread {
            val s = SettingsStore(app); val repo = BoardRepository.get(app); val shown = BoardWidgets.autoStop(app, s)
            fun age(stop: StopConfig) = repo.cached(stop)?.let { BoardWidgets.nowSec() - it.fetchedAtSec } ?: Long.MAX_VALUE
            BoardWidgets.draw(app)
            // Never fetched first (just added), then the one on screen.
            displayStops(s.stops, s.tempStop).filter { it.stopId == edited?.stopId || age(it) >= BoardWidgets.TAP_MAX_AGE }
                .sortedBy { if (age(it) == Long.MAX_VALUE) 0 else if (it.stopId == shown?.stopId) 1 else 2 }
                .forEach { if (repo.fetch(it)) { BoardWidgets.draw(app); runOnUiThread { if (!isDestroyed) drawPreview() } } }
            BoardWidgets.update(app)
        }
    }

    // ---- Stops --------------------------------------------------------------------------

    private fun label(t: String) = TextView(this).apply { text = t; textSize = 16f; setPadding(0, 24, 0, 4) }
    private fun note(t: String) = TextView(this).apply { text = t; textSize = 13f }
    private fun button(t: String, onClick: () -> Unit) = Button(this).apply { text = t; setOnClickListener { onClick() } }

    private fun buildStops() {
        val box = stopsBox; box.removeAllViews()
        store.tempStop?.let { t ->
            box.addView(label("Temporary stop"))
            box.addView(TextView(this).apply { text = "${t.name} (${t.code}), shown until cleared" })
            box.addView(button("Clear temporary stop") { store.tempStop = null; store.clearAllSelections(); changed(t) })
        }
        box.addView(label("My stops"))
        val stops = store.stops
        stops.forEachIndexed { i, st ->
            box.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    text = "${st.name} (${st.code})\nRoutes: " + (if (st.routes.isEmpty()) "all" else st.routes.sorted().joinToString(", "))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                if (stops.size > 1) { addView(mover(st, "▲", "up", -1, i > 0)); addView(mover(st, "▼", "down", 1, i < stops.lastIndex)) }
            })
            box.addView(LinearLayout(this).apply {
                addView(button("Routes…") { editRoutes(st) })
                addView(button("Remove") { store.stops = store.stops.filter { it.stopId != st.stopId }; changed(st) })
            })
        }
        box.addView(button("Search / add a stop") { startActivity(Intent(this, StopSearchActivity::class.java)) })

        if (store.stops.size > 1) permission(Manifest.permission.ACCESS_COARSE_LOCATION, "Start on my closest stop",
            "Uses your approximate location, on this phone only, to pick which stop to show first.")
        if (Build.VERSION.SDK_INT >= 33) permission(Manifest.permission.POST_NOTIFICATIONS, "Show live times on the lock screen",
            "Allows a notification while you are tracking a stop.")
        val mgr = AppWidgetManager.getInstance(this)
        if (BoardWidgets.ids(this).isEmpty() && mgr.isRequestPinAppWidgetSupported)
            box.addView(button("Add widget to home screen") { mgr.requestPinAppWidget(ComponentName(this, BoardWidgetProvider::class.java), null, null) })
    }

    private fun permission(name: String, action: String, why: String) {
        if (checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED) return
        stopsBox.addView(button(action) {
            val asked = store.wasAsked(name); store.markAsked(name)
            requestPermissions(arrayOf(name), if (asked) ASKED_BEFORE else FIRST_ASK)
        })
        stopsBox.addView(note(why))
    }

    private fun mover(st: StopConfig, arrow: String, word: String, delta: Int, possible: Boolean) = button(arrow) {
        store.stops = moved(store.stops, store.stops.indexOfFirst { it.stopId == st.stopId }, delta); changed()
    }.apply {
        val size = (48 * resources.displayMetrics.density).toInt()
        layoutParams = LinearLayout.LayoutParams(size, size); setPadding(0, 0, 0, 0)
        contentDescription = "Move ${st.name} $word"; isEnabled = possible
    }

    private fun changed(edited: StopConfig? = null) {
        buildStops()
        // The live notification should follow now, not at its next poll. If the stop is gone, this ends the tracking.
        LiveSession.current?.let { if (it.stopId == edited?.stopId) LiveTrackingService.moveTo(this, it.stopId) }
        refreshBoards(edited)
    }

    private fun editRoutes(st: StopConfig) {
        val et = EditText(this).apply { setText(st.routes.sorted().joinToString(", ")); hint = "e.g. 25B, NX1 (blank = all routes)" }
        AlertDialog.Builder(this).setTitle("Routes at ${st.name}").setView(et)
            .setPositiveButton("OK") { _, _ ->
                val r = et.text.toString().split(',', ' ').map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
                store.stops = store.stops.map { if (it.stopId == st.stopId) it.copy(routes = r) else it }
                changed(st)
            }.setNegativeButton("Cancel", null).show()
    }

    // ---- Settings -----------------------------------------------------------------------

    /** Built once, so half-typed values survive a look at another tab. */
    private fun buildSettings(root: LinearLayout) {
        val s = store.settings
        fun field(title: String, value: String, type: Int, help: String? = null) = EditText(this).apply {
            setText(value); setSingleLine(); inputType = type
            root.addView(label(title)); root.addView(this); help?.let { root.addView(note(it)) }
        }
        val number = InputType.TYPE_CLASS_NUMBER
        val poll = field("Live tracking: refresh every (seconds, ${BoardSettings.MIN_POLL}-${BoardSettings.MAX_POLL})", s.pollSeconds.toString(), number,
            "AT's feed updates about every 30 seconds, so going lower gains little.")
        val track = field("Live tracking: stop after (minutes, ${BoardSettings.MIN_TRACK}-${BoardSettings.MAX_TRACK})", s.trackMinutes.toString(), number,
            "Tap the board to start or extend. It pauses while the screen is off.")
        val rest = field("Otherwise: refresh every (minutes, ${BoardSettings.MIN_REST}-${BoardSettings.MAX_REST})", s.restMinutes.toString(), number,
            "Only happens while the screen is on.")
        val rows = field("Rows shown (1-8)", s.rows.toString(), number)

        val scaleLbl = label("")
        val scale = SeekBar(this).apply { max = 125; progress = ((s.textScale - 0.75f) * 100).toInt() }
        fun scaleVal() = 0.75f + scale.progress / 100f
        fun updLbl() { scaleLbl.text = "Text size: %.0f%% (larger may show fewer rows)".format(scaleVal() * 100) }
        updLbl(); root.addView(scaleLbl); root.addView(scale)
        scale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) = updLbl()
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        root.addView(button("Save settings") {
            val old = store.settings
            store.settings = old.copy(
                pollSeconds = poll.text.toString().toIntOrNull() ?: old.pollSeconds, textScale = scaleVal(),
                rows = rows.text.toString().toIntOrNull() ?: old.rows,
                restMinutes = rest.text.toString().toIntOrNull() ?: old.restMinutes,
                trackMinutes = track.text.toString().toIntOrNull() ?: old.trackMinutes,
            )
            val new = store.settings // as clamped
            poll.setText(new.pollSeconds.toString()); track.setText(new.trackMinutes.toString())
            rest.setText(new.restMinutes.toString()); rows.setText(new.rows.toString())
            refreshBoards()
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        })
    }

    // ---- About --------------------------------------------------------------------------

    private fun buildAbout(root: LinearLayout) {
        // The credit is a condition of AT's data licence.
        root.addView(note("AKL Live Departure Widget ${BuildConfig.VERSION_NAME}. Unofficial: not made or endorsed by Auckland Transport.\n\n" +
            "Contains Auckland Transport data, licensed under CC BY 4.0 (creativecommons.org/licenses/by/4.0). " +
            "Timetables and live times are combined and shortened to fit. Times are estimates, and may be wrong or missing."))
        root.addView(button("Privacy policy") { showText("Privacy policy", "privacy.txt") })
        root.addView(button("Font licence") { showText("Open Sans", "licenses/OpenSans-Apache-2.0.txt") })
    }

    private fun showText(title: String, asset: String) {
        val text = assets.open(asset).bufferedReader().use { it.readText() }
        AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("Close", null).show()
    }

    private companion object {
        const val FIRST_ASK = 1
        const val ASKED_BEFORE = 2
        const val ABOUT = 2 // tab number
        const val TAB = "tab"
    }
}
