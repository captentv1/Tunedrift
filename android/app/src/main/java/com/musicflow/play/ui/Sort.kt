package com.musicflow.play.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type

/**
 * One way of sorting: its id, its name, and whether its first direction is ascending (A→Z, oldest first) or not
 * (newest, most played first).
 */
data class SortWay(val id: String, val name: String, val ascFirst: Boolean = true)

/**
 * The sort button, as on Spotify: it shows the sort chosen with an arrow (↑ ascending, ↓ descending). A tap opens the
 * list of ways; choosing the one already chosen turns its direction around.
 */
@Composable
fun SortButton(ways: List<SortWay>, current: String, flipped: Boolean, onPick: (id: String, flipped: Boolean) -> Unit, modifier: Modifier = Modifier) {
    val look = LocalTd.current
    var open by remember { mutableStateOf(false) }
    val cur = ways.firstOrNull { it.id == current } ?: ways.first()
    val asc = cur.ascFirst != flipped
    Box(modifier) {
        Chip("Sort: ${cur.name} " + if (asc) "↑" else "↓", false, { open = true }, icon = Ic.sort)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Txt("Sort by", Type.t2, look.muted, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            ways.forEach { w ->
                val on = w.id == cur.id
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Txt(w.name, Type.t1, if (on) look.accent else look.ink)
                            if (on) Txt(if (asc) "↑" else "↓", Type.t1, look.accent)
                        }
                    },
                    trailingIcon = if (on) ({ Ico(Ic.check, look.accent, 18.dp) }) else null,
                    // The same way again: the other direction. Another way: its first direction.
                    onClick = { onPick(w.id, if (on) !flipped else false); open = false },
                )
            }
        }
    }
}
