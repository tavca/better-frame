package io.github.tavca.betterframe.robo

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AccentColor
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumSort
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.MetaMemberEntity
import io.github.tavca.betterframe.data.ScaleMode
import io.github.tavca.betterframe.data.SyncState
import io.github.tavca.betterframe.data.ThemeMode
import io.github.tavca.betterframe.data.TimerAction
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.slideshow.SlideshowActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Albums with real photos: Family (3), Garden (syncing, 2), NAS photos (failed), Everything (meta of Family + Garden). */
private fun seedAlbums(app: BetterFrameApp): Map<String, Long> = runBlocking {
    val now = System.currentTimeMillis()
    val family = app.db.albums().insert(AlbumEntity(name = "Family", type = AlbumType.GOOGLE_PHOTOS, syncState = SyncState.OK, lastSyncAt = now, createdAt = now - 3_000))
    val garden = app.db.albums().insert(AlbumEntity(name = "Garden", type = AlbumType.ICLOUD, syncState = SyncState.RUNNING, syncMessage = "Downloading 12 of 40", createdAt = now - 1_000))
    val nas = app.db.albums().insert(AlbumEntity(name = "NAS photos", type = AlbumType.WEBDAV, syncState = SyncState.ERROR, syncMessage = "Access denied (HTTP 401)", createdAt = now))
    val meta = app.db.albums().insert(AlbumEntity(name = "Everything", type = AlbumType.META, createdAt = now - 2_000))
    app.db.albums().setMembers(meta, listOf(MetaMemberEntity(meta, family, 1f), MetaMemberEntity(meta, garden, 2f)))
    seedPhotos(app, family, listOf(1600 to 1200, 1200 to 1600, 1920 to 1080), year = 2025)
    seedPhotos(app, garden, listOf(1600 to 900, 1500 to 1000), year = 2024)
    app.settings.update { it.copy(currentAlbumId = meta) }
    mapOf("Family" to family, "Garden" to garden, "NAS photos" to nas, "Everything" to meta)
}

/** The menu on a phone: album overview, album photos, photo viewer and settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class MenuRoboTest {
    @get:Rule
    val compose = createAndroidComposeRule<MenuActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Before
    fun initWorkManager() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        compose.activityRule.scenario.onActivity { screenshot(it.window.decorView, name) }
    }

    private fun waitForText(text: String, substring: Boolean = false) {
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            throw AssertionError("\"$text\" not found. Screen:\n" + compose.onRoot(useUnmergedTree = true).printToString(), e)
        }
    }

    /** Lets background thumbnail decoding finish before a screenshot. */
    private fun settle() {
        repeat(10) { Thread.sleep(50); compose.waitForIdle() }
    }

    @Test
    fun overviewShowsAlbumsAndSorts() {
        seedAlbums(app)
        waitForText("NAS photos")
        compose.onNodeWithText("Now playing").assertExists()
        compose.onNodeWithText("3 photos").assertExists()
        compose.onNodeWithText("5 photos").assertExists() // the meta album counts its members
        compose.onNodeWithText("Syncing…").assertExists()
        compose.onNodeWithText("Sync failed").assertExists()
        compose.onNodeWithText("Add album").performScrollTo().assertExists()
        compose.onNodeWithText("Family").performScrollTo()
        settle()
        shot("overview")

        compose.onNodeWithText("Recently updated").performScrollTo().performClick()
        waitForText("Largest albums first")
        shot("overview-sort-menu")
        compose.onNodeWithText("Name").performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.current().albumSort == AlbumSort.NAME } }
    }

    @Test
    fun firstLaunchWelcomes() {
        waitForText("Welcome to Better Frame")
        shot("overview-first-launch")
        compose.onNodeWithText("Add album").performClick()
        waitForText("Where are the photos?")
        compose.onNodeWithText("Meta album").performScrollTo().assertExists()
    }

    @Test
    fun settingsBehindTheGear() {
        compose.onNodeWithContentDescription("Settings").performClick()
        waitForText("Playback")
        shot("settings-home")
        compose.onNodeWithText("Display").performClick()
        compose.onNodeWithText("Crop at most").assertExists()
        compose.onNodeWithText("Scaling").performClick()
        compose.onNodeWithText("Fill").assertExists()
        compose.onNodeWithText("Fit").performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.current().scaleMode == ScaleMode.FIT } }
    }

    @Test
    fun nightAndSleepTimerShareAPage() {
        compose.onNodeWithContentDescription("Settings").performClick()
        waitForText("Night and sleep timer")
        compose.onNodeWithText("Night and sleep timer").performScrollTo().performClick()
        waitForText("Turn off after")
        compose.onNodeWithText("Turn off after").performScrollTo().performClick()
        compose.onNodeWithText("30 minutes").performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.current().timerMinutes == 30 } }
        waitForText("30 minutes") // on the page too: until then, the next row is still disabled
        compose.onNodeWithText("When time is up").performScrollTo().performClick()
        compose.onNodeWithText("Screen off").performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.current().timerAction == TimerAction.SLEEP } }
        shot("settings-night-timer")
        compose.onNodeWithContentDescription("Back").performClick()
        waitForText("Sleep timer: 30 minutes")
    }

    @Test
    fun addJsonAlbum() {
        waitForText("Add album")
        compose.onNodeWithText("Add album").performClick()
        compose.onNodeWithText("JSON feed").performClick()
        compose.onNodeWithText("Link").performTextInput("https://example.com/photos.json")
        compose.onNodeWithText("Album name").performTextInput("Website")
        shot("settings-album-editor")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { app.db.albums().all().isNotEmpty() } }
        val album = runBlocking { app.db.albums().all().single() }
        assertEquals("Website", album.name)
        assertEquals(AlbumType.JSON, album.type)
        assertTrue(album.config.contains("https://example.com/photos.json"))
        // The first album becomes the slideshow, and the overview shows it.
        compose.waitUntil(5_000) { runBlocking { app.settings.current().currentAlbumId == album.id } }
        waitForText("Website")
    }

    @Test
    fun albumPhotosGridAndViewer() {
        val ids = seedAlbums(app)
        waitForText("Family")
        compose.onNodeWithText("Family").performScrollTo().performClick()
        waitForText("March 2025")
        compose.onNodeWithText("Play album", useUnmergedTree = true).assertExists()
        // The header: name, what the album holds; below it when it synced and when it syncs next.
        compose.onNodeWithText("Google Photos · 3 photos").assertExists()
        compose.onNodeWithText("Synced just now").assertExists()
        compose.onNodeWithText("Next sync around", substring = true).assertExists()
        compose.onNodeWithText("Sync now").assertExists()
        settle()
        shot("album-photos")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("January 2025"))

        compose.onNodeWithContentDescription("Photo 2").performClick()
        waitForText("Show only this photo")
        settle()
        shot("photo-viewer")
        compose.onNodeWithText("Show only this photo").performClick()
        val photo2 = runBlocking { app.db.media().forAlbum(ids.getValue("Family")).first { it.title == "Photo 2" }.id }
        compose.waitUntil(5_000) { runBlocking { app.settings.current().pinnedMediaId == photo2 } }
        assertEquals(ids.getValue("Family"), runBlocking { app.settings.current().currentAlbumId })
        compose.waitUntil(5_000) { compose.activity.isFinishing }
        assertEquals(SlideshowActivity::class.java.name, shadowOf(compose.activity).nextStartedActivity.component!!.className)
    }

    @Test
    fun headerCollapsesIntoATopBarWithPlay() {
        val id = runBlocking { app.db.albums().insert(AlbumEntity(name = "Holidays", type = AlbumType.JSON, syncState = SyncState.OK, syncIntervalHours = 0)) }
        seedPhotos(app, id, List(40) { 1600 to 1200 }, year = 2025)
        waitForText("Holidays")
        compose.onNodeWithText("Holidays").performScrollTo().performClick()
        waitForText("Syncs only when you tap Sync now")
        compose.onNodeWithText("Play").assertDoesNotExist()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        // The header has scrolled away: a top bar with the name and a small Play button.
        waitForText("Play")
        settle()
        shot("album-photos-scrolled")
        compose.onNodeWithText("Play").performClick()
        compose.waitUntil(5_000) { compose.activity.isFinishing }
        assertEquals(id, runBlocking { app.settings.current().currentAlbumId })
    }

    @Test
    fun albumWithoutPhotosShowsItsSyncError() {
        seedAlbums(app)
        waitForText("NAS photos")
        compose.onNodeWithText("NAS photos").performScrollTo().performClick()
        waitForText("Last sync failed")
        compose.onNodeWithText("Access denied (HTTP 401)").assertExists()
        compose.onNodeWithText("Sync now").assertExists()
        // Nothing to play yet.
        compose.onNodeWithText("Play album", useUnmergedTree = true).assertDoesNotExist()
        settle()
        shot("album-photos-empty")
    }

    @Test
    fun syncedAlbumShowsItsWarning() {
        val warning = app.getString(R.string.sync_list_incomplete)
        val id = runBlocking {
            app.db.albums().insert(AlbumEntity(name = "Holidays", type = AlbumType.GOOGLE_PHOTOS, syncState = SyncState.OK, syncMessage = warning, lastSyncAt = System.currentTimeMillis()))
        }
        seedPhotos(app, id, listOf(1600 to 1200, 1200 to 1600, 1920 to 1080))
        waitForText("Holidays")
        compose.onNodeWithText("Holidays").performClick()
        waitForText("Synced just now")
        waitForText(warning)
        settle()
        shot("album-sync-warning")
    }

    @Test
    fun syncingAlbumShowsProgress() {
        seedAlbums(app)
        waitForText("Garden")
        compose.onNodeWithText("Garden").performScrollTo().performClick()
        waitForText("Syncing now")
        compose.onNodeWithText("Downloading 12 of 40").assertExists()
        compose.onNodeWithText("Sync now").assertDoesNotExist()
    }

    @Test
    fun darkModeAndAccentColor() {
        seedAlbums(app)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Appearance").performScrollTo().performClick()
        waitForText("Accent color")
        compose.onNodeWithText("Dark").performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.current().themeMode == ThemeMode.DARK } }
        compose.onNodeWithText("Green").performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.current().accent == AccentColor.GREEN } }
        settle()
        shot("settings-appearance")
        compose.onNodeWithContentDescription("Back").performClick()
        waitForText("Dark · Green")
        compose.onNodeWithContentDescription("Back").performClick()
        waitForText("Family")
        compose.onNodeWithText("Family").performScrollTo().performClick()
        waitForText("Play album")
        settle()
        shot("album-photos-dark")
    }

    @Test
    fun startSlideshowAtAPhoto() {
        val ids = seedAlbums(app)
        waitForText("Garden")
        compose.onNodeWithText("Garden").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo 1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Photo 1").performClick()
        compose.onNodeWithText("Start slideshow here").performClick()
        compose.waitUntil(5_000) { compose.activity.isFinishing }
        val started = shadowOf(compose.activity).nextStartedActivity
        val photo1 = runBlocking { app.db.media().forAlbum(ids.getValue("Garden")).first { it.title == "Photo 1" }.id }
        assertEquals(photo1, started.getLongExtra(SlideshowActivity.EXTRA_START_MEDIA, 0))
        assertEquals(ids.getValue("Garden"), runBlocking { app.settings.current().currentAlbumId })
        assertEquals(0L, runBlocking { app.settings.current().pinnedMediaId })
    }

    @Test
    fun metaAlbumEditorFromTheMenu() {
        seedAlbums(app)
        waitForText("Everything")
        compose.onNodeWithText("Everything").performScrollTo().performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Edit album").performClick()
        waitForText("Share of Garden", substring = true)
        shot("settings-meta-album")
    }
}

/** Like a TV: no touch mode, only remote-control keys. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-mdpi")
class MenuRemoteControlRoboTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Before
    fun noTouch() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    private fun focusedHasText(text: String) =
        compose.onAllNodes(isFocused() and hasAnyDescendant(hasText(text, substring = true))).fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodes(isFocused() and hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun focusedIs(description: String) =
        compose.onAllNodes(isFocused() and hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodes(isFocused() and hasAnyDescendant(hasContentDescription(description))).fetchSemanticsNodes().isNotEmpty()

    @OptIn(ExperimentalTestApi::class)
    private fun press(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }

    @Test
    fun navigateWithDpad() {
        seedAlbums(app)
        ActivityScenario.launch(MenuActivity::class.java).use { sc ->
            // The album that is playing has focus right away.
            compose.waitUntil(5_000) { focusedHasText("Everything") }
            Thread.sleep(300); compose.waitForIdle()
            sc.onActivity { screenshot(it.window.decorView, "overview-tv") }
            // OK opens it: the big Play button in the header has focus. It is the album that is
            // playing, so it offers to resume.
            press(Key.DirectionCenter)
            compose.waitUntil(5_000) { focusedHasText("Resume slideshow") }
            Thread.sleep(300); compose.waitForIdle()
            sc.onActivity { screenshot(it.window.decorView, "album-photos-tv") }
        }
    }

    @Test
    fun addAlbumWithDpad() {
        ActivityScenario.launch(MenuActivity::class.java).use { sc ->
            // No albums: the Add album tile has focus.
            compose.waitUntil(5_000) { focusedHasText("Add album") }
            press(Key.DirectionCenter)
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Where are the photos?").fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(5_000) { focusedHasText("Device folder") }
            sc.onActivity { screenshot(it.window.decorView, "settings-tv-add-album") }
        }
    }
}

/** The menu in German: every screen comes from the translated resources, with German plurals and month names. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w411dp-h860dp-xhdpi")
class MenuGermanRoboTest {
    @get:Rule
    val compose = createAndroidComposeRule<MenuActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Before
    fun initWorkManager() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun waitForText(text: String) {
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            throw AssertionError("\"$text\" not found. Screen:\n" + compose.onRoot(useUnmergedTree = true).printToString(), e)
        }
    }

    private fun shot(name: String) {
        repeat(10) { Thread.sleep(50); compose.waitForIdle() }
        compose.activityRule.scenario.onActivity { screenshot(it.window.decorView, name) }
    }

    @Test
    fun overviewAlbumAndSettingsInGerman() {
        seedAlbums(app)
        waitForText("Family") // album names are the user's own
        compose.onNodeWithText("Läuft gerade").assertExists()
        compose.onNodeWithText("3 Fotos").assertExists()
        compose.onNodeWithText("Wird synchronisiert …").assertExists()
        compose.onNodeWithText("Zuletzt aktualisiert").assertExists()
        compose.onNodeWithText("Album hinzufügen").performScrollTo().assertExists()
        compose.onNodeWithText("Family").performScrollTo()
        shot("overview-de")

        compose.onNodeWithText("Family").performClick()
        waitForText("März 2025")
        compose.onNodeWithText("Nächste Synchronisierung gegen", substring = true).assertExists()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Januar 2025"))
        compose.onNodeWithText("Album abspielen", useUnmergedTree = true).assertExists()
        shot("album-photos-de")
        compose.onNodeWithContentDescription("Zurück").performClick()

        waitForText("Album hinzufügen")
        compose.onNodeWithContentDescription("Einstellungen").performClick()
        waitForText("Wiedergabe")
        compose.onNodeWithText("Uhr und Fotoinfos").assertExists()
        shot("settings-home-de")
    }
}

/** Japanese: the CJK text renders and counts use the Japanese counter words. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ja-w411dp-h860dp-xhdpi")
class MenuJapaneseRoboTest {
    @get:Rule
    val compose = createAndroidComposeRule<MenuActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Test
    fun overviewInJapanese() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        seedAlbums(app)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("写真 3 枚").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("アルバムを追加").performScrollTo().assertExists()
        compose.onNodeWithText("Family").performScrollTo()
        repeat(10) { Thread.sleep(50); compose.waitForIdle() }
        compose.activityRule.scenario.onActivity { screenshot(it.window.decorView, "overview-ja") }
    }
}

/** The album header on a landscape tablet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class MenuTabletRoboTest {
    @get:Rule
    val compose = createAndroidComposeRule<MenuActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Before
    fun initWorkManager() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @Test
    fun albumHeaderOnATablet() {
        seedAlbums(app)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Family").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Family").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Synced just now").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Play album", useUnmergedTree = true).assertExists()
        repeat(10) { Thread.sleep(50); compose.waitForIdle() }
        compose.activityRule.scenario.onActivity { screenshot(it.window.decorView, "album-photos-tablet") }
    }
}
