package com.musicflow.play.data

import com.musicflow.play.Td
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Every play (a song heard more than 15 s), with its time: the listening statistics come from here. */
object PlayLog {
    data class Play(val at: Long, val uri: String)

    private fun file() = File(Td.app.filesDir, "plays.log")
    private val lock = Any()

    fun add(uri: String) {
        val line = "${System.currentTimeMillis()}\t$uri\n"
        Thread { synchronized(lock) { try { file().appendText(line) } catch (e: Exception) { } } }.start()
    }

    /** A song moved to a new file (converted): its plays follow it. */
    fun rename(old: String, new: String) { synchronized(lock) {
        try {
            val f = file()
            if (!f.isFile) return
            val lines = f.readLines()
            if (lines.none { it.endsWith("\t$old") }) return
            val tmp = File(f.parentFile, "plays.log.tmp")
            tmp.writeText(lines.joinToString("") { l -> (if (l.endsWith("\t$old")) l.dropLast(old.length) + new else l) + "\n" })
            if (!tmp.renameTo(f)) tmp.delete()
        } catch (e: Exception) { }
    } }

    suspend fun since(fromMs: Long): List<Play> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            try {
                val f = file()
                if (!f.isFile) return@withContext emptyList()
                f.readLines().mapNotNull { l ->
                    val t = l.indexOf('\t'); if (t <= 0) return@mapNotNull null
                    val at = l.substring(0, t).toLongOrNull() ?: return@mapNotNull null
                    if (at >= fromMs) Play(at, l.substring(t + 1)) else null
                }
            } catch (e: Exception) { emptyList() }
        }
    }
}
