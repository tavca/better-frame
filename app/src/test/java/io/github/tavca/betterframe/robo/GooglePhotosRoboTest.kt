package io.github.tavca.betterframe.robo

import androidx.test.core.app.ApplicationProvider
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AlbumConfig
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.MediaEntity
import io.github.tavca.betterframe.data.SyncState
import io.github.tavca.betterframe.data.VideoMode
import io.github.tavca.betterframe.sources.MediaSource
import io.github.tavca.betterframe.sources.googleAnswer
import io.github.tavca.betterframe.sources.googleItem
import io.github.tavca.betterframe.sources.googlePage
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.URLDecoder

/** Reads made-up shared albums from a local server that answers like Google Photos. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GooglePhotosRoboTest {
    /** A request the fake server cannot answer would otherwise wait for several long timeouts. */
    @get:Rule
    val timeout: Timeout = Timeout.seconds(40)

    private lateinit var server: MockWebServer
    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()
    private val requests = mutableListOf<String>()
    private val photo = testJpeg(800, 600, 120, "small")

    /** Answers to the list request, by the token asked for ("" for the first batch). */
    private var batches: Map<String, () -> MockResponse> = emptyMap()
    private var page: () -> MockResponse = { MockResponse().setResponseCode(404) }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val kind = path.substringBefore('?').trim('/').substringBefore('/')
                synchronized(requests) { requests += kind }
                return when (kind) {
                    "short" -> MockResponse().setResponseCode(302).setHeader("Location", "/share/AF1QipAlbum?key=Secret")
                    "share" -> page()
                    "img" -> jpegResponse(photo)
                    "_" -> {
                        val body = URLDecoder.decode(request.body.readUtf8(), "UTF-8")
                        assertTrue(body, body.contains("AF1QipAlbum") && body.contains("Secret"))
                        val token = Regex("""AF1QipAlbum\\",(?:null|\\"(\w+)\\")""").find(body)?.groupValues?.get(1)
                        batches[token]?.invoke() ?: MockResponse().setResponseCode(400)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun items(range: IntRange) = range.map { googleItem("p$it", base = server.url("/img/").toString()) }
    private fun answer(items: List<String>, next: String, total: Int) = { MockResponse().setBody(googleAnswer(items, next, total)) }
    private fun count(kind: String) = synchronized(requests) { requests.count { it == kind } }

    private fun source() =
        MediaSource.create(AlbumType.GOOGLE_PHOTOS, AlbumConfig(url = server.url("/short/x").toString()), app.sync.sourceContext())

    @Test
    fun followsEveryBatch() = runBlocking {
        batches = mapOf(
            "" to answer(items(1..300), "T2", 700),
            "T2" to answer(items(301..600), "T3", 700),
            "T3" to answer(items(601..700), "", 700),
        )
        val source = source()
        assertEquals((1..700).map { "AF1Qip_p$it" }, source.list().map { it.remoteId })
        assertNull(source.warning)
        assertEquals("Made-up album", source.suggestedName)
        assertEquals("the large page is not needed", 0, count("share"))
    }

    @Test
    fun totalMayBeSlightlyOff() = runBlocking {
        batches = mapOf("" to answer(items(1..18), "", 19))
        source().let { it.list(); assertNull(it.warning) }
        batches = mapOf("" to answer(items(1..18), "", 100))
        source().let { it.list(); assertNotNull(it.warning) }
        Unit
    }

    @Test
    fun retriesWhenGoogleIsBusy() = runBlocking {
        var tries = 0
        batches = mapOf(
            "" to answer(items(1..3), "T2", 5),
            "T2" to { if (tries++ == 0) MockResponse().setResponseCode(429) else answer(items(4..5), "", 5)() },
        )
        val source = source()
        assertEquals(5, source.list().size)
        assertNull(source.warning)
        assertEquals(2, tries)
    }

    @Test
    fun stopsWhenTokensRepeat() = runBlocking {
        batches = mapOf("" to answer(items(1..3), "T2", 9), "T2" to answer(items(1..3), "T2", 9))
        val source = source()
        assertEquals(3, source.list().size)
        assertNotNull(source.warning)
        assertEquals(2, count("_"))
    }

    @Test
    fun fallsBackToThePage() = runBlocking {
        page = { MockResponse().setBody(googlePage(items(1..3), "", 3)) }
        source().let { assertEquals(3, it.list().size); assertNull("the page has all of a small album", it.warning) }
        page = { MockResponse().setBody(googlePage(items(1..3), "T2", 9)) }
        source().let { assertEquals(3, it.list().size); assertNotNull(it.warning) }
        Unit
    }

    @Test
    fun incompleteListsDeleteNothing() = runBlocking {
        val cfg = MediaSource.json.encodeToString(AlbumConfig.serializer(), AlbumConfig(url = server.url("/short/x").toString()))
        val id = app.db.albums().insert(AlbumEntity(name = "Test", type = AlbumType.GOOGLE_PHOTOS, config = cfg, videoMode = VideoMode.EXCLUDE))
        batches = mapOf("" to answer(items(1..2), "T2", 3), "T2" to answer(items(3..3), "", 3))
        app.sync.sync(id)
        val files = app.db.media().forAlbum(id).map { File(it.localPath!!) }
        assertEquals(3, files.size)

        // The second batch fails: the third photo stays, and the new one is added.
        batches = mapOf("" to answer(items(2..2) + items(4..4), "T2", 4))
        app.sync.sync(id)
        val rows = app.db.media().forAlbum(id)
        assertEquals(listOf("p1", "p2", "p3", "p4"), rows.map { it.remoteId.substringAfter('_') }.sorted())
        assertTrue(rows.all { it.localPath != null && File(it.localPath!!).exists() })
        val album = app.db.albums().get(id)!!
        assertEquals(SyncState.OK, album.syncState)
        assertEquals(app.getString(R.string.sync_list_incomplete), album.syncMessage)

        // Complete again: now what is gone from the album goes, and so does the message.
        batches = mapOf("" to answer(items(2..2) + items(4..4), "", 2))
        app.sync.sync(id)
        assertEquals(listOf("p2", "p4"), app.db.media().forAlbum(id).map { it.remoteId.substringAfter('_') }.sorted())
        assertEquals(1, files.count { it.exists() })
        assertNull(app.db.albums().get(id)!!.syncMessage)
    }

    @Test
    fun removesThousandsOfPhotosAtOnce() = runBlocking {
        val cfg = MediaSource.json.encodeToString(AlbumConfig.serializer(), AlbumConfig(url = server.url("/short/x").toString()))
        val id = app.db.albums().insert(AlbumEntity(name = "Test", type = AlbumType.GOOGLE_PHOTOS, config = cfg))
        app.db.media().insertAll((1..2500).map { MediaEntity(albumId = id, remoteId = "old$it", isVideo = false) })
        batches = mapOf("" to answer(items(1..1), "", 1))
        app.sync.sync(id)
        assertEquals(1, app.db.media().forAlbum(id).size)
    }
}
