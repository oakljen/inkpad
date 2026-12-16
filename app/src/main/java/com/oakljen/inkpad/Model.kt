package com.oakljen.inkpad

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One drawn stroke, in world coordinates. Immutable: edits create a new Ink. */
class Ink(
    val x: FloatArray,
    val y: FloatArray,
    val p: FloatArray,
    val color: Int,
    val width: Float,
    val hl: Boolean,
    /** Non-null for a typed text element: anchored at (x[0], y[0]) = left baseline, `width` = font size. */
    val text: String? = null,
) {
    val n: Int get() = x.size
    val bounds: Rect

    init {
        var a = Float.MAX_VALUE
        var b = Float.MAX_VALUE
        var c = -Float.MAX_VALUE
        var d = -Float.MAX_VALUE
        for (i in x.indices) {
            if (x[i] < a) a = x[i]
            if (x[i] > c) c = x[i]
            if (y[i] < b) b = y[i]
            if (y[i] > d) d = y[i]
        }
        bounds = if (text != null) {
            TextMetrics.bounds(text, x[0], y[0], width)
        } else {
            val h = width / 2f + 1f
            Rect(a - h, b - h, c + h, d + h)
        }
    }

    class Chunk(val path: Path, val w: Float)

    /** Cached render geometry for the on-screen canvas (UI thread only). */
    val chunks: List<Chunk> by lazy(LazyThreadSafetyMode.NONE) { buildChunks() }

    /**
     * Splits the stroke into runs of roughly constant width so pressure-varying
     * pens render as a few stroked paths instead of one per segment.
     */
    fun buildChunks(): List<Chunk> {
        val out = ArrayList<Chunk>()
        if (n == 0 || text != null) return out
        if (hl) {
            val path = Path()
            path.moveTo(x[0], y[0])
            if (n == 1) path.lineTo(x[0] + 0.01f, y[0]) else for (i in 1 until n) path.lineTo(x[i], y[i])
            out += Chunk(path, width)
            return out
        }
        fun wAt(i: Int) = width * (0.35f + 0.65f * p[i])
        if (n == 1) {
            val path = Path()
            path.moveTo(x[0], y[0])
            path.lineTo(x[0] + 0.01f, y[0])
            out += Chunk(path, wAt(0))
            return out
        }
        var i = 0
        while (i < n - 1) {
            val path = Path()
            path.moveTo(x[i], y[i])
            val w0 = wAt(i)
            var sum = w0
            var cnt = 1
            var j = i
            while (j < n - 1 && j - i < 24) {
                j++
                path.lineTo(x[j], y[j])
                val wj = wAt(j)
                sum += wj
                cnt++
                if (abs(wj - w0) > 0.12f * w0) break
            }
            out += Chunk(path, sum / cnt)
            i = j
        }
        return out
    }

    fun transformed(dx: Float, dy: Float, s: Float, ox: Float, oy: Float): Ink {
        val nx = FloatArray(n) { ox + (x[it] - ox) * s + dx }
        val ny = FloatArray(n) { oy + (y[it] - oy) * s + dy }
        return Ink(nx, ny, p, color, width * s, hl, text)
    }

    /** True if the eraser segment a-b (radius r) touches this stroke. */
    fun hitsSegment(ax: Float, ay: Float, bx: Float, by: Float, r: Float): Boolean {
        val rr = r + width / 2f
        if (bounds.right < min(ax, bx) - rr || bounds.left > max(ax, bx) + rr ||
            bounds.bottom < min(ay, by) - rr || bounds.top > max(ay, by) + rr
        ) return false
        if (text != null) return true // text is erased as a whole when the eraser reaches its box
        if (n == 1) return distToSeg(x[0], y[0], ax, ay, bx, by) <= rr
        for (i in 0 until n - 1) {
            if (segSegDist(x[i], y[i], x[i + 1], y[i + 1], ax, ay, bx, by) <= rr) return true
        }
        return false
    }

    /**
     * Removes the parts of this stroke within `r` of the eraser segment a-b and returns the
     * remaining pieces (possibly none). Long segments are subdivided first so cuts are accurate.
     */
    fun cut(ax: Float, ay: Float, bx: Float, by: Float, r: Float): List<Ink> {
        if (text != null) return emptyList()
        val rr = r + width / 2f
        val step = max(1f, rr / 3f)
        val xs = ArrayList<Float>(n * 2)
        val ys = ArrayList<Float>(n * 2)
        val ps = ArrayList<Float>(n * 2)
        for (i in 0 until n) {
            xs.add(x[i]); ys.add(y[i]); ps.add(p[i])
            if (i < n - 1) {
                val dist = kotlin.math.hypot(x[i + 1] - x[i], y[i + 1] - y[i])
                val k = (dist / step).toInt()
                for (j in 1..k) {
                    val t = j / (k + 1f)
                    xs.add(x[i] + (x[i + 1] - x[i]) * t)
                    ys.add(y[i] + (y[i + 1] - y[i]) * t)
                    ps.add(p[i] + (p[i + 1] - p[i]) * t)
                }
            }
        }
        val out = ArrayList<Ink>()
        var start = -1
        fun flush(endExclusive: Int) {
            if (start >= 0 && endExclusive - start >= 2) {
                out += Ink(
                    FloatArray(endExclusive - start) { xs[start + it] },
                    FloatArray(endExclusive - start) { ys[start + it] },
                    FloatArray(endExclusive - start) { ps[start + it] },
                    color, width, hl,
                )
            }
            start = -1
        }
        for (i in xs.indices) {
            val keep = distToSeg(xs[i], ys[i], ax, ay, bx, by) > rr
            if (keep) { if (start < 0) start = i } else flush(i)
        }
        flush(xs.size)
        return out
    }
}

private fun orient(px: Float, py: Float, qx: Float, qy: Float, rx: Float, ry: Float) =
    (qx - px) * (ry - py) - (qy - py) * (rx - px)

/** Shortest distance between segments a-b and c-d (0 if they cross). */
fun segSegDist(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float): Float {
    val o1 = orient(ax, ay, bx, by, cx, cy)
    val o2 = orient(ax, ay, bx, by, dx, dy)
    val o3 = orient(cx, cy, dx, dy, ax, ay)
    val o4 = orient(cx, cy, dx, dy, bx, by)
    if (o1 * o2 < 0f && o3 * o4 < 0f) return 0f
    return min(
        min(distToSeg(ax, ay, cx, cy, dx, dy), distToSeg(bx, by, cx, cy, dx, dy)),
        min(distToSeg(cx, cy, ax, ay, bx, by), distToSeg(dx, dy, ax, ay, bx, by)),
    )
}

fun distToSeg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = bx - ax
    val dy = by - ay
    val l2 = dx * dx + dy * dy
    var t = if (l2 == 0f) 0f else ((px - ax) * dx + (py - ay) * dy) / l2
    t = t.coerceIn(0f, 1f)
    val cx = ax + t * dx
    val cy = ay + t * dy
    val ex = px - cx
    val ey = py - cy
    return kotlin.math.sqrt(ex * ex + ey * ey)
}

fun unionBounds(inks: Collection<Ink>): Rect? {
    var r: Rect? = null
    for (i in inks) {
        val b = i.bounds
        r = if (r == null) b else Rect(min(r.left, b.left), min(r.top, b.top), max(r.right, b.right), max(r.bottom, b.bottom))
    }
    return r
}

class Page(
    strokes: List<Ink> = emptyList(),
    pattern: Int = PATTERN_LINED,
    paper: Int = 0,
    dateMs: Long = 0L,
) {
    var strokes by mutableStateOf(strokes)
        private set
    var pattern by mutableIntStateOf(pattern)
    var paper by mutableIntStateOf(paper)
    /** When the page was dated, shown in its top-right corner; 0 = no date. New pages after a dated page get dated too. */
    var dateMs by mutableLongStateOf(dateMs)
    var panX by mutableFloatStateOf(0f)
    var panY by mutableFloatStateOf(0f)
    var zoom by mutableFloatStateOf(1f)

    /** False until the first layout has placed the page (fit-to-width for sheets). Not persisted. */
    var viewInit = false

    /** Set by the owning Notebook; fires on any persistent change. */
    var onChange: (() -> Unit)? = null

    private val undoStack = ArrayList<List<Ink>>()
    private val redoStack = ArrayList<List<Ink>>()
    private var historyTick by mutableIntStateOf(0)

    val canUndo: Boolean get() { historyTick; return undoStack.isNotEmpty() }
    val canRedo: Boolean get() { historyTick; return redoStack.isNotEmpty() }

    fun commit(new: List<Ink>) {
        undoStack.add(strokes)
        if (undoStack.size > 100) undoStack.removeAt(0)
        redoStack.clear()
        strokes = new
        historyTick++
        onChange?.invoke()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.add(strokes)
        strokes = undoStack.removeAt(undoStack.lastIndex)
        historyTick++
        onChange?.invoke()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(strokes)
        strokes = redoStack.removeAt(redoStack.lastIndex)
        historyTick++
        onChange?.invoke()
    }

    fun touchStyle() { onChange?.invoke() }

    fun resetView() { panX = 0f; panY = 0f; zoom = 1f }

    companion object {
        const val PATTERN_BLANK = 0
        const val PATTERN_LINED = 1
        const val PATTERN_GRID = 2
        const val PATTERN_DOTS = 3
        const val PATTERN_CORNELL = 4
        const val PATTERN_TODO = 5
        const val PATTERN_MUSIC = 6
        const val PATTERN_ISO = 7
    }
}

const val FORMAT_INFINITE = 0
const val FORMAT_A4_PORTRAIT = 1
const val FORMAT_A4_LANDSCAPE = 2
const val FORMAT_SCREEN = 3
val FORMAT_NAMES = listOf("Infinite", "A4 portrait", "A4 landscape", "This tablet")

/**
 * The page size that matches a screen, in world units (1 unit = 1/96 inch): the screen's physical size,
 * in the screen's current orientation.
 */
fun screenSheet(widthPx: Int, heightPx: Int, xdpi: Float, ydpi: Float): Rect {
    val w = widthPx / xdpi.coerceAtLeast(1f) * 96f
    val h = heightPx / ydpi.coerceAtLeast(1f) * 96f
    return Rect(0f, 0f, w.coerceAtLeast(100f), h.coerceAtLeast(100f))
}

/** A4 in CSS pixels (96 dpi): 1 world unit = 1/96 inch, so A4 is 794 x 1123 units. */
fun sheetFor(format: Int): Rect? = when (format) {
    FORMAT_A4_PORTRAIT -> Rect(0f, 0f, 794f, 1123f)
    FORMAT_A4_LANDSCAPE -> Rect(0f, 0f, 1123f, 794f)
    FORMAT_SCREEN -> Scale.screen
    else -> null
}

val COVER_COLORS = intArrayOf(
    0xFF3F51B5.toInt(), 0xFF00796B.toInt(), 0xFFC62828.toInt(), 0xFFEF6C00.toInt(),
    0xFF558B2F.toInt(), 0xFF6A1B9A.toInt(), 0xFF37474F.toInt(), 0xFFAD1457.toInt(),
)

/**
 * A notebook's library choices: how its cover looks, whether it is pinned, and its shelf.
 * [colorAuto] means its colour comes from its name (when that setting is on) instead of the colour field.
 */
data class NotebookProps(
    val colorAuto: Boolean = false,
    val pattern: String = PATTERN_AUTO,
    val band: Boolean = true,
    val pinned: Boolean = false,
    val shelf: String = "",
) {
    /** Stored as "key=value" lines; readers ignore keys they don't know, so more can be added later. */
    fun encode(): String = buildString {
        append("color=").append(if (colorAuto) "auto" else "picked").append('\n')
        append("pattern=").append(pattern).append('\n')
        append("band=").append(if (band) 1 else 0).append('\n')
        append("pinned=").append(if (pinned) 1 else 0).append('\n')
        if (shelf.isNotEmpty()) append("shelf=").append(shelf).append('\n')
    }

    companion object {
        fun decode(s: String): NotebookProps {
            var p = NotebookProps()
            for (line in s.split('\n')) {
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val v = line.substring(eq + 1)
                p = when (line.substring(0, eq)) {
                    "color" -> p.copy(colorAuto = v == "auto")
                    "pattern" -> p.copy(pattern = cleanPattern(v))
                    "band" -> p.copy(band = v != "0")
                    "pinned" -> p.copy(pinned = v == "1")
                    "shelf" -> p.copy(shelf = cleanShelfName(v))
                    else -> p
                }
            }
            return p
        }

        /** For files from before these choices existed: a cover still on the old default colour takes its colour from its name. */
        fun legacy(color: Int) = NotebookProps(colorAuto = color == COVER_COLORS[0])
    }
}

/** A pattern choice that this version knows; anything else (say, from a newer version) means automatic. */
fun cleanPattern(s: String): String = if (s == PATTERN_AUTO || s == PATTERN_NONE || patternById(s) != null) s else PATTERN_AUTO

/** Shelf names are one short line. */
fun cleanShelfName(s: String): String = s.replace(Regex("\\p{Cntrl}"), " ").trim().take(40)

/** True when `nowMs` falls on a later calendar day than `previousMs` in `zone`. */
fun isNewCalendarDay(previousMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    if (previousMs <= 0L || nowMs <= previousMs) return false
    val prevDay = Instant.ofEpochMilli(previousMs).atZone(zone).toLocalDate()
    val nowDay = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return nowDay.isAfter(prevDay)
}

class Notebook {
    val pages = mutableStateListOf<Page>()
    var current by mutableIntStateOf(0)
    var rev by mutableIntStateOf(0)

    var id: String = ""
    /** Cover symbol, as stored text (see CoverIcon.kt); empty for none. Lives in a footer of the .inkpad file. */
    var cover: String = ""
    /** Cover style, pin and shelf (see NotebookProps). */
    var props: NotebookProps = NotebookProps()
    var title by mutableStateOf("Notebook")
    var color by mutableIntStateOf(COVER_COLORS[0])
    var format by mutableIntStateOf(FORMAT_SCREEN)
    var createdAt: Long = System.currentTimeMillis()
    var modifiedAt: Long = createdAt

    fun sheet(): Rect? = sheetFor(format)

    fun touch() { touchAt(System.currentTimeMillis()) }

    private fun touchAt(nowMs: Long) { rev++; modifiedAt = nowMs }

    /**
     * When opened on a later calendar day than [modifiedAt], ensures the notebook lands on a fresh
     * empty page (without creating duplicate blank pages or mass-creating pages for missed days).
     * Returns true if the current page changed or a new page was added.
     */
    fun openFreshPageIfNewDay(
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (pages.isEmpty()) return false
        if (!isNewCalendarDay(modifiedAt, nowMs, zone)) return false
        val cur = pages[current]
        if (cur.strokes.isEmpty()) {
            // Still on an unused page: keep it, but its date should say today.
            if (cur.dateMs != 0L) { cur.dateMs = nowMs; touchAt(nowMs) }
            return false
        }
        val last = pages.last()
        if (last.strokes.isEmpty()) {
            if (last.dateMs != 0L) last.dateMs = nowMs
            current = pages.lastIndex
            touchAt(nowMs)
            return true
        }
        addAt(pages.size, Page(pattern = last.pattern, paper = last.paper, dateMs = if (last.dateMs != 0L) nowMs else 0L))
        current = pages.lastIndex
        touchAt(nowMs)
        return true
    }

    private fun adopt(p: Page): Page { p.onChange = ::touch; return p }

    fun addAt(index: Int, p: Page) { pages.add(index, adopt(p)) }

    fun addPageAfterCurrent() {
        val cur = pages[current]
        val date = if (cur.dateMs != 0L) System.currentTimeMillis() else 0L
        addAt(current + 1, Page(pattern = cur.pattern, paper = cur.paper, dateMs = date))
        current++
        touch()
    }

    fun duplicateCurrent() {
        val c = pages[current]
        val np = Page(c.strokes, c.pattern, c.paper, c.dateMs)
        np.panX = c.panX; np.panY = c.panY; np.zoom = c.zoom; np.viewInit = c.viewInit
        addAt(current + 1, np)
        current++
        touch()
    }

    fun deleteCurrent() {
        if (pages.size == 1) {
            val p0 = pages[0]
            pages[0] = adopt(Page(pattern = p0.pattern, paper = p0.paper, dateMs = if (p0.dateMs != 0L) System.currentTimeMillis() else 0L))
        } else {
            pages.removeAt(current)
            current = current.coerceAtMost(pages.lastIndex)
        }
        touch()
    }

    fun moveCurrent(delta: Int) {
        val j = current + delta
        if (j !in pages.indices) return
        pages.add(j, pages.removeAt(current))
        current = j
        touch()
    }

    companion object {
        fun blank(
            title: String = "Notebook",
            color: Int = COVER_COLORS[0],
            format: Int = FORMAT_SCREEN,
            pattern: Int = Page.PATTERN_LINED,
            paper: Int = 0,
        ): Notebook = Notebook().also {
            it.title = title; it.color = color; it.format = format
            it.addAt(0, Page(pattern = pattern, paper = paper))
        }
    }
}
