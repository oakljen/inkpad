package com.oakljen.inkpad

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Immutable copy of what to export for one page. */
class PageSnap(val inks: List<Ink>, val paper: Int, val pattern: Int, val sheet: Rect? = null, val dateMs: Long = 0L)

object Exporter {
    const val PDF_WIDTH = 595
    const val PDF_WIDTH_LANDSCAPE = 842
    const val PDF_MAX_HEIGHT = 14000
    const val PNG_MAX_SIDE = 4096f

    /** Region of the page to export: ink bounds plus padding, or a default sheet if empty. */
    fun contentRect(inks: Collection<Ink>, pad: Float = 24f): Rect {
        val b = unionBounds(inks) ?: return Rect(0f, 0f, 1000f, 1400f)
        return Rect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad)
    }

    /** PDF page size in points and the world->page scale for a region. */
    fun pdfPage(rect: Rect, targetWidth: Int = PDF_WIDTH): Triple<Int, Int, Float> {
        var scale = targetWidth / rect.width
        var h = rect.height * scale
        if (h > PDF_MAX_HEIGHT) {
            scale = PDF_MAX_HEIGHT / rect.height
            h = PDF_MAX_HEIGHT.toFloat()
        }
        val w = (rect.width * scale).toInt().coerceAtLeast(50)
        return Triple(w, h.toInt().coerceAtLeast(50), scale)
    }

    fun pngScale(rect: Rect): Float {
        val maxSide = maxOf(rect.width, rect.height)
        return minOf(2f, PNG_MAX_SIDE / maxSide)
    }

    private fun render(
        canvas: Canvas, w: Int, h: Int, rect: Rect, scale: Float,
        paper: Int, pattern: Int, inks: List<Ink>, withPaper: Boolean,
        sheet: Rect? = null, dateMs: Long = 0L,
    ) {
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(w.toFloat(), h.toFloat())) {
            clipRect(0f, 0f, w.toFloat(), h.toFloat()) {
                withTransform({
                    scale(scale, scale, Offset.Zero)
                    translate(-rect.left, -rect.top)
                }) {
                    if (withPaper) drawPaper(paper, pattern, rect, scale)
                    if (withPaper && sheet != null) drawPageDate(dateMs, paper, sheet)
                    for (ink in inks) {
                        if (ink.bounds.overlaps(rect)) drawInk(ink, ink.buildChunks())
                    }
                }
            }
        }
    }

    fun png(
        inks: List<Ink>, paper: Int, pattern: Int, withPaper: Boolean, region: Rect,
        sheet: Rect? = null, dateMs: Long = 0L,
    ): ByteArray {
        val scale = pngScale(region)
        val w = (region.width * scale).toInt().coerceAtLeast(1)
        val h = (region.height * scale).toInt().coerceAtLeast(1)
        val img = ImageBitmap(w, h)
        render(Canvas(img), w, h, region, scale, paper, pattern, inks, withPaper, sheet, dateMs)
        val out = ByteArrayOutputStream()
        img.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    /** One PDF page per snapshot; each page is cropped to its content. */
    fun pdf(pages: List<PageSnap>, withPaper: Boolean): ByteArray {
        val doc = PdfDocument()
        try {
            pages.forEachIndexed { idx, snap ->
                val rect = snap.sheet ?: contentRect(snap.inks)
                val landscape = snap.sheet != null && rect.width > rect.height
                val (w, h, scale) = pdfPage(rect, if (landscape) PDF_WIDTH_LANDSCAPE else PDF_WIDTH)
                val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, idx + 1).create())
                render(Canvas(page.canvas), w, h, rect, scale, snap.paper, snap.pattern, snap.inks, withPaper, snap.sheet, snap.dateMs)
                doc.finishPage(page)
            }
            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            return out.toByteArray()
        } finally {
            doc.close()
        }
    }

    fun fileName(ext: String): String {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "Inkpad-$ts.$ext"
    }

    /** Writes to cache and opens the Android share sheet. */
    fun share(ctx: Context, bytes: ByteArray, ext: String, mime: String) {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3_600_000L) it.delete() }
        val f = File(dir, fileName(ext))
        f.writeBytes(bytes)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "Share").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        ctx.startActivity(chooser)
    }

    /** Saves into Downloads/Inkpad. Returns a user-facing message. */
    fun saveToDownloads(ctx: Context, bytes: ByteArray, ext: String, mime: String): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "Saving needs Android 10+; use Share instead"
        val name = fileName(ext)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/Inkpad")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return "Could not save"
        resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return "Could not save"
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return "Saved to Downloads/Inkpad/$name"
    }
}
