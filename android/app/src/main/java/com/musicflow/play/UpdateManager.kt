package com.musicflow.play

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.app.NotificationCompat
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

object UpdateManager {
    private const val PREFS = "mfp_update"
    private const val KEY_ID = "id"
    private const val UPDATE_CHANNEL = "musicflowplay_update"
    private const val NOTIF_ID = 4343
    const val EXTRA_INSTALLER = "installer_maj"

    fun file(ctx: Context): File =
        File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(ctx.filesDir, "Download"), "MusicFlowPlay-update.apk")

    private fun dm(ctx: Context) = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    /** Percent of the download under way (-1 = size unknown), or null when nothing is downloading. */
    @Volatile var progress: Int? = null
        private set
    /** The same, for the screens (Settings → About shows "Downloading 42 %"). */
    val percent = kotlinx.coroutines.flow.MutableStateFlow<Int?>(null)

    private fun setProgress(p: Int?) { progress = p; percent.value = p }

    /** Old versions downloaded with Android's download manager: forget that download (it could stay waiting). */
    fun forgetOldDownload(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = prefs.getLong(KEY_ID, -1L)
        if (id >= 0) {
            try { dm(ctx).remove(id) } catch (e: Exception) { }
            prefs.edit().remove(KEY_ID).apply()
        }
    }

    /**
     * Downloads the update itself (no download manager: on some phones its download stayed "waiting" for ever, so
     * "Update" did nothing). Blocking; one at a time: a second call while one runs returns false at once.
     * A download cut before its end (network lost, app closed) goes on from where it stopped the next time, for the
     * same version: the part already there is kept, never downloaded twice.
     */
    fun download(ctx: Context, url: String, onProgress: (Int) -> Unit): Boolean {
        synchronized(this) {
            if (progress != null) return false
            setProgress(-1)
        }
        try {
            forgetOldDownload(ctx)
            val f = file(ctx)
            f.parentFile?.mkdirs()
            val part = File(f.path + ".part")
            val partOf = File(f.path + ".part.url")
            // A part of another version: started again.
            if (!partOf.exists() || partOf.readText() != url) { part.delete(); partOf.writeText(url) }
            f.delete()
            var have = if (part.exists()) part.length() else 0L
            var address = url
            var conn: java.net.HttpURLConnection
            var hops = 0
            var complete = false
            var status = 0
            while (true) {  // GitHub sends the file from another address (redirect)
                conn = (java.net.URL(address).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 20000; readTimeout = 30000; instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "MusicFlowPlay")
                    if (have > 0) setRequestProperty("Range", "bytes=$have-")
                }
                val code = conn.responseCode
                if (code in 300..399 && hops < 8) {
                    val next = conn.getHeaderField("Location") ?: throw Exception("download failed (redirect)")
                    conn.disconnect()
                    address = java.net.URL(java.net.URL(address), next).toString()
                    if (!address.startsWith("https://")) throw Exception("download address refused")
                    hops++
                    continue
                }
                // The part is already the whole file.
                if (code == 416 && have > 0) { conn.disconnect(); complete = true; break }
                if (code != 200 && code != 206) { conn.disconnect(); throw Exception("download failed (error $code)") }
                // The server sent the whole file again: written from the start.
                if (code == 200) have = 0L
                status = code
                break
            }
            if (!complete) {
                val total = if (status == 206) (conn.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L)
                    else conn.contentLengthLong
                var done = have
                var last = -2
                conn.inputStream.use { input ->
                    java.io.FileOutputStream(part, have > 0).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val pct = if (total > 0) (done * 100 / total).toInt().coerceAtMost(99) else -1
                            if (pct != last) { last = pct; setProgress(pct); onProgress(pct) }
                        }
                    }
                }
                conn.disconnect()
                if (total > 0 && done != total) throw Exception("download interrupted: it goes on from there next time")
            }
            if (!part.renameTo(f)) throw Exception("could not save the update")
            partOf.delete()
            return true
        } finally {
            setProgress(null)
        }
    }

    // ---- Old versions (Settings → Storage) ----

    /** Update files no longer needed: the downloaded APK once installed (or older), and APKs of old versions. */
    private fun oldFiles(ctx: Context): List<File> {
        val out = ArrayList<File>()
        val dir = file(ctx).parentFile
        val current = try { PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0)) } catch (e: Exception) { Long.MAX_VALUE }
        fun stale(f: File): Boolean = try {
            val info = ctx.packageManager.getPackageArchiveInfo(f.path, 0)
            // Not readable (broken), or not newer than the app installed.
            info == null || (info.packageName == ctx.packageName && PackageInfoCompat.getLongVersionCode(info) <= current)
        } catch (e: Exception) { true }
        for (f in dir?.listFiles().orEmpty()) {
            when {
                f.name.endsWith(".apk") && progress == null && stale(f) -> out.add(f)
                // A part of an update that is no longer the latest (kept only while it can still be finished).
                f.name.endsWith(".part") && progress == null && f.lastModified() < System.currentTimeMillis() - 7 * 86400_000L -> out.add(f)
            }
        }
        // Tunedrift APKs downloaded by hand in the phone's Download folder (when Android lets the app see them).
        val pub = try { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) } catch (e: Exception) { null }
        for (f in pub?.listFiles().orEmpty()) {
            val n = f.name.lowercase()
            if (n.endsWith(".apk") && (n.startsWith("tunedrift") || n.startsWith("musicflow")) && f.canWrite() && stale(f)) out.add(f)
        }
        return out
    }

    /** Size of the old update files, in bytes. */
    fun oldSize(ctx: Context): Long = oldFiles(ctx).sumOf { it.length() }

    /** Deletes them; returns the bytes freed. */
    fun cleanOld(ctx: Context): Long = oldFiles(ctx).sumOf { f -> val n = f.length(); if (f.delete()) n else 0L }

    // Security: only install Tunedrift itself, newer, signed with the same key.
    fun verify(ctx: Context, apk: File) {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0
        val newInfo = pm.getPackageArchiveInfo(apk.path, flags)
        if (newInfo == null || newInfo.packageName != ctx.packageName) {
            apk.delete(); throw Exception("this file is not Tunedrift")
        }
        val current = pm.getPackageInfo(ctx.packageName, flags)
        if (PackageInfoCompat.getLongVersionCode(newInfo) <= PackageInfoCompat.getLongVersionCode(current)) {
            apk.delete(); throw Exception("this version is not newer")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signers = newInfo.signingInfo?.apkContentsSigners
            val mine = current.signingInfo?.apkContentsSigners
            if (signers != null && mine != null && signers.none { s -> mine.any { it == s } }) {
                apk.delete(); throw Exception("signature differs from the installed app")
            }
        }
    }

    fun readyVersion(ctx: Context): String {
        val f = file(ctx)
        if (!f.exists() || progress != null) return ""
        return try { verify(ctx, f); ctx.packageManager.getPackageArchiveInfo(f.path, 0)?.versionName ?: "" }
        catch (e: Exception) { "" }
    }

    fun notifyReady(ctx: Context, version: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(UPDATE_CHANNEL, "Tunedrift updates", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val openIntent = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).putExtra(EXTRA_INSTALLER, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(NOTIF_ID, NotificationCompat.Builder(ctx, UPDATE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Tunedrift $version is ready")
            .setContentText("Tap to install the update")
            .setContentIntent(openIntent).setAutoCancel(true).build())
    }

    fun clearNotification(ctx: Context) =
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
}
