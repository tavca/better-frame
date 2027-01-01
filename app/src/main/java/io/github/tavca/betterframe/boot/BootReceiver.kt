package io.github.tavca.betterframe.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.slideshow.SlideshowActivity
import kotlinx.coroutines.launch

/**
 * Starts the slideshow or website after the device boots, if enabled. On Android 10+ an app may only
 * start an activity from the background when it holds "Display over other apps".
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as BetterFrameApp
        val pending = goAsync()
        app.appScope.launch {
            try {
                app.rescheduleAll()
                val boot = intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
                // After a self-update, reopen what was on screen before.
                val relaunch = if (boot) null else app.updater.current().relaunch?.also { app.updater.setRelaunch(null) }
                // An update that reopens the app is expected; a boot counts towards the safety exit.
                if (relaunch != null) app.startGuard.expectedStart()
                val autoStart = boot && app.settings.current().startOnBoot && canStartFromBackground(context)
                val allowed = !autoStart || app.startGuard.autoStart()
                val target = when {
                    relaunch == "menu" -> MenuActivity::class.java
                    relaunch == "slideshow" -> SlideshowActivity::class.java
                    autoStart -> if (allowed) SlideshowActivity::class.java else MenuActivity::class.java
                    else -> null
                }
                if (target != null && canStartFromBackground(context)) {
                    context.startActivity(Intent(context, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        fun canStartFromBackground(context: Context): Boolean =
            Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(context)
    }
}
