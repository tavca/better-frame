package io.github.tavca.betterframe.nav

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import io.github.tavca.betterframe.BetterFrameApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Shows the floating Back/Home button over other apps, for frames without navigation buttons.
 * It is an accessibility service only because Android lets no other kind of app press Back in
 * another app. It asks for no events and no window content, so it cannot see what apps show.
 */
@SuppressLint("RtlHardcoded") // The button sits at a physical edge.
class NavButtonService : AccessibilityService(), NavButtonView.Listener {
    private val app get() = applicationContext as BetterFrameApp
    private val windows by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }
    private var scope: CoroutineScope? = null
    private var params: WindowManager.LayoutParams? = null
    private var position = NavButtonPosition(right = true, y = 0.5f)
    private var dragLeft = 0
    private var dragTop = 0

    /** The button, while it is on screen. */
    internal var view: NavButtonView? = null
        private set

    public override fun onServiceConnected() {
        scope?.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also {
            it.launch {
                combine(app.settings.settings, app.foreground) { s, foreground -> s.navButton && !foreground }
                    .distinctUntilChanged()
                    .collectLatest { visible ->
                        if (visible) {
                            // Going from one Better Frame screen to the next leaves a short gap.
                            delay(SHOW_DELAY_MS)
                            show()
                        } else hide()
                    }
            }
        }
    }

    private suspend fun show() {
        if (view != null) return
        val s = app.settings.current()
        position = NavButtonPosition(s.navButtonRight, s.navButtonY)
        val v = NavButtonView(this, position.right, this)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            windowType(),
            // Never takes the focus: keyboards and remotes keep working in the app below.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        )
        rest(p, v.size)
        // Some devices refuse such windows: then there is no button, but no crash either.
        if (runCatching { windows.addView(v, p) }.isSuccess) {
            view = v
            params = p
        }
    }

    private fun hide() {
        view?.let { v -> runCatching { windows.removeView(v) } }
        view = null
        params = null
    }

    private fun area(size: Int): NavButtonArea {
        val m = resources.displayMetrics
        return NavButtonArea(m.widthPixels, m.heightPixels, size, margin())
    }

    private fun margin() = (MARGIN_DP * resources.displayMetrics.density).toInt()

    /** At its edge: anchored there, so it unfolds towards the middle of the screen. */
    private fun rest(p: WindowManager.LayoutParams, size: Int) {
        p.gravity = Gravity.TOP or if (position.right) Gravity.RIGHT else Gravity.LEFT
        p.x = margin()
        p.y = area(size).top(position)
    }

    private inline fun move(change: (NavButtonView, WindowManager.LayoutParams) -> Unit) {
        val v = view ?: return
        val p = params ?: return
        change(v, p)
        runCatching { windows.updateViewLayout(v, p) }
    }

    override fun onBack() {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    override fun onHome() {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    override fun onDragStart() = move { v, p ->
        val area = area(v.size)
        dragLeft = area.left(position)
        dragTop = area.top(position)
        p.gravity = Gravity.TOP or Gravity.LEFT
        p.x = dragLeft
        p.y = dragTop
    }

    override fun onDrag(dx: Int, dy: Int) = move { v, p ->
        val area = area(v.size)
        p.x = area.clampLeft(dragLeft + dx)
        p.y = area.clampTop(dragTop + dy)
    }

    override fun onDragEnd() {
        move { v, p ->
            position = area(v.size).snap(p.x, p.y)
            v.setSide(position.right)
            rest(p, v.size)
        }
        val saved = position
        app.appScope.launch { app.settings.update { it.copy(navButtonRight = saved.right, navButtonY = saved.y) } }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        move { v, p -> rest(p, v.size) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        stop()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }

    private fun stop() {
        scope?.cancel()
        scope = null
        hide()
    }

    companion object {
        private const val MARGIN_DP = 8
        const val SHOW_DELAY_MS = 400L

        @Suppress("DEPRECATION") // Android 5.0 has no overlay type for accessibility services yet.
        private fun windowType() =
            if (Build.VERSION.SDK_INT >= 22) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE

        /** Whether the user has allowed the service in Android's accessibility settings. */
        fun isAllowed(context: Context): Boolean {
            val resolver = context.contentResolver
            if (Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) return false
            val own = ComponentName(context, NavButtonService::class.java)
            return Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':').any { ComponentName.unflattenFromString(it) == own }
        }
    }
}
