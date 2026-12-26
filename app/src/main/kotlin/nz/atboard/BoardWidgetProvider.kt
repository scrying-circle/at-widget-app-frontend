package nz.atboard

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import nz.atboard.core.displayStops
import nz.atboard.core.step
import kotlin.concurrent.thread

/** Receives widget lifecycle events and button taps; the work happens in [BoardWidgets]. */
class BoardWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = update(ctx)

    /** Resized: the board is drawn to fit. */
    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, options: Bundle) = update(ctx)

    override fun onDeleted(ctx: Context, ids: IntArray) { ids.forEach { SettingsStore(ctx).forgetWidget(it) } }
    override fun onDisabled(ctx: Context) = BoardWidgets.cancelTick(ctx)

    override fun onReceive(ctx: Context, i: Intent) {
        super.onReceive(ctx, i)
        val store = SettingsStore(ctx)
        when (i.action) {
            ACTION_PREV, ACTION_NEXT -> {
                val id = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                val list = displayStops(store.stops, store.tempStop)
                val old = BoardWidgets.stopFor(ctx, store, id)
                val new = list.getOrNull(step(list.indexOf(old).coerceAtLeast(0), list.size, if (i.action == ACTION_NEXT) 1 else -1)) ?: return
                store.setSelection(id, new.stopId)
                // Flicking to another stop while tracking moves the session there.
                if (LiveSession.current != null && LiveSession.current?.stopId == old?.stopId)
                    LiveTrackingService.moveTo(ctx, new.stopId)
                update(ctx, BoardWidgets.TAP_MAX_AGE)
            }
            ACTION_CLEAR_TEMP -> {
                if (LiveSession.current?.stopId == store.tempStop?.stopId) LiveTrackingService.stop(ctx)
                store.tempStop = null; store.clearAllSelections()
                update(ctx, BoardWidgets.TAP_MAX_AGE)
            }
            ACTION_STOP_LIVE -> { LiveTrackingService.stop(ctx); update(ctx) }
            ACTION_TICK -> update(ctx)
        }
    }

    private fun update(ctx: Context, maxAgeSec: Long? = null) {
        val pending = goAsync()
        // Only draw before finishing: Android holds back the next tap until this one is finished.
        thread { try { BoardWidgets.draw(ctx); RefreshJob.start(ctx, maxAgeSec) } finally { pending.finish() } }
    }

    companion object {
        const val ACTION_PREV = "nz.atboard.PREV"
        const val ACTION_NEXT = "nz.atboard.NEXT"
        const val ACTION_CLEAR_TEMP = "nz.atboard.CLEAR_TEMP"
        const val ACTION_STOP_LIVE = "nz.atboard.STOP_LIVE"
        const val ACTION_TICK = "nz.atboard.TICK"
    }
}
