package io.github.tavca.betterframe.robo

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.nav.NavButtonService
import io.github.tavca.betterframe.nav.NavButtonView
import io.github.tavca.betterframe.settings.MenuActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

private fun allowService() {
    Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        "com.example/.Other:io.github.tavca.betterframe/.nav.NavButtonService")
    Settings.Secure.putInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
}

/** The floating Back/Home button over other apps. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21, 23, 34], qualifiers = "w1280dp-h800dp-land-mdpi")
class NavButtonRoboTest {
    private lateinit var controller: ServiceController<NavButtonService>
    private val service get() = controller.get()

    @Before
    fun init() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        controller = Robolectric.buildService(NavButtonService::class.java).create()
    }

    private fun turnOn() = runBlocking { app.settings.update { it.copy(navButton = true) } }

    private fun waitForButton(): NavButtonView {
        waitUntil { advanceClock(100); service.view != null }
        return service.view!!.also(::layout)
    }

    private fun layout(v: View) {
        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        v.measure(spec, spec)
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
    }

    private fun NavButtonView.child(label: String): View =
        (0 until childCount).map(::getChildAt).first { it.contentDescription == label }

    private fun params() = service.view!!.layoutParams as WindowManager.LayoutParams

    private fun touch(v: View, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(0, 0, action, x, y, 0)
        v.dispatchTouchEvent(e)
        e.recycle()
    }

    @Test
    fun onlyShownWhenTurnedOn() {
        service.onServiceConnected()
        repeat(10) { advanceClock(200); Thread.sleep(20) }
        assertNull(service.view)

        turnOn()
        waitForButton()
        runBlocking { app.settings.update { it.copy(navButton = false) } }
        waitUntil { service.view == null }
    }

    @Test
    fun pressesBackAndHome() {
        turnOn()
        service.onServiceConnected()
        val v = waitForButton()
        assertFalse(v.unfolded)
        assertEquals(View.GONE, v.child("Back").visibility)
        shot(v, "nav-button-folded")

        v.child("Navigation buttons").performClick()
        assertTrue(v.unfolded)
        shot(v, "nav-button-unfolded")

        v.child("Back").performClick()
        assertTrue("stays open for another Back", v.unfolded)
        v.child("Home").performClick()
        assertFalse(v.unfolded)
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_BACK, AccessibilityService.GLOBAL_ACTION_HOME),
            shadowOf(service).globalActionsPerformed)
    }

    @Test
    fun foldsByItselfAndOnATouchElsewhere() {
        turnOn()
        service.onServiceConnected()
        val v = waitForButton()
        v.setUnfolded(true)
        advanceClock(NavButtonView.FOLD_AFTER_MS - 500)
        assertTrue(v.unfolded)
        advanceClock(1_000)
        assertFalse(v.unfolded)

        v.setUnfolded(true)
        touch(v, MotionEvent.ACTION_OUTSIDE, 0f, 0f)
        assertFalse(v.unfolded)
    }

    @Test
    fun dragsToTheOtherSideAndRemembersIt() {
        turnOn()
        service.onServiceConnected()
        val v = waitForButton()
        assertEquals(Gravity.TOP or Gravity.RIGHT, params().gravity)

        val dot = v.child("Navigation buttons")
        touch(dot, MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(dot, MotionEvent.ACTION_MOVE, -980f, -2000f)
        touch(dot, MotionEvent.ACTION_UP, -980f, -2000f)
        assertFalse("a drag is no tap", v.unfolded)
        assertEquals(Gravity.TOP or Gravity.LEFT, params().gravity)
        assertEquals(8, params().y)
        assertEquals("the dot stays at the edge", 0, v.indexOfChild(dot))
        waitUntil { runBlocking { app.settings.current() }.let { !it.navButtonRight && it.navButtonY == 0f } }
    }

    @Test
    fun tapOnTheDotUnfolds() {
        turnOn()
        service.onServiceConnected()
        val v = waitForButton()
        val dot = v.child("Navigation buttons")
        touch(dot, MotionEvent.ACTION_DOWN, 20f, 20f)
        touch(dot, MotionEvent.ACTION_UP, 21f, 20f)
        assertTrue(v.unfolded)
    }

    @Test
    fun hiddenWhileBetterFrameIsOpen() {
        turnOn()
        service.onServiceConnected()
        waitForButton()
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup()
        waitUntil { service.view == null }
        activity.pause()
        waitForButton()
        activity.close()
    }

    @Test
    fun goneWithTheService() {
        turnOn()
        service.onServiceConnected()
        waitForButton()
        controller.destroy()
        assertNull(service.view)
    }

    /** The button at its place over a stand-in for another app, light on the left and dark on the right. */
    private fun shot(v: NavButtonView, name: String) {
        if (android.os.Build.VERSION.SDK_INT < 34) return
        layout(v)
        val bmp = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFFF2F2F7.toInt())
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFF3B5B8C.toInt()
        c.drawRect(0f, 0f, 1280f, 72f, p)
        p.color = Color.WHITE
        p.textSize = 28f
        c.drawText("Another app", 32f, 46f, p)
        for (i in 0 until 7) {
            p.color = Color.WHITE
            c.drawRoundRect(24f, 96f + i * 100, 1256f, 180f + i * 100, 12f, 12f, p)
            p.color = 0xFF44474E.toInt()
            p.textSize = 22f
            c.drawText("List entry ${i + 1}", 56f, 146f + i * 100, p)
        }
        c.saveLayerAlpha(null, (v.alpha * 255).toInt())
        c.translate(1280f - params().x - v.width, params().y.toFloat())
        v.draw(c)
        c.restore()
        saveScreenshot(bmp, name)
    }
}

/** The switch in Settings › Start-up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class NavButtonSettingsRoboTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun init() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun inStartup(block: (ActivityScenario<MenuActivity>) -> Unit) {
        ActivityScenario.launch(MenuActivity::class.java).use { sc ->
            compose.waitUntil(5_000) { shown("Add album") }
            compose.onNodeWithContentDescription("Settings").performClick()
            compose.waitUntil(5_000) { shown("Playback") }
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Start-up"))
            compose.onNodeWithText("Start-up").performClick()
            compose.waitUntil(5_000) { shown("Floating navigation button") }
            block(sc)
        }
    }

    @Test
    fun asksForThePermission() = inStartup { sc ->
        assertFalse(shown("Allow the navigation button"))
        compose.onNodeWithText("Floating navigation button").performClick()
        compose.waitUntil(5_000) { shown("Allow the navigation button") }
        assertTrue(runBlocking { app.settings.current() }.navButton)
        repeat(10) { Thread.sleep(50); compose.waitForIdle() }
        sc.onActivity { screenshot(it.window.decorView, "settings-nav-button") }

        compose.onNodeWithText("Allow the navigation button").performClick()
        compose.waitForIdle()
        sc.onActivity { assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, shadowOf(it).nextStartedActivity.action) }
    }

    @Test
    fun noPermissionRowOnceAllowed() {
        allowService()
        runBlocking { app.settings.update { it.copy(navButton = true) } }
        inStartup { assertFalse(shown("Allow the navigation button")) }
    }
}
