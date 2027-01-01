package io.github.tavca.betterframe.robo

import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.BuildConfig
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.UpdateMode
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.update.AvailableUpdate
import io.github.tavca.betterframe.update.UpdateException
import io.github.tavca.betterframe.update.UpdatePhase
import io.github.tavca.betterframe.update.UpdateRecord
import io.github.tavca.betterframe.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/** The updater against a fake release server (GitHub's API format). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdaterRoboTest {
    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()
    private val server = MockWebServer()
    private val apk = ByteArray(200_000) { (it * 31).toByte() }
    private val installed = mutableListOf<Pair<File, Boolean>>()
    private var verifierResult: Int? = null
    private var storeCount = 0

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.shutdown()

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun release(tag: String, digest: String? = "sha256:${sha256(apk)}", size: Long = apk.size.toLong()) = """
        {"tag_name":"$tag","name":"Better Frame","body":"## New\n- **Faster** grid","draft":false,"prerelease":false,
         "html_url":"${server.url("/release")}",
         "assets":[{"name":"better-frame-9.0.0${if (BuildConfig.NAV_BUTTON) "-backbutton" else ""}.apk","size":$size,${digest?.let { "\"digest\":\"$it\"," } ?: ""}
           "browser_download_url":"${server.url("/download/better-frame.apk")}"}]}
    """.trimIndent()

    private fun updater() = Updater(
        app, OkHttpClient(), CoroutineScope(SupervisorJob() + Dispatchers.IO),
        url = server.url("/repos/o/r/releases/latest").toString(),
        currentVersion = "0.3.0",
        verifier = { verifierResult },
        installer = { file, interactive, _ -> installed += file to interactive },
        storeName = "update-test-${storeCount++}",
    )

    private fun serve(releaseJson: String) {
        server.dispatcher = MapDispatcher(
            mutableMapOf(
                "/repos/o/r/releases/latest" to { MockResponse().setBody(releaseJson) },
                "/download/better-frame.apk" to { MockResponse().setBody(Buffer().write(apk)) },
            )
        )
    }

    @Test
    fun findsDownloadsAndInstallsANewVersion() = runBlocking {
        serve(release("v0.4.0"))
        val u = updater()
        val update = u.check()
        assertEquals("0.4.0", update!!.version)
        assertEquals("0.4.0", u.current().available!!.version)
        assertTrue(u.current().lastCheck > 0)
        assertEquals("application/vnd.github+json, application/json", server.takeRequest().getHeader("Accept"))

        u.downloadAndInstall(interactive = true)
        val (file, interactive) = installed.single()
        assertTrue(interactive)
        assertEquals(sha256(apk), sha256(file.readBytes()))
        assertEquals(file.path, u.current().downloadedPath)
        assertEquals(UpdatePhase.Installing, u.phase.value)

        // A second install uses the file already there.
        u.download()
        assertEquals(2, server.requestCount)
    }

    @Test
    fun sameVersionIsUpToDate() = runBlocking {
        serve(release("v0.3.0"))
        val u = updater()
        assertNull(u.check())
        assertNull(u.current().available)
    }

    @Test
    fun noReleaseYet() = runBlocking {
        server.dispatcher = MapDispatcher(mutableMapOf())
        assertNull(updater().check())
    }

    @Test
    fun rejectsADamagedDownload() = runBlocking {
        serve(release("v0.4.0", digest = "sha256:" + "0".repeat(64)))
        val u = updater()
        u.check()
        try {
            u.download()
            fail("checksum not checked")
        } catch (e: UpdateException) {
            assertEquals(R.string.update_error_hash, e.messageRes)
        }
        assertEquals(UpdatePhase.Failed(R.string.update_error_hash), u.phase.value)
        assertNull(u.current().downloadedPath)
        assertTrue(installed.isEmpty())
    }

    @Test
    fun rejectsAnIncompleteDownload() = runBlocking {
        serve(release("v0.4.0", digest = null, size = apk.size + 10L))
        val u = updater()
        u.check()
        val e = runCatching { u.download() }.exceptionOrNull() as UpdateException
        assertEquals(R.string.update_error_size, e.messageRes)
    }

    @Test
    fun rejectsAnApkThatFailsVerification() = runBlocking {
        serve(release("v0.4.0"))
        verifierResult = R.string.update_error_signature
        val u = updater()
        u.check()
        val e = runCatching { u.downloadAndInstall(true) }.exceptionOrNull() as UpdateException
        assertEquals(R.string.update_error_signature, e.messageRes)
        assertTrue(installed.isEmpty())
        assertFalse(File(app.cacheDir, "updates").listFiles().orEmpty().any { it.length() > 0 })
    }

    @Test
    fun serverErrorIsReported() = runBlocking {
        server.dispatcher = MapDispatcher(mutableMapOf("/repos/o/r/releases/latest" to { MockResponse().setResponseCode(503) }))
        val u = updater()
        val e = runCatching { u.check() }.exceptionOrNull() as UpdateException
        assertEquals(R.string.update_error_network, e.messageRes)
        assertEquals("HTTP 503", e.detail)
    }

    @Test
    fun forgetsTheUpdateOnceInstalled() = runBlocking {
        // After the update, this version (0.3.0) is running: the stored offer of 0.3.0 is dropped with its file.
        val u = updater()
        val file = File(app.cacheDir, "old.apk").apply { writeBytes(apk) }
        u.replaceRecord(UpdateRecord(available = AvailableUpdate("0.3.0", apkUrl = "x"), downloadedPath = file.path))
        assertNull(u.current().available)
        assertFalse(file.exists())
    }
}

private val sampleUpdate = AvailableUpdate(
    version = "9.0.0",
    notes = "## New\n- **Automatic updates** from the release page\n- Photo grid scrolls faster on old devices\n\n## Fixed\n- The clock no longer overlaps videos",
    apkUrl = "http://localhost/none.apk",
    apkSize = 3_400_000,
)

/** The update UI on a phone, with a stored update (no network). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-xhdpi")
class UpdateScreensRoboTest {
    @get:Rule
    val compose = createAndroidComposeRule<MenuActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Before
    fun init() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun waitForText(text: String) {
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            throw AssertionError("\"$text\" not found. Screen:\n" + compose.onRoot(useUnmergedTree = true).printToString(), e)
        }
    }

    private fun shot(name: String) {
        repeat(5) { Thread.sleep(40); compose.waitForIdle() }
        compose.activityRule.scenario.onActivity { screenshot(it.window.decorView, name) }
    }

    private fun seed(record: UpdateRecord) = runBlocking { app.updater.replaceRecord(record) }

    @Test
    fun overviewCardAndUpdatesScreen() {
        seed(UpdateRecord(available = sampleUpdate, lastCheck = System.currentTimeMillis()))
        waitForText("Version 9.0.0 is available")
        compose.onNodeWithText("Later").assertExists()
        shot("update-overview-card")

        compose.onNodeWithContentDescription("Settings").performClick()
        waitForText("Playback")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Updates"))
        waitForText("Version 9.0.0 available")
        shot("update-settings-row")
        compose.onNodeWithText("Updates").performClick()
        waitForText("Download and install")
        compose.onNodeWithText("Automatic updates from the release page", substring = true).assertExists()
        shot("update-available")

        compose.onNodeWithText("Automatic updates").performClick()
        waitForText("Install automatically")
        shot("update-mode-dialog")
        compose.onNodeWithText("Install automatically").performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.current().updateMode == UpdateMode.AUTO } }
    }

    @Test
    fun laterHidesTheCard() {
        seed(UpdateRecord(available = sampleUpdate, lastCheck = System.currentTimeMillis()))
        waitForText("Version 9.0.0 is available")
        compose.onNodeWithText("Later").performClick()
        compose.waitUntil(5_000) { runBlocking { app.updater.current().dismissedVersion == "9.0.0" } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Version 9.0.0 is available").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun upToDate() {
        seed(UpdateRecord(lastCheck = System.currentTimeMillis()))
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Updates"))
        compose.onNodeWithText("Updates").performClick()
        waitForText("Better Frame is up to date")
        shot("update-up-to-date")
    }
}

/** The Updates screen on a TV, opened from the notification. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-mdpi")
class UpdateTvRoboTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Test
    fun twoColumnsOnTv() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        runBlocking { app.updater.replaceRecord(UpdateRecord(available = sampleUpdate, lastCheck = System.currentTimeMillis())) }
        val intent = android.content.Intent(app, MenuActivity::class.java).putExtra(MenuActivity.EXTRA_ROUTE, "updates")
        ActivityScenario.launch<MenuActivity>(intent).use { scenario ->
            compose.waitUntil(5_000) { compose.onAllNodesWithText("What's new in 9.0.0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Download and install").assertExists()
            repeat(5) { Thread.sleep(40); compose.waitForIdle() }
            scenario.onActivity { screenshot(it.window.decorView, "update-tv") }
        }
    }
}
