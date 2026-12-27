package com.musicflow.play.dj

import com.musicflow.play.Td
import org.json.JSONArray
import org.json.JSONObject

/**
 * The DJ mode's saved mixes: for each deck its song, where it is, its tempo, cue point, volume and EQ, and the
 * crossfader. Kept in the settings, so they are in the backup and survive the updates. (The hot cues are already kept
 * with each song.)
 */
object DjMixes {
    class Mix(val id: Long, val name: String, val data: JSONObject)

    fun list(json: String): List<Mix> = try {
        val a = JSONArray(json.ifEmpty { "[]" })
        (0 until a.length()).map { a.getJSONObject(it) }.map { Mix(it.getLong("id"), it.optString("name"), it) }
    } catch (e: Exception) { emptyList() }

    private fun write(all: List<Mix>) { Td.prefs.djMixes.value = JSONArray(all.map { it.data }).toString() }

    /** The name proposed: the songs of the two decks. */
    fun nameOf(e: DjEngine): String = e.decks.mapNotNull { it.song?.title }.joinToString(" × ").take(60)

    /** False when both decks are empty. A mix of the same name is replaced. */
    fun save(e: DjEngine, name: String): Boolean {
        if (e.decks.all { it.song == null }) return false
        val label = name.trim().ifEmpty { nameOf(e) }
        val id = System.currentTimeMillis()
        val decks = JSONArray(e.decks.map { d ->
            JSONObject().put("uri", d.song?.uri.orEmpty()).put("title", d.song?.title.orEmpty()).put("artist", d.song?.artist.orEmpty())
                .put("pos", d.position).put("pitch", d.pitch.toDouble()).put("cue", d.cue).put("vol", d.volume.toDouble()).put("gain", d.gain.toDouble())
                .put("high", d.high.toDouble()).put("mid", d.mid.toDouble()).put("low", d.low.toDouble()).put("filter", d.filter.toDouble())
        })
        val o = JSONObject().put("id", id).put("name", label).put("cross", e.cross.toDouble()).put("range", e.pitchRange).put("decks", decks)
        write(listOf(Mix(id, label, o)) + list(Td.prefs.djMixes.value).filter { it.name != label })
        return true
    }

    fun delete(id: Long) = write(list(Td.prefs.djMixes.value).filter { it.id != id })

    /** Puts the mix back on the decks, stopped. Returns the titles of the songs that are no longer on the phone. */
    fun open(e: DjEngine, mix: Mix): List<String> {
        val lost = ArrayList<String>()
        val lib = Td.repo.library.value
        if (e.automix) e.setAutomix(false, emptyList())
        e.changePitchRange(mix.data.optInt("range", e.pitchRange))
        val decks = mix.data.optJSONArray("decks") ?: JSONArray()
        for ((i, d) in e.decks.withIndex()) {
            val o = decks.optJSONObject(i) ?: continue
            if (d.song != null) d.eject()
            val title = o.optString("title")
            if (title.isEmpty()) continue
            // The file can have changed since (converted, moved): the song is then found by its title and artist.
            val song = lib.byUri[o.optString("uri")] ?: com.musicflow.play.data.SameSong.of(lib).find(title, o.optString("artist"), 0)
            if (song == null) { lost.add(title); continue }
            d.load(song, startMs = o.optLong("pos"))
            d.cue = o.optLong("cue")
            d.volume = o.optDouble("vol", 0.85).toFloat(); d.gain = o.optDouble("gain", 0.5).toFloat()
            d.setEq(o.optDouble("high", 0.0).toFloat(), o.optDouble("mid", 0.0).toFloat(), o.optDouble("low", 0.0).toFloat(), o.optDouble("filter", 0.0).toFloat())
            d.setPitchValue(o.optDouble("pitch", 0.0).toFloat())
        }
        e.cross = mix.data.optDouble("cross", 0.0).toFloat()
        e.applyVolumes()
        return lost
    }
}
