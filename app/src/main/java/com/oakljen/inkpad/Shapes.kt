package com.oakljen.inkpad

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Recognises roughly-drawn shapes (line, ellipse/circle, rectangle/square, triangle, small polygons)
 * and returns clean geometry for them. Pure Kotlin so it can be unit-tested.
 */
object ShapeRecognizer {
    class Result(val x: FloatArray, val y: FloatArray, val name: String)

    fun recognize(x: FloatArray, y: FloatArray, minDiag: Float): Result? {
        val n = x.size
        if (n < 4) return null
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var len = 0f
        for (i in 0 until n) {
            minX = min(minX, x[i]); maxX = max(maxX, x[i])
            minY = min(minY, y[i]); maxY = max(maxY, y[i])
            if (i > 0) len += hypot(x[i] - x[i - 1], y[i] - y[i - 1])
        }
        val w = maxX - minX
        val h = maxY - minY
        val diag = hypot(w, h)
        if (diag < minDiag || len <= 0f) return null
        val gap = hypot(x[n - 1] - x[0], y[n - 1] - y[0])

        if (gap >= 0.22f * len) return line(x, y, gap)
        return closed(x, y, len, minX, minY, maxX, maxY)
    }

    /**
     * The best match first, then sensible alternatives for the same stroke (a loop offers both
     * a rectangle/square and an ellipse/circle), so holding longer can cycle between them.
     */
    fun candidates(x: FloatArray, y: FloatArray, minDiag: Float): List<Result> {
        val best = recognize(x, y, minDiag) ?: return emptyList()
        if (best.name == "line") return listOf(best)
        val out = arrayListOf(best)
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in x.indices) {
            minX = min(minX, x[i]); maxX = max(maxX, x[i]); minY = min(minY, y[i]); maxY = max(maxY, y[i])
        }
        val w = maxX - minX
        val h = maxY - minY
        if (w < 1f || h < 1f) return out
        if (best.name != "rectangle" && best.name != "square") {
            val sq = abs(w - h) < 0.1f * max(w, h)
            val side = (w + h) / 2f
            val rw = if (sq) side else w
            val rh = if (sq) side else h
            val cx = (minX + maxX) / 2f; val cy = (minY + maxY) / 2f
            val l = cx - rw / 2f; val r = cx + rw / 2f; val t = cy - rh / 2f; val b = cy + rh / 2f
            out.add(Result(floatArrayOf(l, r, r, l, l), floatArrayOf(t, t, b, b, t), if (sq) "square" else "rectangle"))
        }
        if (best.name != "circle" && best.name != "ellipse") {
            out.add(ellipse((minX + maxX) / 2f, (minY + maxY) / 2f, w / 2f, h / 2f))
        }
        return out
    }

    // ---- open stroke: straight line ----
    private fun line(x: FloatArray, y: FloatArray, chord: Float): Result? {
        val n = x.size
        if (chord < 1f) return null
        val x0 = x[0]; val y0 = y[0]; val x1 = x[n - 1]; val y1 = y[n - 1]
        var maxDev = 0f
        for (i in 0 until n) maxDev = max(maxDev, distToLine(x[i], y[i], x0, y0, x1, y1))
        if (maxDev > 0.06f * chord) return null
        var ex = x1; var ey = y1; var sx = x0; var sy = y0
        val ang = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).let { abs(it) }
        if (ang < 5.0 || ang > 175.0) { val m = (sy + ey) / 2f; sy = m; ey = m }
        else if (abs(ang - 90.0) < 5.0) { val m = (sx + ex) / 2f; sx = m; ex = m }
        return Result(floatArrayOf(sx, ex), floatArrayOf(sy, ey), "line")
    }

    private fun distToLine(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l = hypot(dx, dy)
        if (l == 0f) return hypot(px - ax, py - ay)
        return abs((px - ax) * dy - (py - ay) * dx) / l
    }

    // ---- closed stroke ----
    private fun closed(x: FloatArray, y: FloatArray, len: Float, minX: Float, minY: Float, maxX: Float, maxY: Float): Result? {
        val rs = resample(x, y, 64)          // closed: last point == first point
        val w = maxX - minX
        val h = maxY - minY
        val diag = hypot(w, h)
        val cx = (minX + maxX) / 2f
        val cy = (minY + maxY) / 2f
        val a = w / 2f
        val b = h / 2f
        if (a < 1f || b < 1f) return null

        var sumDev = 0f
        var maxDev = 0f
        for (i in 0 until rs.first.size) {
            val r = hypot((rs.first[i] - cx) / a, (rs.second[i] - cy) / b)
            val d = abs(r - 1f)
            sumDev += d; maxDev = max(maxDev, d)
        }
        val meanDev = sumDev / rs.first.size

        val verts = simplifyClosed(rs.first, rs.second, 0.05f * diag)
        val k = verts.size

        if (meanDev < 0.06f && maxDev < 0.2f && k >= 5) return ellipse(cx, cy, a, b)
        when {
            k == 3 -> return polygon(verts, "triangle")
            k == 4 -> return rectangleOrQuad(rs, verts)
            k >= 5 && meanDev < 0.12f && maxDev < 0.3f -> return ellipse(cx, cy, a, b)
            k in 5..6 -> return polygon(verts, "polygon")
        }
        return null
    }

    private fun ellipse(cx: Float, cy: Float, a: Float, b: Float): Result {
        val steps = 72
        val ex = FloatArray(steps + 1)
        val ey = FloatArray(steps + 1)
        val circle = abs(a - b) < 0.12f * max(a, b)
        val ra = if (circle) (a + b) / 2f else a
        val rb = if (circle) (a + b) / 2f else b
        for (i in 0..steps) {
            val t = 2.0 * PI * i / steps
            ex[i] = cx + ra * cos(t).toFloat()
            ey[i] = cy + rb * sin(t).toFloat()
        }
        return Result(ex, ey, if (circle) "circle" else "ellipse")
    }

    private fun polygon(v: List<Pair<Float, Float>>, name: String): Result {
        val px = FloatArray(v.size + 1) { v[it % v.size].first }
        val py = FloatArray(v.size + 1) { v[it % v.size].second }
        return Result(px, py, name)
    }

    private fun rectangleOrQuad(rs: Pair<FloatArray, FloatArray>, v: List<Pair<Float, Float>>): Result {
        // Are all four corners roughly right angles?
        var square = true
        for (i in 0 until 4) {
            val p0 = v[i]; val p1 = v[(i + 1) % 4]; val p2 = v[(i + 2) % 4]
            val a1 = atan2((p0.second - p1.second).toDouble(), (p0.first - p1.first).toDouble())
            val a2 = atan2((p2.second - p1.second).toDouble(), (p2.first - p1.first).toDouble())
            var d = Math.toDegrees(abs(a1 - a2))
            if (d > 180.0) d = 360.0 - d
            if (abs(d - 90.0) > 22.0) square = false
        }
        if (!square) return polygon(v, "quad")

        // Orientation from the long edges; snap to axis-aligned when close.
        val e1 = atan2((v[1].second - v[0].second).toDouble(), (v[1].first - v[0].first).toDouble())
        val e2 = atan2((v[2].second - v[3].second).toDouble(), (v[2].first - v[3].first).toDouble())
        var theta = (e1 + e2) / 2.0
        var deg = Math.toDegrees(theta) % 90.0
        if (deg < 0) deg += 90.0
        if (deg < 6.0 || deg > 84.0) theta = 0.0
        val ux = cos(theta).toFloat(); val uy = sin(theta).toFloat()
        val vx = -uy; val vy = ux
        var minU = Float.MAX_VALUE; var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE; var maxV = -Float.MAX_VALUE
        for (i in rs.first.indices) {
            val u = rs.first[i] * ux + rs.second[i] * uy
            val w = rs.first[i] * vx + rs.second[i] * vy
            minU = min(minU, u); maxU = max(maxU, u); minV = min(minV, w); maxV = max(maxV, w)
        }
        var du = maxU - minU
        var dv = maxV - minV
        var name = "rectangle"
        if (abs(du - dv) < 0.1f * max(du, dv)) {
            val m = (du + dv) / 2f
            val cu = (minU + maxU) / 2f; val cv = (minV + maxV) / 2f
            minU = cu - m / 2f; maxU = cu + m / 2f; minV = cv - m / 2f; maxV = cv + m / 2f
            du = m; dv = m
            name = "square"
        }
        fun pt(u: Float, w: Float) = Pair(u * ux + w * vx, u * uy + w * vy)
        val c = listOf(pt(minU, minV), pt(maxU, minV), pt(maxU, maxV), pt(minU, maxV))
        return polygon(c, name)
    }

    // ---- geometry helpers ----

    /** Resamples to `count` equally spaced points along the path and closes it (last == first). */
    fun resample(x: FloatArray, y: FloatArray, count: Int): Pair<FloatArray, FloatArray> {
        val n = x.size
        val cum = FloatArray(n)
        for (i in 1 until n) cum[i] = cum[i - 1] + hypot(x[i] - x[i - 1], y[i] - y[i - 1])
        val total = cum[n - 1]
        val rx = FloatArray(count + 1)
        val ry = FloatArray(count + 1)
        var j = 0
        for (i in 0 until count) {
            val target = total * i / count
            while (j < n - 2 && cum[j + 1] < target) j++
            val seg = cum[j + 1] - cum[j]
            val t = if (seg <= 0f) 0f else (target - cum[j]) / seg
            rx[i] = x[j] + (x[j + 1] - x[j]) * t
            ry[i] = y[j] + (y[j + 1] - y[j]) * t
        }
        rx[count] = rx[0]; ry[count] = ry[0]
        return Pair(rx, ry)
    }

    /** Douglas-Peucker on a closed loop; returns the vertices without the repeated closing point. */
    private fun simplifyClosed(x: FloatArray, y: FloatArray, eps: Float): List<Pair<Float, Float>> {
        val n = x.size - 1 // last duplicates first
        var far = 0
        var best = -1f
        for (i in 1 until n) {
            val d = hypot(x[i] - x[0], y[i] - y[0])
            if (d > best) { best = d; far = i }
        }
        val keep = BooleanArray(n + 1)
        keep[0] = true; keep[far] = true; keep[n] = true
        dp(x, y, 0, far, eps, keep)
        dp(x, y, far, n, eps, keep)
        val out = ArrayList<Pair<Float, Float>>()
        for (i in 0 until n) if (keep[i]) out.add(Pair(x[i], y[i]))
        return out
    }

    private fun dp(x: FloatArray, y: FloatArray, s: Int, e: Int, eps: Float, keep: BooleanArray) {
        if (e <= s + 1) return
        var maxD = 0f
        var idx = -1
        for (i in s + 1 until e) {
            val d = distToLine(x[i], y[i], x[s], y[s], x[e], y[e])
            if (d > maxD) { maxD = d; idx = i }
        }
        if (idx >= 0 && maxD > eps) {
            keep[idx] = true
            dp(x, y, s, idx, eps, keep)
            dp(x, y, idx, e, eps, keep)
        }
    }
}
