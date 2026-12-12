package com.musicflow.play

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Passive updates: once a day, even with the app closed, a new confirmed version (a test version too in beta test) is
 * downloaded in the background, then a notification says "Tap to install". Android lets only Google Play install
 * without a tap, so one tap stays. Off with "Look for updates by itself" (Settings → About); on Wi-Fi only when
 * "Updates on Wi-Fi only" is on.
 */
class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    companion object {
        fun schedule(ctx: Context) {
            if (Td.isPlay || BuildConfig.CI_TEST) return
            val net = if (Td.prefs.updatesWifiOnly.value) NetworkType.UNMETERED else NetworkType.CONNECTED
            val req = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(net).setRequiresBatteryNotLow(true).build())
                .build()
            try { WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("passive-update", ExistingPeriodicWorkPolicy.UPDATE, req) } catch (e: Exception) { }
        }
    }

    override suspend fun doWork(): Result {
        if (Td.isPlay || !Td.prefs.autoUpdates.value) return Result.success()
        try { Updates.check(applicationContext, quiet = true) } catch (e: Exception) { }
        return Result.success()
    }
}
