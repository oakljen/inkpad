package com.oakljen.inkpad

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Lightweight summary of a notebook, read from the file header only. */
class Meta(
    val id: String,
    val title: String,
    val color: Int,
    val format: Int,
    val pages: Int,
    val modifiedAt: Long,
)

/**
 * Compact binary persistence for one notebook.
 * v1: pages only (the original single-notebook app). v2: adds title/colour/format/timestamps up front.
 */
object Store {
    private const val MAGIC = 0x494E4B50 // "INKP"
    private const val VERSION = 3
    private const val DATES_MAGIC = 0x44415445 // "DATE"
    private const val COVER_MAGIC = 0x434F5652 // "COVR", see CoverIcon.kt

    private fun intAt(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF shl 24) or (b[at + 1].toInt() and 0xFF shl 16) or
        (b[at + 2].toInt() and 0xFF shl 8) or (b[at + 3].toInt() and 0xFF)

    /** Page dates from the bytes after the last page (cover footer, if any, comes last), or null. */
    private fun readDates(rest: ByteArray, pages: Int): LongArray? {
        var end = rest.size
        if (end >= 8 && intAt(rest, end - 4) == COVER_MAGIC) {
            val len = intAt(rest, end - 8)
            if (len < 0 || len > end - 8) return null
            end -= 8 + len
        }
        if (end < 8 || intAt(rest, end - 4) != DATES_MAGIC) return null
        val len = intAt(rest, end - 8)
        if (len != pages * 8 || len > end - 8) return null
        val d = DataInputStream(java.io.ByteArrayInputStream(rest, end - 8 - len, len))
        return LongArray(pages) { d.readLong() }
    }

    fun write(nb: Notebook, out: OutputStream) {
        val d = DataOutputStream(BufferedOutputStream(out))
        d.writeInt(MAGIC)
        d.writeInt(VERSION)
        d.writeUTF(nb.title)
        d.writeInt(nb.color)
        d.writeInt(nb.format)
        d.writeLong(nb.createdAt)
        d.writeLong(nb.modifiedAt)
        val pages = nb.pages.toList()
        d.writeInt(pages.size)
        d.writeInt(nb.current)
        for (page in pages) {
            d.writeInt(page.pattern)
            d.writeInt(page.paper)
            d.writeFloat(page.panX)
            d.writeFloat(page.panY)
            d.writeFloat(page.zoom)
            val strokes = page.strokes
            d.writeInt(strokes.size)
            for (ink in strokes) {
                d.writeInt(ink.color)
                d.writeFloat(ink.width)
                d.writeBoolean(ink.hl)
                d.writeBoolean(ink.text != null)
                if (ink.text != null) d.writeUTF(ink.text)
                d.writeInt(ink.n)
                for (i in 0 until ink.n) {
                    d.writeFloat(ink.x[i])
                    d.writeFloat(ink.y[i])
                    d.writeFloat(ink.p[i])
                }
            }
        }
        // Optional page-dates section, then the cover footer last (its reader looks at the file's final bytes).
        // Older app versions stop reading after the last page, so they ignore both.
        if (pages.any { it.dateMs != 0L }) {
            for (page in pages) d.writeLong(page.dateMs)
            d.writeInt(pages.size * 8)
            d.writeInt(DATES_MAGIC)
        }
        d.flush()
        val footer = coverFooterBytes(nb.cover)
        if (footer.isNotEmpty()) out.write(footer)
        out.flush()
    }

    private class Header(
        val version: Int, val title: String, val color: Int, val format: Int,
        val created: Long, val modified: Long, val pages: Int,
    )

    private fun readHeader(d: DataInputStream, fallbackTime: Long): Header {
        require(d.readInt() == MAGIC) { "not an Inkpad file" }
        return when (val v = d.readInt()) {
            1 -> Header(1, "My notebook", COVER_COLORS[0], FORMAT_INFINITE, fallbackTime, fallbackTime, d.readInt())
            2, 3 -> {
                val title = d.readUTF()
                val color = d.readInt()
                val format = d.readInt()
                val created = d.readLong()
                val modified = d.readLong()
                Header(v, title, color, format, created, modified, d.readInt())
            }
            else -> throw IllegalArgumentException("unsupported version $v")
        }
    }

    fun read(inp: InputStream, fallbackTime: Long = System.currentTimeMillis()): Notebook {
        val d = DataInputStream(BufferedInputStream(inp))
        val h = readHeader(d, fallbackTime)
        val nb = Notebook()
        nb.title = h.title; nb.color = h.color; nb.format = h.format
        nb.createdAt = h.created; nb.modifiedAt = h.modified
        val current = d.readInt()
        repeat(h.pages) {
            val pattern = d.readInt()
            val paper = d.readInt()
            val px = d.readFloat()
            val py = d.readFloat()
            val zoom = d.readFloat()
            val sc = d.readInt()
            val strokes = ArrayList<Ink>(sc)
            repeat(sc) {
                val color = d.readInt()
                val width = d.readFloat()
                val hl = d.readBoolean()
                val text = if (h.version >= 3 && d.readBoolean()) d.readUTF() else null
                val n = d.readInt()
                val x = FloatArray(n)
                val y = FloatArray(n)
                val p = FloatArray(n)
                for (i in 0 until n) {
                    x[i] = d.readFloat()
                    y[i] = d.readFloat()
                    p[i] = d.readFloat()
                }
                strokes += Ink(x, y, p, color, width, hl, text)
            }
            val page = Page(strokes, pattern, paper)
            page.panX = px; page.panY = py; page.zoom = zoom
            page.viewInit = zoom != 1f || px != 0f || py != 0f
            nb.addAt(nb.pages.size, page)
        }
        readDates(d.readBytes(), nb.pages.size)?.forEachIndexed { i, ms -> nb.pages[i].dateMs = ms }
        if (nb.pages.isEmpty()) nb.addAt(0, Page())
        nb.current = current.coerceIn(0, nb.pages.lastIndex)
        return nb
    }

    fun readMeta(file: File): Meta? = try {
        DataInputStream(BufferedInputStream(file.inputStream())).use { d ->
            val h = readHeader(d, file.lastModified())
            Meta(file.nameWithoutExtension, h.title, h.color, h.format, h.pages, h.modified)
        }
    } catch (e: Exception) {
        null
    }

    fun save(nb: Notebook, file: File) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.outputStream().use { write(nb, it) }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        Backup.onSaved(nb, file) // also keep a copy in Documents/Inkpad (survives uninstall / clear data)
    }

    fun load(file: File): Notebook? {
        if (!file.exists()) return null
        return try {
            file.inputStream().use { read(it, file.lastModified()) }.also { it.id = file.nameWithoutExtension; it.cover = readCoverFromFile(file) }
        } catch (e: Exception) {
            runCatching { file.copyTo(File(file.path + ".corrupt"), overwrite = true) }
            null
        }
    }
}

/** The set of notebooks on disk: filesDir/notebooks/<id>.inkpad. */
object Library {
    private fun dir(ctx: Context) = File(ctx.filesDir, "notebooks").apply { mkdirs() }

    fun file(ctx: Context, id: String) = File(dir(ctx), "$id.inkpad")

    /** Moves the pre-notebooks single-file save into the library the first time. */
    fun migrate(ctx: Context) {
        val legacy = File(ctx.filesDir, "notebook.inkpad")
        if (!legacy.exists()) return
        val nb = Store.load(legacy)
        if (nb != null) {
            nb.id = newId()
            nb.title = "My notebook"
            Store.save(nb, file(ctx, nb.id))
            legacy.renameTo(File(ctx.filesDir, "notebook.inkpad.migrated"))
        }
    }

    fun list(ctx: Context): List<Meta> =
        (dir(ctx).listFiles { f -> f.extension == "inkpad" } ?: emptyArray())
            .mapNotNull { Store.readMeta(it) }
            .sortedByDescending { it.modifiedAt }

    fun newId(): String = java.lang.Long.toHexString(System.currentTimeMillis()) + java.lang.Integer.toHexString((Math.random() * 65535).toInt())

    fun create(ctx: Context, nb: Notebook): Notebook {
        nb.id = newId()
        Store.save(nb, file(ctx, nb.id))
        return nb
    }

    fun delete(ctx: Context, id: String) {
        file(ctx, id).delete()
        Backup.onDeleted(id)
    }

    /** Loads, applies `change`, and saves (keeps the original modified time). */
    fun update(ctx: Context, id: String, change: (Notebook) -> Unit) {
        val nb = Store.load(file(ctx, id)) ?: return
        change(nb)
        Store.save(nb, file(ctx, id))
    }
}
