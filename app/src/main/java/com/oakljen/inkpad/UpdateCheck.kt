package com.oakljen.inkpad

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL

/** The newest GitHub release: its tag (e.g. "v1.2.0") and the page to open. */
class LatestRelease(val tag: String, val url: String)

/** "v1.2.10" -> [1, 2, 10]; anything non-numeric after the digits is ignored. Null if no digits. */
fun versionParts(v: String): List<Int>? {
    val m = Regex("\\d+(\\.\\d+)*").find(v.trim().removePrefix("v").removePrefix("V")) ?: return null
    return m.value.split('.').map { it.toIntOrNull() ?: 0 }
}

/** True when `latest` is a higher version than `installed`. Unparseable versions are never "newer". */
fun isNewerVersion(latest: String, installed: String): Boolean {
    val a = versionParts(latest) ?: return false
    val b = versionParts(installed) ?: return false
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

/** Reads `tag_name` and `html_url` out of GitHub's "latest release" JSON. */
fun parseLatestRelease(json: String): LatestRelease? {
    fun field(k: String) = Regex("\"$k\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)?.groupValues?.get(1)?.replace("\\/", "/")
    val tag = field("tag_name") ?: return null
    val url = field("html_url") ?: return null
    return if (url.startsWith("https://")) LatestRelease(tag, url) else null
}

/** Once a day, asks GitHub for the latest release; if it is newer than the installed app, shows a banner. */
object UpdateCheck {
    private const val PREFS = "update_check"
    private const val REPO = "oakljen/inkpad"
    private const val DAY = 24L * 60 * 60 * 1000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var available by mutableStateOf<LatestRelease?>(null)
        private set

    fun installedVersion(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

    /** Fails silently (offline, rate-limited, bad reply). */
    fun check(ctx: Context) {
        val app = ctx.applicationContext
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - p.getLong("checked", 0L) < DAY) {
            // Checked recently: reuse what we found then.
            showIfNewer(app, p.getString("tag", null), p.getString("url", null))
            return
        }
        scope.launch {
            runCatching {
                val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 10_000; c.readTimeout = 10_000
                    c.setRequestProperty("Accept", "application/vnd.github+json")
                    if (c.responseCode != 200) return@runCatching
                    val r = parseLatestRelease(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }) ?: return@runCatching
                    p.edit().putLong("checked", now).putString("tag", r.tag).putString("url", r.url).apply()
                    showIfNewer(app, r.tag, r.url)
                } finally { c.disconnect() }
            }
        }
    }

    private fun showIfNewer(ctx: Context, tag: String?, url: String?) {
        if (tag == null || url == null) return
        if (isNewerVersion(tag, installedVersion(ctx))) available = LatestRelease(tag, url)
    }

    /** Hides the banner until a newer release than this one appears. */
    fun dismiss() { available = null }

    fun open(ctx: Context, r: LatestRelease) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
