package com.musicflow.play.online

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.musicflow.play.Td
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/**
 * The automatic sync with the computer paired by its QR code: every 15 minutes, on a Wi-Fi (never on mobile data) and when
 * the battery is not low. When the computer is not there (another Wi-Fi, switched off), it simply waits for the next time.
 */
class PcSync(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    companion object {
        private const val NAME = "pc-sync"

        /** Planned when a computer is paired and the sync is not paused; cancelled otherwise. */
        fun schedule(ctx: Context) {
            val wm = try { WorkManager.getInstance(ctx) } catch (e: Exception) { return }
            if (Td.prefs.pcLink.value.isBlank() || Td.prefs.pcPaused.value) { wm.cancelUniqueWork(NAME); return }
            val req = PeriodicWorkRequestBuilder<PcSync>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
                .build()
            try { wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req) } catch (e: Exception) { }
        }
    }

    override suspend fun doWork(): Result {
        if (Td.prefs.pcLink.value.isBlank() || Td.prefs.pcPaused.value) return Result.success()
        // The library must be read before comparing (the app may not be open).
        kotlinx.coroutines.withTimeoutOrNull(60_000) { Td.repo.library.first { it.songs.isNotEmpty() } } ?: return Result.success()
        try { PcLink.syncAll(until = System.currentTimeMillis() + PcLink.BACKGROUND_MS) } catch (e: Exception) { }
        return Result.success()
    }
}
