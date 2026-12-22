package com.musicflow.play.online

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.musicflow.play.MainActivity
import com.musicflow.play.R
import com.musicflow.play.Td
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * New releases of the artists followed in Explore: looked for twice a day in the background (Deezer, the same list
 * as Explore's "New releases"). Each new single, EP or album gives a notification that opens it. Its songs also go
 * in the "New releases" playlist (they play from the internet), and with "Download them by itself" they are
 * downloaded the next time the app opens.
 */
class Releases(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        private const val CHANNEL = "releases"
        /** The source of the "New releases" playlist. */
        const val SOURCE = "releases"

        /** Twice a day, with internet (kept when already planned). */
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<Releases>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            try { WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("new-releases", ExistingPeriodicWorkPolicy.KEEP, req) } catch (e: Exception) { }
        }

        /** App opened: the new releases waiting are downloaded (option "Download them by itself"). */
        suspend fun downloadWaiting() {
            if (!Td.prefs.releaseDownload.value || !Online.supported) return
            val row = Td.db.playlists().bySource(SOURCE) ?: return
            Dynamic.downloadMissing(row.id, byItself = true)
        }

        private fun followed(): List<Pair<Long, String>> = Td.prefs.followed.value.mapNotNull { l ->
            val p = l.split('\t')
            p.getOrNull(0)?.toLongOrNull()?.let { it to p.getOrElse(1) { "" } }
        }
    }

    override suspend fun doWork(): Result {
        val p = Td.prefs
        // The daily mixes are made again here too, so they are new in the morning without opening the app.
        try { DailyMix.refresh() } catch (e: Exception) { }
        if (!p.releaseAlerts.value && !p.releaseDownload.value) return Result.success()
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val found = ArrayList<Deezer.Album>()
        for ((id, name) in followed().take(60)) {
            val albums = try { Deezer.albums(id) } catch (e: Exception) { continue }
            val key = "release_seen:$id"
            val seen = p.sp.getStringSet(key, null)
            val ids = albums.map { it.id.toString() }.toSet()
            // First look at this artist: what is out already is not "new".
            if (seen != null) found += albums.filter { it.id.toString() !in seen && (it.year.toIntOrNull() ?: 0) >= year - 1 }.map { it.copy(artist = name) }
            p.sp.edit().putStringSet(key, (seen.orEmpty() + ids)).apply()
        }
        if (found.isEmpty()) return Result.success()
        // Their songs in the "New releases" playlist (newest first), to play or download.
        try {
            val songs = found.flatMap { a -> try { Deezer.album(a.id).tracks.map { it.toOnline() } } catch (e: Exception) { emptyList() } }
            if (songs.isNotEmpty()) {
                val uris = songs.map { RemoteTrack.of(it).uri }
                val row = Td.db.playlists().bySource(SOURCE)
                if (row == null) Td.repo.createPlaylist("New releases", uris, SOURCE)
                else Td.db.playlists().setItems(row.id, (uris + Td.db.playlists().items(row.id).map { it.uri }).distinct().take(300))
            }
        } catch (e: Exception) { }
        if (p.releaseAlerts.value) notify(found)
        return Result.success()
    }

    private fun notify(albums: List<Deezer.Album>) {
        val ctx = applicationContext
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "New releases", NotificationManager.IMPORTANCE_DEFAULT))
        for (a in albums.take(5)) {
            val open = PendingIntent.getActivity(ctx, a.id.toInt(),
                Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_ALBUM, a.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val kind = when (a.type) { "single" -> "New single"; "ep" -> "New EP"; else -> "New album" }
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_note)
                .setContentTitle("$kind · ${a.artist}")
                .setContentText(a.title + if (Td.prefs.releaseDownload.value && Online.supported) " · downloads when you open Tunedrift" else "")
                .setContentIntent(open)
                .setAutoCancel(true)
                .setGroup(CHANNEL)
                .build()
            try { nm.notify(5000 + (a.id % 100000).toInt(), n) } catch (e: Exception) { }
        }
        if (albums.size > 5) try {
            nm.notify(4999, NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_note)
                .setContentTitle("${albums.size} new releases").setContentText(albums.joinToString(" · ") { it.artist }.take(120))
                .setGroup(CHANNEL).setGroupSummary(true).setAutoCancel(true).build())
        } catch (e: Exception) { }
    }
}
