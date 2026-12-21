package io.github.tavca.betterframe.robo

import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.data.AlbumConfig
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.MetaMemberEntity
import io.github.tavca.betterframe.data.SyncState
import io.github.tavca.betterframe.data.VideoMode
import io.github.tavca.betterframe.sources.MediaSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import io.github.tavca.betterframe.util.Thumbs
import java.io.File
import kotlin.math.max

/** Runs the real sync engine (HTTP, image processing, Room, files) against a local web server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncEngineRoboTest {
    private lateinit var server: MockWebServer
    private lateinit var routes: MutableMap<String, () -> MockResponse>
    private lateinit var dispatcher: MapDispatcher
    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()

    @Before
    fun setUp() {
        routes = mutableMapOf()
        dispatcher = MapDispatcher(routes)
        server = MockWebServer().apply { this.dispatcher = this@SyncEngineRoboTest.dispatcher; start() }
        // A large landscape photo, a portrait photo and a small one.
        val big = testJpeg(4000, 3000, 200, "big")
        val portrait = testJpeg(1500, 2000, 20, "portrait")
        val small = testJpeg(800, 600, 120, "small")
        routes["/img/big.jpg"] = { jpegResponse(big) }
        routes["/img/portrait.jpg"] = { jpegResponse(portrait) }
        routes["/img/small.jpg"] = { jpegResponse(small) }
        routes["/clip.mp4"] = { MockResponse().setBody("not really a video") }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun feed(vararg entries: String) {
        val body = entries.joinToString(",", "[", "]")
        routes["/feed.json"] = { MockResponse().setHeader("Content-Type", "application/json").setBody(body) }
    }

    private fun album(type: AlbumType, url: String, videoMode: VideoMode = VideoMode.INHERIT): Long = runBlocking {
        val cfg = MediaSource.json.encodeToString(AlbumConfig.serializer(), AlbumConfig(url = url))
        app.db.albums().insert(AlbumEntity(name = "Test", type = type, config = cfg, videoMode = videoMode))
    }

    @Test
    fun downloadsResizesAndTracksJsonFeed() = runBlocking {
        feed(
            """{"url": "img/big.jpg", "date": "2020-01-02T03:04:05Z", "title": "Big"}""",
            """"img/portrait.jpg"""",
            """"img/small.jpg"""",
        )
        val id = album(AlbumType.JSON, server.url("/feed.json").toString())
        app.sync.sync(id)

        val rows = app.db.media().forAlbum(id).sortedBy { it.remoteId }
        assertEquals(3, rows.size)
        rows.forEach { row ->
            val path = assertNotNull(row.localPath).let { row.localPath!! }
            assertTrue("file for ${row.remoteId}", File(path).exists())
            assertTrue("blur for ${row.remoteId}", File(row.blurPath!!).exists())
            val thumb = Thumbs.fileFor(path)
            assertTrue("thumbnail for ${row.remoteId}", thumb.exists())
            val t = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(thumb.absolutePath, t)
            assertTrue("thumbnail is small", minOf(t.outWidth, t.outHeight) <= Thumbs.EDGE)
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            assertEquals(row.width, opts.outWidth)
            assertEquals(row.height, opts.outHeight)
            assertTrue("stored at most screen size", max(opts.outWidth, opts.outHeight) <= app.sync.maxEdge)
        }
        val big = rows.first { it.remoteId.endsWith("big.jpg") }
        assertEquals(app.sync.maxEdge, big.width)
        assertEquals(app.sync.maxEdge * 3 / 4, big.height)
        assertEquals("Big", big.title)
        assertEquals(1577934245000L, big.dateTaken)
        val small = rows.first { it.remoteId.endsWith("small.jpg") }
        assertEquals(800, small.width)

        val album = app.db.albums().get(id)!!
        assertEquals(SyncState.OK, album.syncState)
        assertTrue(album.lastSyncAt > 0)

        // Removing a photo upstream removes it locally, files included.
        feed(""""img/big.jpg"""", """"img/small.jpg"""")
        val portraitFile = File(rows.first { it.remoteId.endsWith("portrait.jpg") }.localPath!!)
        app.sync.sync(id)
        assertEquals(2, app.db.media().forAlbum(id).size)
        assertFalse(portraitFile.exists())
        assertFalse(Thumbs.fileFor(portraitFile.absolutePath).exists())

        // A second sync downloads nothing again.
        val before = dispatcher.requests.count { it.contains("/img/") }
        app.sync.sync(id)
        assertEquals(before, dispatcher.requests.count { it.contains("/img/") })
    }

    @Test
    fun excludedVideosAreNotDownloaded() = runBlocking {
        feed(""""img/small.jpg"""", """{"url": "clip.mp4", "type": "video"}""")
        val id = album(AlbumType.JSON, server.url("/feed.json").toString(), VideoMode.EXCLUDE)
        app.sync.sync(id)
        val rows = app.db.media().forAlbum(id)
        assertEquals(1, rows.size)
        assertFalse(rows[0].isVideo)
        assertFalse(dispatcher.requests.any { it.contains("clip.mp4") })
    }

    @Test
    fun brokenItemsAreCountedButDoNotStopTheSync() = runBlocking {
        feed(""""img/small.jpg"""", """"img/missing.jpg"""")
        val id = album(AlbumType.JSON, server.url("/feed.json").toString())
        app.sync.sync(id)
        val rows = app.db.media().forAlbum(id)
        assertEquals(2, rows.size)
        assertEquals(1, rows.count { it.localPath != null })
        assertEquals(1, rows.first { it.localPath == null }.failures)
        val album = app.db.albums().get(id)!!
        assertEquals(SyncState.OK, album.syncState)
        assertTrue(album.syncMessage!!.contains("1 of 1 downloads failed") || album.syncMessage!!.contains("failed"))
    }

    @Test
    fun feedErrorsAreShownOnTheAlbum() = runBlocking {
        val id = album(AlbumType.JSON, server.url("/nope.json").toString())
        runCatching { app.sync.sync(id) }
        val album = app.db.albums().get(id)!!
        assertEquals(SyncState.ERROR, album.syncState)
        assertTrue(album.syncMessage!!, album.syncMessage!!.contains("404"))
    }

    @Test
    fun rssAndWebDavSources() = runBlocking {
        routes["/feed.rss"] = {
            MockResponse().setBody(
                """<?xml version="1.0"?><rss version="2.0"><channel><item><title>A</title>
                   <enclosure url="/img/small.jpg" type="image/jpeg"/></item></channel></rss>"""
            )
        }
        val rss = album(AlbumType.RSS, server.url("/feed.rss").toString())
        app.sync.sync(rss)
        assertEquals(1, app.db.media().forAlbum(rss).count { it.localPath != null })

        routes["/dav/"] = {
            MockResponse().setResponseCode(207).setBody(
                """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">
                   <d:response><d:href>/dav/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
                   <d:response><d:href>/dav/sub/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
                   <d:response><d:href>/img/big.jpg</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontenttype>image/jpeg</d:getcontenttype><d:getetag>"1"</d:getetag></d:prop></d:propstat></d:response>
                   <d:response><d:href>/dav/notes.txt</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontenttype>text/plain</d:getcontenttype></d:prop></d:propstat></d:response>
                   </d:multistatus>"""
            )
        }
        routes["/dav/sub/"] = {
            MockResponse().setResponseCode(207).setBody(
                """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">
                   <d:response><d:href>/dav/sub/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
                   <d:response><d:href>/img/portrait.jpg</d:href><d:propstat><d:prop><d:resourcetype/></d:prop></d:propstat></d:response>
                   </d:multistatus>"""
            )
        }
        val dav = album(AlbumType.WEBDAV, server.url("/dav/").toString())
        app.sync.sync(dav)
        val rows = app.db.media().forAlbum(dav)
        assertEquals(2, rows.count { it.localPath != null })
        assertTrue(dispatcher.requests.any { it.startsWith("PROPFIND /dav/sub/") })
    }

    @Test
    fun metaAlbumCombinesMembersWithWeights() = runBlocking {
        feed(""""img/small.jpg"""", """"img/big.jpg"""")
        val a = album(AlbumType.JSON, server.url("/feed.json").toString())
        routes["/feed2.json"] = { MockResponse().setBody("""["img/portrait.jpg"]""") }
        val b = album(AlbumType.JSON, server.url("/feed2.json").toString())
        val meta = app.db.albums().insert(AlbumEntity(name = "Both", type = AlbumType.META))
        app.db.albums().setMembers(meta, listOf(MetaMemberEntity(meta, a, 1f), MetaMemberEntity(meta, b, 3f)))
        app.sync.sync(meta) // syncs both members
        val rows = app.db.media().observePlayableMeta(meta).first()
        assertEquals(3, rows.size)
        assertEquals(3f, rows.first { it.media.albumId == b }.weight)
        assertEquals(1f, rows.first { it.media.albumId == a }.weight)
    }

    @Test
    fun storageLimitEvictsOldestFirst() = runBlocking {
        feed(
            """{"url": "img/big.jpg", "date": "2010-01-01"}""",
            """{"url": "img/portrait.jpg", "date": "2015-01-01"}""",
            """{"url": "img/small.jpg", "date": "2024-01-01"}""",
        )
        val id = album(AlbumType.JSON, server.url("/feed.json").toString())
        app.sync.sync(id)
        val rows = app.db.media().forAlbum(id)
        val newest = rows.first { it.remoteId.endsWith("small.jpg") }
        app.sync.enforceStorageLimit(0) // no limit: nothing happens
        assertEquals(3, app.db.media().forAlbum(id).count { it.localPath != null })

        app.sync.enforceStorageLimitBytes(newest.sizeBytes + 1)
        val after = app.db.media().forAlbum(id)
        assertEquals(listOf(newest.id), after.filter { it.localPath != null }.map { it.id })
        after.filter { it.id != newest.id }.forEach { row ->
            assertTrue(row.evicted)
            assertFalse(File(rows.first { it.id == row.id }.localPath!!).exists())
        }
        // Evicted photos are not downloaded again by the next sync.
        val before = dispatcher.requests.size
        app.sync.sync(id)
        assertEquals(before + 1, dispatcher.requests.size) // only the feed
    }
}
