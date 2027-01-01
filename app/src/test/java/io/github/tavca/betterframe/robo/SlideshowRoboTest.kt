package io.github.tavca.betterframe.robo

import android.app.AlarmManager
import android.content.Intent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.AppSettings
import io.github.tavca.betterframe.data.InfoMode
import io.github.tavca.betterframe.data.MediaEntity
import io.github.tavca.betterframe.data.NightMode
import io.github.tavca.betterframe.data.ScaleMode
import io.github.tavca.betterframe.data.ShuffleMode
import io.github.tavca.betterframe.data.SortOrder
import io.github.tavca.betterframe.data.TimerAction
import io.github.tavca.betterframe.data.Transition
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.data.OverlayPosition
import io.github.tavca.betterframe.slideshow.SlideLayer
import io.github.tavca.betterframe.slideshow.SlideshowActivity
import io.github.tavca.betterframe.slideshow.WakeReceiver
import io.github.tavca.betterframe.sync.MediaProcessor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-mdpi")
class SlideshowRoboTest {
    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    /** Creates an album with real processed photos on disk (no network). */
    private fun albumWithPhotos(sizes: List<Pair<Int, Int>>): Long {
        val id = runBlocking { app.db.albums().insert(AlbumEntity(name = "Holidays", type = AlbumType.JSON)) }
        seedPhotos(app, id, sizes)
        return id
    }

    private fun mediaIds(albumId: Long) = runBlocking { app.db.media().forAlbum(albumId).sortedBy { it.title }.map { it.id } }

    private fun <T : View> ViewGroup.find(cls: Class<T>): List<T> {
        val out = mutableListOf<T>()
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (cls.isInstance(c)) out += cls.cast(c)!!
            if (c is ViewGroup) out += c.find(cls)
        }
        return out
    }

    private fun visibleLayer(act: SlideshowActivity): SlideLayer? =
        (act.window.decorView as ViewGroup).find(SlideLayer::class.java)
            .filter { it.visibility == View.VISIBLE && it.bitmap != null }
            .maxByOrNull { it.translationZ }

    private fun texts(act: SlideshowActivity) =
        (act.window.decorView as ViewGroup).find(TextView::class.java).filter { it.isShown }.map { it.text.toString() }

    @Test
    fun opensOverviewWhenNoAlbumIsSelected() {
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                waitUntil { act.isFinishing }
                assertEquals(MenuActivity::class.java.name, shadowOf(act).nextStartedActivity.component!!.className)
            }
        }
    }

    @Test
    fun emptyAlbumExplainsAndMenuOpensOverview() {
        val id = runBlocking { app.db.albums().insert(AlbumEntity(name = "Garden", type = AlbumType.WEBDAV)) }
        runBlocking { app.settings.update { it.copy(currentAlbumId = id) } }
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                waitUntil { texts(act).any { it.contains("Nothing to show yet") } }
                assertTrue(texts(act).any { it.contains("open the albums") })
                screenshot(act.window.decorView, "slideshow-empty-album")
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU))
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU))
                assertEquals(MenuActivity::class.java.name, shadowOf(act).nextStartedActivity.component!!.className)
                assertTrue(!act.isFinishing)
            }
        }
    }

    @Test
    fun controlBarUsesMaterialIconsAndOpensAlbums() {
        val id = albumWithPhotos(listOf(1920 to 1080))
        runBlocking { app.settings.update { it.copy(currentAlbumId = id, transition = Transition.NONE, showClock = true, clockPosition = OverlayPosition.BOTTOM_LEFT) } }
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                waitUntil { visibleLayer(act) != null }
                // A tap shows the control bar.
                val root = act.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                val down = android.os.SystemClock.uptimeMillis()
                root.dispatchTouchEvent(android.view.MotionEvent.obtain(down, down, android.view.MotionEvent.ACTION_DOWN, 400f, 200f, 0))
                root.dispatchTouchEvent(android.view.MotionEvent.obtain(down, down + 50, android.view.MotionEvent.ACTION_UP, 400f, 200f, 0))
                advanceClock(400)
                waitUntil { texts(act).any { it == "Library" } }
                screenshot(act.window.decorView, "slideshow-controls")
                val albums = (act.window.decorView as ViewGroup).find(android.widget.Button::class.java).first { it.isShown && it.text == "Library" }
                albums.performClick()
                assertEquals(MenuActivity::class.java.name, shadowOf(act).nextStartedActivity.component!!.className)
            }
        }
    }

    @Test
    fun pinnedPhotoStaysUntilUnpinned() {
        val id = albumWithPhotos(listOf(1920 to 1080, 1600 to 900, 1280 to 720))
        val ids = mediaIds(id)
        runBlocking {
            app.settings.update {
                it.copy(currentAlbumId = id, pinnedMediaId = ids[1], transition = Transition.NONE, shuffle = ShuffleMode.SEQUENTIAL,
                    sortOrder = SortOrder.DATE_ASC, infoMode = InfoMode.ALWAYS, slideSeconds = 5)
            }
        }
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                waitUntil { texts(act).any { it.contains("Photo 2") } }
                assertTrue(texts(act).any { it == "Showing one photo" })
                screenshot(act.window.decorView, "slideshow-pinned")
                // Neither the timer nor the remote moves on.
                advanceClock(20_000)
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT))
                advanceClock(1_000)
                assertTrue(texts(act).any { it.contains("Photo 2") })
            }
            // "Back to slideshow" clears the pin; the slideshow carries on.
            runBlocking { app.settings.update { it.copy(pinnedMediaId = 0) } }
            sc.onActivity { act ->
                waitUntil { texts(act).none { it == "Showing one photo" } }
                waitUntil {
                    advanceClock(1_000)
                    texts(act).none { it.contains("Photo 2") }
                }
            }
        }
    }

    @Test
    fun startsAtTheChosenPhoto() {
        val id = albumWithPhotos(listOf(1920 to 1080, 1600 to 900, 1280 to 720))
        val ids = mediaIds(id)
        runBlocking {
            app.settings.update {
                it.copy(currentAlbumId = id, transition = Transition.NONE, shuffle = ShuffleMode.SEQUENTIAL,
                    sortOrder = SortOrder.DATE_ASC, infoMode = InfoMode.ALWAYS, slideSeconds = 5)
            }
        }
        val intent = android.content.Intent(app, SlideshowActivity::class.java).putExtra(SlideshowActivity.EXTRA_START_MEDIA, ids[2])
        ActivityScenario.launch<SlideshowActivity>(intent).use { sc ->
            sc.onActivity { act ->
                waitUntil { texts(act).any { it.contains("Photo 3") } }
                // In order, the slideshow continues after the chosen photo (wrapping to the first).
                advanceClock(5_500)
                waitUntil { texts(act).any { it.contains("Photo 1") } }
            }
        }
    }

    @Test
    fun playsAlbumWithSmartCropBlurAndOverlays() {
        // 4:3 (loses 25 % on 16:9 → fitted with blur), 3:2 (loses 16 % → fitted at 15 %), 16:9 (fills).
        val id = albumWithPhotos(listOf(2400 to 1800, 3000 to 2000, 1920 to 1080))
        runBlocking {
            app.settings.update {
                it.copy(
                    currentAlbumId = id, transition = Transition.NONE, shuffle = ShuffleMode.SEQUENTIAL,
                    sortOrder = SortOrder.DATE_ASC, scaleMode = ScaleMode.SMART, maxCropPercent = 15,
                    blurBackground = true, showClock = true, infoMode = InfoMode.ALWAYS, slideSeconds = 10,
                )
            }
        }
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                waitUntil { visibleLayer(act) != null }
                val first = visibleLayer(act)!!
                assertEquals(View.VISIBLE, first.blur.visibility) // fitted 4:3 → blurred background
                assertTrue(texts(act).any { it.contains("Photo 1") && it.contains("Holidays") })
                screenshot(act.window.decorView, "slideshow-fit-with-blur")

                // Right on the remote → next photo.
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT))
                waitUntil { texts(act).any { it.contains("Photo 2") } }

                // The timer moves on by itself.
                advanceClock(10_500)
                waitUntil { texts(act).any { it.contains("Photo 3") } }
                val third = visibleLayer(act)!!
                assertEquals(View.GONE, third.blur.visibility) // 16:9 fills, no background needed
                screenshot(act.window.decorView, "slideshow-fill")

                // Left goes back through the history.
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
                waitUntil { texts(act).any { it.contains("Photo 2") } }

                // OK pauses: the clock no longer advances the slides.
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
                waitUntil { texts(act).any { it == "Paused" } }
                advanceClock(30_000)
                assertTrue(texts(act).any { it.contains("Photo 2") })
            }
        }
    }

    @Test
    fun smartCropFillsWhenLittleIsLost() {
        val id = albumWithPhotos(listOf(3000 to 2000))
        runBlocking {
            app.settings.update { it.copy(currentAlbumId = id, transition = Transition.NONE, maxCropPercent = 20, scaleMode = ScaleMode.SMART) }
        }
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                waitUntil { visibleLayer(act) != null }
                assertEquals(View.GONE, visibleLayer(act)!!.blur.visibility)
                screenshot(act.window.decorView, "slideshow-smart-crop")
            }
        }
    }

    @Test
    fun crossfadeTransitionCompletes() {
        val id = albumWithPhotos(listOf(1920 to 1080, 1600 to 900))
        runBlocking {
            app.settings.update { it.copy(currentAlbumId = id, transition = Transition.FADE, transitionMillis = 600, slideSeconds = 5) }
        }
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                waitUntil { visibleLayer(act) != null }
                val before = visibleLayer(act)!!.bitmap
                advanceClock(5_200)
                waitUntil(timeoutMs = 10_000) {
                    advanceClock(100)
                    val layers = (act.window.decorView as ViewGroup).find(SlideLayer::class.java)
                    layers.count { it.visibility == View.VISIBLE } == 1 && visibleLayer(act)?.bitmap.let { it != null && it !== before }
                }
                val layer = visibleLayer(act)!!
                assertEquals(1f, layer.alpha)
                assertNotEquals(before, layer.bitmap)
            }
        }
    }

    @Test
    fun nightScheduleBlacksOutAndKeyWakes() {
        val id = albumWithPhotos(listOf(1920 to 1080))
        runBlocking {
            app.settings.update {
                // A night that is always active.
                it.copy(currentAlbumId = id, nightEnabled = true, nightStartMinutes = 0, nightEndMinutes = 1439, transition = Transition.NONE)
            }
        }
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                waitUntil { act.window.attributes.screenBrightness == 0f }
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
                waitUntil { act.window.attributes.screenBrightness < 0f }
            }
            sc.moveToState(Lifecycle.State.DESTROYED)
        }
    }

    private val minute = 60_000L

    private fun keepsScreenOn(act: SlideshowActivity) =
        act.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    private fun isBlack(act: SlideshowActivity) = act.window.attributes.screenBrightness == 0f

    private fun press(act: SlideshowActivity, key: Int) {
        act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    /** Runs [block] on a slideshow with one photo; [change] sets the timer and night schedule. */
    private fun withSlideshow(change: (AppSettings) -> AppSettings, block: (SlideshowActivity) -> Unit) {
        val id = albumWithPhotos(listOf(1920 to 1080))
        runBlocking { app.settings.update { change(it.copy(currentAlbumId = id, slideSeconds = 3600, transition = Transition.NONE)) } }
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                waitUntil { visibleLayer(act) != null }
                block(act)
            }
            sc.moveToState(Lifecycle.State.DESTROYED)
        }
    }

    private fun minuteOfDay(offset: Int): Int {
        val cal = java.util.Calendar.getInstance()
        return (cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE) + offset + 1440) % 1440
    }

    private fun wakeAlarms() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        .filter { a -> a.operation?.let { shadowOf(it).savedIntent.component?.className } == WakeReceiver::class.java.name }

    @Test
    fun withoutSleepTimerTheSlideshowKeepsRunning() = withSlideshow({ it }) { act ->
        advanceClock(300 * minute)
        assertFalse(isBlack(act))
        assertTrue(keepsScreenOn(act))
    }

    @Test
    fun sleepTimerBlacksOutAndInputStartsItAgain() = withSlideshow({ it.copy(timerMinutes = 15) }) { act ->
        advanceClock(13 * minute)
        assertFalse(isBlack(act))
        press(act, KeyEvent.KEYCODE_INFO) // starts the time again
        advanceClock(13 * minute)
        assertFalse(isBlack(act))
        advanceClock(3 * minute)
        assertTrue(isBlack(act))
        assertTrue(keepsScreenOn(act))
        advanceClock(60 * minute)
        assertTrue(isBlack(act))
        // A key only wakes the frame; it does not also open the albums.
        press(act, KeyEvent.KEYCODE_MENU)
        assertFalse(isBlack(act))
        assertNull(shadowOf(act).nextStartedActivity)
        // And the timer runs again; a touch wakes too.
        advanceClock(16 * minute)
        assertTrue(isBlack(act))
        val down = android.os.SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            act.dispatchTouchEvent(MotionEvent.obtain(down, down, action, 400f, 200f, 0))
        }
        assertFalse(isBlack(act))
    }

    @Test
    fun sleepTimerLetsTheScreenTurnOffUntilSomeoneTurnsItOn() =
        withSlideshow({ it.copy(timerMinutes = 15, timerAction = TimerAction.SLEEP) }) { act ->
            assertTrue(keepsScreenOn(act))
            advanceClock(16 * minute)
            assertFalse(keepsScreenOn(act))
            assertTrue(wakeAlarms().isEmpty()) // no night schedule, so nothing wakes it
            act.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(keepsScreenOn(act))
            assertFalse(isBlack(act))
        }

    @Test
    fun sleepTimerWithNightScheduleWakesAtTheEndOfTheNight() = withSlideshow({
        it.copy(timerMinutes = 15, timerAction = TimerAction.SLEEP, nightEnabled = true,
            nightStartMinutes = minuteOfDay(120), nightEndMinutes = minuteOfDay(180))
    }) { act ->
        assertTrue(wakeAlarms().isEmpty())
        advanceClock(16 * minute)
        assertFalse(keepsScreenOn(act))
        assertEquals(1, wakeAlarms().size)
        press(act, KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(keepsScreenOn(act))
        assertTrue(wakeAlarms().isEmpty())
    }

    @Test
    fun sleepTimerIsDarkerThanADimNightAndTheMorningEndsBoth() = withSlideshow({
        it.copy(timerMinutes = 15, nightEnabled = true, nightMode = NightMode.DIM,
            nightStartMinutes = minuteOfDay(-60), nightEndMinutes = minuteOfDay(40))
    }) { act ->
        assertEquals(0.01f, act.window.attributes.screenBrightness, 0.001f)
        advanceClock(16 * minute)
        assertTrue(isBlack(act))
        // Robolectric does not move java.util.Calendar, so end the night by moving its end into the past.
        runBlocking { app.settings.update { it.copy(nightEndMinutes = minuteOfDay(-5)) } }
        waitUntil { act.window.attributes.screenBrightness < 0f }
    }

    @Test
    fun rotatingRepositionsThePhoto() {
        val id = albumWithPhotos(listOf(1600 to 1200))
        runBlocking {
            app.settings.update { it.copy(currentAlbumId = id, transition = Transition.NONE, scaleMode = ScaleMode.FIT) }
        }
        val controller = Robolectric.buildActivity(SlideshowActivity::class.java).setup()
        val act = controller.get()
        waitUntil { visibleLayer(act) != null }
        // Rotate to portrait: the activity handles the change itself and is not recreated.
        RuntimeEnvironment.setQualifiers("w540dp-h960dp-port")
        controller.configurationChange(android.content.res.Configuration(RuntimeEnvironment.getApplication().resources.configuration))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        // On a device the new window size is laid out only after onConfigurationChanged has run
        // (and often after anything it posted); Robolectric does not resize, so do it here.
        val decor = act.window.decorView
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(540, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, 540, 960)
        val layer = visibleLayer(act)!!
        val bmp = layer.bitmap!!
        val v = FloatArray(9)
        fun shown(): Pair<Float, Float> {
            layer.image.imageMatrix.getValues(v)
            return bmp.width * v[android.graphics.Matrix.MSCALE_X] to bmp.height * v[android.graphics.Matrix.MSCALE_Y]
        }
        // A 4:3 photo fitted into 540×960: full width, centred vertically.
        waitUntil { layer.width == 540 && layer.height == 960 && kotlin.math.abs(shown().first - 540f) < 1f }
        val (_, shownH) = shown()
        assertEquals(0f, v[android.graphics.Matrix.MTRANS_X], 1f)
        assertEquals((960f - shownH) / 2f, v[android.graphics.Matrix.MTRANS_Y], 1f)
        screenshot(act.window.decorView, "slideshow-rotated")
        controller.pause().stop().destroy()
    }
}

/** The slideshow on the oldest supported Android version (5.0). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21], qualifiers = "w640dp-h360dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class SlideshowApi21RoboTest {
    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Test
    fun startsAndPlaysOnLollipop() {
        val id = runBlocking {
            val id = app.db.albums().insert(AlbumEntity(name = "Old device", type = AlbumType.JSON))
            val dir = app.sync.albumDir(id).apply { mkdirs() }
            val f = File(dir, "a.jpg").apply { writeBytes(ByteArray(10)) }
            app.db.media().insertAll(listOf(MediaEntity(albumId = id, remoteId = "a", localPath = f.absolutePath, width = 1920, height = 1080)))
            app.settings.update { it.copy(currentAlbumId = id, showClock = true, transition = Transition.KEN_BURNS, timerMinutes = 15) }
            id
        }
        assertNotNull(id)
        ActivityScenario.launch(SlideshowActivity::class.java).use { sc ->
            sc.onActivity { act ->
                // Legacy graphics cannot decode real JPEGs; the activity must still run without crashing.
                waitUntil { true }
                advanceClock(20_000)
                waitUntil { act.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
                act.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
                advanceClock(1_000)
                // The sleep timer, and the screen coming on, work here too.
                advanceClock(16 * 60_000L)
                assertEquals(0f, act.window.attributes.screenBrightness, 0f)
                act.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
                waitUntil { act.window.attributes.screenBrightness < 0f }
            }
        }
        ActivityScenario.launch(MenuActivity::class.java).use { sc ->
            sc.onActivity { act -> waitUntil { act.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) } }
        }
    }
}
