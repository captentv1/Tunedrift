package com.musicflow.play.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File

/**
 * A picture of a few lines of lyrics for sharing: a frosted card in the colors of the cover (as the app's Liquid
 * Glass look), the cover, the title and the artist, and the lines in big bold letters. 1080 × 1350 (4:5).
 */
object LyricsCard {
    fun draw(ctx: Context, cover: Bitmap?, title: String, artist: String, lines: List<String>, color: Int?): File? = try {
        val w = 1080; val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val main = color ?: 0xFF8B6CFF.toInt()
        val hsv = FloatArray(3); Color.colorToHSV(main, hsv)
        val deep = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * .9f).coerceAtMost(.8f), .22f))
        val bright = Color.HSVToColor(floatArrayOf(hsv[0], hsv[1].coerceIn(.4f, .85f), .85f))
        // Background: the cover blown up (soft), then the colors.
        c.drawColor(deep)
        if (cover != null) {
            val tiny = Bitmap.createScaledBitmap(cover, 8, 8, true)
            c.drawBitmap(tiny, null, RectF(-200f, -200f, w + 200f, h + 200f), Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 170 })
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            shader = RadialGradient(w * .2f, h * .1f, h * .9f, Color.argb(150, Color.red(bright), Color.green(bright), Color.blue(bright)), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        })
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.argb(30, 0, 0, 0), Color.argb(150, 0, 0, 0), Shader.TileMode.CLAMP)
        })
        // The glass card.
        val card = RectF(70f, 150f, w - 70f, h - 150f)
        c.drawRoundRect(card, 56f, 56f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, card.top, 0f, card.bottom, Color.argb(60, 255, 255, 255), Color.argb(18, 255, 255, 255), Shader.TileMode.CLAMP)
        })
        c.drawRoundRect(card, 56f, 56f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3f
            shader = LinearGradient(0f, card.top, 0f, card.bottom, Color.argb(140, 255, 255, 255), Color.argb(20, 255, 255, 255), Shader.TileMode.CLAMP)
        })
        // Cover, title and artist.
        val cs = 150f
        val left = card.left + 60f; val top = card.top + 60f
        if (cover != null) {
            val side = minOf(cover.width, cover.height)
            val sq = Bitmap.createBitmap(cover, (cover.width - side) / 2, (cover.height - side) / 2, side, side)
            val scaled = Bitmap.createScaledBitmap(sq, cs.toInt(), cs.toInt(), true)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            c.save(); c.translate(left, top); c.drawRoundRect(RectF(0f, 0f, cs, cs), 28f, 28f, p); c.restore()
        }
        val tx = left + (if (cover != null) cs + 36f else 0f)
        val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE; textSize = 48f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val artistP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.argb(200, 255, 255, 255); textSize = 38f }
        val maxT = card.right - 60f - tx
        c.drawText(ellipsize(title, titleP, maxT), tx, top + 66f, titleP)
        c.drawText(ellipsize(artist, artistP, maxT), tx, top + 120f, artistP)
        // The lines.
        val lineP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE; textSize = 76f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val textW = (card.width() - 120f).toInt()
        val text = lines.joinToString("\n")
        var layout = layoutOf(text, lineP, textW)
        while (layout.height > card.height() - 420f && lineP.textSize > 40f) { lineP.textSize -= 4f; layout = layoutOf(text, lineP, textW) }
        c.save(); c.translate(card.left + 60f, top + cs + 90f); layout.draw(c); c.restore()
        // Signature.
        val sig = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.argb(170, 255, 255, 255); textSize = 30f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); letterSpacing = .2f }
        c.drawText("TUNEDRIFT", card.left + 60f, card.bottom - 56f, sig)
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, "lyrics.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        f
    } catch (e: Exception) { null }

    private fun layoutOf(text: String, p: TextPaint, w: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, w).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.12f).build()

    private fun ellipsize(s: String, p: TextPaint, w: Float): String =
        android.text.TextUtils.ellipsize(s, p, w, android.text.TextUtils.TruncateAt.END).toString()

}
