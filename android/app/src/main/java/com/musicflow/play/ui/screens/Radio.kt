package com.musicflow.play.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.Td
import com.musicflow.play.online.Radios
import com.musicflow.play.ui.AppModel
import com.musicflow.play.ui.Art
import com.musicflow.play.ui.Btn
import com.musicflow.play.ui.Card
import com.musicflow.play.ui.Chip
import com.musicflow.play.ui.EqBars
import com.musicflow.play.ui.Empty
import com.musicflow.play.ui.Field
import com.musicflow.play.ui.Head
import com.musicflow.play.ui.Ic
import com.musicflow.play.ui.IconBtn
import com.musicflow.play.ui.Section
import com.musicflow.play.ui.Txt
import com.musicflow.play.ui.contentPadding
import com.musicflow.play.ui.press
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Plays a radio of iRadio with the usual player, and keeps it in "Played lately". */
fun playRadio(m: AppModel, s: Radios.Station, from: List<Radios.Station>? = null) {
    // The list it was chosen from: the order of the "previous / next radio" buttons of the player.
    if (from != null) Radios.dial = from
    m.say("Tuning in to ${s.name}…")
    Td.player.playRadio(s)
    Radios.played(s)
    m.scope.launch(Dispatchers.IO) { Radios.counted(s) }
}

/** The phone's country ("FR", "TN"…), for the first visit. */
private fun phoneCountry(): String = java.util.Locale.getDefault().country.uppercase().takeIf { it.length == 2 }.orEmpty()

private fun countryName(code: String): String =
    if (code.isEmpty()) "" else java.util.Locale("", code).getDisplayCountry(java.util.Locale.ENGLISH).ifBlank { code }

/**
 * iRadio: the free radios of the whole world (Radio Browser): search by name, city or style, a country, a style,
 * your favorite radios and the last ones played. A radio plays with the usual player (notification, Android Auto).
 */
@Composable
fun RadioScreen(m: AppModel) {
    val look = LocalTd.current
    val favText by Td.prefs.radioFavorites.state.collectAsStateWithLifecycle()
    val recentText by Td.prefs.radioRecent.state.collectAsStateWithLifecycle()
    val favs = remember(favText) { Radios.favorites(favText) }
    val recent = remember(recentText) { Radios.recent(recentText) }
    val countryPref by Td.prefs.radioCountry.state.collectAsStateWithLifecycle()
    val country = if (countryPref == "auto") phoneCountry() else countryPref
    val ps by Td.player.state.collectAsStateWithLifecycle()
    val deadSet by Td.prefs.radioDead.state.collectAsStateWithLifecycle()
    val dead = remember(deadSet) { Radios.dead(deadSet) }

    var countries by remember { mutableStateOf<List<Radios.Country>>(emptyList()) }
    LaunchedEffect(Unit) { countries = try { WebCache.get("radio:countries") { Radios.countries() } } catch (e: Exception) { emptyList() } }
    var style by remember { mutableStateOf("") }
    var q by remember { mutableStateOf("") }
    var choosing by remember { mutableStateOf(false) }
    var countryQ by remember { mutableStateOf("") }
    var list by remember { mutableStateOf<List<Radios.Station>?>(null) }
    var error by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(q, country, style, retry) {
        error = ""
        val words = q.trim()
        if (words.length == 1) return@LaunchedEffect
        list = null
        if (words.isNotEmpty()) delay(500)
        list = try { WebCache.get("radio:$words|$country|$style") { Radios.search(words, country, style) } }
        catch (e: Exception) { error = e.message ?: "No connection."; emptyList() }
    }
    val where = countryName(country).ifEmpty { "the world" }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding()) {
        item { Head("iRadio", "Radios of the world", "More than 50 000 free radios, live: music, news, sport. Search one, or pick a country and a style.") }
        item {
            Field(q, { q = it }, "Search a radio, a city, a style", icon = Ic.search)
            Spacer(Modifier.height(8.dp))
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 6.dp)) {
                item { Chip(countryName(country).ifEmpty { "All the world" }, choosing, { choosing = !choosing; countryQ = "" }, icon = Ic.down) }
                item { Chip("All styles", style.isEmpty(), { style = "" }, icon = Ic.radio) }
                items(Radios.STYLES, key = { "st:$it" }) { t -> Chip(styleName(t), style == t, { style = if (style == t) "" else t }) }
            }
        }
        if (choosing) {
            // Choosing the country: the whole world, then every country (the ones with the most radios first).
            item {
                Field(countryQ, { countryQ = it }, "Find a country", icon = Ic.search)
                Spacer(Modifier.height(6.dp))
            }
            item { CountryRow("All the world", "Every radio", country.isEmpty()) { Td.prefs.radioCountry.value = ""; choosing = false } }
            val mine = phoneCountry()
            val shown = countries.filter { countryQ.isBlank() || it.name.contains(countryQ.trim(), true) || it.code.equals(countryQ.trim(), true) }
                .sortedByDescending { it.code == mine }
            items(shown, key = { "c:" + it.code }) { c ->
                CountryRow(c.name, "${c.count} radios" + if (c.code == mine) " · your country" else "", c.code == country) { Td.prefs.radioCountry.value = c.code; choosing = false }
            }
            if (countries.isEmpty()) item { Txt("Loading the countries…", Type.body, look.muted, Modifier.padding(vertical = 16.dp)) }
            return@LazyColumn
        }
        if (q.isBlank() && favs.isNotEmpty()) {
            item { Section("Your radios") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(favs, key = { "f:" + it.id + it.url }) { s -> Card(s.name, s.country.ifEmpty { "Radio" }, null, { playRadio(m, s, favs) }, null, icon = Ic.radio, width = 118.dp, url = s.favicon) }
                }
            }
        }
        if (q.isBlank() && recent.isNotEmpty()) {
            item { Section("Played lately") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(recent, key = { "r:" + it.id + it.url }) { s -> Card(s.name, s.country.ifEmpty { "Radio" }, null, { playRadio(m, s, recent) }, null, icon = Ic.radio, width = 104.dp, url = s.favicon) }
                }
            }
        }
        item {
            Section(when {
                q.isNotBlank() -> "Found in " + where
                style.isNotEmpty() -> "${styleName(style)} · $where"
                else -> "Most listened · $where"
            })
        }
        val l = list
        when {
            l == null -> item { Txt("Loading…", Type.body, look.muted, Modifier.padding(vertical = 20.dp)) }
            error.isNotEmpty() -> item { Empty(Ic.radio, "iRadio needs the internet. $error") { Btn("Try again", { retry++ }, icon = Ic.refresh) } }
            l.isEmpty() -> item {
                Empty(Ic.radio, "No radio found here.") {
                    if (country.isNotEmpty()) Btn("Search the whole world", { Td.prefs.radioCountry.value = "" }, icon = Ic.search)
                }
            }
            // The radios that could not be played lately go last, greyed.
            else -> items(l.sortedBy { Radios.isDead(it, dead) }, key = { "s:" + it.id + it.url }) { s ->
                RadioRow(s, ps.uri == s.url, ps.uri == s.url && ps.playing, Radios.isFavorite(s, favs), Radios.isDead(s, dead), { playRadio(m, s, l.sortedBy { Radios.isDead(it, dead) }) }) {
                    m.say(if (Radios.toggleFavorite(s)) "Added to your radios" else "Removed from your radios")
                }
            }
        }
    }
}

private fun styleName(tag: String) = when (tag) {
    "hiphop" -> "Hip-hop"
    "rnb" -> "R&B"
    "80s", "90s" -> tag
    else -> tag.replaceFirstChar { it.uppercase() }
}

@Composable
private fun CountryRow(name: String, sub: String, on: Boolean, onClick: () -> Unit) {
    val look = LocalTd.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(14.dp))
            .background(if (look.dark) look.p.menu.copy(alpha = .78f) else androidx.compose.ui.graphics.Color.White.copy(alpha = .82f))
            .press(onClick, scaleTo = .98f).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Txt(name, Type.t1, if (on) look.accent else look.ink)
            Txt(sub, Type.t2, look.muted, Modifier.padding(top = 2.dp))
        }
        if (on) com.musicflow.play.ui.Ico(Ic.check, look.accent)
    }
}

@Composable
private fun RadioRow(s: Radios.Station, current: Boolean, playing: Boolean, fav: Boolean, dead: Boolean, onPlay: () -> Unit, onFav: () -> Unit) {
    val look = LocalTd.current
    // Each line on its own plate: the moving shapes of the background stay behind it and the text stays easy to read.
    val plate = if (look.dark) look.p.menu.copy(alpha = .78f) else androidx.compose.ui.graphics.Color.White.copy(alpha = .82f)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(16.dp)).background(plate)
            .graphicsLayer { alpha = if (dead && !current) .5f else 1f }
            .press(onPlay, scaleTo = .98f).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Art(null, 52.dp, shape = RoundedCornerShape(12.dp), icon = Ic.radio, url = s.favicon)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (current) EqBars(playing, look.accent)
                Txt(s.name, Type.t1, if (current) look.accent else look.ink)
            }
            Txt(if (dead && !current) "Not available right now · tap to try again" else s.line, Type.t2, look.muted, Modifier.padding(top = 2.dp))
        }
        IconBtn(if (fav) Ic.heartFilled else Ic.heart, onFav, plain = true, size = 38.dp, tint = if (fav) look.p.fav else look.muted)
        Box(Modifier.size(38.dp).clip(CircleShape).press({ if (current) Td.player.toggle() else onPlay() }), contentAlignment = Alignment.Center) {
            com.musicflow.play.ui.Ico(if (playing) Ic.pause else Ic.play, look.accent, 20.dp)
        }
    }
}
