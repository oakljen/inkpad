package com.oakljen.inkpad

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date

// ---- Pure logic (unit-tested; no Android types) ----

const val SYSTEM_MAX_PAGES = 100
const val SYSTEM_MAX_FILE_BYTES = 20L * 1024 * 1024
const val SYSTEM_MAX_PNG_BYTES = 5L * 1024 * 1024
const val SYSTEM_MAX_TOTAL_BYTES = 60L * 1024 * 1024
const val SYSTEM_TOKEN_REJECTED = "Token rejected: make a new one in your system's settings"
const val SYSTEM_OFFLINE = "Offline, will retry"

private val CLIENT_ID = Regex("[A-Za-z0-9-]{1,64}")
fun systemValidClientId(id: String) = CLIENT_ID.matches(id)

/** Server address without trailing slashes, or null if it isn't an http(s) address. */
fun systemBaseUrl(raw: String): String? {
    val u = raw.trim().trimEnd('/')
    return if (Regex("https?://[^\\s/]+(/\\S*)?").matches(u)) u else null
}

fun systemEndpoint(base: String, clientId: String) = "$base/api/notebooks/$clientId"

/** Title for the `title` part: 1-200 characters. */
fun systemTitle(title: String) = title.trim().take(200).ifEmpty { "Notebook" }

/** True when this notebook version was already uploaded (the modifiedAt skip check). */
fun systemShouldSkip(stored: Long, modifiedAt: Long, force: Boolean) = !force && stored == modifiedAt

/** A notebook syncs only when the system is set up and switched on AND the notebook itself is switched on. */
fun systemShouldSync(configured: Boolean, enabled: Boolean, notebookOn: Boolean) = configured && enabled && notebookOn

/** The "Sync with system" switch for a new notebook starts at the user's default; it is only offered once configured. */
fun systemNewNotebookStart(newDefault: Boolean) = newDefault

/** One multipart part: a text value, or a file streamed from disk. */
class SystemPart(
    val name: String,
    val text: String? = null,
    val file: File? = null,
    val filename: String? = null,
    val contentType: String? = null,
) {
    internal val header: ByteArray = buildString {
        append("Content-Disposition: form-data; name=\"").append(name).append('"')
        if (file != null) append("; filename=\"").append((filename ?: file.name).replace(Regex("[\"\\r\\n\\\\]"), "_")).append('"')
        append("\r\n")
        if (contentType != null) append("Content-Type: ").append(contentType).append("\r\n")
        append("\r\n")
    }.toByteArray(Charsets.UTF_8)
    internal val textBytes: ByteArray? = text?.toByteArray(Charsets.UTF_8)
    internal val size: Long get() = textBytes?.size?.toLong() ?: file!!.length()
}

/** A multipart/form-data body written straight to the connection, so files are never held in memory. */
class SystemMultipart(val parts: List<SystemPart>, val boundary: String = "----inkpad" + java.lang.Long.toHexString(System.nanoTime())) {
    private val open = "--$boundary\r\n".toByteArray(Charsets.UTF_8)
    private val sep = "\r\n".toByteArray(Charsets.UTF_8)
    private val close = "--$boundary--\r\n".toByteArray(Charsets.UTF_8)

    val contentType: String get() = "multipart/form-data; boundary=$boundary"

    fun contentLength(): Long =
        parts.sumOf { open.size + it.header.size + it.size + sep.size } + close.size

    fun writeTo(out: OutputStream) {
        val buf = ByteArray(16 * 1024)
        for (p in parts) {
            out.write(open); out.write(p.header)
            val t = p.textBytes
            if (t != null) out.write(t) else p.file!!.inputStream().use { copy(it, out, buf) }
            out.write(sep)
        }
        out.write(close)
    }

    private fun copy(src: InputStream, out: OutputStream, buf: ByteArray) {
        while (true) { val n = src.read(buf); if (n < 0) break; out.write(buf, 0, n) }
    }
}

/**
 * Parts in the frozen contract's order: title, modifiedAt, pageCount, file, page-0..page-{N-1}.
 * `pngs` are the rendered pages (already on disk).
 */
fun systemParts(title: String, modifiedAt: Long, inkpad: File, pngs: List<File>): List<SystemPart> = buildList {
    add(SystemPart("title", text = systemTitle(title)))
    add(SystemPart("modifiedAt", text = modifiedAt.toString()))
    add(SystemPart("pageCount", text = pngs.size.toString()))
    add(SystemPart("file", file = inkpad, filename = inkpad.name, contentType = "application/octet-stream"))
    pngs.forEachIndexed { i, f -> add(SystemPart("page-$i", file = f, filename = "page-$i.png", contentType = "image/png")) }
}

/** What the server said, after the network call. */
class SystemResponse(val code: Int, val retryAfterSec: Long?, val body: String)

/** Sends one PUT. Throws IOException when the network fails. */
fun interface SystemTransport {
    fun put(url: String, token: String, body: SystemMultipart): SystemResponse
}

sealed class SystemResult {
    class Done(val status: String, val pagesChanged: List<Int>, val pageUrl: String?) : SystemResult()
    /** 409: the server already has something newer. Treated as nothing to do. */
    object Stale : SystemResult()
    object TokenRejected : SystemResult()
    object Offline : SystemResult()
    /** 429/503 that outlasted our patience. */
    class Busy(val message: String) : SystemResult()
    /** Any other 4xx/5xx: not retried. */
    class Failed(val message: String) : SystemResult()
}

/** Retry the call after `delayMs`, or null to stop. */
fun systemRetryDelayMs(code: Int, retryAfterSec: Long?, attempt: Int, maxAttempts: Int = 4, maxWaitMs: Long = 60_000): Long? {
    if (attempt + 1 >= maxAttempts) return null
    val retryable = code == 429 || code == 503 || code == NETWORK_ERROR
    if (!retryable) return null
    val backoff = 2_000L shl attempt.coerceAtMost(10)
    val wait = if (retryAfterSec != null && retryAfterSec >= 0) maxOf(retryAfterSec * 1000, 0L) else backoff
    // A server asking for longer than we'll sit here: give up now; the next save or app start tries again.
    return if (wait > maxWaitMs) null else wait
}

/** Pseudo status code for "no response at all". */
const val NETWORK_ERROR = -1

private fun jsonString(body: String, key: String): String? =
    Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(body)?.groupValues?.get(1)
        ?.replace("\\\"", "\"")?.replace("\\\\", "\\")

/** Turns a final (non-retried) response into a result. */
fun systemParseResponse(code: Int, body: String): SystemResult = when {
    code == 200 -> {
        val ints = Regex("\"pagesChanged\"\\s*:\\s*\\[([^\\]]*)\\]").find(body)?.groupValues?.get(1)
            ?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
        SystemResult.Done(jsonString(body, "status") ?: "updated", ints, jsonString(body, "pageUrl"))
    }
    code == 401 -> SystemResult.TokenRejected
    code == 409 -> SystemResult.Stale
    code == 429 || code == 503 -> SystemResult.Busy("The system is busy, will retry")
    else -> SystemResult.Failed(jsonString(body, "message") ?: "The system said $code")
}

/** Upload with retries. `sleep` is injectable so tests don't wait. */
fun systemUpload(
    transport: SystemTransport, url: String, token: String, body: SystemMultipart,
    sleep: (Long) -> Unit = { Thread.sleep(it) }, maxAttempts: Int = 4,
): SystemResult {
    var attempt = 0
    while (true) {
        val resp = try { transport.put(url, token, body) } catch (e: IOException) { null }
        val code = resp?.code ?: NETWORK_ERROR
        val wait = systemRetryDelayMs(code, resp?.retryAfterSec, attempt, maxAttempts)
        if (wait != null) { sleep(wait); attempt++; continue }
        return if (resp == null) SystemResult.Offline else systemParseResponse(resp.code, resp.body)
    }
}

/** The real network layer: streams the body with a fixed length (no buffering). */
class HttpTransport : SystemTransport {
    override fun put(url: String, token: String, body: SystemMultipart): SystemResponse {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "PUT"
            c.doOutput = true
            c.connectTimeout = 15_000
            c.readTimeout = 120_000
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", body.contentType)
            c.setFixedLengthStreamingMode(body.contentLength())
            c.outputStream.use { body.writeTo(it) }
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            return SystemResponse(code, c.getHeaderField("Retry-After")?.trim()?.toLongOrNull(), text)
        } finally {
            c.disconnect()
        }
    }
}

// ---- The sync object ----

/**
 * Uploads each notebook (its .inkpad file plus one PNG per page) to your own server with a device token.
 * Runs alongside CloudSync; both can be on.
 */
object SystemSync {
    private const val PREFS = "system_sync"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    /** Swappable for tests. */
    var transport: SystemTransport = HttpTransport()

    var url by mutableStateOf("")
        private set
    // Plain private SharedPreferences: androidx.security is not a dependency of this app.
    var token by mutableStateOf("")
        private set
    var enabled by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var lastSyncAt by mutableLongStateOf(0L)
        private set

    private var rejected = false

    /** New notebooks start with sync on (a setting; off unless the user chose otherwise). */
    var syncNewByDefault by mutableStateOf(false)
        private set

    /** The address and token are filled in. */
    val configured: Boolean get() = systemBaseUrl(url) != null && token.isNotBlank()

    /** Whether to show per-notebook sync switches: set up and switched on in Settings. */
    val offersChoice: Boolean get() = configured && enabled

    // Per-notebook choice lives in SharedPreferences keyed by notebook id (not in the .inkpad file, so old
    // files and backups stay readable and unchanged).
    fun isOn(ctx: Context, id: String) = prefs(ctx).getBoolean("nb_$id", false)

    fun setOn(ctx: Context, id: String, on: Boolean) {
        prefs(ctx).edit().putBoolean("nb_$id", on).apply()
    }

    fun setSyncNewByDefault(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("new_default", on).apply()
        syncNewByDefault = on
    }

    val ready: Boolean get() = enabled && systemBaseUrl(url) != null && token.isNotBlank() && !rejected

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = prefs(ctx)
        url = p.getString("url", "") ?: ""
        token = p.getString("token", "") ?: ""
        enabled = p.getBoolean("enabled", false)
        lastSyncAt = p.getLong("last", 0L)
        syncNewByDefault = p.getBoolean("new_default", false)
        if (enabled && url.isNotEmpty()) status = if (lastSyncAt > 0) "Up to date" else "Waiting to sync"
    }

    /** Saves the address and token. A new address means nothing is uploaded there yet. */
    fun configure(ctx: Context, newUrl: String, newToken: String) {
        val u = newUrl.trim(); val t = newToken.trim()
        val p = prefs(ctx)
        p.edit().apply {
            if (u != url) p.all.keys.filter { it.startsWith("mod_") }.forEach { remove(it) }
            putString("url", u); putString("token", t)
        }.apply()
        url = u; token = t; rejected = false
        status = if (systemBaseUrl(u) == null && u.isNotEmpty()) "Address must start with https://" else "Saved"
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("enabled", on).apply()
        enabled = on
        if (!on) status = ""
    }

    /** Sync one notebook in the background if it changed since it was last uploaded. */
    fun request(ctx: Context, nb: Notebook) {
        if (nb.id.isEmpty() || !systemShouldSync(ready, true, isOn(ctx, nb.id))) return
        // The hooks that call this save the notebook to its file first, so the file matches this snapshot.
        val snap = nb.syncSnap()
        val app = ctx.applicationContext
        scope.launch { sync(app, snap, force = false) }
    }

    /** On app start: upload every notebook that changed since its last upload. */
    fun start(ctx: Context) = run(ctx, force = false)

    /** "Sync all now": upload everything again (the server ignores unchanged copies). */
    fun syncAll(ctx: Context) = run(ctx, force = true)

    private fun run(ctx: Context, force: Boolean) {
        if (!ready) return
        val app = ctx.applicationContext
        scope.launch {
            val all = Library.list(app).filter { isOn(app, it.id) }
            var done = 0
            for (m in all) {
                if (!ready) break
                if (systemShouldSkip(prefs(app).getLong("mod_${m.id}", -1L), m.modifiedAt, force)) { done++; continue }
                val nb = Store.load(Library.file(app, m.id)) ?: continue
                val s = nb.syncSnap()
                if (sync(app, SyncSnap(m.id, s.title, s.modifiedAt, s.pages), force)) done++
            }
            if (done == all.size && all.isNotEmpty() && ready) status = "Synced ${all.size} ${if (all.size == 1) "notebook" else "notebooks"}"
        }
    }

    private suspend fun sync(ctx: Context, snap: SyncSnap, force: Boolean): Boolean = lock.withLock {
        val base = systemBaseUrl(url)
        if (!ready || base == null) return@withLock false
        val p = prefs(ctx)
        if (systemShouldSkip(p.getLong("mod_${snap.id}", -1L), snap.modifiedAt, force)) return@withLock true
        if (!systemValidClientId(snap.id)) { status = "Sync failed: bad notebook id"; return@withLock false }
        val src = Library.file(ctx, snap.id)
        if (!src.exists()) return@withLock false
        busy = true
        status = "Syncing “${snap.title}” to your system…"
        val tmp = File(ctx.cacheDir, "system_${snap.id}").apply { deleteRecursively(); mkdirs() }
        try {
            val pages = snap.pages.take(SYSTEM_MAX_PAGES)
            val pngs = pages.mapIndexed { i, pg ->
                val f = File(tmp, "page-$i.png")
                // One page in memory at a time; each goes to disk and is streamed from there.
                f.writeBytes(Exporter.png(pg.inks, pg.paper, pg.pattern, withPaper = true, Exporter.contentRect(pg.inks)))
                f
            }
            val problem = when {
                pngs.isEmpty() -> "no pages"
                src.length() > SYSTEM_MAX_FILE_BYTES -> "notebook file is over 20 MB"
                pngs.any { it.length() > SYSTEM_MAX_PNG_BYTES } -> "a page image is over 5 MB"
                else -> null
            }
            if (problem != null) { status = "Sync failed: $problem"; return@withLock false }
            val body = SystemMultipart(systemParts(snap.title, snap.modifiedAt, src, pngs))
            if (body.contentLength() > SYSTEM_MAX_TOTAL_BYTES) { status = "Sync failed: notebook is over 60 MB"; return@withLock false }

            when (val r = systemUpload(transport, systemEndpoint(base, snap.id), token, body)) {
                is SystemResult.Done, SystemResult.Stale -> {
                    val now = System.currentTimeMillis()
                    p.edit().putLong("mod_${snap.id}", snap.modifiedAt).putLong("last", now).apply()
                    lastSyncAt = now
                    status = "Up to date"
                    true
                }
                SystemResult.TokenRejected -> { rejected = true; status = SYSTEM_TOKEN_REJECTED; false }
                SystemResult.Offline -> { status = SYSTEM_OFFLINE; false }
                is SystemResult.Busy -> { status = r.message; false }
                is SystemResult.Failed -> { status = "Sync failed: ${r.message}"; false }
            }
        } catch (e: Exception) {
            status = "Sync failed: ${e.message ?: e.javaClass.simpleName}"
            false
        } finally {
            tmp.deleteRecursively()
            busy = false
        }
    }

    fun describeLast(): String =
        if (lastSyncAt <= 0) "" else "Last synced " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(lastSyncAt))
}
