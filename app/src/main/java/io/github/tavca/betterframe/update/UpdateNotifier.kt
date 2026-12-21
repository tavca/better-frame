package io.github.tavca.betterframe.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.settings.MenuActivity

object UpdateNotifier {
    private const val CHANNEL = "updates"
    private const val ID = 4201

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.notif_channel_updates), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun canNotify(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun openUpdates(context: Context, start: Boolean): PendingIntent =
        PendingIntent.getActivity(
            context, if (start) 2 else 1,
            Intent(context, MenuActivity::class.java)
                .putExtra(MenuActivity.EXTRA_ROUTE, "updates")
                .putExtra(MenuActivity.EXTRA_START_UPDATE, start)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun post(context: Context, builder: NotificationCompat.Builder) {
        if (!canNotify(context)) return
        ensureChannel(context)
        try {
            NotificationManagerCompat.from(context).notify(ID, builder.build())
        } catch (e: SecurityException) {
            // Permission revoked between the check and the call.
        }
    }

    private fun base(context: Context) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_system_update)
        .setAutoCancel(true)
        .setOnlyAlertOnce(true)

    fun showAvailable(context: Context, version: String) {
        val later = PendingIntent.getBroadcast(
            context, 3,
            Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION_LATER).putExtra(UpdateInstaller.EXTRA_VERSION, version),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        post(
            context, base(context)
                .setContentTitle(context.getString(R.string.notif_update_title))
                .setContentText(context.getString(R.string.notif_update_text, version))
                .setContentIntent(openUpdates(context, start = false))
                .addAction(0, context.getString(R.string.update_action), openUpdates(context, start = true))
                .addAction(0, context.getString(R.string.later), later)
        )
    }

    /** Android needs a tap before it installs: the notification opens its confirmation screen. */
    fun showConfirm(context: Context, version: String?, confirm: Intent) {
        val pi = PendingIntent.getActivity(
            context, 4, confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        post(
            context, base(context)
                .setContentTitle(context.getString(R.string.notif_confirm_title))
                .setContentText(context.getString(R.string.notif_confirm_text, version ?: ""))
                .setContentIntent(pi)
        )
    }

    fun showFailed(context: Context, message: String) {
        post(
            context, base(context)
                .setContentTitle(context.getString(R.string.update_failed_title))
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(openUpdates(context, start = false))
        )
    }

    fun cancel(context: Context) = NotificationManagerCompat.from(context).cancel(ID)
}
