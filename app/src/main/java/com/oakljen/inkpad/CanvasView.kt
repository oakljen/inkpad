package com.oakljen.inkpad

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.hypot

enum class Tool { PEN, MARKER, ERASER, LASSO }

val ACCENT = Color(0xFF3F51B5)

class ToolState {
    var tool by mutableStateOf(Tool.PEN)
    var color by mutableIntStateOf(0xFF1A1A1A.toInt())
    var penSize by mutableFloatStateOf(3f)
    var markerSize by mutableFloatStateOf(18f)
    var eraserSize by mutableFloatStateOf(14f)
    var fingerDraws by mutableStateOf(false)
    /** false = erase whole strokes, true = erase only what the circle touches. */
    var eraserPartial by mutableStateOf(false)
    /** Hold the pen still at the end of a stroke to snap it to a clean shape. */
    var snapShapes by mutableStateOf(true)

    var size: Float
        get() = when (tool) { Tool.PEN -> penSize; Tool.MARKER -> markerSize; else -> eraserSize }
        set(v) { when (tool) { Tool.PEN -> penSize = v; Tool.MARKER -> markerSize = v; else -> eraserSize = v } }
}

private enum class Mode { NONE, DRAW, ERASE, LASSO, MOVE, SCALE }

/** Per-page transient interaction state (live stroke, selection, eraser sweep). */
class CanvasState {
    var selected by mutableStateOf<Set<Ink>>(emptySet())
    var selRect by mutableStateOf<Rect?>(null)
    var erased by mutableStateOf<Set<Ink>>(emptySet())
    var selDx by mutableFloatStateOf(0f)
    var selDy by mutableFloatStateOf(0f)
    var selScale by mutableFloatStateOf(1f)
    var liveTick by mutableIntStateOf(0)

    val lasso = ArrayList<Offset>()

    /** Eraser ring shown while erasing (world coords). */
    var eraserPos by mutableStateOf<Offset?>(null)
    var eraserRadius by mutableFloatStateOf(0f)

    /** True while the S Pen button (or the pen's eraser end) is active, even when hovering. */
    var penButtonDown by mutableStateOf(false)
    /** Counts strokes begun (pen-down); the UI collapses its bottom-left panel when this changes. */
    var strokeStarts by mutableStateOf(0)
    /** Pen position in screen px while hovering or touching (null when out of range). */
    var hoverPos by mutableStateOf<Offset?>(null)

    /** Working stroke list while partial-erasing; drawn instead of page.strokes. */
    var live by mutableStateOf<List<Ink>?>(null)
    private var partial = false

    // ---- shape preview (hold the pen still at the end of a stroke) ----
    /** Ghost of the shape the stroke will become if the pen is lifted now; null when not previewing. */
    var previewResult by mutableStateOf<ShapeRecognizer.Result?>(null)
        private set
    private var previewIdx by mutableIntStateOf(0)
    private var cands: List<ShapeRecognizer.Result> = emptyList()
    private var previewAvgP = 1f

    val previewing: Boolean get() = previewResult != null
    val hasAlternatives: Boolean get() = cands.size > 1
    val liveStrokeWidth: Float get() = liveWidth

    /** e.g. "Square · keep holding for Circle". Null when not previewing. */
    val previewLabel: String?
        get() {
            val cur = previewResult ?: return null
            val next = cands.getOrNull((previewIdx + 1) % maxOf(cands.size, 1))
            val name = cur.name.replaceFirstChar { it.uppercase() }
            return if (cands.size > 1 && next != null) "$name · keep holding for ${next.name.replaceFirstChar { it.uppercase() }}" else name
        }

    /** Starts previewing the best shape for the live stroke. Returns false if it doesn't look like a shape. */
    fun startPreview(minDiagWorld: Float): Boolean {
        if (mode != Mode.DRAW || ln < 6) return false
        val c = ShapeRecognizer.candidates(lx.copyOf(ln), ly.copyOf(ln), minDiagWorld)
        if (c.isEmpty()) return false
        var avg = 0f
        for (i in 0 until ln) avg += lp[i]
        previewAvgP = avg / ln
        cands = c
        previewIdx = 0
        previewResult = c[0]
        liveTick++
        return true
    }

    /** Switches the preview to the next candidate shape (e.g. square -> circle). */
    fun cyclePreview(): Boolean {
        if (previewResult == null || cands.size < 2) return false
        previewIdx = (previewIdx + 1) % cands.size
        previewResult = cands[previewIdx]
        liveTick++
        return true
    }

    /** Drops the preview; the stroke carries on as freehand ink. */
    fun cancelPreview() {
        if (previewResult == null) return
        previewResult = null
        cands = emptyList()
        liveTick++
    }

    /** Converts every selected freehand stroke that looks like a shape. Returns how many were converted. */
    fun convertSelectedToShapes(page: Page): Int {
        val sel = selected
        if (sel.isEmpty()) return 0
        var count = 0
        val newSel = ArrayList<Ink>()
        val out = page.strokes.map { ink ->
            if (ink in sel && ink.text == null) {
                val r = ShapeRecognizer.recognize(ink.x, ink.y, 0f)
                if (r != null) {
                    count++
                    var avg = 0f
                    for (v in ink.p) avg += v
                    avg /= ink.n
                    Ink(r.x, r.y, FloatArray(r.x.size) { avg }, ink.color, ink.width, ink.hl).also { newSel += it }
                } else { newSel += ink; ink }
            } else ink
        }
        if (count > 0) {
            page.commit(out)
            selected = newSel.toHashSet()
            selRect = unionBounds(newSel)
        }
        return count
    }

    /** Replaces the selected strokes with a typed text element at the same spot. */
    fun replaceSelectionWithText(page: Page, text: String, fontSize: Float) {
        val sel = selected
        val r = selRect ?: return
        if (sel.isEmpty() || text.isBlank()) return
        val first = page.strokes.firstOrNull { it in sel }
        val t = Ink(
            floatArrayOf(r.left), floatArrayOf(r.top + fontSize * 0.9f), floatArrayOf(1f),
            first?.color ?: 0xFF1A1A1A.toInt(), fontSize, false, text,
        )
        page.commit(page.strokes.filter { it !in sel } + t)
        selected = setOf(t)
        selRect = t.bounds
    }

    /** Swaps one text element's content (keeps position, size, colour). */
    fun editText(page: Page, old: Ink, newText: String) {
        if (old.text == null || newText.isBlank()) return
        val n = Ink(old.x, old.y, old.p, old.color, old.width, false, newText)
        page.commit(page.strokes.map { if (it === old) n else it })
        selected = setOf(n)
        selRect = n.bounds
    }

    private var mode = Mode.NONE
    private var lx = FloatArray(256)
    private var ly = FloatArray(256)
    private var lp = FloatArray(256)
    private var ln = 0
    private var liveColor = 0
    private var liveWidth = 1f
    private var liveHl = false
    private var eraserR = 10f
    private var lastErase = Offset.Zero
    private var startW = Offset.Zero
    private var anchor = Offset.Zero
    private var startDist = 1f
    private var lastP = 1f

    /** Size of the drawing area in px, set by the canvas. */
    var viewW by mutableFloatStateOf(0f)
    var viewH by mutableFloatStateOf(0f)

    /** Fit the A4 sheet to the width of the screen (or reset to 100% for infinite pages). */
    fun fitView(page: Page, sheet: Rect?, dens: Float) {
        if (viewW <= 0f) return
        if (sheet == null) {
            page.zoom = Scale.z100; page.panX = 0f; page.panY = 0f
        } else {
            val z = fitZoomFor(viewW, sheet.width, dens, Scale.z100)
            page.zoom = z
            val (px, py) = fitPanFor(viewW, sheet, dens, z)
            page.panX = px; page.panY = py
        }
        page.viewInit = true
    }

    /** Zoom to real paper size (100%), keeping whatever is at the centre of the screen in place. */
    fun realSize(page: Page) {
        val z0 = page.zoom
        val z1 = Scale.z100
        val cx = viewW / 2f
        val cy = viewH / 2f
        val wx = (cx - page.panX) / z0
        val wy = (cy - page.panY) / z0
        page.zoom = z1
        page.panX = cx - wx * z1
        page.panY = cy - wy * z1
    }

    fun selectAll(page: Page) {
        val all = page.strokes
        selected = all.toHashSet()
        selRect = unionBounds(all)
        selDx = 0f; selDy = 0f; selScale = 1f
    }

    fun clearSelection() {
        selected = emptySet(); selRect = null
        selDx = 0f; selDy = 0f; selScale = 1f
    }

    fun liveInk(): Ink? {
        if (mode != Mode.DRAW || ln == 0) return null
        return Ink(lx.copyOf(ln), ly.copyOf(ln), lp.copyOf(ln), liveColor, liveWidth, liveHl)
    }

    private fun addPoint(x: Float, y: Float, p: Float) {
        if (ln == lx.size) {
            lx = lx.copyOf(ln * 2); ly = ly.copyOf(ln * 2); lp = lp.copyOf(ln * 2)
        }
        lx[ln] = x; ly[ln] = y; lp[ln] = p; ln++
    }

    private fun world(page: Page, s: Offset) = Offset((s.x - page.panX) / page.zoom, (s.y - page.panY) / page.zoom)

    fun begin(page: Page, ts: ToolState, tool: Tool, dens: Float, screen: Offset, pressure: Float) {
        val w = world(page, screen)
        lastP = pressure
        when (tool) {
            Tool.PEN, Tool.MARKER -> {
                mode = Mode.DRAW
                previewResult = null
                cands = emptyList()
                ln = 0
                liveColor = ts.color
                liveHl = tool == Tool.MARKER
                liveWidth = (if (liveHl) ts.markerSize else ts.penSize) * dens / page.zoom
                addPoint(w.x, w.y, if (liveHl) 1f else pressure)
            }
            Tool.ERASER -> {
                mode = Mode.ERASE
                eraserR = ts.eraserSize * dens / page.zoom
                erased = emptySet()
                partial = ts.eraserPartial
                live = if (partial) page.strokes else null
                lastErase = w
                eraserRadius = eraserR
                eraserPos = w
                eraseSeg(page, w, w)
            }
            Tool.LASSO -> {
                val r = selRect
                if (selected.isNotEmpty() && r != null) {
                    val handle = Offset(r.right, r.bottom) * page.zoom + Offset(page.panX, page.panY)
                    val d = hypot(handle.x - screen.x, handle.y - screen.y)
                    if (d < 32f * dens) {
                        mode = Mode.SCALE
                        anchor = r.topLeft
                        startDist = hypot(r.right - r.left, r.bottom - r.top).coerceAtLeast(1f)
                        selScale = 1f
                    } else if (r.contains(w)) {
                        mode = Mode.MOVE
                        startW = w
                        selDx = 0f; selDy = 0f
                    } else {
                        clearSelection()
                        mode = Mode.LASSO
                        lasso.clear(); lasso.add(w)
                    }
                } else {
                    mode = Mode.LASSO
                    lasso.clear(); lasso.add(w)
                }
            }
        }
        liveTick++
    }

    fun move(page: Page, screen: Offset, pressure: Float) {
        val w = world(page, screen)
        when (mode) {
            Mode.DRAW -> {
                val minD = 0.4f / page.zoom
                if (ln == 0 || hypot(w.x - lx[ln - 1], w.y - ly[ln - 1]) >= minD) {
                    addPoint(w.x, w.y, if (liveHl) 1f else pressure)
                }
            }
            Mode.ERASE -> { eraseSeg(page, lastErase, w); lastErase = w; eraserPos = w }
            Mode.LASSO -> lasso.add(w)
            Mode.MOVE -> { selDx = w.x - startW.x; selDy = w.y - startW.y }
            Mode.SCALE -> {
                val d = hypot(w.x - anchor.x, w.y - anchor.y)
                selScale = (d / startDist).coerceIn(0.1f, 10f)
            }
            Mode.NONE -> {}
        }
        liveTick++
    }

    fun end(page: Page) {
        when (mode) {
            Mode.DRAW -> {
                val pr = previewResult
                val ink = if (pr != null) {
                    // Lifted while a shape preview was showing: keep the clean shape instead of the wobbly stroke.
                    Ink(pr.x, pr.y, FloatArray(pr.x.size) { previewAvgP }, liveColor, liveWidth, liveHl)
                } else liveInk()
                ink?.let { page.commit(page.strokes + it) }
                previewResult = null
                cands = emptyList()
                ln = 0
            }
            Mode.ERASE -> {
                if (partial) {
                    val l = live
                    if (l != null && l !== page.strokes) {
                        page.commit(l)
                        val keep = l.toHashSet()
                        if (selected.any { it !in keep }) clearSelection()
                    }
                    live = null
                } else if (erased.isNotEmpty()) {
                    val gone = erased
                    page.commit(page.strokes.filter { it !in gone })
                    if (selected.any { it in gone }) clearSelection()
                }
                erased = emptySet()
            }
            Mode.LASSO -> {
                val poly = lasso.toList()
                lasso.clear()
                if (poly.size >= 3) {
                    val picked = page.strokes.filter { insideEnough(it, poly) }
                    selected = picked.toSet()
                    selRect = unionBounds(picked)
                } else clearSelection()
            }
            Mode.MOVE, Mode.SCALE -> commitTransform(page)
            Mode.NONE -> {}
        }
        mode = Mode.NONE
        eraserPos = null
        liveTick++
    }

    fun cancel() {
        mode = Mode.NONE
        previewResult = null
        cands = emptyList()
        eraserPos = null
        live = null
        ln = 0
        erased = emptySet()
        lasso.clear()
        selDx = 0f; selDy = 0f; selScale = 1f
        liveTick++
    }

    private fun insideEnough(ink: Ink, poly: List<Offset>): Boolean {
        if (ink.text != null) return pointInPoly(ink.bounds.center.x, ink.bounds.center.y, poly)
        var inside = 0
        for (i in 0 until ink.n) if (pointInPoly(ink.x[i], ink.y[i], poly)) inside++
        return inside * 2 >= ink.n
    }

    private fun eraseSeg(page: Page, a: Offset, b: Offset) {
        if (partial) {
            val cur = live ?: return
            var res: ArrayList<Ink>? = null
            for ((idx, ink) in cur.withIndex()) {
                if (ink.hitsSegment(a.x, a.y, b.x, b.y, eraserR)) {
                    if (res == null) res = ArrayList<Ink>(cur.size + 4).also { it.addAll(cur.subList(0, idx)) }
                    res.addAll(ink.cut(a.x, a.y, b.x, b.y, eraserR))
                } else res?.add(ink)
            }
            if (res != null) live = res
            return
        }
        var hit: MutableSet<Ink>? = null
        for (ink in page.strokes) {
            if (ink in erased) continue
            if (ink.hitsSegment(a.x, a.y, b.x, b.y, eraserR)) {
                if (hit == null) hit = HashSet()
                hit.add(ink)
            }
        }
        if (hit != null) erased = erased + hit
    }

    private fun commitTransform(page: Page) {
        val r = selRect ?: return
        val sel = selected
        val dx = selDx; val dy = selDy; val s = selScale
        selDx = 0f; selDy = 0f; selScale = 1f
        if (dx == 0f && dy == 0f && s == 1f) return
        val replaced = ArrayList<Ink>()
        val out = page.strokes.map {
            if (it in sel) it.transformed(dx, dy, s, r.left, r.top).also { n -> replaced += n } else it
        }
        page.commit(out)
        selected = replaced.toHashSet()
        selRect = unionBounds(replaced)
    }

    fun deleteSelected(page: Page) {
        val sel = selected
        if (sel.isEmpty()) return
        page.commit(page.strokes.filter { it !in sel })
        clearSelection()
    }

    fun duplicateSelected(page: Page) {
        val sel = selected
        if (sel.isEmpty()) return
        val copies = page.strokes.filter { it in sel }.map { it.transformed(32f, 32f, 1f, 0f, 0f) }
        page.commit(page.strokes + copies)
        selected = copies.toHashSet()
        selRect = unionBounds(copies)
    }
}

/** True when the S Pen side button (reported as the primary bit on a stylus) or a mouse right-click is held. */
fun PointerButtons.penBtn(t: PointerType): Boolean =
    t == PointerType.Stylus && (isPrimaryPressed || isPressed(1) || isPressed(5) || isPressed(6)) ||
        t == PointerType.Mouse && isSecondaryPressed

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CanvasArea(page: Page, ts: ToolState, cs: CanvasState, sheet: Rect?, modifier: Modifier = Modifier) {
    val dens = androidx.compose.ui.platform.LocalDensity.current.density
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    androidx.compose.runtime.LaunchedEffect(page, cs.viewW, sheet) {
        if (!page.viewInit && cs.viewW > 0f) cs.fitView(page, sheet, dens)
    }
    Canvas(
        modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { cs.viewW = it.width.toFloat(); cs.viewH = it.height.toFloat() }
            // Passive observer: tracks the pen while hovering so the UI can show the eraser the
            // moment the button is held, before the pen touches the screen.
            .pointerInput(cs) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        val ch = ev.changes.firstOrNull { it.type == PointerType.Stylus || it.type == PointerType.Eraser }
                            ?: continue
                        if (ev.type == PointerEventType.Exit) {
                            cs.hoverPos = null
                            cs.penButtonDown = false
                        } else {
                            cs.hoverPos = ch.position
                            cs.penButtonDown = ch.type == PointerType.Eraser || ev.buttons.penBtn(ch.type)
                        }
                    }
                }
            }
            .pointerInput(page, cs) {
                val dens = density
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val penLike =down.type == PointerType.Stylus || down.type == PointerType.Eraser ||
                        down.type == PointerType.Mouse
                    val drawing = penLike || (ts.fingerDraws && down.type == PointerType.Touch)
                    var switchToPan = false
                    if (drawing) {
                        // The S Pen side button reaches us as the *primary* button bit on a Stylus
                        // pointer (verified on the Tab S9 FE+ with logging). Other bits kept as fallbacks.
                        var erasingNow = down.type == PointerType.Eraser || currentEvent.buttons.penBtn(down.type)
                        val tool = if (erasingNow) Tool.ERASER else ts.tool
                        fun pr(t: PointerType, p: Float) =
                            if (t == PointerType.Stylus) p.coerceIn(0.05f, 1f) else 1f
                        var lastPr = pr(down.type, down.pressure)
                        cs.begin(page, ts, tool, dens, down.position, lastPr)
                        cs.strokeStarts++ // after begin: the first point is already recorded where the pen touched
                        // Hold-to-snap: pen still at the end of a stroke -> a faint preview of the clean shape
                        // appears; lift to keep it, keep holding to cycle (square -> circle), move to cancel.
                        var anchor = down.position
                        var anchorAt = System.currentTimeMillis()
                        val holdMs = 250L      // still this long -> show the preview
                        val cycleMs = 450L     // still this much longer -> next candidate shape
                        val moveTol = 6f * dens
                        while (true) {
                            val armed = ts.snapShapes && !erasingNow &&
                                (ts.tool == Tool.PEN || ts.tool == Tool.MARKER)
                            val ev = if (armed) {
                                val wait = if (cs.previewing) cycleMs else holdMs
                                val remaining = wait - (System.currentTimeMillis() - anchorAt)
                                withTimeoutOrNull(remaining.coerceAtLeast(1L)) { awaitPointerEvent() }
                            } else awaitPointerEvent()
                            if (ev == null) {
                                if (!cs.previewing) {
                                    if (cs.startPreview(24f * dens / page.zoom)) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        anchorAt = System.currentTimeMillis()
                                    } else anchorAt = Long.MAX_VALUE / 2 // not a shape: wait for movement
                                } else if (cs.hasAlternatives) {
                                    cs.cyclePreview()
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    anchorAt = System.currentTimeMillis()
                                } else anchorAt = Long.MAX_VALUE / 2
                                continue
                            }
                            ev.changes.firstOrNull { it.id == down.id }?.let { c ->
                                if (hypot(c.position.x - anchor.x, c.position.y - anchor.y) > moveTol) {
                                    anchor = c.position
                                    anchorAt = System.currentTimeMillis()
                                    cs.cancelPreview() // pen moved on: keep drawing freehand
                                }
                            }
                            if (down.type == PointerType.Touch && ev.changes.count { it.pressed } > 1) {
                                cs.cancel()
                                switchToPan = true
                                break
                            }
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) {
                                cs.end(page)
                                break
                            }
                            val cur = pr(ch.type, ch.pressure)
                            // Button pressed part-way through a stroke: drop the partial stroke and erase.
                            if (!erasingNow && ev.buttons.penBtn(ch.type)) {
                                erasingNow = true
                                cs.cancel()
                                cs.begin(page, ts, Tool.ERASER, dens, ch.position, cur)
                                lastPr = cur
                                ch.consume()
                                continue
                            }
                            val hist = ch.historical
                            hist.forEachIndexed { k, h ->
                                val t = (k + 1f) / (hist.size + 1f)
                                cs.move(page, h.position, lastPr + (cur - lastPr) * t)
                            }
                            cs.move(page, ch.position, cur)
                            lastPr = cur
                            ch.consume()
                        }
                        if (!switchToPan) return@awaitEachGesture
                    }
                    // Finger pan / pinch-zoom. `raw` is the zoom the fingers asked for; the page shows it snapped.
                    var raw = page.zoom
                    var snapNear = false
                    val fit = fitZoomFor(cs.viewW, sheet?.width, dens, Scale.z100)
                    do {
                        val ev = awaitPointerEvent()
                        if (ev.changes.any { it.type == PointerType.Stylus }) break
                        val zoom = ev.calculateZoom()
                        val pan = ev.calculatePan()
                        val c = ev.calculateCentroid(useCurrent = true)
                        if ((zoom != 1f || pan != Offset.Zero) && c.isSpecified) {
                            val z0 = page.zoom
                            raw = (raw * zoom).coerceIn(0.05f, 30f)
                            val z1 = snapZoom(raw, fit)
                            val near = z1 == fit && raw != fit
                            if (near && !snapNear) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            snapNear = near || raw == fit
                            val prev = c - pan
                            val wx = (prev.x - page.panX) / z0
                            val wy = (prev.y - page.panY) / z0
                            page.zoom = z1
                            page.panX = c.x - wx * z1
                            page.panY = c.y - wy * z1
                            // On the detent (pinching), also land on the same position the page has when it opens fitted.
                            val (sx, sy) = snapPan(zoom != 1f && z1 == fit, Pair(page.panX, page.panY), fitPanFor(cs.viewW, sheet, dens, z1))
                            page.panX = sx; page.panY = sy
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            },
    ) {
        cs.liveTick // subscribe: redraw on live-stroke / selection changes
        val z = page.zoom
        val ox = page.panX
        val oy = page.panY
        val vis = Rect(-ox / z, -oy / z, (size.width - ox) / z, (size.height - oy) / z)
        val d = density
        withTransform({
            translate(ox, oy)
            scale(z, z, Offset.Zero)
        }) {
            if (sheet == null) {
                drawPaper(page.paper, page.pattern, vis, z)
            } else {
                drawRect(UiCanvasSurround, vis.topLeft, vis.size)
                for (i in 1..4) {
                    val e = i * 1.6f * d / z
                    drawRect(
                        Color(0x12000000),
                        Offset(sheet.left - e, sheet.top - e + 3f * d / z),
                        Size(sheet.width + 2 * e, sheet.height + 2 * e),
                    )
                }
                if (vis.overlaps(sheet)) drawPaper(page.paper, page.pattern, vis.intersect(sheet), z)
                drawPageDate(page.dateMs, page.paper, sheet)
            }
            val sel = cs.selected
            val er = cs.erased
            val strokes = cs.live ?: page.strokes
            for (ink in strokes) {
                if (ink in er || ink in sel) continue
                if (!ink.bounds.overlaps(vis)) continue
                drawInk(ink)
            }
            val r = cs.selRect
            if (sel.isNotEmpty() && r != null) {
                withTransform({
                    translate(cs.selDx + r.left, cs.selDy + r.top)
                    scale(cs.selScale, cs.selScale, Offset.Zero)
                    translate(-r.left, -r.top)
                }) {
                    for (ink in strokes) if (ink in sel) drawInk(ink)
                }
                val s = cs.selScale
                val tl = Offset(r.left + cs.selDx, r.top + cs.selDy)
                val sz = Size(r.width * s, r.height * s)
                drawRect(
                    ACCENT, tl, sz,
                    style = Stroke(
                        width = 1.6f * d / z,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f * d / z, 7f * d / z)),
                    ),
                )
                val hc = Offset(tl.x + sz.width, tl.y + sz.height)
                drawCircle(ACCENT, 11f * d / z, hc)
                drawCircle(Color.White, 5f * d / z, hc)
            }
            cs.liveInk()?.let { drawInk(it, it.buildChunks()) }
            cs.previewResult?.let { r ->
                // Faint ghost of the clean shape; it replaces the stroke if the pen is lifted now.
                val ghost = Path()
                ghost.moveTo(r.x[0], r.y[0])
                for (i in 1 until r.x.size) ghost.lineTo(r.x[i], r.y[i])
                drawPath(
                    ghost, ACCENT.copy(alpha = 0.45f),
                    style = Stroke(
                        width = maxOf(cs.liveStrokeWidth, 3f * d / z),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round,
                    ),
                )
            }
            val touching = cs.eraserPos
            if (touching != null) {
                drawCircle(Color(0x33E53935), cs.eraserRadius, touching)
                drawCircle(Color(0xFFE53935), cs.eraserRadius, touching, style = Stroke(width = 2f * d / z))
            } else {
                // Hovering: show the eraser ring whenever the eraser is (or is about to be) active.
                val hp = cs.hoverPos
                if (hp != null && (cs.penButtonDown || ts.tool == Tool.ERASER)) {
                    val wp = Offset((hp.x - ox) / z, (hp.y - oy) / z)
                    val rad = ts.eraserSize * d / z
                    drawCircle(Color(0x22E53935), rad, wp)
                    drawCircle(
                        Color(0xFFE53935), rad, wp,
                        style = Stroke(
                            width = 2f * d / z,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f * d / z, 6f * d / z)),
                        ),
                    )
                }
            }
            if (cs.lasso.size > 1) {
                val path = Path()
                path.moveTo(cs.lasso[0].x, cs.lasso[0].y)
                for (i in 1 until cs.lasso.size) path.lineTo(cs.lasso[i].x, cs.lasso[i].y)
                path.close()
                drawPath(path, ACCENT.copy(alpha = 0.08f), style = Fill)
                drawPath(
                    path, ACCENT,
                    style = Stroke(
                        width = 1.8f * d / z,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f * d / z, 6f * d / z)),
                    ),
                )
            }
        }
    }
}

/** Zoom that fits the page to the screen width (100% for an endless page). */
fun fitZoomFor(viewW: Float, sheetWidth: Float?, dens: Float, z100: Float): Float =
    if (sheetWidth == null) z100 else ((viewW - 40f * dens) / sheetWidth).coerceIn(0.05f, 30f)

/** Within `tol` (8%) of `target`, snap exactly to it; otherwise leave the zoom alone. */
fun snapZoom(z: Float, target: Float, tol: Float = 0.08f): Float =
    if (target > 0f && kotlin.math.abs(z / target - 1f) <= tol) target else z

/** Where the page sits when fitted and centred, as at open: pan for a given zoom. Endless pages sit at the origin. */
fun fitPanFor(viewW: Float, sheet: Rect?, dens: Float, z: Float): Pair<Float, Float> =
    if (sheet == null) Pair(0f, 0f)
    else Pair((viewW - sheet.width * z) / 2f - sheet.left * z, 88f * dens - sheet.top * z)

/** Pan after a pinch: at the zoom detent the page snaps to its fitted position, otherwise it stays where it is. */
fun snapPan(zoomSnapped: Boolean, pan: Pair<Float, Float>, fitPan: Pair<Float, Float>): Pair<Float, Float> =
    if (zoomSnapped) fitPan else pan

/** Which bottom chip is expanded; only one at a time. */
enum class Panel { NONE, PEN, ZOOM }

/** What one bottom control shows: its chip alone, its full panel, or (top bar open) today's always-visible control. */
enum class BottomControls { CHIP, PANEL, ALWAYS }

fun bottomControls(topBarFolded: Boolean, expanded: Panel, mine: Panel): BottomControls =
    if (!topBarFolded) BottomControls.ALWAYS else if (expanded == mine) BottomControls.PANEL else BottomControls.CHIP

/** Tapping a chip opens its panel (closing the other one); tapping the open one closes it. */
fun togglePanel(current: Panel, tapped: Panel): Panel = if (current == tapped) Panel.NONE else tapped

/** The panel stays as it is unless a stroke has begun since last looked at; then it collapses. */
fun panelAfterStroke(expanded: Panel, strokeStartsSeen: Int, strokeStartsNow: Int): Panel =
    if (strokeStartsNow != strokeStartsSeen) Panel.NONE else expanded
