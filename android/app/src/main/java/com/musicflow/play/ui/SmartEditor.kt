package com.musicflow.play.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.data.Rule
import com.musicflow.play.data.Smart
import com.musicflow.play.data.SmartRules
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.launch

private val LIMITS = listOf(0, 25, 50, 100, 200, 500)

/**
 * The rules of a smart playlist: which songs (title, artist, genre, folder, format, year, length, stars, plays,
 * last played, added, favorite), all or any rule, the order and a limit. The number of songs is shown live.
 */
@Composable
fun SmartEditor(e: SmartEdit, m: AppModel) {
    val look = LocalTd.current
    val lib by Td.repo.library.collectAsStateWithLifecycle()
    var name by remember(e) { mutableStateOf(e.name) }
    var match by remember(e) { mutableStateOf(e.rules.match) }
    var sort by remember(e) { mutableStateOf(e.rules.sort) }
    var limit by remember(e) { mutableIntStateOf(e.rules.limit) }
    val rules = remember(e) { mutableStateListOf<Rule>().apply { addAll(e.rules.rules) } }
    val now = SmartRules(match, rules.toList(), sort, limit)
    val count = remember(lib, now) { Smart.songs(lib, now).size }

    Txt(if (e.id == null) "New smart playlist" else "Smart playlist", Type.h2, modifier = Modifier.padding(horizontal = 6.dp))
    Txt("Songs chosen by rules. It updates by itself when you add, play or rate songs.", Type.t2, look.muted, Modifier.padding(horizontal = 6.dp, vertical = 4.dp), maxLines = 2)
    Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Kicker("Name", Modifier.padding(start = 8.dp))
        Field(name, { name = it }, "Smart playlist")

        Kicker("Songs that match", Modifier.padding(start = 8.dp, top = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("All the rules", match != "any", { match = "all" })
            Chip("Any rule", match == "any", { match = "any" })
        }

        rules.forEachIndexed { i, r ->
            val f = Smart.field(r.field)
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(look.t1).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (x in Smart.FIELDS) Chip(x.name, x.id == r.field, { if (x.id != r.field) rules[i] = Smart.fresh(x.id) })
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((op, label) in Smart.OPS.getValue(f.kind)) Chip(label, op == r.op, { rules[i] = r.copy(op = op) })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        if (f.kind == Smart.Kind.BOOL) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip("Yes", r.value != "no", { rules[i] = r.copy(value = "yes") })
                            Chip("No", r.value == "no", { rules[i] = r.copy(value = "no") })
                        } else Field(r.value, { v -> rules[i] = r.copy(value = if (f.kind == Smart.Kind.TEXT) v else v.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(8)) },
                            when (f.kind) { Smart.Kind.DATE -> "Days"; Smart.Kind.NUM -> "Number"; else -> "Text" })
                    }
                    IconBtn(Ic.close, { rules.removeAt(i) }, size = 38.dp)
                }
            }
        }
        Btn("Add a rule", { rules.add(Smart.fresh("genre")) }, icon = Ic.plus)

        Kicker("Order", Modifier.padding(start = 8.dp, top = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((id, label) in Smart.SORTS) Chip(label, sort == id, { sort = id })
        }
        Kicker("At most", Modifier.padding(start = 8.dp, top = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (n in LIMITS) Chip(if (n == 0) "No limit" else plural(n, "song"), limit == n, { limit = n })
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Txt(plural(count, "song") + " now", Type.t1, look.accent, Modifier.weight(1f))
        Btn("Cancel", { m.smartEdit = null })
        Btn("Save", {
            val rs = SmartRules(match, rules.toList(), sort, limit)
            val n = name.trim().ifBlank { "Smart playlist" }
            val id = e.id
            m.smartEdit = null
            if (id == null) m.scope.launch { val newId = Td.repo.createSmart(n, rs); m.go(Route.Playlist(newId)) }
            else { Td.repo.updateSmart(id, n, rs); m.say("Rules saved") }
        }, kind = BtnKind.Primary)
    }
}
