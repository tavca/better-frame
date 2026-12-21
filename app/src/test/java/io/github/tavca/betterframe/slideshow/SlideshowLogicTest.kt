package io.github.tavca.betterframe.slideshow

import io.github.tavca.betterframe.data.CropFocus
import io.github.tavca.betterframe.data.MediaEntity
import io.github.tavca.betterframe.data.PlayRow
import io.github.tavca.betterframe.data.ScaleMode
import io.github.tavca.betterframe.data.ShuffleMode
import io.github.tavca.betterframe.data.SortOrder
import io.github.tavca.betterframe.data.VideoMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.random.Random

class ShufflerTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = LocalDate.of(2026, 6, 15).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun items(n: Int, weight: Float = 1f) = (1..n).map { PlayItem(it.toLong(), "img$it", now - it * day, weight = weight) }

    private fun shuffler(mode: ShuffleMode, seed: Int = 1, sort: SortOrder = SortOrder.DATE_ASC) =
        Shuffler(Random(seed), { now }, ZoneOffset.UTC).apply { config = ShuffleConfig(mode, sort, avoidRepeats = 0) }

    @Test
    fun randomShowsEveryItemOncePerRound() {
        val s = shuffler(ShuffleMode.RANDOM)
        s.setItems(items(50))
        repeat(4) {
            val round = (1..50).map { s.next()!!.id }
            assertEquals(50, round.toSet().size)
        }
    }

    @Test
    fun randomNeverRepeatsAcrossRoundBoundary() {
        for (seed in 0 until 200) {
            val s = shuffler(ShuffleMode.RANDOM, seed)
            s.setItems(items(3))
            var last = -1L
            repeat(30) {
                val id = s.next()!!.id
                assertNotEquals("seed $seed", last, id)
                last = id
            }
        }
    }

    @Test
    fun previousAndNextWalkTheHistory() {
        val s = shuffler(ShuffleMode.RANDOM)
        s.setItems(items(20))
        val shown = (1..5).map { s.next()!!.id }
        assertEquals(shown[3], s.previous()!!.id)
        assertEquals(shown[2], s.previous()!!.id)
        assertEquals(shown[3], s.next()!!.id)
        assertEquals(shown[4], s.next()!!.id)
        assertFalse(s.next()!!.id in shown.takeLast(1))
    }

    @Test
    fun sequentialFollowsSortOrderAndWraps() {
        val s = shuffler(ShuffleMode.SEQUENTIAL, sort = SortOrder.DATE_ASC)
        s.setItems(items(4))
        // Item 4 is the oldest.
        assertEquals(listOf(4L, 3L, 2L, 1L, 4L), (1..5).map { s.next()!!.id })
        val byName = shuffler(ShuffleMode.SEQUENTIAL, sort = SortOrder.NAME_DESC)
        byName.setItems(items(3))
        assertEquals(listOf(3L, 2L, 1L), (1..3).map { byName.next()!!.id })
    }

    @Test
    fun preferNewPicksRecentPhotosMoreOften() {
        val s = Shuffler(Random(7), { now }, ZoneOffset.UTC)
        s.config = ShuffleConfig(ShuffleMode.PREFER_NEW, halfLifeDays = 30, strength = 4, avoidRepeats = 0)
        val fresh = PlayItem(1, "new", now - day)
        val old = PlayItem(2, "old", now - 1000 * day)
        s.setItems(listOf(fresh, old))
        val counts = (1..5000).groupingBy { s.next()!!.id }.eachCount()
        // Weights: new ≈ 1 + 4·2^(-1/30) ≈ 4.9, old ≈ 1 → about 83 % new.
        val share = counts.getValue(1).toDouble() / 5000
        assertTrue("share $share", share in 0.78..0.88)
    }

    @Test
    fun albumWeightsMultiply() {
        val s = shuffler(ShuffleMode.RANDOM, seed = 3)
        s.setItems(listOf(PlayItem(1, "a", now, weight = 3f), PlayItem(2, "b", now, weight = 1f)))
        val counts = (1..8000).groupingBy { s.next()!!.id }.eachCount()
        val share = counts.getValue(1).toDouble() / 8000
        assertTrue("share $share", share in 0.71..0.79)
    }

    @Test
    fun avoidRepeatsKeepsRecentOut() {
        val s = Shuffler(Random(5), { now }, ZoneOffset.UTC)
        s.config = ShuffleConfig(ShuffleMode.PREFER_UNSEEN, avoidRepeats = 5)
        s.setItems(items(10))
        val seq = (1..200).map { s.next()!!.id }
        seq.windowed(6).forEach { w -> assertEquals(w.toString(), 6, w.toSet().size) }
    }

    @Test
    fun onThisDayBoostsSameDateInEarlierYears() {
        val s = Shuffler(Random(11), { now }, ZoneOffset.UTC)
        s.config = ShuffleConfig(ShuffleMode.ON_THIS_DAY, strength = 4)
        val anniversary = PlayItem(1, "a", LocalDate.of(2019, 6, 16).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        val other = PlayItem(2, "b", LocalDate.of(2019, 1, 3).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        assertEquals(21.0, s.weightOf(anniversary), 0.001)
        assertEquals(1.0, s.weightOf(other), 0.001)
    }

    @Test
    fun updatingItemsKeepsCurrentAndDropsRemoved() {
        val s = shuffler(ShuffleMode.SEQUENTIAL)
        s.setItems(items(5))
        val first = s.next()!!
        s.setItems(items(5).filter { it.id != 3L })
        assertEquals(first.id, s.current!!.id)
        val rest = (1..4).map { s.next()!!.id }
        assertFalse(3L in rest)
    }

    @Test
    fun emptyAndSingle() {
        val s = shuffler(ShuffleMode.PREFER_NEW)
        assertEquals(null, s.next())
        s.setItems(items(1))
        assertEquals(1L, s.next()!!.id)
        assertEquals(1L, s.next()!!.id)
    }
}

class PlayableTest {
    private fun row(id: Long, video: Boolean, mode: VideoMode, path: String? = "/f$id") = PlayRow(
        MediaEntity(id = id, albumId = 1, remoteId = "r$id", localPath = path, isVideo = video), 1f, "Album", mode,
    )

    @Test
    fun videosFollowGlobalSettingAndAlbumOverride() {
        val rows = listOf(
            row(1, false, VideoMode.INHERIT),
            row(2, true, VideoMode.INHERIT),
            row(3, true, VideoMode.INCLUDE),
            row(4, true, VideoMode.EXCLUDE),
            row(5, false, VideoMode.INHERIT, path = null),
            row(6, false, VideoMode.INHERIT, path = "/missing"),
        )
        val exists = { p: String -> p != "/missing" }
        assertEquals(listOf(1L, 2L, 3L), Playable.filter(rows, true, exists).map { it.media.id })
        assertEquals(listOf(1L, 3L), Playable.filter(rows, false, exists).map { it.media.id })
    }
}

class ScaleDeciderTest {
    @Test
    fun lostFraction() {
        assertEquals(0.25f, ScaleDecider.lostFraction(4000, 3000, 1920, 1080), 0.001f)
        assertEquals(0.0f, ScaleDecider.lostFraction(1920, 1080, 3840, 2160), 0.001f)
        assertEquals(0.1563f, ScaleDecider.lostFraction(6000, 4000, 1920, 1080), 0.001f) // 3:2 on 16:9
        assertEquals(0.5781f, ScaleDecider.lostFraction(3000, 4000, 1920, 1080), 0.001f) // portrait on landscape
    }

    @Test
    fun smartCropRespectsThreshold() {
        // 4:3 on 16:9 loses 25 %.
        assertFalse(ScaleDecider.shouldCrop(ScaleMode.SMART, 15, 4000, 3000, 1920, 1080))
        assertTrue(ScaleDecider.shouldCrop(ScaleMode.SMART, 30, 4000, 3000, 1920, 1080))
        assertTrue(ScaleDecider.shouldCrop(ScaleMode.SMART, 25, 4000, 3000, 1920, 1080))
        // 3:2 on 16:10 loses ~6 %.
        assertTrue(ScaleDecider.shouldCrop(ScaleMode.SMART, 10, 6000, 4000, 1920, 1200))
        // Portrait on landscape is never cropped in smart mode at sensible thresholds.
        assertFalse(ScaleDecider.shouldCrop(ScaleMode.SMART, 50, 3000, 4000, 1920, 1080))
        assertTrue(ScaleDecider.shouldCrop(ScaleMode.FILL, 0, 3000, 4000, 1920, 1080))
        assertFalse(ScaleDecider.shouldCrop(ScaleMode.FIT, 50, 1920, 1080, 1920, 1080))
    }

    @Test
    fun placement() {
        val fit = ScaleDecider.place(1600, 1200, 1920, 1080, crop = false, focus = CropFocus.CENTER)
        assertEquals(0.9f, fit.scale, 0.0001f)
        assertEquals(240f, fit.dx, 0.01f)
        assertEquals(0f, fit.dy, 0.01f)
        val crop = ScaleDecider.place(1600, 1200, 1920, 1080, crop = true, focus = CropFocus.CENTER)
        assertEquals(1.2f, crop.scale, 0.0001f)
        assertEquals(-180f, crop.dy, 0.01f)
        val top = ScaleDecider.place(1600, 1200, 1920, 1080, crop = true, focus = CropFocus.TOP)
        assertEquals(-72f, top.dy, 0.01f)
    }
}

class NightScheduleTest {
    @Test
    fun overnightAndSameDayRanges() {
        val start = 22 * 60
        val end = 7 * 60
        assertTrue(NightSchedule.isNight(23 * 60, start, end))
        assertTrue(NightSchedule.isNight(3 * 60, start, end))
        assertFalse(NightSchedule.isNight(7 * 60, start, end))
        assertFalse(NightSchedule.isNight(12 * 60, start, end))
        assertTrue(NightSchedule.isNight(13 * 60, 12 * 60, 14 * 60))
        assertFalse(NightSchedule.isNight(13 * 60, 600, 600))
        assertEquals(8 * 60, NightSchedule.minutesUntil(23 * 60, 7 * 60))
        assertEquals(1440, NightSchedule.minutesUntil(60, 60))
    }
}
