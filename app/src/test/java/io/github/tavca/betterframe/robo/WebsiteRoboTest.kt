package io.github.tavca.betterframe.robo

import android.content.Intent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertNull
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.boot.StartGuard
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.AppDatabase
import io.github.tavca.betterframe.data.SiteConfig
import io.github.tavca.betterframe.data.SiteEntity
import io.github.tavca.betterframe.data.SiteKind
import io.github.tavca.betterframe.data.TimerAction
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.web.DataUrl
import io.github.tavca.betterframe.slideshow.SlideshowActivity
import io.github.tavca.betterframe.ui.CountdownView
import io.github.tavca.betterframe.web.WebsiteActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The website screen: starting on it, the ways out, the safety exit and its timers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-mdpi")
class WebsiteRoboTest {
    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Before
    fun init() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun addSite(config: SiteConfig = SiteConfig(), url: String = "https://calendar.example.com/week"): Long = runBlocking {
        val id = app.db.sites().insert(SiteEntity(name = "Calendar", kind = SiteKind.WEB, address = url, config = config.encode()))
        app.settings.update { it.copy(currentSiteId = id) }
        id
    }

    private fun withSite(id: Long, block: (WebsiteActivity) -> Unit) {
        ActivityScenario.launch<WebsiteActivity>(WebsiteActivity.intent(app, id)).use { sc ->
            sc.onActivity { act ->
                waitUntil { act.webView != null }
                block(act)
            }
        }
    }

    private fun WebsiteActivity.left() = isFinishing && shadowOf(this).nextStartedActivity?.component?.className == MenuActivity::class.java.name

    private fun touch(act: WebsiteActivity, action: Int, x: Float = 400f, y: Float = 300f) {
        val now = android.os.SystemClock.uptimeMillis()
        act.dispatchTouchEvent(MotionEvent.obtain(now, now, action, x, y, 0))
    }

    private fun key(act: WebsiteActivity, code: Int, action: Int) = act.dispatchKeyEvent(KeyEvent(action, code))

    private fun <T : View> View.find(cls: Class<T>): List<T> =
        (if (cls.isInstance(this)) listOf(cls.cast(this)!!) else emptyList()) +
            if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).find(cls) } else emptyList()

    @Test
    fun loadsTheAddress() {
        withSite(addSite()) { act ->
            assertEquals("https://calendar.example.com/week", shadowOf(act.webView!!).lastLoadedUrl)
        }
    }

    @Test
    fun aDataUrlIsShownUnderThePrivateAddressOfTheSite() {
        val id = addSite(SiteConfig(allowBrightness = true), url = "data:text/html,<h1>Hi</h1>")
        withSite(id) { act ->
            assertEquals("https://site$id.appassets.androidplatform.net/", shadowOf(act.webView!!).lastLoadedUrl)
        }
        fun read(url: String) = DataUrl.parse(url)!!.let { Triple(it.mimeType, it.charset, String(it.content)) }
        assertEquals(Triple("text/html", "utf-8", "<p style='color:#fff'>Grüße 100%</p>"), read("data:text/html,<p style='color:#fff'>Gr%C3%BC%C3%9Fe 100%</p>"))
        assertEquals(Triple("text/html", "utf-8", "<b>x</b>"), read("data:text/html;charset=utf-8;base64,PGI+eDwvYj4="))
        assertEquals("text/plain", read("data:,hello").first)
        assertEquals(404, DataUrl.parse("data:,x")!!.handle("favicon.ico").statusCode)
    }

    @Test
    fun theSlideshowScreenHandsOverToTheWebsite() {
        val id = addSite()
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                var started: Intent? = null
                waitUntil { started = shadowOf(act).nextStartedActivity ?: started; started != null }
                assertEquals(WebsiteActivity::class.java.name, started!!.component!!.className)
                assertEquals(id, started!!.getLongExtra(WebsiteActivity.EXTRA_SITE, 0))
                // It stays underneath as the app's start and home screen.
                assertFalse(act.isFinishing)
            }
        }
    }

    @Test
    fun holdingTheScreenLeaves() {
        withSite(addSite()) { act ->
            touch(act, MotionEvent.ACTION_DOWN)
            advanceClock(WebsiteActivity.HOLD_MS - 200)
            assertFalse(act.isFinishing)
            advanceClock(400)
            assertTrue(act.left())
        }
    }

    @Test
    fun movingOrLettingGoDoesNotLeave() {
        withSite(addSite()) { act ->
            touch(act, MotionEvent.ACTION_DOWN)
            touch(act, MotionEvent.ACTION_MOVE, x = 700f)
            advanceClock(3_000)
            touch(act, MotionEvent.ACTION_UP)
            touch(act, MotionEvent.ACTION_DOWN)
            advanceClock(500)
            touch(act, MotionEvent.ACTION_UP)
            advanceClock(3_000)
            assertFalse(act.isFinishing)
        }
    }

    @Test
    fun holdingOkLeaves() {
        withSite(addSite()) { act ->
            key(act, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN)
            advanceClock(WebsiteActivity.HOLD_MS + 100)
            assertTrue(act.left())
        }
    }

    @Test
    fun exitsThatAreOffDoNothing() {
        val off = SiteConfig(exitButton = false, exitLongPress = false, exitHoldOk = false, exitBack = false)
        withSite(addSite(off)) { act ->
            touch(act, MotionEvent.ACTION_DOWN)
            key(act, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN)
            advanceClock(5_000)
            act.onBackPressedDispatcher.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(act.isFinishing)
        }
    }

    @Test
    fun backLeavesWhenThereIsNoHistory() {
        withSite(addSite()) { act ->
            act.onBackPressedDispatcher.onBackPressed()
            assertTrue(act.left())
        }
    }

    @Test
    fun aFailedLoadCountsDownAndTriesAgain() {
        withSite(addSite()) { act ->
            act.loadFailed("net::ERR_NAME_NOT_RESOLVED")
            advanceClock(1_000)
            val countdown = act.window.decorView.find(CountdownView::class.java).single { it.isShown }
            assertTrue(countdown.label.text.toString(), countdown.label.text.startsWith("Trying again in"))
            val before = shadowOf(act.webView!!).reloadInvocations
            advanceClock(WebsiteActivity.FIRST_RETRY_MS)
            assertEquals(before + 1, shadowOf(act.webView!!).reloadInvocations)
        }
    }

    @Test
    fun theSleepTimerWarnsBeforeItGoesDark() {
        runBlocking { app.settings.update { it.copy(timerMinutes = 15, timerAction = TimerAction.BLACK) } }
        withSite(addSite()) { act ->
            fun warning() = act.window.decorView.find(CountdownView::class.java).firstOrNull { it.isShown }?.label?.text?.toString()
            advanceClock(13 * 60_000L)
            assertEquals(null, warning())
            advanceClock(70_000L)
            assertTrue(warning().orEmpty(), warning()!!.startsWith("Sleep timer in"))
            // A touch starts the timer again and takes the warning away.
            touch(act, MotionEvent.ACTION_DOWN)
            touch(act, MotionEvent.ACTION_UP)
            advanceClock(500)
            assertEquals(null, warning())
        }
    }

    @Test
    fun aPageSeesAndOpensTheInstalledApps() {
        install("com.example.weather", "Weather", 0xFF3F8AE0.toInt(), Intent.CATEGORY_LAUNCHER)
        repeat(3) { StartGuard(app).autoStart() }
        withSite(addSite()) { act ->
            fun <T> await(block: suspend () -> T): T {
                var result: Result<T>? = null
                act.lifecycleScope.launch { result = runCatching { block() } }
                waitUntil { result != null }
                return result!!.getOrThrow()
            }
            val listed = await { act.apps() }.single().jsonObject
            assertEquals("Weather", listed.getValue("name").jsonPrimitive.content)
            assertEquals("com.example.weather", listed.getValue("packageName").jsonPrimitive.content)
            val id = listed.getValue("id").jsonPrimitive.content
            assertTrue(await { act.appIcon(id, 48) }!!.startsWith("data:image/png;base64,"))
            assertNull(await { act.appIcon("com.example.gone", 48) })
            assertFalse(await { act.launchApp("com.example.gone") })

            // Opened by the page on its own: the restart count stays, or a page could keep resetting it.
            assertTrue(await { act.launchApp(id) })
            assertEquals("com.example.weather", shadowOf(act).nextStartedActivity.component!!.packageName)
            assertFalse(StartGuard(app).autoStart())
            // Opened with a tap: someone is using the device.
            touch(act, MotionEvent.ACTION_DOWN)
            touch(act, MotionEvent.ACTION_UP)
            assertTrue(await { act.launchApp("com.example.weather") })
            assertTrue(StartGuard(app).autoStart())
        }
    }

    @Test
    fun theFourthStartWithinHalfAnHourStartsNothing() {
        addSite()
        repeat(3) { assertTrue(StartGuard(app).autoStart()) }
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                assertTrue(app.startGuard.blocked)
                var started: Intent? = null
                waitUntil { started = shadowOf(act).nextStartedActivity ?: started; started != null }
                assertEquals(MenuActivity::class.java.name, started!!.component!!.className)
                assertTrue(act.isFinishing)
            }
        }
    }

    @Test
    fun theCountForgetsOldStartsAndManualOnes() {
        var now = 1_000_000L
        fun start() = StartGuard(app) { now }.autoStart()
        repeat(3) { assertTrue(start()) }
        assertFalse(start())
        now += StartGuard.WINDOW_MS
        assertTrue(start())
        repeat(2) { start() }
        StartGuard(app) { now }.userStarted()
        repeat(3) { assertTrue(start()) }
    }

    @Test
    fun runningForHalfAnHourClearsTheCount() {
        val id = addSite()
        repeat(3) { StartGuard(app).autoStart() }
        withSite(id) { advanceClock(StartGuard.WINDOW_MS + 1_000) }
        assertTrue(StartGuard(app).autoStart())
    }

    @Test
    fun updatingFromTheFirstDatabaseKeepsTheAlbums() {
        // A database as version 0.10.0 left it.
        val file = app.getDatabasePath("old.db").apply { parentFile!!.mkdirs() }
        val schema = org.json.JSONObject(java.io.File("schemas/io.github.tavca.betterframe.data.AppDatabase/1.json").readText())
            .getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                val table = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = e.optJSONArray("indices")
                for (j in 0 until (indices?.length() ?: 0)) {
                    db.execSQL(indices!!.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            db.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            db.execSQL("INSERT INTO room_master_table VALUES (42, '${schema.getString("identityHash")}')")
            db.execSQL(
                "INSERT INTO albums (name, type, config, videoMode, syncIntervalHours, lastSyncAt, syncState, createdAt) " +
                    "VALUES ('Holidays', 'JSON', '{}', 'INHERIT', 6, 0, 'IDLE', 1)"
            )
            db.version = 1
        }
        runBlocking {
            val db = AppDatabase.create(app, "old.db")
            assertEquals(listOf("Holidays" to AlbumType.JSON), db.albums().all().map { it.name to it.type })
            db.sites().insert(SiteEntity(name = "Calendar", kind = SiteKind.WEB, address = "https://example.com"))
            assertEquals(1, db.sites().observeAll().first().size)
            db.close()
        }
    }
}
