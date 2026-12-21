package io.github.tavca.betterframe.robo

import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.slideshow.WakeReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** "Exit Better Frame" in settings, for frames without Back or Home buttons. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class ExitRoboTest {
    @get:Rule
    val compose = createAndroidComposeRule<MenuActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Before
    fun init() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun openExitDialog(shotName: String? = null) {
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Playback").fetchSemanticsNodes().isNotEmpty() }
        // The last row of a lazy list: scroll the list until it is there.
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Exit Better Frame"))
        if (shotName != null) {
            compose.waitForIdle()
            compose.activityRule.scenario.onActivity { screenshot(it.window.decorView, shotName) }
        }
        compose.onNodeWithText("Exit Better Frame").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Exit Better Frame?").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun exitClosesTheAppAndCancelsTheWakeUp() {
        WakeReceiver.schedule(app, System.currentTimeMillis() + 3_600_000)
        val alarms = shadowOf(app.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
        assertTrue(alarms.scheduledAlarms.isNotEmpty())

        openExitDialog("settings-exit-row")
        compose.onNodeWithText("The slideshow stops until you open Better Frame again.").assertExists()
        compose.waitForIdle()
        ShadowDialog.getLatestDialog()?.window?.decorView?.let { screenshot(it, "settings-exit-dialog") }

        compose.onNodeWithText("Exit").performClick()
        compose.waitForIdle()
        compose.activityRule.scenario.onActivity { assertTrue(it.isFinishing) }
        assertTrue(alarms.scheduledAlarms.isEmpty())
        // Not the home screen: nothing else is opened.
        compose.activityRule.scenario.onActivity { assertNull(shadowOf(it).nextStartedActivity) }
    }

    @Test
    fun cancelKeepsTheApp() {
        openExitDialog()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        compose.activityRule.scenario.onActivity { assertTrue(!it.isFinishing) }
    }

    @Test
    fun asHomeScreenItHandsOverToTheOtherLauncher() {
        app.packageManager.setComponentEnabledSetting(
            ComponentName(app, "io.github.tavca.betterframe.HomeAlias"), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP,
        )
        val launcher = ComponentName("com.example.launcher", "com.example.launcher.Home")
        val spm = shadowOf(app.packageManager)
        spm.addActivityIfNotPresent(launcher)
        spm.addIntentFilterForActivity(launcher, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT) })

        openExitDialog()
        compose.onNodeWithText("the device's other home screen app opens", substring = true).assertExists()
        compose.onNodeWithText("Exit").performClick()
        compose.waitForIdle()
        compose.activityRule.scenario.onActivity {
            assertTrue(it.isFinishing)
            assertEquals(launcher, shadowOf(it).nextStartedActivity.component)
        }
    }

    @Test
    fun asTheOnlyHomeScreenItExplains() {
        app.packageManager.setComponentEnabledSetting(
            ComponentName(app, "io.github.tavca.betterframe.HomeAlias"), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP,
        )
        openExitDialog()
        compose.onNodeWithText("first turn off \"Use as home screen\" in Start-up", substring = true).assertExists()
    }
}

