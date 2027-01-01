package io.github.tavca.betterframe.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.R
import kotlinx.coroutines.launch

/** Gets the installer's result, and the "Later" button of the update notification. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as BetterFrameApp
        when (intent.action) {
            ACTION_INSTALL_RESULT -> onInstallResult(app, intent)
            ACTION_LATER -> {
                val version = intent.getStringExtra(UpdateInstaller.EXTRA_VERSION) ?: return
                UpdateNotifier.cancel(context)
                val pending = goAsync()
                app.appScope.launch {
                    try { app.updater.dismiss(version) } finally { pending.finish() }
                }
            }
        }
    }

    private fun onInstallResult(app: BetterFrameApp, intent: Intent) {
        val interactive = intent.getBooleanExtra(UpdateInstaller.EXTRA_INTERACTIVE, false)
        val version = intent.getStringExtra(UpdateInstaller.EXTRA_VERSION)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                } ?: return app.updater.onInstallResult(R.string.update_error_install, "no confirmation")
                app.updater.onInstallWaitingForUser()
                // Ask right away only when someone is using the app; a frame at night gets a notification.
                val shown = interactive && app.isInForeground() &&
                    // From the screen itself, which gives up its kiosk pin for it.
                    runCatching { (app.resumedActivity ?: app).startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                if (!shown) UpdateNotifier.showConfirm(app, version, confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> app.updater.onInstallResult(null)
            PackageInstaller.STATUS_FAILURE_ABORTED -> app.updater.onInstallResult(R.string.update_install_cancelled)
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
                app.updater.onInstallResult(R.string.update_error_install, message)
                if (!app.isInForeground()) UpdateNotifier.showFailed(app, app.getString(R.string.update_error_install, message))
            }
        }
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "io.github.tavca.betterframe.update.INSTALL_RESULT"
        const val ACTION_LATER = "io.github.tavca.betterframe.update.LATER"
    }
}
