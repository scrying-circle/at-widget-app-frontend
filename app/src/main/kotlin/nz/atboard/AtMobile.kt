package nz.atboard

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Hand-off to the official app for the map. AT Mobile registers this at.govt.nz path as an App
 * Link, but has no per-stop link (checked Dec 2026), so it opens on its Live Departures screen.
 */
object AtMobile {
    private const val PACKAGE = "nz.govt.at.atmobile"
    private val liveDepartures: Uri = Uri.parse("https://at.govt.nz/bus-train-ferry/live-departures")

    /** The Live Departures link in AT Mobile, else its start screen, else the same page in a browser. */
    fun intent(ctx: Context): Intent {
        val web = Intent(Intent.ACTION_VIEW, liveDepartures)
        val app = Intent(web).setPackage(PACKAGE)
        val pm = ctx.packageManager
        return (if (app.resolveActivity(pm) != null) app else pm.getLaunchIntentForPackage(PACKAGE) ?: web)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun pendingIntent(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 1, intent(ctx), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}
