package com.musicflow.play.online

import com.musicflow.play.data.Library
import com.musicflow.play.media.Covers

/** Song names as the official catalogs write them (exact spelling, capitals, every artist). */
object Names {
    /**
     * The title and artist of this song as Spotify writes them (when an account is connected), else as Deezer does
     * ([dz]: the same song found on Deezer). Null when no catalog surely has this song: the names stay as they are.
     * A "(feat. X)" or a second artist the source had is kept when the catalog only names the main artist.
     */
    suspend fun official(title: String, artist: String, durationSec: Int, dz: Deezer.Track?): Pair<String, String>? {
        val sp = try { SpotifyAccount.searchTrack(title, artist) } catch (e: Exception) { null }
            ?.takeIf { Covers.sameSong(title, artist, durationSec, it.title, it.artist, it.durationSec) }
        var t = sp?.title ?: dz?.title ?: return null
        // A catalog title that only adds a version ("- Remastered 2009", "(Single Version)") keeps the source's.
        val n = norm(title); val o = norm(t)
        if (o != n && o.startsWith(n) && n.isNotEmpty()) t = title
        var a = sp?.artist ?: dz?.artist ?: return null
        // Deezer names only the main artist: the guests the source named stay.
        if (sp == null && artist.isNotBlank() && Library.fold(artist).contains(Library.fold(a)) && Library.fold(artist) != Library.fold(a)) a = artist
        if (t.isBlank() || a.isBlank()) return null
        return t to a
    }

    private fun norm(s: String) = Library.fold(s).replace(Regex("""[^\p{L}\p{N}]+"""), "")
}
