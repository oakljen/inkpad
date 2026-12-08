package com.oakljen.inkpad

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.DateFormat
import java.util.Date

/** A file name for a notebook's PDF: safe characters only, and unique among `taken` (lower-cased names). */
fun syncFileName(title: String, id: String, taken: Set<String>): String {
    val base = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').take(80).ifEmpty { "Notebook" }
    val plain = "$base.pdf"
    if (plain.lowercase() !in taken) return plain
    return "$base (${id.take(4)}).pdf"
}

/** Immutable copy of a notebook, safe to render on a background thread. */
class SyncSnap(val id: String, val title: String, val modifiedAt: Long, val pages: List<PageSnap>)

fun Notebook.syncSnap(): SyncSnap {
    val sheet = sheet()
    return SyncSnap(id, title, modifiedAt, pages.map { PageSnap(it.strokes, it.paper, it.pattern, sheet, it.dateMs) })
}

/**
 * Keeps a PDF of each notebook in a folder the user picked (e.g. inside OneDrive), through Android's
 * storage-access framework. The OneDrive app then uploads it, so it appears on the PC.
 */
object CloudSync {
    private const val PREFS = "cloud_sync"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    var folderUri by mutableStateOf<String?>(null)
        private set
    var folderName by mutableStateOf<String?>(null)
        private set
    var enabled by mutableStateOf(true)
        private set
    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var lastSyncAt by mutableLongStateOf(0L)
        private set

    /** True once the user has dismissed the "also keep a cloud copy?" prompt with "Not now". */
    var promptDismissed by mutableStateOf(false)
        private set

    fun dismissPrompt(ctx: Context) {
        prefs(ctx).edit().putBoolean("prompt_dismissed", true).apply()
        promptDismissed = true
    }

    val ready: Boolean get() = enabled && folderUri != null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = prefs(ctx)
        folderUri = p.getString("folder", null)
        folderName = p.getString("folderName", null)
        enabled = p.getBoolean("enabled", true)
        lastSyncAt = p.getLong("last", 0L)
        promptDismissed = p.getBoolean("prompt_dismissed", false)
        if (folderUri != null) status = if (lastSyncAt > 0) "Up to date" else "Waiting to sync"
    }

    fun setFolder(ctx: Context, uri: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val name = DocumentFile.fromTreeUri(ctx, uri)?.name
        // New folder = nothing in it yet, so forget what we thought was already synced.
        val p = prefs(ctx)
        p.edit().apply {
            p.all.keys.filter { it.startsWith("mod_") || it.startsWith("name_") || it.startsWith("bname_") }
                .forEach { remove(it) }
            putString("folder", uri.toString()); putString("folderName", name); putBoolean("enabled", true)
        }.apply()
        folderUri = uri.toString(); folderName = name; enabled = true
        status = "Folder set"
    }

    fun stop(ctx: Context) {
        prefs(ctx).edit().remove("folder").remove("folderName").apply()
        folderUri = null; folderName = null; status = ""
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("enabled", on).apply()
        enabled = on
    }

    /** Sync one notebook in the background if it changed since it was last synced. */
    fun request(ctx: Context, nb: Notebook) {
        if (!ready || nb.id.isEmpty()) return
        val snap = nb.syncSnap()
        val app = ctx.applicationContext
        scope.launch { sync(app, snap, force = false) }
    }

    /** Sync every notebook in the library, re-uploading all of them. */
    fun syncAll(ctx: Context) {
        if (folderUri == null) return
        val app = ctx.applicationContext
        scope.launch {
            val all = Library.list(app)
            var done = 0
            for (m in all) {
                val nb = Store.load(Library.file(app, m.id)) ?: continue
                if (sync(app, nb.syncSnap().let { SyncSnap(m.id, it.title, it.modifiedAt, it.pages) }, force = true)) done++
            }
            if (done == all.size) status = "Synced ${all.size} ${if (all.size == 1) "notebook" else "notebooks"}"
        }
    }

    private suspend fun sync(ctx: Context, snap: SyncSnap, force: Boolean): Boolean = lock.withLock {
        val uri = folderUri ?: return@withLock false
        val p = prefs(ctx)
        if (!force && p.getLong("mod_${snap.id}", -1L) == snap.modifiedAt) return@withLock true
        busy = true
        status = "Syncing “${snap.title}”…"
        try {
            val root = DocumentFile.fromTreeUri(ctx, Uri.parse(uri)) ?: error("Can't open the sync folder")
            if (!root.canWrite()) error("No permission for that folder; choose it again")
            val bytes = Exporter.pdf(snap.pages, withPaper = true)

            val taken = p.all.filterKeys { it.startsWith("name_") && it != "name_${snap.id}" }
                .values.map { (it as String).lowercase() }.toSet()
            val name = syncFileName(snap.title, snap.id, taken)
            val old = p.getString("name_${snap.id}", null)
            if (old != null && old != name) root.findFile(old)?.delete() // notebook was renamed

            write(ctx, root, name, bytes, "application/pdf")

            // Also the restorable notebook file, in a "Backup" subfolder (use "Restore from a folder" to bring it back).
            val src = Library.file(ctx, snap.id)
            if (src.exists()) {
                val bdir = root.findFile("Backup")?.takeIf { it.isDirectory }
                    ?: root.createDirectory("Backup") ?: error("Couldn't create the Backup folder")
                val bname = backupFileName(snap.title, snap.id)
                val oldB = p.getString("bname_${snap.id}", null)
                if (oldB != null && oldB != bname) bdir.findFile(oldB)?.delete()
                write(ctx, bdir, bname, src.readBytes(), "application/octet-stream")
                p.edit().putString("bname_${snap.id}", bname).apply()
            }

            p.edit().putString("name_${snap.id}", name).putLong("mod_${snap.id}", snap.modifiedAt)
                .putLong("last", System.currentTimeMillis()).apply()
            lastSyncAt = System.currentTimeMillis()
            status = "Up to date"
            true
        } catch (e: Exception) {
            status = "Sync failed: ${e.message ?: e.javaClass.simpleName}"
            false
        } finally {
            busy = false
        }
    }

    private fun write(ctx: Context, root: DocumentFile, name: String, bytes: ByteArray, mime: String) {
        val existing = root.findFile(name)
        if (existing != null) {
            // Overwrite in place; if the provider can't truncate, replace the file instead.
            val ok = runCatching {
                ctx.contentResolver.openOutputStream(existing.uri, "wt")?.use { it.write(bytes) } != null
            }.getOrDefault(false)
            if (ok) return
            existing.delete()
        }
        val created = root.createFile(mime, name) ?: error("Couldn't create $name")
        ctx.contentResolver.openOutputStream(created.uri, "w")?.use { it.write(bytes) }
            ?: error("Couldn't write $name")
    }

    fun describeLast(): String =
        if (lastSyncAt <= 0) "" else "Last synced " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(lastSyncAt))
}
