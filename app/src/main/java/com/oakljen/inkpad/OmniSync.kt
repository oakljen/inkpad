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

const val OMNI_MAX_PAGES = 100
const val OMNI_MAX_FILE_BYTES = 20L * 1024 * 1024
const val OMNI_MAX_PNG_BYTES = 5L * 1024 * 1024
const val OMNI_MAX_TOTAL_BYTES = 60L * 1024 * 1024
const val OMNI_TOKEN_REJECTED = "Token rejected: make a new one in Omni Settings"
const val OMNI_OFFLINE = "Offline, will retry"

private val CLIENT_ID = Regex("[A-Za-z0-9-]{1,64}")
fun omniValidClientId(id: String) = CLIENT_ID.matches(id)

/** Server address without trailing slashes, or null if it isn't an http(s) address. */
fun omniBaseUrl(raw: String): String? {
    val u = raw.trim().trimEnd('/')
    return if (Regex("https?://[^\\s/]+(/\\S*)?").matches(u)) u else null
}

fun omniEndpoint(base: String, clientId: String) = "$base/api/notebooks/$clientId"

/** Title for the `title` part: 1-200 characters. */
fun omniTitle(title: String) = title.trim().take(200).ifEmpty { "Notebook" }

/** True when this notebook version was already uploaded (the modifiedAt skip check). */
fun omniShouldSkip(stored: Long, modifiedAt: Long, force: Boolean) = !force && stored == modifiedAt

/** One multipart part: a text value, or a file streamed from disk. */
class OmniPart(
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
class OmniMultipart(val parts: List<OmniPart>, val boundary: String = "----inkpad" + java.lang.Long.toHexString(System.nanoTime())) {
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
fun omniParts(title: String, modifiedAt: Long, inkpad: File, pngs: List<File>): List<OmniPart> = buildList {
    add(OmniPart("title", text = omniTitle(title)))
    add(OmniPart("modifiedAt", text = modifiedAt.toString()))
    add(OmniPart("pageCount", text = pngs.size.toString()))
    add(OmniPart("file", file = inkpad, filename = inkpad.name, contentType = "application/octet-stream"))
    pngs.forEachIndexed { i, f -> add(OmniPart("page-$i", file = f, filename = "page-$i.png", contentType = "image/png")) }
}

/** What the server said, after the network call. */
class OmniResponse(val code: Int, val retryAfterSec: Long?, val body: String)

/** Sends one PUT. Throws IOException when the network fails. */
fun interface OmniTransport {
    fun put(url: String, token: String, body: OmniMultipart): OmniResponse
}

sealed class OmniResult {
    class Done(val status: String, val pagesChanged: List<Int>, val pageUrl: String?) : OmniResult()
    /** 409: the server already has something newer. Treated as nothing to do. */
    object Stale : OmniResult()
    object TokenRejected : OmniResult()
    object Offline : OmniResult()
    /** 429/503 that outlasted our patience. */
    class Busy(val message: String) : OmniResult()
    /** Any other 4xx/5xx: not retried. */
    class Failed(val message: String) : OmniResult()
}

/** Retry the call after `delayMs`, or null to stop. */
fun omniRetryDelayMs(code: Int, retryAfterSec: Long?, attempt: Int, maxAttempts: Int = 4, maxWaitMs: Long = 60_000): Long? {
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
fun omniParseResponse(code: Int, body: String): OmniResult = when {
    code == 200 -> {
        val ints = Regex("\"pagesChanged\"\\s*:\\s*\\[([^\\]]*)\\]").find(body)?.groupValues?.get(1)
            ?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
        OmniResult.Done(jsonString(body, "status") ?: "updated", ints, jsonString(body, "pageUrl"))
    }
    code == 401 -> OmniResult.TokenRejected
    code == 409 -> OmniResult.Stale
    code == 429 || code == 503 -> OmniResult.Busy("Omni is busy, will retry")
    else -> OmniResult.Failed(jsonString(body, "message") ?: "Omni said $code")
}

/** Upload with retries. `sleep` is injectable so tests don't wait. */
fun omniUpload(
    transport: OmniTransport, url: String, token: String, body: OmniMultipart,
    sleep: (Long) -> Unit = { Thread.sleep(it) }, maxAttempts: Int = 4,
): OmniResult {
    var attempt = 0
    while (true) {
        val resp = try { transport.put(url, token, body) } catch (e: IOException) { null }
        val code = resp?.code ?: NETWORK_ERROR
        val wait = omniRetryDelayMs(code, resp?.retryAfterSec, attempt, maxAttempts)
        if (wait != null) { sleep(wait); attempt++; continue }
        return if (resp == null) OmniResult.Offline else omniParseResponse(resp.code, resp.body)
    }
}

/** The real network layer: streams the body with a fixed length (no buffering). */
class HttpTransport : OmniTransport {
    override fun put(url: String, token: String, body: OmniMultipart): OmniResponse {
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
            return OmniResponse(code, c.getHeaderField("Retry-After")?.trim()?.toLongOrNull(), text)
        } finally {
            c.disconnect()
        }
    }
}

// ---- The sync object ----

/**
 * Uploads each notebook (its .inkpad file plus one PNG per page) to an Omni server with a device token.
 * Runs alongside CloudSync; both can be on.
 */
object OmniSync {
    private const val PREFS = "omni_sync"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    /** Swappable for tests. */
    var transport: OmniTransport = HttpTransport()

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

    val ready: Boolean get() = enabled && omniBaseUrl(url) != null && token.isNotBlank() && !rejected

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = prefs(ctx)
        url = p.getString("url", "") ?: ""
        token = p.getString("token", "") ?: ""
        enabled = p.getBoolean("enabled", false)
        lastSyncAt = p.getLong("last", 0L)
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
        status = if (omniBaseUrl(u) == null && u.isNotEmpty()) "Address must start with https://" else "Saved"
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("enabled", on).apply()
        enabled = on
        if (!on) status = ""
    }

    /** Sync one notebook in the background if it changed since it was last uploaded. */
    fun request(ctx: Context, nb: Notebook) {
        if (!ready || nb.id.isEmpty()) return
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
            val all = Library.list(app)
            var done = 0
            for (m in all) {
                if (!ready) break
                if (omniShouldSkip(prefs(app).getLong("mod_${m.id}", -1L), m.modifiedAt, force)) { done++; continue }
                val nb = Store.load(Library.file(app, m.id)) ?: continue
                val s = nb.syncSnap()
                if (sync(app, SyncSnap(m.id, s.title, s.modifiedAt, s.pages), force)) done++
            }
            if (done == all.size && all.isNotEmpty() && ready) status = "Synced ${all.size} ${if (all.size == 1) "notebook" else "notebooks"}"
        }
    }

    private suspend fun sync(ctx: Context, snap: SyncSnap, force: Boolean): Boolean = lock.withLock {
        val base = omniBaseUrl(url)
        if (!ready || base == null) return@withLock false
        val p = prefs(ctx)
        if (omniShouldSkip(p.getLong("mod_${snap.id}", -1L), snap.modifiedAt, force)) return@withLock true
        if (!omniValidClientId(snap.id)) { status = "Sync failed: bad notebook id"; return@withLock false }
        val src = Library.file(ctx, snap.id)
        if (!src.exists()) return@withLock false
        busy = true
        status = "Syncing “${snap.title}” to Omni…"
        val tmp = File(ctx.cacheDir, "omni_${snap.id}").apply { deleteRecursively(); mkdirs() }
        try {
            val pages = snap.pages.take(OMNI_MAX_PAGES)
            val pngs = pages.mapIndexed { i, pg ->
                val f = File(tmp, "page-$i.png")
                // One page in memory at a time; each goes to disk and is streamed from there.
                f.writeBytes(Exporter.png(pg.inks, pg.paper, pg.pattern, withPaper = true, Exporter.contentRect(pg.inks)))
                f
            }
            val problem = when {
                pngs.isEmpty() -> "no pages"
                src.length() > OMNI_MAX_FILE_BYTES -> "notebook file is over 20 MB"
                pngs.any { it.length() > OMNI_MAX_PNG_BYTES } -> "a page image is over 5 MB"
                else -> null
            }
            if (problem != null) { status = "Sync failed: $problem"; return@withLock false }
            val body = OmniMultipart(omniParts(snap.title, snap.modifiedAt, src, pngs))
            if (body.contentLength() > OMNI_MAX_TOTAL_BYTES) { status = "Sync failed: notebook is over 60 MB"; return@withLock false }

            when (val r = omniUpload(transport, omniEndpoint(base, snap.id), token, body)) {
                is OmniResult.Done, OmniResult.Stale -> {
                    val now = System.currentTimeMillis()
                    p.edit().putLong("mod_${snap.id}", snap.modifiedAt).putLong("last", now).apply()
                    lastSyncAt = now
                    status = "Up to date"
                    true
                }
                OmniResult.TokenRejected -> { rejected = true; status = OMNI_TOKEN_REJECTED; false }
                OmniResult.Offline -> { status = OMNI_OFFLINE; false }
                is OmniResult.Busy -> { status = r.message; false }
                is OmniResult.Failed -> { status = "Sync failed: ${r.message}"; false }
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
