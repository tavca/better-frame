package io.github.tavca.betterframe.util

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.tavca.betterframe.BetterFrameApp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The base of every screen: with kiosk mode on, Better Frame is pinned to the screen, so Home, Recents
 * and the notifications are blocked. It uses Android's screen pinning, which asks before it pins.
 *
 * A pinned app cannot open other apps, so the pin is released whenever Better Frame itself does that,
 * and set again once one of its screens is back.
 */
open class KioskActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as BetterFrameApp
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                app.settings.settings.map { it.kiosk }.distinctUntilChanged().collect { if (it) pin() else releaseKiosk() }
            }
        }
    }

    private val pinState: Boolean
        get() {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            return if (Build.VERSION.SDK_INT >= 23) am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
            else @Suppress("DEPRECATION") am.isInLockTaskMode
        }

    private fun pin() {
        // Some devices have no screen pinning: then there is none, but no crash either.
        if (!pinState) runCatching { startLockTask() }
    }

    fun releaseKiosk() {
        if (pinState) runCatching { stopLockTask() }
    }

    // Every way of opening something ends up here.
    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (intent.component?.packageName != packageName) releaseKiosk()
        super.startActivityForResult(intent, requestCode, options)
    }
}
