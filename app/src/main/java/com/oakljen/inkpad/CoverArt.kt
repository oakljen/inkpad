package com.oakljen.inkpad

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

// ---- Cover looks: a colour and a pattern from the notebook's name (pure logic, unit-tested) ----

/** Cover art is made in this 3:4 space and scaled to the cover, so a thumbnail is an exact miniature. */
const val ART_W = 300f
const val ART_H = 400f

/** Deep, cloth-like cover tones. Every one keeps white title text at a contrast of at least 4.5:1. */
val COVER_PALETTE = intArrayOf(
    0xFF1F2A3C.toInt(), // midnight
    0xFF1E3A6E.toInt(), // navy
    0xFF24519E.toInt(), // royal blue
    0xFF3F51B5.toInt(), // indigo
    0xFF3D4C5E.toInt(), // slate
    0xFF1C5D6B.toInt(), // petrol
    0xFF00796B.toInt(), // teal
    0xFF2D5A3D.toInt(), // forest
    0xFF4F6B2A.toInt(), // moss
    0xFF8A6A1E.toInt(), // bronze
    0xFF9A5A12.toInt(), // amber
    0xFFB5541C.toInt(), // burnt orange
    0xFFA3462A.toInt(), // rust
    0xFFB3261E.toInt(), // crimson
    0xFF7B1E3A.toInt(), // wine
    0xFFA3195B.toInt(), // berry
    0xFF5B2A6E.toInt(), // plum
    0xFF6B4FA0.toInt(), // violet
    0xFF4A3426.toInt(), // espresso
    0xFF33363B.toInt(), // charcoal
)

enum class CoverPattern(val id: String, val label: String) {
    TOPO("topo", "Contours"),
    MAP("map", "City map"),
    RIPSTOP("ripstop", "Ripstop"),
    CIRCUIT("circuit", "Circuit"),
    WAVES("waves", "Waves"),
    SCALES("scales", "Scales"),
    HERRINGBONE("herringbone", "Herringbone"),
    HONEYCOMB("honeycomb", "Honeycomb"),
    TERRAZZO("terrazzo", "Terrazzo"),
    NIGHT("night", "Night sky"),
    FACETS("facets", "Facets"),
    PLAID("plaid", "Plaid"),
    HALFTONE("halftone", "Halftone"),
    RIPPLES("ripples", "Ripples"),
    ZIGZAG("zigzag", "Zigzag"),
    LINEN("linen", "Linen"),
}

/** Stored pattern choices besides a pattern's own id. */
const val PATTERN_AUTO = "auto"
const val PATTERN_NONE = "none"

fun patternById(id: String): CoverPattern? = CoverPattern.entries.firstOrNull { it.id == id }

private fun fmix(x: Int): Int {
    var h = x
    h = h xor (h ushr 16); h *= 0x85EBCA6B.toInt()
    h = h xor (h ushr 13); h *= 0xC2B2AE35.toInt()
    return h xor (h ushr 16)
}

/** A well-mixed hash of a name. Case and surrounding spaces don't matter, so "Maths" and "maths " look the same. */
fun coverHash(title: String): Int {
    var h = 0x811C9DC5.toInt()
    for (b in title.trim().lowercase().toByteArray(Charsets.UTF_8)) h = (h xor (b.toInt() and 0xFF)) * 0x01000193
    return fmix(h)
}

private fun salted(h: Int, salt: Int) = fmix(h + salt * -0x61C88647)

fun nameCoverColor(title: String): Int = COVER_PALETTE[Math.floorMod(salted(coverHash(title), 1), COVER_PALETTE.size)]
fun namePattern(title: String): CoverPattern = CoverPattern.entries[Math.floorMod(salted(coverHash(title), 2), CoverPattern.entries.size)]
fun nameSeed(title: String): Int = salted(coverHash(title), 3)

/** Everything needed to draw one cover, after the notebook's choices and the app settings are applied. */
data class CoverLook(val color: Int, val pattern: CoverPattern?, val seed: Int, val band: Boolean) {
    val key: String get() = "$color|${pattern?.id}|$seed|$band"
}

/**
 * The cover a notebook shows. A colour from the name applies only when the notebook's colour wasn't picked and
 * [nameColours] is on; otherwise its own colour shows. [patterns] off shows every cover plain.
 */
fun resolveCoverLook(
    title: String, color: Int, colorAuto: Boolean, pattern: String, band: Boolean,
    nameColours: Boolean = true, patterns: Boolean = true,
): CoverLook {
    val c = if (colorAuto && nameColours) nameCoverColor(title) else color
    val p = if (!patterns || pattern == PATTERN_NONE) null else patternById(pattern) ?: namePattern(title)
    return CoverLook(c, p, nameSeed(title), band)
}

/** WCAG relative luminance of an opaque colour. */
fun luminance(color: Int): Double {
    fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4) }
    return 0.2126 * ch(color shr 16 and 0xFF) + 0.7152 * ch(color shr 8 and 0xFF) + 0.0722 * ch(color and 0xFF)
}

fun contrastWithWhite(color: Int): Double = 1.05 / (luminance(color) + 0.05)

/**
 * The base colour moved toward white (tone > 0) or black (tone < 0) by |tone|, at [alpha].
 * Tone 1 is plain white, so a light overlay is (1, 0.12); tone 0 at alpha 1 is the base itself.
 */
fun toneColor(base: Int, tone: Float, alpha: Float): Int {
    val t = abs(tone).coerceIn(0f, 1f)
    val target = if (tone >= 0f) 255 else 0
    fun mix(v: Int) = (v + (target - v) * t).roundToInt().coerceIn(0, 255)
    val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
    return (a shl 24) or (mix(base shr 16 and 0xFF) shl 16) or (mix(base shr 8 and 0xFF) shl 8) or mix(base and 0xFF)
}

// ---- Geometry ----

/**
 * One coat of a cover: shapes in one colour. [width] > 0 strokes them, 0 fills them.
 * [polys] are polylines (x, y pairs), closed when [closed]; [segs] are separate lines (x1 y1 x2 y2);
 * [circles] are (cx cy r). A layer is drawn as one shape, so where its own lines cross they don't darken.
 */
class ArtLayer(
    val tone: Float, val alpha: Float, val width: Float, val closed: Boolean,
    val polys: List<FloatArray>, val segs: FloatArray, val circles: FloatArray,
)

private class FloatBuf {
    var a = FloatArray(256); var n = 0
    fun add(v: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
    fun toArray(): FloatArray = a.copyOf(n)
}

private class LayerBuf(val tone: Float, val alpha: Float, val width: Float, val closed: Boolean) {
    val polys = ArrayList<FloatArray>()
    val segs = FloatBuf()
    val circles = FloatBuf()
    fun seg(x1: Float, y1: Float, x2: Float, y2: Float) { segs.add(x1); segs.add(y1); segs.add(x2); segs.add(y2) }
    fun poly(p: FloatArray) { if (p.size >= 4) polys += p }
    fun rect(l: Float, t: Float, r: Float, b: Float) = poly(floatArrayOf(l, t, r, t, r, b, l, b))
    fun circle(x: Float, y: Float, r: Float) { if (r > 0f) { circles.add(x); circles.add(y); circles.add(r) } }
    fun build(): ArtLayer? =
        if (polys.isEmpty() && segs.n == 0 && circles.n == 0) null
        else ArtLayer(tone, alpha, width, closed, polys, segs.toArray(), circles.toArray())
}

private class Art {
    val layers = ArrayList<ArtLayer>()
    fun stroke(tone: Float, alpha: Float, width: Float, closed: Boolean = false) = LayerBuf(tone, alpha, width, closed)
    fun fill(tone: Float, alpha: Float) = LayerBuf(tone, alpha, 0f, true)
    fun add(vararg bufs: LayerBuf) { for (b in bufs) b.build()?.let { layers += it } }
}

private fun Random.f(a: Float, b: Float) = a + nextFloat() * (b - a)
private fun Random.gauss(): Float {
    val u = nextDouble().coerceAtLeast(1e-9)
    return (sqrt(-2.0 * ln(u)) * cos(2.0 * PI * nextDouble())).toFloat()
}

private const val TAU = (2.0 * PI).toFloat()

/** Seeded 2D gradient noise, roughly -1..1. */
private class Noise(seed: Int) {
    private val perm = IntArray(512)

    init {
        val p = IntArray(256) { it }
        val r = Random(seed)
        for (i in 255 downTo 1) { val j = r.nextInt(i + 1); val t = p[i]; p[i] = p[j]; p[j] = t }
        for (i in 0 until 512) perm[i] = p[i and 255]
    }

    private fun fade(t: Float) = t * t * t * (t * (t * 6f - 15f) + 10f)
    private fun grad(h: Int, x: Float, y: Float): Float = when (h and 7) {
        0 -> x + y; 1 -> -x + y; 2 -> x - y; 3 -> -x - y
        4 -> x; 5 -> -x; 6 -> y; else -> -y
    }

    fun at(x: Float, y: Float): Float {
        val fx = floor(x); val fy = floor(y)
        val xi = fx.toInt() and 255; val yi = fy.toInt() and 255
        val xf = x - fx; val yf = y - fy
        val u = fade(xf); val v = fade(yf)
        val aa = perm[perm[xi] + yi]; val ab = perm[perm[xi] + yi + 1]
        val ba = perm[perm[xi + 1] + yi]; val bb = perm[perm[xi + 1] + yi + 1]
        val x1 = grad(aa, xf, yf) + u * (grad(ba, xf - 1f, yf) - grad(aa, xf, yf))
        val x2 = grad(ab, xf, yf - 1f) + u * (grad(bb, xf - 1f, yf - 1f) - grad(ab, xf, yf - 1f))
        return (x1 + v * (x2 - x1)) * 0.7f
    }

    fun fbm(x: Float, y: Float, octaves: Int): Float {
        var sum = 0f; var amp = 1f; var fr = 1f; var norm = 0f
        repeat(octaves) { sum += amp * at(x * fr, y * fr); norm += amp; amp *= 0.5f; fr *= 2.03f }
        return sum / norm
    }
}

/** The geometry of [pattern] in ART_W x ART_H space. The same seed always gives the same art. */
fun coverArt(pattern: CoverPattern, seed: Int): List<ArtLayer> {
    val art = Art()
    val r = Random(seed)
    when (pattern) {
        CoverPattern.TOPO -> art.topo(r, seed)
        CoverPattern.MAP -> art.map(r, seed)
        CoverPattern.RIPSTOP -> art.ripstop(r)
        CoverPattern.CIRCUIT -> art.circuit(r)
        CoverPattern.WAVES -> art.waves(r, seed)
        CoverPattern.SCALES -> art.scales(r)
        CoverPattern.HERRINGBONE -> art.herringbone(r)
        CoverPattern.HONEYCOMB -> art.honeycomb(r)
        CoverPattern.TERRAZZO -> art.terrazzo(r)
        CoverPattern.NIGHT -> art.night(r)
        CoverPattern.FACETS -> art.facets(r)
        CoverPattern.PLAID -> art.plaid(r)
        CoverPattern.HALFTONE -> art.halftone(r, seed)
        CoverPattern.RIPPLES -> art.ripples(r)
        CoverPattern.ZIGZAG -> art.zigzag(r)
        CoverPattern.LINEN -> art.linen(r)
    }
    return art.layers
}

/** What every cover has on top of its pattern: the shaded spine, and the elastic band when [band] is on. */
fun coverFrame(band: Boolean): List<ArtLayer> {
    val a = Art()
    val spine = a.fill(-1f, 0.16f).apply { rect(0f, 0f, 24f, ART_H) }
    val crease = a.stroke(-1f, 0.24f, 1.1f).apply { seg(24.5f, 0f, 24.5f, ART_H) }
    val lip = a.stroke(1f, 0.08f, 1f).apply { seg(26.3f, 0f, 26.3f, ART_H) }
    a.add(spine, crease, lip)
    if (band) {
        val shadow = a.fill(-1f, 0.22f).apply { rect(280f, 0f, 283.5f, ART_H) }
        val body = a.fill(-0.62f, 1f).apply { rect(271f, 0f, 280f, ART_H) }
        val weave = a.stroke(1f, 0.05f, 0.6f).apply { var y = 0.8f; while (y < ART_H) { seg(271f, y, 280f, y); y += 1.6f } }
        val edge = a.stroke(1f, 0.14f, 0.8f).apply { seg(271.6f, 0f, 271.6f, ART_H) }
        a.add(shadow, body, weave, edge)
    }
    return a.layers
}

// ---- The patterns ----

/** Contour lines of a warped noise field, with every fifth line a little stronger, like a survey map. */
private fun Art.topo(r: Random, seed: Int) {
    val n = Noise(seed)
    val cell = 4f
    val cols = (ART_W / cell).toInt() + 2
    val rows = (ART_H / cell).toInt() + 2
    val a = r.f(0f, TAU); val ca = cos(a); val sa = sin(a)
    val slope = r.f(0.9f, 1.7f)
    val sc = r.f(1f / 150f, 1f / 100f)
    val ox = r.f(0f, 50f); val oy = r.f(0f, 50f)
    val stride = cols + 1
    val v = FloatArray(stride * (rows + 1))
    var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
    for (j in 0..rows) for (i in 0..cols) {
        val x = i * cell - cell; val y = j * cell - cell
        val wx = x * sc + ox + 0.9f * n.at(x * sc * 0.6f + 11.3f, y * sc * 0.6f + 3.1f)
        val wy = y * sc + oy + 0.9f * n.at(x * sc * 0.6f + 5.7f, y * sc * 0.6f + 17.9f)
        val f = n.fbm(wx, wy, 3) + (x * ca + y * sa) / ART_W * slope
        v[j * stride + i] = f
        lo = min(lo, f); hi = max(hi, f)
    }
    val count = 26
    val step = (hi - lo) / count
    val thin = stroke(1f, 0.13f, 1f)
    val bold = stroke(1f, 0.22f, 1.5f)
    for (k in 1 until count) contour(v, cols, rows, cell, -cell, -cell, lo + k * step, if (k % 5 == 0) bold else thin)
    add(thin, bold)
}

/** Marching squares: the line where the sampled field crosses [lv], as short segments. */
private fun contour(v: FloatArray, cols: Int, rows: Int, cell: Float, x0: Float, y0: Float, lv: Float, out: LayerBuf) {
    val stride = cols + 1
    fun t(p: Float, q: Float) = ((lv - p) / (q - p)).coerceIn(0f, 1f)
    for (j in 0 until rows) for (i in 0 until cols) {
        val a = v[j * stride + i]; val b = v[j * stride + i + 1]
        val c = v[(j + 1) * stride + i + 1]; val d = v[(j + 1) * stride + i]
        var idx = 0
        if (a > lv) idx = idx or 1
        if (b > lv) idx = idx or 2
        if (c > lv) idx = idx or 4
        if (d > lv) idx = idx or 8
        if (idx == 0 || idx == 15) continue
        val x = x0 + i * cell; val y = y0 + j * cell
        val topX = x + cell * t(a, b); val rightY = y + cell * t(b, c)
        val botX = x + cell * t(d, c); val leftY = y + cell * t(a, d)
        val r = x + cell; val bt = y + cell
        when (idx) {
            1, 14 -> out.seg(x, leftY, topX, y)
            2, 13 -> out.seg(topX, y, r, rightY)
            3, 12 -> out.seg(x, leftY, r, rightY)
            4, 11 -> out.seg(r, rightY, botX, bt)
            6, 9 -> out.seg(topX, y, botX, bt)
            7, 8 -> out.seg(x, leftY, botX, bt)
            5 -> if ((a + b + c + d) / 4f > lv) { out.seg(x, leftY, botX, bt); out.seg(topX, y, r, rightY) }
            else { out.seg(x, leftY, topX, y); out.seg(r, rightY, botX, bt) }
            10 -> if ((a + b + c + d) / 4f > lv) { out.seg(x, leftY, topX, y); out.seg(r, rightY, botX, bt) }
            else { out.seg(topX, y, r, rightY); out.seg(x, leftY, botX, bt) }
        }
    }
}

/** Keeps the part of convex polygon [poly] where nx*x + ny*y <= c. */
private fun clipHalf(poly: FloatArray, nx: Float, ny: Float, c: Float): FloatArray {
    val out = FloatBuf()
    val m = poly.size / 2
    for (q in 0 until m) {
        val ax = poly[2 * q]; val ay = poly[2 * q + 1]
        val bx = poly[2 * ((q + 1) % m)]; val by = poly[2 * ((q + 1) % m) + 1]
        val da = nx * ax + ny * ay - c; val db = nx * bx + ny * by - c
        if (da <= 0f) { out.add(ax); out.add(ay) }
        if ((da <= 0f) != (db <= 0f)) { val t = da / (da - db); out.add(ax + (bx - ax) * t); out.add(ay + (by - ay) * t) }
    }
    return out.toArray()
}

/** Where the line p + t*u lies inside convex polygon [poly]: (t0, t1), or null. */
private fun clipLine(poly: FloatArray, px: Float, py: Float, ux: Float, uy: Float): FloatArray? {
    val m = poly.size / 2
    var area = 0f
    for (q in 0 until m) {
        val k = (q + 1) % m
        area += poly[2 * q] * poly[2 * k + 1] - poly[2 * k] * poly[2 * q + 1]
    }
    val s = if (area >= 0f) 1f else -1f
    var t0 = -1e6f; var t1 = 1e6f
    for (q in 0 until m) {
        val k = (q + 1) % m
        val ax = poly[2 * q]; val ay = poly[2 * q + 1]
        val ex = poly[2 * k] - ax; val ey = poly[2 * k + 1] - ay
        val c0 = ex * (py - ay) - ey * (px - ax)
        val c1 = ex * uy - ey * ux
        if (abs(c1) < 1e-6f) { if (s * c0 < 0f) return null; continue }
        val tb = -c0 / c1
        if (s * c1 > 0f) t0 = max(t0, tb) else t1 = min(t1, tb)
        if (t0 >= t1) return null
    }
    return floatArrayOf(t0, t1)
}

/** Parallel streets at angle [theta] across one district, some with a missing stretch. */
private fun streets(poly: FloatArray, theta: Float, spacing: Float, r: Random, out: LayerBuf) {
    val ux = cos(theta); val uy = sin(theta)
    val nx = -uy; val ny = ux
    var pmin = Float.MAX_VALUE; var pmax = -Float.MAX_VALUE
    for (q in 0 until poly.size / 2) { val p = poly[2 * q] * nx + poly[2 * q + 1] * ny; pmin = min(pmin, p); pmax = max(pmax, p) }
    var p = pmin + r.f(0f, spacing)
    while (p < pmax) {
        val px = nx * p; val py = ny * p
        val tt = clipLine(poly, px, py, ux, uy)
        if (tt != null && tt[1] - tt[0] > 3f) {
            val a = tt[0]; val b = tt[1]
            fun piece(s: Float, e: Float) = out.seg(px + ux * s, py + uy * s, px + ux * e, py + uy * e)
            if (b - a > 70f && r.nextFloat() < 0.3f) {
                val gs = r.f(a + 12f, b - 45f); val ge = gs + r.f(12f, 32f)
                piece(a, gs); piece(ge, b)
            } else piece(a, b)
        }
        p += spacing * r.f(0.8f, 1.2f)
    }
}

/** A street map: districts with their own street grids, a coast or a river, and a few long main roads. */
private fun Art.map(r: Random, seed: Int) {
    val n = Noise(seed)
    val box = floatArrayOf(-20f, -20f, ART_W + 20f, -20f, ART_W + 20f, ART_H + 20f, -20f, ART_H + 20f)
    val k = 3 + r.nextInt(3)
    val sx = FloatArray(k) { r.f(10f, ART_W - 10f) }
    val sy = FloatArray(k) { r.f(10f, ART_H - 10f) }
    val minor = stroke(1f, 0.15f, 0.85f)
    val parks = fill(1f, 0.07f)
    for (i in 0 until k) {
        var cell = box
        for (j in 0 until k) if (j != i) {
            val nx = sx[j] - sx[i]; val ny = sy[j] - sy[i]
            val mx = (sx[i] + sx[j]) / 2f; val my = (sy[i] + sy[j]) / 2f
            cell = clipHalf(cell, nx, ny, nx * mx + ny * my)
            if (cell.size < 6) break
        }
        if (cell.size < 6) continue
        val theta = r.f(0f, PI.toFloat() / 2f)
        val s = r.f(7.5f, 13f)
        streets(cell, theta, s, r, minor)
        streets(cell, theta + PI.toFloat() / 2f, s * r.f(1.1f, 1.9f), r, minor)
        if (r.nextFloat() < 0.7f) {
            val cx = sx[i] + r.f(-20f, 20f); val cy = sy[i] + r.f(-20f, 20f)
            val hw = s * r.f(0.8f, 1.6f); val hh = s * r.f(0.6f, 1.3f)
            val c = cos(theta); val sn = sin(theta)
            parks.poly(
                floatArrayOf(
                    cx - c * hw + sn * hh, cy - sn * hw - c * hh, cx + c * hw + sn * hh, cy + sn * hw - c * hh,
                    cx + c * hw - sn * hh, cy + sn * hw + c * hh, cx - c * hw - sn * hh, cy - sn * hw + c * hh,
                ),
            )
        }
    }
    add(minor, parks)

    val water = fill(-0.32f, 1f)
    if (r.nextFloat() < 0.65f) {
        val shore = stroke(1f, 0.2f, 1.1f, closed = true)
        val depth = stroke(1f, 0.07f, 0.8f, closed = true)
        // A bay or lake running in from one corner.
        val cx = if (r.nextBoolean()) r.f(-70f, 30f) else r.f(270f, 370f)
        val cy = if (r.nextBoolean()) r.f(-70f, 40f) else r.f(360f, 470f)
        val rad = r.f(120f, 175f)
        val m = 140
        val coast = FloatArray(m * 2); val inner = FloatArray(m * 2)
        for (q in 0 until m) {
            val a = q * TAU / m
            val ca = cos(a); val sa = sin(a)
            val rr = rad * (1f + 0.18f * n.at(ca * 1.5f + 31f, sa * 1.5f + 17f) + 0.06f * n.at(ca * 5f + 3f, sa * 5f + 9f))
            coast[2 * q] = cx + ca * rr; coast[2 * q + 1] = cy + sa * rr
            inner[2 * q] = cx + ca * (rr - 7f); inner[2 * q + 1] = cy + sa * (rr - 7f)
        }
        water.poly(coast); shore.poly(coast); depth.poly(inner)
        add(water, shore, depth)
    } else {
        val shore = stroke(1f, 0.2f, 1.1f)
        // A river winding from top to bottom.
        val x0 = r.f(60f, 240f)
        val pts = ArrayList<Float>()
        var y = -30f
        while (y <= ART_H + 30f) {
            pts += x0 + 70f * n.at(y / 170f, 7.7f) + 14f * n.at(y / 45f, 3.3f); pts += y
            y += 6f
        }
        val line = pts.toFloatArray()
        val half = r.f(7f, 11f)
        val left = offsetLine(line, -half); val right = offsetLine(line, half)
        val banks = FloatArray(left.size + right.size)
        left.copyInto(banks)
        for (q in 0 until right.size / 2) {
            val s = right.size / 2 - 1 - q
            banks[left.size + 2 * q] = right[2 * s]; banks[left.size + 2 * q + 1] = right[2 * s + 1]
        }
        water.poly(banks); shore.poly(left); shore.poly(right)
        add(water, shore)
    }

    val major = stroke(1f, 0.24f, 2f)
    repeat(3 + r.nextInt(2)) {
        val px = r.f(30f, 270f); val py = r.f(50f, 350f)
        val a = r.f(0f, PI.toFloat())
        val ux = cos(a); val uy = sin(a)
        val bend = r.f(-0.0008f, 0.0008f)
        val pts = FloatArray(41 * 2)
        for (q in 0..40) {
            val t = -450f + q * 22.5f
            val off = bend * t * t
            pts[2 * q] = px + ux * t - uy * off; pts[2 * q + 1] = py + uy * t + ux * off
        }
        major.poly(pts)
    }
    add(major)
}

/** [line] moved sideways by [d] along its normals. */
private fun offsetLine(line: FloatArray, d: Float): FloatArray {
    val m = line.size / 2
    val out = FloatArray(line.size)
    for (q in 0 until m) {
        val a = max(q - 1, 0); val b = min(q + 1, m - 1)
        val tx = line[2 * b] - line[2 * a]; val ty = line[2 * b + 1] - line[2 * a + 1]
        val len = hypot(tx, ty).coerceAtLeast(1e-4f)
        out[2 * q] = line[2 * q] - ty / len * d; out[2 * q + 1] = line[2 * q + 1] + tx / len * d
    }
    return out
}

/** Ripstop nylon: a fine weave with a raised reinforcement grid. */
private fun Art.ripstop(r: Random) {
    val warp = stroke(-1f, 0.05f, 0.7f)
    val weft = stroke(1f, 0.035f, 0.7f)
    var y = 0.6f; while (y < ART_H) { warp.seg(0f, y, ART_W, y); y += 2.4f }
    var x = 0.6f; while (x < ART_W) { weft.seg(x, 0f, x, ART_H); x += 2.4f }
    val g = r.f(12f, 16f)
    val off = r.f(0f, g)
    val light = stroke(1f, 0.14f, 0.9f)
    val dark = stroke(-1f, 0.2f, 0.9f)
    x = off; while (x < ART_W) { light.seg(x, 0f, x, ART_H); dark.seg(x + 1.1f, 0f, x + 1.1f, ART_H); x += g }
    y = off; while (y < ART_H) { light.seg(0f, y, ART_W, y); dark.seg(0f, y + 1.1f, ART_W, y + 1.1f); y += g }
    val fleckL = fill(1f, 0.07f); val fleckD = fill(-1f, 0.09f)
    repeat(1600) { (if (it % 2 == 0) fleckL else fleckD).circle(r.f(0f, ART_W), r.f(0f, ART_H), 0.5f) }
    add(warp, weft, fleckL, fleckD, dark, light)
}

/** A dot matrix with circuit traces, pads and a chip or two. */
private fun Art.circuit(r: Random) {
    val st = 7.5f
    val cols = (ART_W / st).toInt(); val rows = (ART_H / st).toInt()
    val dots = arrayOf(fill(1f, 0.05f), fill(1f, 0.08f), fill(1f, 0.12f), fill(1f, 0.18f))
    for (j in 0..rows) for (i in 0..cols) {
        val q = r.nextFloat()
        val b = if (q < 0.5f) 0 else if (q < 0.8f) 1 else if (q < 0.95f) 2 else 3
        val x = i * st + st / 2f; val y = j * st + st / 2f
        dots[b].rect(x - 0.8f, y - 0.8f, x + 0.8f, y + 0.8f)
    }
    add(*dots)
    val traces = stroke(1f, 0.26f, 1.2f)
    val pads = stroke(1f, 0.3f, 1f)
    val padFill = fill(1f, 0.32f)
    val dx = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1)
    val dy = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
    repeat(8 + r.nextInt(5)) {
        var gx = r.nextInt(cols + 1); var gy = r.nextInt(rows + 1)
        var d = r.nextInt(4) * 2
        val pts = arrayListOf(gx * st + st / 2f, gy * st + st / 2f)
        repeat(3 + r.nextInt(5)) {
            val len = 2 + r.nextInt(6)
            val nx = gx + dx[d] * len; val ny = gy + dy[d] * len
            if (nx in 0..cols && ny in 0..rows) { gx = nx; gy = ny; pts += gx * st + st / 2f; pts += gy * st + st / 2f }
            d = (d + if (r.nextBoolean()) 1 else 7) % 8
        }
        if (pts.size >= 4) {
            traces.poly(pts.toFloatArray())
            for (e in intArrayOf(0, pts.size - 2)) { pads.circle(pts[e], pts[e + 1], 2.5f); padFill.circle(pts[e], pts[e + 1], 0.9f) }
        }
    }
    val chip = stroke(1f, 0.22f, 1.1f, closed = true)
    val pins = stroke(1f, 0.22f, 1f)
    repeat(1 + r.nextInt(2)) {
        val w = (5 + r.nextInt(5)) * st; val h = (3 + r.nextInt(4)) * st
        val x = (r.nextInt(cols - 10).coerceAtLeast(1)) * st + st / 2f
        val y = (r.nextInt(rows - 8).coerceAtLeast(1)) * st + st / 2f
        chip.rect(x, y, x + w, y + h)
        var px = x + st; while (px < x + w - 1f) { pins.seg(px, y - 3f, px, y); pins.seg(px, y + h, px, y + h + 3f); px += st }
    }
    add(traces, pads, padFill, chip, pins)
}

/** Stacked waves that swell and settle down the cover. */
private fun Art.waves(r: Random, seed: Int) {
    val n = Noise(seed)
    val sp = r.f(8.5f, 11f)
    val freq = r.f(0.035f, 0.06f)
    val drift = r.f(0.18f, 0.4f)
    val lines = stroke(1f, 0.15f, 1.1f)
    var k = 0
    var y0 = -30f
    while (y0 < ART_H + 30f) {
        val amp = 4f + 12f * (0.5f + 0.5f * n.at(k * 0.11f, 1.7f))
        val ph = k * drift + 1.5f * n.at(k * 0.07f, 4.2f)
        val m = 82
        val pts = FloatArray(m * 2)
        for (q in 0 until m) {
            val x = -10f + q * 4f
            pts[2 * q] = x
            pts[2 * q + 1] = y0 + amp * sin(x * freq + ph) + 5f * n.at(x / 90f, k * 0.13f + 8f)
        }
        lines.poly(pts)
        y0 += sp; k++
    }
    add(lines)
}

/** Overlapping fans of rings, row over row (the traditional wave-scale pattern). */
private fun Art.scales(r: Random) {
    val rad = r.f(18f, 24f)
    val rings = 4
    var j = 0
    var cy = -rad
    while (cy < ART_H + rad) {
        val face = fill(if (j / 2 % 2 == 0) 0f else -0.06f, 1f)
        val lines = stroke(1f, 0.15f, 1f)
        var cx = -rad + if (j % 2 == 1) rad else 0f
        while (cx < ART_W + rad) {
            face.circle(cx, cy, rad)
            for (q in 0 until rings) lines.circle(cx, cy, rad * (1f - q / rings.toFloat()) - 0.5f)
            cx += 2f * rad
        }
        add(face, lines)
        cy += rad / 2f; j++
    }
}

/** Herringbone tweed: slanted ribs that flip direction column by column. */
private fun Art.herringbone(r: Random) {
    val cw = r.f(9f, 12f)
    val gap = 3.1f
    val light = stroke(1f, 0.13f, 0.9f)
    val dark = stroke(-1f, 0.18f, 0.9f)
    val seam = stroke(-1f, 0.16f, 0.7f)
    var c = 0
    var x0 = -cw
    while (x0 < ART_W + cw) {
        val dir = if (c % 2 == 0) 1f else -1f
        var y = -40f; var i = 0
        while (y < ART_H + 40f) { (if (i % 2 == 0) light else dark).seg(x0, y, x0 + cw, y - dir * cw * 0.9f); y += gap; i++ }
        seam.seg(x0, 0f, x0, ART_H)
        x0 += cw; c++
    }
    val fleckL = fill(1f, 0.1f); val fleckD = fill(-1f, 0.12f)
    repeat(1400) { (if (it % 2 == 0) fleckL else fleckD).circle(r.f(0f, ART_W), r.f(0f, ART_H), 0.55f) }
    add(light, dark, seam, fleckL, fleckD)
}

/** A honeycomb that fills in toward one corner. */
private fun Art.honeycomb(r: Random) {
    val s = r.f(13f, 18f)
    val w = sqrt(3f) * s
    val vstep = 1.5f * s
    val fx = if (r.nextBoolean()) r.f(-40f, 80f) else r.f(220f, 340f)
    val fy = if (r.nextBoolean()) r.f(-40f, 100f) else r.f(300f, 440f)
    val fillL = fill(1f, 0.08f); val fillD = fill(-1f, 0.14f)
    val outline = stroke(1f, 0.13f, 1f, closed = true)
    for (j in -1..(ART_H / vstep).toInt() + 1) for (i in -1..(ART_W / w).toInt() + 1) {
        val cx = i * w + if (j % 2 != 0) w / 2f else 0f
        val cy = j * vstep
        val hex = FloatArray(12)
        for (q in 0 until 6) { val a = (-90f + 60f * q) * PI.toFloat() / 180f; hex[2 * q] = cx + s * cos(a); hex[2 * q + 1] = cy + s * sin(a) }
        outline.poly(hex)
        val near = (1f - hypot(cx - fx, cy - fy) / 480f).coerceAtLeast(0f)
        if (r.nextFloat() < 0.5f * near.pow(1.6f)) (if (r.nextBoolean()) fillL else fillD).poly(hex)
    }
    add(fillL, fillD, outline)
}

/** Terrazzo: chips of stone set in the colour, with fine grit. */
private fun Art.terrazzo(r: Random) {
    val alphasL = floatArrayOf(0.1f, 0.17f, 0.25f)
    val alphasD = floatArrayOf(0.14f, 0.22f, 0.3f)
    val light = Array(3) { fill(1f, alphasL[it]) }
    val dark = Array(3) { fill(-1f, alphasD[it]) }
    val placed = ArrayList<FloatArray>()
    var tries = 0
    while (placed.size < 150 && tries < 1500) {
        tries++
        val size = 2.2f + 7.5f * r.nextFloat().pow(2.2f)
        val x = r.f(-5f, ART_W + 5f); val y = r.f(-5f, ART_H + 5f)
        if (placed.any { hypot(it[0] - x, it[1] - y) < (it[2] + size) * 0.95f }) continue
        placed += floatArrayOf(x, y, size)
        val m = 4 + r.nextInt(4)
        val rot = r.f(0f, TAU)
        val pts = FloatArray(m * 2)
        for (q in 0 until m) {
            val a = rot + q * TAU / m + r.f(-0.35f, 0.35f) * TAU / m
            val rr = size * r.f(0.55f, 1f)
            pts[2 * q] = x + cos(a) * rr; pts[2 * q + 1] = y + sin(a) * rr
        }
        (if (r.nextFloat() < 0.55f) light else dark)[r.nextInt(3)].poly(pts)
    }
    val gritL = fill(1f, 0.1f); val gritD = fill(-1f, 0.12f)
    repeat(700) { (if (it % 2 == 0) gritL else gritD).circle(r.f(0f, ART_W), r.f(0f, ART_H), r.f(0.35f, 0.7f)) }
    add(gritL, gritD, *light, *dark)
}

/** A night sky: a faint band of the galaxy, scattered stars, a few bright ones and two constellations. */
private fun Art.night(r: Random) {
    val bx = r.f(60f, 240f); val by = r.f(80f, 320f)
    val ba = r.f(0.5f, 1.2f) + if (r.nextBoolean()) 0f else PI.toFloat() / 2f
    val ux = cos(ba); val uy = sin(ba)
    val haze = arrayOf(fill(1f, 0.06f), fill(1f, 0.1f), fill(1f, 0.15f))
    repeat(1000) {
        val t = r.f(-520f, 520f); val off = r.gauss() * 32f
        val x = bx + ux * t - uy * off; val y = by + uy * t + ux * off
        if (x in -5f..ART_W + 5f && y in -5f..ART_H + 5f) haze[r.nextInt(3)].circle(x, y, r.f(0.3f, 0.6f))
    }
    add(*haze)
    val stars = arrayOf(fill(1f, 0.32f), fill(1f, 0.52f), fill(1f, 0.78f))
    repeat(170) {
        val q = r.nextFloat().pow(3f)
        stars[if (q < 0.15f) 0 else if (q < 0.5f) 1 else 2].circle(r.f(0f, ART_W), r.f(0f, ART_H), 0.35f + 1.1f * q)
    }
    add(*stars)
    val lines = stroke(1f, 0.2f, 0.7f)
    val joints = fill(1f, 0.85f)
    repeat(2) {
        val cx = r.f(60f, 240f); val cy = r.f(60f, 340f)
        val m = 5 + r.nextInt(3)
        val px = FloatArray(m) { cx + r.f(-60f, 60f) }
        val py = FloatArray(m) { cy + r.f(-60f, 60f) }
        val used = BooleanArray(m).also { it[0] = true }
        var cur = 0
        val chain = arrayListOf(px[0], py[0])
        repeat(m - 1) {
            var best = -1; var bd = Float.MAX_VALUE
            for (q in 0 until m) if (!used[q]) { val d = hypot(px[q] - px[cur], py[q] - py[cur]); if (d < bd) { bd = d; best = q } }
            used[best] = true; cur = best; chain += px[best]; chain += py[best]
        }
        lines.poly(chain.toFloatArray())
        for (q in 0 until m) joints.circle(px[q], py[q], 1.4f)
    }
    val sparkle = stroke(1f, 0.38f, 0.55f)
    val glow = fill(1f, 0.9f)
    repeat(5) {
        val x = r.f(10f, ART_W - 10f); val y = r.f(10f, ART_H - 10f); val l = r.f(4f, 7f)
        sparkle.seg(x - l, y, x + l, y); sparkle.seg(x, y - l, x, y + l)
        glow.circle(x, y, 1.5f)
    }
    add(lines, joints, sparkle, glow)
}

/** Low-poly facets: a jittered triangle mesh shaded by a soft light. */
private fun Art.facets(r: Random) {
    val s = r.f(42f, 58f)
    val cols = (ART_W / s).toInt() + 2
    val rows = (ART_H / s).toInt() + 2
    val px = Array(cols + 1) { i -> FloatArray(rows + 1) { i * s - s / 2f + if (i in 1 until cols) r.f(-0.38f, 0.38f) * s else 0f } }
    val py = Array(cols + 1) { FloatArray(rows + 1) { j -> j * s - s / 2f + if (j in 1 until rows) r.f(-0.38f, 0.38f) * s else 0f } }
    val ga = r.f(0f, TAU); val gx = cos(ga); val gy = sin(ga)
    val shades = HashMap<Int, LayerBuf>()
    fun shade(level: Int): LayerBuf? = if (level == 0) null else shades.getOrPut(level) {
        if (level > 0) fill(1f, 0.035f * level) else fill(-1f, 0.05f * -level)
    }
    val edges = stroke(1f, 0.04f, 0.6f)
    fun tri(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float) {
        val mx = (ax + bx + cx) / 3f; val my = (ay + by + cy) / 3f
        val g = ((mx - ART_W / 2f) * gx + (my - ART_H / 2f) * gy) / 250f
        val level = (g * 2f + r.f(-1.3f, 1.3f)).roundToInt().coerceIn(-3, 3)
        shade(level)?.poly(floatArrayOf(ax, ay, bx, by, cx, cy))
        edges.seg(ax, ay, bx, by); edges.seg(bx, by, cx, cy); edges.seg(cx, cy, ax, ay)
    }
    for (i in 0 until cols) for (j in 0 until rows) {
        val ax = px[i][j]; val ay = py[i][j]; val bx = px[i + 1][j]; val by = py[i + 1][j]
        val cx = px[i + 1][j + 1]; val cy = py[i + 1][j + 1]; val dx = px[i][j + 1]; val dy = py[i][j + 1]
        if (r.nextBoolean()) { tri(ax, ay, bx, by, cx, cy); tri(ax, ay, cx, cy, dx, dy) }
        else { tri(ax, ay, bx, by, dx, dy); tri(bx, by, cx, cy, dx, dy) }
    }
    for (lv in shades.keys.sorted()) add(shades.getValue(lv))
    add(edges)
}

/** Tartan: the same set of stripes woven across and down, with a fine twill. */
private fun Art.plaid(r: Random) {
    class Band(val w: Float, val tone: Float, val alpha: Float)
    val sett = listOf(
        Band(r.f(18f, 30f), -1f, 0.15f), Band(r.f(1.5f, 3f), 1f, 0.12f), Band(r.f(6f, 12f), -1f, 0.08f),
        Band(r.f(1f, 2f), 1f, 0.24f), Band(r.f(6f, 12f), -1f, 0.08f), Band(r.f(1.5f, 3f), 1f, 0.12f), Band(r.f(10f, 22f), 0f, 0f),
    )
    val period = sett.sumOf { it.w.toDouble() }.toFloat()
    for (across in listOf(true, false)) {
        val bufs = LinkedHashMap<Pair<Float, Float>, LayerBuf>()
        var p = -r.f(0f, period)
        val end = if (across) ART_H else ART_W
        while (p < end) {
            for (b in sett) {
                if (b.alpha > 0f) {
                    val a = if (across) b.alpha else b.alpha * 0.85f
                    val buf = bufs.getOrPut(b.tone to a) { fill(b.tone, a) }
                    if (across) buf.rect(-1f, p, ART_W + 1f, p + b.w) else buf.rect(p, -1f, p + b.w, ART_H + 1f)
                }
                p += b.w
            }
        }
        add(*bufs.values.toTypedArray())
    }
    val twill = stroke(-1f, 0.05f, 0.7f)
    var c = -ART_H
    while (c < ART_W) { twill.seg(c, 0f, c + ART_H, ART_H); c += 2.3f }
    add(twill)
}

/** Halftone dots that grow toward one side. */
private fun Art.halftone(r: Random, seed: Int) {
    val n = Noise(seed)
    val sp = r.f(7f, 9.5f)
    val maxR = sp * 0.46f
    val fx = r.f(-150f, ART_W + 150f); val fy = if (r.nextBoolean()) r.f(-150f, 0f) else r.f(ART_H, ART_H + 150f)
    val reach = r.f(320f, 520f)
    val dots = fill(1f, 0.15f)
    val rowH = sp * 0.866f
    var j = 0
    var y = 0f
    while (y < ART_H + sp) {
        var x = if (j % 2 == 1) sp / 2f else 0f
        while (x < ART_W + sp) {
            val v = (1f - hypot(x - fx, y - fy) / reach + 0.18f * n.at(x / 70f, y / 70f)).coerceIn(0f, 1f)
            val rr = maxR * v
            if (rr > 0.3f) dots.circle(x, y, rr)
            x += sp
        }
        y += rowH; j++
    }
    add(dots)
}

/** Rings spreading from two or three points, crossing into a soft moiré. */
private fun Art.ripples(r: Random) {
    repeat(2 + r.nextInt(2)) {
        val cx = r.f(-120f, ART_W + 120f); val cy = r.f(-120f, ART_H + 120f)
        val sp = r.f(7.5f, 10.5f)
        val far = maxOf(hypot(cx, cy), hypot(ART_W - cx, cy), hypot(cx, ART_H - cy), hypot(ART_W - cx, ART_H - cy))
        val rings = stroke(1f, 0.11f, 0.9f)
        var rr = sp * r.f(0.2f, 1f)
        while (rr < far) { rings.circle(cx, cy, rr); rr += sp }
        add(rings)
    }
}

/** Zigzag chevrons, a bold light line with a thin dark one between. */
private fun Art.zigzag(r: Random) {
    val rowH = r.f(13f, 18f)
    val amp = rowH * 0.38f
    val per = r.f(20f, 28f)
    val bold = stroke(1f, 0.15f, 2f)
    val thin = stroke(-1f, 0.13f, 1f)
    fun zig(buf: LayerBuf, y: Float) {
        val m = ((ART_W + 2f * per) / (per / 2f)).toInt() + 1
        val pts = FloatArray(m * 2)
        for (q in 0 until m) { pts[2 * q] = -per + q * per / 2f; pts[2 * q + 1] = y + if (q % 2 == 0) -amp else amp }
        buf.poly(pts)
    }
    var y = -rowH
    while (y < ART_H + rowH) { zig(bold, y); zig(thin, y + rowH / 2f); y += rowH }
    add(thin, bold)
}

/** Linen: uneven threads both ways, with the odd slub. */
private fun Art.linen(r: Random) {
    val bufs = LinkedHashMap<Int, LayerBuf>()
    fun thread(): LayerBuf {
        val light = r.nextBoolean()
        val level = 1 + r.nextInt(5)
        return bufs.getOrPut(if (light) level else -level) { stroke(if (light) 1f else -1f, 0.019f * level, 0.8f) }
    }
    var y = 0f
    while (y < ART_H) { thread().seg(0f, y, ART_W, y); y += r.f(1.4f, 2.2f) }
    var x = 0f
    while (x < ART_W) { thread().seg(x, 0f, x, ART_H); x += r.f(1.4f, 2.2f) }
    add(*bufs.values.toTypedArray())
    val slubs = stroke(1f, 0.08f, 1.3f)
    repeat(140) {
        val sx = r.f(0f, ART_W); val sy = r.f(0f, ART_H); val l = r.f(5f, 18f)
        if (r.nextBoolean()) slubs.seg(sx, sy, sx + l, sy) else slubs.seg(sx, sy, sx, sy + l)
    }
    add(slubs)
}
