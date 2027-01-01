package io.github.tavca.betterframe.robo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.data.AccentColor
import io.github.tavca.betterframe.data.AlbumSort
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.InfoMode
import io.github.tavca.betterframe.data.MediaEntity
import io.github.tavca.betterframe.data.MetaMemberEntity
import io.github.tavca.betterframe.data.ShuffleMode
import io.github.tavca.betterframe.data.SiteConfig
import io.github.tavca.betterframe.data.SiteEntity
import io.github.tavca.betterframe.data.SiteKind
import io.github.tavca.betterframe.data.SortOrder
import io.github.tavca.betterframe.data.SyncState
import io.github.tavca.betterframe.data.ThemeMode
import io.github.tavca.betterframe.data.Transition
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.slideshow.SlideLayer
import io.github.tavca.betterframe.slideshow.SlideshowActivity
import io.github.tavca.betterframe.sync.MediaProcessor
import io.github.tavca.betterframe.web.SiteIcon
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Renders the README's screenshots (build/screenshots/readme-*.png) with real photos. Skipped unless a
 * folder is given:
 *
 *     ./gradlew testStandardDebugUnitTest --tests '*ReadmeScreenshots*' -PdemoPhotos=/path/to/photos
 *
 * The folder holds one subfolder per album. The files are named "<number> <title>.jpg"; the last one
 * is the newest and becomes the album's cover.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = PHONE)
class ReadmeScreenshots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()
    private lateinit var albums: Map<String, Long>

    @Before
    fun seed() {
        val root = System.getProperty("demoPhotos")?.let(::File)
        assumeTrue("No -PdemoPhotos folder given", root != null)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val types = listOf(AlbumType.GOOGLE_PHOTOS, AlbumType.ICLOUD, AlbumType.WEBDAV, AlbumType.LOCAL)
        val now = System.currentTimeMillis()
        val folders = root!!.listFiles { f -> f.isDirectory }!!.sorted()
        albums = runBlocking {
            val ids = folders.mapIndexed { i, folder ->
                val id = app.db.albums().insert(
                    AlbumEntity(name = folder.name, type = types[i % types.size], syncState = SyncState.OK,
                        lastSyncAt = now - i * 60_000, createdAt = now - i * 60_000),
                )
                addPhotos(id, folder)
                folder.name to id
            }.toMap()
            val meta = app.db.albums().insert(AlbumEntity(name = "Everything", type = AlbumType.META, createdAt = now))
            app.db.albums().setMembers(meta, ids.values.map { MetaMemberEntity(meta, it, 1f) })
            app.settings.update { it.copy(currentAlbumId = meta, albumSort = AlbumSort.NAME) }
            // Two websites made from docs/examples; their names sort them after the albums they follow.
            addSite("Dashboard", SiteKind.WEB, "http://homeserver.local/dashboard.html", now + 2, Color.rgb(59, 91, 181), "D",
                SiteConfig(allowDeviceInfo = true, allowBrightness = true))
            addSite("Launcher", SiteKind.LOCAL, "content://demo/launcher.html", now + 1, Color.rgb(0, 137, 123), "L",
                SiteConfig(allowAppList = true, allowAppLaunch = true))
            ids + ("Everything" to meta)
        }
    }

    private suspend fun addSite(name: String, kind: SiteKind, address: String, created: Long, color: Int, letter: String, config: SiteConfig) {
        val id = app.db.sites().insert(SiteEntity(name = name, kind = kind, address = address, config = config.encode(), createdAt = created))
        val icon = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(icon)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        canvas.drawRoundRect(0f, 0f, 192f, 192f, 40f, 40f, paint)
        paint.color = Color.WHITE
        paint.textSize = 120f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(letter, 96f, 138f, paint)
        SiteIcon.save(app, id, icon)
    }

    private suspend fun addPhotos(albumId: Long, folder: File) {
        val dir = app.sync.albumDir(albumId).apply { mkdirs() }
        val files = folder.listFiles { f -> f.extension == "jpg" }!!.sorted()
        app.db.media().insertAll(files.mapIndexed { i, file ->
            val out = File(dir, "p$i.jpg")
            val blur = File(dir, "p$i.b.jpg")
            val r = MediaProcessor.processImage(file, out, blur, app.sync.maxEdge)
            // Newest last, four photos a month.
            val taken = LocalDate.of(2026, 8, 24).minusDays((files.size - 1 - i) * 8L)
            MediaEntity(
                albumId = albumId, remoteId = "r$i", localPath = out.absolutePath, blurPath = blur.absolutePath,
                width = r.width, height = r.height, title = file.nameWithoutExtension.substringAfter(' '), sizeBytes = r.bytes,
                dateTaken = taken.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            )
        })
    }

    private fun waitForText(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun ActivityScenario<MenuActivity>.shot(name: String) {
        repeat(20) { Thread.sleep(50); compose.waitForIdle() }
        onActivity { screenshot(it.window.decorView, "readme-$name") }
    }

    private val firstAlbum get() = albums.keys.first()

    private fun menu(name: String) = ActivityScenario.launch(MenuActivity::class.java).use { sc ->
        waitForText("Everything")
        sc.shot("overview$name")
        compose.onNodeWithText(firstAlbum).performScrollTo().performClick()
        waitForText("Sync now")
        sc.shot("album$name")
    }

    @Test
    fun phone() = menu("")

    @Test
    fun phoneDark() {
        runBlocking { app.settings.update { it.copy(themeMode = ThemeMode.DARK, accent = AccentColor.TEAL) } }
        menu("-dark")
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun tv() = menu("-tv")

    @Test
    fun settings() = ActivityScenario.launch(MenuActivity::class.java).use { sc ->
        waitForText("Everything")
        compose.onNodeWithContentDescription("Settings").performClick()
        waitForText("Playback")
        sc.shot("settings")
        compose.onNodeWithText("Display").performClick()
        waitForText("Crop at most")
        sc.shot("display")
        compose.onNodeWithContentDescription("Back").performClick()
        waitForText("Playback")
        compose.onNodeWithText("Appearance").performScrollTo().performClick()
        waitForText("Accent color")
        sc.shot("appearance")
    }

    @Test
    fun website() = ActivityScenario.launch(MenuActivity::class.java).use { sc ->
        waitForText("Everything")
        compose.onNodeWithText("Dashboard").performScrollTo().performClick()
        waitForText("Open in fullscreen")
        sc.shot("website")
    }

    @Test
    fun viewer() = ActivityScenario.launch(MenuActivity::class.java).use { sc ->
        waitForText("Everything")
        compose.onNodeWithText(firstAlbum).performScrollTo().performClick()
        val title = runBlocking { app.db.media().forAlbum(albums.getValue(firstAlbum)).maxBy { it.dateTaken!! }.title!! }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(title).performScrollTo().performClick()
        waitForText("Show only this photo")
        sc.shot("viewer")
    }

    private fun <T : View> ViewGroup.find(cls: Class<T>): List<T> =
        (0 until childCount).map(::getChildAt).flatMap { c ->
            listOfNotNull(if (cls.isInstance(c)) cls.cast(c) else null) + if (c is ViewGroup) c.find(cls) else emptyList()
        }

    /** Every photo of all albums in turn, then the control bar. */
    @Test
    @Config(qualifiers = "w960dp-h600dp-land-xhdpi")
    fun slideshow() {
        val count = runBlocking {
            app.settings.update {
                it.copy(transition = Transition.NONE, shuffle = ShuffleMode.SEQUENTIAL, sortOrder = SortOrder.NAME_ASC,
                    showClock = true, infoMode = InfoMode.ALWAYS, slideSeconds = 60)
            }
            albums.filterKeys { it != "Everything" }.values.sumOf { app.db.media().forAlbum(it).size }
        }
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                val decor = act.window.decorView as ViewGroup
                fun shown() = decor.find(SlideLayer::class.java)
                    .filter { it.visibility == View.VISIBLE && it.bitmap != null }.maxByOrNull { it.translationZ }?.bitmap
                waitUntil { shown() != null }
                for (i in 1..count) {
                    screenshot(decor, "readme-slideshow-%02d".format(i))
                    if (i == count) break
                    val before = decor.find(TextView::class.java).map { it.text.toString() }
                    act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
                    act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT))
                    waitUntil { shown() != null && decor.find(TextView::class.java).map { it.text.toString() } != before }
                }
                val root = act.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                val down = android.os.SystemClock.uptimeMillis()
                root.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 900f, 500f, 0))
                root.dispatchTouchEvent(MotionEvent.obtain(down, down + 50, MotionEvent.ACTION_UP, 900f, 500f, 0))
                advanceClock(400)
                waitUntil { decor.find(TextView::class.java).any { it.isShown && it.text == "Library" } }
                screenshot(decor, "readme-slideshow-controls")
            }
        }
    }
}

private const val PHONE = "w411dp-h860dp-xhdpi"
