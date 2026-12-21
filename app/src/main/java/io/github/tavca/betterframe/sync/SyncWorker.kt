package io.github.tavca.betterframe.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.AppSettings
import java.util.concurrent.TimeUnit

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as BetterFrameApp
        val albumId = inputData.getLong(KEY_ALBUM, 0)
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        return try {
            if (albumId == 0L) app.sync.syncAll() else app.sync.sync(albumId, manual)
            Result.success()
        } catch (e: Exception) {
            // The album keeps its error message; periodic work tries again at the next interval.
            if (runAttemptCount < 2 && e is java.io.IOException) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_ALBUM = "album"
        const val KEY_MANUAL = "manual"
    }
}

object SyncScheduler {
    private fun constraints(album: AlbumEntity, settings: AppSettings) = Constraints.Builder()
        .setRequiredNetworkType(
            when {
                album.type == AlbumType.LOCAL -> NetworkType.NOT_REQUIRED
                settings.wifiOnly -> NetworkType.UNMETERED
                else -> NetworkType.CONNECTED
            }
        )
        .setRequiresStorageNotLow(true)
        .build()

    fun schedule(context: Context, album: AlbumEntity, settings: AppSettings) {
        val wm = WorkManager.getInstance(context)
        if (album.type == AlbumType.META || album.syncIntervalHours <= 0) {
            wm.cancelUniqueWork(periodicName(album.id))
            return
        }
        val request = PeriodicWorkRequestBuilder<SyncWorker>(album.syncIntervalHours.toLong(), TimeUnit.HOURS)
            .setConstraints(constraints(album, settings))
            .setInputData(workDataOf(SyncWorker.KEY_ALBUM to album.id))
            .setInitialDelay(album.syncIntervalHours.toLong(), TimeUnit.HOURS)
            .build()
        wm.enqueueUniquePeriodicWork(periodicName(album.id), ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun syncNow(context: Context, album: AlbumEntity, settings: AppSettings, manual: Boolean = true) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints(album, settings))
            .setInputData(workDataOf(SyncWorker.KEY_ALBUM to album.id, SyncWorker.KEY_MANUAL to manual))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("sync-now-${album.id}", ExistingWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context, albumId: Long) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(periodicName(albumId))
        wm.cancelUniqueWork("sync-now-$albumId")
    }

    private fun periodicName(id: Long) = "sync-$id"
}
