package io.github.tavca.betterframe.settings

import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumSort
import io.github.tavca.betterframe.data.SiteEntity
import io.github.tavca.betterframe.data.SiteKind
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.AlbumWithCount
import io.github.tavca.betterframe.data.MediaEntity
import io.github.tavca.betterframe.data.PlayRow
import io.github.tavca.betterframe.data.VideoMode
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OverviewLogicTest {
    private fun album(id: Long, name: String, created: Long, latest: Long, count: Int, videos: Int = 0) =
        AlbumWithCount(AlbumEntity(id = id, name = name, type = AlbumType.JSON, createdAt = created), count, 0, videos, latest)

    private val albums = listOf(
        album(1, "garden", created = 300, latest = 50, count = 10),
        album(2, "Beach", created = 100, latest = 900, count = 400),
        album(3, "Art", created = 200, latest = 0, count = 0),
    )

    private fun names(sort: AlbumSort) = sortAlbums(albums, sort).map { it.album.name }

    @Test
    fun sorting() {
        assertEquals(listOf("Beach", "garden", "Art"), names(AlbumSort.UPDATED))
        assertEquals(listOf("garden", "Art", "Beach"), names(AlbumSort.ADDED))
        assertEquals(listOf("Art", "Beach", "garden"), names(AlbumSort.NAME)) // case-insensitive
        assertEquals(listOf("Beach", "garden", "Art"), names(AlbumSort.COUNT))
    }

    private fun resources(locale: Locale): Resources {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(context.resources.configuration).apply { setLocale(locale) }
        return context.createConfigurationContext(config).resources
    }

    @Test
    fun counts() {
        Locale.setDefault(Locale.US)
        val res = resources(Locale.US)
        assertEquals("No photos yet", countText(res, album(1, "a", 0, 0, 0)))
        assertEquals("1 photo", countText(res, album(1, "a", 0, 0, 1)))
        assertEquals("2 videos", countText(res, album(1, "a", 0, 0, 2, videos = 2)))
        assertEquals("1,032 photos · 14 videos", countText(res, album(1, "a", 0, 0, 1046, videos = 14)))
    }

    @Test
    fun countsInOtherLanguages() {
        assertEquals("1 Foto", countText(resources(Locale.GERMAN), album(1, "a", 0, 0, 1)))
        assertEquals("2 Videos", countText(resources(Locale.GERMAN), album(1, "a", 0, 0, 2, videos = 2)))
        // Polish and Russian have several plural forms.
        val pl = resources(Locale.forLanguageTag("pl"))
        assertEquals("1 zdjęcie", countText(pl, album(1, "a", 0, 0, 1)))
        assertEquals("3 zdjęcia", countText(pl, album(1, "a", 0, 0, 3)))
        assertEquals("5 zdjęć", countText(pl, album(1, "a", 0, 0, 5)))
        val ru = resources(Locale.forLanguageTag("ru"))
        assertEquals("21 фото", countText(ru, album(1, "a", 0, 0, 21)))
    }

    private fun row(id: Long, y: Int, m: Int, d: Int) = PlayRow(
        MediaEntity(id = id, albumId = 1, remoteId = "r$id",
            dateTaken = LocalDate.of(y, m, d).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()),
        1f, "Album", VideoMode.INHERIT,
    )

    @Test
    fun groupsPhotosByMonthNewestFirst() {
        val photos = listOf(row(1, 2025, 12, 13), row(2, 2025, 12, 2), row(3, 2025, 11, 30), row(4, 2024, 12, 24))
        val groups = groupByMonth(photos, Locale.ENGLISH)
        assertEquals(listOf("December 2025", "November 2025", "December 2024"), groups.map { it.first })
        assertEquals(listOf(1L, 2L), groups[0].second.map { it.media.id })
    }

    @Test
    fun monthHeadersFollowTheLanguage() {
        val photos = listOf(row(1, 2025, 12, 13))
        fun header(tag: String): String {
            val locale = Locale.forLanguageTag(tag)
            return groupByMonth(photos, locale, android.text.format.DateFormat.getBestDateTimePattern(locale, "LLLLyyyy")).single().first
        }
        assertEquals("Dezember 2025", header("de"))
        assertEquals("2025年12月", header("ja"))
    }

    @Test
    fun websitesAreSortedAmongTheAlbums() {
        val site = SiteEntity(id = 1, name = "aaa calendar", kind = SiteKind.WEB, address = "https://example.com", createdAt = Long.MAX_VALUE)
        fun names(sort: AlbumSort) = sortLibrary(albums, listOf(site), sort).map { it.name }
        assertEquals("aaa calendar", names(AlbumSort.NAME).first())
        assertEquals("aaa calendar", names(AlbumSort.ADDED).first())
        assertEquals("aaa calendar", names(AlbumSort.UPDATED).first())
        assertEquals("aaa calendar", names(AlbumSort.COUNT).last())
        assertEquals(sortAlbums(albums, AlbumSort.NAME).map { it.album.name }, names(AlbumSort.NAME).drop(1))
    }
}
