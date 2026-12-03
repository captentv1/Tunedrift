package com.musicflow.play

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.musicflow.play.data.Playlist

/**
 * A long press on Tunedrift's icon: shuffle everything, the favorites, "Listen later" and the playlists played
 * last, each one plays at once. Kept up to date when the playlists change.
 */
object Shortcuts {
    private var lastKey = ""

    fun update(ctx: Context, lists: List<Playlist>) {
        val later = lists.firstOrNull { it.row.source == com.musicflow.play.data.Repo.LATER && it.entries.isNotEmpty() }
        val recent = lists.filter { it !== later && it.entries.isNotEmpty() }.sortedByDescending { it.row.updatedAt }.take(if (later != null) 1 else 2)
        val key = listOfNotNull(later?.id).plus(recent.map { it.id }).joinToString() + recent.joinToString { it.name }
        if (key == lastKey) return
        lastKey = key
        val max = try { ShortcutManagerCompat.getMaxShortcutCountPerActivity(ctx).coerceAtMost(4) } catch (e: Exception) { 4 }
        val out = ArrayList<ShortcutInfoCompat>()
        out.add(make(ctx, "shuffle", "Shuffle", "Shuffle everything", "play-shuffle", R.drawable.ic_shuffle_on, 0))
        out.add(make(ctx, "favorites", "Favorites", "Play your favorites", "play-favorites", R.drawable.ic_w_heart_f, 1))
        if (later != null) out.add(make(ctx, "later", "Listen later", later.name, "play-playlist:${later.id}", R.drawable.ic_w_queue, 2))
        for (p in recent) out.add(make(ctx, "pl${p.id}", p.name.take(24), p.name, "play-playlist:${p.id}", R.drawable.ic_w_note, 3 + out.size))
        try { ShortcutManagerCompat.setDynamicShortcuts(ctx, out.take(max)) } catch (e: Exception) { }
    }

    private fun make(ctx: Context, id: String, short: String, long: String, route: String, icon: Int, rank: Int) =
        ShortcutInfoCompat.Builder(ctx, id)
            .setShortLabel(short).setLongLabel(long).setRank(rank)
            .setIcon(IconCompat.createWithAdaptiveBitmap(iconBitmap(ctx, icon)))
            .setIntent(Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(MainActivity.EXTRA_ROUTE, route)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            .build()

    /** The app's night-violet to pink, with a white symbol in the middle (adaptive icon: 108 dp, symbol in the safe zone). */
    private fun iconBitmap(ctx: Context, res: Int): Bitmap {
        val size = 216
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), 0xFF2A1458.toInt(), 0xFFB0307A.toInt(), Shader.TileMode.CLAMP)
        })
        ContextCompat.getDrawable(ctx, res)?.mutate()?.let { d ->
            d.setTint(0xFFFFFFFF.toInt())
            val s = (size * 0.30f).toInt(); val o = (size - s) / 2
            d.setBounds(o, o, o + s, o + s); d.draw(c)
        }
        return bmp
    }
}
