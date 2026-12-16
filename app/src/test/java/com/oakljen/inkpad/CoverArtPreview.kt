package com.oakljen.inkpad

import java.io.File
import org.junit.Test

/**
 * Not a check: writes an HTML contact sheet of cover art as SVG, to look at the patterns without a device.
 * Runs only when INKPAD_COVER_PREVIEW names an output folder, e.g.
 * `INKPAD_COVER_PREVIEW=/tmp/covers ./gradlew testDebugUnitTest --tests '*CoverArtPreview*'`.
 */
class CoverArtPreview {
    private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
    private fun rgba(c: Int) = "rgba(${c shr 16 and 0xFF},${c shr 8 and 0xFF},${c and 0xFF},${"%.3f".format((c ushr 24) / 255f)})"
    private fun f(v: Float) = "%.2f".format(v)

    private fun layersSvg(layers: List<ArtLayer>, base: Int): String = buildString {
        for (l in layers) {
            val d = StringBuilder()
            for (p in l.polys) {
                d.append("M${f(p[0])} ${f(p[1])}")
                for (i in 2 until p.size step 2) d.append("L${f(p[i])} ${f(p[i + 1])}")
                if (l.closed) d.append("Z")
            }
            val s = l.segs
            for (i in 0 until s.size step 4) d.append("M${f(s[i])} ${f(s[i + 1])}L${f(s[i + 2])} ${f(s[i + 3])}")
            val c = l.circles
            for (i in 0 until c.size step 3) {
                val r = c[i + 2]
                d.append("M${f(c[i] - r)} ${f(c[i + 1])}a${f(r)} ${f(r)} 0 1 0 ${f(2 * r)} 0a${f(r)} ${f(r)} 0 1 0 ${f(-2 * r)} 0Z")
            }
            val col = rgba(toneColor(base, l.tone, l.alpha))
            if (l.width > 0f) append("<path d=\"$d\" fill=\"none\" stroke=\"$col\" stroke-width=\"${l.width}\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>")
            else append("<path d=\"$d\" fill=\"$col\"/>")
        }
    }

    private fun cover(look: CoverLook, title: String, w: Int): String {
        val art = look.pattern?.let { layersSvg(coverArt(it, look.seed), look.color) } ?: ""
        return """<div class="c"><svg width="$w" height="${w * 4 / 3}" viewBox="0 0 300 400" preserveAspectRatio="none">
<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#fff" stop-opacity=".08"/><stop offset=".45" stop-color="#000" stop-opacity="0"/><stop offset="1" stop-color="#000" stop-opacity=".14"/></linearGradient></defs>
<rect width="300" height="400" fill="${hex(look.color)}"/>$art<rect width="300" height="400" fill="url(#g)"/>${layersSvg(coverFrame(look.band), look.color)}
<text x="46" y="52" fill="#fff" font-family="sans-serif" font-weight="700" font-size="30">$title</text></svg><div class="l">${look.pattern?.label ?: "Plain"}</div></div>"""
    }

    @Test
    fun writeContactSheet() {
        val out = System.getenv("INKPAD_COVER_PREVIEW")?.takeIf { it.isNotBlank() } ?: return
        val dir = File(out).apply { mkdirs() }
        val dark = 0xFF1F2A3C.toInt(); val purple = 0xFF6B4FA0.toInt(); val blue = 0xFF24519E.toInt(); val slate = 0xFF3D4C5E.toInt()
        val sb = StringBuilder("<html><head><style>body{background:#f1efea;font-family:sans-serif;margin:16px}" +
            ".row{display:flex;flex-wrap:wrap;gap:14px;margin-bottom:18px}.c{display:flex;flex-direction:column;align-items:center}" +
            "svg{border-radius:4px 10px 10px 4px;box-shadow:0 3px 8px rgba(0,0,0,.25)}.l{font-size:12px;color:#555;margin-top:4px}</style></head><body>")
        // Every pattern in two tones.
        for (base in intArrayOf(dark, purple)) {
            sb.append("<div class=row>")
            for (p in CoverPattern.entries) sb.append(cover(CoverLook(base, p, nameSeed(p.label), true), "", 150))
            sb.append("</div>")
        }
        // The patterns of the four reference covers, larger.
        sb.append("<div class=row>")
        sb.append(cover(CoverLook(dark, CoverPattern.TOPO, 7, true), "Journal", 260))
        sb.append(cover(CoverLook(slate, CoverPattern.MAP, 11, true), "Travel", 260))
        sb.append(cover(CoverLook(purple, CoverPattern.RIPSTOP, 3, false), "Sketches", 260))
        sb.append(cover(CoverLook(blue, CoverPattern.CIRCUIT, 5, false), "Physics", 260))
        sb.append("</div>")
        // What default names get automatically.
        sb.append("<div class=row>")
        for (t in listOf("Notebook 1", "Notebook 2", "Notebook 3", "Notebook 4", "Notebook 5", "Notebook 6", "Maths", "English", "Ideas", "Work")) {
            sb.append(cover(resolveCoverLook(t, COVER_COLORS[0], true, PATTERN_AUTO, true), t, 170))
        }
        sb.append("</div></body></html>")
        File(dir, "covers.html").writeText(sb.toString())
    }
}
