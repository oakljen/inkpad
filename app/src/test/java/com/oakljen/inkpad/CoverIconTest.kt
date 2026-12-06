package com.oakljen.inkpad

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverIconTest {
    private fun svg(body: String, attrs: String = "viewBox=\"0 0 24 24\"") =
        "<svg xmlns=\"http://www.w3.org/2000/svg\" $attrs>$body</svg>"

    @Test
    fun parsesPathRectAndCircle() {
        val i = parseSvgIcon(svg("<path d=\"M1 1h10v10z\"/><rect x=\"2\" y=\"3\" width=\"4\" height=\"5\"/><circle cx=\"12\" cy=\"12\" r=\"3\"/>"))!!
        assertEquals(3, i.shapes.size)
        assertEquals("M1 1h10v10z", i.shapes[0].d)
        assertEquals("M2 3h4v5h-4z", i.shapes[1].d)
        assertTrue(i.shapes[2].d.startsWith("M9 12a3 3 0 1 0 6 0"))
        assertEquals(24f, i.vw, 0f)
    }

    @Test
    fun outlineIconsAreStrokedAndLinesAlwaysAre() {
        val i = parseSvgIcon(svg("<path d=\"M1 1L5 5\"/><line x1=\"0\" y1=\"0\" x2=\"4\" y2=\"4\"/><polygon points=\"0,0 4,0 4,4\"/>", "viewBox=\"0 0 10 10\" fill=\"none\" stroke=\"currentColor\""))!!
        assertTrue(i.shapes.all { it.stroke })
        assertEquals(10f, i.vh, 0f)
    }

    @Test
    fun unsupportedContentIsRejected() {
        assertNull(parseSvgIcon(svg("<text x=\"1\" y=\"1\">hi</text><image href=\"http://x/y.png\"/><use href=\"#a\"/>")))
        assertNull(parseSvgIcon(svg("<linearGradient id=\"g\"/><rect width=\"0\" height=\"4\"/>")))
        assertNull(parseSvgIcon("not an svg"))
        assertTrue(importSvg("<svg><g/></svg>".toByteArray()) is SvgImport.Unsupported)
    }

    @Test
    fun oversizeIsRejected() {
        val big = ByteArray(SVG_MAX_BYTES + 1) { ' '.code.toByte() }
        assertTrue(importSvg(big) is SvgImport.TooBig)
        assertTrue(importSvg(svg("<path d=\"M0 0h5v5z\"/>").toByteArray()) is SvgImport.Ok)
    }

    @Test
    fun maliciousContentIsIgnored() {
        val i = parseSvgIcon(
            "<!DOCTYPE svg [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>" +
                svg("<script>alert(1)</script><path d=\"M0 0 &x; evil()\" onload=\"x()\"/><path d=\"M0 0h9v9z\" onclick=\"alert(1)\"/>"),
        )!!
        assertEquals(1, i.shapes.size)
        assertEquals("M0 0h9v9z", i.shapes[0].d)
        assertFalse(pathDataOk("M0 0 <script>"))
        assertTrue(pathDataOk("M0 0 L1.5e2,3-4 Z"))
    }

    @Test
    fun encodeDecodeRoundTripAndTamperingBecomesNone() {
        val icon = CoverIcon.Svg(parseSvgIcon(svg("<path d=\"M0 0h9v9z\"/>", "viewBox=\"0 0 9 9\""))!!)
        val back = decodeCoverIcon(icon.encode()) as CoverIcon.Svg
        assertEquals(1, back.icon.shapes.size)
        assertEquals(9f, back.icon.vw, 0f)
        assertEquals("b:star", CoverIcon.Builtin("star").encode())
        assertTrue(decodeCoverIcon("b:nope") is CoverIcon.None)
        assertTrue(decodeCoverIcon("svg:0 0 9 9\nF|<script>") is CoverIcon.None)
        assertTrue(decodeCoverIcon("") is CoverIcon.None)
        assertTrue(decodeCoverIcon(null) is CoverIcon.None)
    }

    @Test
    fun symbolInputIsOneCharacter() {
        assertEquals("A", coverSymbolFromInput(" A "))
        assertEquals("\uD83D\uDE42", coverSymbolFromInput("\uD83D\uDE42"))
        assertEquals("\u2615", coverSymbolFromInput("\u2615"))
        assertNull(coverSymbolFromInput(""))
        assertNull(coverSymbolFromInput("ab"))
        assertNull(coverSymbolFromInput("\u0007"))
        assertNull(coverSymbolFromInput("\uD83D\uDE42\uD83D\uDE42 hello"))
    }

    @Test
    fun footerSurvivesInTheNotebookFileAndOldReadersIgnoreIt() {
        val nb = Notebook.blank("Maths")
        nb.cover = "b:star"
        val bytes = ByteArrayOutputStream().also { Store.write(nb, it) }.toByteArray()
        assertEquals("b:star", coverFromBytes(bytes))
        val back = Store.read(ByteArrayInputStream(bytes)) // the normal reader stops after the pages
        assertEquals("Maths", back.title)
        assertEquals(1, back.pages.size)
        val none = Notebook.blank("Plain")
        val plain = ByteArrayOutputStream().also { Store.write(none, it) }.toByteArray()
        assertEquals("", coverFromBytes(plain))
        assertNotNull(back)
    }
}
