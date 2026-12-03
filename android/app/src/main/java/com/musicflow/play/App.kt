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
        Td.init(this)
        com.musicflow.play.online.DataUse.start()
    }
}
