package io.github.tavca.betterframe.robo

import android.Manifest
import android.content.pm.PackageManager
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
import io.github.tavca.betterframe.settings.MenuActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The standard edition has no accessibility service, which Play Protect would block, and does not offer the button. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class StandardEditionRoboTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Before
    fun init() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @Test
    fun hasNoAccessibilityService() {
        val services = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SERVICES).services.orEmpty()
        assertTrue("services are listed at all", services.isNotEmpty())
        assertFalse(services.any { it.permission == Manifest.permission.BIND_ACCESSIBILITY_SERVICE })
    }

    @Test
    fun doesNotOfferTheButton() {
        // Even if it was turned on in the back button edition before.
        runBlocking { app.settings.update { it.copy(navButton = true) } }
        fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        ActivityScenario.launch(MenuActivity::class.java).use {
            compose.waitUntil(5_000) { shown("Add album") }
            compose.onNodeWithContentDescription("Settings").performClick()
            compose.waitUntil(5_000) { shown("Playback") }
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Start-up"))
            compose.onNodeWithText("Start-up").performClick()
            compose.waitUntil(5_000) { shown("Use as home screen") }
            assertFalse(shown("Floating navigation button"))
            assertFalse(shown("Allow the navigation button"))
        }
    }
}
