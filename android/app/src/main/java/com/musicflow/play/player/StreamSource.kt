package com.musicflow.play.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.musicflow.play.online.Remote
import com.musicflow.play.online.RemoteTrack
import com.musicflow.play.online.Sounds
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.InterruptedIOException

/**
 * What the player reads. A song of the internet ("tdstream://…") is looked for when the player reaches it, then read
 * through the cache (see Sounds); an address that YouTube refuses (expired, or another network since) is asked again
 * at once, without the song stopping. Everything else goes to [plain], as before.
 */
class StreamSource private constructor(private val plain: DataSource.Factory) : DataSource {
    class Factory(private val plain: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = StreamSource(plain)
    }

    private val listeners = ArrayList<TransferListener>()
    private var now: DataSource? = null
    private var track: RemoteTrack? = null
    /** The file this song started with: the rest must come from the same one. */
    private var file: String? = null

    override fun addTransferListener(transferListener: TransferListener) { listeners += transferListener }

    override fun open(dataSpec: DataSpec): Long {
        val t = Remote.parse(dataSpec.uri.toString())?.takeIf { Remote.direct(it) == null }
        track = t
        if (t == null) return start(plain.createDataSource(), dataSpec)
        return try { openSound(t, dataSpec) } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (e.responseCode !in REFUSED) throw e
            close()
            Remote.forget(t)
            openSound(t, dataSpec)
        }
    }

    private fun openSound(t: RemoteTrack, spec: DataSpec): Long {
        val s = try { runBlocking { Remote.sound(t) } } catch (e: InterruptedException) {
            // Another song was chosen meanwhile.
            throw InterruptedIOException()
        } catch (e: Exception) { throw IOException(e.message ?: "“${t.title}” was not found online.", e) }
        val id = s.file.ifEmpty { s.page }
        // Another file than the one that started: read again from its beginning by the player, never mixed.
        if (spec.position > 0 && file != null && file != id) throw ParserException.createForMalformedContainer("The song changed at its source", null)
        file = id
        return start(Sounds.source(s), Sounds.spec(s, spec))
    }

    private fun start(d: DataSource, spec: DataSpec): Long {
        now = d
        listeners.forEach { d.addTransferListener(it) }
        return d.open(spec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val d = now ?: return C.RESULT_END_OF_INPUT
        return try { d.read(buffer, offset, length) } catch (e: HttpDataSource.InvalidResponseCodeException) {
            // The start came from the cache and the rest is refused: the player opens it again by itself, from here,
            // with a fresh address.
            track?.let { if (e.responseCode in REFUSED) Remote.forget(it) }
            throw e
        }
    }

    override fun getUri(): Uri? = now?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = now?.responseHeaders ?: emptyMap()
    override fun close() { val d = now; now = null; d?.close() }

    private companion object { val REFUSED = setOf(401, 403, 404, 410) }
}
