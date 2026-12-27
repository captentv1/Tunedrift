package com.musicflow.play.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.musicflow.play.data.Song
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.BtnKind
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.Confirm
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.Ico
import com.musicflow.play.ui.Panel
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.plural
import com.musicflow.play.ui.press
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type

/** What takes the space: the size of each format, the biggest songs, and the ones never played. */
private class Space(val formats: List<Triple<String, Int, Long>> = emptyList(), val biggest: List<Song> = emptyList(),
                    val never: List<Song> = emptyList(), val neverCount: Int = 0, val neverSize: Long = 0L)

private const val SHOWN = 30

private fun sizeText(bytes: Long) = if (bytes >= 1_000_000_000L) "%.1f GB".format(bytes / 1e9) else "%.0f MB".format(bytes / 1e6)

/**
 * Settings → Storage: where the space goes, and the songs that can be deleted to make room. Nothing is chosen
 * beforehand, and nothing is deleted without a confirmation.
 */
@Composable
internal fun StorageDetails(m: AppModel, songs: List<Song>) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    var space by remember { mutableStateOf(Space()) }
    var open by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(songs) {
        space = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            // Added more than two months ago and never heard; the favorites and the songs with stars are left out.
            val old = System.currentTimeMillis() - 60L * 24 * 3600_000
            val never = songs.filter { s ->
                val added = if (s.dateAdded < 10_000_000_000L) s.dateAdded * 1000 else s.dateAdded
                s.playCount == 0 && !s.favorite && s.rating == 0 && added in 1 until old
            }.sortedByDescending { it.size }
            Space(
                songs.groupBy { it.ext.uppercase().ifEmpty { "Other" } }.map { (f, l) -> Triple(f, l.size, l.sumOf { it.size }) }.sortedByDescending { it.third },
                songs.sortedByDescending { it.size }.take(SHOWN), never.take(SHOWN), never.size, never.sumOf { it.size })
        }
        chosen = chosen.intersect(songs.map { it.uri }.toSet())
    }
    if (space.formats.isEmpty()) return
    Panel(title = "What takes the space") {
        val max = space.formats.first().third.coerceAtLeast(1)
        for ((format, count, bytes) in space.formats.take(6)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(format, Type.t1, look.ink, Modifier.width(62.dp))
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Box(Modifier.fillMaxWidth((bytes.toFloat() / max).coerceIn(.02f, 1f)).height(6.dp).clip(CircleShape).background(look.accentBrush))
                    Spacer(Modifier.height(4.dp))
                    Txt(plural(count, "song"), Type.t2, look.muted)
                }
                Txt(sizeText(bytes), Type.t1, look.ink)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Biggest songs", open == "big", { open = if (open == "big") "" else "big"; chosen = emptySet() })
            Chip("Never played", open == "never", { open = if (open == "never") "" else "never"; chosen = emptySet() })
        }
        val list = when (open) { "big" -> space.biggest; "never" -> space.never; else -> return@Panel }
        Spacer(Modifier.height(10.dp))
        Txt(when {
            open == "big" -> "The ${space.biggest.size} biggest songs. Tap the ones to delete."
            list.isEmpty() -> "Nothing here: every song older than 2 months was played, or is a favorite."
            else -> "${plural(space.neverCount, "song")} (${sizeText(space.neverSize)}) added more than 2 months ago and never played. Favorites are left out. " +
                (if (space.neverCount > list.size) "The ${list.size} biggest:" else "Tap the ones to delete.")
        }, Type.t2, look.muted, maxLines = 4)
        if (list.isEmpty()) return@Panel
        for (s in list) {
            val on = s.uri in chosen
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).press({ chosen = if (on) chosen - s.uri else chosen + s.uri }).padding(vertical = 6.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).clip(CircleShape).then(if (on) Modifier.background(look.accentBrush) else Modifier.border(1.5.dp, look.muted, CircleShape)),
                    contentAlignment = Alignment.Center) { if (on) Ico(Ic.check, look.ink, 14.dp) }
                Spacer(Modifier.width(10.dp))
                Art(s, 38.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) { Txt(s.title, Type.t1); Txt("${s.artist} · ${s.ext.uppercase()}", Type.t2, look.muted) }
                Txt(sizeText(s.size), Type.t2, look.muted)
            }
        }
        Spacer(Modifier.height(10.dp))
        val picked = list.filter { it.uri in chosen }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (open == "never") Btn(if (picked.size == list.size) "Choose none" else "Choose all", { chosen = if (picked.size == list.size) emptySet() else list.map { it.uri }.toSet() }, kind = BtnKind.Ghost)
            if (picked.isNotEmpty()) Btn("Delete ${picked.size} (${sizeText(picked.sumOf { it.size })})", {
                m.confirm = Confirm("Delete ${plural(picked.size, "song")}?", "The files are deleted from the phone. ${sizeText(picked.sumOf { it.size })} will be free.", "Delete", true) {
                    com.musicflow.play.ui.deleteFiles(m, ctx, picked); chosen = emptySet()
                }
            }, icon = Ic.trash, kind = BtnKind.Danger)
        }
    }
}
