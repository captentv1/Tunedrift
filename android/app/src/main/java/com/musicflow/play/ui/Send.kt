package com.musicflow.play.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicflow.play.data.Song
import com.musicflow.play.online.FriendLink
import com.musicflow.play.ui.theme.LocalTd
import com.musicflow.play.ui.theme.Type

/** A QR code as a picture (black on white, with its quiet border). */
fun qrCode(text: String, px: Int = 720): ImageBitmap {
    val hints = mapOf(com.google.zxing.EncodeHintType.MARGIN to 2, com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M)
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, px, px, hints)
    val pixels = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return android.graphics.Bitmap.createBitmap(pixels, m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** "Send to a friend": a song or a whole playlist, over the Wi-Fi, with a QR code (see FriendLink). */
@Composable
fun SendSheet(m: AppModel) {
    val look = LocalTd.current
    val ctx = LocalContext.current
    val req = m.sendSongs
    var last by remember { mutableStateOf<Pair<String, List<Song>>?>(null) }
    if (req != null) last = req
    val party = m.party
    val close = { m.sendSongs = null; m.party = false }
    Dialog(req != null, close) {
        val (name, songs) = last ?: return@Dialog
        var link by remember(last) { mutableStateOf<String?>(null) }
        var error by remember(last) { mutableStateOf<String?>(null) }
        DisposableEffect(req) {
            if (req != null) try { link = FriendLink.start(ctx, name, songs, party) } catch (e: Exception) { error = e.message }
            onDispose { FriendLink.stop() }
        }
        val sent by FriendLink.sent.collectAsStateWithLifecycle()
        val added by FriendLink.added.collectAsStateWithLifecycle()
        val count = songs.count { it.path.isNotEmpty() }
        Txt(if (party) "Party mode" else "Send to a friend", Type.h2)
        Txt(if (party) "Your friends add songs to the queue from their phone" else if (count == 1) songs.first().title else "$name · ${plural(count, "song")}", Type.t2, look.muted, maxLines = 2)
        Spacer(Modifier.height(14.dp))
        val l = link
        if (l != null) {
            val qr = remember(l) { qrCode(l) }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Image(qr, "QR code", Modifier.size(230.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(6.dp), filterQuality = FilterQuality.None)
            }
            Spacer(Modifier.height(12.dp))
            Txt(if (party) "Your friends scan it with the phone's camera, on the same Wi-Fi or on your hotspot. They search your music and tap + Add: the song plays after the others. Nothing is downloaded."
                else "Your friend scans it with the phone's camera, on the same Wi-Fi or on your hotspot. With Tunedrift, “Open in Tunedrift” brings the songs into the app, with their covers and lyrics; without it, each song downloads from the page.",
                Type.t2, look.muted, maxLines = 6)
            Spacer(Modifier.height(8.dp))
            Txt(l, Type.t2, look.accent, maxLines = 2)
            if (!party && sent > 0) Txt("${plural(sent, "song")} sent", Type.t1, look.accent, Modifier.padding(top = 8.dp))
            if (party && added.isNotEmpty()) Txt("${plural(added.size, "song")} added · last: ${added.last()}", Type.t1, look.accent, Modifier.padding(top = 8.dp), maxLines = 2)
            Txt("Keep this window open until it is done.", Type.t2, look.muted, Modifier.padding(top = 6.dp), maxLines = 2)
        } else if (error != null) {
            Txt(error!!, Type.body, look.p.err, maxLines = 4)
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Btn(if (party) "End the party" else if (sent > 0) "Done" else "Close", close, kind = BtnKind.Primary)
        }
    }
}
