package com.musicflow.play

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.launch

/**
 * Home screen widgets. Every kind shows the song playing on a background made from its cover (blurred colors of
 * the cover, tinted with its main color), so the widget changes color with each song. The bigger ones add more:
 * favorite, shuffle, repeat, ±10 s, the progress, the next songs, lyrics, queue, DJ mode and shortcuts.
 * Buttons a layout does not have are simply skipped.
 */
open class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draw(context)

    companion object {
        @Volatile var lastCover: Bitmap? = null
        @Volatile private var coverUri = ""
        @Volatile private var accent = DEFAULT_ACCENT
        /** The next songs ("Title · Artist"), from the app's queue. */
        @Volatile var upNext: List<String> = emptyList()
        private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        /** Backgrounds and rounded covers already made for the current song, by size. */
        private val made = HashMap<String, Bitmap>()

        const val EXTRA_ACTION = "widget_action"
        private const val DEFAULT_ACCENT = 0xFF8B6CFF.toInt()

        /** list: the playlist (by its source) that a four-tile widget shows instead of the songs played lately. */
        private class Kind(val cls: Class<*>, val layout: Int, val coverDp: Int, val fullCover: Boolean = false, val list: String = "")

        private val KINDS = listOf(
            Kind(PlayerWidget::class.java, R.layout.widget_player, 46),
            Kind(WidgetMini::class.java, R.layout.widget_mini, 0, fullCover = true),
            Kind(WidgetCard::class.java, R.layout.widget_card, 100),
            Kind(WidgetBig::class.java, R.layout.widget_big, 84),
            Kind(WidgetShortcuts::class.java, R.layout.widget_shortcuts, 0),
            Kind(WidgetNow::class.java, R.layout.widget_now, 220),
            Kind(WidgetLyrics::class.java, R.layout.widget_lyrics, 34),
            Kind(WidgetRecent::class.java, R.layout.widget_recent, 0),
            Kind(WidgetLists::class.java, R.layout.widget_lists, 0),
            Kind(WidgetLater::class.java, R.layout.widget_recent, 0, list = com.musicflow.play.data.Repo.LATER),
            Kind(WidgetReleases::class.java, R.layout.widget_recent, 0, list = com.musicflow.play.online.Releases.SOURCE),
        )

        /** Lyrics of the song playing, for the lyrics widget (read only when that widget is on the home screen). */
        @Volatile private var lyrics: com.musicflow.play.media.Lyrics? = null
        @Volatile private var lyricsUri = ""

        private fun has(context: Context, cls: Class<*>): Boolean =
            try { AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, cls)).isNotEmpty() } catch (e: Exception) { false }

        private fun loadLyrics(context: Context, uri: String) {
            if (uri == lyricsUri) return
            lyricsUri = uri; lyrics = null
            if (!has(context, WidgetLyrics::class.java)) { lyricsUri = ""; return }
            val song = try { Td.repo.library.value.byUri[uri] } catch (e: Exception) { null } ?: return
            scope.launch {
                var l = try { com.musicflow.play.media.LyricsStore.local(context.applicationContext, song) } catch (e: Exception) { null }
                if ((l == null || !l.synced) && Td.prefs.lyricsOnline.value) {
                    val found = try { com.musicflow.play.media.LyricsStore.online(song) } catch (e: Exception) { emptyList() }
                    found.firstOrNull { it.synced }?.let { l = it; com.musicflow.play.media.LyricsStore.save(context.applicationContext, song, it, false) }
                }
                if (lyricsUri == uri) { lyrics = l; drawNow(context) }
            }
        }

        /** The line being sung and the next one. */
        private fun setLyricLines(v: RemoteViews) {
            val l = lyrics
            val on = PlaybackService.running
            if (!on || l == null) {
                v.setTextViewText(R.id.w_line, if (on) "No lyrics for this song" else "Lyrics show here while a song plays")
                v.setTextViewText(R.id.w_nextline, "")
                return
            }
            if (!l.synced) { v.setTextViewText(R.id.w_line, l.plain.lines().firstOrNull { it.isNotBlank() } ?: ""); v.setTextViewText(R.id.w_nextline, ""); return }
            val off = Td.prefs.sp.getLong("lyrics_offset:" + PlaybackService.uri.hashCode(), 0L)
            val i = l.indexAt(PlaybackService.positionMs + 400 + off)
            v.setTextViewText(R.id.w_line, (l.lines.getOrNull(i)?.text ?: "♪").ifBlank { "♪" })
            v.setTextViewText(R.id.w_nextline, l.lines.getOrNull(i + 1)?.text.orEmpty())
        }

        /** Called by the player service with the cover of the song (null while it loads or when nothing plays). */
        fun update(context: Context, cover: Bitmap?) {
            if (cover != null && cover !== lastCover) setCover(cover)
            draw(context)
        }

        @Synchronized private fun setCover(b: Bitmap?) {
            lastCover = b
            made.clear()
            accent = if (b != null) try { com.musicflow.play.media.Artwork.mainColor("w:$coverUri", b) } catch (e: Exception) { DEFAULT_ACCENT } else DEFAULT_ACCENT
        }

        fun draw(context: Context) {
            val uri = PlaybackService.uri
            if (uri != coverUri) {
                coverUri = uri
                // Nothing plays: back to the app's color. Else the last cover stays until the new one is read, so the
                // widget goes from one color to the next without a flash of violet in between.
                if (uri.isEmpty()) setCover(null)
                val song = try { Td.repo.library.value.byUri[uri] } catch (e: Exception) { null }
                val title = PlaybackService.title; val artist = PlaybackService.artist
                if (uri.isNotEmpty()) scope.launch {
                    val app = context.applicationContext
                    val art = com.musicflow.play.media.Artwork
                    // A song of the phone (its picture, or the one found online), else a stream or a file from another app.
                    val b = when {
                        song != null -> art.load(app, song.uri, song.path, 480)
                        uri.startsWith("content:") || uri.startsWith("file:") -> art.load(app, uri, "", 480) ?: art.forStream(app, "", title, artist, "", 480)
                        else -> art.forStream(app, try { Td.player.webCover(uri) } catch (e: Exception) { "" }, title, artist, "", 480)
                    }
                    // No cover at all: the app's color, not the one of the song before.
                    if (coverUri == uri) { setCover(b); drawNow(context) }
                }
            }
            scope.launch { loadLyrics(context, uri); drawNow(context) }
        }

        @Synchronized private fun drawNow(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            for (k in KINDS) {
                val ids = idsOf(context, manager, k.cls, fresh = true) ?: continue
                for (id in ids) try {
                    manager.updateAppWidget(id, views(context, manager, id, k))
                } catch (e: Exception) { }
            }
        }

        /**
         * The widgets of each kind on the home screen. Every second, asking Android for the 11 kinds cost 11 calls:
         * the answer is kept 30 s (and asked again at each full redraw: new song, widget added).
         */
        private val idsCache = java.util.concurrent.ConcurrentHashMap<Class<*>, Pair<Long, IntArray>>()

        private fun idsOf(context: Context, manager: AppWidgetManager, cls: Class<*>, fresh: Boolean): IntArray? {
            val now = android.os.SystemClock.elapsedRealtime()
            if (!fresh) idsCache[cls]?.let { (at, ids) -> if (now - at < 30_000L) return ids }
            val ids = try { manager.getAppWidgetIds(ComponentName(context, cls)) } catch (e: Exception) { return null }
            idsCache[cls] = now to ids
            return ids
        }

        /** Every second while it plays: only the progress bar and the times change. */
        fun progress(context: Context) {
            if (!PlaybackService.running) return
            val manager = AppWidgetManager.getInstance(context)
            for (k in KINDS) {
                if (k.layout == R.layout.widget_shortcuts) continue
                val ids = idsOf(context, manager, k.cls, fresh = false) ?: continue
                if (ids.isEmpty()) continue
                if (k.layout == R.layout.widget_recent || k.layout == R.layout.widget_lists) continue
                val v = RemoteViews(context.packageName, k.layout)
                setProgress(v)
                if (k.layout == R.layout.widget_lyrics) setLyricLines(v)
                try { manager.partiallyUpdateAppWidget(ids, v) } catch (e: Exception) { }
            }
        }

        private fun time(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }

        private fun setProgress(v: RemoteViews) {
            val on = PlaybackService.running
            val d = PlaybackService.durationMs
            val p = PlaybackService.positionMs.coerceIn(0, if (d > 0) d else Long.MAX_VALUE)
            v.setProgressBar(R.id.w_progress, 1000, if (on && d > 0) (p * 1000 / d).toInt() else 0, false)
            v.setTextViewText(R.id.w_pos, if (on && d > 0) time(p) else "")
            v.setTextViewText(R.id.w_dur, if (on && d > 0) time(d) else "")
        }

        private fun open(context: Context, action: String?, code: Int): PendingIntent {
            val i = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            if (action != null) i.putExtra(EXTRA_ACTION, action)
            return PendingIntent.getActivity(context, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        /** The widget's size in dp (portrait), from what the launcher says; a guess from the layout otherwise. */
        private fun sizeDp(manager: AppWidgetManager, id: Int, k: Kind): Pair<Int, Int> {
            val o = try { manager.getAppWidgetOptions(id) } catch (e: Exception) { null }
            val w = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0
            val h = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
            val guess = when (k.layout) {
                R.layout.widget_mini -> 110 to 110
                R.layout.widget_card -> 250 to 110
                R.layout.widget_big -> 250 to 250
                R.layout.widget_now -> 250 to 180
                R.layout.widget_lyrics, R.layout.widget_recent, R.layout.widget_lists -> 250 to 110
                else -> 250 to 60
            }
            return (if (w > 0) w else guess.first) to (if (h > 0) h else guess.second)
        }

        private fun views(context: Context, manager: AppWidgetManager, id: Int, k: Kind): RemoteViews {
            val v = RemoteViews(context.packageName, k.layout)
            val on = PlaybackService.running
            val playing = on && PlaybackService.playing
            val cover = if (on) lastCover else null
            val color = if (cover != null) accent else DEFAULT_ACCENT
            val (wDp, hDp) = sizeDp(manager, id, k)
            val density = context.resources.displayMetrics.density

            // The background: the colors of the cover, blurred and darkened, with rounded corners drawn in.
            v.setImageViewBitmap(R.id.w_bg, background(cover, color, wDp, hDp))

            v.setTextViewText(R.id.w_title, if (on && PlaybackService.title.isNotEmpty()) PlaybackService.title else "Tunedrift")
            v.setTextViewText(R.id.w_artist, if (on) PlaybackService.artist.ifEmpty { "Unknown artist" } else "Tap play to listen")
            if (cover != null) {
                val px = if (k.fullCover) (minOf(wDp, hDp) * density).toInt().coerceIn(96, 480) else (k.coverDp * density).toInt().coerceIn(64, 480)
                val radius = if (k.fullCover) px * 24f / minOf(wDp, hDp).coerceAtLeast(1) else px * 0.14f
                v.setImageViewBitmap(R.id.w_cover, rounded(cover, px, radius, if (k.fullCover) "full" else "c"))
            } else v.setImageViewResource(R.id.w_cover, R.mipmap.ic_launcher)

            v.setImageViewResource(R.id.w_play, if (playing) R.drawable.ic_w_pause else R.drawable.ic_w_play)
            // The play button: a white disc with the glyph in the color of the cover.
            v.setInt(R.id.w_play, "setColorFilter", darker(color))
            val favorite = try { Td.repo.library.value.byUri[PlaybackService.uri]?.favorite == true } catch (e: Exception) { false }
            v.setImageViewResource(R.id.w_fav, if (on && favorite) R.drawable.ic_w_heart_f else R.drawable.ic_w_heart)
            v.setImageViewResource(R.id.w_shuffle, if (PlaybackService.shuffle) R.drawable.ic_shuffle_on else R.drawable.ic_shuffle_off)
            v.setImageViewResource(R.id.w_repeat, when (PlaybackService.repeat) {
                "one" -> R.drawable.ic_repeat_one
                "all" -> R.drawable.ic_repeat_all
                else -> R.drawable.ic_repeat_off
            })
            setProgress(v)
            if (Build.VERSION.SDK_INT >= 31) try {
                v.setColorStateList(R.id.w_progress, "setProgressTintList", ColorStateList.valueOf(lighter(color)))
            } catch (e: Exception) { }

            val next = if (on) upNext else emptyList()
            listOf(R.id.w_up1, R.id.w_up2, R.id.w_up3).forEachIndexed { n, vid -> v.setTextViewText(vid, next.getOrNull(n) ?: if (n == 0) "Nothing after this song" else "") }
            v.setViewVisibility(R.id.w_upbox, if (on) View.VISIBLE else View.INVISIBLE)
            v.setTextViewText(R.id.w_kicker, if (playing) "NOW PLAYING" else if (on) "PAUSED" else "TUNEDRIFT")

            setLyricLines(v)
            v.setOnClickPendingIntent(R.id.w_root, open(context, if (k.layout == R.layout.widget_lyrics) "lyrics" else "now", 10))
            // Every button works with the app closed: the music starts in the background, the app does not open.
            fun cmd(c: String, code: Int): PendingIntent {
                val i = Intent(context, PlaybackService::class.java).setAction(PlaybackService.ACTION_COMMAND).putExtra(PlaybackService.EXTRA_COMMAND, c)
                val f = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                return if (Build.VERSION.SDK_INT >= 26) PendingIntent.getForegroundService(context, code, i, f) else PendingIntent.getService(context, code, i, f)
            }
            v.setOnClickPendingIntent(R.id.w_prev, cmd("prev", 11))
            v.setOnClickPendingIntent(R.id.w_play, cmd(if (playing) "pause" else "play", 12))
            v.setOnClickPendingIntent(R.id.w_next, cmd("next", 13))
            v.setOnClickPendingIntent(R.id.w_fav, cmd("fav", 14))
            v.setOnClickPendingIntent(R.id.w_shuffle, cmd("shuffle", 15))
            v.setOnClickPendingIntent(R.id.w_repeat, cmd("repeat", 16))
            v.setOnClickPendingIntent(R.id.w_back10, cmd("back10", 18))
            v.setOnClickPendingIntent(R.id.w_fwd10, cmd("fwd10", 19))
            v.setOnClickPendingIntent(R.id.w_upbox, open(context, "queue", 17))
            v.setOnClickPendingIntent(R.id.w_queue, open(context, "queue", 24))
            v.setOnClickPendingIntent(R.id.w_lyrics, open(context, "lyrics", 25))
            v.setOnClickPendingIntent(R.id.w_dj, open(context, "dj", 26))
            v.setOnClickPendingIntent(R.id.w_sc_shuffle, cmd("shuffleall", 20))
            v.setOnClickPendingIntent(R.id.w_sc_fav, cmd("favorites", 21))
            v.setOnClickPendingIntent(R.id.w_sc_top, cmd("mixtop", 22))
            v.setOnClickPendingIntent(R.id.w_sc_new, cmd("mixnew", 23))

            // Played lately and playlists: four covers, a tap plays.
            val px = (64 * density).toInt().coerceIn(96, 220)
            // Played lately, Listen later and New releases: four songs, a tap plays from that one.
            if (k.layout == R.layout.widget_recent) {
                val list = if (k.list.isEmpty()) null else try { Td.repo.playlists.value.firstOrNull { it.row.source == k.list } } catch (e: Exception) { null }
                val entries = if (k.list.isEmpty()) (try { Td.repo.library.value.recentlyPlayed.take(4) } catch (e: Exception) { emptyList() }).map { com.musicflow.play.data.Entry(it) }
                    else list?.entries.orEmpty().take(4)
                listOf(R.id.w_r1, R.id.w_r2, R.id.w_r3, R.id.w_r4).forEachIndexed { n, box ->
                    val e = entries.getOrNull(n)
                    val img = listOf(R.id.w_r1_img, R.id.w_r2_img, R.id.w_r3_img, R.id.w_r4_img)[n]
                    val txt = listOf(R.id.w_r1_txt, R.id.w_r2_txt, R.id.w_r3_txt, R.id.w_r4_txt)[n]
                    v.setViewVisibility(box, if (e != null) View.VISIBLE else View.INVISIBLE)
                    if (e == null) return@forEachIndexed
                    val s = e.song
                    v.setTextViewText(txt, s.title)
                    tileCover(context, s, px, e.remote?.cover.orEmpty())?.let { v.setImageViewBitmap(img, it) }
                    val code = 30 + n + (if (k.list.isEmpty()) 0 else if (list?.row?.source == com.musicflow.play.data.Repo.LATER) 50 else 60)
                    v.setOnClickPendingIntent(box, if (list != null) cmd("playat:" + list.id + ":" + n, code) else cmd("playuri:" + s.uri, code))
                }
                v.setTextViewText(R.id.w_kicker, when (k.list) {
                    com.musicflow.play.data.Repo.LATER -> if (entries.isEmpty()) "LISTEN LATER · NOTHING YET" else "LISTEN LATER"
                    com.musicflow.play.online.Releases.SOURCE -> if (entries.isEmpty()) "NEW RELEASES · NOTHING YET" else "NEW RELEASES"
                    else -> if (entries.isEmpty()) "PLAYED LATELY · NOTHING YET" else "PLAYED LATELY"
                })
            }
            if (k.layout == R.layout.widget_lists) {
                val lists = try { Td.repo.playlists.value.filter { it.songs.isNotEmpty() }.take(4) } catch (e: Exception) { emptyList() }
                listOf(R.id.w_p1, R.id.w_p2, R.id.w_p3, R.id.w_p4).forEachIndexed { n, box ->
                    val p = lists.getOrNull(n)
                    val img = listOf(R.id.w_p1_img, R.id.w_p2_img, R.id.w_p3_img, R.id.w_p4_img)[n]
                    val txt = listOf(R.id.w_p1_txt, R.id.w_p2_txt, R.id.w_p3_txt, R.id.w_p4_txt)[n]
                    v.setViewVisibility(box, if (p != null) View.VISIBLE else View.INVISIBLE)
                    if (p == null) return@forEachIndexed
                    v.setTextViewText(txt, p.name)
                    tileCover(context, p.songs.first(), px)?.let { v.setImageViewBitmap(img, it) }
                    v.setOnClickPendingIntent(box, cmd("playlist:" + p.id, 40 + n))
                }
                if (lists.isEmpty()) v.setTextViewText(R.id.w_kicker, "YOUR PLAYLISTS · NONE YET")
            }
            return v
        }

        /** A small rounded cover for the tiles of the widgets (read from the cache, else from the file). */
        private fun tileCover(context: Context, s: com.musicflow.play.data.Song, px: Int, web: String = ""): Bitmap? {
            val art = com.musicflow.play.media.Artwork
            val b = art.cached(s.uri, 160)
                ?: try { kotlinx.coroutines.runBlocking {
                    // A song of the phone: its picture; a song online (Listen later, New releases): its cover from the web.
                    if (web.isNotEmpty()) art.forStream(context.applicationContext, web, s.title, s.artist, "", 160)
                    else art.load(context.applicationContext, s.uri, s.path, 160, web = false)
                } } catch (e: Exception) { null }
                ?: return null
            return rounded(b, px, px * 0.16f, "t" + s.uri.hashCode())
        }

        private fun darker(c: Int): Int {
            val hsv = FloatArray(3); Color.colorToHSV(c, hsv)
            hsv[2] = (hsv[2] * 0.7f).coerceAtMost(0.62f); hsv[1] = hsv[1].coerceAtLeast(0.45f)
            return Color.HSVToColor(hsv)
        }

        private fun lighter(c: Int): Int {
            val hsv = FloatArray(3); Color.colorToHSV(c, hsv)
            hsv[2] = hsv[2].coerceAtLeast(0.85f); hsv[1] = (hsv[1] * 0.8f).coerceAtMost(0.7f)
            return Color.HSVToColor(hsv)
        }

        /** The cover cut to a square of [px] with rounded corners (drawn into the image: older Androids do not clip). */
        @Synchronized private fun rounded(src: Bitmap, px: Int, radius: Float, tag: String): Bitmap {
            val key = "$tag:$px:${radius.toInt()}"
            made[key]?.let { return it }
            val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val side = minOf(src.width, src.height)
            val from = Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2)
            val square = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            Canvas(square).drawBitmap(src, from, Rect(0, 0, px, px), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            c.drawRoundRect(RectF(0f, 0f, px.toFloat(), px.toFloat()), radius, radius, p)
            square.recycle()
            made[key] = out
            return out
        }

        /**
         * The widget's background, one pixel per dp (it is soft anyway): the cover shrunk to a few pixels and blown up
         * again (a cheap blur), a wash of its main color, a darker corner for the text, and the 24 dp rounded corners.
         */
        @Synchronized private fun background(cover: Bitmap?, color: Int, wDp: Int, hDp: Int): Bitmap {
            val w = wDp.coerceIn(40, 520); val h = hDp.coerceIn(40, 520)
            val key = "bg:$w:$h:${cover != null}:$color"
            made[key]?.let { return it }
            val inner = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(inner)
            val hsv = FloatArray(3); Color.colorToHSV(color, hsv)
            val base = Color.HSVToColor(floatArrayOf(hsv[0], hsv[1].coerceAtMost(0.8f), 0.40f))
            c.drawColor(base)
            if (cover != null) {
                val tiny = Bitmap.createScaledBitmap(cover, 6, 6, true)
                val soft = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 110 }
                // Wider than the widget so the edges of the tiny image (the hardest part) stay outside.
                val big = maxOf(w, h) * 1.3f
                c.drawBitmap(tiny, null, RectF((w - big) / 2, (h - big) / 2, (w + big) / 2, (h + big) / 2), soft)
                if (tiny != cover) tiny.recycle()
            }
            // The main color of the cover, clearly seen (as behind the player), glows from the top left; the bottom
            // right is darker. Never too bright, so the white text reads well on a yellow or white cover.
            val shown = Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], hsv[2].coerceAtMost(0.62f)))
            val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(w * 0.15f, h * 0.1f, maxOf(w, h) * 0.9f,
                    Color.argb(215, Color.red(shown), Color.green(shown), Color.blue(shown)), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), glow)
            val shade = Paint().apply {
                shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.argb(15, 0, 0, 0), Color.argb(110, 0, 0, 0), Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), shade)
            // A thin light edge, like glass.
            val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; this.color = Color.argb(50, 255, 255, 255) }
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val oc = Canvas(out)
            val r = 24f
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(inner, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            oc.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, fill)
            oc.drawRoundRect(RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f), r, r, edge)
            inner.recycle()
            // Keep only the latest sizes: a few widgets at most.
            if (made.size > 24) made.keys.filter { it.startsWith("bg:") }.forEach { made.remove(it) }
            made[key] = out
            return out
        }
    }
}

class WidgetMini : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = PlayerWidget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = PlayerWidget.draw(context)
}

class WidgetCard : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = PlayerWidget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = PlayerWidget.draw(context)
}

class WidgetBig : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = PlayerWidget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = PlayerWidget.draw(context)
}

class WidgetShortcuts : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = PlayerWidget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = PlayerWidget.draw(context)
}

class WidgetLyrics : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = PlayerWidget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = PlayerWidget.draw(context)
}

class WidgetRecent : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = PlayerWidget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = PlayerWidget.draw(context)
}

class WidgetLater : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = PlayerWidget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = PlayerWidget.draw(context)
}

class WidgetReleases : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = PlayerWidget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = PlayerWidget.draw(context)
}

class WidgetLists : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = PlayerWidget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = PlayerWidget.draw(context)
}

/** The cover first: a big cover, the title, the progress and the controls. */
class WidgetNow : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = PlayerWidget.draw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = PlayerWidget.draw(context)
}
