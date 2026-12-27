package com.musicflow.play

import android.app.Application
import android.content.Context
import com.musicflow.play.audio.LevelMeter
import com.musicflow.play.audio.SoundSettings
import com.musicflow.play.data.Prefs
import com.musicflow.play.data.Repo
import com.musicflow.play.data.TdDatabase
import com.musicflow.play.player.PlayerConnection

/** The app's shared parts, created once for the whole process (screens, player service, widgets). */
object Td {
    lateinit var app: Context
        private set
    lateinit var prefs: Prefs
        private set
    lateinit var db: TdDatabase
        private set
    lateinit var repo: Repo
        private set
    lateinit var player: PlayerConnection
        private set

    /** Sound of the main player (equalizer) and its level (backgrounds that follow the music). */
    val sound = SoundSettings()
    val meter = LevelMeter()

    val isPlay: Boolean get() = BuildConfig.STORE == "play"

    @Synchronized
    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        prefs = Prefs(app)
        db = TdDatabase.build(app)
        repo = Repo(app, db, prefs)
        player = PlayerConnection(app)
        applySound()
    }

    /** Settings → the sound chain of the player. */
    fun applySound() {
        val p = prefs
        sound.eqOn = p.eqOn.value
        sound.eq = p.eqBands.value.split(',').map { it.toFloatOrNull() ?: 0f }.let { l -> FloatArray(10) { l.getOrElse(it) { 0f } } }
        sound.bassBoostDb = p.bassBoost.value
        sound.preampDb = if (p.eqOn.value) -(sound.eq.maxOrNull() ?: 0f).coerceAtLeast(0f) * 0.6f else 0f
        sound.sameVolume = p.sameVolume.value
        sound.changed()
    }
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Td.init(this)
        com.musicflow.play.online.DataUse.start()
    }
}

/**
 * The last crashes of the app, kept in a small file (Settings → "Check and clean" shows the last one), so a crash
 * seen on a phone can be told and fixed. Android still shows its own message and closes the app as before.
 */
object CrashLog {
    private const val FILE = "crashes.txt"
    /** How many times in a row the app crashed while it was opening. */
    private const val STARTS = "crashed_starts"
    @Volatile private var opening = false

    /**
     * The main screen opens. True when the app crashed while opening twice in a row: a simple look is put back
     * (theme, effects, text size), so the app can always be opened, whatever setting or theme caused it. Nothing else
     * changes: the music, the playlists and the other settings stay.
     */
    fun opening(): Boolean {
        opening = true
        val p = Td.prefs
        if (p.sp.getInt(STARTS, 0) < 2) return false
        p.sp.edit().remove(STARTS).commit()
        p.style.value = "classic"; p.palette.value = "liquid"; p.textSize.value = 1f
        p.reactive.value = false; p.animations.value = false; p.batterySaver.value = true; p.coverBackground.value = false
        return true
    }

    /** The app opened well. */
    fun opened() {
        opening = false
        if (Td.prefs.sp.contains(STARTS)) Td.prefs.sp.edit().remove(STARTS).apply()
    }

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (opening) try { Td.prefs.sp.edit().putInt(STARTS, Td.prefs.sp.getInt(STARTS, 0) + 1).commit() } catch (x: Throwable) { }
            try {
                val f = java.io.File(app.filesDir, FILE)
                val old = if (f.exists() && f.length() < 64_000) f.readText() else ""
                val now = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())
                f.writeText("== $now · ${BuildConfig.VERSION_NAME} · ${t.name}\n${android.util.Log.getStackTraceString(e).take(6000)}\n" + old.take(24_000))
            } catch (x: Throwable) { }
            before?.uncaughtException(t, e)
        }
    }

    /** The last crash: when, and its first lines ("" if none). */
    fun last(ctx: Context): String = try {
        java.io.File(ctx.filesDir, FILE).takeIf { it.exists() }?.readText()?.split("\n== ")?.firstOrNull()?.lines()?.take(4)?.joinToString(" ")?.removePrefix("== ").orEmpty()
    } catch (e: Exception) { "" }
}
