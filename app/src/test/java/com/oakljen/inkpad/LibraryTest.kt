package com.oakljen.inkpad

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    private fun bytesOf(nb: Notebook) = ByteArrayOutputStream().also { Store.write(nb, it) }.toByteArray()
    private fun intAt(b: ByteArray, at: Int) = java.nio.ByteBuffer.wrap(b, at, 4).int

    private fun meta(id: String, title: String, modified: Long, created: Long = modified, pages: Int = 1, pinned: Boolean = false, shelf: String = "") =
        Meta(id, title, COVER_COLORS[0], FORMAT_SCREEN, pages, modified, created, NotebookProps(pinned = pinned, shelf = shelf))

    @Test
    fun libraryChoicesSurviveARoundTripAlongsideDatesAndCover() {
        val nb = Notebook.blank("Maths", COVER_COLORS[2])
        nb.props = NotebookProps(colorAuto = true, pattern = "map", band = false, pinned = true, shelf = "School")
        nb.pages[0].dateMs = 1_700_000_000_000L
        nb.cover = "b:star"
        val bytes = bytesOf(nb)
        val back = Store.read(ByteArrayInputStream(bytes))
        assertEquals(nb.props, back.props)
        assertEquals(1_700_000_000_000L, back.pages[0].dateMs)
        assertEquals(COVER_COLORS[2], back.color)
        // What older versions rely on still holds: the cover footer is last, and the page dates sit right before it.
        assertEquals("b:star", coverFromBytes(bytes))
        val coverLen = intAt(bytes, bytes.size - 8)
        assertEquals(0x44415445, intAt(bytes, bytes.size - 8 - coverLen - 4)) // "DATE"
    }

    @Test
    fun filesFromBeforeLibraryChoicesGetSensibleDefaults() {
        // Write, then cut the PROP section off the end (no dates or cover follow it here): that is a v1.2.0 file.
        fun legacyBytes(color: Int): ByteArray {
            val b = bytesOf(Notebook.blank("Old", color))
            assertEquals(0x50524F50, intAt(b, b.size - 4)) // "PROP"
            return b.copyOf(b.size - 8 - intAt(b, b.size - 8))
        }
        val wasDefault = Store.read(ByteArrayInputStream(legacyBytes(COVER_COLORS[0]))).props
        assertTrue("the old default colour now comes from the name", wasDefault.colorAuto)
        assertEquals(PATTERN_AUTO, wasDefault.pattern)
        assertTrue(wasDefault.band)
        assertFalse(wasDefault.pinned)
        val wasPicked = Store.read(ByteArrayInputStream(legacyBytes(COVER_COLORS[5])))
        assertFalse("a colour someone picked stays", wasPicked.props.colorAuto)
        assertEquals(COVER_COLORS[5], wasPicked.color)
    }

    @Test
    fun choicesFromANewerVersionAreReadSafely() {
        val p = NotebookProps.decode("color=auto\nsparkle=yes\npattern=lasers\nshelf=  Work\tstuff  \npinned=1\n=x\nnoequals\n")
        assertTrue(p.colorAuto)
        assertEquals(PATTERN_AUTO, p.pattern)
        assertEquals("Work stuff", p.shelf)
        assertTrue(p.pinned)
        assertEquals(NotebookProps(), NotebookProps.decode(""))
        assertEquals(40, cleanShelfName("x".repeat(100)).length)
    }

    @Test
    fun theLibraryListReadsChoicesAndCoverWithoutLoadingPages() {
        val nb = Notebook.blank("Ideas", COVER_COLORS[1])
        nb.props = NotebookProps(pattern = "plaid", pinned = true, shelf = "Work")
        nb.cover = "t:★"
        nb.pages[0].dateMs = 5L
        val f = File.createTempFile("meta", ".inkpad")
        try {
            f.writeBytes(bytesOf(nb))
            val m = Store.readMeta(f)!!
            assertEquals("Ideas", m.title)
            assertEquals(nb.props, m.props)
            assertEquals("t:★", m.cover)
            assertEquals(nb.createdAt, m.createdAt)
        } finally {
            f.delete()
        }
    }

    @Test
    fun arrangingPutsPinsFirstThenTheChosenOrder() {
        val all = listOf(
            meta("a", "Notebook 10", modified = 100, created = 5, pages = 3),
            meta("b", "notebook 9", modified = 300, created = 4, pages = 1, shelf = "School"),
            meta("c", "Zebra", modified = 200, created = 9, pages = 7, pinned = true),
            meta("d", "Apple", modified = 50, created = 1, pages = 2, shelf = "School"),
        )
        fun ids(l: List<Meta>) = l.joinToString("") { it.id }
        assertEquals("cbad", ids(arrangeLibrary(all, "", null, SortOrder.RECENT)))
        assertEquals("cdba", ids(arrangeLibrary(all, "", null, SortOrder.NAME)))
        assertEquals("cabd", ids(arrangeLibrary(all, "", null, SortOrder.CREATED)))
        assertEquals("cadb", ids(arrangeLibrary(all, "", null, SortOrder.PAGES)))
        // The notebook just closed leads the unpinned ones in Recent order only.
        assertEquals("cdba", ids(arrangeLibrary(all, "", null, SortOrder.RECENT, lastClosedId = "d")))
        assertEquals("cdba", ids(arrangeLibrary(all, "", null, SortOrder.NAME, lastClosedId = "a")))
        // Shelf and search filters.
        assertEquals("bd", ids(arrangeLibrary(all, "", "School", SortOrder.RECENT)))
        assertEquals("ba", ids(arrangeLibrary(all, " NOTEBOOK ", null, SortOrder.RECENT)))
        assertEquals("bd", ids(arrangeLibrary(all, "school", null, SortOrder.RECENT)))
        assertEquals(listOf("School" to 2), shelvesOf(all))
    }

    @Test
    fun namesSortTheWayTheyRead() {
        assertTrue(naturalCompare("Notebook 9", "Notebook 10") < 0)
        assertTrue(naturalCompare("apple", "Banana") < 0)
        assertTrue(naturalCompare("Page 007", "Page 7") == 0)
        assertTrue(naturalCompare("Notes", "Notes 2") < 0)
    }

    @Test
    fun copiesGetAFreeName() {
        assertEquals("Maths copy", copyTitle("Maths", listOf("Maths")))
        assertEquals("Maths copy 2", copyTitle("Maths", listOf("Maths", "maths copy")))
        assertEquals("Maths copy 3", copyTitle("Maths", listOf("Maths", "Maths copy", "Maths copy 2")))
    }

    @Test
    fun recentlyDeletedKeepsNotebooksForThirtyDays() {
        val day = 24L * 60 * 60 * 1000
        assertEquals(30, trashDaysLeft(0L, 0L))
        assertEquals(29, trashDaysLeft(0L, day + 1))
        assertFalse(trashExpired(0L, 29 * day))
        assertTrue(trashExpired(0L, 30 * day))
        assertEquals(0, trashDaysLeft(0L, 40 * day))
    }

    /**
     * Not run by default: set INKPAD_REAL_NOTEBOOKS to a folder of real .inkpad files (e.g. a copy of
     * Documents/Inkpad). Each one must read, and rewriting it must change nothing but the added PROP section.
     */
    @Test
    fun realNotebooksRewriteLosslessly() {
        val dir = System.getenv("INKPAD_REAL_NOTEBOOKS")?.takeIf { it.isNotBlank() } ?: return
        val files = File(dir).walk().filter { it.isFile && it.extension == "inkpad" }.toList()
        assertTrue("no .inkpad files in $dir", files.isNotEmpty())
        for (f in files) {
            val original = f.readBytes()
            val nb = try {
                Store.read(ByteArrayInputStream(original), f.lastModified())
            } catch (e: RuntimeException) {
                // Typed text measures itself with android.graphics, which JVM tests don't have.
                if (e.message?.contains("not mocked") == true) { println("skipped ${f.name}: has typed text"); continue } else throw e
            }
            nb.cover = coverFromBytes(original)
            val rewritten = bytesOf(nb)
            val section = nb.props.encode().toByteArray(Charsets.UTF_8).let { p ->
                p + java.nio.ByteBuffer.allocate(8).putInt(p.size).putInt(0x50524F50).array()
            }
            val at = indexOf(rewritten, section)
            assertTrue("${f.name}: PROP section written", at >= 0)
            val withoutProps = rewritten.copyOfRange(0, at) + rewritten.copyOfRange(at + section.size, rewritten.size)
            if (intAt(original, 4) == 3) assertTrue("${f.name}: bytes unchanged apart from PROP", original.contentEquals(withoutProps))
            val again = Store.read(ByteArrayInputStream(rewritten))
            assertEquals(nb.pages.size, again.pages.size)
            assertEquals(nb.pages.sumOf { it.strokes.size }, again.pages.sumOf { it.strokes.size })
            assertEquals(nb.props, again.props)
            println("ok ${f.name}: ${nb.pages.size} pages, colorAuto=${nb.props.colorAuto}")
        }
    }

    private fun indexOf(hay: ByteArray, needle: ByteArray): Int {
        outer@ for (i in hay.size - needle.size downTo 0) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
