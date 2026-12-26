package nz.atboard

import android.content.Context
import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import nz.atboard.core.*

/** Draws a [BoardModel] like AT's current LCD stop signs. */
object BoardRenderer {
    private const val BG = 0xFF1B2632.toInt()
    private const val BAR = 0xFF2A3A48.toInt()
    private const val LINE = 0xFF3D5162.toInt()
    private const val TEXT = 0xFFEAF6FA.toInt()
    private const val SOFT = 0xFFA9C3CF.toInt()
    private const val WARN = 0xFFFF9E8F.toInt()

    // Heights relative to a departure row.
    private const val TITLE = 0.85f
    private const val HEADER = 0.6f
    private const val FOOTER = 0.65f
    private const val CHROME = TITLE + HEADER + FOOTER

    private const val MAX_PIXELS = 1_500_000f

    @Volatile private var fonts: Pair<Typeface, Typeface>? = null
    private fun fonts(ctx: Context) = fonts ?: (ctx.resources.getFont(R.font.open_sans_semibold) to ctx.resources.getFont(R.font.open_sans_bold)).also { fonts = it }

    /** [wDp] x [hDp] is the space to fill; [scale] is the user's text size, which may cost rows. */
    fun render(ctx: Context, m: BoardModel, wDp: Float, hDp: Float, scale: Float): Bitmap {
        val density = ctx.resources.displayMetrics.density
            .coerceAtMost(kotlin.math.sqrt(MAX_PIXELS / (wDp * hDp)))
        val w = wDp * density; val h = hDp * density
        val bmp = Bitmap.createBitmap(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val (semi, bold) = fonts(ctx)
        fun paint(face: Typeface, size: Float, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
            .apply { typeface = face; textSize = size; this.color = color }

        // Everything fits at scale 1. Larger text goes mostly to the departures (k = bars, u = rows), up
        // to where a destination still has room beside the route and time; fewer rows then show.
        val base = minOf(h / (m.maxRows + CHROME), w * 0.1f)
        val k = (base * scale.coerceAtMost(1.25f)).coerceAtMost(h / (1 + CHROME))
        val rowsTop = k * (TITLE + HEADER); val footTop = h - k * FOOTER
        val u = (base * scale).coerceAtMost(maxOf(base, w * 0.14f)).coerceAtMost(footTop - rowsTop)
        val shown = ((footTop - rowsTop) / u + 0.01f).toInt().coerceIn(1, m.maxRows)
        val slot = (footTop - rowsTop) / shown
        val pad = k * 0.35f; val gap = u * 0.3f
        val right = w - pad

        val c = Canvas(bmp); c.drawColor(BG)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fun bar(top: Float, bottom: Float) { fill.color = BAR; c.drawRect(0f, top, w, bottom, fill) }
        /** Vertically centred on the capitals, which is what the eye goes by. */
        fun text(s: String, x: Float, mid: Float, p: TextPaint, maxW: Float = Float.MAX_VALUE, alignRight: Boolean = false) {
            val t = if (maxW == Float.MAX_VALUE) s else TextUtils.ellipsize(s, p, maxW.coerceAtLeast(0f), TextUtils.TruncateAt.END).toString()
            c.drawText(t, if (alignRight) x - p.measureText(t) else x, mid + p.textSize * 0.357f, p)
        }

        // ---- Stop name ----
        val title = paint(bold, k * 0.52f, TEXT); val code = paint(semi, k * 0.42f, SOFT)
        val titleMid = k * TITLE / 2
        // The widget puts its X button in this corner for a temporary stop.
        val titleRight = if (m.isTemp) w - 40 * density else right
        text(m.code, titleRight, titleMid, code, alignRight = true)
        text(m.title, pad, titleMid, title, titleRight - code.measureText(m.code) - gap - pad)

        // ---- Columns ----
        val rows = m.rows.take(shown)
        val head = paint(bold, k * 0.38f, TEXT)
        val badge = paint(bold, u * 0.54f, TEXT); val dest = paint(semi, u * 0.6f, TEXT); val note = paint(semi, u * 0.36f, SOFT)
        val badgeW = badge.measureText("27W") + u * 0.5f
        val destX = pad + badgeW + gap
        fun dueText(r: BoardRow) = if (r.kind == BoardRow.Kind.CANCELLED) "Cancelled" else r.due
        fun duePaint(r: BoardRow) = if (r.kind == BoardRow.Kind.CANCELLED) paint(bold, u * 0.4f, WARN) else dest
        val destRight = { r: BoardRow -> right - duePaint(r).measureText(dueText(r)) - gap }
        // "Scheduled" is all or nothing: on only some rows, its absence would wrongly read as "live".
        val noteW = note.measureText("Scheduled") + gap
        val notes = rows.all { r ->
            r.kind != BoardRow.Kind.SCHEDULED || destX + dest.measureText(r.destination) + gap <= destRight(r) - noteW + gap
        }

        bar(k * TITLE, rowsTop)
        val headMid = k * (TITLE + HEADER / 2)
        text("Route", pad, headMid, head); text("Destination", destX, headMid, head); text("Due", right, headMid, head, alignRight = true)

        // ---- Departures ----
        rows.forEachIndexed { i, r ->
            val mid = rowsTop + slot * (i + 0.5f)
            if (i > 0) { fill.color = LINE; c.drawRect(0f, rowsTop + slot * i, w, rowsTop + slot * i + maxOf(1f, u * 0.03f), fill) }
            badge(c, r.route, RectF(pad, mid - u * 0.39f, pad + badgeW, mid + u * 0.39f), u, badge)
            val end = destRight(r)
            text(dueText(r), right, mid, duePaint(r), alignRight = true)
            val labelled = notes && r.kind == BoardRow.Kind.SCHEDULED
            if (labelled) text("Scheduled", end, mid, note, alignRight = true)
            text(r.destination, destX, mid, dest, (if (labelled) end - noteW else end) - destX)
        }
        if (rows.isEmpty()) {
            val p = paint(semi, u * 0.55f, SOFT)
            text(m.message, ((w - p.measureText(m.message)) / 2).coerceAtLeast(pad), (rowsTop + footTop) / 2, p, w - 2 * pad)
        }

        // ---- Status, and the sign's legend if there is room ----
        bar(footTop, h)
        val footMid = (footTop + h) / 2
        val foot = paint(semi, k * 0.38f, TEXT)
        val status = m.footers.firstOrNull { foot.measureText(it) <= right - pad } ?: m.footers.lastOrNull() ?: ""
        text(status, right, footMid, foot, right - pad, alignRight = true)
        val sq = k * 0.32f; val legend = listOf("Frequent services", "Frequent")
            .firstOrNull { pad + sq * 1.5f + foot.measureText(it) + gap * 2 <= right - foot.measureText(status) }
        if (legend != null && rows.any { routeStyle(it.route).fill == FREQUENT_FILL }) {
            fill.color = FREQUENT_FILL
            c.drawRoundRect(RectF(pad, footMid - sq / 2, pad + sq, footMid + sq / 2), sq * 0.2f, sq * 0.2f, fill)
            text(legend, pad + sq * 1.5f, footMid, foot)
        }
        return bmp
    }

    private fun badge(c: Canvas, route: String, box: RectF, u: Float, base: TextPaint) {
        val st = routeStyle(route); val r = u * 0.12f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (st.fill != null) { p.color = st.fill!!; c.drawRoundRect(box, r, r, p) }
        else {
            p.color = st.text; p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1.5f, u * 0.045f)
            val half = p.strokeWidth / 2
            c.drawRoundRect(RectF(box.left + half, box.top + half, box.right - half, box.bottom - half), r, r, p)
        }
        val t = TextPaint(base).apply { color = st.text }
        val room = box.width() - u * 0.24f; val wide = t.measureText(route)
        if (wide > room) t.textSize *= room / wide // e.g. "MTIA"
        c.drawText(route, box.centerX() - t.measureText(route) / 2, box.centerY() + t.textSize * 0.357f, t)
    }
}
