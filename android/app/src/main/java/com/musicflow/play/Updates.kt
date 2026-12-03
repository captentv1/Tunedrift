package com.musicflow.play

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** GitHub version only: finds a newer Tunedrift in the repository's releases, downloads it and opens the installer. */
object Updates {
    private const val LATEST = "https://api.github.com/repos/captentv1/Tunedrift/releases/latest"

    fun newer(a: String, b: String): Boolean {
        val x = a.trim('v').split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.trim('v').split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /** The latest release on GitHub: its version and the address of its Tunedrift.apk ("" when it has none). */
    suspend fun latest(): Pair<String, String> = withContext(Dispatchers.IO) {
        com.musicflow.play.online.Online.guard()
        val c = URL(LATEST).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "Tunedrift")
        if (c.responseCode != 200) throw Exception("error ${c.responseCode}")
        val o = JSONObject(c.inputStream.bufferedReader().readText())
        val assets = o.optJSONArray("assets")
        var url = ""
        for (i in 0 until (assets?.length() ?: 0)) {
            val a = assets!!.getJSONObject(i)
            if (a.optString("name") == "Tunedrift.apk") url = a.optString("browser_download_url")
        }
        o.optString("tag_name").trim('v') to url
    }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    /** The last answer of a check started from the settings (kept when the screen is left). */
    val status = kotlinx.coroutines.flow.MutableStateFlow("")

    /** "Check for updates": runs on its own, so leaving the screen or the app does not stop the download. */
    fun checkInBackground(ctx: Context) {
        if (status.value == "Checking…" || UpdateManager.progress != null) return
        status.value = "Checking…"
        scope.launch { status.value = check(ctx.applicationContext) }
    }

    /** Returns a short sentence for the settings ("Up to date", "Downloading 2.1.1.0…"). */
    suspend fun check(ctx: Context, install: Boolean = true, quiet: Boolean = false): String = withContext(Dispatchers.IO) {
        if (Td.isPlay) return@withContext "Updates come from Google Play"
        if (Td.prefs.offline.value) return@withContext "Offline mode is on"
        try {
            val c = URL(LATEST).openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 15000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "Tunedrift")
            if (c.responseCode != 200) return@withContext "Could not check (error ${c.responseCode})"
            val o = JSONObject(c.inputStream.bufferedReader().readText())
            val tag = o.optString("tag_name").trim('v')
            if (!newer(tag, BuildConfig.VERSION_NAME)) return@withContext "Up to date (${BuildConfig.VERSION_NAME})"
            val assets = o.optJSONArray("assets")
            var url = ""
            for (i in 0 until (assets?.length() ?: 0)) {
                val a = assets!!.getJSONObject(i)
                if (a.optString("name") == "Tunedrift.apk") url = a.optString("browser_download_url")
            }
            if (url.isEmpty()) return@withContext "Tunedrift $tag is out"
            if (!install) return@withContext "Tunedrift $tag is available"
            // Already downloaded (a quiet check before, or a try that was not installed): not downloaded again.
            if (UpdateManager.readyVersion(ctx).trim('v') == tag) {
                if (quiet) UpdateManager.notifyReady(ctx, tag) else withContext(Dispatchers.Main) { installApk(ctx) }
                return@withContext "Tunedrift $tag downloaded"
            }
            // "Wi-Fi only" (Settings → About): never on mobile data.
            if (Td.prefs.updatesWifiOnly.value && com.musicflow.play.online.Online.onMobileData(ctx))
                return@withContext "Tunedrift $tag is out: it downloads on Wi-Fi"
            // With a notification that shows the percent: it goes on with the app closed.
            WorkService.start(ctx, "Downloading Tunedrift $tag…", 0)
            val ok = try {
                UpdateManager.download(ctx, url) { pct -> if (pct >= 0) WorkService.update(ctx, "Downloading Tunedrift $tag: $pct %", pct) }
            } finally {
                if (com.musicflow.play.online.Online.queue.value.none { it.state == "queued" || it.state == "working" }) WorkService.stop(ctx)
            }
            if (!ok) return@withContext "Already downloading"
            val apk = UpdateManager.file(ctx)
            UpdateManager.verify(ctx, apk)
            if (quiet) UpdateManager.notifyReady(ctx, tag) else withContext(Dispatchers.Main) { installApk(ctx) }
            "Tunedrift $tag downloaded"
        } catch (e: Exception) {
            "Could not update: ${e.message}"
        }
    }

    fun installApk(ctx: Context) {
        val apk = UpdateManager.file(ctx)
        if (!apk.exists()) return
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            try { ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fichiers", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
