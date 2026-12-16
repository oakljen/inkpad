package com.oakljen.inkpad

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverArtTest {
    @Test
    fun theSameNameAlwaysGivesTheSameLook() {
        assertEquals(coverHash("Maths"), coverHash("  maths "))
        assertEquals(nameCoverColor("Maths"), nameCoverColor("MATHS"))
        assertEquals(namePattern("Maths"), namePattern("maths"))
        assertEquals(nameSeed("Maths"), nameSeed("Maths"))
    }

    @Test
    fun everyPaletteColourKeepsWhiteTitlesReadable() {
        for (c in COVER_PALETTE) assertTrue("%06X".format(c and 0xFFFFFF), contrastWithWhite(c) >= 4.5)
    }

    @Test
    fun namesSpreadOverAllColoursAndPatterns() {
        val names = (1..400).map { "Notebook $it" }
        assertEquals(COVER_PALETTE.size, names.map { nameCoverColor(it) }.toSet().size)
        assertEquals(CoverPattern.entries.size, names.map { namePattern(it) }.toSet().size)
        // The default names one after another don't come out looking the same.
        val firstEight = (1..8).map { "Notebook $it" }.map { nameCoverColor(it) to namePattern(it) }
        assertEquals(8, firstEight.toSet().size)
    }

    @Test
    fun everyPatternMakesFiniteArtAndTheSameSeedRepeatsIt() {
        for (p in CoverPattern.entries) for (seed in intArrayOf(0, 1, -12345, Int.MAX_VALUE, nameSeed(p.label))) {
            val a = coverArt(p, seed)
            val b = coverArt(p, seed)
            assertTrue("$p makes something", a.isNotEmpty())
            assertEquals(a.size, b.size)
            for (i in a.indices) {
                val la = a[i]; val lb = b[i]
                assertEquals(la.polys.size, lb.polys.size)
                la.polys.indices.forEach { assertArrayEquals(la.polys[it], lb.polys[it], 0f) }
                assertArrayEquals(la.segs, lb.segs, 0f)
                assertArrayEquals(la.circles, lb.circles, 0f)
                val all = la.polys.flatMap { it.asList() } + la.segs.asList() + la.circles.asList()
                assertTrue("$p seed $seed has only finite numbers", all.all { it.isFinite() })
                assertTrue(la.alpha in 0f..1f && la.tone in -1f..1f && la.width >= 0f)
            }
        }
    }

    @Test
    fun resolvingHonoursTheNotebooksChoicesAndTheSettings() {
        val picked = 0xFFB3261E.toInt()
        // Auto colour comes from the name; a picked colour stays.
        assertEquals(nameCoverColor("Ideas"), resolveCoverLook("Ideas", picked, true, PATTERN_AUTO, true).color)
        assertEquals(picked, resolveCoverLook("Ideas", picked, false, PATTERN_AUTO, true).color)
        // Colours from names switched off: the notebook's own colour shows.
        assertEquals(picked, resolveCoverLook("Ideas", picked, true, PATTERN_AUTO, true, nameColours = false).color)
        // Patterns: auto, a chosen one, none, an unknown id, and switched off.
        assertEquals(namePattern("Ideas"), resolveCoverLook("Ideas", picked, true, PATTERN_AUTO, true).pattern)
        assertEquals(CoverPattern.PLAID, resolveCoverLook("Ideas", picked, true, "plaid", true).pattern)
        assertNull(resolveCoverLook("Ideas", picked, true, PATTERN_NONE, true).pattern)
        assertEquals(namePattern("Ideas"), resolveCoverLook("Ideas", picked, true, "sparkles", true).pattern)
        assertNull(resolveCoverLook("Ideas", picked, true, "plaid", true, patterns = false).pattern)
    }

    @Test
    fun tonesMoveTowardWhiteOrBlack() {
        val base = 0xFF3F51B5.toInt()
        assertEquals(0xFFFFFFFF.toInt(), toneColor(base, 1f, 1f))
        assertEquals(0xFF000000.toInt(), toneColor(base, -1f, 1f))
        assertEquals(base, toneColor(base, 0f, 1f))
        assertEquals(0x80, toneColor(base, 1f, 0.5f) ushr 24)
    }
}
