package com.musicflow.play.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The person's settings, saved on the phone. Each one is a StateFlow, so the screens follow every change. */
class Prefs(ctx: Context) {
    val sp: SharedPreferences = ctx.getSharedPreferences("tunedrift", Context.MODE_PRIVATE)
    private val registry = ArrayList<Pref<*>>()

    /** After a restore: every setting reads the saved value again. */
    fun reload() = registry.forEach { it.reload() }

    inner class Pref<T>(private val key: String, private val default: T) {
        private val flow = MutableStateFlow(read())
        init { registry.add(this) }
        fun reload() { flow.value = read() }
        val state: StateFlow<T> get() = flow
        var value: T
            get() = flow.value
            set(v) {
                flow.value = v
                sp.edit().apply {
                    @Suppress("UNCHECKED_CAST")
                    when (v) {
                        is Boolean -> putBoolean(key, v)
                        is Int -> putInt(key, v)
                        is Long -> putLong(key, v)
                        is Float -> putFloat(key, v)
                        is String -> putString(key, v)
                        is Set<*> -> putStringSet(key, v as Set<String>)
                        else -> error("type")
                    }
                }.apply()
            }

        @Suppress("UNCHECKED_CAST")
        private fun read(): T = try {
            when (default) {
                is Boolean -> sp.getBoolean(key, default) as T
                is Int -> sp.getInt(key, default) as T
                is Long -> sp.getLong(key, default) as T
                is Float -> sp.getFloat(key, default) as T
                is String -> (sp.getString(key, default) ?: default) as T
                is Set<*> -> (sp.getStringSet(key, default as Set<String>) ?: default) as T
                else -> default
            }
        } catch (e: ClassCastException) { default }
    }

    // Look
    /** "liquid" (Liquid Glass, the main style), "glass" (floating blurred bar) or "classic" (bar fixed at the bottom). */
    val style = Pref("style", "liquid")
    /** Colors: see Themes.kt. */
    val palette = Pref("palette", "liquid")
    /** The backgrounds move with the music. */
    val reactive = Pref("reactive", true)
    val animations = Pref("animations", true)
    /** Fewer effects to save battery (no blur, no moving background). */
    val batterySaver = Pref("battery_saver", false)
    val coverBackground = Pref("cover_background", true)
    /** Size of everything on screen (text and buttons): 0.9 small, 1 normal, 1.12 large, 1.25 very large. */
    val textSize = Pref("text_size", 1f)

    // Library
    /** Folders shown (relative paths like "Music/", "Download/"); empty: every song of the phone. */
    val folders = Pref("folders", emptySet<String>())
    val minDurationSec = Pref("min_duration", 20)
    /** Folders hidden from the library (relative paths like "Music/WhatsApp Audio/"), with their subfolders. */
    val hiddenFolders = Pref("hidden_folders", emptySet<String>())
    /** Single songs hidden from the library (file paths). */
    val hiddenSongs = Pref("hidden_songs", emptySet<String>())
    /** The Library opens on "All" (3.9): its own key, so everyone sees the new page once. */
    val libraryTab = Pref("library_tab_37", "all")
    /** Library › All: "list" or "grid", its order (recent, added, name), and the playlists pinned at the top (see markOf). */
    val allView = Pref("library_all_view", "list")
    val allSort = Pref("library_all_sort", "recent")
    val allSortFlip = Pref("library_all_sort_flip", false)
    val pinnedLists = Pref("library_pins", emptySet<String>())
    val songSort = Pref("song_sort", "title")
    /** The song sort turned around (Z→A, oldest first…), with the Sort button. */
    val songSortFlip = Pref("song_sort_flip", false)
    /** How the Playlists page orders the playlists: recent (last changed), added, name (3.6.3: new, old, az, za). */
    val playlistsSort = Pref("playlists_sort", "recent")
    val playlistsSortFlip = Pref("playlists_sort_flip", false)
    /** How a playlist's songs are shown (its own order is kept): custom (as made, or as on Spotify), added, title, artist, album. */
    val inListSort = Pref("in_list_sort", "custom")
    val inListSortFlip = Pref("in_list_sort_flip", false)

    // Playback
    /** Between two songs, the end of one fades into the start of the next for this many seconds (0: off). */
    val crossfadeSec = Pref("crossfade", 0)
    /** DJ transitions (3.0): the next song comes in on the beat, at the same tempo, where the song really ends. */
    val djMix = Pref("dj_mix", false)
    /** Headphones plugged in or a Bluetooth headset connected: the music starts again by itself. */
    val resumeOnHeadset = Pref("resume_headset", false)
    /** The button of wired or Bluetooth headphones: 1 press play/pause, 2 next, 3 previous. */
    val headsetClicks = Pref("headset_clicks", true)
    val pauseOnDisconnect = Pref("pause_disconnect", true)
    val skipSilence = Pref("skip_silence", false)
    val speed = Pref("speed", 1f)
    /** Tone in half steps (-6 … +6), without changing the speed. */
    val pitch = Pref("pitch", 0)
    val eqOn = Pref("eq_on", false)
    val eqPreset = Pref("eq_preset", "flat")
    val eqBands = Pref("eq_bands", "0,0,0,0,0,0,0,0,0,0")
    val bassBoost = Pref("bass_boost", 0f)
    /** "Same volume": quiet songs a bit louder, loud ones a bit softer, so they all play at about the same level. */
    val sameVolume = Pref("normalize", false)
    /** On the player's cover: one tap for the next song, two taps for the lyrics. */
    val coverTaps = Pref("cover_taps", true)
    val keepScreenOnLyrics = Pref("lyrics_screen_on", true)

    // Lyrics
    val lyricsOnline = Pref("lyrics_online", true)
    /** Synced lyrics only: plain text lyrics are not shown (a button still shows them for one song). */
    val lyricsSyncedOnly = Pref("lyrics_synced_only", true)
    /** The line being sung fills up word by word (karaoke). */
    val lyricsKaraoke = Pref("lyrics_karaoke", true)
    /** Seconds before the lyrics follow the song again after a scroll by hand. */
    val lyricsFreeScroll = Pref("lyrics_free_scroll", 5)
    val lyricsSize = Pref("lyrics_size", 26)
    /** Under the lyrics: the timing (−0.5 s / +0.5 s), "Wrong lyrics?" and the text size. Hidden unless turned on. */
    val lyricsTools = Pref("lyrics_tools", false)
    val lyricsSaveToFile = Pref("lyrics_save_file", false)

    // Downloads (GitHub version)
    /** See Formats in online/Convert.kt: m4a, opus (originals), mp3-320/256/192/128, aac-256, flac, alac, wav. */
    val dlFormat = Pref("dl_format", "m4a")
    val dlFolder = Pref("dl_folder", "Music/Tunedrift")
    /** The storage of the download folder: "" (the phone) or an SD card's root, like /storage/1A2B-3C4D. */
    val dlRoot = Pref("dl_root", "")
    /** The download folder as chosen in Android's folder picker (its permission is kept): used when nothing else may write there. */
    val dlTree = Pref("dl_tree", "")
    /** Lyrics written into the file. */
    val dlLyrics = Pref("dl_lyrics", true)
    /** Lyrics also saved as a .lrc file next to the song (other players read it). */
    val dlLrcFile = Pref("dl_lrc_file", true)
    val dlParallel = Pref("dl_parallel", 2)
    /** "best": the best sound YouTube has; "saver": the smallest stream (less mobile data). */
    val dlSource = Pref("dl_source", "best")
    /** FLAC, ALAC and WAV: 0 keeps the source's rate (48 kHz, no resampling), 44100 for CD. */
    val dlSampleRate = Pref("dl_sample_rate", 0)
    /** Convert songs on the phone: the original is deleted once its new file is checked. */
    val shrinkDeleteOriginal = Pref("shrink_delete_original", true)
    /** Converted songs whose original Android has not let the app delete yet (asked once for all of them). */
    val shrinkToDelete = Pref("shrink_to_delete", emptySet<String>())
    /** Songs moved into one folder whose original Android has not let the app delete yet (kept across restarts). */
    val gatherToDelete = Pref("gather_to_delete", emptySet<String>())
    /** Exact copies of a file (same name, same type, same folder) deleted by themselves. */
    val dedupeAuto = Pref("dedupe_auto", true)
    /** Converted formats: silences at the start and the end cut. */
    val dlTrimSilence = Pref("dl_trim_silence", true)
    /** Converted formats: every song at about the same loudness. */
    val dlSameLoudness = Pref("dl_same_loudness", false)
    /** Damaged sound (lost highs, saturation) repaired when a song is converted (downloads and Convert). */
    val soundRepair = Pref("sound_repair", true)
    /** The cover written into the file. */
    val dlCover = Pref("dl_cover", true)
    /** Album, album artist, track number, year and genre found on Deezer (only a sure match). */
    val dlAlbumInfo = Pref("dl_album_info", true)
    /** Title and artist written as the official catalog spells them (Spotify when connected, else Deezer). */
    val dlFixNames = Pref("dl_fix_names", true)
    /** Where covers come from: "auto" (the biggest: iTunes, then Deezer, then Spotify), "itunes", "deezer", "spotify". */
    val coverSource = Pref("cover_source", "auto")
    /** "Replace covers and info": where they come from ("spotify", "youtube", "itunes", "deezer"). */
    val replaceSource = Pref("replace_source", "itunes")
    /** "empty": only the empty fields are filled; "all": every field is written as the source has it. */
    val replaceFields = Pref("replace_fields", "empty")
    /** When the source chosen does not have the song: the other sources are tried. */
    val replaceFallback = Pref("replace_fallback", true)
    /** Imported playlists synced again every N hours (0: only by hand). */
    val syncEveryHours = Pref("sync_every_hours", 12)
    /** Long album names shortened everywhere the app writes them ("Album (Deluxe Edition)" → "Album"). */
    val shortAlbums = Pref("short_albums", false)
    /** "(feat. X)" moved from the title to the artist. */
    val dlFeatToArtist = Pref("dl_feat_artist", false)
    /** TITLES IN CAPITALS or all lowercase written as Normal Titles. */
    val dlFixCase = Pref("dl_fix_case", false)
    /** A version whose length differs too much from the expected one (live, remix, extended) is not taken. */
    val dlCheckLength = Pref("dl_check_length", true)
    /** Songs already on the phone are only linked, not downloaded again. */
    val dlSkipExisting = Pref("dl_skip_existing", true)
    /** Each imported playlist in its own folder inside the download folder. */
    val dlSubfolders = Pref("dl_subfolders", true)
    /** An imported playlist is also written as a .m3u8 file (Samsung Music and other players see it). */
    val dlM3u = Pref("dl_m3u", true)
    /** The last searches (newest first, one per line): shown under the search bar, each can be removed. */
    val searchHistory = Pref("search_history", "")
    /** "artist-title", "title-artist" or "title". */
    val dlNaming = Pref("dl_naming", "artist-title")
    /** Downloads wait for Wi-Fi (no mobile data). */
    val dlWifiOnly = Pref("dl_wifi_only", false)
    /** A song whose sound hits the maximum all the time (saturated at the source) is shown with a warning. */
    val dlCheckClipping = Pref("dl_check_clipping", true)
    /** When YouTube Music has nothing usable: plain YouTube videos, then SoundCloud. */
    val dlFallback = Pref("dl_fallback", true)
    /** Live, cover, remix, karaoke, sped up… versions are avoided unless the title asks for one. */
    val dlAvoidVersions = Pref("dl_avoid_versions", true)
    /** Imported playlists: track numbers in the playlist's order, album = the playlist's name. */
    val dlNumberTracks = Pref("dl_number_tracks", false)
    /** How many imported playlists download side by side (1: one after the other). */
    val dlPlaylistsAtOnce = Pref("dl_playlists_at_once", 1)
    /** The link of a computer's Tunedrift (http://192.168.x.x:5091/?t=…), for imports over Wi-Fi. */
    val pcLink = Pref("pc_link", "")
    /** When the phone and the computer were last synced (favorites, stars, playlists). */
    val pcSynced = Pref("pc_synced", 0L)
    /** Sync with the paired computer: the songs too (both ways), not only favorites, stars and playlists. */
    val pcSongs = Pref("pc_songs", true)
    /** The computer was paired with its QR code (3.2): only then are songs copied both ways. A link pasted before
     *  (run_lan.bat) keeps syncing only favorites, stars and playlists, as it did. */
    val pcPaired = Pref("pc_paired", false)
    /** The automatic sync with the computer is paused (the button still syncs). */
    val pcPaused = Pref("pc_paused", false)
    /** What the last sync with the computer did, or its error. */
    val pcStatus = Pref("pc_status", "")
    /** What both sides had at the last sync (hearts and playlists, by song), to carry removals over. */
    val pcLast = Pref("pc_last", "")
    /** The songs both sides had at the last sync: a song deleted on one side is not brought back from the other. */
    val pcBoth = Pref("pc_both", "")
    /** Songs the person deleted (see Remote.key): never brought back by themselves (computer sync, playlist sync). */
    val deletedSongs = Pref("deleted_songs", emptySet<String>())
    /** Look for a new version of Tunedrift once a day (GitHub version). */
    val autoUpdates = Pref("auto_updates", true)
    /** Beta test (hidden, 7 taps on the version): updates to test versions too, and shows the functions in test. */
    val betaMode = Pref("beta_mode", false)
    /** Functions in test turned off by their switch (Beta.features keys). */
    val betaOff = Pref("beta_off", emptySet<String>())
    /** The version whose "What's new" was shown (the window comes once after each update). */
    val newsSeen = Pref("news_seen", "")
    /** When the beta reminder "confirm or report a bug" was last shown. */
    val betaRemindedAt = Pref("beta_reminded_at", 0L)

    // DJ
    val djKeyLock = Pref("dj_keylock", true)
    val djCrossCurve = Pref("dj_curve", "smooth")
    val djPitchRange = Pref("dj_pitch_range", 8)
    val djAutomixSec = Pref("dj_automix_sec", 10)
    val djAccentA = Pref("dj_accent_a", "#29E0E8")
    val djAccentB = Pref("dj_accent_b", "#FFC21A")
    /** The DJ button is shown on the main screens (Home, top bar, menus). */
    val djShow = Pref("dj_show", true)
    /** The colors of each deck follow the cover of its song. */
    val djCoverColors = Pref("dj_cover_colors", true)

    // Explore
    /** Artists followed online: "id\tname\tpicture". */
    val followed = Pref("followed_artists", emptySet<String>())

    // iRadio
    /** Favorite radios (JSON list, see Radios.Station). */
    val radioFavorites = Pref("radio_favorites", "")
    /** The last radios played, newest first. */
    val radioRecent = Pref("radio_recent", "")
    /** The country chosen in iRadio ("" all the world, "auto" the phone's country the first time). */
    val radioCountry = Pref("radio_country", "auto")
    /** Radios that could not be played: "id\ttime" (shown as unavailable for a few days). */
    val radioDead = Pref("radio_dead", emptySet<String>())

    // State
    val lastQueue = Pref("last_queue", "")
    val lastIndex = Pref("last_index", 0)
    val lastPosition = Pref("last_position", 0L)
    val shuffle = Pref("shuffle", false)
    val repeat = Pref("repeat", 0)

    /** At the end of the queue, the music goes on with similar songs of the library. */
    val autoplay = Pref("autoplay", true)
    /** The DJ mode's saved mixes (JSON, see DjMixes). */
    val djMixes = Pref("dj_mixes", "")

    // 2.10: playback that adapts, sharing, automatic backup
    /** Shuffle avoids the songs heard lately and the ones often skipped, and two songs of one artist in a row. */
    val smartShuffle = Pref("smart_shuffle", true)
    /** A playlist for a Bluetooth device: "device name\tplaylist id" (it starts when the device connects). */
    val devicePlaylists = Pref("device_playlists", emptySet<String>())
    /** Bluetooth speakers, headsets and cars seen connecting (their names), to give each one a playlist. */
    val seenDevices = Pref("seen_devices", emptySet<String>())
    /** Phone turned face down on a table: pause; turned back up: play again. */
    val flipToPause = Pref("flip_pause", false)
    /** Android Auto: the music starts again where it was when the phone connects to the car (once per drive). */
    val carAutoPlay = Pref("car_autoplay", true)
    /** Long tracks (over 10 min: podcasts, mixes, audiobooks) start again where they stopped. */
    val resumeLong = Pref("resume_long", true)
    /** Strict offline: nothing goes on the internet (no streaming, covers, lyrics, updates). */
    val offline = Pref("offline", false)
    /** Downloads in folders: "" (all together), "artist" or "artist/album". */
    val dlFolders = Pref("dl_folders", "")
    /** A notification when an artist you follow releases a song or an album. */
    val releaseAlerts = Pref("release_alerts", true)
    /** The music pauses when the battery falls to this percent (not charging), to keep enough to call; 0: off. */
    val batteryPause = Pref("battery_pause", 5)
    /** A song played from the internet this many times is downloaded by itself, on Wi-Fi (0: off). */
    val keepStreamed = Pref("keep_streamed", 2)
    /** Songs to keep that wait for Wi-Fi (tdstream addresses). */
    val keepPending = Pref("keep_pending", emptySet<String>())
    /** The "Daily mix · Discover" songs download by themselves on Wi-Fi each morning. */
    val dailyDownload = Pref("daily_download", false)
    /** Updates of the app download on Wi-Fi only (never on mobile data). */
    val updatesWifiOnly = Pref("updates_wifi_only", true)
    /** The new releases of the followed artists are also downloaded by themselves. */
    val releaseDownload = Pref("release_download", false)
}
