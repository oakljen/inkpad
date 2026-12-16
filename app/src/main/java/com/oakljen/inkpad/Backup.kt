package com.oakljen.inkpad

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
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

/** A notebook found in a backup folder that isn't in the app. [name] is its file name in that folder. */
class Restorable(val id: String, val title: String, val pages: Int, val name: String)

/** One notebook copy in a backup folder. */
class BackupEntry(val name: String, val size: Long, val modified: Long)

/**
 * Where the backup copies live. The GitHub build writes straight to Documents/Inkpad, using the
 * "All files access" permission. Google Play doesn't allow that permission for a notes app, so the
 * Play build writes to a folder the user picks once instead.
 */
interface BackupFolder {
    /** How messages name the folder, e.g. "Documents/Inkpad". */
    val label: String
    fun ready(): Boolean
    /** The .inkpad files at the top of the folder. */
    fun list(): List<BackupEntry>
    /** Writes [src] as [name], replacing any copy with that name. */
    fun put(name: String, src: File)
    fun delete(name: String)
    /** Moves [name] into the folder's Deleted subfolder, replacing an older copy there. */
    fun moveToDeleted(name: String)
    /** Copies [name] out of the folder to [dest]. */
    fun copyOut(name: String, dest: File)
    fun meta(name: String): Meta?
}

/** Copies [saved] into [folder] under the notebook's backup name, and drops any copy left under an old name. */
fun mirrorInto(folder: BackupFolder, id: String, title: String, saved: File) {
    val name = backupFileName(title, id)
    folder.put(name, saved)
    folder.list().forEach { if (it.name != name && parseBackupId(it.name) == id) folder.delete(it.name) }
}

/** True when the copy in the backup folder already matches the notebook file, so it needn't be written again. */
fun backupIsCurrent(copy: BackupEntry?, size: Long, modified: Long): Boolean =
    copy != null && copy.size == size && copy.modified >= modified

/** A plain directory: Documents/Inkpad in the GitHub build, a temporary folder in tests. */
class DirFolder(
    private val dir: () -> File,
    override val label: String,
    private val access: () -> Boolean,
    private val onWritten: (File) -> Unit = {},
) : BackupFolder {
    override fun ready() = access()

    override fun list(): List<BackupEntry> =
        dir().listFiles { f -> f.isFile && f.extension == "inkpad" }?.map { BackupEntry(it.name, it.length(), it.lastModified()) }
            ?: emptyList()

    override fun put(name: String, src: File) {
        val d = dir().apply { mkdirs() }
        val tmp = File(d, "$name.tmp")
        src.copyTo(tmp, overwrite = true)
        val target = File(d, name)
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
        onWritten(target)
    }

    override fun delete(name: String) { File(dir(), name).delete() }

    override fun moveToDeleted(name: String) {
        val t = File(dir(), "Deleted").apply { mkdirs() }
        val dest = File(t, name)
        dest.delete()
        File(dir(), name).renameTo(dest)
    }

    override fun copyOut(name: String, dest: File) { File(dir(), name).copyTo(dest, overwrite = true) }

    override fun meta(name: String): Meta? = Store.readMeta(File(dir(), name))
}

/**
 * A folder the user picked with Android's folder picker (the Play build). The choice is remembered,
 * but the permission behind it isn't kept across a reinstall, so after one the folder is picked again.
 */
class PickedFolder(private val ctx: Context) : BackupFolder {
    private val prefs = ctx.getSharedPreferences("backup", Context.MODE_PRIVATE)
    private val resolver get() = ctx.contentResolver
    private var tree: Uri? by mutableStateOf(null)
    private var shown: String? by mutableStateOf(null)

    init {
        val saved = prefs.getString("folder", null)?.let(Uri::parse)
        val held = saved != null && resolver.persistedUriPermissions.any { it.uri == saved && it.isWritePermission }
        if (held) { tree = saved; shown = prefs.getString("label", null) }
    }

    fun set(uri: Uri) {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val label = folderLabel(uri)
        prefs.edit().putString("folder", uri.toString()).putString("label", label).apply()
        tree = uri; shown = label
    }

    /** "Documents/Inkpad" for a folder on the tablet, otherwise the folder's own name. */
    private fun folderLabel(uri: Uri): String? {
        val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        if (uri.authority == "com.android.externalstorage.documents" && id != null && ':' in id) {
            id.substringAfter(':').trim('/').takeIf { it.isNotEmpty() }?.let { return it }
        }
        return DocumentFile.fromTreeUri(ctx, uri)?.name
    }

    override val label: String get() = shown ?: "your backup folder"
    override fun ready() = tree != null

    private class Child(val id: String, val name: String, val size: Long, val modified: Long, val dir: Boolean)

    private fun root(): Uri = tree ?: error("No backup folder chosen")
    private fun rootId(): String = DocumentsContract.getTreeDocumentId(root())
    private fun doc(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(root(), id)

    /** Everything directly inside the document [parentId], in one query. */
    private fun children(parentId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(root(), parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val out = ArrayList<Child>()
        resolver.query(uri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                out += Child(
                    id, name,
                    if (c.isNull(2)) 0L else c.getLong(2),
                    if (c.isNull(3)) 0L else c.getLong(3),
                    c.getString(4) == DocumentsContract.Document.MIME_TYPE_DIR,
                )
            }
        } ?: error("Can't open the backup folder; choose it again")
        return out
    }

    private fun file(name: String, parentId: String = rootId()): Child? = children(parentId).firstOrNull { !it.dir && it.name == name }

    private fun write(parentId: String, name: String, src: File) {
        val existing = file(name, parentId)
        if (existing != null) {
            // Overwrite in place; if the folder's app can't, replace the file instead.
            val ok = runCatching {
                resolver.openOutputStream(doc(existing.id), "wt")?.use { out -> src.inputStream().use { it.copyTo(out) } } != null
            }.getOrDefault(false)
            if (ok) return
            DocumentsContract.deleteDocument(resolver, doc(existing.id))
        }
        val created = DocumentsContract.createDocument(resolver, doc(parentId), "application/octet-stream", name)
            ?: error("Couldn't create $name")
        resolver.openOutputStream(created, "w")?.use { out -> src.inputStream().use { it.copyTo(out) } }
            ?: error("Couldn't write $name")
    }

    override fun list(): List<BackupEntry> =
        children(rootId()).filter { !it.dir && it.name.endsWith(".inkpad") }.map { BackupEntry(it.name, it.size, it.modified) }

    override fun put(name: String, src: File) = write(rootId(), name, src)

    override fun delete(name: String) {
        file(name)?.let { DocumentsContract.deleteDocument(resolver, doc(it.id)) }
    }

    override fun moveToDeleted(name: String) {
        val f = file(name) ?: return
        val rootId = rootId()
        val trashId = children(rootId).firstOrNull { it.dir && it.name == "Deleted" }?.id
            ?: DocumentsContract.createDocument(resolver, doc(rootId), DocumentsContract.Document.MIME_TYPE_DIR, "Deleted")
                ?.let { DocumentsContract.getDocumentId(it) }
            ?: error("Couldn't create the Deleted folder")
        file(name, trashId)?.let { DocumentsContract.deleteDocument(resolver, doc(it.id)) }
        val moved = runCatching { DocumentsContract.moveDocument(resolver, doc(f.id), doc(rootId), doc(trashId)) }.getOrNull()
        if (moved == null) {
            // The folder's app can't move files: copy into Deleted, then remove the original.
            val tmp = File.createTempFile("deleted", ".inkpad", ctx.cacheDir)
            try {
                copyOut(name, tmp)
                write(trashId, name, tmp)
                DocumentsContract.deleteDocument(resolver, doc(f.id))
            } finally { tmp.delete() }
        }
    }

    override fun copyOut(name: String, dest: File) {
        val f = file(name) ?: error("$name is gone")
        resolver.openInputStream(doc(f.id))?.use { inp -> dest.outputStream().use { inp.copyTo(it) } } ?: error("Couldn't read $name")
    }

    override fun meta(name: String): Meta? {
        val tmp = File.createTempFile("meta", ".inkpad", ctx.cacheDir)
        return try { copyOut(name, tmp); Store.readMeta(tmp) } finally { tmp.delete() }
    }
}

/**
 * Keeps a plain copy of every notebook outside the app (see [BackupFolder]). That folder survives
 * uninstalling the app and clearing its data, and any file manager or sync app can see it.
 */
object Backup {
    private var app: Context? = null
    private var folder: BackupFolder? = null

    /** Copies to a picked folder go through another app, so they run here instead of on the caller's thread. */
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()

    var lastAt by mutableLongStateOf(0L)
        private set
    var status by mutableStateOf("")
        private set

    /** The Play build asks for a folder; the GitHub build asks for the "All files access" switch. */
    val picksFolder: Boolean get() = BuildConfig.PLAY_STORE

    fun init(ctx: Context) {
        val c = ctx.applicationContext
        app = c
        folder = if (picksFolder) PickedFolder(c) else DirFolder(
            dir = { File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Inkpad") },
            label = "Documents/Inkpad",
            access = { Environment.isExternalStorageManager() },
            onWritten = { MediaScannerConnection.scanFile(c, arrayOf(it.path), null, null) }, // so a PC sees it over USB
        )
    }

    /** Whether copies are being kept: the GitHub build needs "All files access", the Play build a chosen folder. */
    fun hasAccess(): Boolean = folder?.ready() == true

    /** Where copies go, for messages. */
    val where: String get() = folder?.label ?: "Documents/Inkpad"

    fun accessIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))

    /** Where the folder picker opens: Documents on the tablet. */
    val pickerStart: Uri get() = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")

    /** The Play build: the user picked [uri] as the backup folder. */
    fun setFolder(uri: Uri): Boolean = runCatching { (folder as PickedFolder).set(uri) }
        .onFailure { status = "Backup failed: couldn't use that folder" }.isSuccess

    /**
     * Called after every save of a notebook file: mirror it into the backup folder. Some saves happen on the main
     * thread (closing a notebook, leaving the app), so the Play build's copy, which goes through the folder's app,
     * runs on a background thread, one copy at a time and in order.
     */
    fun onSaved(nb: Notebook, saved: File) {
        val f = folder ?: return
        if (nb.id.isEmpty() || !f.ready()) return
        val id = nb.id
        val title = nb.title
        val copy = Runnable {
            try {
                mirrorInto(f, id, title, saved)
                lastAt = System.currentTimeMillis()
                status = "Saved to ${f.label}"
            } catch (e: Exception) {
                status = "Backup failed: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        if (f is PickedFolder) worker.execute(copy) else copy.run()
    }

    /** A notebook was deleted in the app: keep its backup, but move it out of the way into Deleted/. */
    fun onDeleted(id: String) {
        val f = folder ?: return
        if (!f.ready()) return
        runCatching { f.list().filter { parseBackupId(it.name) == id }.forEach { f.moveToDeleted(it.name) } }
    }

    /** Copies every notebook in the library into the backup folder. */
    fun backupAll(ctx: Context) {
        val f = folder ?: return
        if (!f.ready()) return
        val copies = try { f.list().associateBy { it.name } } catch (e: Exception) {
            status = "Backup failed: ${e.message ?: e.javaClass.simpleName}"
            return
        }
        for (m in Library.list(ctx)) {
            val file = Library.file(ctx, m.id)
            // Skip notebooks whose backup copy is already current (same name, same size, not older).
            if (backupIsCurrent(copies[backupFileName(m.title, m.id)], file.length(), file.lastModified())) continue
            val nb = Store.load(file) ?: continue
            onSaved(nb, file)
        }
    }

    /** Backup-folder notebooks that aren't in the app (e.g. after reinstalling or clearing data). */
    fun restorable(ctx: Context): List<Restorable> {
        val f = folder ?: return emptyList()
        if (!f.ready()) return emptyList()
        val copies = runCatching { f.list() }.getOrDefault(emptyList())
        return copies.mapNotNull { c ->
            val id = parseBackupId(c.name) ?: return@mapNotNull null
            if (Library.file(ctx, id).exists()) return@mapNotNull null
            val meta = runCatching { f.meta(c.name) }.getOrNull() ?: return@mapNotNull null
            Restorable(id, meta.title, meta.pages, c.name)
        }.sortedBy { it.title.lowercase() }
    }

    fun restore(ctx: Context, items: List<Restorable>): Int {
        val f = folder ?: return 0
        var n = 0
        for (r in items) {
            runCatching {
                val dest = Library.file(ctx, r.id)
                if (dest.exists()) return@runCatching
                dest.parentFile?.mkdirs()
                val tmp = File(dest.path + ".restoring")
                f.copyOut(r.name, tmp)
                if (tmp.renameTo(dest)) n++ else tmp.delete()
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
