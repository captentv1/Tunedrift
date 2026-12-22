package com.musicflow.play.online

import com.musicflow.play.Td
import com.musicflow.play.data.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Daily mixes", made again each morning from what you listen to: your favorites and most played, discoveries close
 * to the artists you play (songs you don't have yet, played from the internet), and songs you liked but forgot. Each
 * one is a playlist (source "daily:1", "daily:2", "daily:3") shown on Home; the discoveries can download by
 * themselves on Wi-Fi, so they are ready without a connection.
 */
object DailyMix {
    const val PREFIX = "daily:"
    private val NAMES = listOf("Daily mix · Favorites", "Daily mix · Discover", "Daily mix · Forgotten")

    fun isDaily(source: String) = source.startsWith(PREFIX)

    /** Once a day (at the first start of the day, or from the background check). */
    suspend fun refresh(force: Boolean = false) = withContext(Dispatchers.IO) {
        val day = System.currentTimeMillis() / 86_400_000L
        if (!force && Td.prefs.sp.getLong("daily_day", -1L) == day) return@withContext
        val lib = Td.repo.library.value
        if (lib.songs.size < 10) return@withContext
        val now = System.currentTimeMillis()
        val fav = Library.dayShuffle((lib.favorites + lib.topRated + lib.mostPlayed.take(40)).distinctBy { it.uri }, 11).take(50).map { it.uri }
        val cut = now - 60L * 86_400_000L
        val forgot = Library.dayShuffle((lib.songs.filter { it.playCount >= 1 && it.lastPlayedMs in 1 until cut } +
            lib.neverPlayed.take(15)).distinctBy { it.uri }, 13).take(50).map { it.uri }
        // Discover: popular songs of artists close to the ones you play the most, that are not on the phone.
        val discover = if (!Online.supported) emptyList() else try {
            val index = Remote.LocalIndex(lib)
            val seeds = lib.artists.sortedByDescending { a -> a.songs.sumOf { it.playCount } }.take(4)
                .mapNotNull { a -> try { Deezer.artistByName(a.name)?.id } catch (e: Exception) { null } }
            val near = seeds.flatMap { id -> try { Deezer.related(id).take(5) } catch (e: Exception) { emptyList() } }.distinctBy { it.id }.shuffled(java.util.Random(day)).take(10)
            near.flatMap { a -> try { Deezer.topTracks(a.id, 4) } catch (e: Exception) { emptyList() } }
                .filter { index.find(it.title, it.artist) == null }.distinctBy { it.id }
                .shuffled(java.util.Random(day * 7)).take(30)
                .map { RemoteTrack.of(it.toOnline()).uri } + Library.dayShuffle(lib.favorites, 17).take(8).map { it.uri }
        } catch (e: Exception) { emptyList() }
        val lists = listOf(fav, discover.shuffled(java.util.Random(day * 3)), forgot)
        for ((i, uris) in lists.withIndex()) {
            if (uris.size < 5) continue
            val source = PREFIX + (i + 1)
            val row = Td.db.playlists().bySource(source)
            if (row == null) Td.repo.createPlaylist(NAMES[i], uris, source) else Td.db.playlists().setItems(row.id, uris)
        }
        Td.prefs.sp.edit().putLong("daily_day", day).apply()
        // Ready without a connection: the discoveries download on Wi-Fi (Settings → Downloads).
        if (Td.prefs.dailyDownload.value && Online.supported && !Online.onMobileData())
            Td.db.playlists().bySource(PREFIX + "2")?.let { Dynamic.downloadMissing(it.id, byItself = true) }
    }
}
