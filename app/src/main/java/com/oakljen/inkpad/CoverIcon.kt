package com.oakljen.inkpad

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.RandomAccessFile
import java.text.BreakIterator

// ---- What a notebook cover can show (pure logic, unit-tested) ----

/** One drawable piece of a custom icon: SVG path data (already reduced to a path) and whether it is outlined or filled. */
class SvgShape(val d: String, val stroke: Boolean)

/** A custom one-colour icon reduced from an SVG file: its view box and its shapes. Nothing else of the file is kept. */
class SvgIcon(val vx: Float, val vy: Float, val vw: Float, val vh: Float, val shapes: List<SvgShape>)

sealed class CoverIcon {
    object None : CoverIcon()
    class Builtin(val name: String) : CoverIcon()
    class Symbol(val text: String) : CoverIcon()
    class Svg(val icon: SvgIcon) : CoverIcon()
}

/** The built-in symbols: 24x24 outline paths, drawn like the app's other icons. */
val BUILTIN_SYMBOLS: Map<String, String> = linkedMapOf(
    "star" to "M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1L3.2 9.5l6.1-.9z",
    "heart" to "M12 20s-7-4.5-7-10a4 4 0 0 1 7-2.5A4 4 0 0 1 19 10c0 5.5-7 10-7 10z",
    "bolt" to "M13 3L5 13h6l-1 8 8-10h-6z",
    "flag" to "M6 21V4 M6 5h11l-2 4 2 4H6",
    "bookmark" to "M7 4h10v17l-5-4-5 4z",
    "home" to "M4 11l8-7 8 7 M6 10v10h12V10 M10 20v-6h4v6",
    "sun" to "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z M12 2v3 M12 19v3 M2 12h3 M19 12h3 M5 5l2 2 M17 17l2 2 M19 5l-2 2 M7 17l-2 2",
    "moon" to "M20 14A8 8 0 1 1 10 4a6.5 6.5 0 0 0 10 10z",
    "music" to "M9 18V5l11-2v13 M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0z M20 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z",
    "check" to "M5 12l5 5 9-10",
    "flask" to "M9 3h6 M10 3v6l-5 9a2 2 0 0 0 2 3h10a2 2 0 0 0 2-3l-5-9V3",
    "leaf" to "M5 19c0-9 5-14 15-14 0 10-5 15-14 15 M5 19l8-8",
    "pen" to "M15 5l4 4L8 20l-4.5 1L4 16.5z M13 7l4 4",
    "book" to "M5 4h12a2 2 0 0 1 2 2v14H7a2 2 0 0 1-2-2z M9 4v16 M12 8h4",
)

const val SVG_MAX_BYTES = 200 * 1024
const val SVG_MAX_SHAPES = 200
const val SVG_MAX_PATH_CHARS = 60_000
const val SVG_UNSUPPORTED_MESSAGE = "This SVG uses features Inkpad can't draw yet: use a simple one-colour icon"

/** Stored text for a cover icon. Empty means none. */
fun CoverIcon.encode(): String = when (this) {
    is CoverIcon.None -> ""
    is CoverIcon.Builtin -> "b:$name"
    is CoverIcon.Symbol -> "t:$text"
    is CoverIcon.Svg -> "svg:${icon.vx} ${icon.vy} ${icon.vw} ${icon.vh}\n" +
        icon.shapes.joinToString("\n") { (if (it.stroke) "S|" else "F|") + it.d }
}

/** Reads stored text back. Anything unrecognised (or tampered with) becomes None. */
fun decodeCoverIcon(s: String?): CoverIcon {
    if (s.isNullOrEmpty()) return CoverIcon.None
    return when {
        s.startsWith("b:") -> s.substring(2).takeIf { it in BUILTIN_SYMBOLS }?.let { CoverIcon.Builtin(it) } ?: CoverIcon.None
        s.startsWith("t:") -> coverSymbolFromInput(s.substring(2))?.let { CoverIcon.Symbol(it) } ?: CoverIcon.None
        s.startsWith("svg:") -> {
            val lines = s.substring(4).split('\n')
            val vb = lines.firstOrNull()?.split(' ')?.mapNotNull { it.toFloatOrNull() }
            if (vb == null || vb.size != 4 || vb[2] <= 0f || vb[3] <= 0f) return CoverIcon.None
            val shapes = lines.drop(1).mapNotNull { l ->
                val d = l.drop(2)
                if ((l.startsWith("F|") || l.startsWith("S|")) && pathDataOk(d)) SvgShape(d, l.startsWith("S|")) else null
            }
            if (shapes.isEmpty()) CoverIcon.None else CoverIcon.Svg(SvgIcon(vb[0], vb[1], vb[2], vb[3], shapes))
        }
        else -> CoverIcon.None
    }
}

/** One emoji or character, trimmed; null when empty, a control character, or more than one visible character. */
fun coverSymbolFromInput(input: String): String? {
    val s = input.trim()
    if (s.isEmpty() || s.length > 16 || s.any { it.isISOControl() }) return null
    val it = BreakIterator.getCharacterInstance()
    it.setText(s)
    it.first()
    val firstEnd = it.next()
    // A multi-part emoji (skin tone, flag, joined faces) may be several code points but must be one character on screen.
    // Older Java versions split some of them, so also accept a single run of emoji-ish code points.
    if (firstEnd == s.length) return s
    val cps = s.codePoints().toArray()
    val joined = cps.all { cp -> cp == 0x200D || cp == 0xFE0F || cp in 0x1F3FB..0x1F3FF || cp in 0x1F1E6..0x1F1FF || cp >= 0x2190 && !Character.isLetterOrDigit(cp) }
    val ok = joined && cps.count { it != 0x200D && it != 0xFE0F && it !in 0x1F3FB..0x1F3FF } <= 6 && cps.count { it in 0x1F1E6..0x1F1FF } in intArrayOf(0, 2)
    return if (ok) s else null
}

private val PATH_OK = Regex("[MmLlHhVvCcSsQqTtAaZz0-9eE.,\\s+\\-]*")

/** Path data may only contain path commands, numbers and separators. */
fun pathDataOk(d: String) = d.isNotBlank() && d.length <= SVG_MAX_PATH_CHARS && PATH_OK.matches(d)

sealed class SvgImport {
    class Ok(val icon: SvgIcon) : SvgImport()
    object TooBig : SvgImport()
    object Unsupported : SvgImport()
}

/** Reads an SVG file's bytes. Only the file's shapes are kept; nothing in it is run or loaded. */
fun importSvg(bytes: ByteArray): SvgImport {
    if (bytes.size > SVG_MAX_BYTES) return SvgImport.TooBig
    val icon = parseSvgIcon(bytes.toString(Charsets.UTF_8)) ?: return SvgImport.Unsupported
    return SvgImport.Ok(icon)
}

private val ATTR = Regex("([A-Za-z_:][-A-Za-z0-9_:.]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")
private val TAG = Regex("<(svg|path|rect|circle|ellipse|line|polyline|polygon)(?=[\\s/>])([^>]*)>", RegexOption.IGNORE_CASE)

private fun attrs(s: String): Map<String, String> =
    ATTR.findAll(s).associate { it.groupValues[1].lowercase() to (it.groups[2]?.value ?: it.groups[3]?.value ?: "") }

private fun num(s: String?): Float? {
    val t = s?.trim()?.removeSuffix("px") ?: return null
    if (t.endsWith("%")) return null
    return t.toFloatOrNull()?.takeIf { it.isFinite() }
}

private fun f(v: Float): String = if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()

/**
 * Reduces an SVG to its drawable shapes: <path d>, <rect>, <circle>, <ellipse>, <line>, <polyline>, <polygon>, plus the
 * viewBox. Text, images, gradients, styles, scripts, <use>, transforms and external references are ignored.
 * Null when nothing drawable is found.
 */
fun parseSvgIcon(text: String): SvgIcon? {
    var vx = 0f; var vy = 0f; var vw = 24f; var vh = 24f
    var rootFill: String? = null
    var rootStroke: String? = null
    var haveRoot = false
    val shapes = ArrayList<SvgShape>()
    for (m in TAG.findAll(text)) {
        val name = m.groupValues[1].lowercase()
        val a = attrs(m.groupValues[2])
        if (name == "svg") {
            if (haveRoot) continue
            haveRoot = true
            val vb = a["viewbox"]?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }
            if (vb != null && vb.size == 4 && vb[2] > 0f && vb[3] > 0f) { vx = vb[0]; vy = vb[1]; vw = vb[2]; vh = vb[3] }
            else {
                val w = num(a["width"]); val h = num(a["height"])
                if (w != null && h != null && w > 0f && h > 0f) { vw = w; vh = h }
            }
            rootFill = a["fill"]; rootStroke = a["stroke"]
            continue
        }
        if (shapes.size >= SVG_MAX_SHAPES) break
        val fill = a["fill"] ?: rootFill
        val stroke = a["stroke"] ?: rootStroke
        val d: String? = when (name) {
            "path" -> a["d"]?.takeIf { pathDataOk(it) }?.trim()
            "rect" -> {
                val w = num(a["width"]); val h = num(a["height"])
                if (w == null || h == null || w <= 0f || h <= 0f) null
                else { val x = num(a["x"]) ?: 0f; val y = num(a["y"]) ?: 0f; "M${f(x)} ${f(y)}h${f(w)}v${f(h)}h${f(-w)}z" }
            }
            "circle" -> {
                val cx = num(a["cx"]) ?: 0f; val cy = num(a["cy"]) ?: 0f; val r = num(a["r"])
                if (r == null || r <= 0f) null else ellipse(cx, cy, r, r)
            }
            "ellipse" -> {
                val cx = num(a["cx"]) ?: 0f; val cy = num(a["cy"]) ?: 0f; val rx = num(a["rx"]); val ry = num(a["ry"])
                if (rx == null || ry == null || rx <= 0f || ry <= 0f) null else ellipse(cx, cy, rx, ry)
            }
            "line" -> {
                val x1 = num(a["x1"]) ?: 0f; val y1 = num(a["y1"]) ?: 0f; val x2 = num(a["x2"]); val y2 = num(a["y2"])
                if (x2 == null || y2 == null) null else "M${f(x1)} ${f(y1)}L${f(x2)} ${f(y2)}"
            }
            else -> { // polyline, polygon
                val pts = a["points"]?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }
                if (pts == null || pts.size < 4 || pts.size % 2 != 0) null
                else pts.chunked(2).mapIndexed { i, p -> (if (i == 0) "M" else "L") + "${f(p[0])} ${f(p[1])}" }
                    .joinToString("") + (if (name == "polygon") "z" else "")
            }
        }
        if (d == null) continue
        val asStroke = name == "line" || (fill == "none" && stroke != null && stroke != "none")
        if (!asStroke && fill == "none") continue // invisible
        shapes += SvgShape(d, asStroke)
    }
    return if (shapes.isEmpty()) null else SvgIcon(vx, vy, vw, vh, shapes)
}

private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float): String =
    "M${f(cx - rx)} ${f(cy)}a${f(rx)} ${f(ry)} 0 1 0 ${f(2 * rx)} 0a${f(rx)} ${f(ry)} 0 1 0 ${f(-2 * rx)} 0z"

// ---- Where the choice is kept: a footer after the notebook's pages in its .inkpad file ----
// Older versions of the app stop reading after the last page, so they ignore it. Because it is inside the file,
// backups and restores carry it with them. Layout: [UTF-8 text][int length][int magic].

private const val FOOTER_MAGIC = 0x434F5652 // "COVR"
private const val FOOTER_MAX = SVG_MAX_BYTES

fun coverFooterBytes(cover: String): ByteArray {
    if (cover.isEmpty()) return ByteArray(0)
    val b = cover.toByteArray(Charsets.UTF_8)
    if (b.size > FOOTER_MAX) return ByteArray(0)
    val out = ByteArrayOutputStream()
    out.write(b)
    DataOutputStream(out).apply { writeInt(b.size); writeInt(FOOTER_MAGIC); flush() }
    return out.toByteArray()
}

/** The cover text at the end of a notebook file's bytes, or empty. */
fun coverFromBytes(bytes: ByteArray): String {
    if (bytes.size < 8) return ""
    fun int(at: Int) = (bytes[at].toInt() and 0xFF shl 24) or (bytes[at + 1].toInt() and 0xFF shl 16) or
        (bytes[at + 2].toInt() and 0xFF shl 8) or (bytes[at + 3].toInt() and 0xFF)
    if (int(bytes.size - 4) != FOOTER_MAGIC) return ""
    val len = int(bytes.size - 8)
    if (len < 0 || len > FOOTER_MAX || len > bytes.size - 8) return ""
    return String(bytes, bytes.size - 8 - len, len, Charsets.UTF_8)
}

/** Reads just the end of a notebook file (cheap, so the library can show covers). */
fun readCoverFromFile(file: java.io.File): String = try {
    RandomAccessFile(file, "r").use { raf ->
        val n = raf.length()
        if (n < 8) "" else {
            raf.seek(n - 8)
            val tail = ByteArray(8); raf.readFully(tail)
            val len = ((tail[0].toInt() and 0xFF) shl 24) or ((tail[1].toInt() and 0xFF) shl 16) or ((tail[2].toInt() and 0xFF) shl 8) or (tail[3].toInt() and 0xFF)
            val magic = ((tail[4].toInt() and 0xFF) shl 24) or ((tail[5].toInt() and 0xFF) shl 16) or ((tail[6].toInt() and 0xFF) shl 8) or (tail[7].toInt() and 0xFF)
            if (magic != FOOTER_MAGIC || len < 0 || len > FOOTER_MAX || len > n - 8) "" else {
                raf.seek(n - 8 - len)
                val b = ByteArray(len); raf.readFully(b); String(b, Charsets.UTF_8)
            }
        }
    }
} catch (e: Exception) { "" }

/** Bumps when a cover symbol changes, so the library redraws its covers. */
object CoverIcons {
    var rev by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    fun changed() { rev++ }
}
