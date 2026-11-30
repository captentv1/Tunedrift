package com.musicflow.play.dj

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.musicflow.play.Td
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Palettes
import com.musicflow.play.ui.theme.Style
import com.musicflow.play.ui.theme.buildTd
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The DJ mode, full screen and in landscape. It has its own two players; the main player is paused while it is open. */
class DjActivity : ComponentActivity() {
    companion object {
        const val EXTRA_URI = "dj_uri"
        const val EXTRA_DECK = "dj_deck"
    }

    private lateinit var engine: DjEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Td.init(this)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (Td.player.state.value.playing) Td.player.pause()
        engine = DjEngine(this)

        val uri = intent.getStringExtra(EXTRA_URI)
        val deck = intent.getIntExtra(EXTRA_DECK, 0).coerceIn(0, 1)
        if (uri != null) lifecycleScope.launch {
            val song = withTimeoutOrNull(5000) { Td.repo.library.first { it.byUri.containsKey(uri) } }?.byUri?.get(uri)
            if (song != null) engine.deck(deck).load(song)
        }

        val look = buildTd(Palettes.byId("liquid-night"), Style.LIQUID, reactive = true, animations = true, lite = false)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF29E0E8), background = Color(0xFF05060C))) {
                CompositionLocalProvider(LocalTd provides look) {
                    DjScreen(engine) { finish() }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); engine.start() }

    override fun onDestroy() {
        engine.release()
        super.onDestroy()
    }
}
