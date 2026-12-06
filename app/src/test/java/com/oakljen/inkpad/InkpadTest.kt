package com.oakljen.inkpad

import androidx.compose.ui.geometry.Rect
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InkpadTest {
    private fun ink(x0: Float, y0: Float, x1: Float, y1: Float, hl: Boolean = false) =
        Ink(floatArrayOf(x0, x1), floatArrayOf(y0, y1), floatArrayOf(0.5f, 0.9f), 0xFF112233.toInt(), 4f, hl)

    @Test
    fun storeRoundTripKeepsPagesStrokesAndView() {
        val nb = Notebook.blank()
        nb.pages[0].commit(listOf(ink(0f, 0f, 10f, 20f), ink(5f, 5f, 50f, 60f, hl = true)))
        nb.pages[0].zoom = 2.5f
        nb.pages[0].panX = 33f
        nb.addPageAfterCurrent()
        nb.pages[1].pattern = Page.PATTERN_DOTS
        nb.pages[1].paper = 2

        val bytes = ByteArrayOutputStream().also { Store.write(nb, it) }.toByteArray()
        val back = Store.read(ByteArrayInputStream(bytes))

        assertEquals(2, back.pages.size)
        assertEquals(1, back.current)
        val p0 = back.pages[0]
        assertEquals(2, p0.strokes.size)
        assertEquals(2.5f, p0.zoom, 0f)
        assertEquals(33f, p0.panX, 0f)
        assertEquals(10f, p0.strokes[0].x[1], 0f)
        assertEquals(0.9f, p0.strokes[0].p[1], 0f)
        assertTrue(p0.strokes[1].hl)
        assertEquals(0xFF112233.toInt(), p0.strokes[0].color)
        assertEquals(Page.PATTERN_DOTS, back.pages[1].pattern)
        assertEquals(2, back.pages[1].paper)
    }

    @Test
    fun notebookMetadataSurvivesRoundTrip() {
        val nb = Notebook.blank("Maths", COVER_COLORS[3], FORMAT_A4_LANDSCAPE, Page.PATTERN_GRID, 1)
        val back = Store.read(ByteArrayInputStream(ByteArrayOutputStream().also { Store.write(nb, it) }.toByteArray()))
        assertEquals("Maths", back.title)
        assertEquals(COVER_COLORS[3], back.color)
        assertEquals(FORMAT_A4_LANDSCAPE, back.format)
        assertEquals(Page.PATTERN_GRID, back.pages[0].pattern)
        assertEquals(1, back.pages[0].paper)
    }

    @Test
    fun version1FilesStillLoadAsInfiniteNotebooks() {
        // Hand-built v1 file: magic, version 1, 1 page, current 0, page(pattern, paper, pan, pan, zoom, 0 strokes).
        val out = ByteArrayOutputStream()
        java.io.DataOutputStream(out).apply {
            writeInt(0x494E4B50); writeInt(1); writeInt(1); writeInt(0)
            writeInt(2); writeInt(0); writeFloat(5f); writeFloat(6f); writeFloat(2f); writeInt(0)
        }
        val nb = Store.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(FORMAT_INFINITE, nb.format)
        assertEquals(1, nb.pages.size)
        assertEquals(Page.PATTERN_GRID, nb.pages[0].pattern)
        assertTrue(nb.pages[0].viewInit)
    }

    @Test
    fun a4SheetsExportAsRealA4Pdfs() {
        val p = sheetFor(FORMAT_A4_PORTRAIT)!!
        val (w, h, _) = Exporter.pdfPage(p)
        assertEquals(595, w)
        assertEquals(841, h) // 595 x 842 pt A4, within a point of rounding
        val l = sheetFor(FORMAT_A4_LANDSCAPE)!!
        val (lw, lh, _) = Exporter.pdfPage(l, Exporter.PDF_WIDTH_LANDSCAPE)
        assertEquals(842, lw)
        assertTrue(lh in 594..595)
    }

    @Test
    fun syncFileNamesAreSafeAndUnique() {
        assertEquals("Maths.pdf", syncFileName("Maths", "abcd1234", emptySet()))
        assertEquals("a_b_c.pdf", syncFileName("a/b:c", "abcd1234", emptySet()))
        assertEquals("Notebook.pdf", syncFileName("  ...  ", "abcd1234", emptySet()))
        // a second notebook with the same title gets a short id suffix instead of overwriting the first
        assertEquals("Maths (abcd).pdf", syncFileName("Maths", "abcd1234", setOf("maths.pdf")))
    }

    @Test
    fun backupFileNamesRoundTripTheNotebookId() {
        val name = backupFileName("Maths / Year 2", "1a21ffd4fb9157f")
        assertEquals("Maths _ Year 2 (1a21ffd4fb9157f).inkpad", name)
        assertEquals("1a21ffd4fb9157f", parseBackupId(name))
        assertEquals(null, parseBackupId("random.inkpad"))
        assertEquals(null, parseBackupId("Maths (12).inkpad")) // too short to be one of our ids
    }

    @Test
    fun undoRedoRestoresStrokes() {
        val page = Page()
        page.commit(listOf(ink(0f, 0f, 1f, 1f)))
        page.commit(page.strokes + ink(2f, 2f, 3f, 3f))
        assertEquals(2, page.strokes.size)
        page.undo()
        assertEquals(1, page.strokes.size)
        page.redo()
        assertEquals(2, page.strokes.size)
        assertFalse(page.canRedo)
    }

    @Test
    fun pdfPageIsA4WidthAndCappedHeight() {
        val (w, h, s) = Exporter.pdfPage(Rect(0f, 0f, 1190f, 800f))
        assertEquals(595, w)
        assertEquals(400, h)
        assertEquals(0.5f, s, 0.001f)
        val (_, tallH, _) = Exporter.pdfPage(Rect(0f, 0f, 100f, 100000f))
        assertTrue(tallH <= Exporter.PDF_MAX_HEIGHT)
    }

    @Test
    fun contentRectPadsInkBoundsAndDefaultsWhenEmpty() {
        val r = Exporter.contentRect(listOf(ink(0f, 0f, 100f, 100f)), pad = 10f)
        assertTrue(r.left < -10f && r.right > 110f)
        val empty = Exporter.contentRect(emptyList())
        assertEquals(1000f, empty.width, 0f)
    }

    @Test
    fun eraserHitsOnlyNearbyStrokes() {
        val i = ink(0f, 0f, 100f, 0f)
        assertTrue(i.hitsSegment(50f, 3f, 50f, 3f, 5f))
        assertFalse(i.hitsSegment(50f, 40f, 50f, 40f, 5f))
    }

    @Test
    fun partialEraseSplitsStrokeAroundTheCircle() {
        val line = Ink(floatArrayOf(0f, 200f), floatArrayOf(0f, 0f), floatArrayOf(1f, 1f), 0xFF000000.toInt(), 2f, false)
        val pieces = line.cut(100f, 0f, 100f, 0f, 10f)
        assertEquals(2, pieces.size)
        assertTrue(pieces[0].x.last() < 100f - 10f + 1f)
        assertTrue(pieces[1].x.first() > 100f + 10f - 1f)
        // Eraser far away leaves it whole.
        assertEquals(1, line.cut(100f, 50f, 100f, 50f, 10f).size)
        // Eraser covering the whole stroke removes it.
        assertEquals(0, line.cut(0f, 0f, 200f, 0f, 10f).size)
    }

    @Test
    fun fastEraserSwipeAcrossLongSegmentStillHits() {
        val line = Ink(floatArrayOf(0f, 400f), floatArrayOf(0f, 0f), floatArrayOf(1f, 1f), 0xFF000000.toInt(), 2f, false)
        assertTrue(line.hitsSegment(200f, -30f, 200f, 30f, 5f))
    }

    @Test
    fun transformScalesWidthAndMovesPoints() {
        val t = ink(10f, 10f, 20f, 10f).transformed(5f, 0f, 2f, 10f, 10f)
        assertEquals(15f, t.x[0], 0.001f)
        assertEquals(35f, t.x[1], 0.001f)
        assertEquals(8f, t.width, 0.001f)
    }

    @Test
    fun screenSheetMatchesPhysicalScreen() {
        // 2560x1600 px at 240 dpi = 10.67 x 6.67 in = 1024 x 640 world units.
        val r = screenSheet(2560, 1600, 240f, 240f)
        assertEquals(1024f, r.width, 0.01f)
        assertEquals(640f, r.height, 0.01f)
        val p = screenSheet(1600, 2560, 240f, 240f)
        assertEquals(640f, p.width, 0.01f)
        assertEquals(FORMAT_SCREEN, Notebook.blank().format)
    }

    @Test
    fun zoomSnapsToFitWithinEightPercent() {
        val fit = fitZoomFor(1600f, 1100f, 2f, 2f) // (1600 - 80) / 1100
        assertEquals(1520f / 1100f, fit, 0.0001f)
        assertEquals(fit, snapZoom(fit * 1.05f, fit), 0f)
        assertEquals(fit, snapZoom(fit * 0.93f, fit), 0f)
        assertEquals(fit * 1.2f, snapZoom(fit * 1.2f, fit), 0f)
        assertEquals(fit * 0.8f, snapZoom(fit * 0.8f, fit), 0f)
        assertEquals(1.5f, fitZoomFor(1600f, null, 2f, 1.5f), 0f)
    }

    @Test
    fun themeChoiceSystemFollowsDevice() {
        assertTrue(isDarkTheme(THEME_SYSTEM, systemDark = true))
        assertFalse(isDarkTheme(THEME_SYSTEM, systemDark = false))
        assertFalse(isDarkTheme(THEME_LIGHT, systemDark = true))
        assertTrue(isDarkTheme(THEME_DARK, systemDark = false))
    }

    @Test
    fun panSnapsWithZoomToTheOpenFitPosition() {
        val sheet = androidx.compose.ui.geometry.Rect(0f, 0f, 1100f, 800f)
        val z = fitZoomFor(1600f, sheet.width, 2f, 2f)
        val fit = fitPanFor(1600f, sheet, 2f, z)
        assertEquals((1600f - 1100f * z) / 2f, fit.first, 0.001f) // centred sideways
        assertEquals(176f, fit.second, 0.001f) // 88dp below the top at density 2
        val drifted = Pair(fit.first + 37f, fit.second - 12f)
        assertEquals(fit, snapPan(true, drifted, fit))
        assertEquals(drifted, snapPan(false, drifted, fit))
        assertEquals(Pair(0f, 0f), fitPanFor(1600f, null, 2f, 1f))
    }

    @Test
    fun bottomControlsFollowTheTopBarAndPanel() {
        for (p in Panel.values()) for (m in listOf(Panel.PEN, Panel.ZOOM))
            assertEquals(BottomControls.ALWAYS, bottomControls(false, p, m))
        assertEquals(BottomControls.CHIP, bottomControls(true, Panel.NONE, Panel.PEN))
        assertEquals(BottomControls.CHIP, bottomControls(true, Panel.NONE, Panel.ZOOM))
        assertEquals(BottomControls.PANEL, bottomControls(true, Panel.PEN, Panel.PEN))
        assertEquals(BottomControls.CHIP, bottomControls(true, Panel.PEN, Panel.ZOOM)) // only one open at a time
        assertEquals(BottomControls.PANEL, bottomControls(true, Panel.ZOOM, Panel.ZOOM))
        assertEquals(BottomControls.CHIP, bottomControls(true, Panel.ZOOM, Panel.PEN))
    }

    @Test
    fun openingOnePanelClosesTheOther() {
        assertEquals(Panel.PEN, togglePanel(Panel.NONE, Panel.PEN))
        assertEquals(Panel.ZOOM, togglePanel(Panel.PEN, Panel.ZOOM))
        assertEquals(Panel.NONE, togglePanel(Panel.ZOOM, Panel.ZOOM))
    }

    @Test
    fun panelCollapsesOnPenDownOnly() {
        assertEquals(Panel.NONE, panelAfterStroke(Panel.PEN, 3, 4))
        assertEquals(Panel.NONE, panelAfterStroke(Panel.ZOOM, 3, 4))
        assertEquals(Panel.PEN, panelAfterStroke(Panel.PEN, 3, 3))
        assertEquals(Panel.NONE, panelAfterStroke(Panel.NONE, 3, 3))
    }
}
