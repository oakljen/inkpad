package com.oakljen.inkpad

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import java.io.File

/** "<safe title> (<id>).inkpad": readable, unique, and the id is recoverable for restores. */
fun backupFileName(title: String, id: String): String {
    val base = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').take(60).ifEmpty { "Notebook" }
    return "$base ($id).inkpad"
}

private val BACKUP_ID = Regex("\\(([0-9a-f]{8,24})\\)\\.inkpad$")

fun parseBackupId(name: String): String? = BACKUP_ID.find(name)?.groupValues?.get(1)

/** A notebook found in a backup folder that isn't in the app. */
class Restorable(val id: String, val title: String, val pages: Int, val source: File)

/**
 * Keeps a plain copy of every notebook in /Documents/Inkpad on shared storage. That folder survives
 * uninstalling the app and clearing its data, and any file manager or sync app can see it.
 */
object Backup {
    private var app: Context? = null

    var lastAt by mutableLongStateOf(0L)
        private set
    var status by mutableStateOf("")
        private set

    fun init(ctx: Context) { app = ctx.applicationContext }

    fun dir(): File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Inkpad")
    private fun trash(): File = File(dir(), "Deleted")

    /** Shared storage needs the "All files access" special permission (a one-time switch in Settings). */
    fun hasAccess(): Boolean = Environment.isExternalStorageManager()

    fun accessIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))

    /** Called after every save of a notebook file: mirror it into the backup folder. */
    fun onSaved(nb: Notebook, saved: File) {
        val ctx = app ?: return
        if (nb.id.isEmpty() || !hasAccess()) return
        try {
            val d = dir().apply { mkdirs() }
            val name = backupFileName(nb.title, nb.id)
            val tmp = File(d, "$name.tmp")
            saved.copyTo(tmp, overwrite = true)
            val target = File(d, name)
            if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
            // The notebook was renamed: drop the copy under its old name.
            d.listFiles()?.forEach { if (it.isFile && it.name != name && parseBackupId(it.name) == nb.id) it.delete() }
            lastAt = System.currentTimeMillis()
            status = "Saved to Documents/Inkpad"
            MediaScannerConnection.scanFile(ctx, arrayOf(target.path), null, null) // so a PC sees it over USB
        } catch (e: Exception) {
            status = "Backup failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** A notebook was deleted in the app: keep its backup, but move it out of the way into Deleted/. */
    fun onDeleted(id: String) {
        if (app == null || !hasAccess()) return
        runCatching {
            val d = dir()
            d.listFiles()?.filter { it.isFile && parseBackupId(it.name) == id }?.forEach { f ->
                val t = trash().apply { mkdirs() }
                val dest = File(t, f.name)
                dest.delete()
                f.renameTo(dest)
            }
        }
    }

    /** Copies every notebook in the library into the backup folder. */
    fun backupAll(ctx: Context) {
        if (!hasAccess()) return
        for (m in Library.list(ctx)) {
            val file = Library.file(ctx, m.id)
            // Skip notebooks whose backup copy is already current (same name, same size, not older).
            val existing = File(dir(), backupFileName(m.title, m.id))
            if (existing.exists() && existing.length() == file.length() && existing.lastModified() >= file.lastModified()) continue
            val nb = Store.load(file) ?: continue
            onSaved(nb, file)
        }
    }

    /** Backup-folder notebooks that aren't in the app (e.g. after reinstalling or clearing data). */
    fun restorable(ctx: Context): List<Restorable> {
        if (!hasAccess()) return emptyList()
        val files = dir().listFiles { f -> f.isFile && f.extension == "inkpad" } ?: return emptyList()
        return files.mapNotNull { f ->
            val id = parseBackupId(f.name) ?: return@mapNotNull null
            if (Library.file(ctx, id).exists()) return@mapNotNull null
            val meta = Store.readMeta(f) ?: return@mapNotNull null
            Restorable(id, meta.title, meta.pages, f)
        }.sortedBy { it.title.lowercase() }
    }

    fun restore(ctx: Context, items: List<Restorable>): Int {
        var n = 0
        for (r in items) {
            runCatching {
                val dest = Library.file(ctx, r.id)
                dest.parentFile?.mkdirs()
                if (!dest.exists()) { r.source.copyTo(dest); n++ }
            }
        }
        return n
    }

    /** Restore from any folder the user picks (the cloud copy, a USB copy, ...). Looks one level deep. */
    fun restoreFromTree(ctx: Context, tree: Uri): Int {
        val root = DocumentFile.fromTreeUri(ctx, tree) ?: return 0
        val found = ArrayList<DocumentFile>()
        fun scan(dir: DocumentFile, depth: Int) {
            for (f in dir.listFiles()) {
                if (f.isDirectory && depth < 2) scan(f, depth + 1)
                else if (f.isFile && f.name?.endsWith(".inkpad") == true) found += f
            }
        }
        scan(root, 0)
        var n = 0
        for (f in found) {
            val id = parseBackupId(f.name ?: continue) ?: continue
            val dest = Library.file(ctx, id)
            if (dest.exists()) continue
            runCatching {
                dest.parentFile?.mkdirs()
                val tmp = File(dest.path + ".restoring")
                ctx.contentResolver.openInputStream(f.uri)?.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                if (Store.readMeta(tmp) != null && tmp.renameTo(dest)) n++ else tmp.delete()
            }
        }
        return n
    }
}
