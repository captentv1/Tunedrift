package com.musicflow.play.online

import android.content.Context
import com.musicflow.play.Td

/**
 * The mobile data Tunedrift used, month by month (streaming, downloads, covers, updates): what Android counts for
 * the app, added up while the phone is on mobile data. Read every 15 seconds while the app runs.
 */
object DataUse {
    private val sp by lazy { Td.app.getSharedPreferences("data_use", Context.MODE_PRIVATE) }
    private var lastBytes = -1L
    private var lastMobile = false
    private var started = false

    private fun month(offset: Int = 0): String {
        val c = java.util.Calendar.getInstance(); c.add(java.util.Calendar.MONTH, offset)
        return "%04d-%02d".format(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1)
    }

    fun start() {
        if (started) return
        started = true
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val r = object : Runnable { override fun run() { tick(); h.postDelayed(this, 15_000L) } }
        h.post(r)
    }

    @Synchronized
    fun tick() {
        val uid = android.os.Process.myUid()
        val rx = android.net.TrafficStats.getUidRxBytes(uid); val tx = android.net.TrafficStats.getUidTxBytes(uid)
        if (rx < 0 || tx < 0) return
        val now = rx + tx
        val mobile = try { Online.onMobileData() } catch (e: Exception) { false }
        if (lastBytes >= 0 && lastMobile && mobile && now > lastBytes) {
            val k = month()
            sp.edit().putLong(k, sp.getLong(k, 0L) + (now - lastBytes)).apply()
        }
        lastBytes = now; lastMobile = mobile
    }

    fun thisMonth(): Long = sp.getLong(month(), 0L)
    fun lastMonth(): Long = sp.getLong(month(-1), 0L)

    fun mb(bytes: Long): String = if (bytes >= 1_000_000_000L) "%.1f GB".format(bytes / 1e9) else "${bytes / 1_000_000} MB"
}
