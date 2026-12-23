package io.github.tavca.betterframe.sources

import io.github.tavca.betterframe.util.Dates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser
import java.time.Instant

private fun xml(text: String): XmlPullParser = KXmlParser().apply {
    setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
    setInput(text.reader())
}

private fun fixture(name: String): String =
    ParsersTest::class.java.classLoader!!.getResource("fixtures/$name")!!.readText()

class ParsersTest {
    @Test
    fun jsonArrayOfStrings() {
        val items = JsonFeedParser.parse("""["a.jpg", "https://cdn.example.com/b.mp4", "a.jpg"]""", "https://example.com/photos/list.json")
        assertEquals(2, items.size)
        assertEquals("https://example.com/photos/a.jpg", items[0].url)
        assertFalse(items[0].isVideo)
        assertTrue(items[1].isVideo)
    }

    @Test
    fun jsonObjectsUnderKey() {
        val text = """
            {"title": "Holiday", "items": [
              {"url": "/img/1.jpg", "date": "2024-05-01T10:00:00Z", "title": "Beach"},
              {"src": "2.png", "taken": 1714557600},
              {"image": {"url": "3.jpg"}, "type": "image"},
              {"href": "clip", "type": "video/mp4", "id": "v1"},
              {"nothing": true}
            ]}
        """
        val items = JsonFeedParser.parse(text, "https://example.com/feed/")
        assertEquals(4, items.size)
        assertEquals("https://example.com/img/1.jpg", items[0].url)
        assertEquals(Instant.parse("2024-05-01T10:00:00Z").toEpochMilli(), items[0].dateTaken)
        assertEquals("Beach", items[0].title)
        assertEquals(1714557600000L, items[1].dateTaken)
        assertEquals("https://example.com/feed/3.jpg", items[2].url)
        assertTrue(items[3].isVideo)
        assertEquals("v1", items[3].remoteId)
    }

    @Test(expected = IllegalArgumentException::class)
    fun jsonWithoutListFails() {
        JsonFeedParser.parse("""{"a": 1}""", "https://example.com/")
    }

    @Test
    fun rssWithMediaEnclosuresAndInlineImages() {
        val items = RssParser.parse(xml(fixture("feed.rss")), "https://blog.example.com/feed")
        val urls = items.map { it.url }
        assertEquals(
            listOf(
                "https://blog.example.com/media/one.jpg",
                "https://blog.example.com/media/two.jpg",
                "https://cdn.example.com/enclosure.jpg",
                "https://blog.example.com/inline/pic.png?w=1&h=2",
                "https://cdn.example.com/video.mp4",
            ),
            urls,
        )
        assertEquals("First post", items[0].title)
        assertEquals(Instant.parse("2024-03-05T08:30:00Z").toEpochMilli(), items[0].dateTaken)
        assertTrue(items.last().isVideo)
    }

    @Test
    fun atomFeed() {
        val items = RssParser.parse(xml(fixture("feed.atom")), "https://photos.example.org/atom.xml")
        assertEquals(listOf("https://photos.example.org/full/a.jpg", "https://photos.example.org/x/b.jpg"), items.map { it.url })
        assertEquals(Instant.parse("2023-12-24T18:00:00Z").toEpochMilli(), items[0].dateTaken)
        assertEquals("Christmas", items[0].title)
    }

    @Test
    fun webdavMultistatus() {
        val entries = WebDavParser.parse(xml(fixture("propfind.xml")))
        assertEquals(4, entries.size)
        assertTrue(entries[0].isCollection)
        val photo = entries[1]
        assertEquals("Sommer Urlaub.jpg", photo.name)
        assertEquals("image/jpeg", photo.contentType)
        assertEquals("abc123", photo.etag)
        assertEquals(204800L, photo.length)
        assertNotNull(photo.lastModified)
        assertTrue(entries[2].isCollection)
        assertEquals("video/mp4", entries[3].contentType)
    }

    @Test
    fun googlePhotosSharePage() {
        val html = fixture("google_photos.html")
        val items = GooglePhotosParser.parse(html)
        assertEquals(3, items.size)
        assertEquals("AF1QipOne", items[0].id)
        assertEquals("https://lh3.googleusercontent.com/pw/AP1GczPhotoOne", items[0].baseUrl)
        assertEquals(4032, items[0].width)
        assertEquals(1700000000000L, items[0].timestamp)
        assertFalse(items[0].isVideo)
        assertTrue(items[2].isVideo)
        assertEquals("https://lh3.googleusercontent.com/pw/AP1GczPhotoOne=w1920-h1920", GooglePhotosParser.downloadUrl(items[0], 1920))
        assertEquals("https://lh3.googleusercontent.com/pw/AP1GczVideo=dv", GooglePhotosParser.downloadUrl(items[2], 1920))
        assertEquals("Summer 2023", GooglePhotosParser.title(html))
    }

    @Test
    fun googlePhotosDatesBefore2001() {
        val html = """[["AF1QipOld",["https://lh3.googleusercontent.com/pw/Old",10,20,null,[[1,2]],5,[1]],946684800000,"a",0,1700000500000,1],""" +
            """["AF1QipOlder",["https://lh3.googleusercontent.com/pw/Older",10,20,null,[1]],-86400000,"b",0,1700000500000,1]]"""
        assertEquals(listOf(946684800000L, -86400000L), GooglePhotosParser.parse(html).map { it.timestamp })
    }

    @Test
    fun googlePhotosTitleEntities() {
        fun title(s: String) = GooglePhotosParser.title("""<meta property="og:title" content="$s">""")
        assertEquals("Tom & Anna's \"trip\"", title("Tom &amp; Anna&#39;s &quot;trip&quot;"))
        assertEquals("Zoë 🏖", title("Zo&#xEB; &#127958;"))
        assertEquals("&unknown; &#9999999; &lt;", title("&unknown; &#9999999; &amp;lt;"))
    }

    @Test
    fun googlePhotosShareRef() {
        val ref = GooglePhotosParser.shareRef("https://photos.google.com/share/AF1QipAlbum?key=Secret&hl=de")!!
        assertEquals("AF1QipAlbum", ref.albumId)
        assertEquals("Secret", ref.key)
        assertEquals("https://photos.google.com/_/PhotosUi/data/batchexecute", ref.rpcUrl)
        assertEquals("AF1QipAlbum", GooglePhotosParser.shareRef("https://photos.google.com/u/0/share/AF1QipAlbum?key=k")?.albumId)
        assertNull(GooglePhotosParser.shareRef("https://photos.app.goo.gl/abc"))
        assertNull(GooglePhotosParser.shareRef("https://photos.google.com/share/AF1QipAlbum"))
        assertEquals("""[[["snAcKc","[\"AF1QipAlbum\",null,null,\"Secret\"]",null,"generic"]]]""", GooglePhotosParser.batchRequest(ref, null))
        assertEquals("""[[["snAcKc","[\"AF1QipAlbum\",\"next\",null,\"Secret\"]",null,"generic"]]]""", GooglePhotosParser.batchRequest(ref, "next"))
    }

    @Test
    fun googlePhotosBatchResponse() {
        val batch = GooglePhotosParser.parseBatchResponse(
            googleAnswer(listOf(googleItem("a", takenAt = -86400000), googleItem("v", video = true)), next = "T2", total = 40, title = "Tom & Anna")
        )!!
        assertEquals(listOf("AF1Qip_a", "AF1Qip_v"), batch.items.map { it.id })
        assertEquals("https://lh3.googleusercontent.com/pw/a", batch.items[0].baseUrl)
        assertEquals(-86400000L, batch.items[0].timestamp)
        assertEquals(listOf(false, true), batch.items.map { it.isVideo })
        assertEquals("T2", batch.nextToken)
        assertEquals(40, batch.total)
        assertEquals("Tom & Anna", batch.title)
        assertNull(GooglePhotosParser.parseBatchResponse(googleAnswer(emptyList(), next = "", total = 0))!!.nextToken)
        // Refused, or something else altogether.
        assertNull(GooglePhotosParser.parseBatchResponse(")]}'\n\n[[\"wrb.fr\",\"snAcKc\",null,null,null,[5],\"generic\"]]"))
        assertNull(GooglePhotosParser.parseBatchResponse("<html>Sorry</html>"))
        assertNull(GooglePhotosParser.parseBatchResponse(""))
    }

    @Test
    fun googlePhotosPageData() {
        val page = GooglePhotosParser.parsePageData(googlePage(listOf(googleItem("a"), googleItem("b")), next = "T2", total = 9))!!
        assertEquals(listOf("AF1Qip_a", "AF1Qip_b"), page.items.map { it.id })
        assertEquals("T2", page.nextToken)
        assertNull(GooglePhotosParser.parsePageData("<html></html>"))
        assertNull(GooglePhotosParser.parsePageData("AF_initDataCallback({key: 'ds:1', data:[broken"))
    }

    @Test
    fun icloudTokenAndPartition() {
        assertEquals("B0aGWZuqDGKCVvx", ICloudParser.token("https://www.icloud.com/sharedalbum/#B0aGWZuqDGKCVvx"))
        assertEquals("B0aGWZuqDGKCVvx", ICloudParser.token("https://www.icloud.com/sharedalbum/de-de/#B0aGWZuqDGKCVvx;ABC"))
        assertNull(ICloudParser.token("https://www.icloud.com/sharedalbum/"))
        // "B" tokens: partition is base62 of characters 2-3 ("0a" = 36).
        assertEquals("p36-sharedstreams.icloud.com", ICloudParser.hostFor("B0aGWZuqDGKCVvx"))
        // 'A' tokens: partition is base62 of character 2 ("5" = 5).
        assertEquals("p05-sharedstreams.icloud.com", ICloudParser.hostFor("A5xyz"))
        // Newer tokens can contain "-" and "_", and need not follow the scheme.
        assertEquals("B-x_9zuqDGKCVvx", ICloudParser.token("https://www.icloud.com/sharedalbum/#B-x_9zuqDGKCVvx"))
        assertNull(ICloudParser.hostFor("B-x_9zuqDGKCVvx"))
    }

    @Test
    fun icloudNewAlbumLinks() {
        assertEquals("0a1B-c_D", ICloudAlbumParser.key(" https://photos.icloud.com/shared/album/0a1B-c_D "))
        assertEquals("0a1B", ICloudAlbumParser.key("https://photos.icloud.com/shared/album/0a1B/?x=1#Holiday"))
        assertNull(ICloudAlbumParser.key("https://photos.icloud.com/shared/album/"))
        assertNull(ICloudAlbumParser.key("https://www.icloud.com/sharedalbum/#B0aGWZuqDGKCVvx"))
        assertNull(ICloudAlbumParser.key("https://example.com/shared/album/0a1B"))
    }

    @Test
    fun icloudNewAlbumAccess() {
        val access = ICloudAlbumParser.parseOpened(cloudAccess("Holiday")) as ICloudAlbumParser.Access
        assertEquals("https://p48-ckdatabasews.icloud.com", access.server)
        assertEquals("T+1", access.token)
        assertEquals("Holiday", access.title)
        assertTrue(ICloudAlbumParser.pageRequest(access, 100).contains(""""zoneID":{"zoneName":"Z"}"""))
        assertEquals(ICloudAlbumParser.NotFound, ICloudAlbumParser.parseOpened("""{"results":[{"serverErrorCode":"NOT_FOUND"}]}"""))
        assertEquals(ICloudAlbumParser.InvitedOnly, ICloudAlbumParser.parseOpened("""{"results":[{"requireAppleLogin":true}]}"""))
        assertTrue(runCatching { ICloudAlbumParser.parseOpened(cloudAccess("x", server = "https://icloud.example.com")) }.isFailure)
    }

    @Test
    fun icloudNewAlbumFiles() {
        fun one(item: String, maxEdge: Int = 1920) = ICloudAlbumParser.parsePage(cloudPage(listOf(item)), maxEdge).items.single()
        val med = cloudFile("resJPEGMed", 2048, "med")
        // HEIC is never chosen while there is a JPEG, however large the screen.
        val heic = listOf(cloudFile("resOriginal", 4032, "heic", "public.heic"), med)
        assertEquals("https://files.icloud-content.com/med/file", one(cloudItem("a", "public.heic", heic), 4000).url)
        assertEquals("https://files.icloud-content.com/heic/file", one(cloudItem("a", "public.heic", heic.take(1))).url)
        // A JPEG original is used only if the smaller copy does not nearly fill the screen.
        val jpeg = listOf(cloudFile("resOriginal", 4032, "orig", "public.jpeg"), med)
        assertEquals("https://files.icloud-content.com/med/file", one(cloudItem("a", "public.jpeg", jpeg), 2560).url)
        assertEquals("https://files.icloud-content.com/orig/file", one(cloudItem("a", "public.jpeg", jpeg), 3840).url)
        // Edits win, and change the id.
        val edited = one(cloudItem("a", "public.jpeg", jpeg, edits = listOf(cloudFile("resJPEGMed", 1500, "edit"))))
        assertEquals("https://files.icloud-content.com/edit/file", edited.url)
        assertEquals("M-a#fp-edit", edited.id)
        // Videos: 720p, not the original. The clip of a live photo does not make it a video.
        val clip = cloudFile("resVidMed", 1280, "720")
        val video = one(cloudItem("v", "com.apple.quicktime-movie", listOf(cloudFile("resOriginal", 3840, "4k", "com.apple.quicktime-movie"), clip)))
        assertTrue(video.isVideo)
        assertEquals("https://files.icloud-content.com/720/file", video.url)
        val live = one(cloudItem("l", "public.heic", heic + clip, date = -5))
        assertFalse(live.isVideo)
        assertEquals("https://files.icloud-content.com/med/file", live.url)
        assertEquals(-5L, live.date)
        // Converted photos keep the id they had in the old album.
        assertEquals("OLD-GUID", one(cloudItem("c", "public.jpeg", jpeg, oldId = "OLD-GUID")).id)
    }

    @Test
    fun icloudNewAlbumHiddenAndUnreadableEntries() {
        val file = listOf(cloudFile("resJPEGMed", 2048, "m"))
        val page = ICloudAlbumParser.parsePage(
            cloudPage(listOf(cloudItem("a", "public.jpeg", file), cloudItem("h", "public.jpeg", file, hidden = true), cloudItem("x", "public.jpeg", file).substringBefore(",\n"))), 1920)
        assertEquals(3, page.assets)
        assertEquals(listOf("M-a"), page.items.map { it.id })
        assertEquals(1, page.unreadable)
    }

    @Test
    fun icloudStreamAndAssets() {
        val (name, photos) = ICloudParser.parseStream(fixture("icloud_webstream.json"))
        assertEquals("Family", name)
        assertEquals(2, photos.size)
        assertEquals("ck-large", photos[0].checksum)
        assertEquals("Garden", photos[0].caption)
        assertTrue(photos[1].isVideo)
        assertEquals("ck-720", photos[1].checksum)
        val urls = ICloudParser.parseAssetUrls(fixture("icloud_asseturls.json"))
        assertEquals("https://cvws.icloud-content.com/B/large.jpg?o=1", urls["ck-large"])
        assertEquals("""{"photoGuids":["a","b"]}""", ICloudParser.assetRequestBody(listOf("a", "b")))
    }

    @Test
    fun dates() {
        assertEquals(Instant.parse("2024-03-05T08:30:00Z").toEpochMilli(), Dates.parse("Tue, 05 Mar 2024 08:30:00 GMT"))
        assertEquals(Instant.parse("2024-03-05T08:30:00Z").toEpochMilli(), Dates.parse("Tue, 5 Mar 2024 09:30:00 +0100"))
        assertEquals(Instant.parse("2024-03-05T13:30:00Z").toEpochMilli(), Dates.parse("Tue, 05 Mar 2024 08:30:00 EST"))
        assertEquals(Instant.parse("2024-03-05T08:30:00Z").toEpochMilli(), Dates.parse("2024-03-05T08:30:00Z"))
        assertEquals(Instant.parse("2024-03-05T08:30:00Z").toEpochMilli(), Dates.parse("2024-03-05T10:30:00+02:00"))
        assertEquals(1700000000000L, Dates.parse("1700000000"))
        assertEquals(1700000000123L, Dates.parse("1700000000123"))
        assertNotNull(Dates.parse("2024-03-05"))
        assertNull(Dates.parse("yesterday"))
        assertNull(Dates.parseExif("0000:00:00 00:00:00"))
        assertNotNull(Dates.parseExif("2021:07:14 18:22:05"))
    }
}
