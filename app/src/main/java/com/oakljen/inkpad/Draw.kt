package com.oakljen.inkpad

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.ceil
import kotlin.math.floor

val PAPERS = intArrayOf(0xFFFFFFFF.toInt(), 0xFFFBF6E9.toInt(), 0xFF1F2124.toInt())
val PAPER_NAMES = listOf("White", "Cream", "Dark")
val PATTERN_NAMES = listOf("Blank", "Lined", "Grid", "Dots", "Cornell", "To-do", "Music", "Isometric")

/** Ruling spacing in world units (1 unit = 1/96 in), so 32 = 8.5 mm, like college-ruled paper. */
const val GRID = 32f

/** Screen px per world unit at "100%" (real paper size). Set from the display's physical DPI at startup. */
object Scale {
    var z100 = 1f
    /** The page size that fits this tablet's screen (set at start-up). */
    var screen = androidx.compose.ui.geometry.Rect(0f, 0f, 1280f, 800f)
}

fun paperColor(paper: Int) = Color(PAPERS[paper.coerceIn(0, PAPERS.lastIndex)])

/** Draws paper + ruling over the visible world rect `vis`. `zoom` is the effective scale (px per world unit). */
fun DrawScope.drawPaper(paper: Int, pattern: Int, vis: Rect, zoom: Float, fill: Boolean = true) {
    if (fill) drawRect(paperColor(paper), vis.topLeft, vis.size)
    if (pattern == Page.PATTERN_BLANK) return
    val minPx = if (pattern == Page.PATTERN_DOTS) 12f else 7f
    if (GRID * zoom < minPx) return
    val dark = paper == 2
    val lc = if (dark) Color(0x33FFFFFF) else Color(0x4D5070A0)
    val strong = if (dark) Color(0x99E57373) else Color(0x99D9534F)
    val sw = 1.2f / zoom
    val x0 = ceil(vis.left / GRID) * GRID
    val y0 = ceil(vis.top / GRID) * GRID

    fun hLines() {
        var y = y0
        while (y <= vis.bottom) { drawLine(lc, Offset(vis.left, y), Offset(vis.right, y), sw); y += GRID }
    }
    fun vLines() {
        var x = x0
        while (x <= vis.right) { drawLine(lc, Offset(x, vis.top), Offset(x, vis.bottom), sw); x += GRID }
    }

    when (pattern) {
        Page.PATTERN_LINED -> hLines()
        Page.PATTERN_GRID -> { hLines(); vLines() }
        Page.PATTERN_DOTS -> {
            val pts = ArrayList<Offset>()
            var y = y0
            while (y <= vis.bottom) {
                var x = x0
                while (x <= vis.right) { pts.add(Offset(x, y)); x += GRID }
                y += GRID
            }
            val dc = if (dark) Color(0x88FFFFFF) else Color(0x88506080)
            drawPoints(pts, PointMode.Points, dc, strokeWidth = 2.4f / zoom, cap = StrokeCap.Round)
        }
        Page.PATTERN_CORNELL -> {
            hLines()
            drawLine(strong, Offset(GRID * 5, vis.top), Offset(GRID * 5, vis.bottom), sw * 1.8f)
            drawLine(strong, Offset(vis.left, GRID * 3), Offset(vis.right, GRID * 3), sw * 1.8f)
        }
        Page.PATTERN_TODO -> {
            hLines()
            var y = y0
            while (y <= vis.bottom + GRID) {
                drawRect(
                    strong, Offset(GRID, y - GRID + 8f), androidx.compose.ui.geometry.Size(16f, 16f),
                    style = Stroke(sw * 1.5f, join = StrokeJoin.Round),
                )
                y += GRID
            }
        }
        Page.PATTERN_MUSIC -> {
            val sp = GRID / 3f
            val per = GRID * 3.5f
            var b = floor(vis.top / per) * per - per
            while (b <= vis.bottom) {
                for (k in 0..4) {
                    val y = b + 40f + k * sp
                    drawLine(lc, Offset(vis.left, y), Offset(vis.right, y), sw * 1.2f)
                }
                b += per
            }
        }
        Page.PATTERN_ISO -> {
            val t = 0.57735f
            val d = GRID
            val l = 2f * d * t
            var x = x0
            while (x <= vis.right) { drawLine(lc, Offset(x, vis.top), Offset(x, vis.bottom), sw); x += d }
            val kUp0 = floor((vis.top - t * vis.right) / l).toInt()
            val kUp1 = ceil((vis.bottom - t * vis.left) / l).toInt()
            for (k in kUp0..kUp1) {
                drawLine(lc, Offset(vis.left, t * vis.left + k * l), Offset(vis.right, t * vis.right + k * l), sw)
            }
            val kDn0 = floor((vis.top + t * vis.left) / l).toInt()
            val kDn1 = ceil((vis.bottom + t * vis.right) / l).toInt()
            for (k in kDn0..kDn1) {
                drawLine(lc, Offset(vis.left, -t * vis.left + k * l), Offset(vis.right, -t * vis.right + k * l), sw)
            }
        }
    }
}

/** App-wide choice of how page dates read: long ("Tuesday, 8 December 2026") or short ("8/12/26"). */
object DateStyle {
    private const val PREFS = "page_date"
    var short by androidx.compose.runtime.mutableStateOf(false)
        private set

    fun load(ctx: android.content.Context) {
        short = ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean("short", false)
    }

    fun setShort(ctx: android.content.Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean("short", on).apply()
        short = on
    }
}

/** A page's date as shown in its corner, in the chosen [DateStyle] (follows the device's language). */
fun formatPageDate(ms: Long, short: Boolean = DateStyle.short): String {
    lastDate.let { if (it.first == ms && it.second == short) return it.third } // drawn every frame: reuse the last one
    val style = if (short) java.text.DateFormat.SHORT else java.text.DateFormat.FULL
    return java.text.DateFormat.getDateInstance(style).format(java.util.Date(ms)).also { lastDate = Triple(ms, short, it) }
}

@Volatile private var lastDate: Triple<Long, Boolean, String> = Triple(0L, false, "")

/** Draws the page date right-aligned in the top margin of the sheet, sitting just above the first rule. */
fun DrawScope.drawPageDate(dateMs: Long, paper: Int, sheet: Rect) {
    if (dateMs == 0L) return
    val color = if (paper == 2) 0xB3FFFFFF.toInt() else 0xFF5F6368.toInt()
    drawIntoCanvas { c ->
        val paint = TextMetrics.paint(color, 17f).apply { textAlign = android.graphics.Paint.Align.RIGHT }
        c.nativeCanvas.drawText(formatPageDate(dateMs), sheet.right - 24f, sheet.top + GRID - 8f, paint)
    }
}

/** Text-element measuring and painting (typed text produced by handwriting conversion). */
object TextMetrics {
    const val LINE = 1.25f

    fun paint(color: Int, size: Float): android.graphics.Paint =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            typeface = android.graphics.Typeface.SANS_SERIF
        }

    fun bounds(text: String, x: Float, y: Float, size: Float): androidx.compose.ui.geometry.Rect {
        val p = paint(0, size)
        val lines = text.split('\n')
        val w = lines.maxOf { p.measureText(it) }
        return androidx.compose.ui.geometry.Rect(
            x - 1f, y - size, x + w + 1f, y + (lines.size - 1) * size * LINE + size * 0.35f,
        )
    }
}

fun DrawScope.drawInk(ink: Ink, chunks: List<Ink.Chunk> = ink.chunks) {
    val t = ink.text
    if (t != null) {
        drawIntoCanvas { c ->
            val paint = TextMetrics.paint(ink.color, ink.width)
            t.split('\n').forEachIndexed { i, line ->
                c.nativeCanvas.drawText(line, ink.x[0], ink.y[0] + i * ink.width * TextMetrics.LINE, paint)
            }
        }
        return
    }
    val base = Color(ink.color)
    val col = if (ink.hl) base.copy(alpha = 0.38f) else base
    val cap = if (ink.hl) StrokeCap.Square else StrokeCap.Round
    for (c in chunks) {
        drawPath(c.path, col, style = Stroke(width = c.w, cap = cap, join = StrokeJoin.Round))
    }
}

/** Even-odd point in polygon. */
fun pointInPoly(px: Float, py: Float, poly: List<Offset>): Boolean {
    var inside = false
    var j = poly.size - 1
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[j]
        if ((a.y > py) != (b.y > py) && px < (b.x - a.x) * (py - a.y) / (b.y - a.y) + a.x) inside = !inside
        j = i
    }
    return inside
}
