package io.github.tavca.betterframe.robo

import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.AppSettings
import io.github.tavca.betterframe.data.SiteEntity
import io.github.tavca.betterframe.data.SiteKind
import io.github.tavca.betterframe.data.settings
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.settings.RETURN_RING
import io.github.tavca.betterframe.settings.webAddress
import io.github.tavca.betterframe.slideshow.SlideshowActivity
import io.github.tavca.betterframe.util.PinLock
import io.github.tavca.betterframe.web.WebsiteActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The menu: websites in the library, the PIN lock and returning automatically. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class LockRoboTest {
    @get:Rule
    val compose = createAndroidComposeRule<MenuActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Before
    fun init() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun waitForText(text: String, substring: Boolean = false) {
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            throw AssertionError("\"$text\" not found. Screen:\n" + compose.onRoot(useUnmergedTree = true).printToString(), e)
        }
    }

    /**
     * Lets time pass for the menu's timers: they wait on the compose clock and measure with the
     * system's, so both have to move together.
     */
    private fun elapse(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(left, 500L)
            advanceClock(step)
            compose.mainClock.advanceTimeBy(step)
            left -= step
        }
        compose.waitForIdle()
    }

    private fun gone(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()

    private fun shot(name: String) {
        repeat(5) { Thread.sleep(40); compose.waitForIdle() }
        compose.activityRule.scenario.onActivity { screenshot(it.window.decorView, name) }
    }

    private fun set(change: (AppSettings) -> AppSettings) = runBlocking { app.settings.update(change) }

    private fun addSite(current: Boolean = true) = runBlocking {
        val id = app.db.sites().insert(SiteEntity(name = "Calendar", kind = SiteKind.WEB, address = "https://calendar.example.com"))
        if (current) app.settings.update { it.copy(currentSiteId = id) }
        id
    }

    private var startedName: String? = null

    private fun started(): String? {
        compose.activityRule.scenario.onActivity { act -> shadowOf(act).nextStartedActivity?.let { startedName = it.component?.className } }
        return startedName
    }

    /** Waits for the menu to open something; its timers run on the compose clock as well as the system's. */
    private fun assertResumes() {
        compose.waitUntil(5_000) {
            elapse(100)
            started() != null
        }
        assertEquals(SlideshowActivity::class.java.name, startedName)
    }

    @Test
    fun websitesShareTheLibraryWithAlbums() {
        runBlocking { app.db.albums().insert(AlbumEntity(name = "Holidays", type = AlbumType.JSON)) }
        addSite()
        waitForText("Calendar")
        compose.onNodeWithText("Holidays").assertExists()
        compose.onNodeWithText("Library").assertExists()
        compose.onNodeWithText("Websites").assertDoesNotExist()
        compose.onNodeWithText("calendar.example.com").assertExists()
        compose.onNodeWithText("Now playing").assertExists()
        shot("overview-websites")
        compose.onNodeWithText("Calendar").performClick()
        waitForText("Resume website")
        shot("website-page")
        // The settings are on the page itself and saved as they are changed.
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Button in a corner"))
        shot("website-page-settings")
        compose.onNodeWithText("Button in a corner").performClick()
        compose.waitUntil(5_000) { runBlocking { !app.db.sites().all().single().settings.exitButton } }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Run your own JavaScript"))
        compose.onNodeWithText("Run your own JavaScript").performClick()
        compose.waitUntil(5_000) { runBlocking { app.db.sites().all().single().settings.scriptEnabled } }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("JavaScript"))
        compose.onNodeWithText("JavaScript").performTextInput("reload()")
        compose.waitUntil(5_000) { runBlocking { app.db.sites().all().single().settings.script == "reload()" } }
        shot("website-page-script")
    }

    @Test
    fun addingAWebsiteAndOpeningIt() {
        waitForText("Add")
        compose.onNodeWithText("Add").performScrollTo().performClick()
        waitForText("Where are the photos?")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Website"))
        shot("add-choices")
        compose.onNodeWithText("Website").performClick()
        waitForText("Address")
        compose.onNodeWithText("Address").performTextInput("dash.example.com/home")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Save"))
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { runBlocking { app.db.sites().all().isNotEmpty() } }
        val site = runBlocking { app.db.sites().all().single() }
        assertEquals("https://dash.example.com/home", site.address)
        assertEquals("dash.example.com", site.name)

        // Saving leads straight to the new website's page.
        waitForText("Open in fullscreen")
        compose.onNodeWithText("Open in fullscreen").performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.current().currentSiteId == site.id } }
        assertResumes()
    }

    @Test
    fun addressesAreCompletedAndChecked() {
        assertEquals("https://example.com", webAddress(" example.com "))
        assertEquals("http://192.168.1.4:8123/lovelace", webAddress("http://192.168.1.4:8123/lovelace"))
        assertNull(webAddress("file:///etc/passwd"))
        assertNull(webAddress("javascript://alert(1)"))
        assertNull(webAddress("two words"))
        assertEquals("data:text/html,<h1>Two words</h1>", webAddress(" data:text/html,<h1>Two words</h1> "))
        assertNull(webAddress("data:text/html"))
        assertNull(webAddress("data:text/html;base64,A"))
        assertEquals("https://example.com", WebsiteActivity.originOf("HTTPS://Example.com:443/a?b"))
        assertEquals("http://example.com:8080", WebsiteActivity.originOf("http://example.com:8080/"))
        assertEquals("https://xn--mller-kva.de", WebsiteActivity.originOf("https://M\u00fcller.de/kalender"))
    }

    @Test
    fun aLockedOverviewAsksForThePin() {
        addSite()
        set { it.copy(lockHash = PinLock.hash("2580"), lockOverview = true) }
        waitForText("Enter the PIN")
        assertTrue(gone("Calendar"))
        shot("lock-screen")
        compose.onNodeWithText("PIN").performTextInput("1111")
        compose.onNodeWithText("Unlock").performClick()
        waitForText("Wrong PIN")
        compose.onNodeWithText("PIN").performTextInput("2580")
        compose.onNodeWithText("Unlock").performClick()
        waitForText("Calendar")
    }

    @Test
    fun thePinScreenGivesUpAndResumes() {
        addSite()
        set { it.copy(lockHash = PinLock.hash("2580"), lockOverview = true) }
        waitForText("Enter the PIN")
        waitForText("Closes in", substring = true)
        elapse(31_000)
        assertResumes()
    }

    @Test
    fun lockedSettingsLeaveTheOverviewOpenAndFallBackToIt() {
        addSite()
        set { it.copy(lockHash = PinLock.hash("2580"), lockSettings = true) }
        waitForText("Calendar")
        compose.onNodeWithContentDescription("Settings").performClick()
        waitForText("Enter the PIN")
        assertTrue(gone("Playback"))
        elapse(31_000)
        waitForText("Calendar")

        // Adding and deleting are behind it too; opening is not.
        compose.onNodeWithText("Calendar").performClick()
        waitForText("Resume website")
        assertTrue(gone("Ways to leave"))
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete website").performClick()
        waitForText("Enter the PIN")
        compose.onNodeWithText("PIN").performTextInput("2580")
        compose.onNodeWithText("Unlock").performClick()
        waitForText("The website and its settings are removed from Better Frame.")
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { runBlocking { app.db.sites().all().isEmpty() } }
    }

    @Test
    fun returnsByItselfWithoutInput() {
        addSite()
        set { it.copy(autoReturnSeconds = 30) }
        waitForText("Calendar")
        elapse(22_000)
        compose.onNodeWithTag(RETURN_RING, useUnmergedTree = true).assertExists()
        shot("overview-returning")
        // The other screens show it too, and count afresh after the touch that got there.
        compose.onNodeWithContentDescription("Settings").performClick()
        waitForText("Playback")
        compose.onNodeWithTag(RETURN_RING, useUnmergedTree = true).assertExists()
        shot("settings-returning")
        assertNull(started())
        elapse(31_000)
        assertResumes()
    }

    @Test
    fun staysWhenNothingWasPlayedOrTheSafetyExitTripped() {
        runBlocking { app.db.albums().insert(AlbumEntity(name = "Empty", type = AlbumType.JSON)) }
        set { it.copy(autoReturnSeconds = 30) }
        waitForText("Empty")
        elapse(40_000)
        assertNull(started())
        compose.onNodeWithTag(RETURN_RING, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Resume").assertDoesNotExist()

        repeat(4) { app.startGuard.crashed() }
        addSite()
        waitForText("Calendar")
        elapse(40_000)
        assertNull(started())
        assertFalse(gone("Calendar"))
    }
}
