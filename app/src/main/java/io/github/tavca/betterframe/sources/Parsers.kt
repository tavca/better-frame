package io.github.tavca.betterframe.sources

import io.github.tavca.betterframe.util.Dates
import io.github.tavca.betterframe.util.MediaTypes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.xmlpull.v1.XmlPullParser
import java.net.URLDecoder

/** An item as listed by a source, before it is downloaded. */
data class RemoteItem(
    val remoteId: String,
    /** Download URL; null when the source issues URLs on demand (see [MediaSource.resolve]). */
    val url: String?,
    val isVideo: Boolean,
    val dateTaken: Long? = null,
    val title: String? = null,
)

/**
 * JSON feed: an array of URLs or objects, either at the top level or under a common key.
 *
 * ```
 * ["https://example.com/a.jpg", "b.jpg"]
 * [{"url": "a.jpg", "date": "2024-05-01", "title": "Beach", "type": "image"}]
 * {"items": [...]}   // also "images", "photos", "media", "files", "data"
 * ```
 */
object JsonFeedParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val listKeys = listOf("items", "images", "photos", "media", "files", "data", "entries", "pictures")
    private val urlKeys = listOf("url", "src", "href", "image", "imageUrl", "image_url", "link", "file", "path")
    private val dateKeys = listOf("date", "dateTaken", "date_taken", "taken", "takenAt", "created", "createdAt",
        "created_at", "timestamp", "time", "modified")
    private val titleKeys = listOf("title", "caption", "name", "description")
    private val typeKeys = listOf("type", "mimeType", "mime", "mime_type", "mediaType", "kind")

    /** Thrown when a JSON file has no array of images anywhere we look. */
    class NoImageListException : IllegalArgumentException("The JSON file contains no list of images")

    fun parse(text: String, baseUrl: String): List<RemoteItem> {
        val root = json.parseToJsonElement(text.trim().removePrefix("\uFEFF"))
        val array = findArray(root) ?: throw NoImageListException()
        return array.mapNotNull { toItem(it, baseUrl) }.distinctBy { it.remoteId }
    }

    private fun findArray(e: JsonElement): JsonArray? = when (e) {
        is JsonArray -> e
        is JsonObject -> listKeys.firstNotNullOfOrNull { k -> e[k] as? JsonArray }
            ?: e.values.firstOrNull { it is JsonArray } as JsonArray?
            ?: e.values.firstNotNullOfOrNull { (it as? JsonObject)?.let(::findArray) }
        else -> null
    }

    private fun toItem(e: JsonElement, baseUrl: String): RemoteItem? {
        return when (e) {
            is JsonPrimitive -> e.contentOrNull?.takeIf { it.isNotBlank() }?.let { raw ->
                val url = MediaTypes.resolve(baseUrl, raw)
                RemoteItem(url, url, MediaTypes.guessVideo(url, null))
            }
            is JsonObject -> {
                val raw = urlKeys.firstNotNullOfOrNull { k -> e.str(k) }
                    ?: (e["image"] as? JsonObject)?.let { img -> urlKeys.firstNotNullOfOrNull { img.str(it) } }
                    ?: return null
                val url = MediaTypes.resolve(baseUrl, raw)
                RemoteItem(
                    remoteId = e.str("id") ?: url,
                    url = url,
                    isVideo = MediaTypes.guessVideo(url, typeKeys.firstNotNullOfOrNull { e.str(it) }),
                    dateTaken = dateKeys.firstNotNullOfOrNull { k -> Dates.parse(e.str(k)) },
                    title = titleKeys.firstNotNullOfOrNull { e.str(it) },
                )
            }
            else -> null
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}

/** RSS 2.0, Media RSS and Atom feeds. Reads media:content, enclosures, thumbnails and inline <img>. */
object RssParser {
    private const val NS_MEDIA = "http://search.yahoo.com/mrss/"
    private val imgRegex = Regex("""<img\b[^>]*?\bsrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    private class Entry {
        var id: String? = null
        var title: String? = null
        var date: Long? = null
        val media = mutableListOf<Pair<String, Boolean>>()
        val enclosures = mutableListOf<Pair<String, Boolean>>()
        val thumbnails = mutableListOf<String>()
        val html = StringBuilder()
        val inlineImages = mutableListOf<String>()
    }

    fun parse(parser: XmlPullParser, baseUrl: String): List<RemoteItem> {
        val out = mutableListOf<RemoteItem>()
        var entry: Entry? = null
        var entryDepth = -1
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val name = parser.name
                val ns = parser.namespace.orEmpty()
                if (entry == null && (name == "item" || name == "entry")) {
                    entry = Entry(); entryDepth = parser.depth
                } else if (entry != null) {
                    val e = entry
                    when {
                        ns == NS_MEDIA && name == "content" -> {
                            val url = parser.attr("url")
                            if (url != null) {
                                val medium = parser.attr("medium") ?: parser.attr("type")
                                if (medium == null || !(medium.startsWith("audio") || medium == "document" || medium == "executable")) {
                                    e.media += MediaTypes.resolve(baseUrl, url) to MediaTypes.guessVideo(url, medium)
                                }
                            }
                        }
                        ns == NS_MEDIA && name == "thumbnail" ->
                            parser.attr("url")?.let { e.thumbnails += MediaTypes.resolve(baseUrl, it) }
                        name == "enclosure" -> parser.attr("url")?.let { url ->
                            val type = parser.attr("type")
                            if (type == null || MediaTypes.isImageMime(type) || MediaTypes.isVideoMime(type)) {
                                e.enclosures += MediaTypes.resolve(baseUrl, url) to MediaTypes.guessVideo(url, type)
                            }
                        }
                        name == "link" && parser.attr("rel") == "enclosure" -> parser.attr("href")?.let { url ->
                            val type = parser.attr("type")
                            if (type == null || MediaTypes.isImageMime(type) || MediaTypes.isVideoMime(type)) {
                                e.enclosures += MediaTypes.resolve(baseUrl, url) to MediaTypes.guessVideo(url, type)
                            }
                        }
                        name == "img" -> parser.attr("src")?.let { e.inlineImages += MediaTypes.resolve(baseUrl, it) }
                        name == "title" && ns != NS_MEDIA && e.title == null -> e.title = parser.safeText()
                        name == "guid" || (name == "id" && ns != NS_MEDIA) -> e.id = parser.safeText()
                        name == "pubDate" || name == "published" || name == "updated" || name == "date" ->
                            if (e.date == null || name == "published") Dates.parse(parser.safeText())?.let { e.date = it }
                        name == "description" || name == "encoded" || name == "summary" ||
                            (name == "content" && ns != NS_MEDIA) ->
                            if (parser.attr("type") != "xhtml") parser.safeText()?.let { e.html.append(it).append('\n') }
                    }
                }
            } else if (event == XmlPullParser.END_TAG && entry != null && parser.depth == entryDepth &&
                (parser.name == "item" || parser.name == "entry")
            ) {
                out += toItems(entry, baseUrl)
                entry = null
            }
            event = parser.next()
        }
        return out.distinctBy { it.remoteId }
    }

    private fun toItems(e: Entry, baseUrl: String): List<RemoteItem> {
        val chosen: List<Pair<String, Boolean>> = when {
            e.media.isNotEmpty() -> e.media
            e.enclosures.isNotEmpty() -> e.enclosures
            e.inlineImages.isNotEmpty() -> e.inlineImages.map { it to false }
            else -> {
                val fromHtml = imgRegex.findAll(e.html).map { m ->
                    MediaTypes.resolve(baseUrl, m.groupValues[1].replace("&amp;", "&")) to false
                }.toList()
                fromHtml.ifEmpty { e.thumbnails.map { it to false } }
            }
        }
        return chosen.distinctBy { it.first }.map { (url, video) ->
            RemoteItem(remoteId = url, url = url, isVideo = video, dateTaken = e.date, title = e.title?.trim())
        }
    }

    private fun XmlPullParser.attr(name: String): String? =
        (0 until attributeCount).firstOrNull { getAttributeName(it) == name }?.let { getAttributeValue(it) }

    /** Reads the text of a simple element; skips elements that contain child elements. */
    private fun XmlPullParser.safeText(): String? {
        val sb = StringBuilder()
        val startDepth = depth
        var ev = next()
        while (!(ev == XmlPullParser.END_TAG && depth == startDepth)) {
            when (ev) {
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> sb.append(text)
                XmlPullParser.END_DOCUMENT -> break
            }
            ev = next()
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() }
    }
}

/** Parses a WebDAV PROPFIND (Depth: 1) multistatus response. */
object WebDavParser {
    data class Entry(
        val href: String,
        val isCollection: Boolean,
        val contentType: String?,
        val etag: String?,
        val lastModified: Long?,
        val length: Long?,
    ) {
        val name: String get() = decode(href.trimEnd('/').substringAfterLast('/'))
    }

    fun parse(parser: XmlPullParser): List<Entry> {
        val out = mutableListOf<Entry>()
        var href: String? = null
        var collection = false
        var type: String? = null
        var etag: String? = null
        var modified: Long? = null
        var length: Long? = null
        var inResponse = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name.substringAfter(':')) {
                    "response" -> {
                        inResponse = true; href = null; collection = false; type = null; etag = null; modified = null; length = null
                    }
                    "href" -> if (inResponse && href == null) href = parser.nextText().trim()
                    "collection" -> if (inResponse) collection = true
                    "getcontenttype" -> type = parser.nextText().trim()
                    "getetag" -> etag = parser.nextText().trim().trim('"')
                    "getlastmodified" -> modified = Dates.parse(parser.nextText())
                    "getcontentlength" -> length = parser.nextText().trim().toLongOrNull()
                }
            } else if (event == XmlPullParser.END_TAG && parser.name.substringAfter(':') == "response") {
                href?.let { out += Entry(it, collection, type, etag, modified, length) }
                inResponse = false
            }
            event = parser.next()
        }
        return out
    }

    fun decode(s: String): String = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
}

/**
 * Reads public Google Photos shared albums: the answers of the request the album page itself uses to
 * load more photos, and the data embedded in the page. Neither is a public API, and both may change.
 */
object GooglePhotosParser {
    /** The name of the page's "list the items of this shared album" request. */
    const val LIST_RPC = "snAcKc"
    private const val VIDEO_KEY = "76647426"
    private const val TOTAL_INDEX = 21
    private val json = Json { ignoreUnknownKeys = true }

    data class Item(val id: String, val baseUrl: String, val width: Int, val height: Int, val timestamp: Long?, val isVideo: Boolean)

    /** Some of an album's items. [nextToken] asks for the next ones; it is null at the end of the album. */
    data class Batch(val items: List<Item>, val nextToken: String?, val title: String?, val total: Int?)

    /** What identifies a shared album: the id and key in …/share/<id>?key=<key>. */
    data class ShareRef(val albumId: String, val key: String, val rpcUrl: String)

    fun shareRef(url: String): ShareRef? {
        val u = url.toHttpUrlOrNull() ?: return null
        val id = u.pathSegments.getOrNull(u.pathSegments.indexOf("share").takeIf { it >= 0 }?.plus(1) ?: return null)
        val key = u.queryParameter("key")
        if (id.isNullOrEmpty() || key.isNullOrEmpty()) return null
        val rpc = u.newBuilder().encodedPath("/_/PhotosUi/data/batchexecute").query(null).fragment(null).build()
        return ShareRef(id, key, rpc.toString())
    }

    /** The "f.req" form field that asks for the items after [token], or for the first ones. */
    fun batchRequest(ref: ShareRef, token: String?): String {
        val args = JsonArray(listOf(JsonPrimitive(ref.albumId), JsonPrimitive(token), JsonNull, JsonPrimitive(ref.key)))
        val call = JsonArray(listOf(JsonPrimitive(LIST_RPC), JsonPrimitive(args.toString()), JsonNull, JsonPrimitive("generic")))
        return JsonArray(listOf(JsonArray(listOf(call)))).toString()
    }

    /** Null if Google refused the request or the answer looks different than expected. */
    fun parseBatchResponse(text: String): Batch? = runCatching {
        // The answer starts with )]}' so that browsers cannot run it as a script.
        val rows = json.parseToJsonElement(text.substring(text.indexOf('['))) as JsonArray
        val row = rows.first { (it as? JsonArray)?.string(1) == LIST_RPC } as JsonArray
        toBatch(json.parseToJsonElement(row.string(2)!!))
    }.getOrNull()

    /** The first items of the album, from the data embedded in its page. */
    fun parsePageData(html: String): Batch? {
        var at = html.indexOf(PAGE_DATA)
        while (at >= 0) {
            val end = html.indexOf("</script>", at).takeIf { it >= 0 } ?: html.length
            val start = html.indexOf("data:", at) + "data:".length
            val stop = html.lastIndexOf(", sideChannel:", end)
            if (start in at..stop) {
                runCatching { toBatch(json.parseToJsonElement(html.substring(start, stop))) }.getOrNull()
                    ?.takeIf { it.items.isNotEmpty() }?.let { return it }
            }
            at = html.indexOf(PAGE_DATA, end)
        }
        return null
    }

    /** [_, items, next token, album details]; an item is [id, [url, width, height, …], date taken, …, {extras}]. */
    private fun toBatch(data: JsonElement): Batch? {
        val root = data as? JsonArray ?: return null
        val album = root.getOrNull(3) as? JsonArray
        val rows = root.getOrNull(1) as? JsonArray
        if (rows == null && album == null) return null
        return Batch(
            items = rows.orEmpty().mapNotNull(::toItem),
            nextToken = root.string(2)?.takeIf { it.isNotEmpty() },
            title = album?.string(1)?.takeIf { it.isNotBlank() },
            total = album?.string(TOTAL_INDEX)?.toIntOrNull(),
        )
    }

    private fun toItem(e: JsonElement): Item? {
        val row = e as? JsonArray ?: return null
        val media = row.getOrNull(1) as? JsonArray ?: return null
        val url = media.string(0)?.takeIf { it.startsWith("http") } ?: return null
        return Item(
            id = row.string(0) ?: return null,
            baseUrl = stripSize(url),
            width = media.string(1)?.toIntOrNull() ?: 0,
            height = media.string(2)?.toIntOrNull() ?: 0,
            timestamp = row.string(2)?.toLongOrNull(),
            isVideo = (row.lastOrNull() as? JsonObject)?.containsKey(VIDEO_KEY) == true,
        )
    }

    private fun JsonArray.string(i: Int): String? = (getOrNull(i) as? JsonPrimitive)?.contentOrNull

    private fun stripSize(url: String) = url.replace(Regex("=[^/=]*$"), "")

    private const val PAGE_DATA = "AF_initDataCallback("
    private val entryRegex =
        Regex("""\["(AF1Qip[\w-]+)",\["(https://lh3\.googleusercontent\.com/[^"]+)",(\d+),(\d+)""")
    // The date taken is the first long number after the image's own list. Photos from before September 2001 have
    // fewer digits than later ones, or a minus sign; numbers inside the list are shorter still.
    private val timestampRegex = Regex("""],(-?\d{8,14}),""")
    private val titleRegex = Regex("""<meta property="og:title" content="([^"]*)"""")

    /** Last resort if the page's data is arranged differently: finds photos by pattern. */
    fun parse(html: String): List<Item> {
        val matches = entryRegex.findAll(html).toList()
        return matches.mapIndexed { i, m ->
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else minOf(html.length, m.range.last + 2000)
            val window = html.substring(m.range.last + 1, maxOf(m.range.last + 1, minOf(end, m.range.last + 2000)))
            Item(
                id = m.groupValues[1],
                baseUrl = stripSize(m.groupValues[2].replace("\\u003d", "=")),
                width = m.groupValues[3].toInt(),
                height = m.groupValues[4].toInt(),
                timestamp = timestampRegex.find(window)?.groupValues?.get(1)?.toLong(),
                // Videos carry an extra metadata block or a video download URL.
                isVideo = window.contains(VIDEO_KEY) || window.contains("video-downloads.googleusercontent.com"),
            )
        }.distinctBy { it.id }
    }

    fun title(html: String): String? =
        titleRegex.find(html)?.groupValues?.get(1)?.let(::decodeEntities)?.takeIf { it.isNotBlank() }

    private val entityRegex = Regex("&(?:#(\\d{1,7})|#[xX]([0-9a-fA-F]{1,6})|(amp|lt|gt|quot|apos|nbsp));")

    private fun decodeEntities(s: String): String = entityRegex.replace(s) { m ->
        val (dec, hex, name) = m.destructured
        when (name) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            "nbsp" -> " "
            else -> {
                val code = if (dec.isNotEmpty()) dec.toInt() else hex.toInt(16)
                if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
            }
        }
    }

    /** Image URL scaled to fit within [maxEdge]×[maxEdge], or the video download URL. */
    fun downloadUrl(item: Item, maxEdge: Int): String =
        if (item.isVideo) "${item.baseUrl}=dv" else "${item.baseUrl}=w$maxEdge-h$maxEdge"
}

/** The parts of iCloud shared-album access that do not need the network. */
object ICloudParser {
    private const val BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Photo(val guid: String, val checksum: String, val isVideo: Boolean, val date: Long?, val caption: String?)

    /** Token from links like https://www.icloud.com/sharedalbum/#B0aGWZuqDGKCVvx or …/sharedalbum/de-de/#B0a… */
    fun token(link: String): String? {
        val t = link.trim().substringAfter('#', "").substringBefore(';').substringBefore('&').trim()
        return t.takeIf { it.length >= 3 && it.all { c -> c in BASE62 || c == '-' || c == '_' } }
    }

    private fun base62(s: String): Int = s.fold(0) { acc, c -> acc * 62 + BASE62.indexOf(c) }

    /** Knows where every album is, and answers with that host. */
    const val ANY_HOST = "p01-sharedstreams.icloud.com"

    /** The host an album was created on, which its token tells; null for tokens that do not follow this scheme. */
    fun hostFor(token: String): String? {
        val digits = if (token[0] == 'A') token.substring(1, 2) else token.substring(1, 3)
        if (digits.any { it !in BASE62 }) return null
        return "p${base62(digits).toString().padStart(2, '0')}-sharedstreams.icloud.com"
    }

    fun parseStream(text: String): Pair<String?, List<Photo>> {
        val root = json.parseToJsonElement(text).jsonObject
        val name = (root["streamName"] as? JsonPrimitive)?.contentOrNull
        val photos = (root["photos"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val guid = o.s("photoGuid") ?: return@mapNotNull null
            val isVideo = o.s("mediaAssetType") == "video"
            val derivatives = (o["derivatives"] as? JsonObject) ?: return@mapNotNull null
            val candidates = derivatives.entries
                .filter { it.key != "PosterFrame" }
                .mapNotNull { (key, v) -> (v as? JsonObject)?.let { Triple(key, it, it.s("checksum")) } }
                .filter { it.third != null }
            val pick = if (isVideo) {
                // Video derivatives are named like "720p"/"1080p" (or by height); prefer up to 1080 lines,
                // which every device can decode.
                fun lines(c: Triple<String, JsonObject, String?>) =
                    c.first.removeSuffix("p").toIntOrNull() ?: c.second.s("height")?.toIntOrNull() ?: 0
                candidates.filter { lines(it) in 1..1080 }.maxByOrNull { lines(it) }
                    ?: candidates.maxByOrNull { it.second.s("fileSize")?.toLongOrNull() ?: 0 }
            } else {
                candidates.maxByOrNull { (it.second.s("width")?.toLongOrNull() ?: 0) * (it.second.s("height")?.toLongOrNull() ?: 0) }
            } ?: return@mapNotNull null
            Photo(guid, pick.third!!, isVideo, Dates.parse(o.s("dateCreated")), o.s("caption"))
        }
        return name to photos
    }

    /** Maps checksum → download URL from a webasseturls response. */
    fun parseAssetUrls(text: String): Map<String, String> {
        val items = json.parseToJsonElement(text).jsonObject["items"] as? JsonObject ?: return emptyMap()
        return items.mapNotNull { (checksum, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val loc = o.s("url_location") ?: return@mapNotNull null
            val path = o.s("url_path") ?: return@mapNotNull null
            checksum to "https://$loc$path"
        }.toMap()
    }

    fun assetRequestBody(guids: List<String>): String =
        JsonObject(mapOf("photoGuids" to JsonArray(guids.map { JsonPrimitive(it) }))).toString()

    private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
}
