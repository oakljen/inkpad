package com.oakljen.inkpad

import androidx.compose.ui.geometry.Rect
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneOffset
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

    private fun utcMs(year: Int, month: Int, day: Int, hour: Int = 10, min: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, min).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun newDayOpensFreshPageOnlyWhenDayFinishedAndCurrentHasDrawings() {
        val nb = Notebook.blank(pattern = Page.PATTERN_GRID, paper = 1)
        nb.pages[0].commit(listOf(ink(0f, 0f, 20f, 20f)))
        val day1Morning = utcMs(2026, 12, 1, 9, 0)
        val day1Night = utcMs(2026, 12, 1, 23, 59)
        val day2Morning = utcMs(2026, 12, 2, 0, 1)
        nb.modifiedAt = day1Morning

        // Same calendar day: keep the current page.
        assertFalse(nb.openFreshPageIfNewDay(day1Night, ZoneOffset.UTC))
        assertEquals(1, nb.pages.size)
        assertEquals(0, nb.current)

        // Next calendar day: add one fresh page with the same ruling and paper.
        assertTrue(nb.openFreshPageIfNewDay(day2Morning, ZoneOffset.UTC))
        assertEquals(2, nb.pages.size)
        assertEquals(1, nb.current)
        assertTrue(nb.pages[1].strokes.isEmpty())
        assertEquals(Page.PATTERN_GRID, nb.pages[1].pattern)
        assertEquals(1, nb.pages[1].paper)
        assertEquals(day2Morning, nb.modifiedAt)

        // Opening again on later days without drawing anything must NOT create more blank pages.
        assertFalse(nb.openFreshPageIfNewDay(utcMs(2026, 12, 3), ZoneOffset.UTC))
        assertFalse(nb.openFreshPageIfNewDay(utcMs(2026, 12, 20), ZoneOffset.UTC))
        assertEquals(2, nb.pages.size)
        assertEquals(1, nb.current)
    }

    @Test
    fun newDayDoesNotMassCreatePagesAfterLongGap() {
        val nb = Notebook.blank()
        nb.pages[0].commit(listOf(ink(0f, 0f, 10f, 10f)))
        nb.modifiedAt = utcMs(2026, 10, 1)

        // 45 days without opening: creates at most ONE fresh page.
        assertTrue(nb.openFreshPageIfNewDay(utcMs(2026, 11, 15), ZoneOffset.UTC))
        assertEquals(2, nb.pages.size)
        assertEquals(1, nb.current)
    }

    @Test
    fun newDayReusesEmptyLastPageAndAppendsAtEndWhenLookingAtOlderPage() {
        val nb = Notebook.blank()
        nb.pages[0].commit(listOf(ink(0f, 0f, 10f, 10f)))
        nb.addPageAfterCurrent() // empty page 2 at the end
        nb.current = 0 // user flipped back to page 1
        nb.modifiedAt = utcMs(2026, 12, 1)

        // Last page is already empty: switch to it instead of creating a 3rd page.
        assertTrue(nb.openFreshPageIfNewDay(utcMs(2026, 12, 2), ZoneOffset.UTC))
        assertEquals(2, nb.pages.size)
        assertEquals(1, nb.current)

        // Now draw on page 2, flip back to page 1, and advance a day -> appends page 3 at the end.
        nb.pages[1].commit(listOf(ink(5f, 5f, 15f, 15f)))
        nb.current = 0
        nb.modifiedAt = utcMs(2026, 12, 2)
        assertTrue(nb.openFreshPageIfNewDay(utcMs(2026, 12, 3), ZoneOffset.UTC))
        assertEquals(3, nb.pages.size)
        assertEquals(2, nb.current)
    }

    @Test
    fun newDaySkipsEmptyOrClearedNotebookAndIgnoresClockSkew() {
        val empty = Notebook.blank()
        empty.modifiedAt = utcMs(2026, 12, 1)
        assertFalse(empty.openFreshPageIfNewDay(utcMs(2026, 12, 5), ZoneOffset.UTC))
        assertEquals(1, empty.pages.size)

        // Draw then clear: page has no drawings left, so next day must not add a page.
        val cleared = Notebook.blank()
        cleared.pages[0].commit(listOf(ink(0f, 0f, 10f, 10f)))
        cleared.pages[0].commit(emptyList())
        cleared.modifiedAt = utcMs(2026, 12, 1)
        assertFalse(cleared.openFreshPageIfNewDay(utcMs(2026, 12, 2), ZoneOffset.UTC))
        assertEquals(1, cleared.pages.size)

        // Clock skewed backwards or zero timestamp: must not add a page.
        val drawn = Notebook.blank()
        drawn.pages[0].commit(listOf(ink(0f, 0f, 10f, 10f)))
        drawn.modifiedAt = utcMs(2026, 12, 1)
        assertFalse(drawn.openFreshPageIfNewDay(utcMs(2026, 11, 30), ZoneOffset.UTC))
        drawn.modifiedAt = 0L
        assertFalse(drawn.openFreshPageIfNewDay(utcMs(2026, 12, 2), ZoneOffset.UTC))
        assertEquals(1, drawn.pages.size)
    }
    @Test
    fun pageDatesSurviveRoundTripAlongsideCover() {
        val nb = Notebook.blank(format = FORMAT_A4_PORTRAIT)
        nb.pages[0].dateMs = utcMs(2026, 12, 8)
        nb.pages[0].commit(listOf(ink(0f, 0f, 10f, 10f)))
        nb.addAt(1, Page()) // undated page
        nb.cover = "b:star"
        val bytes = ByteArrayOutputStream().also { Store.write(nb, it) }.toByteArray()
        val back = Store.read(ByteArrayInputStream(bytes))
        assertEquals(utcMs(2026, 12, 8), back.pages[0].dateMs)
        assertEquals(0L, back.pages[1].dateMs)
        // The cover footer must still be the file's final bytes, where the library reads it.
        assertEquals("b:star", coverFromBytes(bytes))

        // Without any dated page, nothing extra is written and dates read back as 0.
        val plain = Notebook.blank()
        val back2 = Store.read(ByteArrayInputStream(ByteArrayOutputStream().also { Store.write(plain, it) }.toByteArray()))
        assertEquals(0L, back2.pages[0].dateMs)
    }

    @Test
    fun datedPagesPassTheirDateOnAndGetRestampedOnANewDay() {
        val nb = Notebook.blank()
        nb.pages[0].dateMs = utcMs(2026, 12, 1)
        nb.pages[0].commit(listOf(ink(0f, 0f, 10f, 10f)))
        nb.modifiedAt = utcMs(2026, 12, 1)

        // New day after a dated, written-on page: the fresh page carries today's date.
        val day2 = utcMs(2026, 12, 2)
        assertTrue(nb.openFreshPageIfNewDay(day2, ZoneOffset.UTC))
        assertEquals(day2, nb.pages[1].dateMs)
        assertEquals(utcMs(2026, 12, 1), nb.pages[0].dateMs)

        // Left blank and reopened later: same page, but its date moves to the new day.
        val day5 = utcMs(2026, 12, 5)
        assertFalse(nb.openFreshPageIfNewDay(day5, ZoneOffset.UTC))
        assertEquals(2, nb.pages.size)
        assertEquals(day5, nb.pages[1].dateMs)

        // Reused blank last page (while looking at an older page) is restamped too.
        nb.current = 0
        val day9 = utcMs(2026, 12, 9)
        assertTrue(nb.openFreshPageIfNewDay(day9, ZoneOffset.UTC))
        assertEquals(1, nb.current)
        assertEquals(day9, nb.pages[1].dateMs)

        // Undated notebooks stay undated.
        val plain = Notebook.blank()
        plain.pages[0].commit(listOf(ink(0f, 0f, 10f, 10f)))
        plain.modifiedAt = utcMs(2026, 12, 1)
        assertTrue(plain.openFreshPageIfNewDay(day2, ZoneOffset.UTC))
        assertEquals(0L, plain.pages[1].dateMs)
    }
}
