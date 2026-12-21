package io.github.tavca.betterframe.robo

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.provider.Settings
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.settings.loadApps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

private fun turnOnHomeMode() = app.packageManager.setComponentEnabledSetting(
    ComponentName(app, "io.github.tavca.betterframe.HomeAlias"), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP,
)

/** Installs a fake app with one activity that has the given launcher categories. */
private fun install(pkg: String, label: String, color: Int, vararg categories: String, settings: Boolean = false) {
    val component = ComponentName(pkg, "$pkg.Main")
    val info = ApplicationInfo().apply {
        packageName = pkg
        name = label
        nonLocalizedLabel = label
        flags = if (settings) ApplicationInfo.FLAG_SYSTEM else 0
    }
    val spm = shadowOf(app.packageManager)
    spm.installPackage(PackageInfo().apply { packageName = pkg; applicationInfo = info })
    spm.addOrUpdateActivity(ActivityInfo().apply {
        packageName = pkg
        name = component.className
        nonLocalizedLabel = label
        applicationInfo = info
        exported = true
    })
    categories.forEach { c -> spm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(c) }) }
    if (settings) spm.addIntentFilterForActivity(component, IntentFilter(Settings.ACTION_SETTINGS).apply { addCategory(Intent.CATEGORY_DEFAULT) })
    spm.addActivityIcon(component, ColorDrawable(color))
}

private fun installApps() {
    install("com.example.weather", "Weather", 0xFF3F8AE0.toInt(), Intent.CATEGORY_LAUNCHER)
    install("com.example.cafe", "Café Finder", 0xFF9C6B3F.toInt(), Intent.CATEGORY_LAUNCHER)
    install("com.example.browser", "browser", 0xFFE0703F.toInt(), Intent.CATEGORY_LAUNCHER)
    install("com.example.both", "Music", 0xFF8E4FD0.toInt(), Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)
    install("com.example.tv", "TV Player", 0xFF2FA36B.toInt(), Intent.CATEGORY_LEANBACK_LAUNCHER)
    install("com.example.settings", "Settings", 0xFF6B7480.toInt(), Intent.CATEGORY_LAUNCHER, settings = true)
}

private val sorted = listOf("Settings", "browser", "Café Finder", "Music", "TV Player", "Weather")

private fun ComposeTestRule.waitForText(text: String) =
    waitUntil(5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeTestRule.settle() = repeat(10) { Thread.sleep(50); waitForIdle() }

/** The app list, for devices with Better Frame as the home screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class AppsRoboTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun init() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        installApps()
    }

    private fun inApps(block: (ActivityScenario<MenuActivity>) -> Unit) {
        turnOnHomeMode()
        ActivityScenario.launch(MenuActivity::class.java).use { sc ->
            compose.waitForText("Add album")
            compose.onNodeWithContentDescription("Apps").performClick()
            compose.waitForText("Weather")
            block(sc)
        }
    }

    @Test
    fun noButtonWhenNotTheHomeScreen() {
        ActivityScenario.launch(MenuActivity::class.java).use {
            compose.waitForText("Add album")
            assertTrue(compose.onAllNodesWithContentDescription("Apps").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun buttonInTheOverviewOfTheHomeScreen() {
        turnOnHomeMode()
        ActivityScenario.launch(MenuActivity::class.java).use { sc ->
            compose.waitForText("Add album")
            compose.onNodeWithContentDescription("Apps").assertExists()
            compose.settle()
            sc.onActivity { screenshot(it.window.decorView, "overview-home-mode") }
        }
    }

    @Test
    fun settingsComeFirstThenAppsByName() {
        // Each app once, without Better Frame itself; on a TV too.
        val context: Context = app
        assertEquals(sorted, loadApps(context, tv = false).map { it.label })
        assertEquals(sorted, loadApps(context, tv = true).map { it.label })
        inApps { sc ->
            compose.settle()
            sc.onActivity { screenshot(it.window.decorView, "apps") }
            val tops = sorted.map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
            assertEquals(tops.sorted(), tops)
        }
    }

    @Test
    fun searchIgnoresCaseAndAccents() = inApps { sc ->
        compose.onNode(hasSetTextAction()).performTextInput("CAFE")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Weather").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Café Finder").assertExists()
        compose.settle()
        sc.onActivity { screenshot(it.window.decorView, "apps-search") }

        compose.onNode(hasSetTextAction()).performTextInput("xyz")
        compose.waitForText("No apps found")
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.waitForText("Weather")
        compose.onNodeWithText("Settings").assertExists()
    }

    @Test
    fun opensAppsAndSettings() = inApps { sc ->
        compose.onNodeWithText("Weather").performClick()
        compose.waitForIdle()
        sc.onActivity { assertEquals(ComponentName("com.example.weather", "com.example.weather.Main"), shadowOf(it).nextStartedActivity.component) }
        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle()
        sc.onActivity { assertEquals(Settings.ACTION_SETTINGS, shadowOf(it).nextStartedActivity.action) }
    }

    @Test
    fun anAppThatIsGoneShowsAMessage() = inApps {
        shadowOf(app.packageManager).removePackage("com.example.weather")
        shadowOf(app).checkActivities(true)
        compose.onNodeWithText("Weather").performClick()
        compose.waitForIdle()
        assertEquals("Could not open Weather", ShadowToast.getTextOfLatestToast())
        compose.onNodeWithText("Music").assertExists()
    }
}

/** The app list on a TV, with a remote. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class AppsTvRoboTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @OptIn(ExperimentalTestApi::class)
    private fun press(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }

    private fun hasFocus(matcher: SemanticsMatcher) =
        compose.onAllNodes(isFocused() and (matcher or hasAnyDescendant(matcher))).fetchSemanticsNodes().isNotEmpty()

    private fun waitForFocus(matcher: SemanticsMatcher) =
        compose.waitUntil(5_000) { hasFocus(matcher) }

    @Test
    fun settingsHasFocusAndSearchIsAbove() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        installApps()
        turnOnHomeMode()
        ActivityScenario.launch(MenuActivity::class.java).use { sc ->
            waitForFocus(hasText("Add album"))
            press(Key.DirectionUp)
            repeat(3) {
                if (!hasFocus(hasContentDescription("Apps"))) press(Key.DirectionLeft)
            }
            waitForFocus(hasContentDescription("Apps"))
            press(Key.DirectionCenter)
            waitForFocus(hasText("Settings"))
            compose.settle()
            sc.onActivity { screenshot(it.window.decorView, "apps-tv") }
            press(Key.DirectionUp)
            waitForFocus(hasSetTextAction())
            press(Key.DirectionDown)
            waitForFocus(hasText("Settings"))
        }
    }
}
