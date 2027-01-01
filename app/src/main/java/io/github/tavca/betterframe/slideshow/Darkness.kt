package io.github.tavca.betterframe.slideshow

import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import io.github.tavca.betterframe.data.AppSettings
import io.github.tavca.betterframe.data.NightMode
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar

/** A timer that is about to darken the screen. */
data class DarkCountdown(val night: Boolean, val remainingMs: Long, val totalMs: Long)

/**
 * The night schedule and the sleep timer, shared by the slideshow and websites: decides how dark the
 * screen is, and sets the cover, brightness and wake-up to match.
 */
class Darkness(
    private val activity: Activity,
    private val cover: View,
    /** The id of the website on screen (0 in the slideshow), so the morning wake-up reopens it. */
    private val siteId: () -> Long = { 0L },
    /** Called when the content should pause or carry on. */
    private val onStoppedChanged: (stopped: Boolean) -> Unit,
) {
    var settings = AppSettings()

    /** How dark it is now, or null while the content runs normally. */
    var look: NightMode? = null
        private set

    /** Set by a website's function: black until someone touches the screen or presses a key. */
    var forcedBlack = false
        set(value) {
            field = value
            evaluate()
        }

    /** Screen brightness chosen by a website (0 to 1), or null for the device's own. */
    var brightness: Float? = null
        set(value) {
            field = value
            apply()
        }

    var keepScreenOn = true
        set(value) {
            field = value
            apply()
        }

    val stopped: Boolean get() = look != null && look != NightMode.DIM

    private var inNight = false

    /** When someone last touched the screen, pressed a key or woke it (elapsedRealtime). */
    private var lastInput = SystemClock.elapsedRealtime()

    /** During the night, any key or touch brings the content back for half an hour. */
    private var nightSnoozeUntil = 0L

    private val poke = Channel<Unit>(Channel.CONFLATED)

    /** Someone is there: the sleep timer starts again. */
    fun input() {
        lastInput = SystemClock.elapsedRealtime()
        poke.trySend(Unit)
    }

    /** A key or touch while dark. */
    fun wake() {
        lastInput = SystemClock.elapsedRealtime()
        // Not when only the sleep timer was up: a night starting soon should still begin on time.
        if (inNight) nightSnoozeUntil = System.currentTimeMillis() + SNOOZE_MS
        forcedBlack = false
        poke.trySend(Unit)
    }

    /** Runs after anything that may change the answer. */
    fun evaluate() {
        val s = settings
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val nowInNight = s.nightEnabled && NightSchedule.isNight(nowMin, s.nightStartMinutes, s.nightEndMinutes)
        if (inNight && !nowInNight) lastInput = SystemClock.elapsedRealtime() // the morning also ends the timer's sleep
        inNight = nowInNight
        val night = s.nightMode.takeIf { inNight && System.currentTimeMillis() >= nightSnoozeUntil }
        val timer = s.timerAction.look.takeIf {
            s.timerMinutes > 0 && SystemClock.elapsedRealtime() - lastInput >= s.timerMinutes * 60_000L
        }
        val wanted = listOfNotNull(night, timer, NightMode.BLACK.takeIf { forcedBlack }).maxOrNull()

        if (wanted == NightMode.SLEEP && s.nightEnabled) {
            val wakeAt = System.currentTimeMillis() + NightSchedule.minutesUntil(nowMin, s.nightEndMinutes) * 60_000L -
                cal.get(Calendar.SECOND) * 1000L
            WakeReceiver.schedule(activity, wakeAt, siteId())
        } else if (look == NightMode.SLEEP) {
            WakeReceiver.cancel(activity)
        }
        if (wanted == look) return

        val wasStopped = stopped
        look = wanted
        apply()
        if (stopped != wasStopped) onStoppedChanged(stopped)
    }

    /** The timer to show a warning for, if one is about to darken the screen. */
    fun countdown(): DarkCountdown? {
        if (look != null) return null
        val s = settings
        val sleep = if (s.timerMinutes > 0) {
            val total = s.timerMinutes * 60_000L
            val left = total - (SystemClock.elapsedRealtime() - lastInput)
            DarkCountdown(false, left, SLEEP_WARNING_MS).takeIf { left in 1..SLEEP_WARNING_MS }
        } else null
        val night = if (inNight) {
            val left = nightSnoozeUntil - System.currentTimeMillis()
            DarkCountdown(true, left, NIGHT_WARNING_MS).takeIf { left in 1..NIGHT_WARNING_MS }
        } else null
        return listOfNotNull(sleep, night).minByOrNull { it.remainingMs }
    }

    /** Keeps the screen up to date, and reports the warning countdown, until cancelled. */
    suspend fun run(onCountdown: (DarkCountdown?) -> Unit) {
        while (true) {
            evaluate()
            val countdown = countdown()
            onCountdown(countdown)
            val wait = if (countdown != null) STEP_MS else nextCheckIn()
            withTimeoutOrNull(wait) { poke.receive() }
        }
    }

    /** Until the next full minute, or sooner when a warning has to appear before then. */
    private fun nextCheckIn(): Long {
        val cal = Calendar.getInstance()
        var wait = 60_000L - (cal.get(Calendar.SECOND) * 1000L + cal.get(Calendar.MILLISECOND)) + 50
        val s = settings
        if (look == null && s.timerMinutes > 0) {
            val left = s.timerMinutes * 60_000L - (SystemClock.elapsedRealtime() - lastInput)
            if (left > SLEEP_WARNING_MS) wait = minOf(wait, left - SLEEP_WARNING_MS) else if (left > 0) wait = minOf(wait, left)
        }
        if (inNight) {
            val left = nightSnoozeUntil - System.currentTimeMillis()
            if (left > NIGHT_WARNING_MS) wait = minOf(wait, left - NIGHT_WARNING_MS) else if (left > 0) wait = minOf(wait, left)
        }
        return wait.coerceAtLeast(STEP_MS)
    }

    private fun apply() {
        val now = look
        cover.visibility = if (now == null) View.GONE else View.VISIBLE
        cover.alpha = if (now == NightMode.DIM) 0.8f else 1f
        activity.window.attributes = activity.window.attributes.apply {
            screenBrightness = when (now) {
                null -> brightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                NightMode.DIM -> 0.01f
                NightMode.BLACK, NightMode.SLEEP -> 0f
            }
        }
        val on = keepScreenOn && now != NightMode.SLEEP
        if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    companion object {
        private const val SNOOZE_MS = 30 * 60_000L
        const val SLEEP_WARNING_MS = 60_000L
        const val NIGHT_WARNING_MS = 30_000L
        private const val STEP_MS = 250L
    }
}
