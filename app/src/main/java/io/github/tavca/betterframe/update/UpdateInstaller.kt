package io.github.tavca.betterframe.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

/** Installs an APK over this app with Android's PackageInstaller (API 21+, no file sharing needed). */
object UpdateInstaller {
    const val EXTRA_INTERACTIVE = "interactive"
    const val EXTRA_VERSION = "version"

    fun install(context: Context, apk: File, interactive: Boolean, version: String? = null) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 26) setInstallReason(PackageManager.INSTALL_REASON_USER)
            // Android 12+: an app may update itself without asking.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val result = Intent(context, UpdateReceiver::class.java)
                    .setAction(UpdateReceiver.ACTION_INSTALL_RESULT)
                    .putExtra(EXTRA_INTERACTIVE, interactive)
                    .putExtra(EXTRA_VERSION, version)
                // Mutable: the installer adds the status to this intent.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}
