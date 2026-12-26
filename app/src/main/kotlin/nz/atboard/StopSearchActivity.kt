package nz.atboard

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.*
import nz.atboard.core.Stop
import nz.atboard.core.StopConfig
import kotlin.concurrent.thread

/** Search by stop number or name. Result can be shown temporarily or added permanently. */
class StopSearchActivity : Activity() {
    private lateinit var store: SettingsStore
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private var searchNo = 0 // so a slow earlier search can't overwrite a newer one

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        store = SettingsStore(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        val q = EditText(this).apply { hint = "Stop number or name"; setSingleLine(); imeOptions = EditorInfo.IME_ACTION_SEARCH }
        val go = Button(this).apply { text = "Search" }
        status = TextView(this); list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(q, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)); root.addView(go); root.addView(status)
        root.addView(ScrollView(this).apply { addView(list) })
        // On a wrapper, because fitting system windows replaces the view's own padding.
        setContentView(FrameLayout(this).apply { fitsSystemWindows = true; addView(root) })
        go.setOnClickListener { search(q.text.toString()) }
        q.setOnEditorActionListener { _, _, _ -> search(q.text.toString()); true }
    }

    private fun search(query: String) {
        val no = ++searchNo
        status.text = "Searching…"; list.removeAllViews()
        val repo = BoardRepository.get(this)
        thread {
            val res = runCatching { repo.searchStops(query) }
            runOnUiThread {
                if (no != searchNo) return@runOnUiThread
                res.onSuccess { r ->
                    status.text = when {
                        r.isEmpty() -> "No stops found"
                        r.size > MAX_SHOWN -> "First $MAX_SHOWN of ${r.size} stops. Type more to narrow it down."
                        r.size == 1 -> "1 stop"
                        else -> "${r.size} stops"
                    }
                    r.take(MAX_SHOWN).forEach { show(it) }
                }
                    .onFailure { status.text = (it as? ApiException)?.message ?: "Couldn't load the stop list. Check your connection." }
            }
        }
    }

    private fun show(s: Stop) {
        list.addView(Button(this).apply {
            text = "${s.name}  (${s.code})"; isAllCaps = false
            setOnClickListener {
                AlertDialog.Builder(this@StopSearchActivity).setTitle(s.name)
                    .setItems(arrayOf("Show temporarily", "Add to my list")) { _, which ->
                        val cfg = StopConfig(s.id, s.code, s.name, s.lat, s.lon)
                        if (which == 0) { store.tempStop = cfg; store.clearAllSelections() }
                        else if (store.stops.none { it.code == s.code }) store.stops = store.stops + cfg // keep existing routes
                        // Tracking follows a temporary stop, which is otherwise hidden behind the tracked one.
                        if (which == 0 && LiveSession.current != null) LiveTrackingService.moveTo(this@StopSearchActivity, cfg.stopId)
                        finish() // the main screen refreshes the boards as it resumes
                    }.show()
            }
        })
    }

    private companion object { const val MAX_SHOWN = 100 }
}
