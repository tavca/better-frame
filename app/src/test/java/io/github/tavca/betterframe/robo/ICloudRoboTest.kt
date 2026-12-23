package io.github.tavca.betterframe.robo

import androidx.test.core.app.ApplicationProvider
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AlbumConfig
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.SyncState
import io.github.tavca.betterframe.sources.ICloudAlbumSource
import io.github.tavca.betterframe.sources.MediaSource
import io.github.tavca.betterframe.sources.SourceContext
import io.github.tavca.betterframe.sources.cloudAccess
import io.github.tavca.betterframe.sources.cloudFile
import io.github.tavca.betterframe.sources.cloudItem
import io.github.tavca.betterframe.sources.cloudPage
import io.github.tavca.betterframe.sync.SyncEngine
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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

/** Reads made-up iCloud albums, old and new; every request goes to a local server instead of Apple's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ICloudRoboTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(40)

    private val app get() = ApplicationProvider.getApplicationContext<BetterFrameApp>()
    private val server = MockWebServer()
    private val requests = mutableListOf<String>()
    private val photo = testJpeg(800, 600, 120, "small")
    private var answer: (host: String, path: String, body: String) -> MockResponse = { _, _, _ -> MockResponse().setResponseCode(404) }

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val local = url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()
        chain.proceed(chain.request().newBuilder().url(local).header("X-Host", url.host).build())
    }.build()
    private val ctx get() = SourceContext(app, http, 1920)

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val host = request.getHeader("X-Host").orEmpty()
                val path = request.path.orEmpty()
                synchronized(requests) { requests += "$host $path" }
                return if (host.endsWith("icloud-content.com")) jpegResponse(photo) else answer(host, path, request.body.readUtf8())
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun ok(body: String) = MockResponse().setBody(body)
    private fun count(part: String) = synchronized(requests) { requests.count { part in it } }
    private fun source(link: String) = MediaSource.create(AlbumType.ICLOUD, AlbumConfig(url = link), ctx)

    /** An album in the new format; [pages] by the number of the first entry. */
    private fun newAlbum(pages: Map<Int, () -> MockResponse>) {
        answer = { host, path, body ->
            when {
                "/public/records/resolve" in path -> { assertTrue(body, "KEY1" in body); ok(cloudAccess("Holiday")) }
                "/shared/records/query" in path -> {
                    assertEquals("p48-ckdatabasews.icloud.com", host)
                    assertTrue(path, "publicAccessAuthToken=T%2B1" in path)
                    val start = Regex(""""type":"INT64","value":(\d+)""").find(body)!!.groupValues[1].toInt()
                    pages[start]?.invoke() ?: ok(cloudPage(emptyList()))
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    private fun entries(range: IntRange) = { ok(cloudPage(range.map { cloudItem("$it", "public.heic", listOf(cloudFile("resJPEGMed", 2048, "f$it"))) })) }

    @Test
    fun newAlbumFollowsEveryPage() = runBlocking {
        newAlbum(mapOf(0 to entries(1..100), 100 to entries(101..131)))
        val source = source(NEW)
        val items = source.list()
        assertEquals((1..131).map { "M-$it" }, items.map { it.remoteId })
        assertNull(source.warning)
        assertEquals("Holiday", source.suggestedName)
        assertEquals("https://files.icloud-content.com/f7/file", source.resolve(items.subList(6, 7)).single().url)
        assertEquals("fresh links are not asked for again", 3, count("/query"))
    }

    @Test
    fun newAlbumRenewsOldLinks() = runBlocking {
        newAlbum(mapOf(0 to entries(1..100), 100 to entries(101..131)))
        var time = 0L
        val source = ICloudAlbumSource(AlbumConfig(url = NEW), ctx) { time }
        val items = source.list()
        time += 6 * 60 * 1_000_000_000L
        assertNotNull(source.resolve(items.subList(110, 120)).last().url)
        assertEquals("only the page with these items", 4, count("/query"))
        assertEquals("with new access", 2, count("/resolve"))
    }

    @Test
    fun newAlbumErrors() = runBlocking {
        var tries = 0
        newAlbum(mapOf(0 to entries(1..100), 100 to { if (tries++ == 0) MockResponse().setResponseCode(503) else entries(101..131)() }))
        source(NEW).let { assertEquals(131, it.list().size); assertNull(it.warning) }
        newAlbum(mapOf(0 to entries(1..100), 100 to { MockResponse().setResponseCode(400) }))
        source(NEW).let { assertEquals(100, it.list().size); assertNotNull(it.warning) }

        answer = { _, _, _ -> ok("""{"results":[{"serverErrorCode":"NOT_FOUND"}]}""") }
        assertEquals(app.getString(R.string.error_not_found), runCatching { source(NEW).list() }.exceptionOrNull()?.message)
        answer = { _, _, _ -> ok("""{"results":[{"requireAppleLogin":true}]}""") }
        assertEquals(app.getString(R.string.error_icloud_private), runCatching { source(NEW).list() }.exceptionOrNull()?.message)
    }

    private fun oldAlbum(photos: List<String>) {
        answer = { host, path, _ ->
            when {
                host == "p01-sharedstreams.icloud.com" -> MockResponse().setResponseCode(330).setHeader("X-Apple-MMe-Host", "p140-sharedstreams.icloud.com")
                host != "p140-sharedstreams.icloud.com" || !path.startsWith("/B-x_9zuq/sharedstreams/") -> MockResponse().setResponseCode(404)
                path.endsWith("webstream") -> ok(photos.joinToString(",", """{"streamName":"Old","photos":[""", "]}") {
                    """{"photoGuid":"$it","dateCreated":"2023-08-01T12:00:00Z","derivatives":{"2049":{"checksum":"ck-$it","width":"2049","height":"1536"}}}"""
                })
                else -> ok(photos.joinToString(",", """{"items":{""", "}}") { """"ck-$it":{"url_location":"cvws.icloud-content.com","url_path":"/$it"}""" })
            }
        }
    }

    @Test
    fun oldAlbumFindsItsHostAndExplainsWhenItIsGone() = runBlocking {
        oldAlbum(listOf("a", "b"))
        val source = source(OLD)
        assertEquals("https://cvws.icloud-content.com/b", source.resolve(source.list()).last().url)
        assertEquals("the host is asked for once", 1, count("p01-"))
        answer = { _, _, _ -> MockResponse().setResponseCode(404) }
        assertEquals(app.getString(R.string.error_icloud_moved), runCatching { source(OLD).list() }.exceptionOrNull()?.message)
        answer = { _, _, _ -> MockResponse().setResponseCode(330).setHeader("X-Apple-MMe-Host", "example.com/.icloud.com") }
        assertTrue(runCatching { source(OLD).list() }.isFailure)
        assertEquals(0, count("example.com"))
    }

    @Test
    fun emptyAnswersAndConversionKeepThePhotos() = runBlocking {
        val sync = SyncEngine(app, app.db, app.settings, http)
        fun config(link: String) = MediaSource.json.encodeToString(AlbumConfig.serializer(), AlbumConfig(url = link))
        val id = app.db.albums().insert(AlbumEntity(name = "Test", type = AlbumType.ICLOUD, config = config(OLD)))
        oldAlbum(listOf("a", "b"))
        sync.sync(id)
        val before = app.db.media().forAlbum(id)
        assertEquals(2, before.count { it.localPath != null })

        oldAlbum(emptyList())
        sync.sync(id)
        assertEquals(before, app.db.media().forAlbum(id))
        val album = app.db.albums().get(id)!!
        assertEquals(SyncState.OK, album.syncState)
        assertEquals(app.getString(R.string.sync_list_incomplete), album.syncMessage)

        // Converted by Apple: the new link brings the same photos, which are not downloaded again.
        val file = listOf(cloudFile("resJPEGMed", 2048, "x"))
        newAlbum(mapOf(0 to { ok(cloudPage(listOf(cloudItem("1", "public.jpeg", file, oldId = "a"), cloudItem("2", "public.jpeg", file, oldId = "b"), cloudItem("3", "public.jpeg", file)))) }))
        app.db.albums().update(album.copy(config = config(NEW)))
        val downloads = count("icloud-content.com")
        sync.sync(id)
        val after = app.db.media().forAlbum(id)
        assertEquals(setOf("a", "b", "M-3"), after.map { it.remoteId }.toSet())
        assertTrue(after.containsAll(before))
        assertEquals(downloads + 1, count("icloud-content.com"))
        assertNull(app.db.albums().get(id)!!.syncMessage)
    }

    private companion object {
        const val NEW = "https://photos.icloud.com/shared/album/KEY1"
        const val OLD = "https://www.icloud.com/sharedalbum/#B-x_9zuq"
    }
}
