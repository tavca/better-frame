package io.github.tavca.betterframe.update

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
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.BuildConfig
import io.github.tavca.betterframe.data.AppSettings
import io.github.tavca.betterframe.data.UpdateMode
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** The daily check. In automatic mode it also downloads, and leaves the install for the night. */
class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as BetterFrameApp
        val mode = app.settings.current().updateMode
        if (!BuildConfig.SELF_UPDATE || mode == UpdateMode.OFF) return Result.success()
        val update = try {
            app.updater.check()
        } catch (e: UpdateException) {
            return if (runAttemptCount < 2) Result.retry() else Result.success()
        } ?: return Result.success()
        when (mode) {
            UpdateMode.NOTIFY -> {
                if (app.updater.current().notifiedVersion != update.version) {
                    UpdateNotifier.showAvailable(app, update.version)
                    app.updater.markNotified(update.version)
                }
            }
            UpdateMode.AUTO -> {
                try {
                    app.updater.download()
                } catch (e: UpdateException) {
                    return if (runAttemptCount < 2) Result.retry() else Result.success()
                }
                UpdateScheduler.scheduleInstall(app)
            }
            UpdateMode.OFF -> Unit
        }
        return Result.success()
    }
}

/** Installs a downloaded update (automatic mode), then the slideshow comes back. */
class UpdateInstallWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as BetterFrameApp
        if (!BuildConfig.SELF_UPDATE || app.settings.current().updateMode != UpdateMode.AUTO) return Result.success()
        val record = app.updater.current()
        if (record.available == null) return Result.success()
        val file = record.downloadedPath?.let { java.io.File(it) }?.takeIf { it.isFile } ?: return Result.success()
        // The error is kept in the updater's state; the next daily check tries again.
        runCatching { app.updater.install(file, interactive = false) }
        return Result.success()
    }
}

object UpdateScheduler {
    private const val CHECK = "update-check"
    private const val INSTALL = "update-install"
    /** Automatic installs happen at this hour, when nobody looks at the frame. */
    const val INSTALL_HOUR = 3

    fun schedule(context: Context, settings: AppSettings) {
        val wm = WorkManager.getInstance(context)
        if (!BuildConfig.SELF_UPDATE || settings.updateMode == UpdateMode.OFF) {
            wm.cancelUniqueWork(CHECK)
            wm.cancelUniqueWork(INSTALL)
            return
        }
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(24, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true)
                    .build()
            )
            .setInitialDelay(1, TimeUnit.HOURS)
            .build()
        wm.enqueueUniquePeriodicWork(CHECK, ExistingPeriodicWorkPolicy.UPDATE, request)
        if (settings.updateMode != UpdateMode.AUTO) wm.cancelUniqueWork(INSTALL)
    }

    fun scheduleInstall(context: Context, now: Long = System.currentTimeMillis()) {
        val request = OneTimeWorkRequestBuilder<UpdateInstallWorker>()
            .setInitialDelay(delayUntilHour(now, INSTALL_HOUR), TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(INSTALL, ExistingWorkPolicy.KEEP, request)
    }

    /** Milliseconds from [now] to the next [hour]:00 local time. */
    fun delayUntilHour(now: Long, hour: Int): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis - now
    }
}
