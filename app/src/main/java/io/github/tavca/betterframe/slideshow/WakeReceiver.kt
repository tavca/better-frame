package io.github.tavca.betterframe.slideshow

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import io.github.tavca.betterframe.boot.BootReceiver
import io.github.tavca.betterframe.web.WebsiteActivity

/** Wakes the screen and reopens the slideshow or website at the end of the night ("Screen off" mode). */
class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val lock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "betterframe:wake",
        )
        lock.acquire(10_000)
        if (BootReceiver.canStartFromBackground(context)) {
            val site = intent.getLongExtra(WebsiteActivity.EXTRA_SITE, 0L)
            val target = if (site != 0L) WebsiteActivity.intent(context, site) else Intent(context, SlideshowActivity::class.java)
            context.startActivity(
                target
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(SlideshowActivity.EXTRA_WAKE, true)
            )
        }
    }

    companion object {
        fun schedule(context: Context, atMillis: Long, siteId: Long = 0) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = pendingIntent(context, siteId)
            if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            else am.set(AlarmManager.RTC_WAKEUP, atMillis, pi)
        }

        fun cancel(context: Context) {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pendingIntent(context))
        }

        private fun pendingIntent(context: Context, siteId: Long = 0): PendingIntent {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            return PendingIntent.getBroadcast(context, 1, Intent(context, WakeReceiver::class.java).putExtra(WebsiteActivity.EXTRA_SITE, siteId), flags)
        }
    }
}
