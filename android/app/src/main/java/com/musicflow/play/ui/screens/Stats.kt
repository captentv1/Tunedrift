package com.musicflow.play.ui.screens

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import kotlinx.coroutines.launch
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

private class Stats(val plays: Int, val minutes: Long, val songs: List<Pair<Song, Int>>, val artists: List<Pair<String, Int>>, val genres: List<Pair<String, Int>>, val days: Int,
    /** The year in music only: the busiest hour and month, the longest run of days, the artists heard for the first time, the top 50. */
    val hour: Int = -1, val month: Int = -1, val streak: Int = 0, val discovered: List<String> = emptyList(), val top50: List<Song> = emptyList(),
    /** The listening time of each day, month or year of the period, the oldest first. */
    val bars: List<Bar> = emptyList())

/** One bar of the chart: its name in full, the short one under it, and the minutes listened to. */
private class Bar(val name: String, val short: String, val minutes: Long)

/** The time listened to: day by day for a week or a month, then month by month, and by year after two years. */
private fun barsOf(period: String, plays: List<Pair<Long, Song>>): List<Bar> {
    if (plays.isEmpty()) return emptyList()
    val c = java.util.Calendar.getInstance()
    fun months(at: Long): Int { c.timeInMillis = at; return c.get(java.util.Calendar.YEAR) * 12 + c.get(java.util.Calendar.MONTH) }
    val now = System.currentTimeMillis()
    val thisMonth = months(now)
    val en = java.util.Locale.ENGLISH
    if (period == "week" || period == "month") {
        val key = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
        val sums = plays.groupBy({ key.format(java.util.Date(it.first)) }, { it.second.durationMs }).mapValues { it.value.sum() }
        val name = java.text.SimpleDateFormat("EEE d MMM", en); val short = java.text.SimpleDateFormat(if (period == "week") "EEE" else "d MMM", en)
        return ((if (period == "week") 6 else 29) downTo 0).map { back ->
            c.timeInMillis = now; c.add(java.util.Calendar.DAY_OF_YEAR, -back)
            Bar(name.format(c.time), short.format(c.time), (sums[key.format(c.time)] ?: 0L) / 60_000)
        }
    }
    val sums = plays.groupBy({ months(it.first) }, { it.second.durationMs }).mapValues { it.value.sum() }
    val names = java.text.DateFormatSymbols.getInstance(en).shortMonths
    val first = when (period) { "wrapped" -> thisMonth / 12 * 12; "year" -> thisMonth - 11; else -> minOf(sums.keys.min(), thisMonth - 5) }
    if (thisMonth - first >= 24) return (first / 12..thisMonth / 12).map { y ->
        Bar("$y", "$y", sums.filterKeys { it / 12 == y }.values.sum() / 60_000)
    }
    return (first..thisMonth).map { k -> Bar("${names[k % 12]} ${k / 12}", names[k % 12], (sums[k] ?: 0L) / 60_000) }
}

private fun minutesText(min: Long) = if (min >= 60) "${min / 60} h %02d".format(min % 60) else "$min min"

/** The chart of the listening time: one bar for each day or month; a tap on a bar says its time. */
@Composable
private fun ListeningChart(bars: List<Bar>) {
    val look = LocalTd.current
    val best = bars.indices.maxByOrNull { bars[it].minutes } ?: return
    var picked by remember(bars) { mutableStateOf(-1) }
    val shown = if (picked in bars.indices) picked else best
    val max = bars[best].minutes.coerceAtLeast(1)
    com.musicflow.play.ui.Panel(Modifier.padding(top = 12.dp), title = "Listening time") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Txt((if (picked < 0) "Best: " else "") + bars[shown].name, Type.t2, look.muted, Modifier.weight(1f))
            Txt(minutesText(bars[shown].minutes), Type.t1, look.ink)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(if (bars.size > 14) 2.dp else 8.dp), verticalAlignment = Alignment.Bottom) {
            bars.forEachIndexed { i, b ->
                // The whole height answers to the finger, not only the bar.
                Box(Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "${b.name}: ${minutesText(b.minutes)}") { picked = i },
                    contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.widthIn(max = 26.dp).fillMaxWidth().fillMaxHeight((b.minutes.toFloat() / max).coerceIn(.015f, 1f))
                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(look.accent.copy(alpha = if (i == shown) 1f else .45f)))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(look.muted.copy(alpha = .3f)))
        Spacer(Modifier.height(6.dp))
        val small = Type.t2.copy(fontSize = 11.sp)
        if (bars.size <= 12) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Twelve months: one letter each, or they would touch.
            for (b in bars) Txt(if (bars.size > 8 && b.short.length == 3) b.short.take(1) else b.short, small.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), look.muted, Modifier.weight(1f))
        } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (b in listOf(bars.first(), bars[bars.size / 2], bars.last())) Txt(b.short, small, look.muted)
        }
    }
}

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
        val janFirst = java.util.Calendar.getInstance().apply { set(java.util.Calendar.DAY_OF_YEAR, 1); set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0) }.timeInMillis
        val from = when (period) { "week" -> System.currentTimeMillis() - 7 * day; "month" -> System.currentTimeMillis() - 30 * day; "year" -> System.currentTimeMillis() - 365 * day; "wrapped" -> janFirst; else -> 0L }
        val all = if (period == "wrapped") PlayLog.since(0) else emptyList()
        val plays = (if (period == "wrapped") all.filter { it.at >= from } else PlayLog.since(from)).mapNotNull { p -> lib.byUri[p.uri]?.let { p.at to it } }
        val bySong = plays.groupingBy { it.second.uri }.eachCount()
        var hour = -1; var month = -1; var streak = 0; var discovered = emptyList<String>(); var top50 = emptyList<Song>()
        if (period == "wrapped" && plays.isNotEmpty()) {
            val c = java.util.Calendar.getInstance()
            fun field(at: Long, f: Int): Int { c.timeInMillis = at; return c.get(f) }
            hour = plays.groupingBy { field(it.first, java.util.Calendar.HOUR_OF_DAY) }.eachCount().maxBy { it.value }.key
            month = plays.groupingBy { field(it.first, java.util.Calendar.MONTH) }.eachCount().maxBy { it.value }.key
            val dayList = plays.map { (it.first + java.util.TimeZone.getDefault().getOffset(it.first)) / day }.distinct().sorted()
            var run = 0; var prev = Long.MIN_VALUE
            for (d in dayList) { run = if (d == prev + 1) run + 1 else 1; prev = d; if (run > streak) streak = run }
            val before = all.filter { it.at < from }.mapNotNull { lib.byUri[it.uri]?.mainArtist?.lowercase() }.toSet()
            discovered = plays.map { it.second.mainArtist }.filter { it.isNotBlank() && it.lowercase() !in before }
                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5).map { it.key }
            top50 = bySong.entries.sortedByDescending { it.value }.take(50).mapNotNull { lib.byUri[it.key] }
        }
        stats = Stats(
            bars = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { barsOf(period, plays) },
            hour = hour, month = month, streak = streak, discovered = discovered, top50 = top50,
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
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((id, name) in listOf("week" to "Week", "month" to "Month", "year" to "Year", "all" to "Always")) Chip(name, period == id, { period = id })
                }
                // The year in music: from January 1st, with more to tell (and a playlist of the year).
                Chip("Your ${java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)} in music", period == "wrapped", { period = "wrapped" }, icon = Ic.star, modifier = Modifier.padding(top = 8.dp))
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
                    Kicker(when (period) { "wrapped" -> "Your ${java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)} in music"; "week" -> "Your week"; "month" -> "Your month"; "year" -> "Your year"; else -> "All your listening" })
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
        item { ListeningChart(st.bars) }
        if (period == "wrapped") item {
            val ctx = LocalContext.current
            val months = java.text.DateFormatSymbols.getInstance(java.util.Locale.ENGLISH).months
            val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            val facts = listOfNotNull(
                if (st.hour >= 0) "Your hour" to "%02d:00 to %02d:00".format(st.hour, (st.hour + 1) % 24) else null,
                if (st.month >= 0) "Your month" to months[st.month] else null,
                if (st.streak > 1) "Longest run" to "${st.streak} days in a row" else null,
                if (st.discovered.isNotEmpty()) "Discovered" to st.discovered.joinToString(", ") else null,
            )
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((k, v) in facts) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(look.surface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(k, Type.t2, look.muted, Modifier.width(110.dp)); Txt(v, Type.t1, look.ink, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn("Playlist of my year", {
                        m.scope.launch {
                            val id = Td.repo.createPlaylist("My $year in music", st.top50.map { it.uri })
                            m.go(Route.Playlist(id))
                        }
                    }, icon = Ic.list, kind = BtnKind.Primary)
                    Btn("Share", {
                        val text = buildString {
                            append("My $year in music on Tunedrift: ${if (st.minutes >= 120) "${st.minutes / 60} hours" else "${st.minutes} minutes"}, ${plural(st.plays, "play")}.\n")
                            st.artists.take(3).forEachIndexed { i, (a, _) -> append("${i + 1}. $a\n") }
                            st.songs.firstOrNull()?.first?.let { append("Song of the year: ${it.title} · ${it.artist}") }
                        }
                        ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text), null))
                    }, icon = Ic.send)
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

/**
 * The same song more than once, checked by the person: "Check now" reads the phone again; in each group the best
 * file is chosen to keep (lossless first, then the best quality), another one can be chosen with "Keep this one",
 * and the others are deleted after a confirmation. The automatic cleaning (Settings → Storage) is separate.
 */
@Composable
fun DuplicatesScreen(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val scan by Td.repo.scan.collectAsStateWithLifecycle()
    val groups = lib.duplicates
    // The copy kept in each group (by the uri of its first song): the best one unless the person picks another.
    val chosen = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    fun keepOf(g: List<Song>): Song = g.firstOrNull { it.uri == chosen[g.first().uri] } ?: g.first()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item { Head("Library", "Duplicates", if (scan.running) "Checking…" else if (groups.isEmpty()) "No duplicates." else "${plural(groups.size, "song")} found more than once. Choose the copy to keep, the others are deleted.") }
        item {
            Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Btn(if (scan.running) "Checking…" else "Check now", { Td.repo.scanNow(); m.say("Checking your songs…") }, icon = Ic.refresh, enabled = !scan.running)
                if (groups.isNotEmpty()) Btn("Delete the copies", {
                    val extra = groups.flatMap { g -> val k = keepOf(g); g.filter { it.uri != k.uri } }
                    m.confirm = Confirm("Delete ${plural(extra.size, "file")}?", "The copy chosen in each song stays (the best one unless you picked another). It takes their place in your playlists, with their favorites, stars and plays.", "Delete", true) {
                        m.scope.launch {
                            for (g in groups) { val k = keepOf(g); Td.repo.mergeDuplicates(k.uri, g.filter { it.uri != k.uri }.map { it.uri }) }
                            deleteSongs(m, ctx, extra)
                        }
                    }
                }, icon = Ic.trash, kind = BtnKind.Primary)
            }
        }
        if (groups.isEmpty()) { item { Empty(Ic.check, "Every song is there once.") }; return@LazyColumn }
        for (g in groups) {
            val keep = keepOf(g)
            item(key = "h" + g.first().uri) { Section(g.first().title) }
            itemsIndexed(g, key = { _, s -> s.uri }) { i, s ->
                val kbps = if (s.durationMs > 0) s.size * 8 / s.durationMs else 0
                val kept = s.uri == keep.uri
                SongRow(s, false, false, { Td.player.play(listOf(s), 0) }, { m.menu(s) },
                    sub = (if (kept) "Kept · " else "") + (if (i == 0) "Best · " else "") + "${s.ext.uppercase()} · $kbps kbps · ${fmtTime(s.durationMs)} · ${s.folder}",
                    trailing = {
                        if (kept) Txt("Kept", Type.button, look.accent, Modifier.padding(6.dp))
                        else Row {
                            Txt("Keep", Type.button, look.ink, Modifier.clip(RoundedCornerShape(8.dp)).press({ chosen[g.first().uri] = s.uri }).padding(6.dp))
                            Txt("Delete", Type.button, look.p.err, Modifier.clip(RoundedCornerShape(8.dp)).press({
                                m.confirm = Confirm("Delete this copy?", s.path, "Delete", true) {
                                    m.scope.launch { Td.repo.mergeDuplicates(keep.uri, listOf(s.uri)); deleteSongs(m, ctx, listOf(s)) }
                                }
                            }).padding(6.dp))
                        }
                    })
            }
        }
    }
}

private fun deleteSongs(m: AppModel, ctx: android.content.Context, songs: List<Song>) = com.musicflow.play.ui.deleteFiles(m, ctx, songs)

/** What the library misses, counted song by song. */
private data class Health(
    val checked: Int = 0, val total: Int = 0,
    val noCover: List<Song> = emptyList(), val noLyrics: List<Song> = emptyList(),
    val noAlbum: List<Song> = emptyList(), val noInfo: List<Song> = emptyList(), val broken: List<Song> = emptyList(),
)

/**
 * Library check-up (Home → Library check-up): how many songs have no cover, no lyrics, no album, missing info
 * (year, genre, track number), how many duplicates and broken files, with a button to fix each, or everything.
 */
@Composable
fun HealthScreen(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    val fix by com.musicflow.play.media.LibraryFix.state.collectAsStateWithLifecycle()
    var h by remember { mutableStateOf(Health()) }
    LaunchedEffect(lib.songs.size, fix.running) {
        if (fix.running) return@LaunchedEffect
        val songs = lib.songs.filter { it.path.isNotEmpty() }
        h = Health(total = songs.size)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val noCover = ArrayList<Song>(); val noLyrics = ArrayList<Song>()
            for ((i, s) in songs.withIndex()) {
                if (!com.musicflow.play.media.Artwork.hasOwnCover(ctx, s.uri, s.path)) noCover.add(s)
                if (com.musicflow.play.media.LyricsStore.local(ctx, s) == null) noLyrics.add(s)
                if (i % 25 == 0 || i == songs.lastIndex) h = h.copy(checked = i + 1, noCover = noCover.toList(), noLyrics = noLyrics.toList())
            }
        }
        h = h.copy(checked = songs.size,
            noAlbum = songs.filter { it.album.isBlank() || it.album.equals("<unknown>", true) },
            noInfo = songs.filter { it.year <= 0 || it.genre.isBlank() || it.trackNo <= 0 },
            broken = songs.filter { it.durationMs <= 0 || (it.size in 1 until 60_000) })
    }
    fun run(task: com.musicflow.play.media.LibraryFix.Task, songs: List<Song>) {
        if (songs.isEmpty()) return
        com.musicflow.play.media.LibraryFix.start(ctx, task, songs); m.say(task.label + "…")
    }
    val done = h.checked >= h.total
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item {
            Head("Library", "Check-up", if (!done) "Checking ${h.checked} of ${h.total} songs…" else "${plural(h.total, "song")} checked")
            if (fix.running) Txt("${fix.task?.label ?: "Fixing"}: ${fix.done} / ${fix.total}", Type.t1, look.accent, Modifier.padding(bottom = 8.dp))
            else if (done) Btn("Fix everything (covers, info, lyrics)", { run(com.musicflow.play.media.LibraryFix.Task.CHECK_ALL, lib.songs) },
                Modifier.padding(bottom = 10.dp), icon = Ic.refresh, kind = BtnKind.Primary)
        }
        fun row(title: String, sub: String, n: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, action: String?, onFix: () -> Unit) = item(key = title) {
            com.musicflow.play.ui.SettingRow(title, if (n == 0) "All good" else sub, if (n == 0) Ic.check else icon, trailing = {
                Txt(if (n == 0) "✓" else "$n", Type.t1, if (n == 0) look.accent else look.p.err)
                if (n > 0 && action != null && !fix.running) Btn(action, onFix, kind = BtnKind.Ghost)
            })
        }
        row("Without a cover", "Songs whose file has no picture", h.noCover.size, Ic.album, "Add") { run(com.musicflow.play.media.LibraryFix.Task.MISSING_COVERS, h.noCover) }
        row("Without lyrics", "No lyrics saved, in a .lrc file or in the file", h.noLyrics.size, Ic.lyrics, "Find") { run(com.musicflow.play.media.LibraryFix.Task.LYRICS, h.noLyrics) }
        row("Without an album", "The album name is missing", h.noAlbum.size, Ic.album, "Fix") { run(com.musicflow.play.media.LibraryFix.Task.CHECK_ALL, h.noAlbum) }
        row("Missing info", "Year, genre or track number missing", h.noInfo.size, Ic.info, "Fix") { run(com.musicflow.play.media.LibraryFix.Task.CHECK_ALL, h.noInfo) }
        row("Duplicates", "Songs that are there more than once", lib.duplicates.size, Ic.album, "See") { m.go(Route.Duplicates) }
        row("Broken files", "No length, or a file far too small", h.broken.size, Ic.close,
            if (com.musicflow.play.online.Online.supported) "Download again" else null) {
            h.broken.forEach { com.musicflow.play.online.Online.repair(it) }
            m.say("The songs downloaded by Tunedrift are downloaded again")
        }
    }
}
