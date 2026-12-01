package com.musicflow.play.ui.screens

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.PlayLog
import com.musicflow.play.data.Song
import com.musicflow.play.media.Tags
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.Confirm
import com.musicflow.play.ui.Empty
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Kicker
import com.musicflow.play.ui.Route
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.SongRow
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.fmtTime
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.press
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type

private class Stats(val plays: Int, val minutes: Long, val songs: List<Pair<Song, Int>>, val artists: List<Pair<String, Int>>, val genres: List<Pair<String, Int>>, val days: Int)

/** Listening statistics: the week, the month, the year or always, and a recap card. */
@Composable
fun StatsScreen(m: AppModel) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val ps by Td.player.state.collectAsStateWithLifecycle()
    var period by remember { mutableStateOf("month") }
    var stats by remember { mutableStateOf<Stats?>(null) }
    LaunchedEffect(period, lib) {
        val day = 24L * 3600_000
        val from = when (period) { "week" -> System.currentTimeMillis() - 7 * day; "month" -> System.currentTimeMillis() - 30 * day; "year" -> System.currentTimeMillis() - 365 * day; else -> 0L }
        val plays = PlayLog.since(from).mapNotNull { p -> lib.byUri[p.uri]?.let { p.at to it } }
        val bySong = plays.groupingBy { it.second.uri }.eachCount()
        stats = Stats(
            plays = plays.size,
            minutes = plays.sumOf { it.second.durationMs } / 60_000,
            songs = bySong.entries.sortedByDescending { it.value }.take(10).mapNotNull { e -> lib.byUri[e.key]?.let { it to e.value } },
            artists = plays.groupingBy { it.second.mainArtist.ifBlank { "Unknown artist" } }.eachCount().entries.sortedByDescending { it.value }.take(6).map { it.key to it.value },
            genres = plays.groupingBy { it.second.genre.ifBlank { "Other" } }.eachCount().entries.sortedByDescending { it.value }.take(5).map { it.key to it.value },
            days = plays.map { it.first / day }.distinct().size,
        )
    }
    val st = stats
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item { Head("Your music", "Stats", "What you listened to the most.") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, name) in listOf("week" to "Week", "month" to "Month", "year" to "Year", "all" to "Always")) Chip(name, period == id, { period = id })
            }
        }
        if (st == null) return@LazyColumn
        if (st.plays == 0) {
            item { Spacer(Modifier.height(30.dp)); Empty(Ic.chart, "No plays counted yet for this period. A song counts after 15 seconds.") }
            return@LazyColumn
        }
        // The recap: a glass card in the colors of the theme.
        item {
            val top = st.songs.firstOrNull()?.first
            Box(
                Modifier.fillMaxWidth().padding(top = 16.dp).clip(RoundedCornerShape(look.radius))
                    .background(Brush.linearGradient(listOf(look.accent.copy(alpha = .55f), look.accent.copy(alpha = .15f))))
                    .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .45f), Color.White.copy(alpha = .05f))), RoundedCornerShape(look.radius))
                    .padding(18.dp)
            ) {
                Column {
                    Kicker(when (period) { "week" -> "Your week"; "month" -> "Your month"; "year" -> "Your year"; else -> "All your listening" })
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Txt(if (st.minutes >= 120) "${st.minutes / 60}" else "${st.minutes}", Type.h1.copy(fontSize = 44.sp), look.ink)
                        Txt(if (st.minutes >= 120) " hours" else " minutes", Type.h2, look.ink, Modifier.padding(bottom = 8.dp))
                    }
                    Txt("${plural(st.plays, "play")} over ${plural(st.days, "day")}", Type.body, look.muted)
                    if (top != null) {
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Art(top, 54.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Kicker("Song of the period")
                                Txt(top.title, Type.t1)
                                Txt(top.artist, Type.t2, look.muted)
                            }
                        }
                    }
                    st.artists.firstOrNull()?.let { (a, n) ->
                        Spacer(Modifier.height(10.dp))
                        Txt("Top artist: $a · ${plural(n, "play")}", Type.t1, look.ink)
                    }
                }
            }
        }
        item { Section("Top artists") }
        itemsIndexed(st.artists) { i, (a, n) ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).press({ m.go(Route.Artist(a.lowercase())) }).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt("${i + 1}", Type.h2, look.accent, Modifier.width(30.dp))
                Column(Modifier.weight(1f)) {
                    Txt(a, Type.t1)
                    val max = st.artists.first().second.toFloat()
                    Box(Modifier.padding(top = 6.dp).fillMaxWidth(n / max).height(5.dp).clip(CircleShape).background(look.accentBrush))
                }
                Spacer(Modifier.width(10.dp))
                Txt(plural(n, "play"), Type.t2, look.muted)
            }
        }
        item { Section("Top songs", more = { Td.player.play(st.songs.map { it.first }, 0) }) }
        itemsIndexed(st.songs, key = { _, p -> p.first.uri }) { i, (s, n) ->
            SongRow(s, s.uri == ps.uri, ps.playing, { Td.player.play(st.songs.map { it.first }, i) }, { m.menu(s) }, number = i + 1, sub = s.artist, trailing = { Txt("×$n", Type.t2, look.muted) })
        }
        if (st.genres.size > 1) {
            item { Section("Genres") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    for ((g, n) in st.genres.take(3)) Chip("$g · ${(n * 100 / st.plays)} %", false, { m.go(Route.Genre(g)) })
                }
            }
        }
    }
}

/** The same song more than once: the best file is kept, the others can be deleted. */
@Composable
fun DuplicatesScreen(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val groups = lib.duplicates
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item { Head("Library", "Duplicates", if (groups.isEmpty()) "No duplicates." else "${plural(groups.size, "song")} found more than once. The first one (best quality) is kept.") }
        if (groups.isEmpty()) { item { Empty(Ic.check, "Every song is there once.") }; return@LazyColumn }
        item {
            Btn("Keep the best of each, delete the others", {
                val extra = groups.flatMap { it.drop(1) }
                m.confirm = Confirm("Delete ${plural(extra.size, "file")}?", "The best copy of each song stays.", "Delete", true) { deleteSongs(m, ctx, extra) }
            }, Modifier.padding(bottom = 10.dp), icon = Ic.trash, kind = BtnKind.Primary)
        }
        for (g in groups) {
            item(key = "h" + g.first().uri) { Section(g.first().title) }
            itemsIndexed(g, key = { _, s -> s.uri }) { i, s ->
                val kbps = if (s.durationMs > 0) s.size * 8 / s.durationMs else 0
                SongRow(s, false, false, { Td.player.play(listOf(s), 0) }, { m.menu(s) },
                    sub = (if (i == 0) "Best · " else "") + "${s.ext.uppercase()} · $kbps kbps · ${s.folder}",
                    trailing = {
                        if (i > 0) Txt("Delete", Type.button, look.p.err, Modifier.clip(RoundedCornerShape(8.dp)).press({
                            m.confirm = Confirm("Delete this copy?", s.path, "Delete", true) { deleteSongs(m, ctx, listOf(s)) }
                        }).padding(6.dp))
                        else Txt(fmtTime(s.durationMs), Type.t2, look.muted)
                    })
            }
        }
    }
}

private fun deleteSongs(m: AppModel, ctx: android.content.Context, songs: List<Song>) {
    val sender = Tags.deleteRequest(ctx, songs.map { it.uri })
    if (sender != null) m.askSystem(sender) { Td.repo.scanNow() }
    else {
        for (s in songs) try { ctx.contentResolver.delete(Uri.parse(s.uri), null, null); java.io.File(s.path).delete() } catch (e: Exception) { }
        Td.repo.scanNow()
    }
}
