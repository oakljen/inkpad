package com.oakljen.inkpad

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShapesTest {
    private val rnd = java.util.Random(7)
    private fun jit(v: Float, amt: Float = 1.2f) = v + (rnd.nextFloat() - 0.5f) * 2 * amt

    private fun poly(vararg pts: Pair<Float, Float>, per: Int = 30): Pair<FloatArray, FloatArray> {
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        for (i in pts.indices) {
            val a = pts[i]; val b = pts[(i + 1) % pts.size]
            for (j in 0 until per) {
                val t = j / per.toFloat()
                xs.add(jit(a.first + (b.first - a.first) * t)); ys.add(jit(a.second + (b.second - a.second) * t))
            }
        }
        xs.add(xs[0] + 2f); ys.add(ys[0] + 1f) // doesn't quite close, like a real stroke
        return Pair(xs.toFloatArray(), ys.toFloatArray())
    }

    @Test
    fun wobblyCircleBecomesCircle() {
        val n = 90
        val x = FloatArray(n) { jit(200f + 80f * cos(2 * PI * it / n).toFloat(), 2.5f) }
        val y = FloatArray(n) { jit(300f + 80f * sin(2 * PI * it / n).toFloat(), 2.5f) }
        val r = ShapeRecognizer.recognize(x, y, 10f)
        assertNotNull(r)
        assertEquals("circle", r!!.name)
    }

    @Test
    fun squashedLoopBecomesEllipse() {
        val n = 90
        val x = FloatArray(n) { jit(200f + 140f * cos(2 * PI * it / n).toFloat(), 2f) }
        val y = FloatArray(n) { jit(300f + 60f * sin(2 * PI * it / n).toFloat(), 2f) }
        assertEquals("ellipse", ShapeRecognizer.recognize(x, y, 10f)!!.name)
    }

    @Test
    fun roughRectangleBecomesAxisAlignedRectangle() {
        val (x, y) = poly(Pair(100f, 100f), Pair(400f, 100f), Pair(400f, 260f), Pair(100f, 260f))
        val r = ShapeRecognizer.recognize(x, y, 10f)
        assertNotNull(r)
        assertEquals("rectangle", r!!.name)
        // corners are exactly axis aligned
        assertEquals(r.x[0], r.x[3], 0.001f)
        assertEquals(r.y[0], r.y[1], 0.001f)
    }

    @Test
    fun roughSquareBecomesSquare() {
        val (x, y) = poly(Pair(100f, 100f), Pair(300f, 100f), Pair(300f, 300f), Pair(100f, 300f))
        assertEquals("square", ShapeRecognizer.recognize(x, y, 10f)!!.name)
    }

    @Test
    fun triangleIsRecognised() {
        val (x, y) = poly(Pair(200f, 80f), Pair(340f, 300f), Pair(60f, 300f))
        val r = ShapeRecognizer.recognize(x, y, 10f)
        assertNotNull(r)
        assertEquals("triangle", r!!.name)
        assertEquals(4, r.x.size)
    }

    @Test
    fun squareOffersCircleAsTheNextCandidateAndViceVersa() {
        val (sx, sy) = poly(Pair(100f, 100f), Pair(300f, 100f), Pair(300f, 300f), Pair(100f, 300f))
        val sq = ShapeRecognizer.candidates(sx, sy, 10f).map { it.name }
        assertEquals(listOf("square", "circle"), sq)

        val n = 90
        val cx = FloatArray(n) { jit(200f + 80f * cos(2 * PI * it / n).toFloat(), 2f) }
        val cy = FloatArray(n) { jit(300f + 80f * sin(2 * PI * it / n).toFloat(), 2f) }
        val ci = ShapeRecognizer.candidates(cx, cy, 10f).map { it.name }
        assertEquals(listOf("circle", "square"), ci)
    }

    @Test
    fun linesOfferNoAlternatives() {
        val x = FloatArray(30) { 20f + it * 9f }
        val y = FloatArray(30) { jit(100f, 1f) }
        assertEquals(1, ShapeRecognizer.candidates(x, y, 10f).size)
    }

    @Test
    fun almostHorizontalStrokeSnapsToHorizontalLine() {
        val x = FloatArray(40) { 50f + it * 8f }
        val y = FloatArray(40) { jit(200f + it * 0.3f, 1.5f) }
        val r = ShapeRecognizer.recognize(x, y, 10f)
        assertNotNull(r)
        assertEquals("line", r!!.name)
        assertEquals(r.y[0], r.y[1], 0.0001f)
    }

    private fun seg(x0: Float, y0: Float, x1: Float, y1: Float) =
        Ink(floatArrayOf(x0, x1), floatArrayOf(y0, y1), floatArrayOf(1f, 1f), 0xFF000000.toInt(), 3f, false)

    @Test
    fun blockLettersWithShortBarsStayOnOneLine() {
        // "HI": the I's top bar sits at the very top of the line and used to split off alone.
        val strokes = listOf(
            seg(300f, 700f, 300f, 950f), seg(450f, 700f, 450f, 950f), seg(300f, 825f, 450f, 825f),
            seg(560f, 700f, 700f, 700f), seg(630f, 700f, 630f, 950f), seg(560f, 950f, 700f, 950f),
        )
        assertEquals(1, groupIntoLines(strokes).size)
    }

    @Test
    fun separatedRowsBecomeSeparateLines() {
        val strokes = listOf(
            seg(100f, 100f, 100f, 160f), seg(140f, 100f, 140f, 160f),
            seg(100f, 300f, 100f, 360f), seg(140f, 300f, 140f, 360f),
        )
        val lines = groupIntoLines(strokes)
        assertEquals(2, lines.size)
        assertTrue(lines[0][0].bounds.top < lines[1][0].bounds.top)
    }

    @Test
    fun squiggleAndTinyMarksAreNotConverted() {
        val x = FloatArray(60) { it * 6f }
        val y = FloatArray(60) { 40f * sin(it * 0.5f) }
        assertNull(ShapeRecognizer.recognize(x, y, 10f))
        val tx = floatArrayOf(0f, 1f, 2f, 3f, 4f)
        val ty = floatArrayOf(0f, 0f, 1f, 0f, 1f)
        assertTrue(ShapeRecognizer.recognize(tx, ty, 10f) == null)
    }
}
