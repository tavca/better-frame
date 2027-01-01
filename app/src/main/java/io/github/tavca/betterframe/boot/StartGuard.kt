package io.github.tavca.betterframe.boot

import android.content.Context
import kotlin.math.abs

/**
 * The safety exit that cannot be turned off. It counts the times a slideshow or website was about to
 * start by itself (after a boot, a cold start or a crash). The fourth one within half an hour does not
 * start it: the overview opens instead. So a page that traps the device is left by restarting a few
 * times.
 *
 * The count clears when someone opens something by hand, and after content has run for half an hour.
 * The second also covers frames whose clock starts at the same time after every boot.
 */
class StartGuard(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    private val prefs = context.getSharedPreferences("start_guard", Context.MODE_PRIVATE)

    /** The answer for this process: one start counts once, however often it is asked. */
    @Volatile
    private var decision: Boolean? = null

    /** True once the safety exit has tripped: nothing starts by itself. */
    val blocked: Boolean get() = decision == false

    /** Records an automatic start, and says whether it may go ahead. */
    @Synchronized
    fun autoStart(): Boolean = decision ?: record().also { decision = it }

    /** A start that is expected (an update, the end of the night) and does not count. */
    @Synchronized
    fun expectedStart() {
        if (decision == null) decision = true
    }

    /** Someone chose something to play. */
    @Synchronized
    fun userStarted() {
        clear()
        decision = true
    }

    /** The content died and wants to start again; counts like a restart. */
    @Synchronized
    fun crashed(): Boolean = record().also { decision = it }

    fun clear() {
        prefs.edit().remove(KEY).commit()
    }

    private fun record(): Boolean {
        val time = now()
        val recent = prefs.getString(KEY, "").orEmpty().split(',').mapNotNull(String::toLongOrNull)
            .filter { abs(time - it) < WINDOW_MS }
        val all = (recent + time).takeLast(LIMIT)
        // commit, not apply: the next restart may come before anything is written in the background.
        prefs.edit().putString(KEY, all.joinToString(",")).commit()
        return all.size < LIMIT
    }

    companion object {
        const val LIMIT = 4
        const val WINDOW_MS = 30 * 60_000L
        private const val KEY = "starts"
    }
}
